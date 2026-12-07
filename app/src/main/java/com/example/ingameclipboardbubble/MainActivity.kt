package com.example.ingameclipboardbubble

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var searchBox: EditText
    private var activePage = PAGE_LIST
    private var selectedIds = linkedSetOf<String>()
    private var selectedGroup = "all"
    private var selectionMode = false
    private var favoriteOnly = false
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(value: Int) = (value * density).toInt()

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
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(8))
        }
        root.addView(TextView(this).apply {
            text = "Ingame Clipboard Bubble"
            textSize = 22f
            setTextColor(0xFF182235.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Chạm bóng để thu thập • Nhấn giữ để quản lý"
            textSize = 13f
            setTextColor(0xFF667085.toInt())
        })

        val permissions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        permissions.addView(actionButton("Cấp quyền nổi") {
            if (!Settings.canDrawOverlays(this@MainActivity)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")))
            } else toast("Đã có quyền bong bóng nổi.")
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        permissions.addView(actionButton("Bật bóng") { startBubble() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        permissions.addView(actionButton("Tắt bóng") {
            stopService(Intent(this, BubbleService::class.java))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(permissions)

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        nav.addView(actionButton("Danh sách") { showPage(PAGE_LIST) }, weightParams())
        nav.addView(actionButton("Nhóm") { showPage(PAGE_GROUPS) }, weightParams())
        nav.addView(actionButton("Lịch sử") { showPage(PAGE_HISTORY) }, weightParams())
        nav.addView(actionButton("Thùng rác") { showPage(PAGE_TRASH) }, weightParams())
        nav.addView(actionButton("Sao lưu") { showPage(PAGE_BACKUP) }, weightParams())
        nav.addView(actionButton("Bóng") { showPage(PAGE_SETTINGS) }, weightParams())
        root.addView(nav)

        searchBox = EditText(this).apply {
            hint = "Tìm tên (không phân biệt hoa/thường)"
            setSingleLine(true)
            addTextChangedListener(SimpleTextWatcher { if (activePage == PAGE_LIST) refreshList() })
        }
        root.addView(searchBox)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(actionButton("Chọn") {
            selectionMode = !selectionMode
            if (!selectionMode) selectedIds.clear()
            refreshList()
        }, weightParams())
        actions.addView(actionButton("Chọn tất cả") {
            selectedIds.clear()
            val query = searchBox.text.toString()
            Store.getEntries(this).filter {
                (selectedGroup == "all" || it.groupId == selectedGroup) &&
                    (!favoriteOnly || it.favorite) &&
                    (query.isEmpty() || it.value.contains(query, ignoreCase = true))
            }.forEach { selectedIds.add(it.id) }
            selectionMode = true
            refreshList()
        }, weightParams())
        actions.addView(actionButton("Bỏ chọn") {
            selectedIds.clear(); selectionMode = false; refreshList()
        }, weightParams())
        actions.addView(actionButton("Hoàn tác ↶") {
            if (Store.undo(this)) toast("Đã hoàn tác.") else toast("Không còn thao tác để hoàn tác.")
            selectedIds.clear(); refreshList()
        }, weightParams())
        actions.addView(actionButton("Làm lại ↷") {
            if (Store.redo(this)) toast("Đã làm lại.") else toast("Không còn thao tác để làm lại.")
            selectedIds.clear(); refreshList()
        }, weightParams())
        root.addView(actions)

        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this)
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
    }

    private fun weightParams() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 10f
        minWidth = 0
        minHeight = dp(42)
        setPadding(dp(3), 0, dp(3), 0)
        setOnClickListener { action() }
    }

    private fun showPage(page: String) {
        activePage = page
        selectedIds.clear()
        selectionMode = false
        searchBox.visibility = if (page == PAGE_LIST) View.VISIBLE else View.GONE
        refreshList()
    }

    private fun refreshList() {
        if (!::listContainer.isInitialized) return
        listContainer.removeAllViews()
        when (activePage) {
            PAGE_LIST -> renderNames()
            PAGE_GROUPS -> renderGroups()
            PAGE_HISTORY -> renderHistory()
            PAGE_TRASH -> renderTrash()
            PAGE_BACKUP -> renderBackup()
            PAGE_SETTINGS -> renderBubbleSettings()
        }
    }

    private fun renderNames() {
        val all = Store.getEntries(this)
        val query = searchBox.text.toString()
        val groups = Store.getGroups(this)
        val filtered = all.filter { entry ->
            (selectedGroup == "all" || entry.groupId == selectedGroup) &&
                (!favoriteOnly || entry.favorite) &&
                (query.isEmpty() || entry.value.contains(query, ignoreCase = true))
        }
        listContainer.addView(TextView(this).apply {
            text = "Đã lưu: ${all.size} tên • Đang hiển thị: ${filtered.size}"
            textSize = 13f
            setPadding(0, dp(6), 0, dp(6))
        })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(actionButton("Lọc nhóm") {
            val labels = mutableListOf("Tất cả nhóm")
            labels.addAll(groups.map { it.name })
            val ids = mutableListOf("all")
            ids.addAll(groups.map { it.id })
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Lọc danh sách theo nhóm")
                .setItems(labels.toTypedArray()) { _, which ->
                    selectedGroup = ids[which]; refreshList()
                }.show()
        }, weightParams())
        controls.addView(actionButton("Chuyển nhóm") { moveSelected() }, weightParams())
        controls.addView(actionButton("Xóa đã chọn") {
            val count = Store.deleteNames(this, selectedIds)
            selectedIds.clear(); selectionMode = false
            toast("Đã chuyển $count tên vào thùng rác."); refreshList()
        }, weightParams())
        controls.addView(actionButton("Sao chép") { copySelected() }, weightParams())
        controls.addView(actionButton(if (favoriteOnly) "★ Đang lọc" else "☆ Yêu thích") {
            favoriteOnly = !favoriteOnly
            refreshList()
        }, weightParams())
        controls.addView(actionButton("Sắp xếp") { showSortOptions() }, weightParams())
        controls.addView(actionButton("Dán nhiều tên") { promptBulkAdd() }, weightParams())
        listContainer.addView(controls)

        if (filtered.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = if (all.isEmpty()) "Chưa có tên nào. Hãy bật bong bóng và lưu tên đầu tiên."
                else "Không tìm thấy tên phù hợp."
                setPadding(0, dp(12), 0, dp(12))
            })
        }
        filtered.forEachIndexed { visibleIndex, entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            if (selectionMode) {
                row.addView(CheckBox(this).apply {
                    isChecked = entry.id in selectedIds
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedIds.add(entry.id) else selectedIds.remove(entry.id)
                    }
                })
            }
            val groupName = groups.firstOrNull { it.id == entry.groupId }?.name ?: "Chưa phân nhóm"
            row.setOnLongClickListener {
                val dragData = android.content.ClipData.newPlainText("icb_entry_id", entry.id)
                row.startDragAndDrop(dragData, View.DragShadowBuilder(row), null, 0)
                true
            }
            row.setOnDragListener { _, event ->
                when (event.action) {
                    android.view.DragEvent.ACTION_DRAG_STARTED -> true
                    android.view.DragEvent.ACTION_DROP -> {
                        val draggedId = event.clipData?.getItemAt(0)?.text?.toString()
                        if (draggedId != null && draggedId != entry.id) {
                            val ordered = Store.getEntries(this).map { it.id }.toMutableList()
                            val from = ordered.indexOf(draggedId)
                            val to = ordered.indexOf(entry.id)
                            if (from >= 0 && to >= 0) {
                                val moving = ordered.removeAt(from)
                                ordered.add(to, moving)
                                Store.reorder(this, ordered)
                                refreshList()
                            }
                        }
                        true
                    }
                    else -> true
                }
            }
            row.addView(TextView(this).apply {
                text = String.format("%03d  %s\n%s", visibleIndex + 1, entry.value, groupName)
                textSize = 14f
                setTextIsSelectable(true)
                setPadding(dp(4), dp(6), dp(4), dp(6))
                setOnClickListener {
                    if (selectionMode) {
                        if (entry.id in selectedIds) selectedIds.remove(entry.id) else selectedIds.add(entry.id)
                        refreshList()
                    } else {
                        val clip = android.content.ClipData.newPlainText("ICB name", entry.value)
                        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(clip)
                        toast("Đã sao chép.")
                    }
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(actionButton(if (entry.favorite) "★" else "☆") {
                Store.toggleFavorite(this, entry.id)
                refreshList()
            })
            row.addView(actionButton("Ghi chú") { promptNote(entry.id, entry.note) })
            row.addView(actionButton("Nhóm") {
                val options = groups.map { it.name }.toTypedArray()
                AlertDialog.Builder(this).setTitle("Chuyển nhóm")
                    .setItems(options) { _, which ->
                        Store.moveNames(this, setOf(entry.id), groups[which].id); refreshList()
                    }.show()
            })
            row.addView(actionButton("Xóa") {
                Store.deleteNames(this, setOf(entry.id)); refreshList()
            })
            listContainer.addView(row)
            if (visibleIndex < filtered.lastIndex) listContainer.addView(View(this).apply {
                setBackgroundColor(0xFFE6EAF0.toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            })
        }
    }




    private fun showSortOptions() {
        val options = arrayOf("A–Z", "Mới thêm trước", "Cũ thêm trước")
        AlertDialog.Builder(this).setTitle("Sắp xếp danh sách")
            .setItems(options) { _, which ->
                val entries = Store.getEntries(this)
                val sorted = when (which) {
                    0 -> entries.sortedBy { it.value.lowercase(java.util.Locale.ROOT) }
                    1 -> entries.sortedByDescending { it.createdAt }
                    else -> entries.sortedBy { it.createdAt }
                }
                if (Store.reorder(this, sorted.map { it.id })) toast("Đã sắp xếp danh sách.")
                refreshList()
            }.show()
    }

    private fun promptNote(id: String, currentNote: String) {
        val input = EditText(this).apply {
            setText(currentNote)
            hint = "Ghi chú cho tên này"
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP
            setSingleLine(false)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        AlertDialog.Builder(this).setTitle("Ghi chú")
            .setView(input)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Lưu") { _, _ ->
                if (Store.updateNote(this, id, input.text.toString())) toast("Đã lưu ghi chú.")
                refreshList()
            }.show()
    }

    private fun promptBulkAdd() {
        val input = EditText(this).apply {
            hint = "Dán mỗi tên trên một dòng"
            minLines = 4
            maxLines = 10
            gravity = Gravity.TOP
            setSingleLine(false)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        AlertDialog.Builder(this).setTitle("Thêm nhiều tên")
            .setMessage("Mỗi dòng là một tên. ICB giữ nguyên ký tự và khoảng trắng ở đầu/cuối dòng; dòng trống được bỏ qua.")
            .setView(input)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Thêm") { _, _ ->
                val lines = input.text.toString().split(Regex("\\r?\\n"))
                val count = Store.addNames(this, lines)
                toast("Đã thêm $count tên mới.")
                refreshList()
            }.show()
    }

    private fun moveSelected() {
        if (selectedIds.isEmpty()) { toast("Hãy chọn tên trước."); return }
        val groups = Store.getGroups(this)
        AlertDialog.Builder(this).setTitle("Chuyển các tên đã chọn")
            .setItems(groups.map { it.name }.toTypedArray()) { _, which ->
                val ok = Store.moveNames(this, selectedIds, groups[which].id)
                selectedIds.clear(); selectionMode = false
                toast(if (ok) "Đã chuyển nhóm." else "Không có thay đổi.")
                refreshList()
            }.show()
    }

    private fun copySelected() {
        val selected = Store.getEntries(this).filter { it.id in selectedIds }
        if (selected.isEmpty()) { toast("Hãy chọn tên trước."); return }
        val text = selected.joinToString("\n") { it.value }
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
            .setPrimaryClip(android.content.ClipData.newPlainText("ICB names", text))
        toast("Đã sao chép ${selected.size} tên.")
    }

    private fun renderGroups() {
        val groups = Store.getGroups(this)
        listContainer.addView(actionButton("+ Tạo nhóm mới") { promptGroupName() })
        groups.forEach { group ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val count = Store.getEntries(this).count { it.groupId == group.id }
            row.addView(TextView(this).apply {
                text = "${group.name}  ($count)"
                textSize = 16f
                setPadding(dp(4), dp(12), dp(4), dp(12))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (!group.isDefault) {
                row.addView(actionButton("Đổi tên") { promptGroupName(group.id, group.name) })
                row.addView(actionButton("Xóa nhóm") {
                    AlertDialog.Builder(this).setMessage("Xóa nhóm này? Các tên bên trong sẽ chuyển về Chưa phân nhóm.")
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Xóa") { _, _ -> Store.deleteGroup(this, group.id); refreshList() }
                        .show()
                })
            }
            listContainer.addView(row)
        }
    }

    private fun promptGroupName(id: String? = null, old: String = "") {
        val input = EditText(this).apply { setText(old); hint = "Tên nhóm" }
        AlertDialog.Builder(this).setTitle(if (id == null) "Tạo nhóm" else "Đổi tên nhóm")
            .setView(input).setNegativeButton("Hủy", null)
            .setPositiveButton("Lưu") { _, _ ->
                val value = input.text.toString()
                val ok = if (id == null) Store.createGroup(this, value) else Store.renameGroup(this, id, value)
                toast(if (ok) "Đã lưu nhóm." else "Tên nhóm không hợp lệ hoặc đã tồn tại.")
                refreshList()
            }.show()
    }

    private fun renderHistory() {
        val recent = Store.getRecent(this).asReversed()
        val entries = Store.getEntries(this)
        val groups = Store.getGroups(this)
        val stats = buildString {
            append("Tổng tên: ${entries.size} • Yêu thích: ${entries.count { it.favorite }}\\n")
            groups.forEach { group ->
                append("${group.name}: ${entries.count { it.groupId == group.id }}  ")
            }
            append("\\nGần đây: ${recent.count { it.result == "saved" }} đã lưu • ${recent.count { it.result == "duplicate" }} trùng")
        }
        listContainer.addView(TextView(this).apply {
            text = stats
            textSize = 13f
            setPadding(0, dp(6), 0, dp(8))
        })
        listContainer.addView(TextView(this).apply {
            text = "100 hoạt động thu thập gần đây nhất"
            textSize = 14f; setPadding(0, dp(8), 0, dp(8))
        })
        recent.forEach { item ->
            listContainer.addView(TextView(this).apply {
                text = "${item.value}\n${item.result} • ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.time))}"
                textSize = 14f; setPadding(dp(4), dp(8), dp(4), dp(8))
            })
        }
        if (recent.isEmpty()) listContainer.addView(TextView(this).apply { text = "Chưa có lịch sử." })
    }

    private fun renderTrash() {
        val trash = Store.getTrash(this)
        val selected = linkedSetOf<String>()
        listContainer.addView(TextView(this).apply { text = "Tên đã xóa có thể khôi phục hoặc xóa vĩnh viễn." })
        trash.forEach { item ->
            listContainer.addView(CheckBox(this).apply {
                text = item.value
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(item.id) else selected.remove(item.id)
                }
            })
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(actionButton("Khôi phục đã chọn") {
            val n = Store.restoreTrash(this, selected); toast("Đã khôi phục $n tên."); refreshList()
        }, weightParams())
        actions.addView(actionButton("Xóa vĩnh viễn") {
            if (selected.isEmpty()) { toast("Hãy chọn tên."); return@actionButton }
            AlertDialog.Builder(this).setMessage("Không thể hoàn tác việc xóa vĩnh viễn. Tiếp tục?")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Xóa") { _, _ ->
                    val n = Store.permanentlyDeleteTrash(this, selected)
                    toast("Đã xóa vĩnh viễn $n tên."); refreshList()
                }.show()
        }, weightParams())
        listContainer.addView(actions)
        if (trash.isEmpty()) listContainer.addView(TextView(this).apply { text = "Thùng rác đang trống." })
    }


    private fun renderBubbleSettings() {
        val settings = getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE)
        val sizeValue = settings.getInt(BubbleService.KEY_BUBBLE_SIZE, 54).coerceIn(42, 80)
        val opacityValue = settings.getInt(BubbleService.KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100)
        val lockedValue = settings.getBoolean(BubbleService.KEY_BUBBLE_LOCKED, false)
        listContainer.addView(TextView(this).apply {
            text = "Tùy chỉnh bong bóng nổi"
            textSize = 18f
            setPadding(0, dp(10), 0, dp(10))
        })
        val sizeLabel = TextView(this).apply { text = "Kích thước: $sizeValue dp" }
        listContainer.addView(sizeLabel)
        val sizeBar = SeekBar(this).apply {
            max = 38
            progress = sizeValue - 42
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    sizeLabel.text = "Kích thước: ${progress + 42} dp"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        listContainer.addView(sizeBar)
        val opacityLabel = TextView(this).apply { text = "Độ trong suốt: $opacityValue%" }
        listContainer.addView(opacityLabel)
        val opacityBar = SeekBar(this).apply {
            max = 70
            progress = opacityValue - 30
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    opacityLabel.text = "Độ trong suốt: ${progress + 30}%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        listContainer.addView(opacityBar)
        val locked = CheckBox(this).apply {
            text = "Khóa vị trí (không cho kéo bong bóng)"
            isChecked = lockedValue
        }
        listContainer.addView(locked)
        listContainer.addView(actionButton("Áp dụng cài đặt") {
            settings.edit()
                .putInt(BubbleService.KEY_BUBBLE_SIZE, sizeBar.progress + 42)
                .putInt(BubbleService.KEY_BUBBLE_OPACITY, opacityBar.progress + 30)
                .putBoolean(BubbleService.KEY_BUBBLE_LOCKED, locked.isChecked)
                .apply()
            sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
            toast("Đã áp dụng cài đặt bong bóng.")
        })
        listContainer.addView(actionButton("Hướng dẫn nhanh") {
            AlertDialog.Builder(this).setTitle("Hướng dẫn ICB")
                .setMessage("• Chạm bong bóng: thu thập clipboard hiện tại.\n• Nhấn giữ bong bóng: mở trình quản lý.\n• Chạm tên: sao chép; bật Chọn để thao tác nhiều tên.\n• Kéo giữ một dòng rồi thả lên dòng khác để đổi thứ tự.\n• Nhóm mặc định và nhóm tự tạo dùng chung danh sách.\n• Hoàn tác/Làm lại hỗ trợ nhiều bước.\n• Lịch sử giữ 100 hoạt động gần đây.\n• Sao lưu có xuất/nhập JSON và tối đa 10 điểm khôi phục tự động.\n• Không gỡ ứng dụng hoặc xóa dữ liệu khi cập nhật APK.")
                .setPositiveButton("Đã hiểu", null).show()
        })
        listContainer.addView(actionButton("Đặt lại vị trí mặc định") {
            settings.edit().remove(BubbleService.KEY_BUBBLE_X).remove(BubbleService.KEY_BUBBLE_Y).apply()
            sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
            toast("Đã đặt lại vị trí. Nếu bóng chưa di chuyển, hãy tắt rồi bật lại.")
        })
        listContainer.addView(TextView(this).apply {
            text = "Kéo bong bóng để đổi vị trí. Vị trí được ghi nhớ tự động sau khi thả."
            textSize = 13f
            setPadding(0, dp(10), 0, dp(10))
        })
    }

    private fun renderBackup() {
        val backupLabels = Store.getAutomaticBackupLabels(this)
        listContainer.addView(TextView(this).apply {
            text = "Sao lưu JSON • Tự động giữ tối đa 10 điểm khôi phục trước khi thay đổi dữ liệu."
            textSize = 15f; setPadding(0, dp(8), 0, dp(8))
        })
        listContainer.addView(actionButton("Khôi phục bản sao tự động (${backupLabels.size})") {
            if (backupLabels.isEmpty()) { toast("Chưa có bản sao tự động."); return@actionButton }
            AlertDialog.Builder(this).setTitle("Chọn điểm khôi phục")
                .setItems(backupLabels.toTypedArray()) { _, which ->
                    AlertDialog.Builder(this).setMessage("Khôi phục sẽ thay dữ liệu hiện tại bằng bản sao đã chọn. Trạng thái hiện tại cũng được sao lưu trước.")
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Khôi phục") { _, _ ->
                            if (Store.restoreAutomaticBackup(this, which)) toast("Đã khôi phục bản sao.")
                            else toast("Không thể khôi phục bản sao.")
                            refreshList()
                        }.show()
                }.show()
        })
        listContainer.addView(actionButton("Xuất JSON") {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "ICB-backup.json")
            }, REQUEST_EXPORT)
        })
        listContainer.addView(actionButton("Nhập JSON") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            }, REQUEST_IMPORT)
        })
        listContainer.addView(TextView(this).apply {
            text = "Khi nhập, ICB sẽ kiểm tra định dạng trước. Bạn được xem trước số lượng tên và chọn gộp hoặc thay thế."
            textSize = 13f; setPadding(0, dp(8), 0, dp(8))
        })
    }

    @Deprecated("Deprecated in Android API, kept for compatibility with minSdk 26")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQUEST_EXPORT -> exportTo(uri)
            REQUEST_IMPORT -> importFrom(uri)
        }
    }

    private fun exportTo(uri: Uri) {
        try {
            contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(Store.exportJson(this))
            } ?: throw IllegalStateException("Không mở được tệp đích")
            toast("Đã xuất bản sao JSON.")
        } catch (e: Exception) { toast("Xuất thất bại: ${e.message}") }
    }

    private fun importFrom(uri: Uri) {
        val raw = try {
            contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw IllegalStateException("Không đọc được tệp")
        } catch (e: Exception) { toast("Không đọc được JSON: ${e.message}"); return }
        val names = Store.previewImportNames(raw)
        if (names == null || names.isEmpty()) {
            toast("Tệp JSON không hợp lệ hoặc không có tên. Dữ liệu hiện tại không bị thay đổi.")
            return
        }

        val selected = linkedSetOf<Int>().apply { names.indices.forEach { add(it) } }
        val previewBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        previewBox.addView(TextView(this).apply {
            text = "Tệp có ${names.size} tên. Bỏ chọn những tên không muốn nhập."
            textSize = 14f
        })
        var syncingChecks = false
        val selectAll = CheckBox(this).apply { text = "Chọn tất cả"; isChecked = true }
        previewBox.addView(selectAll)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val checks = mutableListOf<CheckBox>()
        names.forEachIndexed { index, name ->
            val check = CheckBox(this).apply {
                text = if (name.isEmpty()) "(Chuỗi rỗng)" else name
                isChecked = true
                setOnCheckedChangeListener { _, checked ->
                    if (!syncingChecks) {
                        if (checked) selected.add(index) else selected.remove(index)
                        syncingChecks = true
                        selectAll.isChecked = selected.size == names.size
                        syncingChecks = false
                    }
                }
            }
            checks.add(check)
            list.addView(check)
        }
        selectAll.setOnCheckedChangeListener { _, checked ->
            if (!syncingChecks) {
                syncingChecks = true
                checks.forEachIndexed { i, box ->
                    box.isChecked = checked
                    if (checked) selected.add(i) else selected.remove(i)
                }
                syncingChecks = false
            }
        }
        val scroll = ScrollView(this).apply { addView(list) }
        previewBox.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(300)
        ))
        val dialog = AlertDialog.Builder(this)
            .setTitle("Xem trước và chọn dữ liệu")
            .setView(previewBox)
            .setNegativeButton("Hủy", null)
            .setNeutralButton("Gộp", null)
            .setPositiveButton("Thay thế", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (selected.isEmpty()) { toast("Hãy chọn ít nhất một tên."); return@setOnClickListener }
                val ok = Store.importJsonSelected(this, raw, false, selected.toSet())
                toast(if (ok) "Đã gộp dữ liệu đã chọn." else "Không thể nhập tệp này.")
                dialog.dismiss()
                refreshList()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (selected.isEmpty()) { toast("Hãy chọn ít nhất một tên."); return@setOnClickListener }
                AlertDialog.Builder(this)
                    .setMessage("Thay thế sẽ thay dữ liệu hiện tại bằng các tên đã chọn trong tệp. Tiếp tục?")
                    .setNegativeButton("Hủy", null)
                    .setPositiveButton("Thay thế") { _, _ ->
                        val ok = Store.importJsonSelected(this, raw, true, selected.toSet())
                        toast(if (ok) "Đã thay thế dữ liệu." else "Không thể nhập tệp này.")
                        refreshList()
                    }.show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 51)
    }

    private fun startBubble() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Hãy cấp quyền hiển thị trên ứng dụng khác trước."); return
        }
        try {
            ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java))
            toast("Bong bóng đã bật.")
        } catch (e: Exception) { toast("Không bật được dịch vụ: ${e.message}") }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        private const val PAGE_LIST = "list"
        private const val PAGE_GROUPS = "groups"
        private const val PAGE_HISTORY = "history"
        private const val PAGE_TRASH = "trash"
        private const val PAGE_BACKUP = "backup"
        private const val PAGE_SETTINGS = "settings"
        private const val REQUEST_EXPORT = 71
        private const val REQUEST_IMPORT = 72
    }
}

private class SimpleTextWatcher(val changed: () -> Unit) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changed() }
    override fun afterTextChanged(s: android.text.Editable?) {}
}
