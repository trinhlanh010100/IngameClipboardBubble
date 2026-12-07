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
 * Transparent, focusable capture Activity. Android requires focus for ordinary
 * clipboard reads on modern versions; the transparent window keeps the game visible.
 */
class ClipboardCaptureActivity : Activity() {
    private lateinit var statusText: TextView
    private lateinit var nameInput: EditText
    private var automaticAttemptStarted = false
    private var manualScreenShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.attributes = window.attributes.apply { dimAmount = 0f }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        setContentView(View(this).apply { setBackgroundColor(Color.TRANSPARENT) })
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
        if (Store.getActiveBatch(this) == null) {
            reportBubbleStatus(BubbleService.STATUS_FAILED)
            finish()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val result = try {
            val clip = clipboard.primaryClip
            if (clip != null && clip.itemCount > 0) {
                // Some clipboard providers expose multi-select as multiple ClipData items.
                // Read every item and combine them as separate lines for batch collection.
                (0 until clip.itemCount)
                    .mapNotNull { index -> clip.getItemAt(index).coerceToText(this)?.toString() }
                    .filter { it.isNotEmpty() }
                    .joinToString("\n")
                    .takeIf { it.isNotEmpty() }
            } else null
        } catch (e: SecurityException) {
            Log.w(TAG, "Clipboard access denied while capture Activity was focused.", e)
            showManualScreen("Android hiện không cho ứng dụng đọc clipboard tự động. Hãy dán thủ công vào ô bên dưới.")
            return
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected clipboard read failure.", e)
            showManualScreen("Không đọc được clipboard tự động. Hãy dán thủ công vào ô bên dưới.")
            return
        }

        when {
            result == null -> showManualScreen("Clipboard đang trống hoặc Android chưa cho phép đọc. Hãy dán thủ công vào ô bên dưới.")
            result.isEmpty() -> showManualScreen("Clipboard chứa chuỗi rỗng. Hãy dán tên vào ô bên dưới.")
            else -> saveCapturedText(result)
        }
    }

    private fun reportBubbleStatus(status: String, result: CollectionResult? = null) {
        sendBroadcast(
            Intent(BubbleService.ACTION_CAPTURE_RESULT)
                .setPackage(packageName)
                .putExtra(BubbleService.EXTRA_CAPTURE_STATUS, status)
                .putExtra(BubbleService.EXTRA_ADDED_COUNT, result?.added ?: 0)
                .putExtra(BubbleService.EXTRA_BATCH_COUNT, result?.count ?: 0)
                .putExtra(BubbleService.EXTRA_BATCH_TARGET, result?.target ?: 0)
                .putExtra(BubbleService.EXTRA_BATCH_COMPLETE, result?.completed ?: false)
        )
    }

    private fun showManualScreen(message: String, textToPrefill: String? = null) {
        if (isFinishing) return
        reportBubbleStatus(BubbleService.STATUS_FAILED)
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(0xFFF4F6FA.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Thu thập tên clipboard"
            textSize = 22f
            setTextColor(0xFF182235.toInt())
        })
        statusText = TextView(this).apply {
            textSize = 15f
            setTextColor(0xFF344054.toInt())
            setPadding(0, dp(16), 0, dp(12))
        }
        root.addView(statusText)
        root.addView(TextView(this).apply {
            text = "Dán một hoặc nhiều tên vào ô bên dưới. Mỗi tên đặt trên một dòng. ICB giữ nguyên ký tự và khoảng trắng của từng dòng."
            textSize = 14f
            setTextColor(0xFF667085.toInt())
        })
        nameInput = EditText(this).apply {
            hint = "Dán tên ingame vào đây"
            setSingleLine(false)
            minLines = 2
            maxLines = 6
            gravity = Gravity.TOP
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
            text = "Lưu vào đợt thu thập"
            setOnClickListener { saveManualText() }
        })
        root.addView(TextView(this).apply {
            text = "Tên chưa vào danh sách chính cho đến khi bạn xác nhận nhập nhóm."
            textSize = 12f
            setTextColor(0xFF667085.toInt())
            setPadding(0, dp(12), 0, 0)
        })
        setContentView(root)
    }

    private fun saveCapturedText(text: String) {
        val result = try {
            Store.collectText(this, text)
        } catch (e: Exception) {
            Log.e(TAG, "Could not store clipboard text in collection batch.", e)
            null
        }

        if (result == null || !result.hasActiveBatch) {
            showManualScreen("Chưa có đợt thu thập đang hoạt động. Hãy tạo hoặc tiếp tục một đợt trong ICB.")
            return
        }

        if (result.received == 0) {
            showManualScreen("Clipboard không chứa tên trên các dòng. Hãy kiểm tra nội dung rồi thử lại.", text)
            return
        }

        Log.i(TAG, "Batch capture: received=${result.received}, added=${result.added}, duplicates=${result.duplicates}")
        val status = if (result.added > 0) BubbleService.STATUS_SAVED else BubbleService.STATUS_DUPLICATE
        reportBubbleStatus(status, result)
        finish()
    }

    private fun saveManualText() {
        // Do not trim or normalize: whitespace and Unicode are user data.
        val text = nameInput.text.toString()
        if (text.isEmpty()) {
            statusText.text = "Ô nhập đang trống. Hãy dán tên trước khi lưu."
            return
        }
        saveCapturedText(text)
    }

    companion object {
        private const val TAG = "ICBClipboardCapture"
    }
}
