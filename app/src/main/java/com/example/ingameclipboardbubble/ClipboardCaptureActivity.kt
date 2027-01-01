package com.example.ingameclipboardbubble

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowManager

/**
 * A transparent, briefly focusable Activity used only for a user-triggered clipboard read.
 *
 * The floating BubbleService remains FLAG_NOT_FOCUSABLE. This Activity does not show
 * the manager, an input field, or the soft keyboard. It reports a result and immediately
 * finishes so the foreground application is not covered by an ICB screen.
 */
class ClipboardCaptureActivity : Activity() {
    private var captureStarted = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val focusTimeout = Runnable {
        if (!captureStarted && !isFinishing) {
            Log.w(TAG, "Capture Activity did not receive window focus in time.")
            Store.recordRecent(
                this,
                "",
                "failed",
                "Cửa sổ đọc clipboard không nhận được focus; chưa lưu dữ liệu."
            )
            reportBubbleStatus(BubbleService.STATUS_UNAVAILABLE)
            finishCapture()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep this Activity focusable for the user-triggered clipboard read, but
        // prevent it from becoming the target window for the foreground IME.
        window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.attributes = window.attributes.apply { dimAmount = 0f }
        // Preserve the IME state of the foreground app. ALWAYS_HIDDEN caused the
        // keyboard to be dismissed/re-animated whenever this capture Activity took focus.
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        )
        setContentView(View(this).apply { setBackgroundColor(Color.TRANSPARENT) })
        overridePendingTransition(0, 0)
        mainHandler.postDelayed(focusTimeout, FOCUS_TIMEOUT_MS)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !captureStarted && !isFinishing) {
            captureStarted = true
            mainHandler.removeCallbacks(focusTimeout)
            window.decorView.post { attemptClipboardCapture() }
        }
    }

    private fun attemptClipboardCapture() {
        if (isFinishing) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = try {
            clipboard.primaryClip
        } catch (e: SecurityException) {
            Log.w(TAG, "Clipboard access denied while capture Activity was focused.", e)
            recordUnavailable("Android từ chối quyền truy cập clipboard.")
            return
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected clipboard read failure.", e)
            recordUnavailable("Không thể đọc clipboard do lỗi hệ thống.")
            return
        }

        if (clip == null || clip.itemCount <= 0) {
            Store.recordRecent(this, "", "failed", "Clipboard hiện không có mục dữ liệu văn bản.")
            reportBubbleStatus(BubbleService.STATUS_EMPTY)
            finishCapture()
            return
        }

        val value = try {
            clip.getItemAt(0).coerceToText(this)?.toString()
        } catch (e: Exception) {
            Log.w(TAG, "Could not convert clipboard item to text.", e)
            recordUnavailable("Không thể chuyển nội dung clipboard thành văn bản.")
            return
        }

        if (value.isNullOrEmpty()) {
            Store.recordRecent(this, "", "failed", "Clipboard không chứa văn bản.")
            reportBubbleStatus(BubbleService.STATUS_EMPTY)
            finishCapture()
            return
        }

        // Preserve the exact clipboard string, including Unicode and leading/trailing spaces.
        val prefs = getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE)
        val allowDuplicates = prefs.getBoolean(BubbleService.KEY_ALLOW_DUPLICATE_CLIPBOARD, false)
        val nicknameMode = getSharedPreferences("icb_nickname_preferences", MODE_PRIVATE)
            .getBoolean("recognize_parentheses", false)
        val nicknameMatch = if (nicknameMode)
            Regex("^(.*\\S)\\s*\\(([^()]*)\\)$").matchEntire(value)
        else null
        val parsedName = nicknameMatch?.groupValues?.get(1) ?: value
        val parsedNickname = nicknameMatch?.groupValues?.get(2)?.trim().orEmpty()
        val saved = try {
            if (nicknameMatch != null && parsedNickname.isNotBlank())
                Store.addGameName(this, parsedName, parsedNickname, value)
            else Store.addName(this, value, allowDuplicate = allowDuplicates)
        } catch (e: Exception) {
            Log.e(TAG, "Could not persist clipboard text.", e)
            false
        }

        if (saved) {
            reportBubbleStatus(BubbleService.STATUS_SAVED)
        } else if (Store.getEntries(this).any { it.value == parsedName }) {
            // Duplicate detection is global: an existing item in another folder
            // remains in its original folder and must not be reported as a save failure.
            Store.recordRecent(this, value, "duplicate",
                "Nội dung đã tồn tại trong thư viện; giữ nguyên thư mục ban đầu.")
            reportBubbleStatus(BubbleService.STATUS_DUPLICATE)
        } else {
            Store.recordRecent(this, value, "failed", "Đã đọc được clipboard nhưng không thể lưu dữ liệu.")
            reportBubbleStatus(BubbleService.STATUS_FAILED)
        }
        finishCapture()
    }

    private fun recordUnavailable(detail: String) {
        Store.recordRecent(this, "", "failed", detail)
        reportBubbleStatus(BubbleService.STATUS_UNAVAILABLE)
        finishCapture()
    }

    private fun reportBubbleStatus(status: String) {
        if (status == BubbleService.STATUS_SAVED || status == BubbleService.STATUS_DUPLICATE) {
            Store.markCaptureForVisibility(this)
        }
        sendBroadcast(
            Intent(BubbleService.ACTION_CAPTURE_RESULT)
                .setPackage(packageName)
                .putExtra(BubbleService.EXTRA_CAPTURE_STATUS, status)
        )
    }

    private fun finishCapture() {
        mainHandler.removeCallbacks(focusTimeout)
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(focusTimeout)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ICBClipboardCapture"
        private const val FOCUS_TIMEOUT_MS = 1500L
    }
}
