package com.example.ingameclipboardbubble

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var listContainer: LinearLayout
    private lateinit var searchBox: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        requestNotificationPermissionIfNeeded()
        refreshList()
    }

    override fun onResume() {
        super.onResume()
        refreshList()
    }

    private fun buildScreen() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(12))
        }
        val title = TextView(this).apply {
            text = "Ingame Clipboard Bubble"
            textSize = 22f
            setTextColor(0xFF182235.toInt())
        }
        root.addView(title)

        val subtitle = TextView(this).apply {
            text = "Copy tên trong game → chạm bong bóng ICB để lưu nguyên văn."
            textSize = 14f
        }
        root.addView(subtitle)

        val overlayButton = Button(this).apply {
            text = "1. Cấp quyền hiển thị trên ứng dụng khác"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    Toast.makeText(this@MainActivity, "Đã có quyền bong bóng nổi.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        root.addView(overlayButton)

        val startButton = Button(this).apply {
            text = "2. Bật bong bóng nổi"
            setOnClickListener { startBubble() }
        }
        root.addView(startButton)

        val stopButton = Button(this).apply {
            text = "Tắt bong bóng nổi"
            setOnClickListener { stopService(Intent(this@MainActivity, BubbleService::class.java)) }
        }
        root.addView(stopButton)

        searchBox = EditText(this).apply {
            hint = "Tìm tên (không phân biệt hoa/thường khi tìm)"
            setSingleLine(true)
            addTextChangedListener(SimpleTextWatcher { refreshList() })
        }
        root.addView(searchBox)

        val count = TextView(this).apply {
            text = "Danh sách tên đã lưu"
            textSize = 17f
        }
        root.addView(count)

        val scroll = ScrollView(this)
        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        setContentView(root)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 51)
        }
    }

    private fun startBubble() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Hãy cấp quyền hiển thị trên ứng dụng khác trước.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java))
            Toast.makeText(this, "Bong bóng đã bật.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Không bật được dịch vụ: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshList() {
        if (!::listContainer.isInitialized) return
        listContainer.removeAllViews()
        val all = Store.getNames(this)
        val query = if (::searchBox.isInitialized) searchBox.text.toString() else ""
        val filtered = all.withIndex().filter { (_, name) ->
            query.isEmpty() || name.contains(query, ignoreCase = true)
        }
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        if (filtered.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = if (all.isEmpty()) "Chưa có tên nào. Hãy bật bong bóng và lưu tên đầu tiên." else "Không tìm thấy tên phù hợp."
                setPadding(0, dp(12), 0, dp(12))
            })
        }
        filtered.forEach { indexed ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val label = TextView(this).apply {
                text = String.format("%03d  %s", indexed.index + 1, indexed.value)
                textSize = 15f
                setTextIsSelectable(true)
            }
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val delete = Button(this).apply {
                text = "Xóa"
                setOnClickListener {
                    Store.deleteName(this@MainActivity, indexed.index)
                    refreshList()
                }
            }
            row.addView(delete)
            listContainer.addView(row)
        }
    }
}

private class SimpleTextWatcher(val changed: () -> Unit) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changed() }
    override fun afterTextChanged(s: android.text.Editable?) {}
}
