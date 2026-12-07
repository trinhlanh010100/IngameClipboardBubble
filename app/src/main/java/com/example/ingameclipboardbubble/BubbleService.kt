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
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class BubbleService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val touchSlop by lazy { (12 * resources.displayMetrics.density).toInt() }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val resetStatus = Runnable { setBubbleColor(COLOR_IDLE) }

    private val captureResultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_SETTINGS_CHANGED) {
                applyBubbleSettings()
                return
            }
            val status = intent?.getStringExtra(EXTRA_CAPTURE_STATUS) ?: return
            val color = when (status) {
                STATUS_SAVED -> COLOR_SAVED
                STATUS_DUPLICATE -> COLOR_DUPLICATE
                else -> COLOR_FAILED
            }
            setBubbleColor(color)
            mainHandler.removeCallbacks(resetStatus)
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
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Ingame Clipboard Bubble",
                NotificationManager.IMPORTANCE_LOW
            )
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
            .setContentText("Chạm bong bóng để lưu clipboard; nhấn giữ để mở danh sách.")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun bubbleBackground(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke((1.5f * resources.displayMetrics.density).toInt(), Color.WHITE)
    }

    private fun setBubbleColor(color: Int) {
        bubble?.background = bubbleBackground(color)
    }

    private fun showBubble() {
        if (bubble != null) return
        val density = resources.displayMetrics.density
        val settings = getSharedPreferences(BUBBLE_PREFS, Context.MODE_PRIVATE)
        val bubbleSize = settings.getInt(KEY_BUBBLE_SIZE, 54).coerceIn(42, 80)
        val bubbleOpacity = settings.getInt(KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100) / 100f
        val view = TextView(this).apply {
            text = "ICB"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = bubbleBackground(COLOR_IDLE)
            elevation = 12f * density
            alpha = bubbleOpacity
            contentDescription = "Ingame Clipboard Bubble"
        }

        val params = WindowManager.LayoutParams(
            (bubbleSize * density).toInt(),
            (bubbleSize * density).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = settings.getInt(KEY_BUBBLE_X, (resources.displayMetrics.widthPixels - width - 12 * density).toInt())
            y = settings.getInt(KEY_BUBBLE_Y, (resources.displayMetrics.heightPixels * 0.35f).toInt())
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longPressed = false
        val handler = Handler(mainLooper)
        val longPress = Runnable {
            longPressed = true
            openManager()
        }

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    longPressed = false
                    handler.postDelayed(longPress, 550)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isBubbleLocked()) return@setOnTouchListener true
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                        handler.removeCallbacks(longPress)
                        params.x = startX + dx
                        params.y = startY + dy
                        try { windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    if (event.action == MotionEvent.ACTION_UP && moved) saveBubblePosition(params)
                    if (event.action == MotionEvent.ACTION_UP && !moved && !longPressed) {
                        openCapture()
                    }
                    true
                }
                else -> true
            }
        }

        bubble = view
        layoutParams = params
        try {
            windowManager.addView(view, params)
        } catch (_: Exception) {
            bubble = null
            stopSelf()
        }
    }


    private fun isBubbleLocked(): Boolean =
        getSharedPreferences(BUBBLE_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_BUBBLE_LOCKED, false)

    private fun saveBubblePosition(params: WindowManager.LayoutParams) {
        getSharedPreferences(BUBBLE_PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_BUBBLE_X, params.x).putInt(KEY_BUBBLE_Y, params.y).apply()
    }

    private fun applyBubbleSettings() {
        val settings = getSharedPreferences(BUBBLE_PREFS, Context.MODE_PRIVATE)
        val density = resources.displayMetrics.density
        val size = settings.getInt(KEY_BUBBLE_SIZE, 54).coerceIn(42, 80)
        bubble?.alpha = settings.getInt(KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100) / 100f
        layoutParams?.let { params ->
            params.width = (size * density).toInt()
            params.height = (size * density).toInt()
            if (!settings.contains(KEY_BUBBLE_X) || !settings.contains(KEY_BUBBLE_Y)) {
                params.x = (resources.displayMetrics.widthPixels - params.width - 12 * density).toInt()
                params.y = (resources.displayMetrics.heightPixels * 0.35f).toInt()
            } else {
                params.x = settings.getInt(KEY_BUBBLE_X, params.x)
                params.y = settings.getInt(KEY_BUBBLE_Y, params.y)
            }
            try { bubble?.let { windowManager.updateViewLayout(it, params) } } catch (_: Exception) {}
        }
    }

    private fun openCapture() {
        val intent = Intent(this, ClipboardCaptureActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
        }
        val pending = PendingIntent.getActivity(
            this, 11, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            pending.send()
        } catch (e: Exception) {
            android.util.Log.w("ICBBubbleService", "Unable to open capture activity", e)
            setBubbleColor(COLOR_FAILED)
        }
    }

    private fun openManager() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            this, 12, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try { pending.send() } catch (e: Exception) {
            android.util.Log.w("ICBBubbleService", "Unable to open manager", e)
        }
    }

    override fun onDestroy() {
        getSharedPreferences(BUBBLE_PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_BUBBLE_RUNNING, false).apply()
        mainHandler.removeCallbacks(resetStatus)
        try { unregisterReceiver(captureResultReceiver) } catch (_: Exception) {}
        bubble?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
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
        const val KEY_BUBBLE_SIZE = "bubble_size_dp"
        const val KEY_BUBBLE_OPACITY = "bubble_opacity"
        const val KEY_BUBBLE_LOCKED = "bubble_locked"
        const val KEY_BUBBLE_X = "bubble_x"
        const val KEY_BUBBLE_Y = "bubble_y"
        const val KEY_BUBBLE_RUNNING = "bubble_running"
        const val EXTRA_CAPTURE_STATUS = "capture_status"
        const val STATUS_SAVED = "saved"
        const val STATUS_DUPLICATE = "duplicate"
        const val STATUS_FAILED = "failed"

        private const val STATUS_DISPLAY_MS = 1100L
        private const val COLOR_IDLE = 0xFF356AE6.toInt()
        private const val COLOR_SAVED = 0xFF20A45A.toInt()
        private const val COLOR_FAILED = 0xFFE5484D.toInt()
        private const val COLOR_DUPLICATE = 0xFFD99A16.toInt()
    }
}
