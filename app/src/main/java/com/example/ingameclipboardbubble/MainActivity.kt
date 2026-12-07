package com.example.ingameclipboardbubble

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var mainNamesContainer: LinearLayout
    private lateinit var customTarget: EditText
    private var mainSearchQuery = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        buildScreen()
        refreshScreen()
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) refreshScreen()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        root.addView(TextView(this).apply {
            text = "Ingame Clipboard Bubble"
            textSize = 22f
            setTextColor(0xFF182235.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Sao chép tên trong game → chạm bóng ICB → lưu vào kho thu thập tạm."
            textSize = 14f
            setPadding(0, dp(4), 0, dp(8))
        })

        root.addView(Button(this).apply {
            text = "Cấp quyền bong bóng nổi"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    ))
                } else toast("Đã có quyền bong bóng nổi.")
            }
        })
        root.addView(Button(this).apply {
            text = "Bật bong bóng ICB"
            setOnClickListener { startBubble() }
        })
        root.addView(Button(this).apply {
            text = "Tắt bong bóng ICB"
            setOnClickListener { stopService(Intent(this@MainActivity, BubbleService::class.java)) }
        })

        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
    }

    private fun refreshScreen() {
        if (!::content.isInitialized) return
        content.removeAllViews()
        sendBroadcast(Intent(BubbleService.ACTION_BATCH_CHANGED).setPackage(packageName))

        sectionTitle("1. TẠO ĐỢT THU THẬP")
        content.addView(TextView(this).apply {
            text = "Chọn số tên mong muốn trong một đợt. Có thể kết thúc sớm nếu không còn bạn bè để sao chép."
            textSize = 13f
        })

        val choices = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf(5, 6, 10).forEach { value ->
            choices.addView(Button(this).apply {
                text = "$value tên"
                setOnClickListener {
                    customTarget.setText(value.toString())
                    createBatch(value)
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            })
        }
        content.addView(choices)

        customTarget = EditText(this).apply {
            hint = "Số lượng tùy chỉnh (1–500)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        content.addView(customTarget)
        content.addView(Button(this).apply {
            text = "Tạo đợt theo số lượng"
            setOnClickListener {
                val target = customTarget.text.toString().toIntOrNull()
                if (target == null || target !in 1..500) {
                    toast("Nhập số lượng từ 1 đến 500.")
                } else createBatch(target)
            }
        })

        sectionTitle("2. KHO THU THẬP TẠM")
        val batches = Store.getBatches(this).asReversed()
        if (batches.isEmpty()) {
            content.addView(infoText("Chưa có đợt nào. Chọn 5, 6, 10 hoặc nhập số lượng để bắt đầu."))
        }
        batches.forEach { batch ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setBackgroundColor(0xFFF1F4F9.toInt())
            }
            val status = when (batch.status) {
                Store.BATCH_COLLECTING -> "Đang thu thập"
                Store.BATCH_PAUSED -> "Tạm dừng"
                Store.BATCH_COMPLETED -> if (batch.names.size >= batch.target) "Hoàn tất đủ" else "Hoàn tất sớm"
                Store.BATCH_IMPORTED -> "Đã nhập danh sách chính"
                else -> batch.status
            }
            card.addView(TextView(this).apply {
                text = "Đợt #${batch.id.toString().takeLast(5)}  •  ${batch.names.size}/${batch.target}  •  $status"
                textSize = 15f
                setTextColor(0xFF182235.toInt())
            })
            batch.names.forEachIndexed { index, name ->
                card.addView(TextView(this).apply {
                    text = "${index + 1}. $name"
                    textSize = 14f
                    setTextIsSelectable(true)
                    setPadding(dp(4), dp(3), dp(4), dp(3))
                })
            }

            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            when (batch.status) {
                Store.BATCH_COLLECTING -> {
                    actions.addView(smallButton("Tạm dừng") {
                        Store.pauseBatch(this@MainActivity, batch.id)
                        refreshScreen()
                    })
                    actions.addView(smallButton("Hoàn tất sớm") {
                        Store.completeBatchEarly(this@MainActivity, batch.id)
                        refreshScreen()
                    })
                }
                Store.BATCH_PAUSED -> actions.addView(smallButton("Tiếp tục") {
                    if (Store.resumeBatch(this@MainActivity, batch.id)) refreshScreen()
                    else toast("Hãy tạm dừng đợt đang chạy trước.")
                })
            }
            if (batch.status != Store.BATCH_IMPORTED && batch.status != Store.BATCH_COLLECTING && batch.names.isNotEmpty()) {
                actions.addView(smallButton("Nhập danh sách chính") {
                    val added = Store.importBatch(this@MainActivity, batch.id)
                    toast("Đã nhập $added tên mới vào danh sách chính.")
                    refreshScreen()
                })
            }
            if (batch.status != Store.BATCH_COLLECTING) {
                actions.addView(smallButton("Xóa đợt") {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Xóa đợt thu thập?")
                        .setMessage("Các tên chưa nhập từ đợt này sẽ bị xóa khỏi kho tạm. Danh sách chính không bị ảnh hưởng.")
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Xóa") { _, _ ->
                            Store.deleteBatch(this@MainActivity, batch.id)
                            refreshScreen()
                        }
                        .show()
                })
            }
            card.addView(actions)
            content.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }

        sectionTitle("3. DANH SÁCH CHÍNH")
        val names = Store.getNames(this)
        content.addView(infoText("Đã có ${names.size} tên trong danh sách chính. Tên chỉ được chuyển vào đây khi bạn xác nhận nhập nhóm."))
        content.addView(EditText(this).apply {
            hint = "Tìm tên (không phân biệt hoa/thường khi tìm)"
            setSingleLine(true)
            setText(mainSearchQuery)
            addTextChangedListener(SimpleTextWatcher { value ->
                mainSearchQuery = value
                refreshMainNames()
            })
        })
        mainNamesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(mainNamesContainer)
        refreshMainNames()
    }

    private fun refreshMainNames() {
        if (!::mainNamesContainer.isInitialized) return
        mainNamesContainer.removeAllViews()
        val names = Store.getNames(this)
        val filtered = names.withIndex().filter { (_, name) ->
            mainSearchQuery.isEmpty() || name.contains(mainSearchQuery, ignoreCase = true)
        }
        filtered.forEach { indexed ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply {
                text = "${indexed.index + 1}. ${indexed.value}"
                textSize = 14f
                setTextIsSelectable(true)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(smallButton("Xóa") {
                Store.deleteName(this@MainActivity, indexed.index)
                refreshScreen()
            })
            mainNamesContainer.addView(row)
        }
        if (filtered.isEmpty()) {
            mainNamesContainer.addView(infoText(if (names.isEmpty()) "Danh sách chính chưa có tên." else "Không tìm thấy tên phù hợp."))
        }
    }
    private fun sectionTitle(value: String) {
        content.addView(TextView(this).apply {
            text = value
            textSize = 17f
            setTextColor(0xFF2456A6.toInt())
            setPadding(0, dp(12), 0, dp(5))
        })
    }

    private fun infoText(value: String) = TextView(this).apply {
        text = value
        textSize = 13f
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun smallButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 11f
        minHeight = dp(40)
        setPadding(dp(5), 0, dp(5), 0)
        setOnClickListener { action() }
    }

    private fun createBatch(target: Int) {
        if (Store.createBatch(this, target)) {
            toast("Đã tạo đợt mới: mục tiêu $target tên.")
            refreshScreen()
        } else {
            toast("Đang có một đợt thu thập hoạt động. Hãy tạm dừng hoặc hoàn tất đợt đó trước.")
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 51)
    }

    private fun startBubble() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Hãy cấp quyền hiển thị trên ứng dụng khác trước.")
            return
        }
        try {
            ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java))
            toast("Bong bóng đã bật.")
        } catch (e: Exception) {
            toast("Không bật được dịch vụ: ${e.message}")
        }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

private class SimpleTextWatcher(val changed: (String) -> Unit) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changed(s?.toString().orEmpty()) }
    override fun afterTextChanged(s: android.text.Editable?) {}
}
