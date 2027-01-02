package com.routepulse.driver.call

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import com.routepulse.driver.RoutePulseApp
import com.routepulse.driver.data.model.AppLanguage
import com.routepulse.driver.data.model.AppSettings
import com.routepulse.driver.data.model.CustomerStatus
import com.routepulse.driver.data.model.OverlayStartMode
import com.routepulse.driver.util.PhoneUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Direct WindowManager Floating Overlay Controller (v2.2).
 *
 * Why this exists:
 * On Android 12-15 (especially Honor MagicOS, Xiaomi HyperOS, Huawei EMUI),
 * calling startForegroundService() from a background BroadcastReceiver can be
 * silently blocked by ForegroundServiceStartNotAllowedException.
 * By drawing directly via WindowManager on the main thread when SYSTEM_ALERT_WINDOW
 * is granted, the floating call overlay appears reliably on every Android phone
 * even if the OS blocks background foreground-service starts.
 */
class CallOverlayController(private val app: RoutePulseApp) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var isExpanded: Boolean = false
    private var isCallOverlayVisible: Boolean = false
    private var isSequentialVisible: Boolean = false
    private var lastSessionId: String? = null
    private var currentSettings: AppSettings = AppSettings()
    private var isUserDismissedSession: String? = null

    private var autoCloseJob: Job? = null
    private var autoCloseTextRef: TextView? = null
    private var seqTextRef: TextView? = null
    private var seqContainerRef: LinearLayout? = null
    private var callContainerRef: LinearLayout? = null
    private var lastRenderedKey: String = ""

    init {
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
                    cancelAutoClose()
                    isCallOverlayVisible = false
                    lastSessionId = null
                    lastRenderedKey = ""
                    if (!isSequentialVisible) {
                        removeOverlayView()
                    } else {
                        refreshOverlay(force = true)
                    }
                } else {
                    if (isUserDismissedSession == data.sessionId) return@collectLatest
                    if (data.sessionId != lastSessionId) {
                        cancelAutoClose()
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
                } else if (seq.isActive && rootView != null) {
                    updateSequentialText(seq)
                } else if (seq.isActive && PhoneUtils.hasOverlayPermission(app)) {
                    ensureOverlayView(showErrorToast = false)
                    refreshOverlay(force = true)
                }
            }
        }
    }

    fun showCallOverlay(showErrorToast: Boolean = false) {
        mainHandler.post {
            if (!PhoneUtils.hasOverlayPermission(app)) {
                if (showErrorToast) {
                    toast("يرجى تفعيل إذن العرض فوق التطبيقات أولاً")
                }
                return@post
            }
            cancelAutoClose()
            isCallOverlayVisible = true
            val ok = ensureOverlayView(showErrorToast = showErrorToast)
            if (ok) {
                refreshOverlay(force = true)
            }
        }
    }

    fun startPostCallAutoClose(seconds: Int = 10) {
        mainHandler.post {
            if (!PhoneUtils.hasOverlayPermission(app)) return@post
            isCallOverlayVisible = true
            val ok = ensureOverlayView(showErrorToast = false)
            if (ok) {
                refreshOverlay(force = true)
                startAutoCloseCountdown(seconds)
            }
        }
    }

    fun hideCallOverlay() {
        mainHandler.post {
            cancelAutoClose()
            isCallOverlayVisible = false
            if (!isSequentialVisible) {
                removeOverlayView()
            } else {
                refreshOverlay(force = true)
            }
        }
    }

    fun showSequentialBar() {
        mainHandler.post {
            if (!PhoneUtils.hasOverlayPermission(app)) return@post
            isSequentialVisible = true
            if (ensureOverlayView(showErrorToast = false)) {
                refreshOverlay(force = true)
            }
        }
    }

    fun hideSequentialBarIfIdle() {
        mainHandler.post {
            isSequentialVisible = false
            if (!isCallOverlayVisible) {
                removeOverlayView()
            } else {
                refreshOverlay(force = true)
            }
        }
    }

    /**
     * One-tap diagnostic button in Settings so drivers can instantly verify
     * that WindowManager can draw over other apps on Honor/Xiaomi/Samsung.
     */
    fun showTestOverlay() {
        app.callStateTracker.showTestOverlaySession()
        showCallOverlay(showErrorToast = true)
        startPostCallAutoClose(10)
    }

    private fun startAutoCloseCountdown(seconds: Int) {
        autoCloseJob?.cancel()
        autoCloseJob = scope.launch {
            val isAr = currentSettings.language == AppLanguage.AR
            for (sec in seconds downTo 1) {
                autoCloseTextRef?.visibility = View.VISIBLE
                autoCloseTextRef?.text = if (isAr) {
                    "تُغلق تلقائياً خلال ${sec}ث (المس للإبقاء)"
                } else {
                    "Auto-closing in ${sec}s (tap to keep)"
                }
                delay(1000L)
            }
            dismissCallOverlayNow()
        }
    }

    private fun cancelAutoClose() {
        autoCloseJob?.cancel()
        autoCloseJob = null
        autoCloseTextRef?.visibility = View.GONE
    }

    private fun dismissCallOverlayNow() {
        cancelAutoClose()
        app.callStateTracker.clearOverlayData()
        isCallOverlayVisible = false
        if (!isSequentialVisible) {
            removeOverlayView()
        } else {
            refreshOverlay(force = true)
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            app.resources.displayMetrics
        ).toInt()

    private fun roundedBg(colorHex: String, radiusDp: Int = 14, strokeHex: String? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.parseColor(colorHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) {
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
        }

    private fun ensureOverlayView(showErrorToast: Boolean): Boolean {
        if (rootView != null) return true

        val container = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }

        val seqBox = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val callBox = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        container.addView(seqBox)
        container.addView(callBox)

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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(72)
        }

        enableVerticalDragAndCancelTimer(container, lp)

        return try {
            windowManager.addView(container, lp)
            seqContainerRef = seqBox
            callContainerRef = callBox
            rootView = container
            params = lp
            true
        } catch (t: Throwable) {
            if (showErrorToast) {
                toast("تعذر فتح النافذة العائمة: ${t.javaClass.simpleName}")
            }
            false
        }
    }

    private fun enableVerticalDragAndCancelTimer(view: View, lp: WindowManager.LayoutParams) {
        var initialY = 0
        var initialTouchY = 0f
        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                cancelAutoClose()
                initialY = lp.y
                initialTouchY = event.rawY
                false
            } else if (event.action == MotionEvent.ACTION_MOVE) {
                val delta = (event.rawY - initialTouchY).toInt()
                if (kotlin.math.abs(delta) > dp(6)) {
                    lp.y = (initialY + delta).coerceIn(
                        dp(24),
                        app.resources.displayMetrics.heightPixels - dp(120)
                    )
                    runCatching { windowManager.updateViewLayout(view, lp) }
                    true
                } else false
            } else false
        }
    }

    private fun refreshOverlay(force: Boolean) {
        val callBox = callContainerRef ?: return
        val seqBox = seqContainerRef ?: return
        val isAr = currentSettings.language == AppLanguage.AR

        val seq = app.sequentialDialerManager.state.value
        if (seq.isActive) {
            seqBox.visibility = View.VISIBLE
            buildSequentialBar(seqBox, seq, isAr)
        } else {
            seqBox.visibility = View.GONE
            seqBox.removeAllViews()
            seqTextRef = null
        }

        val data = app.callStateTracker.overlayData.value
        if (!isCallOverlayVisible || data == null) {
            callBox.visibility = View.GONE
            callBox.removeAllViews()
            autoCloseTextRef = null
            return
        }

        val renderKey = "${data.sessionId}|$isExpanded|${data.phone}|${data.isInDatabase}|" +
            "${data.customer?.region}|${data.customer?.status}|${data.customer?.isUrgent}|" +
            "${data.secondaryIncomingPhone}|${data.isCallEnded}|${currentSettings.language}|${data.prevPhone}|${data.nextPhone}"
        if (!force && renderKey == lastRenderedKey) {
            return
        }
        lastRenderedKey = renderKey

        callBox.visibility = View.VISIBLE
        callBox.removeAllViews()
        autoCloseTextRef = null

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

        val card = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#F00F172A", 16, "#38BDF8")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutDirection = if (isAr) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        // Auto-close countdown banner (shown after call ends until user touches or closes)
        val autoCloseBanner = TextView(app).apply {
            setTextColor(Color.parseColor("#FCD34D"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            visibility = if (autoCloseJob != null && data.isCallEnded) View.VISIBLE else View.GONE
            setPadding(0, 0, 0, dp(4))
        }
        autoCloseTextRef = autoCloseBanner
        card.addView(autoCloseBanner)

        // Secondary incoming call protection banner
        val secondary = data.secondaryIncomingPhone
        if (!secondary.isNullOrBlank()) {
            val banner = LinearLayout(app).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#B45309", 10)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            banner.addView(TextView(app).apply {
                text = if (isAr) "اتصال ثانٍ: $secondary (ملاحظاتك محمية)" else "2nd call: $secondary (notes safe)"
                setTextColor(Color.WHITE)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            banner.addView(TextView(app).apply {
                text = "✕"
                setTextColor(Color.WHITE)
                textSize = 13f
                setPadding(dp(8), 0, dp(2), 0)
                setOnClickListener {
                    cancelAutoClose()
                    app.callStateTracker.dismissSecondaryBanner()
                }
            })
            card.addView(banner)
        }

        // Header row
        val headerRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val phoneCol = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val displayTitle = data.phone.ifBlank {
            if (isAr) "جاري التقاط الرقم..." else "Detecting number..."
        }

        phoneCol.addView(TextView(app).apply {
            text = displayTitle
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
        })

        val customer = data.customer
        val subLine = if (data.isInDatabase && customer != null) {
            val regionLabel = customer.region.ifBlank { if (isAr) "بدون منطقة" else "No region" }
            val dir = if (data.direction == "INCOMING") (if (isAr) "وارد • " else "Incoming • ") else ""
            if (isAr) {
                "${dir}محاولة ${customer.attempts}/${currentSettings.maxAttempts} • $regionLabel"
            } else {
                "${dir}Attempt ${customer.attempts}/${currentSettings.maxAttempts} • $regionLabel"
            }
        } else {
            currentSettings.newNumberLabel
        }

        phoneCol.addView(TextView(app).apply {
            text = subLine
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
        })

        headerRow.addView(phoneCol)

        if (!isExpanded && data.phone.isNotBlank()) {
            headerRow.addView(makeChipButton(
                label = if (isAr) "واتساب" else "WA",
                bgHex = "#059669",
                textColorHex = "#FFFFFF"
            ) {
                cancelAutoClose()
                val firstMsg = currentSettings.whatsappScenarios.firstOrNull()?.message ?: ""
                PhoneUtils.openWhatsApp(app, data.phone, firstMsg, currentSettings.whatsappTarget)
            })
        }

        headerRow.addView(makeChipButton(
            label = if (isExpanded) (if (isAr) "تصغير" else "Min") else (if (isAr) "توسيع" else "Open"),
            bgHex = "#1E293B",
            textColorHex = "#38BDF8"
        ) {
            cancelAutoClose()
            isExpanded = !isExpanded
            refreshOverlay(force = true)
        })

        headerRow.addView(makeChipButton(
            label = "✕",
            bgHex = "#7F1D1D",
            textColorHex = "#FFFFFF"
        ) {
            isUserDismissedSession = data.sessionId
            dismissCallOverlayNow()
        })

        phoneCol.setOnClickListener {
            cancelAutoClose()
            isExpanded = !isExpanded
            refreshOverlay(force = true)
        }

        card.addView(headerRow)

        if (!isExpanded && !data.isInDatabase && data.phone.isNotBlank()) {
            card.addView(makeFullButton(
                label = if (isAr) "+ إضافة للقائمة الآن" else "+ Add to list now",
                bgHex = "#059669"
            ) {
                cancelAutoClose()
                scope.launch {
                    app.callStateTracker.addActiveCallCustomer()
                    isExpanded = true
                    refreshOverlay(force = true)
                }
            })
        }

        if (isExpanded) {
            if (data.prevPhone.isNotBlank() || data.nextPhone.isNotBlank()) {
                val adjRow = LinearLayout(app).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }
                if (data.prevPhone.isNotBlank()) {
                    adjRow.addView(makeEqualActionButton(
                        label = if (isAr) "السابق: ${data.prevPhone}" else "Prev: ${data.prevPhone}",
                        bgHex = "#1E293B"
                    ) {
                        cancelAutoClose()
                        copyPhoneToClipboard(data.prevPhone, isAr)
                    })
                }
                if (data.nextPhone.isNotBlank()) {
                    adjRow.addView(makeEqualActionButton(
                        label = if (isAr) "التالي: ${data.nextPhone}" else "Next: ${data.nextPhone}",
                        bgHex = "#1E293B"
                    ) {
                        cancelAutoClose()
                        copyPhoneToClipboard(data.nextPhone, isAr)
                    })
                }
                card.addView(adjRow)
            }

            val noteRow = LinearLayout(app).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }

            val noteInput = EditText(app).apply {
                hint = if (isAr) "اكتب ملاحظة..." else "Write note..."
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
                        cancelAutoClose()
                        app.callStateTracker.updateDraftNote(s?.toString() ?: "")
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            noteRow.addView(noteInput)

            noteRow.addView(makeChipButton(
                label = if (isAr) "حفظ" else "Save",
                bgHex = "#0284C7",
                textColorHex = "#FFFFFF"
            ) {
                cancelAutoClose()
                val txt = noteInput.text?.toString() ?: ""
                scope.launch {
                    app.callStateTracker.saveNoteOnActive(txt)
                    toast(if (isAr) "تم حفظ الملاحظة" else "Note saved")
                }
            })

            noteRow.addView(makeChipButton(
                label = if (isAr) "تصفير" else "Clear",
                bgHex = "#334155",
                textColorHex = "#FCA5A5"
            ) {
                cancelAutoClose()
                noteInput.setText("")
                scope.launch { app.callStateTracker.clearNoteOnActive() }
            })

            card.addView(noteRow)

            val statusRow = LinearLayout(app).apply {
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
                cancelAutoClose()
                scope.launch {
                    app.callStateTracker.toggleUrgentOnActive()
                    refreshOverlay(force = true)
                }
            })
            statusRow.addView(makeEqualActionButton(
                label = if (isAr) "بيرسل موقع" else "Location",
                bgHex = "#0369A1"
            ) {
                cancelAutoClose()
                scope.launch {
                    app.callStateTracker.updateStatusOnActive(CustomerStatus.WAITING_LOCATION)
                    toast(if (isAr) "بانتظار الموقع" else "Waiting location")
                }
            })
            statusRow.addView(makeEqualActionButton(
                label = if (isAr) "يقابلني" else "Meeting",
                bgHex = "#4F46E5"
            ) {
                cancelAutoClose()
                scope.launch {
                    app.callStateTracker.updateStatusOnActive(CustomerStatus.MEETING)
                    toast(if (isAr) "مقابلة" else "Meeting")
                }
            })
            statusRow.addView(makeEqualActionButton(
                label = if (isAr) "كنسل" else "Cancel",
                bgHex = "#B91C1C"
            ) {
                cancelAutoClose()
                scope.launch {
                    app.callStateTracker.updateStatusOnActive(CustomerStatus.CANCELLED_VERBAL)
                    toast(if (isAr) "كنسل شفهياً" else "Cancelled")
                }
            })
            card.addView(statusRow)

            if (currentSettings.regions.isNotEmpty()) {
                card.addView(TextView(app).apply {
                    text = if (isAr) "تعيين المنطقة:" else "Assign region:"
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 11f
                    setPadding(0, dp(8), 0, dp(4))
                })

                val scroll = HorizontalScrollView(app).apply {
                    isHorizontalScrollBarEnabled = false
                }
                val regionRow = LinearLayout(app).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                currentSettings.regions.forEach { region ->
                    val selected = customer?.region == region
                    regionRow.addView(makeChipButton(
                        label = region,
                        bgHex = if (selected) "#10B981" else "#1E293B",
                        textColorHex = if (selected) "#FFFFFF" else "#E2E8F0"
                    ) {
                        cancelAutoClose()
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

            val bottomRow = LinearLayout(app).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            if (data.phone.isNotBlank()) {
                bottomRow.addView(makeEqualActionButton(
                    label = if (isAr) "واتساب" else "WhatsApp",
                    bgHex = "#059669"
                ) {
                    cancelAutoClose()
                    val firstMsg = currentSettings.whatsappScenarios.firstOrNull()?.message ?: ""
                    PhoneUtils.openWhatsApp(app, data.phone, firstMsg, currentSettings.whatsappTarget)
                })
            }
            bottomRow.addView(makeEqualActionButton(
                label = if (isAr) "تم التسليم" else "Delivered",
                bgHex = "#0D9488"
            ) {
                cancelAutoClose()
                scope.launch {
                    app.callStateTracker.updateStatusOnActive(CustomerStatus.DELIVERED)
                    toast(if (isAr) "تم التسليم وإزالته من القائمة" else "Marked delivered")
                }
            })
            bottomRow.addView(makeEqualActionButton(
                label = if (isAr) "تجاهل" else "Ignore",
                bgHex = "#475569"
            ) {
                cancelAutoClose()
                scope.launch {
                    if (data.normalizedPhone.isNotEmpty()) {
                        app.settingsRepository.addIgnoredNumber(data.normalizedPhone)
                        toast(if (isAr) "تم تجاهل الرقم" else "Number ignored")
                    }
                    dismissCallOverlayNow()
                }
            })
            card.addView(bottomRow)
        }

        callBox.addView(card)
    }

    private fun buildSequentialBar(seqBox: LinearLayout, seq: SequentialState, isAr: Boolean) {
        seqBox.removeAllViews()
        val bar = LinearLayout(app).apply {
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

        val label = TextView(app).apply {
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
    ): TextView = TextView(app).apply {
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
    ): TextView = TextView(app).apply {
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
    ): TextView = TextView(app).apply {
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

    private fun copyPhoneToClipboard(phone: String, isAr: Boolean) {
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("phone", phone))
        toast(if (isAr) "تم نسخ الرقم: $phone" else "Copied: $phone")
    }

    private fun toast(msg: String) {
        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
    }

    private fun removeOverlayView() {
        cancelAutoClose()
        rootView?.let {
            runCatching { windowManager.removeView(it) }
        }
        rootView = null
        params = null
        callContainerRef = null
        seqContainerRef = null
        autoCloseTextRef = null
        seqTextRef = null
    }
}
