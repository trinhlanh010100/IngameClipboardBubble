package com.example.ingameclipboardbubble

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast

/**
 * A brief visible activity is intentionally opened by the bubble.
 * Android restricts background clipboard reads; reading here happens while this app
 * has a foreground activity instead of attempting silent background access.
 */
class ClipboardCaptureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(android.R.color.transparent)
    }

    override fun onResume() {
        super.onResume()
        captureClipboard()
    }

    private fun captureClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip: ClipData? = try { clipboard.primaryClip } catch (_: Exception) { null }
        val text = try {
            if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this)?.toString()
            else null
        } catch (_: Exception) {
            null
        }

        when {
            text == null -> Toast.makeText(this, "Clipboard đang trống hoặc không đọc được.", Toast.LENGTH_SHORT).show()
            text.isEmpty() -> Toast.makeText(this, "Clipboard chứa chuỗi rỗng, không thêm vào danh sách.", Toast.LENGTH_SHORT).show()
            Store.getNames(this).any { it == text } ->
                Toast.makeText(this, "Tên này đã có trong danh sách.", Toast.LENGTH_SHORT).show()
            Store.addName(this, text) ->
                Toast.makeText(this, "Đã lưu: $text", Toast.LENGTH_SHORT).show()
            else -> Toast.makeText(this, "Không thể lưu tên.", Toast.LENGTH_SHORT).show()
        }
        window.decorView.postDelayed({ finish() }, 180)
    }
}
