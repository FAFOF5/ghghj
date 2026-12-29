package com.routepulse.driver.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import com.routepulse.driver.RoutePulseApp

class CallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? RoutePulseApp ?: return
        when (intent.action) {
            Intent.ACTION_NEW_OUTGOING_CALL -> {
                val number = intent.getStringExtra(Intent.EXTRA_PHONE_NUMBER)
                if (!number.isNullOrBlank()) {
                    app.callStateTracker.onOutgoingNumberBroadcast(number)
                }
            }

            TelephonyManager.ACTION_PHONE_STATE_CHANGED -> {
                val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
                val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                app.callStateTracker.onTelephonyStateChanged(state, incomingNumber)
            }
        }
    }
}
