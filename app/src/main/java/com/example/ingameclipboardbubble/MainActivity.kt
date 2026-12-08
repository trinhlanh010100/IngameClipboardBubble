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
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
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
    private lateinit var listScroll: ScrollView
    private lateinit var selectionActionContainer: LinearLayout
    private lateinit var searchBox: EditText
    private lateinit var clearSearchButton: TextView
    private lateinit var backButton: Button
    private lateinit var statusPanel: LinearLayout
    private lateinit var statusSummary: TextView
    private lateinit var statusDetails: LinearLayout
    private var statusExpanded = false
    private var activePage = PAGE_DASHBOARD
    private val pageStack = java.util.ArrayDeque<String>()
    private var selectedIds = linkedSetOf<String>()
    private val selectedRecentIds = linkedSetOf<String>()
    private val selectedTrashIds = linkedSetOf<String>()
    private var historySelectionMode = false
    private var historyFilter = "all"
    private var selectedGroup = "all"
    private var selectionMode = false
    private var favoriteOnly = false
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(value: Int) = (value * density).toInt()

    private fun isDarkTheme(): Boolean {
        val prefs = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        return when (prefs.getString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT)) {
            BubbleService.THEME_DARK -> true
            BubbleService.THEME_SYSTEM -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
    }

    private fun themeColor(lightColor: Int): Int {
        if (!isDarkTheme()) return lightColor
        return when (lightColor) {
            0xFFFFFFFF.toInt() -> 0xFF111923.toInt()
            0xFF182235.toInt() -> 0xFFF2F4F7.toInt()
            0xFF667085.toInt() -> 0xFFAAB4C2.toInt()
            0xFFF3F6FB.toInt() -> 0xFF1B2635.toInt()
            0xFFDCE4EF.toInt() -> 0xFF344256.toInt()
            0xFF245B8F.toInt() -> 0xFF8AB4F8.toInt()
            0xFF22C55E.toInt() -> 0xFF3CCB83.toInt()
            0xFFF4B740.toInt() -> 0xFFF2C45C.toInt()
            0xFFEF4444.toInt() -> 0xFFFF7777.toInt()
            0xFF3B82F6.toInt() -> 0xFF8AB4F8.toInt()
            0xFFFAFBFD.toInt() -> 0xFF202B3A.toInt()
            0xFFE4EAF2.toInt() -> 0xFF39485D.toInt()
            0xFFEAF7EF.toInt() -> 0xFF19382C.toInt()
            0xFF18794E.toInt() -> 0xFF65D6A0.toInt()
            0xFF475467.toInt() -> 0xFFCBD3DE.toInt()
            0xFFE0A000.toInt() -> 0xFFF2C45C.toInt()
            0xFF98A2B3.toInt() -> 0xFF7E8A9B.toInt()
            0xFFE6EAF0.toInt() -> 0xFF39485D.toInt()
            0xFFF0F3F8.toInt() -> 0xFF202B3A.toInt()
            else -> lightColor
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val themePrefs = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        val selectedTheme = themePrefs.getString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT)
        val useDarkTheme = selectedTheme == BubbleService.THEME_DARK ||
            (selectedTheme == BubbleService.THEME_SYSTEM &&
                (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        setTheme(if (useDarkTheme) R.style.AppThemeDark else R.style.AppTheme)
        super.onCreate(savedInstanceState)
        buildScreen()
        searchBox.visibility = View.GONE
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                OnBackInvokedCallback { handleBack() }
            )
        }
        refreshList()
        root.post {
            showFirstRunGuide()
            if (intent.getBooleanExtra(BubbleService.EXTRA_OPEN_QUICK_PANEL, false)) showQuickActionsDialog()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent == null) return
        setIntent(intent)
        if (intent.getBooleanExtra(BubbleService.EXTRA_OPEN_QUICK_PANEL, false)) {
            root.post { showQuickActionsDialog() }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshList()
        if (::statusSummary.isInitialized && ::statusDetails.isInitialized) refreshStatusPanel()
    }

    private fun buildScreen() {
        val dark = isDarkTheme()
        window.statusBarColor = if (dark) 0xFF111923.toInt() else android.graphics.Color.WHITE
        window.navigationBarColor = if (dark) 0xFF111923.toInt() else android.graphics.Color.WHITE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (dark) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        root = LinearLayout(this).apply {
            setBackgroundColor(themeColor(0xFFFFFFFF.toInt()))
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "Ingame Clipboard"
            textSize = 21f
            setTextColor(themeColor(0xFF182235.toInt()))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(actionButton("☰") { showTaskMenu() }.apply {
            textSize = 22f
            minWidth = dp(48)
            minHeight = dp(48)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
            marginStart = dp(8)
        })
        root.addView(header)
        root.addView(TextView(this).apply {
            text = "Chạm 1 lần: lưu clipboard • Chạm 2 lần: tác vụ nhanh • Giữ + kéo: di chuyển"
            textSize = 12f
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(0, dp(2), 0, dp(6))
        })

        statusPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(themeColor(0xFFF3F6FB.toInt()))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), themeColor(0xFFDCE4EF.toInt()))
            }
        }
        statusPanel.addView(TextView(this).apply {
            text = "TRẠNG THÁI & QUYỀN"
            textSize = 11f
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(dp(4), dp(2), dp(4), dp(2))
        })
        statusSummary = TextView(this).apply {
            textSize = 13f
            setTextColor(themeColor(0xFF182235.toInt()))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(7), dp(4), dp(7))
            setOnClickListener {
                statusExpanded = !statusExpanded
                statusDetails.visibility = if (statusExpanded) View.VISIBLE else View.GONE
                refreshStatusPanel()
            }
        }
        statusPanel.addView(statusSummary)
        statusDetails = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        statusPanel.addView(statusDetails)
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        searchBox = EditText(this).apply {
            hint = "Tìm tên ingame hoặc ghi chú..."
            setSingleLine(true)
            addTextChangedListener(SimpleTextWatcher {
                clearSearchButton.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
                if (activePage == PAGE_LIST || activePage == PAGE_GUIDE || activePage == PAGE_HISTORY) refreshList()
            })
        }
        searchRow.addView(searchBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        clearSearchButton = TextView(this).apply {
            text = "✕"
            textSize = 18f
            gravity = Gravity.CENTER
            contentDescription = "Xóa nội dung tìm kiếm"
            minWidth = dp(44)
            minHeight = dp(48)
            visibility = View.GONE
            setOnClickListener {
                searchBox.text?.clear()
                searchBox.requestFocus()
            }
        }
        searchRow.addView(clearSearchButton, LinearLayout.LayoutParams(dp(44), dp(48)))
        root.addView(searchRow)

        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(listContainer)
        }
        root.addView(listScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        selectionActionContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(2), 0, dp(2))
        }
        root.addView(selectionActionContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        backButton = actionButton("← Quay lại") { handleBack() }.apply {
            isEnabled = activePage != PAGE_DASHBOARD
            alpha = if (isEnabled) 1f else 0.45f
        }
        bottomBar.addView(backButton, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(4) })
        bottomBar.addView(actionButton("⌂ Trang chính") {
            if (activePage != PAGE_DASHBOARD) showPage(PAGE_DASHBOARD)
        }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginStart = dp(4) })
        root.addView(bottomBar)
        setContentView(root)
        refreshStatusPanel()
    }

    private fun weightParams() = LinearLayout.LayoutParams(0, dp(52), 1f).apply {
        setMargins(dp(3), dp(2), dp(3), dp(2))
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 12f
        minWidth = 0
        minHeight = dp(48)
        gravity = Gravity.CENTER
        maxLines = 2
        setPadding(dp(6), dp(4), dp(6), dp(4))
        backgroundTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()))
        setTextColor(android.graphics.Color.WHITE)
        setOnClickListener { action() }
    }

    private fun showPage(page: String) {
        if (page == activePage) return
        if (page == PAGE_DASHBOARD) pageStack.clear() else pageStack.addLast(activePage)
        activePage = page
        backButton.isEnabled = page != PAGE_DASHBOARD
        backButton.alpha = if (backButton.isEnabled) 1f else 0.45f
        selectedIds.clear()
        selectionMode = false
        if (page == PAGE_GUIDE) searchBox.setText("")
        if (page != PAGE_HISTORY) {
            historySelectionMode = false
            selectedRecentIds.clear()
        }
        if (page != PAGE_TRASH) selectedTrashIds.clear()
        searchBox.visibility = if (page == PAGE_LIST || page == PAGE_GUIDE || page == PAGE_HISTORY) View.VISIBLE else View.GONE
        refreshList()
    }

    @Deprecated("Deprecated by Android; retained for Back compatibility")
    override fun onBackPressed() {
        handleBack()
    }

    private fun handleBack() {
        if (historySelectionMode) {
            historySelectionMode = false
            selectedRecentIds.clear()
            refreshList()
            return
        }
        if (selectionMode) {
            selectionMode = false
            selectedIds.clear()
            refreshList()
            return
        }
        if (!pageStack.isEmpty()) {
            activePage = pageStack.removeLast()
            backButton.isEnabled = activePage != PAGE_DASHBOARD
            backButton.alpha = if (backButton.isEnabled) 1f else 0.45f
            searchBox.visibility = if (activePage == PAGE_LIST || activePage == PAGE_GUIDE || activePage == PAGE_HISTORY) View.VISIBLE else View.GONE
            refreshList()
            return
        }
        if (activePage != PAGE_DASHBOARD) {
            activePage = PAGE_DASHBOARD
            backButton.isEnabled = false
            backButton.alpha = 0.45f
            searchBox.visibility = View.GONE
            refreshList()
            return
        }
        if (!isFinishing) super.onBackPressed()
    }

    private fun renderDashboard() {
        val entries = Store.getEntries(this)
        val groups = Store.getGroups(this)
        val recent = Store.getRecent(this).asReversed()
        val trash = Store.getTrash(this)
        listContainer.addView(TextView(this).apply {
            text = "TỔNG QUAN"
            textSize = 12f
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(0, dp(8), 0, dp(8))
        })
        fun stat(label: String, value: Int, action: () -> Unit) = TextView(this).apply {
            val display = SpannableStringBuilder("$label\n$value")
            display.setSpan(ForegroundColorSpan(themeColor(0xFF667085.toInt())), 0, label.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            display.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                label.length + 1, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            display.setSpan(ForegroundColorSpan(themeColor(0xFF245B8F.toInt())),
                label.length + 1, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text = display
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(14), dp(8), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(themeColor(0xFFF3F6FB.toInt()))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), themeColor(0xFFDCE4EF.toInt()))
            }
            elevation = dp(1).toFloat()
            minimumHeight = dp(88)
            setOnClickListener { action() }
        }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(stat("Tổng số tên", entries.size) { selectedGroup = "all"; favoriteOnly = false; showPage(PAGE_LIST) }, LinearLayout.LayoutParams(0, dp(92), 1f).apply { marginEnd = dp(4) })
        row1.addView(stat("Số nhóm", groups.size) { showPage(PAGE_GROUPS) }, LinearLayout.LayoutParams(0, dp(92), 1f).apply { marginStart = dp(4) })
        listContainer.addView(row1)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(stat("Yêu thích", entries.count { it.favorite }) {
            selectedGroup = "all"; favoriteOnly = true; showPage(PAGE_LIST)
        }, LinearLayout.LayoutParams(0, dp(92), 1f).apply { marginEnd = dp(4) })
        row2.addView(stat("Thùng rác", trash.size) { showPage(PAGE_TRASH) }, LinearLayout.LayoutParams(0, dp(92), 1f).apply { marginStart = dp(4) })
        listContainer.addView(row2)
        val primaryDestinations = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        primaryDestinations.addView(actionButton("☷ Danh sách tên") {
            selectedGroup = "all"; favoriteOnly = false; showPage(PAGE_LIST)
        }, weightParams())
        primaryDestinations.addView(actionButton("▦ Quản lý nhóm") { showPage(PAGE_GROUPS) }, weightParams())
        listContainer.addView(primaryDestinations)

        val quickActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quickActions.addView(actionButton("Tìm tên") {
            selectedGroup = "all"; favoriteOnly = false; showPage(PAGE_LIST); searchBox.requestFocus()
        }, weightParams())
        quickActions.addView(actionButton("Yêu thích") {
            selectedGroup = "all"; favoriteOnly = true; showPage(PAGE_LIST)
        }, weightParams())
        quickActions.addView(actionButton("Sao lưu") { showPage(PAGE_BACKUP) }, weightParams())
        quickActions.addView(actionButton("Cài đặt") { showPage(PAGE_SETTINGS) }, weightParams())
        listContainer.addView(quickActions)
        // The status panel lives on the dashboard only; the menu remains the single
        // navigation entry point for full screens, avoiding duplicate destinations.
        listContainer.addView(statusPanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(14)
            bottomMargin = dp(8)
        })
        listContainer.addView(TextView(this).apply {
            text = "HOẠT ĐỘNG GẦN ĐÂY"
            textSize = 12f
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(0, dp(18), 0, dp(8))
        })
        val latestNames = recent.asSequence()
            .filter { it.result == "saved" && it.value.isNotEmpty() }
            .distinctBy { it.value }
            .take(3).toList()
        if (latestNames.isNotEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "TÊN VỪA THU THẬP • Chạm để sao chép"
                textSize = 11f
                setTextColor(themeColor(0xFF667085.toInt()))
                setPadding(0, dp(8), 0, dp(5))
            })
            latestNames.forEach { item ->
                listContainer.addView(actionButton(item.value) {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ICB", item.value))
                    toast("Đã sao chép tên.")
                })
            }
        }
        recent.take(5).forEach { item ->
            val label = when (item.result) {
                "saved" -> "Đã thu thập"
                "duplicate" -> "Tên đã tồn tại"
                "failed" -> "Thu thập thất bại"
                "moved" -> "Đã chuyển nhóm"
                "deleted" -> "Đã đưa vào thùng rác"
                "restored" -> "Đã khôi phục"
                "imported" -> "Đã nhập"
                "favorited" -> "Đã thêm yêu thích"
                "unfavorited" -> "Đã bỏ yêu thích"
                "note_updated" -> "Đã sửa ghi chú"
                else -> item.result
            }
            val color = when (item.result) {
                "saved", "restored", "imported" -> themeColor(0xFF22C55E.toInt())
                "duplicate" -> themeColor(0xFFF4B740.toInt())
                "failed", "deleted" -> themeColor(0xFFEF4444.toInt())
                else -> themeColor(0xFF3B82F6.toInt())
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(themeColor(0xFFFAFBFD.toInt()))
                    cornerRadius = dp(11).toFloat()
                    setStroke(dp(1), themeColor(0xFFE4EAF2.toInt()))
                }
                setOnClickListener { showHistoryActions(item) }
            }
            card.addView(TextView(this).apply {
                text = "●"
                textSize = 17f
                setTextColor(color)
                setShadowLayer(dp(4).toFloat(), 0f, 0f, color)
            }, LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.WRAP_CONTENT))
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = item.value
                    textSize = 14f
                    setTextColor(themeColor(0xFF182235.toInt()))
                })
                addView(TextView(this@MainActivity).apply {
                    text = "$label • ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.time))}"
                    textSize = 11f
                    setTextColor(themeColor(0xFF667085.toInt()))
                })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            listContainer.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) })
        }
        if (recent.isEmpty()) listContainer.addView(TextView(this).apply {
            text = "Chưa có hoạt động nào."
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(dp(4), dp(8), dp(4), dp(8))
        })
    }

    private fun refreshList() {
        if (!::listContainer.isInitialized) return
        val previousScrollY = if (::listScroll.isInitialized) listScroll.scrollY else 0
        listContainer.removeAllViews()
        if (::selectionActionContainer.isInitialized) {
            selectionActionContainer.removeAllViews()
            selectionActionContainer.visibility = View.GONE
        }
        when (activePage) {
            PAGE_DASHBOARD -> renderDashboard()
            PAGE_LIST -> renderNames()
            PAGE_GROUPS -> renderGroups()
            PAGE_HISTORY -> renderHistory()
            PAGE_TRASH -> renderTrash()
            PAGE_BACKUP -> renderBackup()
            PAGE_SETTINGS -> renderBubbleSettings()
            PAGE_GUIDE -> renderGuide()
        }
        if (::statusSummary.isInitialized) refreshStatusPanel()
        if (::listScroll.isInitialized) {
            listScroll.post {
                val maxScroll = (listContainer.height - listScroll.height).coerceAtLeast(0)
                listScroll.scrollTo(0, previousScrollY.coerceAtMost(maxScroll))
            }
        }
    }

    private fun renderNames() {
        val all = Store.getEntries(this)
        val query = searchBox.text.toString()
        val groups = Store.getGroups(this)
        val filtered = all.filter { entry ->
            (selectedGroup == "all" || entry.groupId == selectedGroup) &&
                (!favoriteOnly || entry.favorite) &&
                (query.isEmpty() || entry.value.contains(query, ignoreCase = true) ||
                    entry.note.contains(query, ignoreCase = true))
        }
        listContainer.addView(TextView(this).apply {
            text = "Đã lưu: " + all.size + " tên • Đang hiển thị: " + filtered.size
            textSize = 13f
            setPadding(0, dp(6), 0, dp(6))
        })
        val latestSaved = Store.getRecent(this).asReversed().firstOrNull { recent ->
            recent.result == "saved" && all.any { it.value == recent.value }
        }
        val latestEntry = latestSaved?.let { recent -> all.firstOrNull { it.value == recent.value } }
        if (latestEntry != null) {
            val latestGroup = groups.firstOrNull { it.id == latestEntry.groupId }?.name ?: "Chưa phân nhóm"
            val latestCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setBackgroundColor(themeColor(0xFFEAF7EF.toInt()))
            }
            latestCard.addView(TextView(this).apply {
                text = "MỚI THU THẬP"
                textSize = 11f
                setTextColor(themeColor(0xFF18794E.toInt()))
            })
            latestCard.addView(TextView(this).apply {
                text = latestEntry.value
                textSize = 16f
                setTextColor(themeColor(0xFF182235.toInt()))
            })
            latestCard.addView(TextView(this).apply {
                text = "Đã lưu vào: " + latestGroup
                textSize = 12f
                setTextColor(themeColor(0xFF475467.toInt()))
            })
            latestCard.setOnClickListener { showEntryActions(latestEntry) }
            listContainer.addView(latestCard)
        }
        listContainer.addView(actionButton("＋ Dán nhiều tên") { promptBulkAdd() })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filterRow.addView(actionButton(if (selectedGroup == "all") "Tất cả nhóm" else
            (groups.firstOrNull { it.id == selectedGroup }?.name ?: "Chọn nhóm")) {
            val labels = mutableListOf("Tất cả nhóm")
            labels.addAll(groups.map { it.name })
            val ids = mutableListOf("all")
            ids.addAll(groups.map { it.id })
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Lọc danh sách theo nhóm")
                .setItems(labels.toTypedArray()) { _, which ->
                    selectedGroup = ids[which]; refreshList()
                }.show()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        controls.addView(filterRow)
        // Quick actions are shortcuts only. Selection-dependent actions stay in the
        // contextual selection bar and are deliberately not configurable here.
        val quickPrefs = getSharedPreferences("icb_quick_actions", MODE_PRIVATE)
        val enabledQuick = (quickPrefs.getString("enabled", "0,1,2") ?: "0,1,2")
            .split(",").mapNotNull { it.toIntOrNull() }.filter { it in 0..2 }.toSet()
        val quickOrder = (quickPrefs.getString("order", "0,1,2") ?: "0,1,2")
            .split(",").mapNotNull { it.toIntOrNull() }.filter { it in enabledQuick }.distinct()
        val quickActions = listOf< Pair<String, () -> Unit> >(
            "Chọn nhiều" to { selectionMode = true; refreshList() },
            (if (favoriteOnly) "Bỏ lọc yêu thích" else "Lọc yêu thích") to { favoriteOnly = !favoriteOnly; refreshList() },
            "Sắp xếp" to { showSortOptions() }
        )
        val quickRows = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quickOrder.forEach { index ->
            quickActions.getOrNull(index)?.let { quickRows.addView(actionButton(it.first, it.second), weightParams()) }
        }
        if (quickOrder.isEmpty()) quickRows.visibility = View.GONE
        val customizeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        customizeRow.addView(actionButton("⚙ Tùy chỉnh thao tác nhanh") { customizeQuickActions() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        controls.addView(quickRows)
        controls.addView(customizeRow)
        listContainer.addView(controls)
        if (selectionMode) {
            val selectionBar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val selectionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            selectionRow.addView(actionButton("Chọn tất cả") {
                filtered.forEach { selectedIds.add(it.id) }
                refreshList()
            }, weightParams())
            selectionRow.addView(actionButton("Bỏ chọn") {
                selectedIds.clear(); selectionMode = false; refreshList()
            }, weightParams())
            selectionBar.addView(selectionRow)
            if (selectedIds.isNotEmpty()) {
                val selectedEntries = all.filter { it.id in selectedIds }
                val allFavorite = selectedEntries.isNotEmpty() && selectedEntries.all { it.favorite }
                val actionRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actionRow1.addView(actionButton("Chuyển nhóm") { moveSelected() }, weightParams())
                actionRow1.addView(actionButton("Sao chép") { copySelected() }, weightParams())
                selectionBar.addView(actionRow1)
                val actionRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actionRow2.addView(actionButton(if (allFavorite) "Bỏ yêu thích" else "Thêm yêu thích") {
                    val count = Store.setFavorites(this, selectedIds, !allFavorite)
                    selectedIds.clear()
                    selectionMode = false
                    toast(if (allFavorite) "Đã bỏ yêu thích $count tên." else "Đã thêm yêu thích $count tên.")
                    refreshList()
                }, weightParams())
                actionRow2.addView(actionButton("Xóa (${selectedIds.size})") {
                    AlertDialog.Builder(this).setMessage("Chuyển ${selectedIds.size} tên vào thùng rác?")
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Xóa") { _, _ ->
                            val count = Store.deleteNames(this, selectedIds)
                            selectedIds.clear(); selectionMode = false
                            toast("Đã chuyển " + count + " tên vào thùng rác.")
                            refreshList()
                        }.show()
                }, weightParams())
                selectionBar.addView(actionRow2)
            }
            selectionActionContainer.addView(selectionBar)
            selectionActionContainer.visibility = View.VISIBLE
        }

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
                        refreshList()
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
            val entryTextColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(7), dp(4), dp(7))
            }
            entryTextColumn.addView(TextView(this).apply {
                text = String.format("%03d  %s\n%s", visibleIndex + 1, entry.value, groupName)
                textSize = 15f
                setTextColor(themeColor(0xFF182235.toInt()))
                setPadding(0, dp(3), 0, dp(3))
                setOnClickListener {
                    if (selectionMode) {
                        if (entry.id in selectedIds) selectedIds.remove(entry.id) else selectedIds.add(entry.id)
                        refreshList()
                    } else showEntryActions(entry)
                }
                setOnLongClickListener {
                    selectionMode = true
                    selectedIds.add(entry.id)
                    refreshList()
                    true
                }
            })
            if (entry.note.isNotEmpty()) {
                entryTextColumn.addView(TextView(this).apply {
                    text = "📝 " + entry.note
                    textSize = 12f
                    setTextColor(themeColor(0xFF667085.toInt()))
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, dp(2))
                    setOnClickListener { promptNote(entry.id, entry.note) }
                })
            }
            row.addView(entryTextColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = if (entry.favorite) "★" else "☆"
                textSize = 21f
                gravity = Gravity.CENTER
                minWidth = dp(44)
                minHeight = dp(44)
                setTextColor(if (entry.favorite) themeColor(0xFFE0A000.toInt()) else themeColor(0xFF98A2B3.toInt()))
                contentDescription = if (entry.favorite) "Bỏ yêu thích" else "Thêm yêu thích"
                isEnabled = !selectionMode
                alpha = if (selectionMode) 0.4f else 1f
                setOnClickListener {
                    if (!selectionMode) {
                        val changed = Store.toggleFavorite(this@MainActivity, entry.id)
                        if (changed) toast(if (entry.favorite) "Đã bỏ yêu thích." else "Đã thêm yêu thích.")
                        refreshList()
                    }
                }
            })
            row.addView(TextView(this).apply {
                text = "⠿"
                textSize = 20f
                contentDescription = "Giữ để kéo đổi thứ tự"
                setPadding(dp(8), dp(8), dp(4), dp(8))
                setOnLongClickListener { row.performLongClick() }
            })
            listContainer.addView(row)
            if (visibleIndex < filtered.lastIndex) listContainer.addView(View(this).apply {
                setBackgroundColor(themeColor(0xFFE6EAF0.toInt()))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            })
        }
    }




    private fun showQuickActionsDialog() {
        val actions = arrayOf("Tìm tên", "Tên yêu thích", "Quản lý nhóm", "Lịch sử hoạt động", "Sao lưu dữ liệu", "Cài đặt")
        AlertDialog.Builder(this).setTitle("Tác vụ nhanh")
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> { selectedGroup = "all"; favoriteOnly = false; showPage(PAGE_LIST) }
                    1 -> { selectedGroup = "all"; favoriteOnly = true; showPage(PAGE_LIST) }
                    2 -> showPage(PAGE_GROUPS)
                    3 -> showPage(PAGE_HISTORY)
                    4 -> showPage(PAGE_BACKUP)
                    5 -> showPage(PAGE_SETTINGS)
                }
            }.show()
    }

    private fun showTaskMenu() {
        val items = arrayOf(
            "Danh sách tên",
            "Quản lý nhóm",
            "Lịch sử hoạt động",
            "Thùng rác",
            "Hoàn tác",
            "Làm lại",
            "Nhập / Xuất dữ liệu",
            "Cài đặt bóng và nhóm nhận",
            "Hướng dẫn sử dụng"
        )
        AlertDialog.Builder(this).setTitle("☰ Tác vụ")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showPage(PAGE_LIST)
                    1 -> showPage(PAGE_GROUPS)
                    2 -> showPage(PAGE_HISTORY)
                    3 -> showPage(PAGE_TRASH)
                    4 -> { toast(if (Store.undo(this)) "Đã hoàn tác." else "Không còn thao tác để hoàn tác."); refreshList() }
                    5 -> { toast(if (Store.redo(this)) "Đã làm lại." else "Không còn thao tác để làm lại."); refreshList() }
                    6 -> showPage(PAGE_BACKUP)
                    7 -> showPage(PAGE_SETTINGS)
                    8 -> showPage(PAGE_GUIDE)
                }
            }.show()
    }

    private fun isBubbleRunning(): Boolean {
        @Suppress("DEPRECATION")
        val services = (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager)
            .getRunningServices(Int.MAX_VALUE)
        return services.any { it.service.className == BubbleService::class.java.name }
    }

    private fun addStatusIndicator(title: String, detail: String, color: Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(7), dp(4), dp(7))
        }
        row.addView(TextView(this).apply {
            text = "●"
            textSize = 19f
            setTextColor(color)
            setShadowLayer(dp(5).toFloat(), 0f, 0f, color)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 14f
                setTextColor(themeColor(0xFF182235.toInt()))
            })
            addView(TextView(this@MainActivity).apply {
                text = detail
                textSize = 11f
                setTextColor(themeColor(0xFF667085.toInt()))
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        statusDetails.addView(row)
    }

    private fun refreshStatusPanel() {
        if (!::statusSummary.isInitialized || !::statusDetails.isInitialized) return
        val running = isBubbleRunning()
        val overlayGranted = Settings.canDrawOverlays(this)
        val notificationGranted = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val summary = SpannableStringBuilder()
        fun appendLight(label: String, color: Int) {
            val start = summary.length
            summary.append("●")
            summary.setSpan(ForegroundColorSpan(color), start, summary.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            summary.append(" ").append(label).append("   ")
        }
        appendLight(if (running) "ICB BẬT" else "ICB TẮT",
            if (running) themeColor(0xFF22C55E.toInt()) else themeColor(0xFFEF4444.toInt()))
        appendLight(if (overlayGranted) "Quyền nổi OK" else "Thiếu quyền nổi",
            if (overlayGranted) themeColor(0xFF22C55E.toInt()) else themeColor(0xFFEF4444.toInt()))
        summary.append(if (statusExpanded) "▴" else "▾")
        statusSummary.text = summary
        statusDetails.visibility = if (statusExpanded) View.VISIBLE else View.GONE
        statusDetails.removeAllViews()
        addStatusIndicator("Bóng nổi ICB", if (running) "Đang hoạt động" else "Đang tắt",
            if (running) themeColor(0xFF22C55E.toInt()) else themeColor(0xFFEF4444.toInt()))
        addStatusIndicator("Quyền hiển thị trên ứng dụng khác",
            if (overlayGranted) "Đã cấp quyền" else "Chưa cấp quyền",
            if (overlayGranted) themeColor(0xFF22C55E.toInt()) else themeColor(0xFFEF4444.toInt()))
        addStatusIndicator("Quyền thông báo",
            if (Build.VERSION.SDK_INT < 33) "Không yêu cầu trên phiên bản Android này"
            else if (notificationGranted) "Đã cấp quyền" else "Chưa cấp quyền (không bắt buộc để đọc clipboard)",
            if (notificationGranted) themeColor(0xFF22C55E.toInt()) else themeColor(0xFFF4B740.toInt()))
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(actionButton(if (overlayGranted) "Quản lý quyền nổi" else "Cấp quyền nổi") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, weightParams())
        actions.addView(actionButton(if (running) "Tắt ICB" else "Bật ICB") {
            if (isBubbleRunning()) {
                stopService(Intent(this, BubbleService::class.java))
                toast("Đã tắt bong bóng ICB.")
            } else startBubble()
            root.postDelayed({ refreshStatusPanel() }, 500)
        }, weightParams())
        statusDetails.addView(actions)
        if (Build.VERSION.SDK_INT >= 33) {
            statusDetails.addView(actionButton("Quản lý quyền thông báo") {
                openNotificationSettings()
            })
        }
    }

    private fun showFirstRunGuide() {
        val prefs = getSharedPreferences("icb_guide_preferences", MODE_PRIVATE)
        if (prefs.getBoolean("first_run_seen", false)) return
        prefs.edit().putBoolean("first_run_seen", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Chào mừng đến với ICB")
            .setMessage("Bắt đầu rất đơn giản:\n1. Bật bong bóng và cấp quyền hiển thị nổi.\n2. Sao chép bất kỳ nội dung nào trên điện thoại.\n3. Chạm ICB 1 lần để lưu clipboard; nếu clipboard trống, ICB chỉ báo đèn.\n4. Chạm nhanh 2 lần để mở bảng tác vụ; nhấn giữ và kéo để di chuyển bong bóng.\n\nMuốn mở ứng dụng chính, dùng nút riêng trong bảng tác vụ.")
            .setNegativeButton("Để sau", null)
            .setPositiveButton("Xem hướng dẫn") { _, _ -> showPage(PAGE_GUIDE) }
            .show()
    }

    private fun showEntryActions(entry: IcbName) {
        val options = arrayOf(
            "Sao chép tên",
            "Chuyển sang nhóm khác",
            "Thêm / sửa ghi chú",
            if (entry.favorite) "Bỏ yêu thích" else "Đánh dấu yêu thích",
            "Chọn để thao tác hàng loạt",
            "Chuyển vào thùng rác"
        )
        AlertDialog.Builder(this).setTitle(entry.value)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val clip = android.content.ClipData.newPlainText("ICB name", entry.value)
                        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(clip)
                        toast("Đã sao chép tên.")
                    }
                    1 -> {
                        val groups = Store.getGroups(this)
                        AlertDialog.Builder(this).setTitle("Chọn nhóm nhận")
                            .setItems(groups.map { it.name }.toTypedArray()) { _, index ->
                                Store.moveNames(this, setOf(entry.id), groups[index].id)
                                toast("Đã chuyển nhóm.")
                                refreshList()
                            }.show()
                    }
                    2 -> promptNote(entry.id, entry.note)
                    3 -> { Store.toggleFavorite(this, entry.id); refreshList() }
                    4 -> { selectionMode = true; selectedIds.add(entry.id); refreshList() }
                    5 -> AlertDialog.Builder(this).setMessage("Chuyển tên này vào thùng rác?")
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Xóa") { _, _ ->
                            Store.deleteNames(this, setOf(entry.id))
                            toast("Đã chuyển vào thùng rác.")
                            refreshList()
                        }.show()
                }
            }.show()
    }

    private fun renderGuide() {
        val lessons = listOf(
            Pair("01 • Làm quen với bóng ICB", "CHẠM MỘT LẦN: ICB lưu nội dung clipboard hiện tại (tên, số điện thoại, địa chỉ, liên kết hoặc văn bản). Clipboard trống thì chỉ báo đèn.\nCHẠM HAI LẦN: mở bảng tác vụ nhanh.\nNHẤN GIỮ + KÉO: di chuyển bong bóng. Nhấn giữ đứng yên không mở ứng dụng. Muốn vào ứng dụng chính, nhấn nút Mở ứng dụng chính trong bảng tác vụ."),
            Pair("02 • Thu thập tên trong game", "1. Mở ZingSpeed Mobile.\n2. Sao chép chính xác tên người chơi.\n3. Chạm bóng ICB một lần.\n4. Quan sát màu phản hồi.\n5. Mở ICB: tên mới nằm ở đầu danh sách và thẻ Mới thu thập cho biết nhóm nhận.\nNếu Android không cho đọc clipboard, ICB mới mở màn hình dán thủ công. Dán tên rồi nhấn Lưu tên."),
            Pair("03 • Nhóm và nhóm nhận mặc định", "Tên mới ban đầu được lưu vào Chưa phân nhóm. Vào ☰ > Cài đặt bóng và nhóm nhận > Nhóm nhận tên mới để đổi sang nhóm khác. Cài đặt này chỉ áp dụng cho tên thu thập về sau, không chuyển các tên cũ.\nVào ☰ > Quản lý nhóm, chạm tên nhóm hoặc nút Mở để xem danh sách tên bên trong; tại đó có thể thao tác từng tên hoặc chọn nhiều. Khi xóa nhóm tự tạo, các tên trong đó được chuyển về Chưa phân nhóm."),
            Pair("04 • Xem và thao tác với một tên", "Chạm vào một dòng tên để mở các thao tác: Sao chép tên, Chuyển nhóm, Thêm/sửa ghi chú, Yêu thích, Chọn hàng loạt hoặc chuyển vào thùng rác. Chạm dòng không tự sao chép nữa, nhờ vậy bạn không vô tình thay clipboard khi đang quản lý."),
            Pair("05 • Chọn nhiều tên", "Có thể bấm Chọn nhiều hoặc nhấn giữ trực tiếp một tên để bật chế độ chọn; tên vừa nhấn giữ sẽ tự được tích. Khi chọn nhiều, thanh thao tác cố định ở cuối màn hình nên vẫn dùng được khi cuộn danh sách dài. Chạm các dòng để thêm/bỏ chọn hoặc dùng Chọn tất cả. Sau khi Thêm/Bỏ yêu thích, chế độ chọn tự kết thúc và checkbox tự ẩn. Bấm Bỏ chọn để thoát thủ công. Bộ lọc nhóm và tìm kiếm giúp thu hẹp danh sách trước khi chọn."),
            Pair("06 • Tìm kiếm và sắp xếp", "Gõ một phần tên vào ô tìm kiếm. Dùng bộ lọc nhóm để chỉ xem một nhóm. Nút Yêu thích lọc các tên đã đánh dấu. Sắp xếp cho phép A–Z, mới thêm trước hoặc cũ thêm trước. Có thể nhấn giữ một dòng rồi thả lên dòng khác để đổi thứ tự."),
            Pair("07 • Lịch sử, thùng rác, hoàn tác", "Lịch sử có thể tìm kiếm, chọn nhiều bản ghi, sao chép tên, mở tên trong danh sách hoặc khôi phục nếu tên đang ở thùng rác. Xóa nhật ký không xóa danh sách chính. Thùng rác có Chọn tất cả, Bỏ chọn, khôi phục và xóa vĩnh viễn. Hoàn tác/Làm lại nằm trong menu ☰ và hỗ trợ nhiều bước."),
            Pair("08 • Nhập và xuất TXT, Excel, JSON", "Vào ☰ > Nhập / Xuất dữ liệu. TXT phù hợp danh sách tên mỗi dòng; Excel lưu bảng Tên ingame, Nhóm, Ghi chú, Yêu thích; JSON sao lưu đầy đủ cấu trúc ứng dụng. Khi nhập TXT/Excel, ICB xem trước, cho chọn từng mục hoặc chọn tất cả, phát hiện tên trùng và cho phép Gộp hoặc Thay thế. Tệp lỗi hoặc thao tác Hủy không được làm thay đổi dữ liệu hiện tại."),
            Pair("09 • Sao lưu và khôi phục", "ICB tự tạo điểm sao lưu trước thay đổi dữ liệu quan trọng và giữ tối đa 10 điểm gần nhất. Bạn cũng có thể xuất JSON thủ công. Khi khôi phục, hãy đọc kỹ cảnh báo vì dữ liệu hiện tại sẽ được thay bằng bản sao đã chọn; trạng thái hiện tại được sao lưu trước khi khôi phục."),
            Pair("10 • Cài đặt bóng và xử lý lỗi", "Trong Cài đặt, điều chỉnh kích thước, độ trong suốt, khóa vị trí và nhóm nhận tên mới. Nếu không thấy bóng, kiểm tra quyền Hiển thị trên ứng dụng khác và bật dịch vụ. Nếu tên không xuất hiện, kiểm tra bộ lọc nhóm, ô tìm kiếm, thẻ Mới thu thập và lịch sử. Android 10 trở lên có thể hạn chế đọc clipboard; ICB không thể đọc toàn bộ lịch sử clipboard của bàn phím."),
            Pair("11 • Bảo vệ tên ingame", "ICB giữ nguyên chữ hoa/thường, Unicode, ký hiệu và khoảng trắng ở đầu/cuối. Không tự sửa tên. Tên trùng được nhận diện bằng so sánh chính xác; khác một ký tự vẫn là tên khác. Khi cập nhật APK, không gỡ ứng dụng và không xóa dữ liệu."),
            Pair("12 • Trang tổng quan và thao tác nhanh", "Mỗi lần mở ứng dụng, Trang tổng quan hiển thị số tên, nhóm, yêu thích, thùng rác và hoạt động mới. Chạm thẻ Tổng số tên để mở danh sách; chạm Số nhóm hoặc Thùng rác để quản lý. Bảng Trạng thái & quyền nằm ngay dưới thống kê: đèn xanh là đang bật/đã cấp, đỏ là tắt/chưa cấp, vàng là quyền cần chú ý. Chạm bảng để mở chi tiết và bật/tắt ICB. Menu ☰ là nơi mở các màn hình đầy đủ; thanh dưới có Quay lại và Trang chính. Danh sách dùng mật độ thoáng. Nút ⚙ cho phép chọn và sắp xếp ba lối tắt: Chọn nhiều, Yêu thích, Sắp xếp; các thao tác Chuyển nhóm/Sao chép chỉ hiện khi đã chọn tên để tránh trùng chức năng. Nút Back Android hoặc Quay lại sẽ trở về màn hình trước.")
        )
        val query = searchBox.text.toString()
        val visible = lessons.filter { query.isEmpty() || (it.first + " " + it.second).contains(query, ignoreCase = true) }
        listContainer.addView(TextView(this).apply {
            text = "HƯỚNG DẪN CHI TIẾT"
            textSize = 19f
            setTextColor(themeColor(0xFF182235.toInt()))
            setPadding(0, dp(8), 0, dp(8))
        })
        listContainer.addView(TextView(this).apply {
            text = "Chọn một bài để xem từng bước. Có thể tìm kiếm theo tên chức năng hoặc lỗi."
            textSize = 13f
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(0, 0, 0, dp(8))
        })
        visible.forEach { lesson ->
            val card = TextView(this).apply {
                text = lesson.first + "\nMở bài hướng dẫn  ›"
                textSize = 15f
                setTextColor(themeColor(0xFF182235.toInt()))
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setBackgroundColor(themeColor(0xFFF0F3F8.toInt()))
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(lesson.first)
                        .setMessage(lesson.second)
                        .setPositiveButton("Đã hiểu", null)
                        .show()
                }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.bottomMargin = dp(7)
            listContainer.addView(card, params)
        }
        if (visible.isEmpty()) listContainer.addView(TextView(this).apply { text = "Không tìm thấy bài hướng dẫn phù hợp." })
    }

    private fun customizeQuickActions() {
        val labels = arrayOf("Chọn nhiều", "Yêu thích", "Sắp xếp")
        val prefs = getSharedPreferences("icb_quick_actions", MODE_PRIVATE)
        val saved = prefs.getString("enabled", "0,1,2") ?: "0,1,2"
        val enabled = saved.split(",").mapNotNull { it.toIntOrNull() }.filter { it in labels.indices }.toMutableSet()
        val checked = BooleanArray(labels.size) { it in enabled }
        AlertDialog.Builder(this).setTitle("Tùy chỉnh thao tác nhanh")
            .setMultiChoiceItems(labels, checked) { _, which, value ->
                if (value) enabled.add(which) else enabled.remove(which)
            }
            .setNeutralButton("Sắp xếp thứ tự") { _, _ ->
                // Do not persist checkbox edits until the user confirms the order dialog.
                showQuickActionOrder(enabled.sorted())
            }
            .setNegativeButton("Mặc định") { _, _ ->
                prefs.edit().putString("enabled", "0,1,2").putString("order", "0,1,2").apply()
                refreshList()
            }
            .setPositiveButton("Lưu") { _, _ ->
                val previous = (prefs.getString("order", "0,1,2") ?: "0,1,2")
                    .split(",").mapNotNull { it.toIntOrNull() }
                val order = (previous.filter { it in enabled } + enabled.filter { it !in previous }.sorted())
                prefs.edit().putString("enabled", enabled.sorted().joinToString(","))
                    .putString("order", order.joinToString(",")).apply()
                refreshList()
            }.show()
    }

    private fun showQuickActionOrder(enabled: List<Int>) {
        val prefs = getSharedPreferences("icb_quick_actions", MODE_PRIVATE)
        val labels = listOf("Chọn nhiều", "Yêu thích", "Sắp xếp")
        val savedOrder = (prefs.getString("order", "0,1,2") ?: "0,1,2")
            .split(",").mapNotNull { it.toIntOrNull() }.filter { it in enabled }
        val order = (savedOrder + enabled.filter { it !in savedOrder }).toMutableList()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        lateinit var dialog: AlertDialog
        fun redraw() {
            panel.removeAllViews()
            order.forEachIndexed { position, index ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(this).apply {
                    text = labels[index]
                    textSize = 15f
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(actionButton("↑") {
                    if (position > 0) {
                        val value = order.removeAt(position)
                        order.add(position - 1, value)
                        redraw()
                    }
                })
                row.addView(actionButton("↓") {
                    if (position < order.lastIndex) {
                        val value = order.removeAt(position)
                        order.add(position + 1, value)
                        redraw()
                    }
                })
                panel.addView(row)
            }
        }
        redraw()
        dialog = AlertDialog.Builder(this).setTitle("Sắp xếp nút thao tác")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Hủy", null).setPositiveButton("Lưu", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                prefs.edit()
                    .putString("enabled", enabled.sorted().joinToString(","))
                    .putString("order", order.joinToString(","))
                    .apply()
                dialog.dismiss()
                refreshList()
            }
        }
        dialog.show()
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
                val lines = input.text.toString().split(Regex("\\r?\n"))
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
                text = "${group.name}  ($count)  ›"
                textSize = 16f
                setPadding(dp(4), dp(12), dp(4), dp(12))
                setOnClickListener { selectedGroup = group.id; favoriteOnly = false; searchBox.setText(""); showPage(PAGE_LIST) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(actionButton("Mở") {
                selectedGroup = group.id; favoriteOnly = false; searchBox.setText(""); showPage(PAGE_LIST)
            })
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
        val allRecent = Store.getRecent(this).asReversed()
        val query = searchBox.text.toString()
        val typeFiltered = if (historyFilter == "all") allRecent else allRecent.filter { it.result == historyFilter }
        val recent = typeFiltered.filter { query.isEmpty() || it.value.contains(query, true) || it.result.contains(query, true) }
        val entries = Store.getEntries(this)
        listContainer.addView(TextView(this).apply {
            text = "Lịch sử gần đây • ${allRecent.size}/100 bản ghi"
            textSize = 14f
            setPadding(0, dp(8), 0, dp(8))
        })
        val toolbar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toolbarRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        toolbarRow.addView(actionButton(if (historySelectionMode) "Đang chọn" else "Chọn") {
            historySelectionMode = !historySelectionMode
            selectedRecentIds.clear()
            refreshList()
        }, weightParams())
        toolbarRow.addView(actionButton("Chọn tất cả") {
            historySelectionMode = true
            recent.forEach { selectedRecentIds.add(it.id) }
            refreshList()
        }, weightParams())
        toolbarRow.addView(actionButton(if (historyFilter == "all") "Lọc loại" else "Đang lọc") {
            val labels = arrayOf("Tất cả hoạt động", "Thu thập", "Tên trùng", "Chuyển nhóm", "Đã xóa", "Khôi phục", "Đã nhập", "Yêu thích", "Ghi chú")
            val values = arrayOf("all", "saved", "duplicate", "moved", "deleted", "restored", "imported", "favorited", "note_updated")
            AlertDialog.Builder(this).setTitle("Lọc lịch sử")
                .setItems(labels) { _, which -> historyFilter = values[which]; refreshList() }.show()
        }, weightParams())
        toolbar.addView(toolbarRow)
        toolbar.addView(actionButton("Xóa toàn bộ nhật ký") {
            AlertDialog.Builder(this).setMessage("Xóa toàn bộ nhật ký? Danh sách tên chính không bị ảnh hưởng.")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Xóa") { _, _ ->
                    val n = Store.clearRecent(this)
                    selectedRecentIds.clear()
                    toast("Đã xóa $n bản ghi lịch sử.")
                    refreshList()
                }.show()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        listContainer.addView(toolbar)
        listContainer.addView(actionButton("Xuất lịch sử hoạt động") { launchHistoryExport() })
        if (historySelectionMode && selectedRecentIds.isNotEmpty()) {
            val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val actionRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actionRow1.addView(actionButton("Sao chép") { copySelectedHistory() }, weightParams())
            actionRow1.addView(actionButton("Chuyển nhóm") { moveSelectedHistory() }, weightParams())
            actions.addView(actionRow1)
            val actionRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actionRow2.addView(actionButton("Khôi phục") { restoreSelectedHistory() }, weightParams())
            actionRow2.addView(actionButton("Xóa mục đã chọn") {
                val n = Store.deleteRecent(this, selectedRecentIds)
                selectedRecentIds.clear()
                historySelectionMode = false
                toast("Đã xóa $n bản ghi.")
                refreshList()
            }, weightParams())
            actions.addView(actionRow2)
            listContainer.addView(actions)
        }
        recent.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(8), dp(4), dp(8))
            }
            if (historySelectionMode) {
                row.addView(CheckBox(this).apply {
                    isChecked = item.id in selectedRecentIds
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedRecentIds.add(item.id) else selectedRecentIds.remove(item.id)
                        refreshList()
                    }
                })
            }
            val label = when (item.result) {
                "saved" -> "Đã thu thập"
                "duplicate" -> "Tên trùng"
                "failed" -> "Thu thập thất bại"
                "moved" -> "Đã chuyển nhóm"
                "deleted" -> "Đã đưa vào thùng rác"
                "restored" -> "Đã khôi phục"
                "imported" -> "Đã nhập"
                "favorited" -> "Đã thêm yêu thích"
                "unfavorited" -> "Đã bỏ yêu thích"
                "note_updated" -> "Đã sửa ghi chú"
                else -> item.result
            }
            row.addView(TextView(this).apply {
                text = "${item.value}\n$label • ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.time))}"
                textSize = 14f
                setPadding(dp(6), dp(6), dp(6), dp(6))
                setOnClickListener {
                    if (historySelectionMode) {
                        if (item.id in selectedRecentIds) selectedRecentIds.remove(item.id) else selectedRecentIds.add(item.id)
                        refreshList()
                    } else showHistoryActions(item)
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            listContainer.addView(row)
            listContainer.addView(View(this).apply {
                setBackgroundColor(themeColor(0xFFE6EAF0.toInt()))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            })
        }
        if (recent.isEmpty()) listContainer.addView(TextView(this).apply { text = "Không có hoạt động phù hợp." })
    }

    private fun moveSelectedHistory() {
        val values = Store.getRecent(this).filter { it.id in selectedRecentIds }.map { it.value }.toSet()
        val entries = Store.getEntries(this).filter { it.value in values }
        if (entries.isEmpty()) { toast("Không có tên nào trong danh sách chính để chuyển nhóm."); return }
        val groups = Store.getGroups(this)
        AlertDialog.Builder(this).setTitle("Chuyển ${entries.size} tên sang nhóm")
            .setItems(groups.map { it.name }.toTypedArray()) { _, which ->
                val ok = Store.moveNames(this, entries.map { it.id }.toSet(), groups[which].id)
                toast(if (ok) "Đã chuyển tên sang ${groups[which].name}." else "Không có thay đổi.")
                selectedRecentIds.clear()
                historySelectionMode = false
                refreshList()
            }.show()
    }

    private fun restoreSelectedHistory() {
        val values = Store.getRecent(this).filter { it.id in selectedRecentIds }.map { it.value }.toSet()
        val trash = Store.getTrash(this).filter { it.value in values }
        if (trash.isEmpty()) { toast("Không có tên đã xóa trong các bản ghi được chọn."); return }
        val count = Store.restoreTrash(this, trash.map { it.id }.toSet())
        toast("Đã khôi phục $count tên.")
        selectedRecentIds.clear()
        historySelectionMode = false
        refreshList()
    }

    private fun launchHistoryExport() {
        AlertDialog.Builder(this).setTitle("Xuất lịch sử")
            .setItems(arrayOf("TXT", "Excel")) { _, which ->
                if (which == 0) {
                    launchExport("text/plain", "ICB-history.txt", REQUEST_EXPORT_HISTORY_TXT)
                } else {
                    launchExport("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "ICB-history.xlsx", REQUEST_EXPORT_HISTORY_XLSX)
                }
            }.show()
    }

    private fun copySelectedHistory() {
        val values = Store.getRecent(this).filter { it.id in selectedRecentIds }.map { it.value }.distinct()
        if (values.isEmpty()) { toast("Chưa chọn bản ghi."); return }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ICB history", values.joinToString("\n")))
        toast("Đã sao chép ${values.size} tên.")
    }

    private fun showHistoryActions(item: IcbRecent) {
        val value = item.value
        val entry = Store.getEntries(this).firstOrNull { it.value == value }
        val trashEntry = Store.getTrash(this).firstOrNull { it.value == value }
        val options = mutableListOf("Sao chép tên")
        if (entry != null) {
            options.add("Mở trong danh sách")
            options.add("Mở thao tác tên")
        }
        if (trashEntry != null) options.add("Khôi phục từ thùng rác")
        options.add("Chọn bản ghi để thao tác")
        AlertDialog.Builder(this).setTitle(value).setItems(options.toTypedArray()) { _, which ->
            when (options[which]) {
                "Sao chép tên" -> {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ICB", value))
                    toast("Đã sao chép tên.")
                }
                "Mở trong danh sách" -> {
                    showPage(PAGE_LIST)
                    searchBox.setText(value)
                }
                "Mở thao tác tên" -> {
                    showPage(PAGE_LIST)
                    entry?.let { showEntryActions(it) }
                }
                "Khôi phục từ thùng rác" -> {
                    trashEntry?.let { Store.restoreTrash(this, setOf(it.id)) }
                    toast("Đã xử lý khôi phục tên.")
                    refreshList()
                }
                "Chọn bản ghi để thao tác" -> { showPage(PAGE_HISTORY); historySelectionMode = true; selectedRecentIds.add(item.id); refreshList() }
            }
        }.show()
    }

    private fun renderTrash() {
        val trash = Store.getTrash(this)
        val selectedSummary = TextView(this).apply {
            text = "Đã chọn: ${selectedTrashIds.size}/${trash.size} • Có thể khôi phục hoặc xóa vĩnh viễn."
        }
        listContainer.addView(selectedSummary)
        val selectRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        selectRow.addView(actionButton("Chọn tất cả") {
            selectedTrashIds.clear()
            selectedTrashIds.addAll(trash.map { it.id })
            refreshList()
        }, weightParams())
        selectRow.addView(actionButton("Bỏ chọn") {
            selectedTrashIds.clear()
            refreshList()
        }, weightParams())
        listContainer.addView(selectRow)
        trash.forEach { item ->
            listContainer.addView(CheckBox(this).apply {
                text = item.value
                isChecked = item.id in selectedTrashIds
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedTrashIds.add(item.id) else selectedTrashIds.remove(item.id)
                    selectedSummary.text = "Đã chọn: ${selectedTrashIds.size}/${trash.size} • Có thể khôi phục hoặc xóa vĩnh viễn."
                }
            })
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(actionButton("Khôi phục mục đã chọn") {
            if (selectedTrashIds.isEmpty()) { toast("Hãy chọn tên."); return@actionButton }
            val n = Store.restoreTrash(this, selectedTrashIds)
            selectedTrashIds.clear()
            toast("Đã khôi phục $n tên.")
            refreshList()
        }, weightParams())
        actions.addView(actionButton("Xóa vĩnh viễn mục đã chọn") {
            if (selectedTrashIds.isEmpty()) { toast("Hãy chọn tên."); return@actionButton }
            AlertDialog.Builder(this).setMessage("Không thể hoàn tác việc xóa vĩnh viễn. Tiếp tục?")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Xóa") { _, _ ->
                    val n = Store.permanentlyDeleteTrash(this, selectedTrashIds)
                    selectedTrashIds.clear()
                    toast("Đã xóa vĩnh viễn $n tên.")
                    refreshList()
                }.show()
        }, weightParams())
        listContainer.addView(actions)
        if (trash.isEmpty()) listContainer.addView(TextView(this).apply { text = "Thùng rác đang trống." })
    }


    private fun renderBubbleSettings() {
        val settings = getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE)
        val visual = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        val sizeValue = settings.getInt(BubbleService.KEY_BUBBLE_SIZE, 54).coerceIn(42, 80)
        val opacityValue = settings.getInt(BubbleService.KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100)
        val lockedValue = settings.getBoolean(BubbleService.KEY_BUBBLE_LOCKED, false)
        val mode = settings.getString(BubbleService.KEY_BUBBLE_MODE, BubbleService.MODE_SMART) ?: BubbleService.MODE_SMART
        val delay = settings.getInt(BubbleService.KEY_SMART_DELAY_SECONDS, 10).coerceIn(0, 60)
        val shape = settings.getString(BubbleService.KEY_BUBBLE_SHAPE, BubbleService.SHAPE_ROUND) ?: BubbleService.SHAPE_ROUND
        val appTheme = visual.getString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT) ?: BubbleService.THEME_LIGHT

        fun section(title: String) {
            listContainer.addView(TextView(this).apply {
                text = title
                textSize = 13f
                setTextColor(themeColor(themeColor(0xFF245B8F.toInt())))
                setPadding(0, dp(18), 0, dp(6))
            })
        }
        fun info(message: String) {
            listContainer.addView(TextView(this).apply {
                text = message
                textSize = 12f
                setTextColor(themeColor(themeColor(0xFF667085.toInt())))
                setPadding(dp(2), dp(3), dp(2), dp(6))
            })
        }

        listContainer.addView(TextView(this).apply {
            text = "Giao diện & bong bóng nổi"
            textSize = 19f
            setTextColor(themeColor(themeColor(0xFF182235.toInt())))
            setPadding(0, dp(10), 0, dp(8))
        })

        section("GIAO DIỆN ỨNG DỤNG")
        listContainer.addView(actionButton("Chủ đề: " + when (appTheme) {
            BubbleService.THEME_DARK -> "Tối"
            BubbleService.THEME_SYSTEM -> "Theo hệ thống"
            else -> "Sáng"
        }) {
            val choices = arrayOf("Sáng", "Tối", "Theo hệ thống")
            val values = arrayOf(BubbleService.THEME_LIGHT, BubbleService.THEME_DARK, BubbleService.THEME_SYSTEM)
            AlertDialog.Builder(this).setTitle("Chọn giao diện")
                .setSingleChoiceItems(choices, values.indexOf(appTheme).coerceAtLeast(0)) { dialog, which ->
                    visual.edit().putString(BubbleService.KEY_APP_THEME, values[which]).apply()
                    dialog.dismiss()
                    recreate()
                }.setNegativeButton("Hủy", null).show()
        })
        info("Giao diện được áp dụng ngay sau khi màn hình làm mới. Chế độ hệ thống tự theo Android.")

        section("CHẾ ĐỘ BONG BÓNG")
        val modeNames = arrayOf("Thông minh – tự thu gọn", "Thu gọn sát cạnh", "Thủ công", "Bình thường")
        val modeValues = arrayOf(BubbleService.MODE_SMART, BubbleService.MODE_EDGE, BubbleService.MODE_MANUAL, BubbleService.MODE_NORMAL)
        listContainer.addView(actionButton("Chế độ hiện tại: " + modeNames[modeValues.indexOf(mode).coerceAtLeast(0)]) {
            AlertDialog.Builder(this).setTitle("Chọn cách hoạt động")
                .setSingleChoiceItems(modeNames, modeValues.indexOf(mode).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putString(BubbleService.KEY_BUBBLE_MODE, modeValues[which]).apply()
                    sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                    dialog.dismiss()
                    refreshList()
                }.setNegativeButton("Hủy", null).show()
        })
        listContainer.addView(actionButton("Thời gian tự thu gọn: " + if (delay == 0) "Không tự thu gọn" else "$delay giây") {
            val values = intArrayOf(2, 3, 5, 10, 15, 20, 30, 45, 60, 0)
            val choices = arrayOf("2 giây", "3 giây", "5 giây", "10 giây", "15 giây", "20 giây", "30 giây", "45 giây", "60 giây", "Không tự thu gọn")
            AlertDialog.Builder(this).setTitle("Thời gian không thao tác")
                .setSingleChoiceItems(choices, values.indexOf(delay).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putInt(BubbleService.KEY_SMART_DELAY_SECONDS, values[which]).apply()
                    sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                    dialog.dismiss()
                    refreshList()
                }.setNegativeButton("Hủy", null).show()
        })
        info("Thao tác: chạm 1 lần để lưu nội dung clipboard; chạm nhanh 2 lần để mở bảng tác vụ; nhấn giữ + kéo để di chuyển bong bóng. Nhấn giữ đứng yên không mở ứng dụng. Dùng nút riêng trong bảng tác vụ để mở ứng dụng chính.")

        section("KIỂU DÁNG BONG BÓNG")
        listContainer.addView(actionButton("Hình dạng: " + when (shape) {
            BubbleService.SHAPE_SQUARE -> "Vuông bo góc"
            BubbleService.SHAPE_SOFT -> "Bo mềm"
            else -> "Tròn"
        }) {
            val labels = arrayOf("Tròn", "Vuông bo góc", "Bo mềm")
            val values = arrayOf(BubbleService.SHAPE_ROUND, BubbleService.SHAPE_SQUARE, BubbleService.SHAPE_SOFT)
            AlertDialog.Builder(this).setTitle("Chọn hình dạng")
                .setSingleChoiceItems(labels, values.indexOf(shape).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putString(BubbleService.KEY_BUBBLE_SHAPE, values[which]).apply()
                    sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                    dialog.dismiss()
                    refreshList()
                }.setNegativeButton("Hủy", null).show()
        })
        val colorLabels = arrayOf("Xanh dương", "Tím", "Đen", "Xanh ngọc")
        val colorValues = intArrayOf(themeColor(0xFF356AE6.toInt()), themeColor(0xFF7657D6.toInt()), themeColor(0xFF202938.toInt()), themeColor(0xFF168C8C.toInt()))
        val currentColor = settings.getInt(BubbleService.KEY_BUBBLE_COLOR, colorValues[0])
        listContainer.addView(actionButton("Màu nền bong bóng: " + (colorLabels.getOrNull(colorValues.indexOf(currentColor)) ?: "Tùy chỉnh")) {
            AlertDialog.Builder(this).setTitle("Chọn màu nền")
                .setSingleChoiceItems(colorLabels, colorValues.indexOf(currentColor).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putInt(BubbleService.KEY_BUBBLE_COLOR, colorValues[which]).apply()
                    sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                    dialog.dismiss()
                }.setNegativeButton("Hủy", null).show()
        })
        val iconValues = arrayOf("▣", "ICB", "✦", "●")
        val iconLabels = arrayOf("Clipboard", "Chữ ICB", "Ngôi sao", "Chấm tròn")
        val currentIcon = settings.getString(BubbleService.KEY_BUBBLE_ICON, "▣") ?: "▣"
        listContainer.addView(actionButton("Biểu tượng: " + (iconLabels.getOrNull(iconValues.indexOf(currentIcon)) ?: "Clipboard")) {
            AlertDialog.Builder(this).setTitle("Chọn biểu tượng bong bóng")
                .setSingleChoiceItems(iconLabels, iconValues.indexOf(currentIcon).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putString(BubbleService.KEY_BUBBLE_ICON, iconValues[which]).apply()
                    sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                    dialog.dismiss()
                    refreshList()
                }.setNegativeButton("Hủy", null).show()
        })
        val ledEnabled = CheckBox(this).apply {
            text = "Hiển thị đèn LED trạng thái độc lập"
            isChecked = settings.getBoolean(BubbleService.KEY_LED_ENABLED, true)
        }
        listContainer.addView(ledEnabled)
        ledEnabled.setOnCheckedChangeListener { _, checked ->
            settings.edit().putBoolean(BubbleService.KEY_LED_ENABLED, checked).apply()
            sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
        }
        info("Đèn LED trạng thái độc lập với màu nền: xanh lá = đã lưu, vàng = trùng, đỏ = thất bại, xanh dương = chờ/sẵn sàng.")

        section("HỒ SƠ SỬ DỤNG NHANH")
        listContainer.addView(actionButton("Áp dụng hồ sơ: Chơi game / Quản lý / Ban đêm") {
            val labels = arrayOf("Chơi game – gọn, trong suốt", "Quản lý – dễ nhìn, thao tác", "Ban đêm – tối, dịu mắt")
            AlertDialog.Builder(this).setTitle("Chọn hồ sơ")
                .setItems(labels) { _, which ->
                    val bubbleEdit = settings.edit()
                    val visualEdit = visual.edit()
                    when (which) {
                        0 -> {
                            bubbleEdit.putString(BubbleService.KEY_BUBBLE_MODE, BubbleService.MODE_SMART)
                                .putInt(BubbleService.KEY_SMART_DELAY_SECONDS, 10)
                                .putInt(BubbleService.KEY_BUBBLE_SIZE, 48)
                                .putInt(BubbleService.KEY_BUBBLE_OPACITY, 72)
                            visualEdit.putString(BubbleService.KEY_APP_THEME, BubbleService.THEME_SYSTEM)
                        }
                        1 -> {
                            bubbleEdit.putString(BubbleService.KEY_BUBBLE_MODE, BubbleService.MODE_MANUAL)
                                .putInt(BubbleService.KEY_BUBBLE_SIZE, 64)
                                .putInt(BubbleService.KEY_BUBBLE_OPACITY, 100)
                            visualEdit.putString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT)
                        }
                        else -> {
                            bubbleEdit.putString(BubbleService.KEY_BUBBLE_MODE, BubbleService.MODE_SMART)
                                .putInt(BubbleService.KEY_SMART_DELAY_SECONDS, 10)
                                .putInt(BubbleService.KEY_BUBBLE_SIZE, 46)
                                .putInt(BubbleService.KEY_BUBBLE_OPACITY, 65)
                            visualEdit.putString(BubbleService.KEY_APP_THEME, BubbleService.THEME_DARK)
                        }
                    }
                    bubbleEdit.apply()
                    visualEdit.apply()
                    sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                    recreate()
                }.show()
        })
        info("Hồ sơ chỉ thay đổi giao diện và cách hiển thị bong bóng; không đụng tới danh sách tên hay dữ liệu đã lưu.")

        section("HỒ SƠ CÁ NHÂN")
        listContainer.addView(actionButton("Lưu phong cách hiện tại thành hồ sơ") {
            val nameInput = EditText(this).apply { hint = "Tên hồ sơ, ví dụ: Game ngang" }
            AlertDialog.Builder(this).setTitle("Lưu hồ sơ cá nhân")
                .setView(nameInput).setNegativeButton("Hủy", null)
                .setPositiveButton("Lưu") { _, _ ->
                    val name = nameInput.text.toString().trim()
                    if (name.isEmpty()) toast("Hãy nhập tên hồ sơ.") else saveStyleProfile(name)
                }.show()
        })
        val savedProfileCount = settings.getStringSet(BubbleService.KEY_STYLE_PROFILE_KEYS, emptySet())?.size ?: 0
        listContainer.addView(actionButton("Quản lý / chuyển hồ sơ đã lưu ($savedProfileCount)") {
            showStyleProfiles()
        })
        info("Hồ sơ cá nhân lưu riêng cách hiển thị, cử chỉ và tự động; không thay đổi danh sách tên clipboard.")

        section("KÍCH THƯỚC & ĐỘ TRONG SUỐT")
        val sizeLabel = TextView(this).apply { text = "Kích thước: $sizeValue dp"; setTextColor(themeColor(themeColor(0xFF182235.toInt()))) }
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
        val opacityLabel = TextView(this).apply { text = "Độ trong suốt: $opacityValue%"; setTextColor(themeColor(themeColor(0xFF182235.toInt()))) }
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
        val edgeHidden = CheckBox(this).apply {
            text = "Thu ẩn sát mép (chỉ để lại dải 14dp để chạm mở)"
            isChecked = settings.getBoolean(BubbleService.KEY_EDGE_HIDE_ENABLED, false)
        }
        listContainer.addView(edgeHidden)
        listContainer.addView(actionButton("Cạnh thu gọn: " + when (settings.getString(BubbleService.KEY_COLLAPSE_EDGE, BubbleService.EDGE_AUTO)) {
            BubbleService.EDGE_LEFT -> "Trái"
            BubbleService.EDGE_RIGHT -> "Phải"
            BubbleService.EDGE_TOP -> "Trên"
            BubbleService.EDGE_BOTTOM -> "Dưới"
            else -> "Tự động theo vị trí"
        }) {
            val labels = arrayOf("Tự động theo vị trí", "Cạnh trái", "Cạnh phải", "Cạnh trên", "Cạnh dưới")
            val values = arrayOf(BubbleService.EDGE_AUTO, BubbleService.EDGE_LEFT, BubbleService.EDGE_RIGHT, BubbleService.EDGE_TOP, BubbleService.EDGE_BOTTOM)
            AlertDialog.Builder(this).setTitle("Chọn cạnh thu gọn")
                .setSingleChoiceItems(labels, values.indexOf(settings.getString(BubbleService.KEY_COLLAPSE_EDGE, BubbleService.EDGE_AUTO)).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putString(BubbleService.KEY_COLLAPSE_EDGE, values[which]).apply()
                    sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                    dialog.dismiss()
                    refreshList()
                }.setNegativeButton("Hủy", null).show()
        })
        val touchGuard = CheckBox(this).apply {
            text = "Chống chạm nhầm (bỏ qua chạm quá nhanh)"
            isChecked = settings.getBoolean(BubbleService.KEY_TOUCH_GUARD, false)
        }
        listContainer.addView(touchGuard)
        val oneHand = CheckBox(this).apply {
            text = "Ưu tiên vị trí thấp, dễ chạm bằng một tay"
            isChecked = settings.getBoolean(BubbleService.KEY_ONE_HAND, false)
        }
        listContainer.addView(oneHand)
        val haptic = CheckBox(this).apply {
            text = "Rung nhẹ khi chạm thu thập"
            isChecked = settings.getBoolean(BubbleService.KEY_BUBBLE_HAPTIC, false)
        }
        listContainer.addView(haptic)

        section("THAO TÁC & NHÓM NHẬN")
        val defaultGroupName = Store.getDefaultCaptureGroupName(this)
        listContainer.addView(actionButton("Nhóm nhận tên mới: " + defaultGroupName) {
            val groups = Store.getGroups(this)
            AlertDialog.Builder(this).setTitle("Chọn nhóm nhận mặc định")
                .setItems(groups.map { it.name }.toTypedArray()) { _, which ->
                    if (Store.setDefaultCaptureGroupId(this, groups[which].id)) {
                        toast("Tên mới sẽ được lưu vào " + groups[which].name + ".")
                    } else toast("Không thể đổi nhóm nhận.")
                    refreshList()
                }.show()
        })
        listContainer.addView(actionButton("Áp dụng cài đặt bong bóng") {
            settings.edit()
                .putInt(BubbleService.KEY_BUBBLE_SIZE, sizeBar.progress + 42)
                .putInt(BubbleService.KEY_BUBBLE_OPACITY, opacityBar.progress + 30)
                .putBoolean(BubbleService.KEY_BUBBLE_LOCKED, locked.isChecked)
                .putBoolean(BubbleService.KEY_TOUCH_GUARD, touchGuard.isChecked)
                .putBoolean(BubbleService.KEY_ONE_HAND, oneHand.isChecked)
                .putBoolean(BubbleService.KEY_BUBBLE_HAPTIC, haptic.isChecked)
                .putBoolean(BubbleService.KEY_LED_ENABLED, ledEnabled.isChecked)
                .putBoolean(BubbleService.KEY_EDGE_HIDE_ENABLED, edgeHidden.isChecked)
                .apply()
            sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
            toast("Đã áp dụng cài đặt bong bóng.")
        })
        listContainer.addView(actionButton("Đặt lại vị trí mặc định") {
            settings.edit().remove(BubbleService.KEY_BUBBLE_X).remove(BubbleService.KEY_BUBBLE_Y).apply()
            sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
            toast("Đã đặt lại vị trí.")
        })
        info("Kéo bong bóng để đổi vị trí. Vị trí được ghi nhớ tự động sau khi thả.")
    }

    private fun saveStyleProfile(name: String) {
        val prefs = getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE)
        val visual = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        val keys = arrayOf(
            BubbleService.KEY_BUBBLE_MODE, BubbleService.KEY_SMART_DELAY_SECONDS,
            BubbleService.KEY_BUBBLE_SIZE, BubbleService.KEY_BUBBLE_OPACITY,
            BubbleService.KEY_BUBBLE_SHAPE, BubbleService.KEY_BUBBLE_COLOR,
            BubbleService.KEY_BUBBLE_ICON, BubbleService.KEY_LED_ENABLED,
            BubbleService.KEY_BUBBLE_LOCKED, BubbleService.KEY_TOUCH_GUARD,
            BubbleService.KEY_ONE_HAND, BubbleService.KEY_BUBBLE_HAPTIC,
            BubbleService.KEY_EDGE_HIDE_ENABLED, BubbleService.KEY_COLLAPSE_EDGE
        )
        val profile = org.json.JSONObject().put("name", name)
            .put("app_theme", visual.getString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT))
        keys.forEach { key -> prefs.all[key]?.let { profile.put(key, it) } }
        val ids = prefs.getStringSet(BubbleService.KEY_STYLE_PROFILE_KEYS, emptySet())?.toMutableSet() ?: mutableSetOf()
        val id = "style_profile_${System.currentTimeMillis()}"
        ids.add(id)
        prefs.edit().putString(id, profile.toString())
            .putStringSet(BubbleService.KEY_STYLE_PROFILE_KEYS, ids).apply()
        toast("Đã lưu hồ sơ “$name”.")
        refreshList()
    }

    private fun showStyleProfiles() {
        val prefs = getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE)
        val visual = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        val ids = prefs.getStringSet(BubbleService.KEY_STYLE_PROFILE_KEYS, emptySet())?.toList() ?: emptyList()
        val profiles = ids.mapNotNull { id ->
            try { id to org.json.JSONObject(prefs.getString(id, null) ?: return@mapNotNull null) }
            catch (_: Exception) { null }
        }
        if (profiles.isEmpty()) {
            toast("Chưa có hồ sơ cá nhân. Hãy lưu phong cách hiện tại trước.")
            return
        }
        AlertDialog.Builder(this).setTitle("Hồ sơ cá nhân")
            .setItems(profiles.map { it.second.optString("name", "Hồ sơ") }.toTypedArray()) { _, which ->
                val (id, profile) = profiles[which]
                AlertDialog.Builder(this).setTitle(profile.optString("name", "Hồ sơ"))
                    .setItems(arrayOf("Áp dụng hồ sơ", "Xóa hồ sơ")) { _, action ->
                        if (action == 0) {
                            val edit = prefs.edit()
                            val iterator = profile.keys()
                            while (iterator.hasNext()) {
                                val key = iterator.next()
                                if (key == "name" || key == "app_theme") continue
                                when (val value = profile.opt(key)) {
                                    is Boolean -> edit.putBoolean(key, value)
                                    is Int -> edit.putInt(key, value)
                                    is Long -> edit.putLong(key, value)
                                    is Float -> edit.putFloat(key, value)
                                    is String -> edit.putString(key, value)
                                }
                            }
                            edit.apply()
                            visual.edit().putString(BubbleService.KEY_APP_THEME,
                                profile.optString("app_theme", BubbleService.THEME_LIGHT)).apply()
                            sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                            toast("Đã áp dụng hồ sơ.")
                            recreate()
                        } else {
                            val next = ids.toMutableSet().apply { remove(id) }
                            prefs.edit().remove(id)
                                .putStringSet(BubbleService.KEY_STYLE_PROFILE_KEYS, next).apply()
                            toast("Đã xóa hồ sơ.")
                            refreshList()
                        }
                    }.setNegativeButton("Đóng", null).show()
            }.setNegativeButton("Đóng", null).show()
    }

    private fun renderBackup() {
        val backupLabels = Store.getAutomaticBackupLabels(this)
        val entryCount = Store.getEntries(this).size
        val groupCount = Store.getGroups(this).size
        listContainer.addView(TextView(this).apply {
            text = "TRUNG TÂM BẢO VỆ DỮ LIỆU\n$entryCount tên • $groupCount nhóm • ${backupLabels.size} điểm khôi phục\nBản sao gần nhất: ${backupLabels.firstOrNull() ?: "Chưa có bản sao tự động"}"
            textSize = 13f
            setTextColor(themeColor(0xFF182235.toInt()))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(themeColor(0xFFF3F6FB.toInt()))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), themeColor(0xFFDCE4EF.toInt()))
            }
        })
        listContainer.addView(actionButton("Kiểm tra an toàn dữ liệu") {
            AlertDialog.Builder(this)
                .setTitle("Tình trạng dữ liệu")
                .setMessage("Hiện có $entryCount tên, $groupCount nhóm và ${Store.getRecent(this).size} hoạt động gần đây.\n\nBản sao tự động: ${backupLabels.size}/10.\n\nKhuyến nghị: xuất JSON định kỳ và xem trước tệp trước khi gộp hoặc thay thế.")
                .setPositiveButton("Đã hiểu", null).show()
        })
        listContainer.addView(TextView(this).apply {
            text = "Nhập / Xuất dữ liệu • TXT cho danh sách tên, Excel cho bảng quản lý, JSON cho sao lưu đầy đủ. Tự động giữ tối đa 10 điểm khôi phục."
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
        val exportRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        exportRow1.addView(actionButton("Xuất JSON") { launchExport("application/json", "ICB-backup.json", REQUEST_EXPORT) }, weightParams())
        exportRow1.addView(actionButton("Xuất TXT") { launchExport("text/plain", "ICB-names.txt", REQUEST_EXPORT_TXT) }, weightParams())
        listContainer.addView(exportRow1)
        val exportRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        exportRow2.addView(actionButton("Xuất Excel") { launchExport("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "ICB-names.xlsx", REQUEST_EXPORT_XLSX) }, weightParams())
        exportRow2.addView(actionButton("Nhập JSON") { launchImport(REQUEST_IMPORT) }, weightParams())
        listContainer.addView(exportRow2)
        val importRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        importRow.addView(actionButton("Nhập TXT") { launchImport(REQUEST_IMPORT_TXT) }, weightParams())
        importRow.addView(actionButton("Nhập Excel") { launchImport(REQUEST_IMPORT_XLSX) }, weightParams())
        listContainer.addView(importRow)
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
            REQUEST_EXPORT_TXT, REQUEST_EXPORT_XLSX, REQUEST_EXPORT_HISTORY_TXT, REQUEST_EXPORT_HISTORY_XLSX -> exportExternalTo(uri, requestCode)
            REQUEST_IMPORT_TXT, REQUEST_IMPORT_XLSX -> importExternalFrom(uri, requestCode)
        }
    }

    private fun launchExport(mime: String, filename: String, requestCode: Int) {
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, filename)
        }, requestCode)
    }

    private fun launchImport(requestCode: Int) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, requestCode)
    }

    private fun exportExternalTo(uri: Uri, requestCode: Int) {
        try {
            val bytes = when (requestCode) {
                REQUEST_EXPORT_TXT -> DataTransfer.exportTxt(Store.getEntries(this))
                REQUEST_EXPORT_XLSX -> DataTransfer.exportXlsx(Store.getEntries(this), Store.getGroups(this))
                REQUEST_EXPORT_HISTORY_TXT, REQUEST_EXPORT_HISTORY_XLSX -> {
                    val history = Store.getRecent(this).asReversed()
                    val date = java.text.DateFormat.getDateTimeInstance()
                    val rows = history.mapIndexed { index, item ->
                        IcbName("history-$index", item.value, "history", item.time, false,
                            item.result + " • " + date.format(java.util.Date(item.time)) + if (item.detail.isEmpty()) "" else " • " + item.detail)
                    }
                    if (requestCode == REQUEST_EXPORT_HISTORY_TXT) {
                        rows.joinToString("\n") { it.value + "\t" + it.note }.toByteArray(Charsets.UTF_8)
                    } else {
                        DataTransfer.exportXlsx(rows, listOf(IcbGroup("history", "Hoạt động", true)))
                    }
                }
                else -> throw IllegalArgumentException("Định dạng xuất không hợp lệ.")
            }
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Không mở được tệp đích")
            toast(when (requestCode) {
                REQUEST_EXPORT_TXT -> "Đã xuất TXT."
                REQUEST_EXPORT_HISTORY_TXT -> "Đã xuất lịch sử TXT."
                REQUEST_EXPORT_HISTORY_XLSX -> "Đã xuất lịch sử Excel."
                else -> "Đã xuất Excel."
            })
        } catch (e: Exception) {
            toast("Xuất tệp thất bại: ${e.message}")
        }
    }

    private fun importExternalFrom(uri: Uri, requestCode: Int) {
        val bytes = try {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Không đọc được tệp")
        } catch (e: Exception) {
            toast("Không đọc được tệp: ${e.message}")
            return
        }
        val rows = try {
            if (requestCode == REQUEST_IMPORT_TXT) DataTransfer.importTxt(bytes)
            else DataTransfer.importXlsx(bytes)
        } catch (e: Exception) {
            toast("Tệp không hợp lệ: ${e.message}")
            return
        }
        if (rows.isEmpty()) {
            toast("Tệp không có tên hợp lệ. Dữ liệu hiện tại không bị thay đổi.")
            return
        }
        showExternalImportPreview(rows)
    }

    private fun showExternalImportPreview(rows: List<IcbImportRow>) {
        val selected = linkedSetOf<Int>().apply { rows.indices.forEach { add(it) } }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val existing = Store.getEntries(this).map { it.value }.toSet()
        val seenInFile = mutableSetOf<String>()
        val duplicateCount = rows.count { it.value in existing || !seenInFile.add(it.value) }
        box.addView(TextView(this).apply {
            text = "Tệp có ${rows.size} dòng • $duplicateCount tên đã tồn tại.\nBỏ chọn mục không muốn nhập."
            textSize = 14f
        })
        var syncing = false
        val selectAll = CheckBox(this).apply { text = "Chọn tất cả"; isChecked = true }
        box.addView(selectAll)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val checks = mutableListOf<CheckBox>()
        rows.forEachIndexed { index, item ->
            val check = CheckBox(this).apply {
                text = if (item.groupName == "Chưa phân nhóm") item.value else "${item.value}  •  ${item.groupName}"
                isChecked = true
                setOnCheckedChangeListener { _, checked ->
                    if (!syncing) {
                        if (checked) selected.add(index) else selected.remove(index)
                        syncing = true
                        selectAll.isChecked = selected.size == rows.size
                        syncing = false
                    }
                }
            }
            checks.add(check)
            list.addView(check)
        }
        selectAll.setOnCheckedChangeListener { _, checked ->
            if (!syncing) {
                syncing = true
                checks.forEachIndexed { index, check ->
                    check.isChecked = checked
                    if (checked) selected.add(index) else selected.remove(index)
                }
                syncing = false
            }
        }
        box.addView(ScrollView(this).apply { addView(list) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)))
        val dialog = AlertDialog.Builder(this).setTitle("Xem trước dữ liệu")
            .setView(box).setNegativeButton("Hủy", null)
            .setNeutralButton("Gộp", null).setPositiveButton("Thay thế", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (selected.isEmpty()) { toast("Hãy chọn ít nhất một tên."); return@setOnClickListener }
                val ok = Store.importRows(this, rows, false, selected.toSet())
                toast(if (ok) "Đã nhập gộp dữ liệu." else "Không thể nhập tệp.")
                dialog.dismiss()
                refreshList()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (selected.isEmpty()) { toast("Hãy chọn ít nhất một tên."); return@setOnClickListener }
                AlertDialog.Builder(this).setMessage("Thay thế danh sách tên hiện tại bằng dữ liệu đã chọn?")
                    .setNegativeButton("Hủy", null)
                    .setPositiveButton("Thay thế") { _, _ ->
                        val ok = Store.importRows(this, rows, true, selected.toSet())
                        toast(if (ok) "Đã thay thế danh sách." else "Không thể nhập tệp.")
                        dialog.dismiss()
                        refreshList()
                    }.show()
            }
        }
        dialog.show()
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
        val existingJsonNames = Store.getEntries(this).map { it.value }.toSet()
        val seenJsonNames = mutableSetOf<String>()
        val jsonDuplicateCount = names.count { it in existingJsonNames || !seenJsonNames.add(it) }
        previewBox.addView(TextView(this).apply {
            text = "Tệp có ${names.size} tên • $jsonDuplicateCount tên trùng. Bỏ chọn mục không muốn nhập."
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
                        dialog.dismiss()
                        refreshList()
                    }.show()
            }
        }
        dialog.show()
    }

    private fun openNotificationSettings() {
        if (Build.VERSION.SDK_INT < 33) {
            toast("Android phiên bản này không yêu cầu quyền thông báo riêng.")
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            })
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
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
        private const val PAGE_DASHBOARD = "dashboard"
    private const val PAGE_LIST = "list"
        private const val PAGE_GROUPS = "groups"
        private const val PAGE_HISTORY = "history"
        private const val PAGE_TRASH = "trash"
        private const val PAGE_BACKUP = "backup"
        private const val PAGE_SETTINGS = "settings"
        private const val PAGE_GUIDE = "guide"
        private const val REQUEST_EXPORT = 71
        private const val REQUEST_IMPORT = 72
        private const val REQUEST_EXPORT_TXT = 73
        private const val REQUEST_IMPORT_TXT = 74
        private const val REQUEST_EXPORT_XLSX = 75
        private const val REQUEST_IMPORT_XLSX = 76
        private const val REQUEST_EXPORT_HISTORY_TXT = 77
        private const val REQUEST_EXPORT_HISTORY_XLSX = 78
    }
}

private class SimpleTextWatcher(val changed: () -> Unit) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changed() }
    override fun afterTextChanged(s: android.text.Editable?) {}
}
