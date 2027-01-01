package com.example.ingameclipboardbubble

import android.app.AlertDialog
import android.content.ClipData
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.text.Editable
import android.text.TextWatcher
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import android.os.Handler
import android.os.Looper

/**
 * Non-focusable Quick Panel. Its window, header, category controls and list viewport
 * stay attached while the user changes categories. Only entry rows are refreshed.
 */
class QuickPanelOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onDismiss: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()
    private val prefs by lazy { context.getSharedPreferences(BubbleService.VISUAL_PREFS, Context.MODE_PRIVATE) }
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var expanded = false
    private var visibleLimit = 50
    private var filter = FILTER_ALL
    private var selectedGroupId: String? = null
    private var searchInput: EditText? = null
    private var searchQuery: String = ""
    private var searchTypeFilter: String = "all"
    private val searchTypeButtons = mutableMapOf<String, TextView>()
    private var selectionMode = false
    private val selectedEntryIds = linkedSetOf<String>()
    private var filterScrollView: HorizontalScrollView? = null
    private var folderSearchScroll: LinearLayout? = null
    private var folderSearchResults: LinearLayout? = null
    private var folderSearchLimit = 6
    private val panelHandler = Handler(Looper.getMainLooper())
    private val autoHideRunnable = Runnable { dismiss() }
    private var refreshReceiverRegistered = false
    private val storeRefreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BubbleService.ACTION_CAPTURE_RESULT -> {
                    val status = intent.getStringExtra(BubbleService.EXTRA_CAPTURE_STATUS)
                    // Mark this surface as having consumed the durable capture event.
                    if (status == BubbleService.STATUS_SAVED || status == BubbleService.STATUS_DUPLICATE) {
                        Store.consumeCaptureVisibilityChange(this@QuickPanelOverlay.context, "quick")
                    }
                    // A newly captured clipboard item must be visible immediately in
                    // the library, even if Quick was left on a folder-only search.
                    if (status == BubbleService.STATUS_SAVED || status == BubbleService.STATUS_DUPLICATE) {
                        activeFolderSpaceId = null
                        updateFolderSpaceVisibility()
                        searchTypeFilter = "all"
                        searchQuery = ""
                        searchInput?.setText("")
                        setFilter(FILTER_ALL, null)
                    } else {
                        refreshEntries()
                    }
                    buildFolderSearchResults()
                    buildFilterButtons()
                }
                BubbleService.ACTION_SETTINGS_CHANGED -> {
                    if (activeFolderSpaceId != null && Store.getGroups(this@QuickPanelOverlay.context).none { it.id == activeFolderSpaceId }) {
                        exitFolderSpace(resetToAll = true)
                    }
                    val currentGroups = Store.getGroups(this@QuickPanelOverlay.context)
                    if (activeFolderSpaceId != null) {
                        val currentFolder = currentGroups.firstOrNull { it.id == activeFolderSpaceId }
                        if (currentFolder == null) {
                            exitFolderSpace(resetToAll = true)
                        } else {
                            folderSpaceTitle?.text = currentFolder.name
                        }
                    }
                    refreshEntries()
                    buildFolderSearchResults()
                    buildFilterButtons()
                    browseFoldersButton?.text = "＋ Tạo thư mục"
                    destinationButtons.forEach {
                        it.text = "Nơi lưu thu thập: " + Store.getDefaultCaptureGroupName(this@QuickPanelOverlay.context)
                    }
                    if (destinationChooser?.visibility == View.VISIBLE && activeTextInput == null) {
                        showDestinationChooser()
                    }
                }
            }
        }
    }

    private var menuContainer: View? = null
    private var expandedContainer: View? = null
    private var filterStrip: LinearLayout? = null
    private var listContainer: LinearLayout? = null
    private var listScroll: ScrollView? = null
    private var browseScrollView: ScrollView? = null
    private var contentScrollView: ScrollView? = null
    private var contentSectionView: LinearLayout? = null
    private var expandedActionRowView: LinearLayout? = null
    private var expandedHintView: View? = null
    private var expandedSettingsRow: LinearLayout? = null
    private var folderSpaceHeader: LinearLayout? = null
    private var folderSpaceTitle: TextView? = null
    private var activeFolderSpaceId: String? = null
    private var previousSpaceFilter: String = FILTER_ALL
    private var previousSpaceGroupId: String? = null
    private var previousSpaceQuery: String = ""
    private var previousSpaceSearchType: String = "all"
    private var scopeLabel: TextView? = null
    private var countLabel: TextView? = null
    private var selectionModeButton: TextView? = null
    private var selectAllButton: TextView? = null
    private var clearSelectionButton: TextView? = null
    private var copySelectedButton: TextView? = null
    private var categorySectionView: View? = null
    private var searchTypeRowView: View? = null
    private var createGroupButtonView: View? = null
    private var expandedDestinationButtonView: View? = null
    private var expandButton: TextView? = null
    private var browseFoldersButton: TextView? = null
    private var duplicateButton: TextView? = null
    private var nicknameMenuButton: TextView? = null
    private var nicknameExpandedButton: TextView? = null
    private var destinationChooser: LinearLayout? = null
    private val destinationButtons = mutableListOf<TextView>()
    private var autoHideButton: TextView? = null
    private var autoHideTimeButton: TextView? = null
    private val filterButtons = mutableListOf<Triple<TextView, String, String?>>()

    private val dark: Boolean
        get() = when (prefs.getString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT)) {
            BubbleService.THEME_DARK -> true
            BubbleService.THEME_SYSTEM -> (context.resources.configuration.uiMode and 0x30) == 0x20
            else -> false
        }
    private val surface get() = if (dark) 0xFF182333.toInt() else Color.WHITE
    private val secondarySurface get() = if (dark) 0xFF243247.toInt() else 0xFFF1F4F8.toInt()
    private val primary get() = if (dark) 0xFFF4F7FB.toInt() else 0xFF182235.toInt()
    private val secondary get() = if (dark) 0xFFB0BDCC.toInt() else 0xFF667085.toInt()
    private val accent get() = if (dark) 0xFF8AB4F8.toInt() else 0xFF356AE6.toInt()

    fun show() {
        if (root != null) return
        val missedCapture = Store.consumeCaptureVisibilityChange(context, "quick")
        expanded = prefs.getBoolean("quick_v3_expanded", false)
        filter = if (missedCapture) FILTER_ALL else (prefs.getString("quick_v3_filter", FILTER_ALL) ?: FILTER_ALL)
        if (filter == FILTER_NONE) filter = FILTER_ALL
        selectedGroupId = if (missedCapture) null else prefs.getString("quick_v3_group", null)
        if (missedCapture) prefs.edit().putString("quick_v3_filter", FILTER_ALL).remove("quick_v3_group").apply()
        if (missedCapture) activeFolderSpaceId = null
        searchQuery = ""
        searchTypeFilter = "all"
        visibleLimit = 50
        folderSearchLimit = 20
        selectedEntryIds.clear()
        selectionMode = false
        createPanel()
        if (!refreshReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(BubbleService.ACTION_CAPTURE_RESULT)
                addAction(BubbleService.ACTION_SETTINGS_CHANGED)
            }
            ContextCompat.registerReceiver(context, storeRefreshReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            refreshReceiverRegistered = true
        }
        refreshEntries()
        buildFolderSearchResults()
        setExpanded(expanded)
        root?.post {
            listScroll?.scrollTo(0, prefs.getInt("quick_v3_content_scroll", 0))
            browseScrollView?.scrollTo(0, prefs.getInt("quick_v3_browse_scroll", 0))
        }
        scheduleAutoHide()
    }

    fun dismiss() {
        panelHandler.removeCallbacks(autoHideRunnable)
        if (refreshReceiverRegistered) {
            try { context.unregisterReceiver(storeRefreshReceiver) } catch (_: Exception) {}
            refreshReceiverRegistered = false
        }
        prefs.edit().putBoolean("quick_v3_expanded", expanded)
            .putString("quick_v3_filter", filter).putString("quick_v3_group", selectedGroupId)
            .remove("quick_v3_query")
            .putInt("quick_v3_browse_scroll", browseScrollView?.scrollY ?: 0)
            .putInt("quick_v3_content_scroll", listScroll?.scrollY ?: 0).apply()
        root?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        root = null
        params = null
        menuContainer = null
        expandedContainer = null
        browseScrollView = null
        contentScrollView = null
        contentSectionView = null
        expandedActionRowView = null
        expandedHintView = null
        expandedSettingsRow = null
        folderSpaceHeader = null
        folderSpaceTitle = null
        activeFolderSpaceId = null
        scopeLabel = null
        filterStrip = null
        filterScrollView = null
        folderSearchScroll = null
        folderSearchResults = null
        selectedEntryIds.clear()
        selectionMode = false
        searchInput = null
        listContainer = null
        listScroll = null
        countLabel = null
        selectionModeButton = null
        selectAllButton = null
        clearSelectionButton = null
        copySelectedButton = null
        categorySectionView = null
        searchTypeRowView = null
        createGroupButtonView = null
        expandedDestinationButtonView = null
        destinationChooser = null
        destinationButtons.clear()
        filterButtons.clear()
        onDismiss()
    }

    fun collapseOrDismiss() {
        if (expanded) setExpanded(false) else dismiss()
    }

    private fun createPanel() {
        val panel = object : LinearLayout(context) {
            private var edgeStartX = 0f
            private var edgeStartY = 0f
            private var trackingEdgeSwipe = false
            private var completedEdgeSwipe = false

            override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        edgeStartX = event.x
                        edgeStartY = event.y
                        trackingEdgeSwipe = event.x <= dp(28)
                        completedEdgeSwipe = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (trackingEdgeSwipe && !completedEdgeSwipe) {
                            val dx = event.x - edgeStartX
                            val dy = event.y - edgeStartY
                            if (dx >= dp(48) && dx > kotlin.math.abs(dy) * 1.25f) {
                                completedEdgeSwipe = true
                                return true
                            }
                            if (kotlin.math.abs(dy) >= dp(18) && kotlin.math.abs(dy) > dx) trackingEdgeSwipe = false
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!completedEdgeSwipe) trackingEdgeSwipe = false
                }
                return super.onInterceptTouchEvent(event)
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (completedEdgeSwipe) {
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        completedEdgeSwipe = false
                        trackingEdgeSwipe = false
                        collapseOrDismiss()
                    } else if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        completedEdgeSwipe = false
                        trackingEdgeSwipe = false
                    }
                    return true
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(7), dp(9), dp(8))
            clipChildren = true
            clipToPadding = true
            background = rounded(surface, dp(18))
            elevation = dp(16).toFloat()
        }
        root = panel

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "Clipboard · Tác vụ nhanh"
            textSize = 16f
            setTextColor(primary)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }
        var dragRawX = 0f
        var dragRawY = 0f
        var dragStartX = 0
        var dragStartY = 0
        title.setOnTouchListener { _, event ->
            val lp = params
            if (lp == null) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragRawX = event.rawX; dragRawY = event.rawY
                    dragStartX = lp.x; dragStartY = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (dragStartX + event.rawX - dragRawX).toInt()
                        .coerceIn(0, (context.resources.displayMetrics.widthPixels - lp.width).coerceAtLeast(0))
                    val measuredPanelHeight = root?.height?.takeIf { it > 0 }
                        ?: lp.height.takeIf { it > 0 }
                        ?: dp(420)
                    lp.y = (dragStartY + event.rawY - dragRawY).toInt()
                        .coerceIn(0, (context.resources.displayMetrics.heightPixels - measuredPanelHeight).coerceAtLeast(0))
                    try { root?.let { windowManager.updateViewLayout(it, lp) } } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(BubbleService.KEY_QUICK_PANEL_X, lp.x)
                        .putInt(BubbleService.KEY_QUICK_PANEL_Y, lp.y).apply()
                    true
                }
                else -> true
            }
        }
        header.addView(actionText("←") { handleQuickBack() }, LinearLayout.LayoutParams(dp(38), dp(38)))
        header.addView(title, LinearLayout.LayoutParams(0, dp(38), 1f))
        header.addView(actionText("⌕") { openQuickSearch() }, LinearLayout.LayoutParams(dp(38), dp(38)))
        header.addView(actionText("Mở app") { openMainActivity() })
        header.addView(actionText("Mở rộng") { setExpanded(!expanded) }.also { expandButton = it })
        header.addView(actionText("×") { dismiss() })
        panel.addView(header)

        val menu = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        menu.addView(TextView(context).apply {
            text = "Truy cập nhanh"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(secondary)
            setPadding(0, 0, 0, dp(5))
        })
        val menuActions = mutableListOf<Pair<String, Pair<String, String?>>>()
        menuActions += "Tất cả nội dung" to (FILTER_ALL to null)
        menuActions += "Gần đây" to (FILTER_RECENT to null)
        menuActions += "Chưa phân nhóm" to (FILTER_GROUP to Store.UNCATEGORIZED_ID)
        val categoryGrid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        menuActions.chunked(2).forEach { chunk ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(2), 0, dp(2))
            }
            chunk.forEachIndexed { index, item ->
                val (label, target) = item
                row.addView(actionText(label) {
                    setFilter(target.first, target.second)
                    setExpanded(true)
                }, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    if (index == 0) marginEnd = dp(4) else marginStart = dp(4)
                })
            }
            if (chunk.size == 1) row.addView(View(context), LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(4) })
            categoryGrid.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(3) })
        }
        menu.addView(categoryGrid, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        menu.addView(actionText("📁  Thư mục tổng") {
            setExpanded(true)
            searchQuery = ""
            searchInput?.setText("")
            searchTypeFilter = "folders"
            folderSearchLimit = 20
            updateSearchTypeButtonStyles()
            buildFolderSearchResults()
            refreshEntries()
        }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(4); bottomMargin = dp(3) })
        browseFoldersButton = actionText("＋ Tạo thư mục") { showCreateGroupDialog() }
        menu.addView(browseFoldersButton, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(4); bottomMargin = dp(5) })
        val destinationButton = actionText("Nơi lưu thu thập: " + Store.getDefaultCaptureGroupName(context)) {
            setExpanded(true)
            showDestinationChooser()
        }
        destinationButtons += destinationButton
        menu.addView(destinationButton, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(5) })
        nicknameMenuButton = actionText("") { toggleNicknameRecognition() }
        menu.addView(nicknameMenuButton, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(3) })
        val compactMenuScroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            addView(menu)
        }
        // Compact mode also gets one bounded scroll area. This prevents the
        // folder grid and fixed actions from pushing the panel off short screens.
        // Account for the fixed header and panel padding before sizing the
        // compact viewport. A 160dp minimum made the complete panel taller
        // than short landscape screens even though the menu itself could scroll.
        menuContainer = compactMenuScroll
        // Use the remaining window height so compact navigation stays scrollable
        // on short landscape displays instead of being clipped by a fixed dp size.
        panel.addView(compactMenuScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val expandedBody = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val browseBody = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val expandedHint = TextView(context).apply {
            text = "Tìm tên thư mục hoặc nội dung. Bàn phím chỉ mở khi bạn chủ động chạm ô tìm kiếm."
            textSize = 12f
            setTextColor(secondary)
            setPadding(dp(2), dp(4), dp(2), dp(7))
        }
        expandedHintView = expandedHint
        expandedBody.addView(expandedHint)
        val expandedActionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val searchField = EditText(context).apply {
            hint = "Tìm danh mục, thư mục, nội dung…"
            textSize = 13f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setText(searchQuery)
            setTextColor(primary)
            setHintTextColor(secondary)
            setPadding(dp(10), 0, dp(10), 0)
            background = rounded(secondarySurface, dp(10))
            isFocusable = true
            isFocusableInTouchMode = true
            enableOverlayTextInput(this)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val nextQuery = s?.toString().orEmpty()
                    if (nextQuery != searchQuery) selectedEntryIds.clear()
                    searchQuery = nextQuery
                    visibleLimit = 50
                    folderSearchLimit = 6
                    buildFolderSearchResults()
                    buildFilterButtons()
                    refreshEntries()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                        .hideSoftInputFromWindow(windowToken, 0)
                    restoreNonFocusableWindow()
                    true
                } else false
            }
        }
        searchInput = searchField
        expandedActionRow.addView(searchField,
            LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(5) })
        nicknameExpandedButton = actionText("") { toggleNicknameRecognition() }
        expandedActionRow.addView(nicknameExpandedButton,
            LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(5) })
        expandedActionRowView = expandedActionRow
        expandedBody.addView(expandedActionRow,
            LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(7) })
        val folderHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        folderSpaceHeader = folderHeader
        folderSpaceTitle = TextView(context).apply {
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(primary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        folderHeader.addView(folderSpaceTitle, LinearLayout.LayoutParams(0, dp(38), 1f))
        expandedBody.addView(folderHeader, LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(5) })
        val selectionToolbar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        selectionModeButton = actionText("Chọn nhiều") {
            selectionMode = !selectionMode
            if (!selectionMode) {
                selectedEntryIds.clear()
            } else {
                // Multi-select acts on copied content, not the folder-search result list.
                searchTypeFilter = "all"
                updateSearchTypeButtonStyles()
                buildFolderSearchResults()
            }
            updateFolderSpaceVisibility()
            refreshEntries()
        }
        selectAllButton = actionText("Chọn tất cả") {
            selectedEntryIds.clear()
            selectedEntryIds.addAll(getFilteredEntries().map { it.id })
            refreshEntries()
        }
        clearSelectionButton = actionText("Bỏ chọn tất cả") {
            selectedEntryIds.clear()
            refreshEntries()
        }
        selectionToolbar.addView(selectionModeButton, LinearLayout.LayoutParams(0, dp(38), 1f))
        selectionToolbar.addView(selectAllButton, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(4) })
        selectionToolbar.addView(clearSelectionButton, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(4) })
        expandedBody.addView(selectionToolbar, LinearLayout.LayoutParams(-1, dp(40)).apply { bottomMargin = dp(4) })
        val folderResults = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(6), dp(7), dp(6))
            background = rounded(secondarySurface, dp(10))
        }
        folderSearchResults = folderResults
        folderResults.visibility = View.GONE
        folderSearchScroll = folderResults
        val searchTypeRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        searchTypeButtons.clear()
        listOf("all" to "Tất cả", "categories" to "Danh mục", "folders" to "Thư mục", "content" to "Nội dung").forEach { (key, label) ->
            val button = actionText(label) {
                searchTypeFilter = key
                visibleLimit = 50
                updateSearchTypeButtonStyles()
                buildFolderSearchResults()
                refreshEntries()
            }
            searchTypeButtons[key] = button
            searchTypeRow.addView(button, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(4) })
        }
        updateSearchTypeButtonStyles()
        searchTypeRowView = searchTypeRow
        browseBody.addView(searchTypeRow, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(4) })
        browseBody.addView(folderResults, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(7) })
        buildFolderSearchResults()
        val createGroupButton = actionText("＋ Tạo thư mục mới") { showCreateGroupDialog() }
        createGroupButtonView = createGroupButton
        browseBody.addView(createGroupButton, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(5) })
        val expandedDestinationButton = actionText("Chọn nơi lưu thu thập") {
            val chooser = destinationChooser
            if (chooser?.visibility == View.VISIBLE) chooser.visibility = View.GONE
            else showDestinationChooser()
        }
        destinationButtons += expandedDestinationButton
        expandedDestinationButtonView = expandedDestinationButton
        browseBody.addView(expandedDestinationButton, LinearLayout.LayoutParams(-1, dp(40)).apply { bottomMargin = dp(7) })
        destinationChooser = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = rounded(secondarySurface, dp(12))
            visibility = View.GONE
        }
        browseBody.addView(destinationChooser, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(8) })

        val categorySection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(8))
            background = rounded(secondarySurface, dp(12))
        }
        categorySectionView = categorySection
        categorySection.addView(TextView(context).apply {
            text = "01  ·  DANH MỤC / THƯ MỤC"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(secondary)
            setPadding(dp(2), 0, dp(2), dp(5))
        })
        val filterScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; clipToPadding = true }
        filterScrollView = filterScroll
        val filters = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        filterStrip = filters
        filterScroll.addView(filters)
        scopeLabel = TextView(context).apply {
            textSize = 11f
            setTextColor(secondary)
            setPadding(dp(2), 0, dp(2), dp(5))
        }
        categorySection.addView(scopeLabel, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        categorySection.addView(filterScroll, LinearLayout.LayoutParams(-1, dp(42)))
        browseBody.addView(categorySection, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(3); bottomMargin = dp(8) })
        buildFilterButtons()

        val contentSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(5), dp(6), dp(6))
            background = rounded(secondarySurface, dp(11))
        }
        contentSectionView = contentSection
        contentSection.visibility = View.GONE
        contentSection.addView(TextView(context).apply {
            text = "02  ·  NỘI DUNG ĐÃ SAO CHÉP"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(secondary)
            setPadding(dp(2), 0, dp(2), dp(6))
        })
        val entries = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        listContainer = entries
        val contentActions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(4), dp(5), dp(4))
            background = rounded(surface, dp(9))
        }
        countLabel = TextView(context).apply {
            text = "Chưa chọn mục nào"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(secondary)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(3), 0, dp(3), 0)
        }
        contentActions.addView(countLabel, LinearLayout.LayoutParams(0, dp(36), 1.35f))
        copySelectedButton = actionText("Sao chép") {
            val selected = selectedEntriesInSelectionOrder()
            if (selected.isEmpty()) actionFeedback("Hãy chọn ít nhất một mục trước.")
            else showCopyOptions(selected)
        }
        contentActions.addView(copySelectedButton, LinearLayout.LayoutParams(0, dp(36), 1.05f).apply {
            marginStart = dp(4)
        })
        val contentScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isNestedScrollingEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = true
            isFillViewport = true
            addView(entries)
            setOnTouchListener { _, event -> if (event.actionMasked == MotionEvent.ACTION_DOWN) noteInteraction(); false }
            setOnScrollChangeListener { _, _, y, _, _ ->
                prefs.edit().putInt("quick_v3_content_scroll", y).apply()
            }
        }
        listScroll = contentScroll
        contentScrollView = contentScroll
        // Only the entry rows scroll. Selection controls and selected-count stay
        // anchored at the bottom, so bulk copy is reachable at every scroll offset.
        contentSection.addView(contentScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        contentSection.addView(contentActions, LinearLayout.LayoutParams(-1, dp(44)).apply {
            topMargin = dp(5)
        })
        val browseScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            isNestedScrollingEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = true
            isFillViewport = true
            addView(browseBody)
            setOnTouchListener { _, event -> if (event.actionMasked == MotionEvent.ACTION_DOWN) noteInteraction(); false }
            setOnScrollChangeListener { _, _, y, _, _ ->
                prefs.edit().putInt("quick_v3_browse_scroll", y).apply()
            }
        }
        browseScrollView = browseScroll
        expandedBody.addView(browseScroll, LinearLayout.LayoutParams(-1, 0, 1.45f))
        expandedBody.addView(contentSection, LinearLayout.LayoutParams(-1, 0, 0.75f).apply {
            topMargin = dp(5)
        })

        val settings = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
        val settingsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        expandedSettingsRow = settingsRow
        autoHideButton = actionText("") {
            val enabled = settings.getBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, false)
            settings.edit().putBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, !enabled).apply()
            refreshSettingsLabels()
            actionFeedback(if (enabled) "Đã tắt tự ẩn Quick Panel." else "Đã bật tự ẩn Quick Panel.")
            noteInteraction()
        }
        autoHideTimeButton = actionText("") {
            val current = settings.getInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, 30).coerceAtLeast(0)
            val choices = listOf(15, 30, 60, 120, 300, 600, 1800, 3600, 0)
            val index = choices.indexOf(current)
            val next = choices[(index + 1) % choices.size]
            settings.edit().putInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, next).apply()
            refreshSettingsLabels()
            actionFeedback(if (next == 0) "Quick Panel sẽ không tự ẩn." else "Đã đổi thời gian tự ẩn thành ${next} giây.")
            noteInteraction()
        }
        settingsRow.addView(autoHideButton, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(4) })
        settingsRow.addView(autoHideTimeButton, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(4) })
        expandedBody.addView(settingsRow, LinearLayout.LayoutParams(-1, dp(46)).apply {
            topMargin = dp(4)
            bottomMargin = dp(6)
        })
        duplicateButton = actionText("") {
            val enabled = settings.getBoolean(BubbleService.KEY_ALLOW_DUPLICATE_CLIPBOARD, false)
            settings.edit().putBoolean(BubbleService.KEY_ALLOW_DUPLICATE_CLIPBOARD, !enabled).apply()
            refreshSettingsLabels()
            actionFeedback(if (enabled) "Đã tắt lưu tên trùng." else "Đã bật lưu tên trùng.")
            noteInteraction()
        }
        expandedBody.addView(duplicateButton, LinearLayout.LayoutParams(-1, dp(42)).apply {
            topMargin = dp(2)
            bottomMargin = dp(8)
        })
        expandedBody.visibility = View.VISIBLE
        // Keep the expanded controls inside a single bounded viewport. On short
        // screens the controls can scroll instead of drawing over one another.
        expandedBody.visibility = View.GONE
        expandedBody.setOnTouchListener { _, event -> if (event.action == MotionEvent.ACTION_DOWN) noteInteraction(); false }
        expandedContainer = expandedBody
        panel.addView(expandedBody, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // A dedicated resize grip sits outside both scroll areas. Dragging it
        // changes the overlay window, never the content scroll position.
        val resizeGrip = TextView(context).apply {
            text = "⤡  Kéo để đổi kích thước"
            textSize = 10f
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setTextColor(secondary)
            setPadding(dp(8), dp(3), dp(4), dp(2))
            isClickable = true
            isFocusable = false
        }
        var resizeStartRawX = 0f
        var resizeStartRawY = 0f
        var resizeStartWidth = 0
        var resizeStartHeight = 0
        resizeGrip.setOnTouchListener { _, event ->
            val current = params ?: return@setOnTouchListener false
            val metrics = context.resources.displayMetrics
            val maxWidth = (metrics.widthPixels - dp(16)).coerceAtLeast(dp(180))
            val maxHeight = (metrics.heightPixels - dp(16)).coerceAtLeast(dp(180))
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    resizeStartRawX = event.rawX
                    resizeStartRawY = event.rawY
                    resizeStartWidth = current.width
                    resizeStartHeight = current.height
                    noteInteraction()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val newWidth = (resizeStartWidth + event.rawX - resizeStartRawX).toInt()
                        .coerceIn(dp(180).coerceAtMost(maxWidth), maxWidth)
                    val newHeight = (resizeStartHeight + event.rawY - resizeStartRawY).toInt()
                        .coerceIn(dp(180).coerceAtMost(maxHeight), maxHeight)
                    current.width = newWidth
                    current.height = newHeight
                    current.x = current.x.coerceIn(0, (metrics.widthPixels - newWidth).coerceAtLeast(0))
                    current.y = current.y.coerceIn(dp(8), (metrics.heightPixels - newHeight).coerceAtLeast(dp(8)))
                    normalWindowHeight = newHeight
                    try { root?.let { windowManager.updateViewLayout(it, current) } } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.edit()
                        .putInt("quick_v3_window_width", current.width)
                        .putInt("quick_v3_window_height", current.height)
                        .putBoolean("quick_v3_user_resized", true)
                        .apply()
                    context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(BubbleService.KEY_QUICK_PANEL_X, current.x)
                        .putInt(BubbleService.KEY_QUICK_PANEL_Y, current.y).apply()
                    true
                }
                else -> true
            }
        }
        panel.addView(resizeGrip, LinearLayout.LayoutParams(-1, dp(26)))

        val screenWidth = context.resources.displayMetrics.widthPixels
        val screenHeight = context.resources.displayMetrics.heightPixels
        val maxWidth = (screenWidth - dp(16)).coerceAtLeast(dp(180))
        val maxHeight = (screenHeight - dp(16)).coerceAtLeast(dp(180))
        val width = prefs.getInt("quick_v3_window_width", dp(300))
            .coerceIn(dp(180).coerceAtMost(maxWidth), maxWidth)
        val defaultHeight = if (expanded) {
            // Reserve enough vertical room for fixed controls in landscape too.
            minOf((screenHeight - dp(24)).coerceAtLeast(dp(180)), dp(520))
        } else {
            (screenHeight * 0.50f).toInt().coerceAtMost(dp(360)).coerceAtLeast(dp(180))
        }
        val initialHeight = prefs.getInt("quick_v3_window_height", defaultHeight)
            .coerceIn(dp(180).coerceAtMost(maxHeight), maxHeight)
        normalWindowHeight = initialHeight
        val savedX = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
            .getInt(BubbleService.KEY_QUICK_PANEL_X, ((screenWidth - width) / 2).coerceAtLeast(0))
        val savedY = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
            .getInt(BubbleService.KEY_QUICK_PANEL_Y, dp(72))
        val lp = WindowManager.LayoutParams(
            width, initialHeight,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX.coerceIn(0, (screenWidth - width).coerceAtLeast(0))
            y = savedY.coerceIn(dp(8), (screenHeight - dp(420)).coerceAtLeast(dp(8)))
        }
        params = lp
        try {
            windowManager.addView(panel, lp)
            var keyboardWasVisible = false
            panel.viewTreeObserver.addOnGlobalLayoutListener {
                if (root !== panel || panel.parent == null) return@addOnGlobalLayoutListener
                val visibleFrame = android.graphics.Rect()
                panel.getWindowVisibleDisplayFrame(visibleFrame)
                val keyboardVisible = screenHeight - visibleFrame.bottom > dp(150)
                if (keyboardVisible) {
                    val availableAboveKeyboard = (visibleFrame.bottom - lp.y - dp(8)).coerceAtLeast(dp(180))
                    val targetHeight = minOf(lp.height.takeIf { it > 0 } ?: dp(420), availableAboveKeyboard)
                    if (lp.height != targetHeight) {
                        lp.height = targetHeight
                        try { windowManager.updateViewLayout(panel, lp) } catch (_: Exception) {}
                    }
                } else if (keyboardWasVisible) {
                    // Allow Android Back to dismiss the IME without immediately revoking
                    // overlay focus. Clear only the active-input navigation marker after
                    // the hidden state remains stable, avoiding a transient resize race.
                    val inputAtHide = activeTextInput
                    panelHandler.postDelayed({
                        if (root === panel && activeTextInput === inputAtHide) {
                            val latestFrame = android.graphics.Rect()
                            panel.getWindowVisibleDisplayFrame(latestFrame)
                            if (screenHeight - latestFrame.bottom <= dp(150)) activeTextInput = null
                        }
                    }, 350L)
                    lp.height = normalWindowHeight
                    try { windowManager.updateViewLayout(panel, lp) } catch (_: Exception) {}
                }
                keyboardWasVisible = keyboardVisible
            }
        } catch (e: Exception) {
            root = null
            Toast.makeText(context, "Không thể hiển thị cửa sổ ICB. Hãy kiểm tra quyền hiển thị trên ứng dụng khác.", Toast.LENGTH_SHORT).show()
            throw e
        }
        refreshSettingsLabels()
    }

    private var activeTextInput: EditText? = null

    private fun openQuickSearch() {
        if (activeFolderSpaceId != null) exitFolderSpace()
        setExpanded(true)
        searchQuery = ""
        searchInput?.setText("")
        searchTypeFilter = "all"
        updateSearchTypeButtonStyles()
        buildFolderSearchResults()
        searchInput?.post {
            searchInput?.performClick()
        }
    }

    private fun isImeVisible(): Boolean {
        val panel = root ?: return false
        val visibleFrame = android.graphics.Rect()
        panel.getWindowVisibleDisplayFrame(visibleFrame)
        return context.resources.displayMetrics.heightPixels - visibleFrame.bottom > dp(150)
    }

    private fun handleQuickBack() {
        val input = activeTextInput
        if (input != null && isImeVisible()) {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(input.windowToken, 0)
            restoreNonFocusableWindow()
            return
        }
        // A text field can remain the last active input after Android has already
        // dismissed the IME. Do not consume the next Back action in that stale state.
        if (input != null) activeTextInput = null
        if (destinationChooser?.visibility == View.VISIBLE) {
            closeDestinationChooser()
            return
        }
        if (selectionMode) {
            selectionMode = false
            selectedEntryIds.clear()
            refreshEntries()
            return
        }
        if (activeFolderSpaceId != null) {
            exitFolderSpace()
            return
        }
        if (searchQuery.isNotBlank()) {
            searchQuery = ""
            searchInput?.setText("")
            buildFolderSearchResults()
            refreshEntries()
            return
        }
        collapseOrDismiss()
    }

    private fun enableOverlayTextInput(input: EditText) {
        input.isFocusable = true
        input.isFocusableInTouchMode = true
        input.isClickable = true
        input.setOnClickListener {
            val lp = params
            if (lp != null) {
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                try { root?.let { windowManager.updateViewLayout(it, lp) } } catch (_: Exception) {}
            }
            activeTextInput = input
            input.postDelayed({
                if (root != null && input.isShown && activeTextInput === input) {
                    input.requestFocus()
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                }
            }, 180L)
        }
    }

    private fun restoreNonFocusableWindow() {
        val lp = params ?: return
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        try { root?.let { windowManager.updateViewLayout(it, lp) } } catch (_: Exception) {}
        (activeTextInput ?: searchInput)?.clearFocus()
        activeTextInput = null
    }

    private fun quickFolderPath(group: IcbGroup, groupsById: Map<String, IcbGroup>): String {
        val parts = mutableListOf<String>()
        var current: IcbGroup? = group
        val visited = mutableSetOf<String>()
        while (current != null && visited.add(current.id)) {
            parts.add(current.name)
            current = current.parentId?.let { groupsById[it] }
        }
        return parts.asReversed().joinToString(" / ")
    }

    private fun buildFolderSearchResults() {
        val target = folderSearchResults ?: return
        val scroll = folderSearchScroll ?: return
        target.removeAllViews()
        val query = searchQuery.trim()
        if (query.isBlank() && searchTypeFilter != "folders") { scroll.visibility = View.GONE; return }
        val allGroups = Store.getGroups(context)
        val groupsById = allGroups.associateBy { it.id }
        val groupPaths = allGroups.associate { it.id to quickFolderPath(it, groupsById) }
        val allEntries = Store.getEntries(context)
        val groupCounts = allEntries.groupingBy { it.groupId }.eachCount()
        val pinnedIds = prefs.getStringSet(KEY_QUICK_PINNED_GROUPS, emptySet()).orEmpty()
        val matchingGroups = allGroups.filter { group ->
            query.isBlank() || groupPaths[group.id].orEmpty().contains(query, ignoreCase = true)
        }
        val groupMatches = when (searchTypeFilter) {
            "content" -> emptyList()
            "categories" -> matchingGroups.filter { it.parentId == null }
            "folders" -> matchingGroups.filter { it.parentId != null }
            else -> matchingGroups
        }.sortedBy { groupPaths[it.id].orEmpty().lowercase(java.util.Locale.ROOT) }
        val entryMatches = if (query.isBlank() || searchTypeFilter == "folders" || searchTypeFilter == "categories") emptyList() else allEntries.filter { entry ->
            entry.value.contains(query, ignoreCase = true) || entry.nickname.contains(query, ignoreCase = true) ||
                entry.note.contains(query, ignoreCase = true)
        }
        if (groupMatches.isEmpty() && entryMatches.isEmpty()) { scroll.visibility = View.GONE; return }
        scroll.visibility = View.VISIBLE
        if (groupMatches.isNotEmpty()) {
            target.addView(TextView(context).apply {
                text = when (searchTypeFilter) {
                    "categories" -> "DANH MỤC · ${groupMatches.size}"
                    "folders" -> "THƯ MỤC · ${groupMatches.size}"
                    else -> if (query.isBlank()) "THƯ MỤC TRONG THƯ VIỆN · ${groupMatches.size}" else "DANH MỤC / THƯ MỤC · ${groupMatches.size}"
                }
                textSize = 10f; setTypeface(null, Typeface.BOLD); setTextColor(secondary)
                setPadding(dp(2), 0, dp(2), dp(5))
            })
            groupMatches.take(folderSearchLimit).forEach { group ->
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val groupKind = if (group.parentId == null) "Danh mục" else "Thư mục"
                row.addView(actionText("${group.icon}  $groupKind · ${groupPaths[group.id].orEmpty()}  ·  ${groupCounts[group.id] ?: 0}") {
                    enterFolderSpace(group)
                }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(4) })
                val isPinned = group.id in pinnedIds
                row.addView(actionText(if (isPinned) "★" else "☆") {
                    val updated = pinnedIds.toMutableSet()
                    if (isPinned) updated.remove(group.id) else updated.add(group.id)
                    prefs.edit().putStringSet(KEY_QUICK_PINNED_GROUPS, updated).apply()
                    buildFolderSearchResults()
                    actionFeedback(if (isPinned) "Đã bỏ ghim thư mục." else "Đã ghim thư mục vào Quick.")
                }, LinearLayout.LayoutParams(dp(42), dp(38)))
                row.addView(actionText("Lưu") {
                    if (Store.setDefaultCaptureGroupId(context, group.id)) {
                        val label = "Nơi lưu thu thập: " + Store.getDefaultCaptureGroupName(context)
                        destinationButtons.forEach { it.text = label }
                        actionFeedback("Đã đặt nơi lưu thu thập: ${group.name}")
                    } else actionFeedback("Không thể đổi nơi lưu. Thiết lập hiện tại được giữ nguyên.")
                }, LinearLayout.LayoutParams(dp(48), dp(38)))
                target.addView(row, LinearLayout.LayoutParams(-1, dp(40)))
            }
        }
        if (entryMatches.isNotEmpty()) {
            target.addView(TextView(context).apply {
                text = "NỘI DUNG · ${entryMatches.size}"
                textSize = 10f; setTypeface(null, Typeface.BOLD); setTextColor(secondary)
                setPadding(dp(2), dp(5), dp(2), dp(4))
            })
            entryMatches.take(4).forEach { entry ->
                target.addView(actionText((if (entry.pinned) "📌 " else "") + entry.value +
                    if (entry.nickname.isBlank()) "" else "  ·  ${entry.nickname}") {
                    setFilter(FILTER_ALL, null); showEntryDetails(entry)
                }, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(3) })
            }
        }
        if (groupMatches.size > folderSearchLimit) {
            target.addView(actionText("Xem thêm ${minOf(20, groupMatches.size - folderSearchLimit)} thư mục") {
                folderSearchLimit = (folderSearchLimit + 20).coerceAtMost(groupMatches.size)
                buildFolderSearchResults()
            }, LinearLayout.LayoutParams(-1, dp(34)))
        }
        if (entryMatches.size > 4) {
            target.addView(TextView(context).apply {
                text = "Còn ${entryMatches.size - 4} nội dung · nhập thêm từ khóa để thu hẹp kết quả"
                textSize = 10f
                setTextColor(secondary)
                setPadding(dp(2), dp(4), dp(2), dp(2))
            })
        }
        val visibleRows = minOf(groupMatches.size, folderSearchLimit) + minOf(entryMatches.size, 4) +
            if (groupMatches.size > folderSearchLimit) 2 else 1
        scroll.layoutParams = scroll.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
    }

    private fun buildFilterButtons() {
        val target = filterStrip ?: return
        target.removeAllViews()
        filterButtons.clear()
        val choices = mutableListOf<Triple<String, String, String?>>(
            Triple("Tất cả nội dung", FILTER_ALL, null),
            Triple("Chưa phân nhóm", FILTER_GROUP, Store.UNCATEGORIZED_ID),
            Triple("Yêu thích", FILTER_FAVORITES, null),
            Triple("📌 Đã ghim", FILTER_PINNED, null),
            Triple("Gần đây", FILTER_RECENT, null)
        )
        choices.filter { (label, value, _) ->
            searchQuery.isBlank() || value != FILTER_GROUP || label.contains(searchQuery, ignoreCase = true)
        }.forEach { (label, value, groupId) ->
            val button = actionText(label) { setFilter(value, groupId) }
            filterButtons += Triple(button, value, groupId)
            target.addView(button, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(5) })
        }
        updateFilterButtonStyles()
        updateScopeLabel()
        filterScrollView?.post {
            val selectedButton = filterButtons.firstOrNull { (_, value, groupId) ->
                value == filter && (value != FILTER_GROUP || groupId == selectedGroupId)
            }?.first
            selectedButton?.let { filterScrollView?.smoothScrollTo((it.left - dp(12)).coerceAtLeast(0), 0) }
        }
    }

    private fun updateSearchTypeButtonStyles() {
        searchTypeButtons.forEach { (type, view) ->
            val selected = type == searchTypeFilter
            view.background = rounded(if (selected) accent else secondarySurface, dp(9))
            view.setTextColor(if (selected) Color.WHITE else primary)
        }
    }

    private fun updateScopeLabel() {
        scopeLabel?.text = when (filter) {
            FILTER_GROUP -> if (selectedGroupId == Store.UNCATEGORIZED_ID) "Đang xem: Chưa phân nhóm" else "Đang xem thư mục: ${Store.getGroups(context).firstOrNull { it.id == selectedGroupId }?.name ?: "Thư mục không còn tồn tại"}"
            FILTER_FAVORITES -> "Đang xem: Yêu thích"
            FILTER_PINNED -> "Đang xem: Đã ghim"
            FILTER_RECENT -> "Đang xem: Gần đây"
            FILTER_NONE -> "Chọn bộ lọc để xem nội dung"
            else -> "Đang xem: Tất cả nội dung"
        }
    }

    private fun setFilter(value: String, groupId: String?, preserveSearchType: Boolean = false) {
        if (filter != value || selectedGroupId != groupId) selectedEntryIds.clear()
        if (!preserveSearchType) searchTypeFilter = "all"
        filter = value
        selectedGroupId = groupId
        prefs.edit().putString("quick_v3_filter", value).putString("quick_v3_group", groupId).apply()
        visibleLimit = 50
        updateFilterButtonStyles()
        updateSearchTypeButtonStyles()
        updateScopeLabel()
        buildFolderSearchResults()
        refreshEntries()
        browseScrollView?.post {
            scopeLabel?.let { label ->
                label.requestRectangleOnScreen(android.graphics.Rect(0, 0, label.width, label.height), true)
            }
        }
        noteInteraction()
    }

    private fun updateFilterButtonStyles() {
        filterButtons.forEach { (button, value, groupId) ->
            val selected = value == filter && (value != FILTER_GROUP || groupId == selectedGroupId)
            button.background = rounded(if (selected) accent else secondarySurface, dp(10))
            button.setTextColor(if (selected) Color.WHITE else primary)
        }
        filterButtons.firstOrNull { (_, value, groupId) -> value == filter && (value != FILTER_GROUP || groupId == selectedGroupId) }?.first?.let { selected ->
            filterScrollView?.post { filterScrollView?.smoothScrollTo((selected.left - dp(12)).coerceAtLeast(0), 0) }
        }
    }

    private fun getFilteredEntries(): List<IcbName> {
        val entries = Store.getEntries(context).sortedByDescending { it.pinned }
        val recentValues = Store.getRecent(context).asReversed().map { it.value }.distinct()
        val query = searchQuery.trim()
        return (if (searchTypeFilter == "folders") emptyList() else when (filter) {
            FILTER_NONE -> entries
            FILTER_FAVORITES -> entries.filter { it.favorite }
            FILTER_PINNED -> entries.filter { it.pinned }
            FILTER_RECENT -> entries.filter { it.value in recentValues }.sortedBy { recentValues.indexOf(it.value) }
            FILTER_GROUP -> if (query.isNotBlank()) entries else entries.filter { it.groupId == selectedGroupId }
            else -> entries
        }).filter { entry ->
            query.isBlank() || entry.value.contains(query, ignoreCase = true) ||
                entry.nickname.contains(query, ignoreCase = true) || entry.note.contains(query, ignoreCase = true)
        }
    }

    private fun refreshEntries() {
        val target = listContainer ?: return
        val previousY = listScroll?.scrollY ?: 0
        target.removeAllViews()
        if (filter == FILTER_GROUP && selectedGroupId != Store.UNCATEGORIZED_ID &&
            Store.getGroups(context).none { it.id == selectedGroupId }) {
            filter = FILTER_ALL
            selectedGroupId = null
            prefs.edit().putString("quick_v3_filter", filter).remove("quick_v3_group").apply()
            updateFilterButtonStyles()
            updateScopeLabel()
        }
        val filtered = getFilteredEntries()
        selectedEntryIds.retainAll(filtered.mapTo(HashSet()) { it.id })
        if (filtered.isEmpty()) {
            target.addView(TextView(context).apply {
                text = if (searchTypeFilter == "folders") "Đang lọc loại thư mục. Chọn Nội dung hoặc Tất cả để xem mục đã sao chép." else if (filter == FILTER_NONE) "Chọn bộ lọc ở phía trên để xem nội dung." else "Mục này chưa có nội dung."
                setTextColor(secondary)
                textSize = 13f
                setPadding(dp(8), dp(18), dp(8), dp(18))
            })
        } else {
            val visibleEntries = filtered.take(visibleLimit)
            visibleEntries.forEachIndexed { visibleIndex, entry ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(5), dp(4), dp(5))
                    background = rounded(secondarySurface, dp(10))
                }
                row.addView(TextView(context).apply {
                    text = String.format("%02d", visibleIndex + 1)
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(secondary)
                }, LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT))
                val nameColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                nameColumn.addView(TextView(context).apply {
                    text = (if (entry.pinned) "📌 " else "") + entry.value + if (entry.nickname.isBlank()) "" else "  (" + entry.nickname + ")"
                    textSize = 14f
                    setTextColor(primary)
                    maxLines = 1
                })
                if (entry.note.isNotEmpty()) nameColumn.addView(TextView(context).apply {
                    text = entry.note
                    textSize = 11f
                    setTextColor(secondary)
                    maxLines = 1
                })
                row.addView(nameColumn, LinearLayout.LayoutParams(0, -2, 1f))
                if (selectionMode) {
                    row.addView(actionText(if (entry.id in selectedEntryIds) "☑" else "□") {
                        if (entry.id in selectedEntryIds) selectedEntryIds.remove(entry.id) else selectedEntryIds.add(entry.id)
                        refreshEntries()
                    })
                }
                row.addView(actionText(if (entry.favorite) "★" else "☆") {
                    Store.toggleFavorite(context, entry.id)
                    refreshEntries()
                })
                row.addView(actionText("Sao chép") { showCopyOptions(listOf(entry)) })
                row.setOnClickListener {
                    if (selectionMode) {
                        if (entry.id in selectedEntryIds) selectedEntryIds.remove(entry.id) else selectedEntryIds.add(entry.id)
                        refreshEntries()
                    } else showEntryDetails(entry)
                }
                row.setOnLongClickListener {
                    selectionMode = true
                    selectedEntryIds.add(entry.id)
                    refreshEntries()
                    true
                }
                target.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
            }
            if (filtered.size > visibleEntries.size) {
                target.addView(actionText("Xem thêm nội dung  ·  ${visibleEntries.size}/${filtered.size}") {
                    visibleLimit = (visibleLimit + 50).coerceAtMost(filtered.size)
                    refreshEntries()
                }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(4) })
            }
        }
        countLabel?.text = if (selectionMode) {
            "Đã chọn ${selectedEntryIds.size} · ${minOf(filtered.size, visibleLimit)}/${filtered.size}"
        } else {
            "${minOf(filtered.size, visibleLimit)}/${filtered.size} mục"
        }
        selectionModeButton?.text = if (selectionMode) "Hủy chọn" else "Chọn nhiều"
        selectAllButton?.visibility = if (selectionMode) View.VISIBLE else View.GONE
        clearSelectionButton?.visibility = if (selectionMode) View.VISIBLE else View.GONE
        copySelectedButton?.text = if (selectedEntryIds.isEmpty()) "Sao chép" else "Sao chép (${selectedEntryIds.size})"
        updateFolderSpaceVisibility()
        listScroll?.post { listScroll?.scrollTo(0, previousY) }
    }

    private fun selectedEntriesInSelectionOrder(): List<IcbName> {
        val byId = Store.getEntries(context).associateBy { it.id }
        return selectedEntryIds.mapNotNull { byId[it] }
    }

    private fun showEntryDetails(entry: IcbName) {
        val details = buildString {
            if (entry.nickname.isNotBlank()) append("Biệt danh: ").append(entry.nickname).append("\n\n")
            append("Nội dung: ").append(entry.value)
            append("\n\nGhi chú:\n").append(if (entry.note.isBlank()) "Chưa có ghi chú." else entry.note)
        }
        showOverlayDialog(AlertDialog.Builder(context)
            .setTitle("Chi tiết nội dung")
            .setMessage(details)
            .setPositiveButton("Đóng", null)
            .setNeutralButton("Sao chép") { _, _ -> showCopyOptions(listOf(entry)) })
    }

    private fun showCopyOptions(entries: List<IcbName>) {
        if (entries.isEmpty()) {
            actionFeedback("Chưa có nội dung được chọn.")
            return
        }
        val choices = arrayOf("Sao chép tên gốc", "Sao chép biệt danh (nếu trống dùng tên gốc)")
        showOverlayDialog(AlertDialog.Builder(context)
            .setTitle(if (entries.size == 1) "Chọn nội dung sao chép" else "Sao chép ${entries.size} mục")
            .setItems(choices) { _, which ->
                val useNickname = which == 1
                if (entries.size == 1) {
                    val entry = entries.first()
                    copyName(if (useNickname && entry.nickname.isNotBlank()) entry.nickname else entry.value)
                } else {
                    showOverlayDialog(AlertDialog.Builder(context)
                        .setTitle("Định dạng danh sách")
                        .setItems(arrayOf("Chỉ nội dung", "Thêm số thứ tự")) { _, format ->
                            val lines = entries.map { entry ->
                                if (useNickname && entry.nickname.isNotBlank()) entry.nickname else entry.value
                            }
                            val output = if (format == 1) lines.mapIndexed { index, value -> "${index + 1}. $value" }
                                else lines
                            copyName(output.joinToString("\n"))
                            selectedEntryIds.clear()
                            selectionMode = false
                            refreshEntries()
                        })
                }
            })
    }

    private fun showOverlayDialog(builder: AlertDialog.Builder) {
        val dialog = builder.create()
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun closeDestinationChooser() {
        activeTextInput?.let { input ->
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(input.windowToken, 0)
            restoreNonFocusableWindow()
        }
        destinationChooser?.visibility = View.GONE
        searchTypeRowView?.visibility = View.VISIBLE
        folderSearchScroll?.visibility = if (searchQuery.isNotBlank() || searchTypeFilter == "folders") View.VISIBLE else View.GONE
        createGroupButtonView?.visibility = View.VISIBLE
        expandedDestinationButtonView?.visibility = View.VISIBLE
        categorySectionView?.visibility = View.VISIBLE
    }

    private fun showDestinationChooser() {
        val chooser = destinationChooser ?: return
        searchTypeRowView?.visibility = View.GONE
        folderSearchScroll?.visibility = View.GONE
        createGroupButtonView?.visibility = View.GONE
        expandedDestinationButtonView?.visibility = View.GONE
        categorySectionView?.visibility = View.GONE
        chooser.removeAllViews()
        chooser.visibility = View.VISIBLE
        chooser.addView(TextView(context).apply { text = "Chọn nơi lưu mặc định"; textSize = 12f; setTextColor(secondary) })
        val search = EditText(context).apply {
            hint = "Tìm thư mục..."
            textSize = 13f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextColor(primary)
            setHintTextColor(secondary)
            background = rounded(surface, dp(9))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            enableOverlayTextInput(this)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                        .hideSoftInputFromWindow(windowToken, 0)
                    restoreNonFocusableWindow()
                    true
                } else false
            }
        }
        chooser.addView(search, LinearLayout.LayoutParams(-1, dp(40)).apply { bottomMargin = dp(6) })
        val optionsContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        chooser.addView(optionsContainer, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        chooser.addView(actionText("＋ Tạo thư mục mới") { showCreateGroupDialog() }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(5) })
        var visibleLimit = 30
        fun renderOptions() {
            optionsContainer.removeAllViews()
            val query = search.text.toString().trim()
            val currentId = Store.getDefaultCaptureGroupId(context)
            val allGroups = Store.getGroups(context)
            val groupsById = allGroups.associateBy { it.id }
            val filtered = allGroups.filter { group ->
                quickFolderPath(group, groupsById).contains(query, ignoreCase = true)
            }.sortedBy { quickFolderPath(it, groupsById).lowercase(java.util.Locale.ROOT) }
            val options = mutableListOf(Triple("Danh mục · Chưa phân nhóm", Store.UNCATEGORIZED_ID, "📂")) + filtered.take(visibleLimit).map {
                val kind = if (it.parentId == null) "Danh mục" else "Thư mục"
                Triple("$kind · ${quickFolderPath(it, groupsById)}", it.id, if (it.logoUri.isNotBlank()) "▣" else it.icon)
            }
            options.forEach { (name, id, icon) ->
                val selected = id == currentId
                optionsContainer.addView(actionText((if (selected) "✓  " else "") + icon + "  " + name) {
                    if (Store.setDefaultCaptureGroupId(context, id)) {
                        val label = "Nơi lưu thu thập: " + Store.getDefaultCaptureGroupName(context)
                        destinationButtons.forEach { it.text = label }
                        closeDestinationChooser()
                        actionFeedback("Đã đặt nơi lưu thu thập: " + Store.getDefaultCaptureGroupName(context))
                    } else actionFeedback("Không thể đổi nơi lưu. Thiết lập hiện tại được giữ nguyên.")
                }, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(4) })
            }
            if (filtered.size > visibleLimit) optionsContainer.addView(actionText("Xem thêm thư mục") { visibleLimit += 30; renderOptions() }, LinearLayout.LayoutParams(-1, dp(36)))
            if (options.isEmpty()) optionsContainer.addView(TextView(context).apply { text = "Không tìm thấy thư mục."; setTextColor(secondary); textSize = 12f })
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { visibleLimit = 30; renderOptions() }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        renderOptions()
        noteInteraction()
    }

    private fun showCreateGroupDialog() {
        val input = EditText(context).apply { hint = "Tên thư mục"; textSize = 15f; setSingleLine(true) }
        val builder = AlertDialog.Builder(context).setTitle("Tạo thư mục trong Quick").setView(input)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Tạo") { _, _ ->
                val name = input.text.toString().trim()
                when {
                    name.isEmpty() -> actionFeedback("Tên thư mục không được để trống.")
                    Store.createGroup(context, name) -> {
                        selectedGroupId = null
                        searchQuery = ""
                        searchInput?.setText("")
                        selectionMode = false
                        selectedEntryIds.clear()
                        setFilter(FILTER_ALL, null)
                        if (destinationChooser?.visibility != View.VISIBLE) {
                            searchTypeFilter = "folders"
                            updateSearchTypeButtonStyles()
                        }
                        buildFilterButtons()
                        buildFolderSearchResults()
                        if (destinationChooser?.visibility == View.VISIBLE) showDestinationChooser()
                        actionFeedback("Đã tạo thư mục: $name")
                    }
                    else -> actionFeedback("Không thể tạo thư mục trùng tên hoặc không hợp lệ.")
                }
            }
        showOverlayDialog(builder)
        noteInteraction()
    }

    private fun toggleNicknameRecognition() {
        val nicknamePrefs = context.getSharedPreferences("icb_nickname_preferences", Context.MODE_PRIVATE)
        val enabled = !nicknamePrefs.getBoolean("recognize_parentheses", false)
        nicknamePrefs.edit().putBoolean("recognize_parentheses", enabled).apply()
        refreshSettingsLabels()
        actionFeedback(if (enabled) "Đã bật nhận biết biệt danh dạng ngoặc cuối." else "Đã tắt nhận biết biệt danh; nội dung ngoặc được giữ nguyên.")
        noteInteraction()
    }

    private fun refreshSettingsLabels() {
        val settings = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
        autoHideButton?.text = if (settings.getBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, false)) "Tự ẩn: Bật" else "Tự ẩn: Tắt"
        val seconds = settings.getInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, 30).coerceAtLeast(0)
        autoHideTimeButton?.text = if (seconds == 0) "Không tự ẩn" else "Sau ${seconds}s"
        duplicateButton?.text = if (settings.getBoolean(BubbleService.KEY_ALLOW_DUPLICATE_CLIPBOARD, false)) "Lưu nội dung trùng: Bật" else "Lưu nội dung trùng: Tắt"
        val recognize = context.getSharedPreferences("icb_nickname_preferences", Context.MODE_PRIVATE)
            .getBoolean("recognize_parentheses", false)
        val nicknameLabel = if (recognize) "Nhận biết biệt danh: Bật" else "Nhận biết biệt danh: Tắt"
        nicknameMenuButton?.text = nicknameLabel
        nicknameExpandedButton?.text = nicknameLabel
    }

    private var normalWindowHeight: Int = WindowManager.LayoutParams.WRAP_CONTENT

    private fun setExpanded(value: Boolean, updateWindow: Boolean = true) {
        expanded = value
        prefs.edit().putBoolean("quick_v3_expanded", value).apply()
        if (!value) restoreNonFocusableWindow()
        menuContainer?.visibility = if (value) View.GONE else View.VISIBLE
        expandedContainer?.visibility = if (value) View.VISIBLE else View.GONE
        expandButton?.text = if (value) "Thu nhỏ" else "Mở rộng"
        val lp = params
        val panel = root
        if (updateWindow && lp != null && panel != null && panel.parent != null) {
            val screenWidth = context.resources.displayMetrics.widthPixels
            val screenHeight = context.resources.displayMetrics.heightPixels
            val maxWidth = (screenWidth - dp(16)).coerceAtLeast(dp(180))
            val maxHeight = (screenHeight - dp(16)).coerceAtLeast(dp(180))
            lp.width = lp.width.coerceIn(dp(180).coerceAtMost(maxWidth), maxWidth)
            // Grow the default expanded viewport until the user manually resizes.
            if (!prefs.getBoolean("quick_v3_user_resized", false)) {
                val desiredHeight = if (value) minOf((screenHeight - dp(24)).coerceAtLeast(dp(180)), dp(520))
                    else (screenHeight * 0.50f).toInt().coerceAtMost(dp(360)).coerceAtLeast(dp(180))
                lp.height = desiredHeight.coerceIn(dp(180).coerceAtMost(maxHeight), maxHeight)
            }
            lp.height = lp.height.coerceIn(dp(180).coerceAtMost(maxHeight), maxHeight)
            normalWindowHeight = lp.height
            prefs.edit().putInt("quick_v3_window_width", lp.width)
                .putInt("quick_v3_window_height", lp.height).apply()
            lp.x = lp.x.coerceIn(0, (screenWidth - lp.width).coerceAtLeast(0))
            val maxY = (screenHeight - lp.height).coerceAtLeast(dp(8))
            lp.y = lp.y.coerceIn(dp(8), maxY)
            try { windowManager.updateViewLayout(panel, lp) } catch (_: Exception) {}
        }
        updateFolderSpaceVisibility()
        noteInteraction()
    }

    private fun enterFolderSpace(group: IcbGroup) {
        if (activeFolderSpaceId == null) {
            previousSpaceFilter = filter
            previousSpaceGroupId = selectedGroupId
            previousSpaceQuery = searchQuery
            previousSpaceSearchType = searchTypeFilter
        }
        activeFolderSpaceId = group.id
        searchTypeFilter = "all"
        searchQuery = ""
        searchInput?.setText("")
        setFilter(FILTER_GROUP, group.id)
        folderSpaceTitle?.text = group.name
        updateSearchTypeButtonStyles()
        updateFolderSpaceVisibility()
        listScroll?.post { listScroll?.scrollTo(0, 0) }
    }

    private fun exitFolderSpace(resetToAll: Boolean = false) {
        activeFolderSpaceId = null
        if (resetToAll) {
            filter = FILTER_ALL
            selectedGroupId = null
            searchQuery = ""
            searchTypeFilter = "all"
        } else {
            filter = previousSpaceFilter
            selectedGroupId = previousSpaceGroupId
            searchQuery = previousSpaceQuery
            searchTypeFilter = previousSpaceSearchType
        }
        searchInput?.setText(searchQuery)
        updateSearchTypeButtonStyles()
        buildFolderSearchResults()
        buildFilterButtons()
        updateFolderSpaceVisibility()
        setFilter(filter, selectedGroupId, preserveSearchType = true)
    }

    private fun updateFolderSpaceVisibility() {
        val inFolder = activeFolderSpaceId != null
        expandedHintView?.visibility = if (inFolder) View.GONE else View.VISIBLE
        expandedActionRowView?.visibility = if (inFolder) View.GONE else View.VISIBLE
        folderSpaceHeader?.visibility = if (inFolder) View.VISIBLE else View.GONE
        browseScrollView?.visibility = if (inFolder) View.GONE else View.VISIBLE
        expandedSettingsRow?.visibility = if (inFolder) View.GONE else View.VISIBLE
        duplicateButton?.visibility = if (inFolder) View.GONE else View.VISIBLE
        contentScrollView?.visibility = View.VISIBLE
        browseScrollView?.layoutParams = browseScrollView?.layoutParams?.let {
            (it as LinearLayout.LayoutParams).apply { height = 0; weight = 1.45f }
        }
        contentScrollView?.layoutParams = contentScrollView?.layoutParams?.let {
            (it as LinearLayout.LayoutParams).apply { height = 0; weight = if (inFolder) 1f else 0.75f }
        }
        contentSectionView?.visibility = if (inFolder || selectionMode) View.VISIBLE else View.GONE
        if (inFolder) {
            folderSpaceTitle?.text = Store.getGroups(context).firstOrNull { it.id == activeFolderSpaceId }?.name ?: "Thư mục"
        }
        expandedContainer?.requestLayout()
    }

    private fun noteInteraction() {
        panelHandler.removeCallbacks(autoHideRunnable)
        scheduleAutoHide()
    }

    private fun scheduleAutoHide() {
        panelHandler.removeCallbacks(autoHideRunnable)
        val settings = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
        if (!settings.getBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, false)) return
        val seconds = settings.getInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, 30).coerceAtLeast(0)
        if (seconds > 0) panelHandler.postDelayed(autoHideRunnable, seconds * 1000L)
    }

    private fun actionFeedback(message: String) {
        val settings = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
        val mode = settings.getString(BubbleService.KEY_FEEDBACK_MODE, BubbleService.FEEDBACK_BOTH)
            ?: BubbleService.FEEDBACK_BOTH
        if (mode == BubbleService.FEEDBACK_BOTH || mode == BubbleService.FEEDBACK_LED) {
            context.sendBroadcast(Intent(BubbleService.ACTION_LED_FEEDBACK).setPackage(context.packageName))
        }
        if (mode == BubbleService.FEEDBACK_BOTH || mode == BubbleService.FEEDBACK_TEXT) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openMainActivity() {
        dismiss()
        try {
            context.startActivity(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        } catch (_: Exception) {
            Toast.makeText(context, "Không thể mở ứng dụng chính.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyName(value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ICB", value))
        context.sendBroadcast(Intent(BubbleService.ACTION_CAPTURE_RESULT)
            .setPackage(context.packageName)
            .putExtra(BubbleService.EXTRA_CAPTURE_STATUS, BubbleService.STATUS_COPIED))
        noteInteraction()
    }

    private fun actionText(label: String, action: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(primary)
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = rounded(secondarySurface, dp(10))
            isClickable = true
            isFocusable = false
            setOnClickListener { noteInteraction(); action() }
        }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    companion object {
        private const val KEY_QUICK_PINNED_GROUPS = "quick_v3_pinned_groups"
        private const val FILTER_NONE = "none"
        private const val FILTER_ALL = "all"
        private const val FILTER_FAVORITES = "favorites"
        private const val FILTER_PINNED = "pinned"
        private const val FILTER_RECENT = "recent"
        private const val FILTER_GROUP = "group"
    }
}
