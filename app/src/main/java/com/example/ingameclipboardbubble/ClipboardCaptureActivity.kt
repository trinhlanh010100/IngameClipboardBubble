package com.example.ingameclipboardbubble

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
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
import android.widget.Toast

/**
 * The bubble opens this visible Activity from an explicit user tap.
 * Clipboard access is attempted only after this Activity receives window focus.
 * If Android withholds clipboard access, the user can paste through the EditText
 * using Android's normal, user-initiated Paste action.
 */
class ClipboardCaptureActivity : Activity() {
    private lateinit var statusText: TextView
    private lateinit var nameInput: EditText
    private var automaticAttemptStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        buildScreen()
    }

    private fun buildScreen() {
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
            text = "Đang chuẩn bị đọc clipboard…"
            textSize = 15f
            setTextColor(0xFF344054.toInt())
            setPadding(0, dp(16), 0, dp(12))
        }
        root.addView(statusText)

        root.addView(TextView(this).apply {
            text = "Nếu không tự lấy được tên: chạm giữ ô bên dưới, chọn Dán, rồi nhấn Lưu tên."
            textSize = 14f
            setTextColor(0xFF667085.toInt())
        })

        nameInput = EditText(this).apply {
            hint = "Dán tên ingame vào đây"
            setSingleLine(true)
            isSelectAllOnFocus = false
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        root.addView(nameInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        val retryButton = Button(this).apply {
            text = "Thử đọc clipboard lại"
            setOnClickListener { attemptClipboardCapture() }
        }
        root.addView(retryButton)

        val saveButton = Button(this).apply {
            text = "Lưu tên đã dán"
            setOnClickListener { saveManualText() }
        }
        root.addView(saveButton)

        root.addView(TextView(this).apply {
            text = "Tên được lưu nguyên văn; không tự sửa ký tự, khoảng trắng hay Unicode."
            textSize = 12f
            setTextColor(0xFF667085.toInt())
            setPadding(0, dp(12), 0, 0)
        })

        setContentView(root)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !automaticAttemptStarted) {
            automaticAttemptStarted = true
            window.decorView.post { attemptClipboardCapture() }
        }
    }

    private fun attemptClipboardCapture() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = try {
            val clip = clipboard.primaryClip
            if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(this)?.toString()
            } else {
                null
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Clipboard access was denied while capture Activity was visible.", e)
            statusText.text = "Android hiện không cho ứng dụng đọc clipboard tự động. Hãy dán thủ công vào ô bên dưới."
            return
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected clipboard read failure.", e)
            statusText.text = "Không đọc được clipboard tự động. Hãy dán thủ công vào ô bên dưới."
            return
        }

        when {
            text == null -> {
                statusText.text = "Clipboard đang trống hoặc Android chưa cho phép đọc. Hãy dán thủ công vào ô bên dưới."
            }
            text.isEmpty() -> {
                statusText.text = "Clipboard chứa chuỗi rỗng. Hãy dán tên khác vào ô bên dưới."
            }
            else -> saveCapturedText(text)
        }
    }

    private fun saveCapturedText(text: String) {
        if (Store.getNames(this).any { it == text }) {
            statusText.text = "Tên này đã có trong danh sách. Không tạo bản trùng."
            Toast.makeText(this, "Tên này đã có trong danh sách.", Toast.LENGTH_SHORT).show()
            closeAfterFeedback()
            return
        }

        val saved = try {
            Store.addName(this, text)
        } catch (e: Exception) {
            Log.e(TAG, "Could not store clipboard text.", e)
            false
        }

        if (saved) {
            statusText.text = "Đã lưu tên thành công."
            Toast.makeText(this, "Đã lưu tên.", Toast.LENGTH_SHORT).show()
            closeAfterFeedback()
        } else {
            statusText.text = "Chưa lưu được tên. Bạn có thể thử lại hoặc dán thủ công rồi nhấn Lưu tên."
        }
    }

    private fun saveManualText() {
        // Deliberately do not trim or normalize: spaces and Unicode are user data.
        val text = nameInput.text.toString()
        if (text.isEmpty()) {
            statusText.text = "Ô nhập đang trống. Hãy dán tên trước khi lưu."
            return
        }
        saveCapturedText(text)
    }

    private fun closeAfterFeedback() {
        window.decorView.postDelayed({ if (!isFinishing) finish() }, 550)
    }

    companion object {
        private const val TAG = "ICBClipboardCapture"
    }
}
