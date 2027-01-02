package com.routepulse.driver.call

import android.Manifest
import android.content.Context
import android.provider.CallLog
import android.telephony.TelephonyManager
import com.routepulse.driver.data.local.CallHistoryDao
import com.routepulse.driver.data.local.CustomerDao
import com.routepulse.driver.data.local.SettingsRepository
import com.routepulse.driver.data.model.CallHistoryEntity
import com.routepulse.driver.data.model.CustomerEntity
import com.routepulse.driver.data.model.CustomerStatus
import com.routepulse.driver.util.DateUtils
import com.routepulse.driver.util.PhoneUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class ActiveCallOverlayData(
    val sessionId: String,
    val phone: String,
    val normalizedPhone: String,
    val customer: CustomerEntity?,
    val isInDatabase: Boolean,
    val isLockedForNotes: Boolean = false,
    val secondaryIncomingPhone: String? = null,
    val draftNote: String = "",
    val isCallEnded: Boolean = false,
    val direction: String = "OUTGOING",
    val prevPhone: String = "",
    val nextPhone: String = ""
)

/**
 * Single-Call State Machine v2.2:
 * 1. Prevents double/triple counting via unique sessionId + CallHistoryDao timestamp deduplication.
 * 2. Draws overlay directly via CallOverlayController so background startForegroundService()
 *    restrictions on Honor/MagicOS/Xiaomi/Android 12-15 never hide the floating window.
 * 3. Fixes answered calls being misclassified as NO_ANSWER: retries CallLog queries up to ~5s
 *    after call end so the dialer finishes committing real DURATION & TYPE.
 * 4. Adds syncRecentCallLogOnResume() to catch any calls placed while the OS froze the app.
 * 5. Protects active call note-taking by locking the overlay on the first active call so a
 *    second incoming call NEVER destroys or replaces the user's draft notes.
 * 6. Keeps overlay open for a 10-second grace countdown after call ends (cancelled immediately
 *    if the user touches or types in the overlay, plus an explicit X close button).
 */
