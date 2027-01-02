package com.routepulse.driver.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.routepulse.driver.RoutePulseApp
import com.routepulse.driver.call.SequentialState
import com.routepulse.driver.data.model.AppLanguage
import com.routepulse.driver.data.model.AppSettings
import com.routepulse.driver.data.model.AppThemeMode
import com.routepulse.driver.data.model.CustomerEntity
import com.routepulse.driver.data.model.CustomerStatus
import com.routepulse.driver.data.model.MainTab
import com.routepulse.driver.data.model.SortOrder
import com.routepulse.driver.util.DateUtils
import com.routepulse.driver.util.PhoneUtils
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class UndoEvent(
    val message: String,
    val undoAction: suspend () -> Unit
)

data class SummaryStats(
    val activeTotal: Int = 0,
    val noAnswer: Int = 0,
    val answered: Int = 0,
    val waitingLocation: Int = 0,
    val meeting: Int = 0,
    val cancelled: Int = 0,
    val maxAttempts: Int = 0,
    val delivered: Int = 0,
    val deleted: Int = 0,
    val repeated: Int = 0
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as RoutePulseApp
    private val customerDao = app.database.customerDao()
    private val callHistoryDao = app.database.callHistoryDao()
    private val settingsRepo = app.settingsRepository
    private val sequentialDialer = app.sequentialDialerManager

    val settings: StateFlow<AppSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    private val _selectedWorkDay = MutableStateFlow(DateUtils.currentWorkDayKey())
    val selectedWorkDay: StateFlow<String> = _selectedWorkDay.asStateFlow()

    val availableWorkDays: StateFlow<List<String>> = customerDao.observeAvailableWorkDays()
        .map { days ->
            val today = DateUtils.currentWorkDayKey()
            (listOf(today) + days).distinct().sortedDescending()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), listOf(DateUtils.currentWorkDayKey()))

    val allCustomers: StateFlow<List<CustomerEntity>> = _selectedWorkDay
        .flatMapLatest { day -> customerDao.observeByWorkDay(day) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sequentialState: StateFlow<SequentialState> = sequentialDialer.state

    private val _selectedTab = MutableStateFlow(MainTab.ALL)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    private val _selectedRegion = MutableStateFlow("")
    val selectedRegion: StateFlow<String> = _selectedRegion.asStateFlow()

    private val _regionAttemptFilter = MutableStateFlow(-1)
    val regionAttemptFilter: StateFlow<Int> = _regionAttemptFilter.asStateFlow()

    private val _noAnswerAttemptFilter = MutableStateFlow(-1)
    val noAnswerAttemptFilter: StateFlow<Int> = _noAnswerAttemptFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _urgentOnly = MutableStateFlow(false)
    val urgentOnly: StateFlow<Boolean> = _urgentOnly.asStateFlow()

    private val _undoEvents = MutableSharedFlow<UndoEvent>()
    val undoEvents: SharedFlow<UndoEvent> = _undoEvents.asSharedFlow()

    val summaryStats: StateFlow<SummaryStats> = combine(allCustomers, settings) { list, cfg ->
        val active = list.filter {
            it.status != CustomerStatus.DELIVERED &&
                it.status != CustomerStatus.DELETED &&
                !(cfg.autoHideMaxAttempts && it.status == CustomerStatus.MAX_ATTEMPTS)
        }
        SummaryStats(
            activeTotal = active.size,
            noAnswer = list.count { it.status == CustomerStatus.NO_ANSWER },
            answered = list.count { it.status == CustomerStatus.ANSWERED },
            waitingLocation = list.count { it.status == CustomerStatus.WAITING_LOCATION },
            meeting = list.count { it.status == CustomerStatus.MEETING },
            cancelled = list.count { it.status == CustomerStatus.CANCELLED_VERBAL },
            maxAttempts = list.count { it.status == CustomerStatus.MAX_ATTEMPTS },
            delivered = list.count { it.status == CustomerStatus.DELIVERED },
            deleted = list.count { it.status == CustomerStatus.DELETED },
            repeated = list.count {
                it.status != CustomerStatus.DELIVERED &&
                    it.status != CustomerStatus.DELETED &&
                    it.auditCallCount >= 2
            }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SummaryStats())

    private data class FilterState(
        val tab: MainTab,
        val region: String,
        val regionAttempt: Int,
        val noAnswerAttempt: Int,
        val query: String,
        val urgentOnly: Boolean
    )

    private val filterFlow = combine(
        _selectedTab,
        _selectedRegion,
        _regionAttemptFilter,
        _noAnswerAttemptFilter,
        _searchQuery,
        _urgentOnly
    ) { arr ->
        FilterState(
            tab = arr[0] as MainTab,
            region = arr[1] as String,
            regionAttempt = arr[2] as Int,
            noAnswerAttempt = arr[3] as Int,
            query = arr[4] as String,
            urgentOnly = arr[5] as Boolean
        )
    }

    val filteredCustomers: StateFlow<List<CustomerEntity>> =
        combine(allCustomers, settings, filterFlow) { list, cfg, f ->
            val q = f.query.trim().lowercase()

            val byTab = when (f.tab) {
                MainTab.ALL -> list.filter {
                    it.status != CustomerStatus.DELIVERED &&
                        it.status != CustomerStatus.DELETED &&
                        !(cfg.autoHideMaxAttempts && it.status == CustomerStatus.MAX_ATTEMPTS)
                }

                MainTab.REGIONS -> list.filter { item ->
                    val isActive = item.status != CustomerStatus.DELIVERED &&
                        item.status != CustomerStatus.DELETED &&
                        !(cfg.autoHideMaxAttempts && item.status == CustomerStatus.MAX_ATTEMPTS)
                    val matchRegion = f.region.isEmpty() || item.region == f.region
                    val matchAttempt = when (f.regionAttempt) {
                        -1 -> true
                        else -> item.attempts == f.regionAttempt
                    }
                    isActive && matchRegion && matchAttempt
                }

                MainTab.NO_ANSWER -> list.filter { item ->
                    val matchStatus = item.status == CustomerStatus.NO_ANSWER ||
                        (item.status == CustomerStatus.MAX_ATTEMPTS && !cfg.autoHideMaxAttempts && f.noAnswerAttempt == item.attempts)
                    val matchAttempt = when (f.noAnswerAttempt) {
                        -1 -> item.status == CustomerStatus.NO_ANSWER
                        else -> item.attempts == f.noAnswerAttempt && matchStatus
                    }
                    matchAttempt
                }

                MainTab.ANSWERED -> list.filter { it.status == CustomerStatus.ANSWERED }
                MainTab.WAITING_LOCATION -> list.filter { it.status == CustomerStatus.WAITING_LOCATION }
                MainTab.MEETING -> list.filter { it.status == CustomerStatus.MEETING }
                MainTab.CANCELLED -> list.filter { it.status == CustomerStatus.CANCELLED_VERBAL }
                MainTab.MAX_ATTEMPTS -> list.filter { it.status == CustomerStatus.MAX_ATTEMPTS }
                MainTab.REPEATED -> list.filter {
                    it.status != CustomerStatus.DELIVERED &&
                        it.status != CustomerStatus.DELETED &&
                        it.auditCallCount >= 2
                }
                MainTab.ARCHIVE -> list.filter {
                    it.status == CustomerStatus.DELIVERED || it.status == CustomerStatus.DELETED
                }
            }

            val filtered = byTab.filter { item ->
                val matchUrgent = !f.urgentOnly || item.isUrgent
                val matchQuery = q.isEmpty() ||
                    item.phone.lowercase().contains(q) ||
                    item.normalizedPhone.contains(q) ||
                    item.region.lowercase().contains(q) ||
                    item.note.lowercase().contains(q) ||
                    item.name.lowercase().contains(q)
                matchUrgent && matchQuery
            }
            when (cfg.sortOrder) {
                SortOrder.OLDEST_FIRST -> filtered.sortedWith(
                    compareByDescending<CustomerEntity> { it.isUrgent }
                        .thenBy { it.lastCallAt }
                        .thenBy { it.createdAt }
                )
                SortOrder.NEWEST_FIRST -> filtered.sortedWith(
                    compareByDescending<CustomerEntity> { it.isUrgent }
                        .thenByDescending { it.updatedAt }
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun selectWorkDay(workDay: String) {
        _selectedWorkDay.value = workDay
    }

    fun selectTab(tab: MainTab) {
        _selectedTab.value = tab
    }

    fun selectRegion(region: String) {
        _selectedRegion.value = region
    }

    fun selectRegionAttempt(attempt: Int) {
        _regionAttemptFilter.value = attempt
    }

    fun selectNoAnswerAttempt(attempt: Int) {
        _noAnswerAttemptFilter.value = attempt
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleUrgentFilter() {
        _urgentOnly.value = !_urgentOnly.value
    }

    fun addNumbersBulk(rawText: String, defaultRegion: String, onDone: (Int) -> Unit) {
        viewModelScope.launch {
            val extracted = PhoneUtils.extractNumbersFromText(rawText)
            val now = System.currentTimeMillis()
            val day = _selectedWorkDay.value
            var added = 0
            extracted.forEach { display ->
                val norm = PhoneUtils.normalizePhone(display)
                if (norm.isEmpty()) return@forEach
                val existing = customerDao.getByNormalizedPhoneAndDay(norm, day)
                if (existing == null) {
                    val id = customerDao.insertIgnore(
                        CustomerEntity(
                            phone = display,
                            normalizedPhone = norm,
                            region = defaultRegion,
                            status = CustomerStatus.NEW,
                            attempts = 0,
                            workDay = day,
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                    if (id > 0) added++
                }
            }
            onDone(added)
        }
    }

    fun toggleUrgent(item: CustomerEntity) {
        viewModelScope.launch {
            customerDao.update(item.copy(isUrgent = !item.isUrgent, updatedAt = System.currentTimeMillis()))
        }
    }

    fun assignRegion(item: CustomerEntity, region: String) {
        viewModelScope.launch {
            customerDao.update(item.copy(region = region, updatedAt = System.currentTimeMillis()))
        }
    }

    fun saveNote(item: CustomerEntity, note: String) {
        viewModelScope.launch {
            customerDao.update(item.copy(note = note.trim(), updatedAt = System.currentTimeMillis()))
        }
    }

    fun clearNote(item: CustomerEntity, snackMessage: String) {
        val oldNote = item.note
        if (oldNote.isEmpty()) return
        viewModelScope.launch {
            customerDao.clearNote(item.id)
            _undoEvents.emit(
                UndoEvent(snackMessage) {
                    customerDao.update(item.copy(note = oldNote, updatedAt = System.currentTimeMillis()))
                }
            )
        }
    }

    fun setStatus(item: CustomerEntity, status: CustomerStatus, snackMessage: String? = null) {
        val previousStatus = item.status
        val isToggleOff = (status == CustomerStatus.WAITING_LOCATION ||
            status == CustomerStatus.MEETING ||
            status == CustomerStatus.CANCELLED_VERBAL) && item.status == status
        val effectiveStatus = if (isToggleOff) {
            when {
                item.answeredCount > 0 -> CustomerStatus.ANSWERED
                item.attempts > 0 -> CustomerStatus.NO_ANSWER
                else -> CustomerStatus.NEW
            }
        } else status

        viewModelScope.launch {
            if (effectiveStatus == CustomerStatus.DELIVERED || effectiveStatus == CustomerStatus.DELETED) {
                customerDao.moveToArchive(item.id, effectiveStatus, previousStatus.name)
            } else {
                customerDao.update(item.copy(status = effectiveStatus, updatedAt = System.currentTimeMillis()))
            }

            if (snackMessage != null) {
                _undoEvents.emit(
                    UndoEvent(snackMessage) {
                        customerDao.restoreFromArchive(item.id, previousStatus)
                    }
                )
            }
        }
    }

    fun restoreFromArchive(item: CustomerEntity, snackMessage: String) {
        viewModelScope.launch {
            val restoreStatus = runCatching {
                CustomerStatus.valueOf(item.deletedFromStatus)
            }.getOrDefault(
                if (item.answeredCount > 0) CustomerStatus.ANSWERED else CustomerStatus.NO_ANSWER
            )
            customerDao.restoreFromArchive(item.id, restoreStatus)
            _undoEvents.emit(
                UndoEvent(snackMessage) {
                    customerDao.moveToArchive(item.id, item.status, restoreStatus.name)
                }
            )
        }
    }

    fun deleteForever(item: CustomerEntity) {
        viewModelScope.launch {
            customerDao.deleteById(item.id)
        }
    }

    fun emptyArchive() {
        viewModelScope.launch {
            customerDao.clearArchiveForDay(_selectedWorkDay.value)
        }
    }

    fun ignoreNumber(item: CustomerEntity) {
        viewModelScope.launch {
            settingsRepo.addIgnoredNumber(item.normalizedPhone)
            customerDao.moveToArchive(item.id, CustomerStatus.DELETED, item.status.name)
        }
    }

    fun removeIgnoredNumber(normalizedPhone: String) {
        viewModelScope.launch {
            settingsRepo.removeIgnoredNumber(normalizedPhone)
            val deleted = customerDao.getDeletedByNormalizedPhone(normalizedPhone)
            if (deleted != null) {
                val restoreStatus = runCatching {
                    CustomerStatus.valueOf(deleted.deletedFromStatus)
                }.getOrDefault(
                    if (deleted.answeredCount > 0) CustomerStatus.ANSWERED else CustomerStatus.NO_ANSWER
                )
                customerDao.restoreFromArchive(deleted.id, restoreStatus)
            }
        }
    }

    fun toggleAuditMode() {
        viewModelScope.launch {
            val next = !settings.value.isAuditMode
            settingsRepo.setAuditMode(next)
        }
    }

    fun saveWorkDayNote(workDay: String, note: String) {
        viewModelScope.launch {
            settingsRepo.saveWorkDayNote(workDay, note)
        }
    }

    fun saveSettings(newSettings: AppSettings) {
        viewModelScope.launch {
            settingsRepo.save(newSettings)
        }
    }

    fun setLanguage(lang: AppLanguage) {
        viewModelScope.launch { settingsRepo.setLanguage(lang) }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { settingsRepo.setThemeMode(mode) }
    }

    fun startNewDay() {
        viewModelScope.launch {
            sequentialDialer.stop()
            customerDao.deleteByWorkDay(_selectedWorkDay.value)
            callHistoryDao.deleteAll()
        }
    }

    fun startSequentialCalling(label: String) {
        val list = filteredCustomers.value
        sequentialDialer.start(list, label)
    }

    fun skipSequential() = sequentialDialer.skipToNext()

    fun stopSequential() = sequentialDialer.stop()
}
