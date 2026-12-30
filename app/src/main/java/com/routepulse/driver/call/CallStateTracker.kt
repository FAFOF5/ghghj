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
    val direction: String = "OUTGOING"
)

/**
 * Single-Call State Machine v2.1:
 * 1. Prevents double/triple counting via unique sessionId + CallHistoryDao timestamp deduplication.
 * 2. Fixes Honor / MagicOS / Android 10-15 outgoing call overlay: ALWAYS displays the floating
 *    overlay immediately on OFFHOOK / RINGING even if Android omits the phone number initially,
 *    then refreshes the phone number once available from CallLog.
 * 3. Protects active call note-taking by locking the overlay on the first active call so a
 *    second incoming call NEVER destroys or replaces the user's draft notes.
 * 4. Keeps overlay open for a 10-second grace countdown after call ends (cancelled immediately
 *    if the user touches or types in the overlay, plus an explicit X close button).
 * 5. Tracks workDay rollover at 2:00 AM without deleting previous days' records.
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
                    // SECOND INCOMING CALL while user is already on an active call!
                    // NEVER replace or wipe the active call overlay — show a mini banner instead.
                    if (formatted.isNotBlank() && normalized != activeSessionNormalized) {
                        _overlayData.value = _overlayData.value?.copy(
                            secondaryIncomingPhone = formatted
                        )
                    }
                    return
                }

                // Ignore blacklisted numbers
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
                            .ifBlank { resolveLatestCallLogNumber() }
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

                // Clear active session immediately so duplicate IDLE broadcasts cannot fire twice
                activeSessionId = null
                activeSessionPhone = ""
                activeSessionNormalized = ""
                activeSessionStartedAt = 0L
                activeSessionWasOffhook = false
                pendingOutgoingNumber = ""

                // Persist any unsaved draft note right away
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

                // Trigger 10-second auto-close grace countdown inside the overlay
                if (_overlayData.value != null && settings.overlayEnabled) {
                    _overlayData.value = _overlayData.value?.copy(isCallEnded = true)
                    CallOverlayService.startPostCallAutoClose(context)
                } else {
                    _overlayData.value = null
                    CallOverlayService.hideCallOverlay(context)
                }

                // Record exact call result ONCE after short delay so CallLog finishes committing
                if (finishedSessionId != null) {
                    scope.launch {
                        delay(500L)
                        recordCallResultOnce(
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
            direction = direction
        )

        // ALWAYS show overlay on Honor / Android 10+ even if phone string arrives a second later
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
        _overlayData.value = current.copy(
            phone = phone,
            normalizedPhone = normalized,
            customer = existing,
            isInDatabase = existing != null && existing.status != CustomerStatus.DELETED,
            draftNote = if (current.draftNote.isEmpty()) (existing?.note ?: "") else current.draftNote,
            direction = direction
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

    private suspend fun recordCallResultOnce(
        fallbackPhone: String,
        fallbackNormalized: String,
        startedAt: Long,
        direction: String
    ) {
        val settings = settingsRepository.current()
        val logEntry = queryLatestCallLogSince(startedAt - 5_000L)

        val resolvedPhone = (logEntry?.number?.takeIf { it.isNotBlank() } ?: fallbackPhone)
            .let { PhoneUtils.formatDisplayPhone(it) }
        val normalized = PhoneUtils.normalizePhone(resolvedPhone).ifEmpty { fallbackNormalized }
        if (normalized.isEmpty()) return
        if (normalized in settings.ignoredNumbers) return

        val callTimestamp = logEntry?.date ?: startedAt
        val durationSec = logEntry?.duration ?: 0
        val answered = durationSec > 0
        val workDay = DateUtils.workDayKeyFor(callTimestamp)

        // Strict deduplication check: NEVER count the exact same call twice!
        val alreadyLogged = callHistoryDao.countNearTimestamp(normalized, callTimestamp, windowMs = 10_000L) > 0
        if (alreadyLogged) {
            sequentialDialerManager.onCallEnded(normalized)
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
                sequentialDialerManager.onCallEnded(normalized)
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

            val updated = existing.copy(
                status = newStatus,
                attempts = newAttempts,
                answeredCount = newAnsweredCount,
                lastCallAt = callTimestamp,
                lastCallDurationSec = durationSec,
                lastCallDirection = direction,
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
                workDay = workDay,
                createdAt = now,
                updatedAt = now
            )
            val id = customerDao.insertIgnore(newItem)
            savedCustomer = if (id > 0) newItem.copy(id = id) else customerDao.getByNormalizedPhoneAndDay(normalized, workDay)
        }

        // Populate the resolved phone number inside the post-call overlay (fixes Honor/MagicOS!)
        _overlayData.value?.let { cur ->
            _overlayData.value = cur.copy(
                phone = resolvedPhone,
                normalizedPhone = normalized,
                customer = savedCustomer,
                isInDatabase = savedCustomer != null,
                direction = direction
            )
        }

        sequentialDialerManager.onCallEnded(normalized)
    }

    private data class CallLogSnapshot(
        val number: String,
        val date: Long,
        val duration: Int
    )

    private fun queryLatestCallLogSince(sinceMs: Long): CallLogSnapshot? {
        if (!PhoneUtils.hasPermission(context, Manifest.permission.READ_CALL_LOG)) return null
        return runCatching {
            val projection = arrayOf(
                CallLog.Calls.NUMBER,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION
            )
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                "${CallLog.Calls.DATE} >= ?",
                arrayOf(sinceMs.toString()),
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val number = cursor.getString(0) ?: ""
                    val date = cursor.getLong(1)
                    val duration = cursor.getInt(2)
                    CallLogSnapshot(number, date, duration)
                } else null
            }
        }.getOrNull()
    }

    private fun resolveLatestCallLogNumber(): String {
        val snap = queryLatestCallLogSince(System.currentTimeMillis() - 60_000L)
        return snap?.number?.let { PhoneUtils.formatDisplayPhone(it) } ?: ""
    }
}