class CallStateTracker(
    private val context: Context,
    private val customerDao: CustomerDao,
    private val callHistoryDao: CallHistoryDao,
    private val settingsRepository: SettingsRepository,
    private val sequentialDialerManager: SequentialDialerManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private var lastTelephonyState: String = TelephonyManager.EXTRA_STATE_IDLE
    private var activeSessionId: String? = null
    private var activeSessionPhone: String = ""
    private var activeSessionNormalized: String = ""
    private var activeSessionStartedAt: Long = 0L
    private var activeSessionWasOffhook: Boolean = false
    private var activeSessionDirection: String = "OUTGOING"
    private var pendingOutgoingNumber: String = ""

    private val _overlayData = MutableStateFlow<ActiveCallOverlayData?>(null)
    val overlayData: StateFlow<ActiveCallOverlayData?> = _overlayData.asStateFlow()

    fun onOutgoingNumberBroadcast(rawNumber: String) {
        if (rawNumber.isNotBlank()) {
            pendingOutgoingNumber = PhoneUtils.formatDisplayPhone(rawNumber)
        }
    }

    fun onTelephonyStateChanged(stateStr: String?, incomingNumber: String?) {
        val state = stateStr ?: return
        scope.launch {
            mutex.withLock {
                handleStateLocked(state, incomingNumber)
            }
        }
    }

    fun onTelephonyStateCode(stateCode: Int) {
        val stateStr = when (stateCode) {
            TelephonyManager.CALL_STATE_RINGING -> TelephonyManager.EXTRA_STATE_RINGING
            TelephonyManager.CALL_STATE_OFFHOOK -> TelephonyManager.EXTRA_STATE_OFFHOOK
            TelephonyManager.CALL_STATE_IDLE -> TelephonyManager.EXTRA_STATE_IDLE
            else -> return
        }
        onTelephonyStateChanged(stateStr, null)
    }

    fun showTestOverlaySession() {
        val testPhone = "0500000000"
        _overlayData.value = ActiveCallOverlayData(
            sessionId = "test-${System.currentTimeMillis()}",
            phone = testPhone,
            normalizedPhone = PhoneUtils.normalizePhone(testPhone),
            customer = null,
            isInDatabase = false,
            isLockedForNotes = false,
            secondaryIncomingPhone = null,
            draftNote = "",
            isCallEnded = true,
            direction = "OUTGOING"
        )
    }

    /**
     * Automatically catches up any calls made in the last 2 hours that happened
     * while the OS (e.g. Honor MagicOS / Xiaomi HyperOS) suspended manifest broadcasts.
     * Strictly deduplicated by normalizedPhone + CallLog timestamp.
     */
    fun syncRecentCallLogOnResume() {
        if (!PhoneUtils.hasPermission(context, Manifest.permission.READ_CALL_LOG)) return
        scope.launch {
            val sinceMs = System.currentTimeMillis() - (2L * 60L * 60L * 1000L)
            val entries = queryCallLogEntriesSince(sinceMs, limit = 40)
            if (entries.isEmpty()) return@launch
            // Process chronologically oldest -> newest so attempt counts & status evolve correctly
            mutex.withLock {
                entries.sortedBy { it.date }.forEach { entry ->
                    applyCallLogEntryLocked(entry, isLiveSession = false)
                }
            }
        }
    }

    private suspend fun handleStateLocked(state: String, incomingNumber: String?) {
        val settings = settingsRepository.current()
        val rawNum = when {
            !incomingNumber.isNullOrBlank() -> incomingNumber
            pendingOutgoingNumber.isNotBlank() -> pendingOutgoingNumber
            else -> ""
        }
        val formatted = if (rawNum.isNotBlank()) PhoneUtils.formatDisplayPhone(rawNum) else ""
        val normalized = PhoneUtils.normalizePhone(rawNum)

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                if (activeSessionId != null && activeSessionWasOffhook) {
                    if (formatted.isNotBlank() && normalized != activeSessionNormalized) {
                        _overlayData.value = _overlayData.value?.copy(
                            secondaryIncomingPhone = formatted
                        )
                    }
                    return
                }

                if (normalized.isNotEmpty() && normalized in settings.ignoredNumbers) {
                    return
                }

                if (activeSessionId == null) {
                    startSession(
                        phone = formatted.ifBlank { resolveLatestCallLogNumber() },
                        direction = "INCOMING",
                        wasOffhook = false,
                        overlayEnabled = settings.overlayEnabled
                    )
                } else if (activeSessionPhone.isBlank() && formatted.isNotBlank()) {
                    activeSessionPhone = formatted
                    activeSessionNormalized = normalized
                    refreshOverlayCustomer(formatted, normalized, "INCOMING")
                }
            }

            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                if (activeSessionId == null) {
                    val numToUse = formatted.ifBlank {
                        sequentialDialerManager.state.value.currentPhone
                    }
                    startSession(
                        phone = numToUse,
                        direction = "OUTGOING",
                        wasOffhook = true,
                        overlayEnabled = settings.overlayEnabled
                    )
                } else {
                    activeSessionWasOffhook = true
                    if (activeSessionPhone.isBlank() && formatted.isNotBlank()) {
                        activeSessionPhone = formatted
                        activeSessionNormalized = normalized
                        refreshOverlayCustomer(formatted, normalized, activeSessionDirection)
                    }
                }
            }

            TelephonyManager.EXTRA_STATE_IDLE -> {
                if (lastTelephonyState == TelephonyManager.EXTRA_STATE_IDLE && activeSessionId == null) {
                    return
                }

                val finishedSessionId = activeSessionId
                val finishedPhone = activeSessionPhone
                val finishedNormalized = activeSessionNormalized
                val finishedStartedAt = activeSessionStartedAt
                val finishedDirection = activeSessionDirection
                val finishedDraft = _overlayData.value?.draftNote
                val workDay = DateUtils.currentWorkDayKey()

                activeSessionId = null
                activeSessionPhone = ""
                activeSessionNormalized = ""
                activeSessionStartedAt = 0L
                activeSessionWasOffhook = false
                pendingOutgoingNumber = ""

                if (finishedNormalized.isNotEmpty() && !finishedDraft.isNullOrBlank()) {
                    val existing = customerDao.getByNormalizedPhoneAndDay(finishedNormalized, workDay)
                    if (existing != null && existing.note != finishedDraft) {
                        customerDao.update(
                            existing.copy(
                                note = finishedDraft,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                }

                if (_overlayData.value != null && settings.overlayEnabled) {
                    _overlayData.value = _overlayData.value?.copy(isCallEnded = true)
                    CallOverlayService.startPostCallAutoClose(context)
                } else {
                    _overlayData.value = null
                    CallOverlayService.hideCallOverlay(context)
                }

                if (finishedSessionId != null) {
                    scope.launch {
                        recordCallResultWithRetry(
                            fallbackPhone = finishedPhone,
                            fallbackNormalized = finishedNormalized,
                            startedAt = finishedStartedAt,
                            direction = finishedDirection
                        )
                    }
                }
            }
        }
        lastTelephonyState = state
    }

    private suspend fun startSession(
        phone: String,
        direction: String,
        wasOffhook: Boolean,
        overlayEnabled: Boolean
    ) {
        val cleanPhone = if (phone.isNotBlank()) PhoneUtils.formatDisplayPhone(phone) else ""
        val normalized = PhoneUtils.normalizePhone(cleanPhone)
        val settings = settingsRepository.current()
        if (normalized.isNotEmpty() && normalized in settings.ignoredNumbers) {
            return
        }

        val workDay = DateUtils.currentWorkDayKey()
        val sessionId = UUID.randomUUID().toString()
        activeSessionId = sessionId
        activeSessionPhone = cleanPhone
        activeSessionNormalized = normalized
        activeSessionStartedAt = System.currentTimeMillis()
        activeSessionWasOffhook = wasOffhook
        activeSessionDirection = direction

        val existing = if (normalized.isNotEmpty()) {
            customerDao.getByNormalizedPhoneAndDay(normalized, workDay)
        } else null

        val (prevNum, nextNum) = resolveNeighbors(workDay, normalized)
        _overlayData.value = ActiveCallOverlayData(
            sessionId = sessionId,
            phone = cleanPhone,
            normalizedPhone = normalized,
            customer = existing,
            isInDatabase = existing != null && existing.status != CustomerStatus.DELETED,
            isLockedForNotes = false,
            secondaryIncomingPhone = null,
            draftNote = existing?.note ?: "",
            isCallEnded = false,
            direction = direction,
            prevPhone = prevNum,
            nextPhone = nextNum
        )

        if (overlayEnabled && PhoneUtils.hasOverlayPermission(context)) {
            CallOverlayService.showCallOverlay(context)
        }
    }

    private suspend fun refreshOverlayCustomer(phone: String, normalized: String, direction: String) {
        val current = _overlayData.value ?: return
        if (current.isLockedForNotes) return
        val workDay = DateUtils.currentWorkDayKey()
        val existing = if (normalized.isNotEmpty()) {
            customerDao.getByNormalizedPhoneAndDay(normalized, workDay)
        } else null
        val (prevNum, nextNum) = resolveNeighbors(workDay, normalized)
        _overlayData.value = current.copy(
            phone = phone,
            normalizedPhone = normalized,
            customer = existing,
            isInDatabase = existing != null && existing.status != CustomerStatus.DELETED,
            draftNote = if (current.draftNote.isEmpty()) (existing?.note ?: "") else current.draftNote,
            direction = direction,
            prevPhone = prevNum,
            nextPhone = nextNum
        )
    }

    fun clearOverlayData() {
        _overlayData.value = null
    }

    fun updateDraftNote(text: String) {
        val current = _overlayData.value ?: return
        _overlayData.value = current.copy(
            draftNote = text,
            isLockedForNotes = true
        )
    }

    fun dismissSecondaryBanner() {
        val current = _overlayData.value ?: return
        _overlayData.value = current.copy(secondaryIncomingPhone = null)
    }

    suspend fun addActiveCallCustomer(): CustomerEntity? {
        val current = _overlayData.value ?: return null
        val normalized = current.normalizedPhone
        if (normalized.isEmpty()) return null
        val workDay = DateUtils.currentWorkDayKey()
        val existing = customerDao.getByNormalizedPhoneAndDay(normalized, workDay)
        val saved = if (existing != null) {
            val updated = existing.copy(
                status = if (existing.status == CustomerStatus.DELETED) CustomerStatus.NEW else existing.status,
                updatedAt = System.currentTimeMillis()
            )
            customerDao.update(updated)
            updated
        } else {
            val newItem = CustomerEntity(
                phone = PhoneUtils.formatDisplayPhone(current.phone),
                normalizedPhone = normalized,
                status = CustomerStatus.NEW,
                note = current.draftNote,
                workDay = workDay,
                lastCallDirection = current.direction
            )
            val id = customerDao.insertIgnore(newItem)
            if (id > 0) newItem.copy(id = id) else customerDao.getByNormalizedPhoneAndDay(normalized, workDay)
        }
        _overlayData.value = _overlayData.value?.copy(
            customer = saved,
            isInDatabase = true,
            isLockedForNotes = true
        )
        return saved
    }

    suspend fun assignRegionToActive(region: String) {
        val customer = _overlayData.value?.customer ?: addActiveCallCustomer() ?: return
        val updated = customer.copy(region = region, updatedAt = System.currentTimeMillis())
        customerDao.update(updated)
        _overlayData.value = _overlayData.value?.copy(customer = updated, isLockedForNotes = true)
    }

    suspend fun updateStatusOnActive(status: CustomerStatus, reason: String = "") {
        val customer = _overlayData.value?.customer ?: addActiveCallCustomer() ?: return
        val updated = customer.copy(
            status = status,
            deletedFromStatus = if (status == CustomerStatus.DELIVERED || status == CustomerStatus.DELETED) {
                customer.status.name
            } else customer.deletedFromStatus,
            lastCallReason = reason.ifBlank { customer.lastCallReason },
            note = _overlayData.value?.draftNote ?: customer.note,
            updatedAt = System.currentTimeMillis()
        )
        customerDao.update(updated)
        _overlayData.value = _overlayData.value?.copy(customer = updated, isLockedForNotes = true)
    }

    suspend fun saveNoteOnActive(note: String) {
        val customer = _overlayData.value?.customer ?: addActiveCallCustomer() ?: return
        val updated = customer.copy(note = note.trim(), updatedAt = System.currentTimeMillis())
        customerDao.update(updated)
        _overlayData.value = _overlayData.value?.copy(
            customer = updated,
            draftNote = note.trim(),
            isLockedForNotes = true
        )
    }

    suspend fun clearNoteOnActive() {
        val customer = _overlayData.value?.customer ?: return
        customerDao.clearNote(customer.id)
        val updated = customer.copy(note = "", updatedAt = System.currentTimeMillis())
        _overlayData.value = _overlayData.value?.copy(
            customer = updated,
            draftNote = "",
            isLockedForNotes = true
        )
    }

    suspend fun toggleUrgentOnActive() {
        val customer = _overlayData.value?.customer ?: addActiveCallCustomer() ?: return
        val updated = customer.copy(isUrgent = !customer.isUrgent, updatedAt = System.currentTimeMillis())
        customerDao.update(updated)
        _overlayData.value = _overlayData.value?.copy(customer = updated, isLockedForNotes = true)
    }

    /**
     * Retries reading CallLog after hang-up so the system dialer finishes writing
     * the real DURATION and TYPE (prevents answered calls from being misclassified as NO_ANSWER).
     */
    private suspend fun recordCallResultWithRetry(
        fallbackPhone: String,
        fallbackNormalized: String,
        startedAt: Long,
        direction: String
    ) {
        val retryDelaysMs = listOf(600L, 900L, 1200L, 1500L, 1800L)
        var matched: CallLogSnapshot? = null
        val sinceMs = (startedAt - 10_000L).coerceAtLeast(0L)

        for (waitMs in retryDelaysMs) {
            delay(waitMs)
            val entries = queryCallLogEntriesSince(sinceMs, limit = 10)
            matched = if (fallbackNormalized.isNotEmpty()) {
                entries.firstOrNull { PhoneUtils.normalizePhone(it.number) == fallbackNormalized }
                    ?: entries.firstOrNull()
            } else {
                entries.firstOrNull()
            }
            if (matched != null) break
        }

        mutex.withLock {
            if (matched != null) {
                applyCallLogEntryLocked(matched, isLiveSession = true)
            } else if (fallbackNormalized.isNotEmpty() && !PhoneUtils.hasPermission(context, Manifest.permission.READ_CALL_LOG)) {
                // Only fall back when READ_CALL_LOG permission isn't granted at all
                applyCallLogEntryLocked(
                    CallLogSnapshot(
                        number = fallbackPhone,
                        date = startedAt,
                        duration = 0,
                        type = if (direction == "INCOMING") CallLog.Calls.MISSED_TYPE else CallLog.Calls.OUTGOING_TYPE
                    ),
                    isLiveSession = true
                )
            } else if (fallbackNormalized.isNotEmpty()) {
                sequentialDialerManager.onCallEnded(fallbackNormalized)
            }
        }
    }

    private suspend fun applyCallLogEntryLocked(entry: CallLogSnapshot, isLiveSession: Boolean) {
        val settings = settingsRepository.current()
        val resolvedPhone = PhoneUtils.formatDisplayPhone(entry.number)
        val normalized = PhoneUtils.normalizePhone(resolvedPhone)
        if (normalized.isEmpty() || normalized in settings.ignoredNumbers) {
            if (isLiveSession && normalized.isNotEmpty()) {
                sequentialDialerManager.onCallEnded(normalized)
            }
            return
        }

        val callTimestamp = entry.date
        val durationSec = entry.duration
        val direction = when (entry.type) {
            CallLog.Calls.INCOMING_TYPE,
            CallLog.Calls.MISSED_TYPE,
            CallLog.Calls.REJECTED_TYPE -> "INCOMING"
            else -> "OUTGOING"
        }
        val answered = when (entry.type) {
            CallLog.Calls.MISSED_TYPE,
            CallLog.Calls.REJECTED_TYPE -> false
            else -> durationSec > 0
        }
        val workDay = DateUtils.workDayKeyFor(callTimestamp)

        // Strict deduplication check: NEVER count the exact same call twice!
        val alreadyLogged = callHistoryDao.countNearTimestamp(normalized, callTimestamp, windowMs = 15_000L) > 0
        if (alreadyLogged) {
            if (isLiveSession) {
                sequentialDialerManager.onCallEnded(normalized)
            }
            return
        }

        callHistoryDao.insert(
            CallHistoryEntity(
                normalizedPhone = normalized,
                timestamp = callTimestamp,
                durationSec = durationSec,
                answered = answered,
                direction = direction
            )
        )

        val existing = customerDao.getByNormalizedPhoneAndDay(normalized, workDay)
        val now = System.currentTimeMillis()
        val savedCustomer: CustomerEntity?

        if (existing != null) {
            if (existing.status == CustomerStatus.DELIVERED || existing.status == CustomerStatus.DELETED) {
                if (isLiveSession) {
                    sequentialDialerManager.onCallEnded(normalized)
                }
                return
            }

            val newAttempts = if (!answered) existing.attempts + 1 else existing.attempts
            val newAnsweredCount = if (answered) existing.answeredCount + 1 else existing.answeredCount

            val newStatus = when {
                existing.status == CustomerStatus.WAITING_LOCATION ||
                    existing.status == CustomerStatus.MEETING ||
                    existing.status == CustomerStatus.CANCELLED_VERBAL -> existing.status
                answered -> CustomerStatus.ANSWERED
                newAttempts >= settings.maxAttempts -> CustomerStatus.MAX_ATTEMPTS
                else -> CustomerStatus.NO_ANSWER
            }

            val latestTime = maxOf(existing.lastCallAt, callTimestamp)
            val updated = existing.copy(
                status = newStatus,
                attempts = newAttempts,
                answeredCount = newAnsweredCount,
                lastCallAt = latestTime,
                lastCallDurationSec = if (callTimestamp >= existing.lastCallAt) durationSec else existing.lastCallDurationSec,
                lastCallDirection = if (callTimestamp >= existing.lastCallAt) direction else existing.lastCallDirection,
                auditCallCount = if (settings.isAuditMode && direction == "OUTGOING") existing.auditCallCount + 1 else existing.auditCallCount,
                updatedAt = now
            )
            customerDao.update(updated)
            savedCustomer = updated
        } else {
            val initialAttempts = if (!answered) 1 else 0
            val initialAnswered = if (answered) 1 else 0
            val initialStatus = when {
                answered -> CustomerStatus.ANSWERED
                initialAttempts >= settings.maxAttempts -> CustomerStatus.MAX_ATTEMPTS
                else -> CustomerStatus.NO_ANSWER
            }

            val newItem = CustomerEntity(
                phone = resolvedPhone,
                normalizedPhone = normalized,
                status = initialStatus,
                attempts = initialAttempts,
                answeredCount = initialAnswered,
                lastCallAt = callTimestamp,
                lastCallDurationSec = durationSec,
                lastCallDirection = direction,
                auditCallCount = if (settings.isAuditMode && direction == "OUTGOING") 1 else 0,
                workDay = workDay,
                createdAt = now,
                updatedAt = now
            )
            val id = customerDao.insertIgnore(newItem)
            savedCustomer = if (id > 0) newItem.copy(id = id) else customerDao.getByNormalizedPhoneAndDay(normalized, workDay)
        }

        if (isLiveSession) {
            val (prevNum, nextNum) = resolveNeighbors(workDay, normalized)
            _overlayData.value?.let { cur ->
                _overlayData.value = cur.copy(
                    phone = resolvedPhone,
                    normalizedPhone = normalized,
                    customer = savedCustomer,
                    isInDatabase = savedCustomer != null,
                    direction = direction,
                    prevPhone = prevNum,
                    nextPhone = nextNum
                )
            }
            sequentialDialerManager.onCallEnded(normalized)
        }
    }

    private data class CallLogSnapshot(
        val number: String,
        val date: Long,
        val duration: Int,
        val type: Int
    )

    private fun queryCallLogEntriesSince(sinceMs: Long, limit: Int): List<CallLogSnapshot> {
        if (!PhoneUtils.hasPermission(context, Manifest.permission.READ_CALL_LOG)) return emptyList()
        val results = mutableListOf<CallLogSnapshot>()
        runCatching {
            val projection = arrayOf(
                CallLog.Calls.NUMBER,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
                CallLog.Calls.TYPE
            )
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                "${CallLog.Calls.DATE} >= ?",
                arrayOf(sinceMs.toString()),
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                while (cursor.moveToNext() && results.size < limit) {
                    val number = cursor.getString(0) ?: ""
                    val date = cursor.getLong(1)
                    val duration = cursor.getInt(2)
                    val type = cursor.getInt(3)
                    if (number.isNotBlank()) {
                        results.add(CallLogSnapshot(number, date, duration, type))
                    }
                }
            }
        }
        return results
    }

    private suspend fun resolveNeighbors(workDay: String, normalized: String): Pair<String, String> {
        if (normalized.isEmpty()) return "" to ""
        val list = customerDao.getActiveByWorkDayOldestFirst(workDay)
        val idx = list.indexOfFirst { it.normalizedPhone == normalized }
        if (idx < 0) return "" to ""
        val prev = if (idx > 0) list[idx - 1].phone else ""
        val next = if (idx < list.lastIndex) list[idx + 1].phone else ""
        return prev to next
    }

    private fun resolveLatestCallLogNumber(): String {
        val snap = queryCallLogEntriesSince(System.currentTimeMillis() - 60_000L, limit = 1).firstOrNull()
        return snap?.number?.let { PhoneUtils.formatDisplayPhone(it) } ?: ""
    }
}
