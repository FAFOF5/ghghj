package com.routepulse.driver.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.routepulse.driver.MainActivity
import com.routepulse.driver.RoutePulseApp
import com.routepulse.driver.util.PhoneUtils

/**
 * Lightweight Foreground Keep-Alive Service (v2.2).
 * All actual WindowManager drawing is handled directly by [CallOverlayController]
 * so the overlay works even on Honor/Xiaomi/Huawei when background
 * startForegroundService() calls are throttled or blocked.
 */
class CallOverlayService : Service() {

    private lateinit var app: RoutePulseApp

    override fun onCreate() {
        super.onCreate()
        app = application as RoutePulseApp
        createNotificationChannel()
        startForegroundSafe()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafe()
        when (intent?.action) {
            ACTION_SHOW_CALL -> app.callOverlayController.showCallOverlay()
            ACTION_POST_CALL_AUTOCLOSE -> app.callOverlayController.startPostCallAutoClose(10)
            ACTION_HIDE_CALL -> {
                app.callOverlayController.hideCallOverlay()
                if (!app.sequentialDialerManager.state.value.isActive) {
                    stopSelf()
                }
            }
            ACTION_SHOW_SEQ -> app.callOverlayController.showSequentialBar()
            ACTION_HIDE_SEQ_IF_IDLE -> {
                app.callOverlayController.hideSequentialBarIfIdle()
                if (app.callStateTracker.overlayData.value == null) {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundSafe() {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("RoutePulse")
            .setContentText("Active call assistant")
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        }.onFailure {
            runCatching { startForeground(NOTIF_ID, notif) }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "RoutePulse Call Assistant",
                NotificationManager.IMPORTANCE_LOW
            )
            channel.setShowBadge(false)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "routepulse_overlay_channel"
        private const val NOTIF_ID = 1001
        private const val ACTION_SHOW_CALL = "com.routepulse.driver.SHOW_CALL"
        private const val ACTION_POST_CALL_AUTOCLOSE = "com.routepulse.driver.POST_CALL_AUTOCLOSE"
        private const val ACTION_HIDE_CALL = "com.routepulse.driver.HIDE_CALL"
        private const val ACTION_SHOW_SEQ = "com.routepulse.driver.SHOW_SEQ"
        private const val ACTION_HIDE_SEQ_IF_IDLE = "com.routepulse.driver.HIDE_SEQ_IF_IDLE"

        fun showCallOverlay(context: Context) {
            val app = context.applicationContext as? RoutePulseApp
            app?.callOverlayController?.showCallOverlay()
            if (!PhoneUtils.hasOverlayPermission(context)) return
            startSafe(context, Intent(context, CallOverlayService::class.java).apply {
                action = ACTION_SHOW_CALL
            })
        }

        fun startPostCallAutoClose(context: Context) {
            val app = context.applicationContext as? RoutePulseApp
            app?.callOverlayController?.startPostCallAutoClose(10)
            if (!PhoneUtils.hasOverlayPermission(context)) return
            startSafe(context, Intent(context, CallOverlayService::class.java).apply {
                action = ACTION_POST_CALL_AUTOCLOSE
            })
        }

        fun hideCallOverlay(context: Context) {
            val app = context.applicationContext as? RoutePulseApp
            app?.callOverlayController?.hideCallOverlay()
            runCatching {
                context.startService(Intent(context, CallOverlayService::class.java).apply {
                    action = ACTION_HIDE_CALL
                })
            }
        }

        fun showSequentialBar(context: Context) {
            val app = context.applicationContext as? RoutePulseApp
            app?.callOverlayController?.showSequentialBar()
            if (!PhoneUtils.hasOverlayPermission(context)) return
            startSafe(context, Intent(context, CallOverlayService::class.java).apply {
                action = ACTION_SHOW_SEQ
            })
        }

        fun hideSequentialBarIfIdle(context: Context) {
            val app = context.applicationContext as? RoutePulseApp
            app?.callOverlayController?.hideSequentialBarIfIdle()
            runCatching {
                context.startService(Intent(context, CallOverlayService::class.java).apply {
                    action = ACTION_HIDE_SEQ_IF_IDLE
                })
            }
        }

        private fun startSafe(context: Context, intent: Intent) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }
}
