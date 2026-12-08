package com.example.ingameclipboardbubble

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A transparent, focusable capture Activity.
 *
 * The transparent window keeps the game visible behind it while this Activity
 * receives focus, which Android 10+ requires for ordinary clipboard access.
 * Manual paste UI is built only when automatic capture or storage fails.
 */
class ClipboardCaptureActivity : Activity() {
    private lateinit var statusText: TextView
    private lateinit var nameInput: EditText
    private var automaticAttemptStarted = false
    private var manualScreenShown = false
    private var failureRecorded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)

        // Keep this Activity focusable, but never dim or paint over the game.
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.attributes = window.attributes.apply { dimAmount = 0f }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)

        setContentView(View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        })
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !automaticAttemptStarted && !isFinishing) {
            automaticAttemptStarted = true
            window.decorView.post { attemptClipboardCapture() }
        }
    }

    private fun attemptClipboardCapture() {
        if (isFinishing) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val result = try {
            val clip = clipboard.primaryClip
            if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(this)?.toString()
            } else null
        } catch (e: SecurityException) {
            Log.w(TAG, "Clipboard access was denied while capture Activity was focused.", e)
            reportBubbleStatus(BubbleService.STATUS_FAILED)
            finish()
            return
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected clipboard read failure.", e)
            reportBubbleStatus(BubbleService.STATUS_FAILED)
            finish()
            return
        }

        when {
            result == null || result.isBlank() -> {
                reportBubbleStatus(BubbleService.STATUS_EMPTY)
                finish()
            }
            else -> saveCapturedText(result)
        }
    }

    private fun isDarkTheme(): Boolean {
        val prefs = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        return when (prefs.getString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT)) {
            BubbleService.THEME_DARK -> true
            BubbleService.THEME_SYSTEM -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
    }

    private fun reportBubbleStatus(status: String) {
        sendBroadcast(
            Intent(BubbleService.ACTION_CAPTURE_RESULT)
                .setPackage(packageName)
                .putExtra(BubbleService.EXTRA_CAPTURE_STATUS, status)
        )
    }

    private fun showManualScreen(message: String, textToPrefill: String? = null) {
        if (isFinishing) return
        reportBubbleStatus(BubbleService.STATUS_FAILED)
        if (!failureRecorded) {
            failureRecorded = true
            Store.recordRecent(this, textToPrefill.orEmpty(), "failed", message)
        }
        if (!manualScreenShown) {
            manualScreenShown = true
            buildManualScreen()
        }
        statusText.text = message
        if (textToPrefill != null) nameInput.setText(textToPrefill)
    }

    private fun buildManualScreen() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val dark = isDarkTheme()
        val primary = if (dark) 0xFFF2F4F7.toInt() else 0xFF182235.toInt()
        val secondary = if (dark) 0xFFADB7C4.toInt() else 0xFF667085.toInt()
        val surface = if (dark) 0xFF111923.toInt() else 0xFFF4F6FA.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(surface)
        }

        root.addView(TextView(this).apply {
            text = "Thu thập tên clipboard"
            textSize = 22f
            setTextColor(primary)
        })

        statusText = TextView(this).apply {
            textSize = 15f
            setTextColor(if (dark) 0xFFD5DCE5.toInt() else 0xFF344054.toInt())
            setPadding(0, dp(16), 0, dp(12))
        }
        root.addView(statusText)

        root.addView(TextView(this).apply {
            text = "Nếu không tự lấy được tên: chạm giữ ô bên dưới, chọn Dán, rồi nhấn Lưu tên."
            textSize = 14f
            setTextColor(secondary)
        })

        nameInput = EditText(this).apply {
            hint = "Dán tên ingame vào đây"
            setSingleLine(true)
            setTextColor(primary)
            setHintTextColor(secondary)
            setSelectAllOnFocus(false)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        root.addView(nameInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        root.addView(Button(this).apply {
            text = "Thử đọc clipboard lại"
            setOnClickListener { attemptClipboardCapture() }
        })

        root.addView(Button(this).apply {
            text = "Lưu tên đã dán"
            setOnClickListener { saveManualText() }
        })

        root.addView(TextView(this).apply {
            text = "Tên được lưu nguyên văn; không tự sửa ký tự, khoảng trắng hay Unicode."
            textSize = 12f
            setTextColor(0xFF667085.toInt())
            setPadding(0, dp(12), 0, 0)
        })

        setContentView(root)
    }

    private fun saveCapturedText(text: String) {
        if (text.isBlank()) {
            reportBubbleStatus(BubbleService.STATUS_EMPTY)
            finish()
            return
        }
        val allowDuplicates = getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE)
            .getBoolean(BubbleService.KEY_ALLOW_DUPLICATE_CLIPBOARD, false)
        if (!allowDuplicates && Store.getNames(this).any { it == text }) {
            Log.i(TAG, "Exact duplicate clipboard text ignored.")
            Store.recordRecent(this, text, "duplicate")
            reportBubbleStatus(BubbleService.STATUS_DUPLICATE)
            finish()
            return
        }

        val saved = try {
            Store.addName(this, text, allowDuplicate = allowDuplicates)
        } catch (e: Exception) {
            Log.e(TAG, "Could not store clipboard text.", e)
            false
        }

        if (saved) {
            Log.i(TAG, "Clipboard text saved.")
            reportBubbleStatus(BubbleService.STATUS_SAVED)
            finish()
        } else {
            reportBubbleStatus(BubbleService.STATUS_FAILED)
            finish()
        }
    }

    private fun saveManualText() {
        // Deliberately do not trim or normalize: spaces and Unicode are user data.
        val text = nameInput.text.toString()
        if (text.isBlank()) {
            statusText.text = "Ô nhập đang trống. Hãy dán tên trước khi lưu."
            return
        }
        saveCapturedText(text)
    }

    companion object {
        private const val TAG = "ICBClipboardCapture"
    }
}
