package com.routepulse.driver.call

import android.content.Context
import com.routepulse.driver.data.local.CustomerDao
import com.routepulse.driver.data.local.SettingsRepository
import com.routepulse.driver.data.model.CustomerEntity
import com.routepulse.driver.data.model.CustomerStatus
import com.routepulse.driver.util.PhoneUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SequentialState(
    val isActive: Boolean = false,
    val queueLabel: String = "",
    val currentIndex: Int = 0,
    val total: Int = 0,
    val currentPhone: String = "",
    val currentNormalizedPhone: String = "",
    val countdownSec: Int = 0,
    val isWaitingNextCall: Boolean = false
)

class SequentialDialerManager(
    private val context: Context,
    private val customerDao: CustomerDao,
    private val settingsRepository: SettingsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var queue: List<CustomerEntity> = emptyList()
    private var currentIndex: Int = 0
    private var countdownJob: Job? = null

    private val _state = MutableStateFlow(SequentialState())
    val state: StateFlow<SequentialState> = _state.asStateFlow()

    fun start(items: List<CustomerEntity>, label: String) {
        countdownJob?.cancel()
        val filtered = items.filter {
            it.status != CustomerStatus.DELIVERED && it.status != CustomerStatus.DELETED
        }
        if (filtered.isEmpty()) {
            stop()
            return
        }
        queue = filtered
        currentIndex = 0
        dialCurrent(label)
    }

    private fun dialCurrent(label: String = _state.value.queueLabel) {
        scope.launch {
            val settings = settingsRepository.current()
            while (currentIndex < queue.size) {
                val candidate = queue[currentIndex]
                val fresh = customerDao.getById(candidate.id)
                val isSkipped = fresh == null ||
                    fresh.status == CustomerStatus.DELIVERED ||
                    fresh.status == CustomerStatus.DELETED ||
                    fresh.normalizedPhone in settings.ignoredNumbers
                if (isSkipped) {
                    currentIndex++
                    continue
                }

                _state.value = SequentialState(
                    isActive = true,
                    queueLabel = label,
                    currentIndex = currentIndex + 1,
                    total = queue.size,
                    currentPhone = fresh.phone,
                    currentNormalizedPhone = fresh.normalizedPhone,
                    countdownSec = 0,
                    isWaitingNextCall = false
                )

                CallOverlayService.showSequentialBar(context)
                PhoneUtils.placeCall(context, fresh.phone)
                return@launch
            }
            stop()
        }
    }

    /**
     * Called once per completed call by CallStateTracker (guaranteed single firing).
     */
    fun onCallEnded(endedNormalizedPhone: String) {
        val current = _state.value
        if (!current.isActive) return
        if (current.currentNormalizedPhone != endedNormalizedPhone && endedNormalizedPhone.isNotEmpty()) {
            return
        }

        if (currentIndex + 1 >= queue.size) {
            stop()
            return
        }

        countdownJob?.cancel()
        countdownJob = scope.launch {
            val countdown = settingsRepository.current().sequentialCountdownSeconds.coerceIn(1, 10)
            for (sec in countdown downTo 1) {
                if (!_state.value.isActive) return@launch
                _state.value = _state.value.copy(
                    countdownSec = sec,
                    isWaitingNextCall = true
                )
                delay(1000L)
            }
            if (!_state.value.isActive) return@launch
            currentIndex++
            dialCurrent()
        }
    }

    fun skipToNext() {
        if (!_state.value.isActive) return
        countdownJob?.cancel()
        currentIndex++
        if (currentIndex >= queue.size) {
            stop()
        } else {
            dialCurrent()
        }
    }

    fun stop() {
        countdownJob?.cancel()
        queue = emptyList()
        currentIndex = 0
        _state.value = SequentialState()
        CallOverlayService.hideSequentialBarIfIdle(context)
    }
}
