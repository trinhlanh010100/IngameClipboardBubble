package com.example.ingameclipboardbubble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs

class BubbleService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: FrameLayout? = null
    private var bubbleLabel: TextView? = null
    private var statusLed: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val touchSlop by lazy { (12 * resources.displayMetrics.density).toInt() }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isCollapsed = false
    private var collapsedHorizontal = false
    private var collapsedOnBottom = false
    private var expandedWidth = 0
    private var expandedHeight = 0
    private var lastStatusColor = COLOR_IDLE
    private var quickPanel: QuickPanelOverlay? = null
    private var dismissTarget: TextView? = null
    private var edgeHandle: TextView? = null
    private val autoDim = Runnable { bubble?.alpha = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getInt(KEY_DIM_OPACITY, 28).coerceIn(5, 80) / 100f }
    private val autoHideBubble = Runnable { hideBubbleToHandle() }
    private val resetStatus = Runnable {
        setBubbleColor(COLOR_IDLE)
        scheduleAutomaticVisualTimers()
    }
    private val autoCollapse = Runnable { collapseBubble() }

    private val captureResultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_SETTINGS_CHANGED) {
                val hidden = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getBoolean(KEY_BUBBLE_HIDDEN, false)
                if (hidden) {
                    hideEdgeHandle()
                    if (bubble == null) showEdgeHandle() else showEdgeHandle()
                } else if (bubble == null) {
                    showBubble()
                } else {
                    hideEdgeHandle()
                    applyBubbleSettings()
                }
                return
            }
            val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
            val feedbackMode = prefs.getString(KEY_FEEDBACK_MODE, FEEDBACK_BOTH) ?: FEEDBACK_BOTH
            if (intent?.action == ACTION_LED_FEEDBACK) {
                if ((feedbackMode == FEEDBACK_BOTH || feedbackMode == FEEDBACK_LED) &&
                    prefs.getBoolean(KEY_LED_ENABLED, true)) {
                    setBubbleColor(COLOR_IDLE)
                    mainHandler.removeCallbacks(resetStatus)
                    mainHandler.postDelayed(resetStatus, STATUS_DISPLAY_MS)
                }
                return
            }
            val status = intent?.getStringExtra(EXTRA_CAPTURE_STATUS) ?: return
            val color = when (status) {
                STATUS_SAVED, STATUS_COPIED -> COLOR_SAVED
                STATUS_DUPLICATE -> COLOR_DUPLICATE
                STATUS_UNAVAILABLE -> COLOR_INFO
                STATUS_EMPTY -> COLOR_IDLE
                else -> COLOR_FAILED
            }
            if (feedbackMode == FEEDBACK_BOTH || feedbackMode == FEEDBACK_LED) setBubbleColor(color)
            if (feedbackMode == FEEDBACK_BOTH || feedbackMode == FEEDBACK_TEXT) {
                val message = when (status) {
                    STATUS_SAVED -> "Đã lưu nội dung từ clipboard."
                    STATUS_COPIED -> "Đã sao chép nội dung."
                    STATUS_DUPLICATE -> "Nội dung đã tồn tại."
                    STATUS_EMPTY -> "Clipboard không có văn bản."
                    STATUS_UNAVAILABLE -> "Không thể truy cập clipboard lúc này. ICB chưa lưu dữ liệu."
                    else -> "Không thể lưu nội dung clipboard."
                }
                Toast.makeText(this@BubbleService, message, Toast.LENGTH_SHORT).show()
            }
            mainHandler.removeCallbacks(resetStatus)
            mainHandler.removeCallbacks(autoCollapse)
            mainHandler.postDelayed(resetStatus, STATUS_DISPLAY_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_BUBBLE_RUNNING, true).apply()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val filter = IntentFilter().apply {
            addAction(ACTION_CAPTURE_RESULT)
            addAction(ACTION_SETTINGS_CHANGED)
            addAction(ACTION_LED_FEEDBACK)
        }
        ContextCompat.registerReceiver(
            this, captureResultReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )
        if (getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getBoolean(KEY_BUBBLE_HIDDEN, false)) showEdgeHandle() else showBubble()
        broadcastServiceState(bubble != null || edgeHandle != null)
    }

    private fun broadcastServiceState(running: Boolean) {
        sendBroadcast(Intent(ACTION_SERVICE_STATE_CHANGED).setPackage(packageName)
            .putExtra(EXTRA_SERVICE_RUNNING, running))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Clipboard Bubble", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 10, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("Clipboard Bubble đang hoạt động")
            .setContentText("Chạm 1 lần lưu; chạm 2 lần mở tác vụ; giữ yên mở danh sách; giữ + kéo di chuyển.")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun isLandscapeNow(): Boolean =
        resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    private fun positionXKey(): String = if (isLandscapeNow()) KEY_BUBBLE_X_LANDSCAPE else KEY_BUBBLE_X_PORTRAIT
    private fun positionYKey(): String = if (isLandscapeNow()) KEY_BUBBLE_Y_LANDSCAPE else KEY_BUBBLE_Y_PORTRAIT

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun defaultBubbleY(settings: android.content.SharedPreferences): Int {
        val ratio = if (settings.getBoolean(KEY_ONE_HAND, false)) 0.72f else 0.35f
        return (resources.displayMetrics.heightPixels * ratio).toInt()
    }


    private fun bubbleBackground(): GradientDrawable {
        val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
        val shape = prefs.getString(KEY_BUBBLE_SHAPE, SHAPE_ROUND) ?: SHAPE_ROUND
        val color = prefs.getInt(KEY_BUBBLE_COLOR, COLOR_BUBBLE_DEFAULT)
        return GradientDrawable().apply {
            when (shape) {
                SHAPE_SQUARE -> cornerRadius = dp(12).toFloat()
                SHAPE_SOFT -> cornerRadius = dp(22).toFloat()
                else -> this.shape = GradientDrawable.OVAL
            }
            setColor(color)
            setStroke(dp(1), 0x99FFFFFF.toInt())
        }
    }

    private fun ledBackground(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(dp(1), Color.WHITE)
    }

    private fun setBubbleColor(color: Int) {
        lastStatusColor = color
        statusLed?.background = ledBackground(color)
        statusLed?.visibility = if (getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getBoolean(KEY_LED_ENABLED, true)) View.VISIBLE else View.GONE
    }

    private fun showBubble() {
        if (bubble != null) return
        val settings = getSharedPreferences(BUBBLE_PREFS, Context.MODE_PRIVATE)
        if (settings.getBoolean(KEY_BUBBLE_HIDDEN, false)) { showEdgeHandle(); return }
        hideEdgeHandle()
        val size = settings.getInt(KEY_BUBBLE_SIZE, 54).coerceIn(42, 80)
        val opacity = settings.getInt(KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100) / 100f
        expandedWidth = dp(size)
        expandedHeight = dp(size)

        val container = FrameLayout(this).apply {
            background = bubbleBackground()
            alpha = opacity
            elevation = dp(12).toFloat()
            contentDescription = "Clipboard Bubble"
        }
        val label = TextView(this).apply {
            text = settings.getString(KEY_BUBBLE_ICON, "▣") ?: "▣"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        container.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val led = View(this).apply {
            background = ledBackground(COLOR_IDLE)
            elevation = dp(3).toFloat()
        }
        container.addView(led, FrameLayout.LayoutParams(dp(11), dp(11), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(2)
            marginEnd = dp(2)
        })
        bubble = container
        bubbleLabel = label
        statusLed = led
        setBubbleColor(COLOR_IDLE)

        val params = WindowManager.LayoutParams(
            expandedWidth, expandedHeight,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = settings.getInt(positionXKey(), settings.getInt(KEY_BUBBLE_X, (resources.displayMetrics.widthPixels - width - dp(12))))
            y = settings.getInt(positionYKey(), settings.getInt(KEY_BUBBLE_Y, defaultBubbleY(settings)))
        }
        layoutParams = params

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var secondTapCandidate = false
        var singleTapPending = false
        var downAt = 0L
        val handler = Handler(mainLooper)
        val doubleTapTimeoutMs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getInt(KEY_DOUBLE_TAP_WINDOW_MS, 220).coerceIn(150, 400).toLong()
        val singleTap = Runnable {
            singleTapPending = false
            val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
            val guarded = prefs.getBoolean(KEY_TOUCH_GUARD, false)
            val heldMs = System.currentTimeMillis() - downAt
            if (!guarded || heldMs >= TOUCH_GUARD_MIN_MS) {
                if (prefs.getBoolean(KEY_BUBBLE_HAPTIC, false)) {
                    container.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                // Keep clipboard read on the service main looper, matching the last tested working implementation.
                openCapture()
            }
            if (isCollapsed) expandBubble()
            scheduleAutomaticVisualTimers()
        }

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    cancelAutomaticVisualTimers()
                    secondTapCandidate = singleTapPending
                    if (secondTapCandidate) {
                        handler.removeCallbacks(singleTap)
                        singleTapPending = false
                    }
                    downAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isBubbleLocked()) return@setOnTouchListener true
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                        handler.removeCallbacks(singleTap)
                        singleTapPending = false
                        showDismissTarget()
                        val screenWidth = resources.displayMetrics.widthPixels
                        val screenHeight = resources.displayMetrics.heightPixels
                        params.x = (startX + dx).coerceIn(0, (screenWidth - params.width).coerceAtLeast(0))
                        params.y = (startY + dy).coerceIn(0, (screenHeight - params.height).coerceAtLeast(0))
                        try { windowManager.updateViewLayout(container, params) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.action == MotionEvent.ACTION_UP && moved) {
                        if (isOverDismissTarget(event.rawX, event.rawY)) hideBubbleTemporarily() else {
                            hideDismissTarget()
                            saveBubblePosition(params)
                            if (!isCollapsed) scheduleAutomaticVisualTimers()
                        }
                    } else if (event.action == MotionEvent.ACTION_CANCEL) {
                        hideDismissTarget()
                    }
                    if (event.action == MotionEvent.ACTION_UP && !moved) {
                        mainHandler.removeCallbacks(autoCollapse)
                        val heldDurationMs = (System.currentTimeMillis() - downAt).coerceAtLeast(0L)
                        if (BubbleGestureClassifier.shouldOpenManager(
                                heldDurationMs, moved, android.view.ViewConfiguration.getLongPressTimeout()
                            )) {
                            handler.removeCallbacks(singleTap)
                            singleTapPending = false
                            openManager()
                        } else if (secondTapCandidate) {
                            handler.removeCallbacks(singleTap)
                            singleTapPending = false
                            if (isCollapsed) expandBubble()
                            openQuickActions()
                        } else {
                            singleTapPending = true
                            handler.postDelayed(singleTap, doubleTapTimeoutMs)
                        }
                    }
                    true
                }
                else -> true
            }
        }

        try {
            windowManager.addView(container, params)
            if (getMode() == MODE_EDGE) collapseBubble()
            scheduleAutomaticVisualTimers()
        } catch (_: Exception) {
            bubble = null
            stopSelf()
        }
    }

    private fun getMode(): String =
        getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getString(KEY_BUBBLE_MODE, MODE_SMART) ?: MODE_SMART

    private fun isBubbleLocked(): Boolean =
        getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getBoolean(KEY_BUBBLE_LOCKED, false)

    private fun saveBubblePosition(params: WindowManager.LayoutParams) {
        getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).edit()
             .putInt(KEY_BUBBLE_X, params.x).putInt(KEY_BUBBLE_Y, params.y)
            .putInt(positionXKey(), params.x).putInt(positionYKey(), params.y).apply()
    }

    private fun scheduleAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapse)
        if (getMode() != MODE_SMART && getMode() != MODE_EDGE) return
        val seconds = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getInt(KEY_SMART_DELAY_SECONDS, 120).coerceAtLeast(0)
        if (seconds > 0) mainHandler.postDelayed(autoCollapse, seconds * 1000L)
    }

    private fun cancelAutomaticVisualTimers() {
        mainHandler.removeCallbacks(autoCollapse)
        mainHandler.removeCallbacks(autoDim)
        mainHandler.removeCallbacks(autoHideBubble)
        bubble?.alpha = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getInt(KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100) / 100f
        bubble?.visibility = if (getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getBoolean(KEY_BUBBLE_HIDDEN, false)) View.GONE else View.VISIBLE
    }

    private fun scheduleAutomaticVisualTimers() {
        cancelAutomaticVisualTimers()
        val p = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
        if (getMode() == MODE_SMART || getMode() == MODE_EDGE) scheduleAutoCollapse()
        if (p.getBoolean(KEY_AUTO_DIM_ENABLED, false)) {
            val seconds = p.getInt(KEY_AUTO_DIM_SECONDS, 30).coerceAtLeast(0)
            if (seconds > 0) mainHandler.postDelayed(autoDim, seconds * 1000L)
        }
        if (p.getBoolean(KEY_AUTO_HIDE_BUBBLE_ENABLED, false)) {
            val seconds = p.getInt(KEY_AUTO_HIDE_BUBBLE_SECONDS, 300).coerceAtLeast(0)
            if (seconds > 0) mainHandler.postDelayed(autoHideBubble, seconds * 1000L)
        }
    }

    private fun showDismissTarget() {
        if (dismissTarget != null) return
        val v = TextView(this).apply {
            text = "×"; textSize = 34f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFE5484D.toInt()); setStroke(dp(2), Color.WHITE) }
        }
        val lp = WindowManager.LayoutParams(dp(64), dp(64), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(48) }
        try { windowManager.addView(v, lp); dismissTarget = v } catch (_: Exception) { dismissTarget = null }
    }

    private fun hideDismissTarget() { dismissTarget?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }; dismissTarget = null }
    private fun isOverDismissTarget(x: Float, y: Float): Boolean {
        val w = resources.displayMetrics.widthPixels; val h = resources.displayMetrics.heightPixels
        return x in (w / 2f - dp(44))..(w / 2f + dp(44)) && y >= h - dp(112)
    }
    /** Dragging the bubble onto X is an explicit user stop, not a hide action. */
    private fun hideBubbleTemporarily() {
        hideDismissTarget()
        cancelAutomaticVisualTimers()
        // Dropping the bubble on the explicit stop target resets the remembered capture folder.
        Store.setDefaultCaptureGroupId(this, Store.UNCATEGORIZED_ID)
        getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_BUBBLE_HIDDEN, false)
            .putBoolean(KEY_BUBBLE_RUNNING, false)
            .apply()
        quickPanel?.dismiss()
        quickPanel = null
        stopSelf()
    }

    /** Automatic hide keeps the foreground service alive and leaves a tiny non-focusable edge handle. */
    private fun getEdgeHandlePositionMode(prefs: android.content.SharedPreferences): String {
        if (!prefs.contains(KEY_EDGE_HANDLE_POSITION_MODE) && prefs.contains("edge_handle_right")) {
            val legacyMode = if (prefs.getBoolean("edge_handle_right", false)) "right" else "left"
            prefs.edit().putString(KEY_EDGE_HANDLE_POSITION_MODE, legacyMode).apply()
            return legacyMode
        }
        return prefs.getString(KEY_EDGE_HANDLE_POSITION_MODE, "auto") ?: "auto"
    }

    private fun hideBubbleToHandle() {
        if (bubble == null) return
        cancelAutomaticVisualTimers()
        val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val bubbleParams = layoutParams
        val bubbleCenterX = bubbleParams?.let { it.x + it.width / 2 } ?: screenWidth
        val bubbleCenterY = bubbleParams?.let { it.y + it.height / 2 } ?: screenHeight / 2
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val distanceLeft = bubbleCenterX
        val distanceRight = screenWidth - bubbleCenterX
        val distanceTop = bubbleCenterY
        val distanceBottom = screenHeight - bubbleCenterY
        // Portrait keeps the familiar side handle. Landscape chooses the nearest edge,
        // allowing a horizontal handle near the top/bottom so it does not look like an eye.
        val horizontal = landscape && minOf(distanceTop, distanceBottom) < minOf(distanceLeft, distanceRight)
        val onRight = distanceRight <= distanceLeft
        val onBottom = distanceBottom <= distanceTop
        val handleWidth = dp(prefs.getInt(KEY_EDGE_HANDLE_WIDTH, 22).coerceIn(14, 44))
        val handleHeight = dp(prefs.getInt(KEY_EDGE_HANDLE_HEIGHT, 76).coerceIn(40, 140))
        val axisLength = if (horizontal) screenWidth else screenHeight
        val handleLength = if (horizontal) handleHeight else handleHeight
        val centerAlongAxis = if (horizontal) bubbleCenterX else bubbleCenterY
        val safeOffset = (centerAlongAxis - axisLength / 2)
            .coerceIn(-axisLength / 2 + handleLength / 2, axisLength / 2 - handleLength / 2)
        val mode = getEdgeHandlePositionMode(prefs)
        prefs.edit()
            .putBoolean(KEY_EDGE_HANDLE_HORIZONTAL, horizontal)
            .putBoolean(KEY_EDGE_HANDLE_AUTO_RIGHT, onRight)
            .putBoolean(KEY_EDGE_HANDLE_AUTO_BOTTOM, onBottom)
            .putInt(if (horizontal) KEY_EDGE_HANDLE_X else KEY_EDGE_HANDLE_Y, safeOffset)
            .apply()
        prefs.edit().putBoolean(KEY_BUBBLE_HIDDEN, true).apply()
        bubble?.visibility = View.GONE
        showEdgeHandle()
    }

    private fun showEdgeHandle() {
        if (edgeHandle != null) return
        val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
        val horizontal = prefs.getBoolean(KEY_EDGE_HANDLE_HORIZONTAL, false)
        val handle = TextView(this).apply {
            text = prefs.getString(KEY_EDGE_HANDLE_LABEL, if (horizontal) {
                if (prefs.getBoolean(KEY_EDGE_HANDLE_AUTO_BOTTOM, false)) "⌃" else "⌄"
            } else if (prefs.getBoolean(KEY_EDGE_HANDLE_AUTO_RIGHT, true)) "‹" else "›") ?: "‹"
            textSize = prefs.getInt(KEY_EDGE_HANDLE_TEXT_SIZE, 16).coerceIn(12, 24).toFloat()
            gravity = Gravity.CENTER
            setTextColor(prefs.getInt(KEY_EDGE_HANDLE_TEXT_COLOR, Color.WHITE))
            alpha = prefs.getInt(KEY_EDGE_HANDLE_OPACITY, 45).coerceIn(10, 100) / 100f
            background = GradientDrawable().apply {
                cornerRadius = dp(prefs.getInt(KEY_EDGE_HANDLE_RADIUS, 14).coerceIn(4, 28)).toFloat()
                setColor(prefs.getInt(KEY_EDGE_HANDLE_COLOR, 0xCC26364A.toInt()))
            }
            contentDescription = "Hiện lại ICB"
            setOnClickListener {
                prefs.edit().putBoolean(KEY_BUBBLE_HIDDEN, false).apply()
                hideEdgeHandle()
                bubble?.let { it.visibility = View.VISIBLE; it.alpha = prefs.getInt(KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100) / 100f }
                    ?: showBubble()
                if (isCollapsed) expandBubble()
                scheduleAutomaticVisualTimers()
            }
        }
        val configuredWidth = dp(prefs.getInt(KEY_EDGE_HANDLE_WIDTH, 22).coerceIn(14, 44))
        val configuredHeight = dp(prefs.getInt(KEY_EDGE_HANDLE_HEIGHT, 76).coerceIn(40, 140))
        val width = if (horizontal) configuredHeight else configuredWidth
        val height = if (horizontal) configuredWidth else configuredHeight
        val positionMode = getEdgeHandlePositionMode(prefs)
        val onRight = when (positionMode) {
            "left" -> false
            "right" -> true
            else -> prefs.getBoolean(KEY_EDGE_HANDLE_AUTO_RIGHT, true)
        }
        val onBottom = prefs.getBoolean(KEY_EDGE_HANDLE_AUTO_BOTTOM, false)
        val lp = WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
            gravity = if (horizontal) {
                (if (onBottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
            } else {
                Gravity.CENTER_VERTICAL or if (onRight) Gravity.END else Gravity.START
            }
            x = if (horizontal) prefs.getInt(KEY_EDGE_HANDLE_X, 0) else 0
            y = if (horizontal) 0 else prefs.getInt(KEY_EDGE_HANDLE_Y, 0)
        }
        try { windowManager.addView(handle, lp); edgeHandle = handle } catch (e: Exception) {
            android.util.Log.w("ICBBubbleService", "Unable to show edge restore handle", e)
        }
    }

    private fun hideEdgeHandle() {
        edgeHandle?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        edgeHandle = null
    }

    private fun collapseBubble() {
        val view = bubble ?: return
        val params = layoutParams ?: return
        if (isCollapsed || getMode() == MODE_NORMAL) return
        if (getMode() == MODE_MANUAL && !isCollapsed) {
            // Manual mode is collapsed only by tapping the LED.
        }
        isCollapsed = true
        mainHandler.removeCallbacks(autoCollapse)
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val centerX = params.x + params.width / 2
        val centerY = params.y + params.height / 2
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val nearestHorizontalEdge = minOf(centerY, screenHeight - centerY) < minOf(centerX, screenWidth - centerX)
        collapsedHorizontal = landscape && nearestHorizontalEdge
        collapsedOnBottom = screenHeight - centerY <= centerY
        if (collapsedHorizontal) {
            params.width = dp(58)
            params.height = dp(30)
            params.x = (centerX - params.width / 2).coerceIn(0, (screenWidth - params.width).coerceAtLeast(0))
            params.y = if (collapsedOnBottom) (screenHeight - params.height).coerceAtLeast(0) else 0
            bubbleLabel?.text = if (collapsedOnBottom) "⌃" else "⌄"
        } else {
            val onRight = screenWidth - centerX <= centerX
            params.width = dp(30)
            params.height = dp(58)
            params.x = if (onRight) (screenWidth - params.width).coerceAtLeast(0) else 0
            params.y = (centerY - params.height / 2).coerceIn(0, (screenHeight - params.height).coerceAtLeast(0))
            bubbleLabel?.text = if (onRight) "‹" else "›"
        }
        try { windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
    }

    private fun snapCollapsedToEdge() {
        val params = layoutParams ?: return
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        if (collapsedHorizontal) {
            params.x = (params.x).coerceIn(0, (screenWidth - params.width).coerceAtLeast(0))
            params.y = if (collapsedOnBottom) (screenHeight - params.height).coerceAtLeast(0) else 0
            bubbleLabel?.text = if (collapsedOnBottom) "⌃" else "⌄"
        } else {
            val onRight = params.x + params.width / 2 >= screenWidth / 2
            params.x = if (onRight) (screenWidth - params.width).coerceAtLeast(0) else 0
            params.y = params.y.coerceIn(0, (screenHeight - params.height).coerceAtLeast(0))
            bubbleLabel?.text = if (onRight) "‹" else "›"
        }
        try { bubble?.let { windowManager.updateViewLayout(it, params) } } catch (_: Exception) {}
    }

    private fun expandBubble() {
        val view = bubble ?: return
        val params = layoutParams ?: return
        if (!isCollapsed) return
        isCollapsed = false
        params.width = expandedWidth
        params.height = expandedHeight
        val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
        params.x = prefs.getInt(positionXKey(), prefs.getInt(KEY_BUBBLE_X, (resources.displayMetrics.widthPixels - expandedWidth - dp(12)))).coerceIn(0, (resources.displayMetrics.widthPixels - expandedWidth).coerceAtLeast(0))
        params.y = prefs.getInt(positionYKey(), prefs.getInt(KEY_BUBBLE_Y, params.y)).coerceIn(0, (resources.displayMetrics.heightPixels - expandedHeight).coerceAtLeast(0))
        bubbleLabel?.text = prefs.getString(KEY_BUBBLE_ICON, "▣") ?: "▣"
        try { windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
        scheduleAutomaticVisualTimers()
    }

    private fun applyBubbleSettings() {
        val settings = getSharedPreferences(BUBBLE_PREFS, Context.MODE_PRIVATE)
        val size = settings.getInt(KEY_BUBBLE_SIZE, 54).coerceIn(42, 80)
        expandedWidth = dp(size)
        expandedHeight = dp(size)
        bubble?.visibility = if (settings.getBoolean(KEY_BUBBLE_HIDDEN, false)) View.GONE else View.VISIBLE
        bubble?.alpha = settings.getInt(KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100) / 100f
        bubble?.background = bubbleBackground()
        bubbleLabel?.text = settings.getString(KEY_BUBBLE_ICON, "▣") ?: "▣"
        statusLed?.visibility = if (settings.getBoolean(KEY_LED_ENABLED, true)) View.VISIBLE else View.GONE
        if (isCollapsed) {
            layoutParams?.let { it.width = dp(30); it.height = dp(58) }
        } else {
            layoutParams?.let { it.width = expandedWidth; it.height = expandedHeight }
        }
        layoutParams?.let { params ->
            val xKey = positionXKey()
            val yKey = positionYKey()
            if ((!settings.contains(xKey) && !settings.contains(KEY_BUBBLE_X)) ||
                (!settings.contains(yKey) && !settings.contains(KEY_BUBBLE_Y))) {
                params.x = (resources.displayMetrics.widthPixels - params.width - dp(12)).coerceAtLeast(0)
                params.y = defaultBubbleY(settings)
            } else if (!isCollapsed) {
                params.x = settings.getInt(xKey, settings.getInt(KEY_BUBBLE_X, params.x))
                    .coerceIn(0, (resources.displayMetrics.widthPixels - params.width).coerceAtLeast(0))
                params.y = settings.getInt(yKey, settings.getInt(KEY_BUBBLE_Y, params.y))
                    .coerceIn(0, (resources.displayMetrics.heightPixels - params.height).coerceAtLeast(0))
            }
            try { bubble?.let { windowManager.updateViewLayout(it, params) } } catch (_: Exception) {}
        }
        when (getMode()) {
            MODE_EDGE -> if (!isCollapsed) collapseBubble()
            MODE_NORMAL -> { isCollapsed = false; layoutParams?.let { it.width = expandedWidth; it.height = expandedHeight }; bubbleLabel?.text = settings.getString(KEY_BUBBLE_ICON, "▣") ?: "▣" }
            MODE_MANUAL -> mainHandler.removeCallbacks(autoCollapse)
            MODE_SMART -> Unit
        }
        scheduleAutomaticVisualTimers()
        setBubbleColor(lastStatusColor)
    }

    /**
     * Read clipboard directly from the non-focusable foreground service.
     * Never launch an Activity to steal foreground/window focus from the game.
     * Android may deny background clipboard access; that is reported as unavailable,
     * never as a successful save.
     */
    private fun openCapture() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = try {
            clipboard.primaryClip
        } catch (e: SecurityException) {
            android.util.Log.w("ICBBubbleService", "Android denied clipboard access.", e)
            Store.recordRecent(this, "", "failed", "Android từ chối truy cập clipboard trong trạng thái hiện tại; chưa lưu dữ liệu.")
            reportCaptureStatus(STATUS_UNAVAILABLE)
            return
        } catch (e: Exception) {
            android.util.Log.w("ICBBubbleService", "Clipboard read failed.", e)
            Store.recordRecent(this, "", "failed", "Không thể đọc clipboard do lỗi hệ thống; chưa lưu dữ liệu.")
            reportCaptureStatus(STATUS_UNAVAILABLE)
            return
        }

        if (clip == null) {
            Store.recordRecent(this, "", "failed", "Android không cung cấp clipboard khi ICB không có input focus; chưa lưu dữ liệu.")
            reportCaptureStatus(STATUS_UNAVAILABLE)
            return
        }
        if (clip.itemCount <= 0) {
            Store.recordRecent(this, "", "failed", "Clipboard hiện không có mục dữ liệu văn bản.")
            reportCaptureStatus(STATUS_EMPTY)
            return
        }

        val value = try {
            clip.getItemAt(0).coerceToText(this)?.toString()
        } catch (e: Exception) {
            android.util.Log.w("ICBBubbleService", "Could not convert clipboard item to text.", e)
            Store.recordRecent(this, "", "failed", "Không thể chuyển nội dung clipboard thành văn bản; chưa lưu dữ liệu.")
            reportCaptureStatus(STATUS_UNAVAILABLE)
            return
        }
        if (value.isNullOrEmpty()) {
            Store.recordRecent(this, "", "failed", "Clipboard không chứa văn bản.")
            reportCaptureStatus(STATUS_EMPTY)
            return
        }

        // Preserve the exact clipboard string, including Unicode and whitespace.
        val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
        val allowDuplicates = prefs.getBoolean(KEY_ALLOW_DUPLICATE_CLIPBOARD, false)
        val nicknameMode = getSharedPreferences("icb_nickname_preferences", MODE_PRIVATE)
            .getBoolean("recognize_parentheses", false)
        val parsedNickname = if (nicknameMode) NicknameParser.parse(value) else null
        val parsedName = parsedNickname?.name ?: value
        val saved = try {
            if (parsedNickname != null) {
                Store.addGameName(
                    this, parsedName, parsedNickname.nickname, value,
                    allowDuplicate = allowDuplicates
                )
            } else {
                Store.addName(this, value, allowDuplicate = allowDuplicates)
            }
        } catch (e: Exception) {
            android.util.Log.e("ICBBubbleService", "Could not persist clipboard text.", e)
            false
        }

        if (saved) {
            reportCaptureStatus(STATUS_SAVED)
        } else if (!allowDuplicates && Store.getEntries(this).any {
                it.value == parsedName && it.groupId == Store.getDefaultCaptureGroupId(this)
            }) {
            Store.recordRecent(this, value, "duplicate")
            reportCaptureStatus(STATUS_DUPLICATE)
        } else {
            Store.recordRecent(this, value, "failed", "Đã đọc được clipboard nhưng không thể lưu dữ liệu.")
            reportCaptureStatus(STATUS_FAILED)
        }
    }

    private fun reportCaptureStatus(status: String) {
        sendBroadcast(
            Intent(ACTION_CAPTURE_RESULT)
                .setPackage(packageName)
                .putExtra(EXTRA_CAPTURE_STATUS, status)
        )
    }

    private fun openManager() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                    putExtra(EXTRA_OPEN_MANAGER_LIST, true)
                }
            )
        } catch (e: Exception) {
            android.util.Log.w("ICBBubbleService", "Unable to open the manager screen.", e)
            Toast.makeText(this, "Không mở được danh sách quản lý.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openQuickActions() {
        try {
            if (quickPanel == null) {
                quickPanel = QuickPanelOverlay(this, windowManager) {
                    quickPanel = null
                }
            }
            quickPanel?.show()
        } catch (e: Exception) {
            android.util.Log.w("ICBBubbleService", "Unable to open floating quick actions", e)
            setBubbleColor(COLOR_FAILED)
        }
    }

    override fun onDestroy() {
        getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).edit().putBoolean(KEY_BUBBLE_RUNNING, false).apply()
        mainHandler.removeCallbacks(resetStatus)
        mainHandler.removeCallbacks(autoCollapse)
        quickPanel?.dismiss()
        quickPanel = null
        try { unregisterReceiver(captureResultReceiver) } catch (_: Exception) {}
        hideDismissTarget()
        hideEdgeHandle()
        mainHandler.removeCallbacks(autoCollapse); mainHandler.removeCallbacks(autoDim); mainHandler.removeCallbacks(autoHideBubble)
        bubble?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        bubble = null
        broadcastServiceState(false)
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_BUBBLE_HIDDEN, false)) {
            layoutParams?.let { params ->
                params.width = expandedWidth
                params.height = expandedHeight
                params.x = prefs.getInt(positionXKey(), prefs.getInt(KEY_BUBBLE_X, params.x))
                    .coerceIn(0, (resources.displayMetrics.widthPixels - expandedWidth).coerceAtLeast(0))
                params.y = prefs.getInt(positionYKey(), prefs.getInt(KEY_BUBBLE_Y, params.y))
                    .coerceIn(0, (resources.displayMetrics.heightPixels - expandedHeight).coerceAtLeast(0))
            }
            hideEdgeHandle()
            hideBubbleToHandle()
        } else {
            val wasCollapsed = isCollapsed
            isCollapsed = false
            layoutParams?.let { params ->
                params.width = expandedWidth
                params.height = expandedHeight
                params.x = prefs.getInt(positionXKey(), prefs.getInt(KEY_BUBBLE_X, params.x))
                    .coerceIn(0, (resources.displayMetrics.widthPixels - expandedWidth).coerceAtLeast(0))
                params.y = prefs.getInt(positionYKey(), prefs.getInt(KEY_BUBBLE_Y, params.y))
                    .coerceIn(0, (resources.displayMetrics.heightPixels - expandedHeight).coerceAtLeast(0))
                try { bubble?.let { windowManager.updateViewLayout(it, params) } } catch (_: Exception) {}
            }
            if (wasCollapsed) collapseBubble()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "ingame_clipboard_bubble"
        const val NOTIFICATION_ID = 4102
        const val EXTRA_OPEN_MANAGER_LIST = "open_manager_list"
        const val ACTION_CAPTURE_RESULT = "com.example.ingameclipboardbubble.CAPTURE_RESULT"
        const val ACTION_SETTINGS_CHANGED = "com.example.ingameclipboardbubble.SETTINGS_CHANGED"
        const val ACTION_SERVICE_STATE_CHANGED = "com.example.ingameclipboardbubble.SERVICE_STATE_CHANGED"
        const val ACTION_LED_FEEDBACK = "com.example.ingameclipboardbubble.LED_FEEDBACK"
        const val EXTRA_SERVICE_RUNNING = "service_running"
        const val KEY_FEEDBACK_MODE = "feedback_mode"
        const val FEEDBACK_BOTH = "both"
        const val FEEDBACK_LED = "led"
        const val FEEDBACK_TEXT = "text"
        const val FEEDBACK_NONE = "none"
        const val BUBBLE_PREFS = "icb_bubble_settings"
        const val VISUAL_PREFS = "icb_visual_settings"
        const val KEY_BUBBLE_SIZE = "bubble_size_dp"
        const val KEY_BUBBLE_OPACITY = "bubble_opacity"
        const val KEY_BUBBLE_LOCKED = "bubble_locked"
        const val KEY_BUBBLE_X = "bubble_x"
        const val KEY_BUBBLE_Y = "bubble_y"
        const val KEY_BUBBLE_X_PORTRAIT = "bubble_x_portrait"
        const val KEY_BUBBLE_Y_PORTRAIT = "bubble_y_portrait"
        const val KEY_BUBBLE_X_LANDSCAPE = "bubble_x_landscape"
        const val KEY_BUBBLE_Y_LANDSCAPE = "bubble_y_landscape"
        const val KEY_BUBBLE_RUNNING = "bubble_running"
        const val KEY_BUBBLE_HIDDEN = "bubble_hidden"
        const val KEY_AUTO_DIM_ENABLED = "auto_dim_enabled"
        const val KEY_AUTO_DIM_SECONDS = "auto_dim_seconds"
        const val KEY_DIM_OPACITY = "dim_opacity"
        const val KEY_AUTO_HIDE_BUBBLE_ENABLED = "auto_hide_bubble_enabled"
        const val KEY_AUTO_HIDE_BUBBLE_SECONDS = "auto_hide_bubble_seconds"
        const val KEY_EDGE_HANDLE_LABEL = "edge_handle_label"
        const val KEY_EDGE_HANDLE_OPACITY = "edge_handle_opacity"
        const val KEY_EDGE_HANDLE_COLOR = "edge_handle_color"
        const val KEY_EDGE_HANDLE_TEXT_COLOR = "edge_handle_text_color"
        const val KEY_EDGE_HANDLE_WIDTH = "edge_handle_width"
        const val KEY_EDGE_HANDLE_HEIGHT = "edge_handle_height"
        const val KEY_EDGE_HANDLE_RADIUS = "edge_handle_radius"
        const val KEY_EDGE_HANDLE_TEXT_SIZE = "edge_handle_text_size"
        const val KEY_EDGE_HANDLE_Y = "edge_handle_y"
        const val KEY_EDGE_HANDLE_POSITION_MODE = "edge_handle_position_mode"
        const val KEY_EDGE_HANDLE_AUTO_RIGHT = "edge_handle_auto_right"
        const val KEY_EDGE_HANDLE_AUTO_BOTTOM = "edge_handle_auto_bottom"
        const val KEY_EDGE_HANDLE_HORIZONTAL = "edge_handle_horizontal"
        const val KEY_EDGE_HANDLE_X = "edge_handle_x"
        const val KEY_DOUBLE_TAP_WINDOW_MS = "double_tap_window_ms"
        const val KEY_BUBBLE_MODE = "bubble_mode"
        const val KEY_SMART_DELAY_SECONDS = "smart_delay_seconds"
        const val KEY_BUBBLE_SHAPE = "bubble_shape"
        const val KEY_BUBBLE_COLOR = "bubble_color"
        const val KEY_BUBBLE_ICON = "bubble_icon"
        const val KEY_LED_ENABLED = "led_enabled"
        const val KEY_LONG_PRESS_ACTION = "bubble_long_press_action"
        const val KEY_TOUCH_GUARD = "bubble_touch_guard"
        const val KEY_ONE_HAND = "bubble_one_hand"
        const val KEY_BUBBLE_HAPTIC = "bubble_haptic"
        const val KEY_QUICK_PANEL_AUTO_HIDE = "quick_panel_auto_hide"
        const val KEY_QUICK_PANEL_AUTO_HIDE_SECONDS = "quick_panel_auto_hide_seconds"
        const val KEY_QUICK_PANEL_X = "quick_panel_x"
        const val KEY_QUICK_PANEL_Y = "quick_panel_y"
        const val KEY_ALLOW_DUPLICATE_CLIPBOARD = "allow_duplicate_clipboard"
        const val LONG_PRESS_MANAGER = "manager"
        const val LONG_PRESS_QUICK = "quick"
        const val EXTRA_OPEN_QUICK_PANEL = "open_quick_panel"
        const val KEY_APP_THEME = "app_theme"
        const val MODE_SMART = "smart"
        const val MODE_EDGE = "edge"
        const val MODE_MANUAL = "manual"
        const val MODE_NORMAL = "normal"
        const val SHAPE_ROUND = "round"
        const val SHAPE_SQUARE = "square"
        const val SHAPE_SOFT = "soft"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        const val THEME_SYSTEM = "system"
        const val EXTRA_CAPTURE_STATUS = "capture_status"
        const val STATUS_SAVED = "saved"
        const val STATUS_DUPLICATE = "duplicate"
        const val STATUS_COPIED = "copied"
        const val STATUS_EMPTY = "empty"
        const val STATUS_UNAVAILABLE = "unavailable"
        const val STATUS_FAILED = "failed"
        private const val STATUS_DISPLAY_MS = 1100L
        private const val TOUCH_GUARD_MIN_MS = 120L
        private const val COLOR_IDLE = 0xFF356AE6.toInt()
        private const val COLOR_SAVED = 0xFF20A45A.toInt()
        private const val COLOR_FAILED = 0xFFE5484D.toInt()
        private const val COLOR_DUPLICATE = 0xFFD99A16.toInt()
        private const val COLOR_INFO = 0xFF3B82F6.toInt()
        private const val COLOR_BUBBLE_DEFAULT = 0xFF356AE6.toInt()
    }
}
