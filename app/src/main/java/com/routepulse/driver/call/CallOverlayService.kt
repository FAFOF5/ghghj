package com.routepulse.driver.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.routepulse.driver.MainActivity
import com.routepulse.driver.RoutePulseApp
import com.routepulse.driver.data.model.AppLanguage
import com.routepulse.driver.data.model.AppSettings
import com.routepulse.driver.data.model.CustomerStatus
import com.routepulse.driver.data.model.OverlayStartMode
import com.routepulse.driver.util.PhoneUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Ultra-lightweight floating call overlay using native Android Views directly in WindowManager.
 * - Zero Compose-in-WindowManager memory overhead => silky smooth and zero phone lag.
 * - Starts compact (small draggable pill) or expanded depending on user setting.
 * - Protects draft notes when a second call arrives (shows mini banner instead of overwriting).
 * - Automatically closes the instant the call ends.
 */
class CallOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private lateinit var app: RoutePulseApp

    private var rootView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var isExpanded: Boolean = false
    private var isCallOverlayVisible: Boolean = false
    private var isSequentialVisible: Boolean = false
    private var lastSessionId: String? = null
    private var currentSettings: AppSettings = AppSettings()
    private var isUserDismissedSession: String? = null

    private var contentContainer: LinearLayout? = null
    private var noteInputRef: EditText? = null
    private var seqTextRef: TextView? = null
    private var seqContainerRef: LinearLayout? = null
    private var callContainerRef: LinearLayout? = null
    private var lastRenderedKey: String = ""

    override fun onCreate() {
        super.onCreate()
        app = application as RoutePulseApp
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForegroundSafe()

        scope.launch {
            app.settingsRepository.settingsFlow.collectLatest { settings ->
                currentSettings = settings
                if (isCallOverlayVisible || isSequentialVisible) {
                    refreshOverlay(force = true)
                }
            }
        }

        scope.launch {
            app.callStateTracker.overlayData.collectLatest { data ->
                if (data == null) {
                    isCallOverlayVisible = false
                    lastSessionId = null
                    lastRenderedKey = ""
                    if (!isSequentialVisible) {
                        removeOverlayView()
                        stopSelf()
                    } else {
                        refreshOverlay(force = true)
                    }
                } else {
                    if (isUserDismissedSession == data.sessionId) return@collectLatest
                    if (data.sessionId != lastSessionId) {
                        lastSessionId = data.sessionId
                        isExpanded = currentSettings.overlayStartMode == OverlayStartMode.EXPANDED
                        lastRenderedKey = ""
                    }
                    if (isCallOverlayVisible) {
                        refreshOverlay(force = false)
                    }
                }
            }
        }

        scope.launch {
            app.sequentialDialerManager.state.collectLatest { seq ->
                isSequentialVisible = seq.isActive
                if (!seq.isActive && !isCallOverlayVisible) {
                    removeOverlayView()
                    stopSelf()
                } else if (seq.isActive && rootView != null) {
                    updateSequentialText(seq)
                } else if (seq.isActive) {
                    ensureOverlayView()
                    refreshOverlay(force = true)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW_CALL -> {
                if (!PhoneUtils.hasOverlayPermission(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                isCallOverlayVisible = true
                ensureOverlayView()
                refreshOverlay(force = true)
            }
            ACTION_HIDE_CALL -> {
                isCallOverlayVisible = false
                if (!isSequentialVisible) {
                    removeOverlayView()
                    stopSelf()
                } else {
                    refreshOverlay(force = true)
                }
            }
            ACTION_SHOW_SEQ -> {
                if (!PhoneUtils.hasOverlayPermission(this)) return START_NOT_STICKY
                isSequentialVisible = true
                ensureOverlayView()
                refreshOverlay(force = true)
            }
            ACTION_HIDE_SEQ_IF_IDLE -> {
                isSequentialVisible = false
                if (!isCallOverlayVisible) {
                    removeOverlayView()
                    stopSelf()
                } else {
                    refreshOverlay(force = true)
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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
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

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    private fun roundedBg(colorHex: String, radiusDp: Int = 14, strokeHex: String? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) {
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
        }

    private fun ensureOverlayView() {
        if (rootView != null) return

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }

        val seqBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val callBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        container.addView(seqBox)
        container.addView(callBox)

        seqContainerRef = seqBox
        callContainerRef = callBox
        contentContainer = container

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(76)
        }

        enableVerticalDrag(container, lp)

        rootView = container
        params = lp
        runCatching { windowManager.addView(container, lp) }
    }

    private fun enableVerticalDrag(view: View, lp: WindowManager.LayoutParams) {
        var initialY = 0
        var initialTouchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = lp.y
                    initialTouchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = (event.rawY - initialTouchY).toInt()
                    if (kotlin.math.abs(delta) > dp(6)) {
                        lp.y = (initialY + delta).coerceIn(dp(24), resources.displayMetrics.heightPixels - dp(120))
                        runCatching { windowManager.updateViewLayout(view, lp) }
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    private fun refreshOverlay(force: Boolean) {
        val callBox = callContainerRef ?: return
        val seqBox = seqContainerRef ?: return
        val isAr = currentSettings.language == AppLanguage.AR

        // Sequential dialing bar
        val seq = app.sequentialDialerManager.state.value
        if (seq.isActive) {
            seqBox.visibility = View.VISIBLE
            buildSequentialBar(seqBox, seq, isAr)
        } else {
            seqBox.visibility = View.GONE
            seqBox.removeAllViews()
            seqTextRef = null
        }

        // Call overlay card
        val data = app.callStateTracker.overlayData.value
        if (!isCallOverlayVisible || data == null) {
            callBox.visibility = View.GONE
            callBox.removeAllViews()
            noteInputRef = null
            return
        }

        // Avoid rebuilding EditText while user is typing (keeps cursor, keyboard, & draft smooth!)
        val renderKey = "${data.sessionId}|$isExpanded|${data.isInDatabase}|" +
            "${data.customer?.region}|${data.customer?.status}|${data.customer?.isUrgent}|" +
            "${data.secondaryIncomingPhone}|${currentSettings.language}"
        if (!force && renderKey == lastRenderedKey) {
            return
        }
        lastRenderedKey = renderKey

        callBox.visibility = View.VISIBLE
        callBox.removeAllViews()
        noteInputRef = null

        // Focusable only when expanded so keyboard works smoothly for notes
        params?.let { lp ->
            val desiredFlags = if (isExpanded) {
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            }
            if (lp.flags != desiredFlags) {
                lp.flags = desiredFlags
                rootView?.let { runCatching { windowManager.updateViewLayout(it, lp) } }
            }
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#EE0F172A", 16, "#334155")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutDirection = if (isAr) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        // Secondary incoming call non-intrusive mini banner (does NOT overwrite current notes!)
        val secondary = data.secondaryIncomingPhone
        if (!secondary.isNullOrBlank()) {
            val banner = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#B45309", 10)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            banner.addView(TextView(this).apply {
                text = if (isAr) "اتصال ثانٍ: $secondary (ملاحظاتك محمية)" else "2nd call: $secondary (notes safe)"
                setTextColor(Color.WHITE)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            banner.addView(TextView(this).apply {
                text = "✕"
                setTextColor(Color.WHITE)
                textSize = 13f
                setPadding(dp(8), 0, dp(2), 0)
                setOnClickListener { app.callStateTracker.dismissSecondaryBanner() }
            })
            card.addView(banner)
        }

        // Header row (always visible in both compact and expanded modes)
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val phoneCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        phoneCol.addView(TextView(this).apply {
            text = data.phone
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
        })

        val customer = data.customer
        val subLine = if (data.isInDatabase && customer != null) {
            val regionLabel = customer.region.ifBlank { if (isAr) "بدون منطقة" else "No region" }
            if (isAr) {
                "محاولة ${customer.attempts}/${currentSettings.maxAttempts} • $regionLabel"
            } else {
                "Attempt ${customer.attempts}/${currentSettings.maxAttempts} • $regionLabel"
            }
        } else {
            currentSettings.newNumberLabel
        }

        phoneCol.addView(TextView(this).apply {
            text = subLine
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
        })

        headerRow.addView(phoneCol)

        // Expand / Collapse toggle button
        headerRow.addView(makeChipButton(
            label = if (isExpanded) (if (isAr) "تصغير" else "Min") else (if (isAr) "توسيع" else "Open"),
            bgHex = "#1E293B",
            textColorHex = "#38BDF8"
        ) {
            isExpanded = !isExpanded
            refreshOverlay(force = true)
        })

        // Close button for current session
        headerRow.addView(makeChipButton(
            label = "✕",
            bgHex = "#7F1D1D",
            textColorHex = "#FFFFFF"
        ) {
            isUserDismissedSession = data.sessionId
            isCallOverlayVisible = false
            if (!isSequentialVisible) {
                removeOverlayView()
                stopSelf()
            } else {
                refreshOverlay(force = true)
            }
        })

        // Tapping header toggles expand/collapse smoothly
        phoneCol.setOnClickListener {
            isExpanded = !isExpanded
            refreshOverlay(force = true)
        }

        card.addView(headerRow)

        // If compact mode and number is not added yet, show quick add button
        if (!isExpanded && !data.isInDatabase) {
            val addBtn = makeFullButton(
                label = if (isAr) "+ إضافة للقائمة الآن" else "+ Add to list now",
                bgHex = "#059669"
            ) {
                scope.launch {
                    app.callStateTracker.addActiveCallCustomer()
                    isExpanded = true
                    refreshOverlay(force = true)
                }
            }
            card.addView(addBtn)
        }

        if (isExpanded) {
            // Note row with Save + Clear Note buttons
            val noteRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }

            val noteInput = EditText(this).apply {
                hint = if (isAr) "اكتب ملاحظة (رقم طلب، سعر، عند الباب...)" else "Write note..."
                setHintTextColor(Color.parseColor("#64748B"))
                setTextColor(Color.WHITE)
                textSize = 13f
                setText(data.draftNote)
                setSelection(text.length)
                background = roundedBg("#1E293B", 10, "#334155")
                setPadding(dp(10), dp(8), dp(10), dp(8))
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        app.callStateTracker.updateDraftNote(s?.toString() ?: "")
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            noteInputRef = noteInput
            noteRow.addView(noteInput)

            noteRow.addView(makeChipButton(
                label = if (isAr) "حفظ" else "Save",
                bgHex = "#0284C7",
                textColorHex = "#FFFFFF"
            ) {
                val txt = noteInput.text?.toString() ?: ""
                scope.launch {
                    app.callStateTracker.saveNoteOnActive(txt)
                    Toast.makeText(
                        this@CallOverlayService,
                        if (isAr) "تم حفظ الملاحظة" else "Note saved",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            })

            noteRow.addView(makeChipButton(
                label = if (isAr) "تصفير" else "Clear",
                bgHex = "#334155",
                textColorHex = "#FCA5A5"
            ) {
                noteInput.setText("")
                scope.launch { app.callStateTracker.clearNoteOnActive() }
            })

            card.addView(noteRow)

            // Quick status row
            val statusRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }

            statusRow.addView(makeEqualActionButton(
                label = if (isAr) "مستعجل" else "Urgent",
                bgHex = if (customer?.isUrgent == true) "#F59E0B" else "#78350F"
            ) {
                scope.launch {
                    app.callStateTracker.toggleUrgentOnActive()
                    refreshOverlay(force = true)
                }
            })
            statusRow.addView(makeEqualActionButton(
                label = if (isAr) "بيرسل موقع" else "Location",
                bgHex = "#0369A1"
            ) {
                scope.launch {
                    app.callStateTracker.updateStatusOnActive(CustomerStatus.WAITING_LOCATION)
                    toast(if (isAr) "بانتظار الموقع" else "Waiting location")
                }
            })
            statusRow.addView(makeEqualActionButton(
                label = if (isAr) "يقابلني" else "Meeting",
                bgHex = "#4F46E5"
            ) {
                scope.launch {
                    app.callStateTracker.updateStatusOnActive(CustomerStatus.MEETING)
                    toast(if (isAr) "مقابلة" else "Meeting")
                }
            })
            statusRow.addView(makeEqualActionButton(
                label = if (isAr) "كنسل" else "Cancel",
                bgHex = "#B91C1C"
            ) {
                scope.launch {
                    app.callStateTracker.updateStatusOnActive(CustomerStatus.CANCELLED_VERBAL)
                    toast(if (isAr) "كنسل شفهياً" else "Cancelled")
                }
            })
            card.addView(statusRow)

            // Region quick selector
            if (currentSettings.regions.isNotEmpty()) {
                card.addView(TextView(this).apply {
                    text = if (isAr) "تعيين المنطقة:" else "Assign region:"
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 11f
                    setPadding(0, dp(8), 0, dp(4))
                })

                val scroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                }
                val regionRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                currentSettings.regions.forEach { region ->
                    val selected = customer?.region == region
                    regionRow.addView(makeChipButton(
                        label = region,
                        bgHex = if (selected) "#10B981" else "#1E293B",
                        textColorHex = if (selected) "#FFFFFF" else "#E2E8F0"
                    ) {
                        scope.launch {
                            app.callStateTracker.assignRegionToActive(region)
                            toast(if (isAr) "المنطقة: $region" else "Region: $region")
                            refreshOverlay(force = true)
                        }
                    })
                }
                scroll.addView(regionRow)
                card.addView(scroll)
            }

            // Bottom quick action row (Delivered + Ignore)
            val bottomRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            bottomRow.addView(makeEqualActionButton(
                label = if (isAr) "تم التسليم" else "Delivered",
                bgHex = "#0D9488"
            ) {
                scope.launch {
                    app.callStateTracker.updateStatusOnActive(CustomerStatus.DELIVERED)
                    toast(if (isAr) "تم التسليم وإزالته من القائمة" else "Marked delivered")
                }
            })
            bottomRow.addView(makeEqualActionButton(
                label = if (isAr) "تجاهل الرقم" else "Ignore",
                bgHex = "#475569"
            ) {
                scope.launch {
                    app.settingsRepository.addIgnoredNumber(data.normalizedPhone)
                    toast(if (isAr) "تم تجاهل الرقم" else "Number ignored")
                    isCallOverlayVisible = false
                    if (!isSequentialVisible) {
                        removeOverlayView()
                        stopSelf()
                    } else {
                        refreshOverlay(force = true)
                    }
                }
            })
            card.addView(bottomRow)
        }

        callBox.addView(card)
    }

    private fun buildSequentialBar(seqBox: LinearLayout, seq: SequentialState, isAr: Boolean) {
        seqBox.removeAllViews()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#E60284C7", 14)
            setPadding(dp(12), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
            layoutDirection = if (isAr) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val label = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        seqTextRef = label
        updateSequentialText(seq)
        bar.addView(label)

        bar.addView(makeChipButton(
            label = if (isAr) "تخطي" else "Skip",
            bgHex = "#0369A1",
            textColorHex = "#FFFFFF"
        ) {
            app.sequentialDialerManager.skipToNext()
        })

        bar.addView(makeChipButton(
            label = if (isAr) "إيقاف" else "Stop",
            bgHex = "#DC2626",
            textColorHex = "#FFFFFF"
        ) {
            app.sequentialDialerManager.stop()
        })

        seqBox.addView(bar)
    }

    private fun updateSequentialText(seq: SequentialState) {
        val isAr = currentSettings.language == AppLanguage.AR
        seqTextRef?.text = if (seq.isWaitingNextCall) {
            if (isAr) "التالي خلال ${seq.countdownSec}ث (${seq.currentIndex}/${seq.total})"
            else "Next in ${seq.countdownSec}s (${seq.currentIndex}/${seq.total})"
        } else {
            if (isAr) "متتابع ${seq.currentIndex}/${seq.total} • ${seq.currentPhone}"
            else "Auto ${seq.currentIndex}/${seq.total} • ${seq.currentPhone}"
        }
    }

    private fun makeChipButton(
        label: String,
        bgHex: String,
        textColorHex: String,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.parseColor(textColorHex))
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = roundedBg(bgHex, 10)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginStart = dp(4)
            marginEnd = dp(2)
        }
        setOnClickListener { onClick() }
    }

    private fun makeEqualActionButton(
        label: String,
        bgHex: String,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = roundedBg(bgHex, 9)
        setPadding(dp(6), dp(7), dp(6), dp(7))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(2)
            marginEnd = dp(2)
        }
        setOnClickListener { onClick() }
    }

    private fun makeFullButton(
        label: String,
        bgHex: String,
        onClick: () -> Unit
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = roundedBg(bgHex, 10)
        setPadding(dp(10), dp(8), dp(10), dp(8))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun removeOverlayView() {
        rootView?.let {
            runCatching { windowManager.removeView(it) }
        }
        rootView = null
        params = null
        callContainerRef = null
        seqContainerRef = null
        noteInputRef = null
        seqTextRef = null
    }

    override fun onDestroy() {
        removeOverlayView()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "routepulse_overlay_channel"
        private const val NOTIF_ID = 1001
        private const val ACTION_SHOW_CALL = "com.routepulse.driver.SHOW_CALL"
        private const val ACTION_HIDE_CALL = "com.routepulse.driver.HIDE_CALL"
        private const val ACTION_SHOW_SEQ = "com.routepulse.driver.SHOW_SEQ"
        private const val ACTION_HIDE_SEQ_IF_IDLE = "com.routepulse.driver.HIDE_SEQ_IF_IDLE"

        fun showCallOverlay(context: Context) {
            if (!PhoneUtils.hasOverlayPermission(context)) return
            val intent = Intent(context, CallOverlayService::class.java).apply {
                action = ACTION_SHOW_CALL
            }
            startSafe(context, intent)
        }

        fun hideCallOverlay(context: Context) {
            val intent = Intent(context, CallOverlayService::class.java).apply {
                action = ACTION_HIDE_CALL
            }
            runCatching { context.startService(intent) }
        }

        fun showSequentialBar(context: Context) {
            if (!PhoneUtils.hasOverlayPermission(context)) return
            val intent = Intent(context, CallOverlayService::class.java).apply {
                action = ACTION_SHOW_SEQ
            }
            startSafe(context, intent)
        }

        fun hideSequentialBarIfIdle(context: Context) {
            val intent = Intent(context, CallOverlayService::class.java).apply {
                action = ACTION_HIDE_SEQ_IF_IDLE
            }
            runCatching { context.startService(intent) }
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
