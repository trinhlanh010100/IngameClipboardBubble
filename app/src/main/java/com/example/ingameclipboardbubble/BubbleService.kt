package com.example.ingameclipboardbubble

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class BubbleService : Service() {
    private lateinit var windowManager: WindowManager
    private var bubble: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val touchSlop by lazy { (12 * resources.displayMetrics.density).toInt() }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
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

    private fun showBubble() {
        if (bubble != null) return
        val density = resources.displayMetrics.density
        val view = TextView(this).apply {
            text = "ICB"
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setBackgroundResource(android.R.drawable.btn_default)
            elevation = 12f * density
            contentDescription = "Ingame Clipboard Bubble"
        }

        val params = WindowManager.LayoutParams(
            (54 * density).toInt(),
            (54 * density).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (resources.displayMetrics.widthPixels - width - 12 * density).toInt()
            y = (resources.displayMetrics.heightPixels * 0.35f).toInt()
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longPressed = false
        val handler = android.os.Handler(mainLooper)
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
    }
}
