package com.routepulse.driver

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import com.routepulse.driver.call.CallOverlayController
import com.routepulse.driver.call.CallStateTracker
import com.routepulse.driver.call.SequentialDialerManager
import com.routepulse.driver.data.local.AppDatabase
import com.routepulse.driver.data.local.SettingsRepository
import com.routepulse.driver.util.PhoneUtils

class RoutePulseApp : Application() {

    lateinit var database: AppDatabase
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var sequentialDialerManager: SequentialDialerManager
        private set

    lateinit var callStateTracker: CallStateTracker
        private set

    lateinit var callOverlayController: CallOverlayController
        private set

    private var isCallListenerRegistered = false
    private var legacyPhoneStateListener: PhoneStateListener? = null
    private var modernTelephonyCallback: TelephonyCallback? = null

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        sequentialDialerManager = SequentialDialerManager(
            context = this,
            customerDao = database.customerDao(),
            settingsRepository = settingsRepository
        )
        callStateTracker = CallStateTracker(
            context = this,
            customerDao = database.customerDao(),
            callHistoryDao = database.callHistoryDao(),
            settingsRepository = settingsRepository,
            sequentialDialerManager = sequentialDialerManager
        )
        callOverlayController = CallOverlayController(this)
        registerLiveCallStateListener()
    }

    /**
     * Event-driven live call state listener (zero polling, zero battery drain).
     * Supplements CallReceiver manifest broadcasts which Honor/MagicOS & Xiaomi
     * may throttle or delay on Android 12-15.
     */
    fun registerLiveCallStateListener() {
        if (isCallListenerRegistered) return
        if (!PhoneUtils.hasPermission(this, Manifest.permission.READ_PHONE_STATE)) return

        val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                registerModernCallback(tm)
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        if (!phoneNumber.isNullOrBlank()) {
                            callStateTracker.onOutgoingNumberBroadcast(phoneNumber)
                        }
                        callStateTracker.onTelephonyStateCode(state)
                    }
                }
                legacyPhoneStateListener = listener
                @Suppress("DEPRECATION")
                tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            }
            isCallListenerRegistered = true
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerModernCallback(tm: TelephonyManager) {
        val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(state: Int) {
                callStateTracker.onTelephonyStateCode(state)
            }
        }
        modernTelephonyCallback = cb
        tm.registerTelephonyCallback(mainExecutor, cb)
    }
}
