package com.example.ingameclipboardbubble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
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
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class BubbleService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: FrameLayout? = null
    private var bubbleLabel: TextView? = null
    private var statusLed: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val touchSlop by lazy { (8 * resources.displayMetrics.density).toInt() }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isCollapsed = false
    private var expandedWidth = 0
    private var expandedHeight = 0
    private var lastStatusColor = COLOR_IDLE
    private var quickPanel: QuickPanelOverlay? = null
    private val resetStatus = Runnable {
        setBubbleColor(COLOR_IDLE)
        scheduleAutoCollapse()
    }
    private val autoCollapse = Runnable { collapseBubble() }

    private val captureResultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_SETTINGS_CHANGED) {
                applyBubbleSettings()
                return
            }
            val status = intent?.getStringExtra(EXTRA_CAPTURE_STATUS) ?: return
            val color = when (status) {
                STATUS_SAVED, STATUS_COPIED -> COLOR_SAVED
                STATUS_DUPLICATE -> COLOR_DUPLICATE
                STATUS_EMPTY -> COLOR_IDLE
                else -> COLOR_FAILED
            }
            setBubbleColor(color)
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
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(captureResultReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(captureResultReceiver, filter)
        }
        showBubble()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Ingame Clipboard Bubble", NotificationManager.IMPORTANCE_LOW)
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
            .setContentTitle("Ingame Clipboard Bubble đang hoạt động")
            .setContentText("Chạm 1 lần lưu clipboard; chạm 2 lần mở tác vụ; giữ + kéo để di chuyển.")
            .setContentIntent(openIntent)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
    }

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
        val size = settings.getInt(KEY_BUBBLE_SIZE, 54).coerceIn(42, 80)
        val opacity = settings.getInt(KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100) / 100f
        expandedWidth = dp(size)
        expandedHeight = dp(size)

        val container = FrameLayout(this).apply {
            background = bubbleBackground()
            alpha = opacity
            elevation = dp(12).toFloat()
            contentDescription = "Ingame Clipboard Bubble"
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
            x = settings.getInt(KEY_BUBBLE_X, (resources.displayMetrics.widthPixels - width - dp(12)))
            y = settings.getInt(KEY_BUBBLE_Y, defaultBubbleY(settings))
        }
        layoutParams = params

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longPressed = false
        var secondTapCandidate = false
        var singleTapPending = false
        var downAt = 0L
        val handler = Handler(mainLooper)
        val doubleTapTimeoutMs = 280L
        val longPressTimeoutMs = 250L
        val singleTap = Runnable {
            singleTapPending = false
            val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
            val guarded = prefs.getBoolean(KEY_TOUCH_GUARD, false)
            val heldMs = System.currentTimeMillis() - downAt
            if (!guarded || heldMs >= TOUCH_GUARD_MIN_MS) {
                if (prefs.getBoolean(KEY_BUBBLE_HAPTIC, false)) {
                    container.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                openCapture()
            }
        }
        // Long press only arms drag mode. It must never launch the main app.
        val longPress = Runnable {
            longPressed = true
            handler.removeCallbacks(singleTap)
            singleTapPending = false
        }

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    longPressed = false
                    secondTapCandidate = singleTapPending
                    if (secondTapCandidate) {
                        handler.removeCallbacks(singleTap)
                        singleTapPending = false
                    }
                    downAt = System.currentTimeMillis()
                    handler.postDelayed(longPress, longPressTimeoutMs)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isBubbleLocked()) return@setOnTouchListener true
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                        longPressed = true
                        handler.removeCallbacks(longPress)
                        handler.removeCallbacks(singleTap)
                        singleTapPending = false
                        val screenWidth = resources.displayMetrics.widthPixels
                        val screenHeight = resources.displayMetrics.heightPixels
                        params.x = (startX + dx).coerceIn(0, (screenWidth - params.width).coerceAtLeast(0))
                        params.y = (startY + dy).coerceIn(0, (screenHeight - params.height).coerceAtLeast(0))
                        try { windowManager.updateViewLayout(container, params) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    if (event.action == MotionEvent.ACTION_UP && moved) {
                        if (isCollapsed) {
                            snapCollapsedToEdge()
                            val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
                            val screenWidth = resources.displayMetrics.widthPixels
                            val screenHeight = resources.displayMetrics.heightPixels
                            val edge = prefs.getString(KEY_COLLAPSE_EDGE, EDGE_AUTO) ?: EDGE_AUTO
                            val expandedX = if (edge == EDGE_TOP || edge == EDGE_BOTTOM) params.x.coerceIn(0, (screenWidth - expandedWidth).coerceAtLeast(0))
                                else if (params.x == 0) 0 else (screenWidth - expandedWidth).coerceAtLeast(0)
                            val expandedY = when (edge) {
                                EDGE_TOP -> 0
                                EDGE_BOTTOM -> (screenHeight - expandedHeight).coerceAtLeast(0)
                                else -> params.y.coerceIn(0, (screenHeight - expandedHeight).coerceAtLeast(0))
                            }
                            prefs.edit().putInt(KEY_BUBBLE_X, expandedX).putInt(KEY_BUBBLE_Y, expandedY).apply()
                        } else {
                            saveBubblePosition(params)
                            scheduleAutoCollapse()
                        }
                    }
                    if (event.action == MotionEvent.ACTION_UP && !moved && !longPressed) {
                        if (isCollapsed) {
                            handler.removeCallbacks(singleTap)
                            singleTapPending = false
                            mainHandler.removeCallbacks(autoCollapse)
                            expandBubble()
                        } else {
                            mainHandler.removeCallbacks(autoCollapse)
                            if (secondTapCandidate) {
                                handler.removeCallbacks(singleTap)
                                singleTapPending = false
                                openQuickActions()
                            } else {
                                singleTapPending = true
                                handler.postDelayed(singleTap, doubleTapTimeoutMs)
                            }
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
            else scheduleAutoCollapse()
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
            .putInt(KEY_BUBBLE_X, params.x).putInt(KEY_BUBBLE_Y, params.y).apply()
    }

    private fun scheduleAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapse)
        if (getMode() != MODE_SMART && getMode() != MODE_EDGE) return
        val seconds = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).getInt(KEY_SMART_DELAY_SECONDS, 10).coerceIn(0, 60)
        if (seconds > 0) mainHandler.postDelayed(autoCollapse, seconds * 1000L)
    }

    private fun collapseBubble() {
        val view = bubble ?: return
        val params = layoutParams ?: return
        if (isCollapsed || getMode() == MODE_NORMAL) return
        if (getMode() == MODE_MANUAL && !isCollapsed) {
            // Manual mode is collapsed only by tapping the LED.
        }
        saveBubblePosition(params)
        isCollapsed = true
        mainHandler.removeCallbacks(autoCollapse)
        val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
        val compact = prefs.getBoolean(KEY_EDGE_HIDE_ENABLED, false)
        params.width = dp(if (compact) 14 else 30)
        params.height = dp(if (compact) 52 else 58)
        val screenWidth = resources.displayMetrics.widthPixels
        val preferredSide = prefs.getString(KEY_COLLAPSE_EDGE, EDGE_AUTO) ?: EDGE_AUTO
        val horizontal = preferredSide == EDGE_AUTO || preferredSide == EDGE_LEFT || preferredSide == EDGE_RIGHT
        val thickness = dp(if (compact) 14 else 30)
        val length = dp(if (compact) 52 else 58)
        params.width = if (horizontal) thickness else length
        params.height = if (horizontal) length else thickness
        val goLeft = when (preferredSide) {
            EDGE_LEFT -> true
            EDGE_RIGHT -> false
            else -> params.x + expandedWidth / 2 < screenWidth / 2
        }
        when (preferredSide) {
            EDGE_TOP -> { params.x = params.x.coerceIn(0, (screenWidth - params.width).coerceAtLeast(0)); params.y = 0 }
            EDGE_BOTTOM -> { params.x = params.x.coerceIn(0, (screenWidth - params.width).coerceAtLeast(0)); params.y = (resources.displayMetrics.heightPixels - params.height).coerceAtLeast(0) }
            else -> params.x = if (goLeft) 0 else (screenWidth - params.width).coerceAtLeast(0)
        }
        bubbleLabel?.text = if (compact) "" else when (preferredSide) {
            EDGE_TOP -> "⌄"
            EDGE_BOTTOM -> "⌃"
            else -> if (goLeft) "›" else "‹"
        }
        try { windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
    }

    private fun snapCollapsedToEdge() {
        val params = layoutParams ?: return
        val screenWidth = resources.displayMetrics.widthPixels
        val prefs = getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE)
        val preferredSide = prefs.getString(KEY_COLLAPSE_EDGE, EDGE_AUTO) ?: EDGE_AUTO
        val goLeft = when (preferredSide) {
            EDGE_LEFT -> true
            EDGE_RIGHT -> false
            else -> params.x + params.width / 2 < screenWidth / 2
        }
        when (preferredSide) {
            EDGE_TOP -> { params.x = params.x.coerceIn(0, (screenWidth - params.width).coerceAtLeast(0)); params.y = 0 }
            EDGE_BOTTOM -> { params.x = params.x.coerceIn(0, (screenWidth - params.width).coerceAtLeast(0)); params.y = (resources.displayMetrics.heightPixels - params.height).coerceAtLeast(0) }
            else -> params.x = if (goLeft) 0 else (screenWidth - params.width).coerceAtLeast(0)
        }
        bubbleLabel?.text = if (prefs.getBoolean(KEY_EDGE_HIDE_ENABLED, false)) "" else when (preferredSide) {
            EDGE_TOP -> "⌄"
            EDGE_BOTTOM -> "⌃"
            else -> if (goLeft) "›" else "‹"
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
        params.x = prefs.getInt(KEY_BUBBLE_X, (resources.displayMetrics.widthPixels - expandedWidth - dp(12))).coerceIn(0, (resources.displayMetrics.widthPixels - expandedWidth).coerceAtLeast(0))
        params.y = prefs.getInt(KEY_BUBBLE_Y, params.y)
        bubbleLabel?.text = prefs.getString(KEY_BUBBLE_ICON, "▣") ?: "▣"
        try { windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
        scheduleAutoCollapse()
    }

    private fun applyBubbleSettings() {
        val settings = getSharedPreferences(BUBBLE_PREFS, Context.MODE_PRIVATE)
        val size = settings.getInt(KEY_BUBBLE_SIZE, 54).coerceIn(42, 80)
        expandedWidth = dp(size)
        expandedHeight = dp(size)
        bubble?.alpha = settings.getInt(KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100) / 100f
        bubble?.background = bubbleBackground()
        bubbleLabel?.text = if (isCollapsed) {
            if (settings.getBoolean(KEY_EDGE_HIDE_ENABLED, false)) "" else if ((layoutParams?.x ?: 0) <= 0) "›" else "‹"
        } else settings.getString(KEY_BUBBLE_ICON, "▣") ?: "▣"
        statusLed?.visibility = if (settings.getBoolean(KEY_LED_ENABLED, true)) View.VISIBLE else View.GONE
        if (isCollapsed) {
            layoutParams?.let {
                val compact = settings.getBoolean(KEY_EDGE_HIDE_ENABLED, false)
                val edge = settings.getString(KEY_COLLAPSE_EDGE, EDGE_AUTO) ?: EDGE_AUTO
                val horizontal = edge == EDGE_AUTO || edge == EDGE_LEFT || edge == EDGE_RIGHT
                it.width = dp(if (horizontal) if (compact) 14 else 30 else if (compact) 52 else 58)
                it.height = dp(if (horizontal) if (compact) 52 else 58 else if (compact) 14 else 30)
                when (edge) {
                    EDGE_LEFT -> it.x = 0
                    EDGE_RIGHT -> it.x = (resources.displayMetrics.widthPixels - it.width).coerceAtLeast(0)
                    EDGE_TOP -> it.y = 0
                    EDGE_BOTTOM -> it.y = (resources.displayMetrics.heightPixels - it.height).coerceAtLeast(0)
                }
            }
        } else {
            layoutParams?.let { it.width = expandedWidth; it.height = expandedHeight }
        }
        layoutParams?.let { params ->
            if (!settings.contains(KEY_BUBBLE_X) || !settings.contains(KEY_BUBBLE_Y)) {
                params.x = (resources.displayMetrics.widthPixels - params.width - dp(12)).coerceAtLeast(0)
                params.y = defaultBubbleY(settings)
            } else if (!isCollapsed) {
                params.x = settings.getInt(KEY_BUBBLE_X, params.x)
                params.y = settings.getInt(KEY_BUBBLE_Y, params.y)
            }
            try { bubble?.let { windowManager.updateViewLayout(it, params) } } catch (_: Exception) {}
        }
        when (getMode()) {
            MODE_EDGE -> if (!isCollapsed) collapseBubble()
            MODE_NORMAL -> { isCollapsed = false; layoutParams?.let { it.width = expandedWidth; it.height = expandedHeight }; bubbleLabel?.text = settings.getString(KEY_BUBBLE_ICON, "▣") ?: "▣" }
            MODE_MANUAL -> mainHandler.removeCallbacks(autoCollapse)
            MODE_SMART -> if (!isCollapsed) scheduleAutoCollapse()
        }
        setBubbleColor(lastStatusColor)
    }

    private fun openCapture() {
        val intent = Intent(this, ClipboardCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
        val pending = PendingIntent.getActivity(
            this, 11, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try { pending.send() } catch (e: Exception) {
            android.util.Log.w("ICBBubbleService", "Unable to open capture activity", e)
            setBubbleColor(COLOR_FAILED)
            scheduleAutoCollapse()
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

    private fun openManager() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            this, 12, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try { pending.send() } catch (e: Exception) {
            android.util.Log.w("ICBBubbleService", "Unable to open manager", e)
        }
    }

    override fun onDestroy() {
        getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).edit().putBoolean(KEY_BUBBLE_RUNNING, false).apply()
        mainHandler.removeCallbacks(resetStatus)
        mainHandler.removeCallbacks(autoCollapse)
        quickPanel?.dismiss()
        quickPanel = null
        try { unregisterReceiver(captureResultReceiver) } catch (_: Exception) {}
        bubble?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        bubble = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "ingame_clipboard_bubble"
        const val NOTIFICATION_ID = 4102
        const val ACTION_CAPTURE_RESULT = "com.example.ingameclipboardbubble.CAPTURE_RESULT"
        const val ACTION_SETTINGS_CHANGED = "com.example.ingameclipboardbubble.SETTINGS_CHANGED"
        const val BUBBLE_PREFS = "icb_bubble_settings"
        const val VISUAL_PREFS = "icb_visual_settings"
        const val KEY_BUBBLE_SIZE = "bubble_size_dp"
        const val KEY_BUBBLE_OPACITY = "bubble_opacity"
        const val KEY_BUBBLE_LOCKED = "bubble_locked"
        const val KEY_BUBBLE_X = "bubble_x"
        const val KEY_BUBBLE_Y = "bubble_y"
        const val KEY_BUBBLE_RUNNING = "bubble_running"
        const val KEY_BUBBLE_MODE = "bubble_mode"
        const val KEY_SMART_DELAY_SECONDS = "smart_delay_seconds"
        const val KEY_EDGE_HIDE_ENABLED = "edge_hide_enabled"
        const val KEY_COLLAPSE_EDGE = "collapse_edge"
        const val KEY_STYLE_PROFILE_KEYS = "style_profile_keys"
        const val EDGE_AUTO = "auto"
        const val EDGE_LEFT = "left"
        const val EDGE_RIGHT = "right"
        const val EDGE_TOP = "top"
        const val EDGE_BOTTOM = "bottom"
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
        const val STATUS_FAILED = "failed"
        private const val STATUS_DISPLAY_MS = 1100L
        private const val TOUCH_GUARD_MIN_MS = 120L
        private const val COLOR_IDLE = 0xFF356AE6.toInt()
        private const val COLOR_SAVED = 0xFF20A45A.toInt()
        private const val COLOR_FAILED = 0xFFE5484D.toInt()
        private const val COLOR_DUPLICATE = 0xFFD99A16.toInt()
        private const val COLOR_BUBBLE_DEFAULT = 0xFF356AE6.toInt()
    }
}
