package com.example.ingameclipboardbubble

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.text.InputType
import org.json.JSONArray
import org.json.JSONObject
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
    // Unsaved checkbox edits survive refreshList() and Activity recreation.
    private var bubbleSettingsDraft: MutableMap<String, Boolean>? = null
    private val pageStack = java.util.ArrayDeque<String>()
    private var selectedIds = linkedSetOf<String>()
    private val selectedRecentIds = linkedSetOf<String>()
    private val selectedTrashIds = linkedSetOf<String>()
    private var historySelectionMode = false
    private var historyFilter = "all"
    private var selectedGroup = "all"
    private var mainVisibleLimit = 100
    private var folderVisibleLimit = 100
    private var folderListVisibleLimit = 100
    private var trashVisibleLimit = 100
    private var selectionMode = false
    private var favoriteOnly = false
    private var pinnedOnly = false
    private var requestedBubbleRunning: Boolean? = null
    private var pendingLogoGroupId: String? = null
    private var pendingJsonExport: String? = null
    private var importProgressDialog: AlertDialog? = null
    private var pendingExportEntries: List<IcbName>? = null
    private var pendingExportGroups: List<IcbGroup>? = null
    private var folderFilter = "all"
    private var folderPinnedOnly = false
    private var folderFavoriteOnly = false
    private var folderSortMode = "pinned_recent"
    private var folderSelectionMode = false
    private var folderEntrySelectionMode = false
    private val selectedFolderIds = linkedSetOf<String>()
    private var bubbleToggleButton: Button? = null
    private val serviceStateHandler = Handler(Looper.getMainLooper())
    private var serviceStateTimeout: Runnable? = null
    private val captureResultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BubbleService.ACTION_SERVICE_STATE_CHANGED -> {
                    val running = intent.getBooleanExtra(BubbleService.EXTRA_SERVICE_RUNNING, false)
                    val requested = requestedBubbleRunning
                    if (requested == running) {
                        requestedBubbleRunning = null
                        serviceStateTimeout?.let { serviceStateHandler.removeCallbacks(it) }
                        serviceStateTimeout = null
                    } else if (requested != null) {
                        // Reconcile a rapid second tap against the latest requested state.
                        requestBubbleState(requested)
                    }
                    if (::listContainer.isInitialized) refreshList()
                    if (::statusSummary.isInitialized && ::statusDetails.isInitialized) refreshStatusPanel()
                }
                BubbleService.ACTION_CAPTURE_RESULT -> {
                    val status = intent.getStringExtra(BubbleService.EXTRA_CAPTURE_STATUS)
                    if (status == BubbleService.STATUS_SAVED || status == BubbleService.STATUS_DUPLICATE) {
                        Store.consumeCaptureVisibilityChange(this@MainActivity, "main")
                        // Show the just-captured record in the main app even when the
                        // user previously had a different folder/search filter active.
                        selectedGroup = "all"
                        favoriteOnly = false
                        pinnedOnly = false
                        if (::searchBox.isInitialized) searchBox.setText("")
                    }
                    if (::listContainer.isInitialized) refreshList()
                    if (::statusSummary.isInitialized && ::statusDetails.isInitialized) refreshStatusPanel()
                }
                BubbleService.ACTION_SETTINGS_CHANGED -> {
                    if (::listContainer.isInitialized) refreshList()
                    if (::statusSummary.isInitialized && ::statusDetails.isInitialized) refreshStatusPanel()
                }
            }
        }
    }
    private var captureReceiverRegistered = false
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(value: Int) = (value * density).toInt()

    // Keep import-preview lists usable on short/landscape screens without
    // allowing the preview dialog's content to exceed the available height.
    private fun importPreviewViewportHeight(maxDp: Int = 300): Int {
        val available = resources.configuration.screenHeightDp - 300
        return dp(available.coerceIn(72, maxDp))
    }

    private fun isDarkTheme(): Boolean {
        val prefs = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        return when (prefs.getString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT)) {
            BubbleService.THEME_DARK -> true
            BubbleService.THEME_SYSTEM -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
    }

    private fun accentColor(): Int {
        val visual = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        val custom = visual.getInt(KEY_ACCENT_COLOR, 0)
        if (custom != 0) return custom
        return when (visual.getString(KEY_UI_STYLE, STYLE_HYBRID)) {
            STYLE_MINIMAL -> 0xFF536B7A.toInt()
            STYLE_PREMIUM -> 0xFF946B4D.toInt()
            STYLE_FUTURISTIC -> 0xFF00AFC2.toInt()
            else -> if (isDarkTheme()) 0xFF8AB4F8.toInt() else 0xFF356AE6.toInt()
        }
    }

    private fun readableTextColor(backgroundColor: Int): Int {
        fun luminance(color: Int): Double {
            fun channel(value: Int): Double {
                val normalized = value / 255.0
                return if (normalized <= 0.03928) normalized / 12.92 else Math.pow((normalized + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(android.graphics.Color.red(color)) +
                0.7152 * channel(android.graphics.Color.green(color)) +
                0.0722 * channel(android.graphics.Color.blue(color))
        }
        val background = luminance(backgroundColor)
        val whiteContrast = 1.05 / (background + 0.05)
        val blackContrast = (background + 0.05) / 0.05
        return if (whiteContrast >= blackContrast) android.graphics.Color.WHITE else android.graphics.Color.BLACK
    }

    private fun themeColor(lightColor: Int): Int {
        val visual = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        val style = visual.getString(KEY_UI_STYLE, STYLE_HYBRID) ?: STYLE_HYBRID
        val dark = isDarkTheme()
        val accent = accentColor()
        if (lightColor == 0xFF356AE6.toInt() || lightColor == 0xFF245B8F.toInt()) {
            return if (dark && visual.getInt(KEY_ACCENT_COLOR, 0) == 0 && style == STYLE_HYBRID) 0xFF8AB4F8.toInt() else accent
        }
        if (!dark) return when (lightColor) {
            0xFFFFFFFF.toInt() -> when (style) {
                STYLE_PREMIUM -> 0xFFFFFBF6.toInt()
                STYLE_FUTURISTIC -> 0xFFF4FAFC.toInt()
                STYLE_MINIMAL -> 0xFFFCFDFE.toInt()
                else -> lightColor
            }
            0xFFF3F6FB.toInt(), 0xFFFAFBFD.toInt(), 0xFFF0F3F8.toInt() -> when (style) {
                STYLE_PREMIUM -> 0xFFF4EDE5.toInt()
                STYLE_FUTURISTIC -> 0xFFEAF4F7.toInt()
                STYLE_MINIMAL -> 0xFFF1F4F6.toInt()
                else -> lightColor
            }
            0xFFDCE4EF.toInt(), 0xFFE4EAF2.toInt(), 0xFFE6EAF0.toInt() -> when (style) {
                STYLE_PREMIUM -> 0xFFE3D7CB.toInt()
                STYLE_FUTURISTIC -> 0xFFC8DDE3.toInt()
                STYLE_MINIMAL -> 0xFFE1E6EA.toInt()
                else -> lightColor
            }
            0xFF182235.toInt(), 0xFF202938.toInt() -> when (style) {
                STYLE_PREMIUM -> 0xFF342A24.toInt()
                STYLE_FUTURISTIC -> 0xFF102A38.toInt()
                else -> lightColor
            }
            else -> lightColor
        }
        when (style) {
            STYLE_PREMIUM -> when (lightColor) {
                0xFFFFFFFF.toInt() -> return 0xFF211B18.toInt()
                0xFFF3F6FB.toInt(), 0xFFFAFBFD.toInt(), 0xFFF0F3F8.toInt() -> return 0xFF302722.toInt()
                0xFFDCE4EF.toInt(), 0xFFE4EAF2.toInt(), 0xFFE6EAF0.toInt() -> return 0xFF514239.toInt()
                0xFF182235.toInt(), 0xFF202938.toInt() -> return 0xFFF5EDE5.toInt()
            }
            STYLE_FUTURISTIC -> when (lightColor) {
                0xFFFFFFFF.toInt() -> return 0xFF071722.toInt()
                0xFFF3F6FB.toInt(), 0xFFFAFBFD.toInt(), 0xFFF0F3F8.toInt() -> return 0xFF102A39.toInt()
                0xFFDCE4EF.toInt(), 0xFFE4EAF2.toInt(), 0xFFE6EAF0.toInt() -> return 0xFF244656.toInt()
                0xFF182235.toInt(), 0xFF202938.toInt() -> return 0xFFE4F7FA.toInt()
            }
            STYLE_MINIMAL -> when (lightColor) {
                0xFFFFFFFF.toInt() -> return 0xFF171C20.toInt()
                0xFFF3F6FB.toInt(), 0xFFFAFBFD.toInt(), 0xFFF0F3F8.toInt() -> return 0xFF242B31.toInt()
                0xFFDCE4EF.toInt(), 0xFFE4EAF2.toInt(), 0xFFE6EAF0.toInt() -> return 0xFF3A444D.toInt()
                0xFF182235.toInt(), 0xFF202938.toInt() -> return 0xFFF0F3F5.toInt()
            }
        }
        return when (lightColor) {
            0xFFFFFFFF.toInt() -> 0xFF111923.toInt()
            0xFF000000.toInt() -> 0xFFF2F4F7.toInt()
            0xFF202938.toInt() -> 0xFFE7EDF5.toInt()
            0xFF7657D6.toInt() -> 0xFFB8A5FF.toInt()
            0xFF168C8C.toInt() -> 0xFF55C6C6.toInt()
            0xFF356AE6.toInt() -> 0xFF8AB4F8.toInt()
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
        if (isDarkTheme()) setTheme(R.style.AppThemeDark) else setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)
        savedInstanceState?.let { state ->
            activePage = state.getString(STATE_ACTIVE_PAGE, PAGE_DASHBOARD) ?: PAGE_DASHBOARD
            state.getStringArrayList(STATE_PAGE_STACK)?.forEach { pageStack.addLast(it) }
            selectedGroup = state.getString(STATE_SELECTED_GROUP, "all") ?: "all"
            favoriteOnly = state.getBoolean(STATE_FAVORITE_ONLY, false)
            statusExpanded = state.getBoolean(STATE_STATUS_EXPANDED, false)
            historyFilter = state.getString(STATE_HISTORY_FILTER, "all") ?: "all"
            state.getString(STATE_BUBBLE_SETTINGS_DRAFT, null)?.let { encoded ->
                try {
                    val json = JSONObject(encoded)
                    bubbleSettingsDraft = mutableMapOf<String, Boolean>().apply {
                        json.keys().forEach { key -> put(key, json.optBoolean(key)) }
                    }
                } catch (_: Exception) { bubbleSettingsDraft = null }
            }
        }
        buildScreen()
        searchBox.visibility = if (activePage == PAGE_LIST || activePage == PAGE_GUIDE || activePage == PAGE_HISTORY || (activePage == PAGE_GROUPS && currentFolderParentId != null)) View.VISIBLE else View.GONE
        searchBox.setText(savedInstanceState?.getString(STATE_SEARCH_TEXT, "") ?: "")
        backButton.isEnabled = activePage != PAGE_DASHBOARD
        backButton.alpha = if (backButton.isEnabled) 1f else 0.45f
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                OnBackInvokedCallback { handleBack() }
            )
        }
        refreshList()
        val restoredScrollY = savedInstanceState?.getInt(STATE_LIST_SCROLL, 0) ?: 0
        if (restoredScrollY > 0) root.post { listScroll.scrollTo(0, restoredScrollY) }
        root.post {
            showFirstRunGuide()
            when {
                intent.getBooleanExtra(EXTRA_CHOOSE_CAPTURE_GROUP, false) -> {
                    intent.removeExtra(EXTRA_CHOOSE_CAPTURE_GROUP)
                    showCaptureDestinationChooser()
                }
                intent.getBooleanExtra(BubbleService.EXTRA_OPEN_QUICK_PANEL, false) -> showQuickActionsDialog()
                intent.getBooleanExtra(BubbleService.EXTRA_OPEN_MANAGER_LIST, false) -> showPage(PAGE_LIST)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_ACTIVE_PAGE, activePage)
        outState.putStringArrayList(STATE_PAGE_STACK, ArrayList(pageStack))
        outState.putString(STATE_SELECTED_GROUP, selectedGroup)
        outState.putBoolean(STATE_FAVORITE_ONLY, favoriteOnly)
        outState.putBoolean(STATE_STATUS_EXPANDED, statusExpanded)
        outState.putString(STATE_HISTORY_FILTER, historyFilter)
        if (::searchBox.isInitialized) outState.putString(STATE_SEARCH_TEXT, searchBox.text.toString())
        if (::listScroll.isInitialized) outState.putInt(STATE_LIST_SCROLL, listScroll.scrollY)
        bubbleSettingsDraft?.let { draft ->
            outState.putString(STATE_BUBBLE_SETTINGS_DRAFT, JSONObject().apply {
                draft.forEach { (key, value) -> put(key, value) }
            }.toString())
        }
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent == null) return
        setIntent(intent)
        when {
            intent.getBooleanExtra(EXTRA_CHOOSE_CAPTURE_GROUP, false) -> {
                intent.removeExtra(EXTRA_CHOOSE_CAPTURE_GROUP)
                root.post { showCaptureDestinationChooser() }
            }
            intent.getBooleanExtra(BubbleService.EXTRA_OPEN_QUICK_PANEL, false) -> root.post { showQuickActionsDialog() }
            intent.getBooleanExtra(BubbleService.EXTRA_OPEN_MANAGER_LIST, false) -> root.post { showPage(PAGE_LIST) }
        }
    }


    override fun onStart() {
        super.onStart()
        if (!captureReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(BubbleService.ACTION_CAPTURE_RESULT)
                addAction(BubbleService.ACTION_SETTINGS_CHANGED)
                addAction(BubbleService.ACTION_SERVICE_STATE_CHANGED)
            }
            ContextCompat.registerReceiver(
                this, captureResultReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
            )
            captureReceiverRegistered = true
        }
    }

    override fun onStop() {
        if (captureReceiverRegistered) {
            try { unregisterReceiver(captureResultReceiver) } catch (_: Exception) {}
            captureReceiverRegistered = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        dismissImportProgress()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // ClipboardCaptureActivity may stop this Activity and its receiver. Recover
        // missed successful captures from the durable Store revision on return.
        if (Store.consumeCaptureVisibilityChange(this, "main")) {
            selectedGroup = "all"
            favoriteOnly = false
            pinnedOnly = false
            if (::searchBox.isInitialized) searchBox.setText("")
        }
        refreshList()
        if (::statusSummary.isInitialized && ::statusDetails.isInitialized) refreshStatusPanel()
    }

    private fun buildScreen() {
        val dark = isDarkTheme()
        window.statusBarColor = themeColor(0xFFFFFFFF.toInt())
        window.navigationBarColor = themeColor(0xFFFFFFFF.toInt())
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
            text = "Clipboard Bubble"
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
            text = "Chạm 1 lần: lưu clipboard • Chạm 2 lần: tác vụ nhanh • Giữ yên: mở quản lý • Giữ + kéo: di chuyển"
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
            hint = "Tìm nội dung hoặc ghi chú..."
            setSingleLine(true)
            addTextChangedListener(SimpleTextWatcher {
                clearSearchButton.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
                if (activePage == PAGE_LIST) mainVisibleLimit = 100
                if (activePage == PAGE_GROUPS && currentFolderParentId != null) folderVisibleLimit = 100
                if (activePage == PAGE_LIST || activePage == PAGE_GUIDE || activePage == PAGE_HISTORY || (activePage == PAGE_GROUPS && currentFolderParentId != null)) refreshList()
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

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(10))
            clipChildren = false
            clipToPadding = false
        }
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

    private fun discardSettingsDraftIfLeaving(destination: String) {
        if (activePage == PAGE_SETTINGS && destination != PAGE_SETTINGS) bubbleSettingsDraft = null
    }

    private fun shouldAnimate(): Boolean {
        val prefs = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        if (prefs.getString(KEY_MOTION_LEVEL, MOTION_LIGHT) == MOTION_OFF) return false
        return android.animation.ValueAnimator.areAnimatorsEnabled()
    }

    private fun animatePageTransition() {
        if (!shouldAnimate() || !::listContainer.isInitialized) return
        listContainer.alpha = 0.92f
        val duration = if (getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
            .getString(KEY_MOTION_LEVEL, MOTION_LIGHT) == MOTION_FULL) 190L else 120L
        listContainer.animate().alpha(1f).setDuration(duration).start()
    }

    private fun addIllustrationCard(icon: String, title: String, message: String) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(themeColor(0xFFF3F6FB.toInt()))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), themeColor(0xFFDCE4EF.toInt()))
            }
        }
        card.addView(TextView(this).apply { text = icon; textSize = 28f; gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT))
        val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(TextView(this).apply { text = title; textSize = 14f; setTextColor(themeColor(0xFF182235.toInt())) })
        copy.addView(TextView(this).apply { text = message; textSize = 12f; setTextColor(themeColor(0xFF667085.toInt())) })
        card.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        listContainer.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
    }

    private fun addLedLegend() {
        addIllustrationCard("💡", "Đèn LED báo trạng thái", "Quan sát màu đèn ở góc bong bóng để nhận biết kết quả thao tác.")
        val rows = listOf(
            Triple(0xFF22C55E.toInt(), "Xanh lá", "Đã lưu thành công"),
            Triple(0xFFF4B740.toInt(), "Vàng / hổ phách", "Nội dung đã tồn tại"),
            Triple(0xFFEF4444.toInt(), "Đỏ", "Lỗi lưu"),
            Triple(0xFF3B82F6.toInt(), "Xanh dương sáng", "Clipboard không thể truy cập / chưa xác nhận"),
            Triple(0xFF245B8F.toInt(), "Xanh dương đậm", "Chờ / nhàn; clipboard rỗng cũng dùng màu này")
        )
        rows.forEach { (color, label, description) ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(5), dp(8), dp(5)) }
            row.addView(View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(color) }
            }, LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(10) })
            row.addView(TextView(this).apply {
                text = "$label  •  $description"; textSize = 12f; setTextColor(themeColor(0xFF182235.toInt()))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            listContainer.addView(row)
        }
        addIllustrationCard("ℹ️", "Lưu ý", "Màu xanh dương đậm cũng là màu chờ. Muốn phân biệt clipboard rỗng, hãy bật phản hồi chữ hoặc xem Lịch sử.")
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
        setPadding(dp(8), dp(6), dp(8), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(7) }
        backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor())
        setTextColor(readableTextColor(accentColor()))
        val style = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE).getString(KEY_UI_STYLE, STYLE_HYBRID)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(accentColor())
            cornerRadius = dp(when (style) { STYLE_MINIMAL -> 8; STYLE_PREMIUM -> 20; STYLE_FUTURISTIC -> 12; else -> 14 }).toFloat()
        }
        setOnClickListener {
            if (shouldAnimate()) animate().scaleX(0.985f).scaleY(0.985f).setDuration(65).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(90).start()
            }.start()
            action()
        }
    }

    private fun showPage(page: String) {
        if (page == activePage) {
            if (page == PAGE_GROUPS && currentFolderParentId != null) {
                currentFolderParentId = null
                folderPinnedOnly = false
                folderFavoriteOnly = false
                folderEntrySelectionMode = false
                selectedIds.clear()
                searchBox.text?.clear()
                refreshList()
            }
            return
        }
        discardSettingsDraftIfLeaving(page)
        if (page != PAGE_GROUPS) {
            // A folder is a transient sub-view, not the default destination of a later visit.
            currentFolderParentId = null
            folderPinnedOnly = false
            folderFavoriteOnly = false
            folderEntrySelectionMode = false
        }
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
        animatePageTransition()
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
        if (activePage == PAGE_GROUPS && currentFolderParentId != null) {
            currentFolderParentId = null
            folderEntrySelectionMode = false
            selectedIds.clear()
            searchBox.text?.clear()
            refreshList()
            return
        }
        if (!pageStack.isEmpty()) {
            val destination = pageStack.peekLast() ?: PAGE_DASHBOARD
            discardSettingsDraftIfLeaving(destination)
            activePage = pageStack.removeLast()
            backButton.isEnabled = activePage != PAGE_DASHBOARD
            backButton.alpha = if (backButton.isEnabled) 1f else 0.45f
            searchBox.visibility = if (activePage == PAGE_LIST || activePage == PAGE_GUIDE || activePage == PAGE_HISTORY) View.VISIBLE else View.GONE
            refreshList()
            animatePageTransition()
            return
        }
        if (activePage != PAGE_DASHBOARD) {
            discardSettingsDraftIfLeaving(PAGE_DASHBOARD)
            activePage = PAGE_DASHBOARD
            backButton.isEnabled = false
            backButton.alpha = 0.45f
            searchBox.visibility = View.GONE
            refreshList()
            animatePageTransition()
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
            minimumHeight = dp(96)
            maxLines = 2
            setOnClickListener { action() }
        }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(stat("Tổng nội dung", entries.size) { selectedGroup = "all"; favoriteOnly = false; showPage(PAGE_LIST) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row1.addView(stat("Thư mục", groups.size) { showPage(PAGE_GROUPS) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        listContainer.addView(row1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(stat("Yêu thích", entries.count { it.favorite }) {
            selectedGroup = "all"; favoriteOnly = true; showPage(PAGE_LIST)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row2.addView(stat("Thùng rác", trash.size) { showPage(PAGE_TRASH) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        listContainer.addView(row2, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        val primaryDestinations = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        primaryDestinations.addView(actionButton("☷ Nội dung đã lưu") {
            selectedGroup = "all"; favoriteOnly = false; showPage(PAGE_LIST)
        }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(6) })
        primaryDestinations.addView(actionButton("▦ Thư mục của tôi") { showPage(PAGE_GROUPS) },
            LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginStart = dp(6) })
        listContainer.addView(primaryDestinations, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        listContainer.addView(actionButton("👁 Tùy chỉnh nội dung hiển thị ở sảnh chính") {
            showEntryVisibilityDialog("lobby", "Hiển thị nội dung ở sảnh chính", entries)
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(8) })

        val dashboardActionConfig = readActionConfig("lobby")
        val dashboardActions = listOf<Pair<String, () -> Unit>>(
            "Chọn nhiều" to {
                selectedGroup = "all"; favoriteOnly = false; pinnedOnly = false
                showPage(PAGE_LIST); selectionMode = true; refreshList()
            },
            "Yêu thích" to {
                selectedGroup = "all"; favoriteOnly = true; pinnedOnly = false; showPage(PAGE_LIST)
            },
            "Sắp xếp" to { selectedGroup = "all"; showPage(PAGE_LIST); showSortOptions() },
            "Ghim" to {
                selectedGroup = "all"; favoriteOnly = false; pinnedOnly = true; showPage(PAGE_LIST)
            },
            "Tìm nội dung" to {
                selectedGroup = "all"; favoriteOnly = false; pinnedOnly = false
                showPage(PAGE_LIST); searchBox.requestFocus()
            },
            "Sao lưu" to { showPage(PAGE_BACKUP) },
            "Cài đặt" to { showPage(PAGE_SETTINGS) }
        )
        val quickActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dashboardActionConfig.second.chunked(2).forEach { chunk ->
            val actionRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            chunk.forEachIndexed { position, actionIndex ->
                val action = dashboardActions[actionIndex]
                actionRow.addView(actionButton(action.first, action.second),
                    LinearLayout.LayoutParams(0, dp(50), 1f).apply {
                        if (position == 0) marginEnd = dp(6) else marginStart = dp(6)
                    })
            }
            if (chunk.size == 1) actionRow.addView(View(this), LinearLayout.LayoutParams(0, dp(50), 1f))
            quickActions.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        listContainer.addView(quickActions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
        listContainer.addView(actionButton("⚙ Tùy chỉnh thao tác ở sảnh chính") {
            customizeQuickActions("lobby", "sảnh chính")
        }, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(10) })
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
                text = "NỘI DUNG VỪA LƯU • Chạm để sao chép"
                textSize = 11f
                setTextColor(themeColor(0xFF667085.toInt()))
                setPadding(0, dp(8), 0, dp(5))
            })
            latestNames.forEach { item ->
                listContainer.addView(actionButton(item.value) {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ICB", item.value))
                    toast("Đã sao chép nội dung.")
                })
            }
        }
        recent.take(5).forEachIndexed { recentIndex, item ->
            val label = when (item.result) {
                "saved" -> "Đã lưu nội dung"
                "duplicate" -> "Nội dung đã tồn tại"
                "failed" -> "Lưu nội dung thất bại"
                "moved" -> "Đã chuyển thư mục"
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
                text = String.format("%02d", recentIndex + 1)
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
            }, LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT))
            card.addView(TextView(this).apply {
                text = "●"
                textSize = 17f
                setTextColor(color)
                setShadowLayer(dp(4).toFloat(), 0f, 0f, color)
            }, LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.WRAP_CONTENT))
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = item.value.ifBlank { "Không có nội dung văn bản" }
                    textSize = 14f
                    setTextColor(themeColor(0xFF182235.toInt()))
                })
                addView(TextView(this@MainActivity).apply {
                    text = "$label • ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.time))}"
                    textSize = 11f
                    setTextColor(themeColor(0xFF667085.toInt()))
                })
                if (item.detail.isNotBlank()) addView(TextView(this@MainActivity).apply {
                    text = item.detail
                    textSize = 11f
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(if (item.result == "failed") themeColor(0xFFEF4444.toInt()) else themeColor(0xFF667085.toInt()))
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
        if (::searchBox.isInitialized) {
            val showFolderSearch = activePage == PAGE_GROUPS && currentFolderParentId != null
            searchBox.visibility = if (activePage == PAGE_LIST || activePage == PAGE_GUIDE ||
                activePage == PAGE_HISTORY || showFolderSearch) View.VISIBLE else View.GONE
            searchBox.hint = if (showFolderSearch) "Tìm trong thư mục này..." else "Tìm nội dung hoặc ghi chú..."
        }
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
        val all = Store.getEntries(this).sortedByDescending { it.pinned }
        val query = searchBox.text.toString()
        val groups = Store.getGroups(this)
        val hiddenInLobby = hiddenEntryIds("lobby")
        val filtered = all.filter { entry ->
            entry.id !in hiddenInLobby &&
                (selectedGroup == "all" || entry.groupId == selectedGroup) &&
                (!favoriteOnly || entry.favorite) &&
                (!pinnedOnly || entry.pinned) &&
                (query.isEmpty() || entry.value.contains(query, ignoreCase = true) ||
                    entry.note.contains(query, ignoreCase = true) || entry.nickname.contains(query, ignoreCase = true))
        }
        val visibleEntries = filtered.take(mainVisibleLimit)
        listContainer.addView(TextView(this).apply {
            text = "Đã lưu: " + all.size + " nội dung • Đang hiển thị: " + visibleEntries.size + "/" + filtered.size
            textSize = 13f
            setPadding(0, dp(6), 0, dp(6))
        })
        val addAndNicknameRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addAndNicknameRow.addView(actionButton("＋ Thêm nhiều nội dung") { promptBulkAdd() },
            LinearLayout.LayoutParams(0, -2, 1.25f).apply { marginEnd = dp(5) })
        val nicknameMode = getSharedPreferences("icb_nickname_preferences", MODE_PRIVATE).getBoolean("recognize_parentheses", false)
        addAndNicknameRow.addView(actionButton(if (nicknameMode) "Biệt danh: Bật" else "Biệt danh: Tắt") {
            val next = !getSharedPreferences("icb_nickname_preferences", MODE_PRIVATE).getBoolean("recognize_parentheses", false)
            getSharedPreferences("icb_nickname_preferences", MODE_PRIVATE).edit().putBoolean("recognize_parentheses", next).apply()
            refreshList()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(5) })
        listContainer.addView(addAndNicknameRow, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4)
            bottomMargin = dp(6)
        })
        listContainer.addView(actionButton("👁 Tùy chỉnh mục hiển thị ở sảnh chính") {
            showEntryVisibilityDialog("lobby", "Hiển thị nội dung ở sảnh chính", all)
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(6) })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filterRow.addView(actionButton(
            when (selectedGroup) {
                "all" -> "Tất cả nội dung"
                Store.UNCATEGORIZED_ID -> "Chưa phân nhóm"
                else -> groups.firstOrNull { it.id == selectedGroup }?.let { (if (it.logoUri.isNotBlank()) "▣" else it.icon) + " " + it.name } ?: "Chọn thư mục"
            }
        ) {
            val labels = mutableListOf("Tất cả nội dung", "Chưa phân nhóm")
            labels.addAll(groups.map { (if (it.logoUri.isNotBlank()) "▣" else it.icon) + " " + it.name })
            val ids = mutableListOf("all", Store.UNCATEGORIZED_ID)
            ids.addAll(groups.map { it.id })
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Lọc nội dung theo thư mục")
                .setItems(labels.toTypedArray()) { _, which ->
                    selectedGroup = ids[which]; mainVisibleLimit = 100; refreshList()
                }.show()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
            topMargin = dp(3)
            bottomMargin = dp(5)
        })
        controls.addView(filterRow)
        val actionScope = "lobby"
        val quickConfig = readActionConfig(actionScope)
        val quickOrder = quickConfig.second
        val quickActions = listOf< Pair<String, () -> Unit> >(
            (if (selectionMode) "Thoát chọn" else "Chọn nhiều") to {
                selectionMode = !selectionMode
                if (!selectionMode) selectedIds.clear()
                refreshList()
            },
            (if (favoriteOnly) "Bỏ lọc yêu thích" else "Lọc yêu thích") to { favoriteOnly = !favoriteOnly; mainVisibleLimit = 100; refreshList() },
            "Sắp xếp" to { showSortOptions() },
            (if (pinnedOnly) "Bỏ lọc ghim" else "Lọc ghim") to { pinnedOnly = !pinnedOnly; mainVisibleLimit = 100; refreshList() },
            "Tìm nội dung" to { searchBox.requestFocus() },
            "Sao lưu" to { showPage(PAGE_BACKUP) },
            "Cài đặt" to { showPage(PAGE_SETTINGS) }
        )
        val quickRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        quickOrder.chunked(2).forEach { chunk ->
            val actionRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            chunk.forEachIndexed { position, index ->
                quickActions.getOrNull(index)?.let { action ->
                    actionRow.addView(actionButton(action.first, action.second),
                        LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                            if (position == 0) marginEnd = dp(4) else marginStart = dp(4)
                            topMargin = dp(4)
                            bottomMargin = dp(4)
                        })
                }
            }
            if (chunk.size == 1) actionRow.addView(View(this), LinearLayout.LayoutParams(0, dp(48), 1f))
            quickRows.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(2) })
        }
        if (favoriteOnly || pinnedOnly) {
            quickRows.addView(actionButton("Bỏ lọc ghim / yêu thích") {
                favoriteOnly = false
                pinnedOnly = false
                mainVisibleLimit = 100
                refreshList()
            }, LinearLayout.LayoutParams(-1, dp(42)).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            })
        }
        if (quickOrder.isEmpty() && !favoriteOnly && !pinnedOnly) quickRows.visibility = View.GONE
        val customizeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        customizeRow.addView(actionButton("⚙ Tùy chỉnh thao tác") { customizeQuickActions(actionScope, "sảnh chính") },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            })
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
                selectionBar.addView(actionButton("Thao tác • ${selectedIds.size} mục") { showSelectedActions() },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
            }
            selectionActionContainer.addView(selectionBar)
            selectionActionContainer.visibility = View.VISIBLE
        }

        if (filtered.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = if (all.isEmpty()) "Chưa có nội dung nào. Hãy sao chép nội dung đầu tiên để bắt đầu."
                else "Không tìm thấy nội dung phù hợp."
                setPadding(0, dp(12), 0, dp(12))
            })
        }
        visibleEntries.forEachIndexed { visibleIndex, entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            if (selectionMode) {
                row.addView(CheckBox(this).apply { setTextColor(themeColor(0xFF182235.toInt())); buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()));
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
            row.addView(TextView(this).apply {
                text = String.format("%03d", visibleIndex + 1)
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
            }, LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT))
            val entryTextColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), dp(7), dp(4), dp(7))
            }
            entryTextColumn.addView(TextView(this).apply {
                text = (if (entry.pinned) "📌 " else "") + entry.value + "\n" + groupName + if (entry.nickname.isBlank()) "" else "\nBiệt danh: " + entry.nickname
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
                text = "${entry.value.codePointCount(0, entry.value.length)}\nký tự"
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
                minWidth = dp(42)
            })
            row.addView(compactEntryToggle(if (entry.pinned) "📌" else "⚐", entry.pinned, "Ghim") {
                if (Store.togglePinned(this@MainActivity, entry.id)) {
                    toast(if (entry.pinned) "Đã bỏ ghim." else "Đã ghim nội dung.")
                    refreshList()
                }
            }.apply {
                isEnabled = !selectionMode
                alpha = if (selectionMode) 0.4f else 1f
            })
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
            if (visibleIndex < visibleEntries.lastIndex) listContainer.addView(View(this).apply {
                setBackgroundColor(themeColor(0xFFE6EAF0.toInt()))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            })
        }
        if (filtered.size > visibleEntries.size) {
            listContainer.addView(actionButton("Tải thêm • ${visibleEntries.size}/${filtered.size}") {
                mainVisibleLimit = (mainVisibleLimit + 100).coerceAtMost(filtered.size)
                refreshList()
            })
        }
    }




    private fun showQuickActionsDialog() {
        val actions = arrayOf("Tìm nội dung", "Nội dung yêu thích", "Thư mục của tôi", "Lịch sử hoạt động", "Sao lưu dữ liệu", "Cài đặt")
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
            "Nội dung đã lưu",
            "Thư mục của tôi",
            "Lịch sử hoạt động",
            "Thùng rác",
            "Hoàn tác",
            "Làm lại",
            "Nhập / Xuất dữ liệu",
            "Cài đặt bong bóng & nơi lưu",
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
        addStatusIndicator("Quyền thông báo của ICB",
            if (Build.VERSION.SDK_INT < 33) "Không yêu cầu trên phiên bản Android này"
            else if (notificationGranted) "Đã cấp quyền" else "Chưa cấp quyền (không bắt buộc để đọc clipboard)",
            if (notificationGranted) themeColor(0xFF22C55E.toInt()) else themeColor(0xFFF4B740.toInt()))
        addStatusIndicator("Thông báo bảo mật khi truy cập clipboard",
            "Do Android / nhà sản xuất quản lý; ICB không thể xác minh trạng thái bằng API chung.",
            themeColor(0xFFF4B740.toInt()))
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(actionButton(if (overlayGranted) "Quản lý quyền nổi" else "Cấp quyền nổi") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, weightParams())
        val toggleLabel = when (requestedBubbleRunning) {
            true -> "Đang bật… (chạm để hủy)"
            false -> "Đang tắt… (chạm để bật lại)"
            null -> if (running) "Tắt ICB" else "Bật ICB"
        }
        val toggleButton = actionButton(toggleLabel) {
            val current = requestedBubbleRunning ?: isBubbleRunning()
            requestBubbleState(!current)
        }
        bubbleToggleButton = toggleButton
        actions.addView(toggleButton, weightParams())
        statusDetails.addView(actions)
        if (Build.VERSION.SDK_INT >= 33) {
            statusDetails.addView(actionButton("Quản lý quyền thông báo của ICB") {
                openNotificationSettings()
            })
        }
        statusDetails.addView(actionButton("Cài đặt quyền riêng tư Android (clipboard)") {
            showClipboardPrivacySettingsInfo()
        })
    }

    private fun showFirstRunGuide() {
        val prefs = getSharedPreferences("icb_guide_preferences", MODE_PRIVATE)
        if (prefs.getBoolean("first_run_seen", false)) return
        prefs.edit().putBoolean("first_run_seen", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Chào mừng đến với ICB")
            .setMessage("Bắt đầu rất đơn giản:\n1. Bật bong bóng và cấp quyền hiển thị nổi.\n2. Sao chép bất kỳ nội dung nào trên điện thoại.\n3. Chạm ICB 1 lần để thử lưu clipboard; nếu clipboard thực sự trống, ICB báo đèn chờ; nếu Android chặn truy cập, ICB báo không thể truy cập.\n4. Chạm nhanh 2 lần để mở bảng tác vụ; nhấn giữ đứng yên để mở danh sách quản lý; giữ và kéo để di chuyển bong bóng.")
            .setNegativeButton("Để sau", null)
            .setPositiveButton("Xem hướng dẫn") { _, _ -> showPage(PAGE_GUIDE) }
            .show()
    }

    private fun compactEntryToggle(label: String, enabled: Boolean, description: String, action: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 17f
            gravity = Gravity.CENTER
            contentDescription = if (enabled) "Tắt $description" else "Bật $description"
            minWidth = dp(38)
            minHeight = dp(38)
            setTextColor(if (enabled) accentColor() else themeColor(0xFF667085.toInt()))
            setPadding(dp(3), dp(3), dp(3), dp(3))
            setOnClickListener { action() }
        }
    private fun showEntryActions(entry: IcbName) {
        val options = arrayOf("Sao chép nội dung", "Sao chép nội dung + biệt danh", "Chuyển thư mục",
            "Thêm / sửa ghi chú", if (entry.favorite) "Bỏ yêu thích" else "Đánh dấu yêu thích",
            if (entry.pinned) "Bỏ ghim" else "Ghim lên đầu", "Sửa biệt danh",
            "Chọn để thao tác hàng loạt", "Chuyển vào thùng rác")
        AlertDialog.Builder(this).setTitle(entry.value).setItems(options) { _, which ->
            when (which) {
                0 -> copyText(entry.value, "Đã sao chép nội dung.")
                1 -> copyText(if (entry.nickname.isBlank()) entry.value else "${entry.value} (${entry.nickname})", "Đã sao chép tên và biệt danh.")
                2 -> {
                    val groups = Store.getGroups(this)
                    val labels = listOf("Chưa phân nhóm") + groups.map { it.name }
                    AlertDialog.Builder(this).setTitle("Chọn thư mục nhận").setItems(labels.toTypedArray()) { _, index ->
                        Store.moveNames(this, setOf(entry.id), if (index == 0) Store.UNCATEGORIZED_ID else groups[index - 1].id)
                        refreshList()
                    }.show()
                }
                3 -> promptNote(entry.id, entry.note)
                4 -> { Store.toggleFavorite(this, entry.id); refreshList() }
                5 -> { Store.togglePinned(this, entry.id); refreshList() }
                6 -> promptNickname(entry.id, entry.nickname)
                7 -> { selectionMode = true; selectedIds.add(entry.id); refreshList() }
                8 -> AlertDialog.Builder(this).setMessage("Chuyển nội dung này vào thùng rác?")
                    .setNegativeButton("Hủy", null).setPositiveButton("Xóa") { _, _ ->
                        Store.deleteNames(this, setOf(entry.id)); refreshList()
                    }.show()
            }
        }.show()
    }

    private fun copyText(value: String, message: String) {
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
            .setPrimaryClip(android.content.ClipData.newPlainText("ICB", value))
        toast(message)
    }

    private fun promptNickname(id: String, current: String) {
        val input = EditText(this).apply { setText(current); hint = "Biệt danh"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("Biệt danh riêng")
            .setMessage("Biệt danh không làm thay đổi nội dung gốc.")
            .setView(input).setNegativeButton("Hủy", null)
            .setNeutralButton("Xóa biệt danh") { _, _ -> Store.updateNickname(this, id, ""); refreshList() }
            .setPositiveButton("Lưu") { _, _ ->
                val ok = Store.updateNickname(this, id, input.text.toString())
                toast(if (ok) "Đã cập nhật biệt danh." else "Không thể cập nhật biệt danh.")
                refreshList()
            }.show()
    }

    private fun showSelectedActions() {
        val selected = Store.getEntries(this).filter { it.id in selectedIds }
        if (selected.isEmpty()) { toast("Chưa chọn nội dung."); return }
        val allFavorite = selected.all { it.favorite }
        val allPinned = selected.all { it.pinned }
        val options = arrayOf("Chuyển thư mục", "Sao chép",
            if (allFavorite) "Bỏ yêu thích" else "Thêm yêu thích",
            if (allPinned) "Bỏ ghim" else "Ghim lên đầu",
            "Xuất nội dung đã chọn", "Xóa nội dung đã chọn", "Bỏ chọn")
        AlertDialog.Builder(this).setTitle("${selected.size} mục đã chọn").setItems(options) { _, which ->
            when (which) {
                0 -> moveSelected()
                1 -> copySelected()
                2 -> { Store.setFavorites(this, selectedIds, !allFavorite); selectedIds.clear(); selectionMode = false; folderEntrySelectionMode = false; folderSelectionMode = false; refreshList() }
                3 -> { Store.setPinned(this, selectedIds, !allPinned); selectedIds.clear(); selectionMode = false; folderEntrySelectionMode = false; folderSelectionMode = false; refreshList() }
                4 -> chooseExportFormat(selected, emptyList(), "ICB-selected")
                5 -> AlertDialog.Builder(this).setMessage("Chuyển ${selected.size} mục vào thùng rác?")
                    .setNegativeButton("Hủy", null).setPositiveButton("Xóa") { _, _ ->
                        Store.deleteNames(this, selectedIds); selectedIds.clear(); selectionMode = false; folderEntrySelectionMode = false; folderSelectionMode = false; refreshList()
                    }.show()
                6 -> { selectedIds.clear(); selectionMode = false; folderSelectionMode = false; folderEntrySelectionMode = false; refreshList() }
            }
        }.show()
    }

    private fun chooseExportFormat(entries: List<IcbName>, groups: List<IcbGroup>, filename: String) {
        val choices = arrayOf("JSON • dữ liệu đầy đủ", "TXT • danh sách văn bản", "Excel • bảng tính")
        AlertDialog.Builder(this).setTitle("Chọn định dạng xuất").setItems(choices) { _, which ->
            val neededIds = entries.map { it.groupId }.filter { it != Store.UNCATEGORIZED_ID }.toSet()
            val effectiveGroups = if (groups.isNotEmpty()) groups else Store.getGroups(this).filter { it.id in neededIds }
            pendingExportEntries = entries.toList()
            pendingExportGroups = effectiveGroups
            when (which) {
                0 -> {
                    val jsonGroupIds = if (groups.isNotEmpty()) groups.map { it.id }.toSet() else emptySet()
                    pendingJsonExport = Store.exportSelectedJson(this, jsonGroupIds, entries.map { it.id }.toSet())
                    launchExport("application/json", "$filename.json", REQUEST_EXPORT)
                }
                1 -> launchExport("text/plain", "$filename.txt", REQUEST_EXPORT_TXT)
                2 -> launchExport("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "$filename.xlsx", REQUEST_EXPORT_XLSX)
            }
        }.show()
    }

    private fun renderGuide() {
        val lessons = listOf(
            Pair("01 • Làm quen với bóng ICB", "CHẠM MỘT LẦN: ICB lưu nội dung clipboard hiện tại (văn bản, số điện thoại, địa chỉ, liên kết, mã hoặc thông tin khác). Clipboard trống thì chỉ báo đèn.\nCHẠM HAI LẦN: mở bảng tác vụ nhanh.\nNHẤN GIỮ ĐỨNG YÊN: mở ứng dụng chính và danh sách quản lý. NHẤN GIỮ + KÉO: di chuyển bong bóng; thao tác kéo bắt đầu ngay khi vượt ngưỡng cảm ứng."),
            Pair("02 • Lưu nội dung từ mọi ứng dụng", "1. Mở bất kỳ ứng dụng nào có nội dung cần lưu.\n2. Sao chép văn bản, số điện thoại, địa chỉ, mã, đường dẫn hoặc thông tin khác.\n3. Chạm bóng ICB một lần.\n4. Quan sát phản hồi trạng thái.\n5. Mở ICB để xem nội dung vừa lưu và nơi lưu đã chọn.\nNếu Android hạn chế quyền đọc clipboard trong ngữ cảnh hiện tại, ICB chỉ báo không thể truy cập; không mở màn hình nhập, không gọi bàn phím và không giả vờ đã lưu."),
            Pair("03 • Thư mục và nơi lưu mặc định", "Vào ☰ > Thư mục của tôi để tạo thư mục. Chạm một lần để mở; nhấn giữ thư mục để quản lý: đổi tên, chỉnh icon/emoji, logo/ảnh và màu, đặt làm nơi lưu mặc định, xuất hoặc xóa. Hệ thống dùng thư mục đơn cấp, không tạo thư mục con. Trong thư mục, tìm kiếm chỉ lọc nội dung của thư mục đang mở; các thao tác Ghim, Yêu thích, Sắp xếp và Chọn nhiều được quản lý trong một thanh tùy chỉnh, không lặp bộ lọc ở nhiều hàng. Quick Panel mở danh sách chọn nơi lưu ngay trong bảng nổi; chọn thư mục không đóng Quick Panel và không cần chuyển sang ứng dụng chính. Lựa chọn này áp dụng cho các lần thu thập clipboard tiếp theo, không tự chuyển mục đã lưu. Khi xóa thư mục, nội dung bên trong được chuyển về Chưa phân nhóm, không bị xóa."),
            Pair("04 • Xem và thao tác với nội dung", "Chạm vào một dòng nội dung để mở các thao tác: Sao chép nội dung, Chuyển thư mục, Thêm/sửa ghi chú, Yêu thích, Chọn hàng loạt hoặc chuyển vào thùng rác. Chạm dòng không tự sao chép nữa, nhờ vậy bạn không vô tình thay clipboard khi đang quản lý."),
            Pair("05 • Chọn nhiều nội dung", "Bấm Chọn nhiều hoặc nhấn giữ một mục để bật chế độ chọn; mục nhấn giữ sẽ tự được tích. Dùng tìm kiếm và bộ lọc trước khi Chọn tất cả để chỉ chọn nhóm kết quả cần thao tác. Thanh Thao tác nằm ngoài vùng cuộn, chỉ xuất hiện khi có mục được chọn và dùng chung ở danh sách chính lẫn bên trong thư mục. Chọn Bỏ chọn để thoát; các thao tác hàng loạt nằm trong nút Thao tác."),
            Pair("06 • Tìm kiếm và sắp xếp", "Gõ một phần tên, biệt danh hoặc ghi chú vào ô tìm kiếm; khi mở thư mục, ô tìm kiếm chỉ lọc nội dung trong thư mục đó. Bộ chọn thư mục luôn nằm riêng; có thể ghim/bỏ ghim hoặc thêm/bỏ yêu thích ngay trên từng dòng nội dung. Các nút Chọn nhiều, Lọc yêu thích, Sắp xếp và Lọc ghim có thể bật/tắt và đổi thứ tự trong Tùy chỉnh thao tác nhanh. Khi đang lọc ghim/yêu thích, nút Bỏ lọc xuất hiện để xóa nhanh hai bộ lọc trạng thái. Không còn hàng Tất cả/Ghim/Yêu thích cố định trùng với nút thao tác nhanh. Danh sách chính có A–Z, mới thêm trước và cũ thêm trước; trong thư mục có Ghim trước + mới thêm. STT và số ký tự Unicode được trình bày riêng ở danh sách nội dung, thư mục và lịch sử. Danh sách lớn tải theo từng đợt; dùng Tải thêm để xem tiếp thay vì dựng hàng nghìn dòng cùng lúc. Giữ tay vào một dòng ở danh sách chính rồi thả lên dòng khác để đổi thứ tự thủ công. Hãy lọc trước khi chọn hàng loạt."),
            Pair("07 • Lịch sử, thùng rác, hoàn tác", "Lịch sử có thể tìm kiếm cả nội dung, loại hoạt động và chi tiết lỗi; STT được tách riêng để đối chiếu. Thùng rác cũng có STT và số ký tự riêng; chọn nhiều bản ghi, sao chép nội dung, mở nội dung trong danh sách hoặc khôi phục nếu mục đang ở thùng rác. Các hoạt động thất bại hiển thị nguyên nhân khi hệ thống ghi nhận được. Xóa nhật ký không xóa danh sách chính. Thùng rác có Chọn tất cả, Bỏ chọn, khôi phục và xóa vĩnh viễn. Hoàn tác/Làm lại nằm trong menu ☰ và hỗ trợ nhiều bước."),
            Pair("08 • Nhập và xuất TXT, Excel, JSON", "Vào ☰ > Nhập / Xuất dữ liệu. TXT phù hợp danh sách văn bản theo từng dòng hoặc tệp TXT có cấu trúc do ICB xuất; Excel phù hợp bảng dữ liệu; JSON dùng để sao lưu và khôi phục đầy đủ cấu trúc ứng dụng. Khi nhập TXT/Excel, bạn có thể tìm kiếm, xem trước theo từng trang, chọn từng mục hoặc chọn tất cả kết quả, kiểm tra mục trùng rồi Gộp hoặc Thay thế. Với JSON, chọn thư mục sẽ chọn cả thư mục con; bạn vẫn có thể bỏ chọn riêng từng nội dung trong thư mục đó. Nút Gộp toàn bộ nhập cả thư mục, nội dung, lịch sử và thùng rác mà không xóa dữ liệu đang có; nút Tiếp tục chọn giữ luồng chọn lọc từng thư mục/nội dung. ICB hỗ trợ TXT UTF-8 và các dạng UTF-16 phổ biến. Tệp được đọc/phân tích nền để giao diện không bị khóa, có thông báo tiến trình, giới hạn tệp 25 MB và giới hạn số dòng/nội dung để bảo vệ bộ nhớ. ICB hỗ trợ TXT UTF-8 và các dạng UTF-16 phổ biến. Khung xem trước tự điều chỉnh chiều cao danh sách theo màn hình, gồm cả màn hình ngang/thấp; danh sách vẫn có phân trang để không đẩy nút xác nhận ra ngoài vùng nhìn. Nếu không có nội dung hợp lệ hoặc không lưu được, ứng dụng thông báo rõ và không báo thành công giả. Sau khi nhập, danh sách chung được mở để bạn nhìn thấy nội dung mới; dữ liệu trùng được báo số lượng và không tạo bản sao. Với mục có biệt danh, TXT/Excel giữ cả tên hiển thị và nội dung clipboard gốc để không mất chuỗi đã sao chép; JSON vẫn giữ đầy đủ trường dữ liệu."),
            Pair("09 • Sao lưu và khôi phục", "ICB tự tạo điểm sao lưu trước thay đổi dữ liệu quan trọng và giữ tối đa 10 điểm gần nhất. Danh sách bản sao tách riêng STT, tên bản sao và trạng thái đã lưu để dễ đối chiếu. Bạn cũng có thể xuất JSON thủ công. Khi khôi phục, hãy đọc kỹ cảnh báo vì dữ liệu hiện tại sẽ được thay bằng bản sao đã chọn; trạng thái hiện tại được sao lưu trước khi khôi phục."),
            Pair("10 • Cài đặt bóng và xử lý lỗi", "Trong Cài đặt, điều chỉnh kích thước, độ trong suốt, khóa vị trí và nơi lưu nội dung mới. Nếu không thấy bóng, kiểm tra quyền Hiển thị trên ứng dụng khác và bật dịch vụ. Nếu nội dung không xuất hiện, kiểm tra bộ chọn thư mục, bộ lọc ghim/yêu thích, ô tìm kiếm và lịch sử hoạt động để xem cả chi tiết lỗi. Android 10 trở lên có thể hạn chế đọc clipboard; ICB không thể đọc toàn bộ lịch sử clipboard của bàn phím."),
            Pair("11 • Bảo toàn nội dung", "ICB giữ nguyên văn bản được sao chép, gồm chữ hoa/thường, Unicode, ký hiệu, số, URL và khoảng trắng ở đầu/cuối. Không tự ý chuẩn hóa hoặc sửa nội dung. Khi cập nhật APK, không gỡ ứng dụng và không xóa dữ liệu. Với bản ICB 3.6.20 Migration cài song song, hãy mở app cũ và xuất JSON; cài app mới, chọn Nhập/Xuất > JSON > Gộp toàn bộ để chuyển thư mục, nội dung, lịch sử và thùng rác. Giữ app cũ nguyên vẹn đến khi đã kiểm tra dữ liệu trên app mới."),
            Pair("12 • Trang tổng quan và thao tác nhanh", "Mỗi lần mở ứng dụng, Trang tổng quan hiển thị số tên, thư mục, yêu thích, thùng rác và hoạt động mới. Chạm thẻ Tổng nội dung để mở danh sách; chạm Số thư mục hoặc Thùng rác để quản lý. Bảng Trạng thái & quyền nằm ngay dưới thống kê: đèn xanh là đang bật/đã cấp, đỏ là tắt/chưa cấp, vàng là quyền cần chú ý. Chạm bảng để mở chi tiết và bật/tắt ICB. Khi đang chuyển trạng thái, nút hiển thị Đang bật/Đang tắt; bạn có thể chạm lần nữa để đổi ý, không cần chờ Toast hoặc thông báo biến mất. Menu ☰ là nơi mở các màn hình đầy đủ; thanh dưới có Quay lại và Trang chính. Danh sách dùng mật độ thoáng. Nút ⚙ cho phép bật/tắt và sắp xếp bốn lối tắt: Chọn nhiều, Yêu thích, Sắp xếp và Lọc ghim; các thao tác Chuyển thư mục/Sao chép chỉ hiện khi đã chọn nội dung để tránh trùng chức năng. Nút Back Android hoặc Quay lại sẽ trở về màn hình trước."),
            Pair("13 • Quick Panel", "Chạm đôi bubble để mở Quick Panel. Chọn bộ lọc hoặc thư mục để xem nội dung; Mở rộng hiển thị danh sách và bộ lọc. Ở chế độ thu gọn, danh sách bộ lọc/thư mục nằm trong vùng cuộn có chiều cao giới hạn; ở chế độ mở rộng, toàn bộ nội dung nằm trong một vùng cuộn dọc thống nhất. Cả hai chế độ tự giới hạn theo chiều cao màn hình để tránh khối bị tràn, chồng/che nhau hoặc hai vùng cuộn tranh thao tác. Danh sách có STT, số ký tự và tải thêm theo từng đợt để tránh dựng quá nhiều dòng. Nút Nơi lưu thu thập mở danh sách chọn ngay trong Quick Panel; chọn thư mục không đóng bảng và không chuyển sang ứng dụng chính. Thiết lập này áp dụng cho các lần thu thập clipboard tiếp theo. Công tắc Nhận biết biệt danh bật/tắt cách tách biệt danh ở ngoặc cuối và được đồng bộ với công tắc trong Thư viện. Khi tắt, nội dung trong ngoặc được giữ nguyên. Quick Panel không lấy focus và không gọi bàn phím; muốn tìm kiếm, mở ứng dụng chính."),
            Pair("14 • Phân biệt thu gọn, ẩn và tắt hẳn", "Thu gọn: bubble nhỏ sát cạnh nhưng ICB vẫn chạy. Ẩn: bubble biến mất, dịch vụ vẫn chạy và để lại tay nắm nhỏ sát cạnh; chạm tay nắm để hiện lại ngay trong ứng dụng khác. Tắt hẳn: kéo bubble vào vùng X đỏ ở cạnh dưới; dịch vụ dừng, không còn bubble hoặc tay nắm, không chạy nền. Muốn dùng lại sau khi tắt hẳn, mở ứng dụng ICB và bật lại trong Trạng thái & quyền. Không nhầm nút ẩn với lệnh tắt."),
            Pair("15 • Tay nắm gọi lại và vị trí", "Mặc định tay nắm tự nằm cùng phía với bubble ngay trước khi ẩn: bubble ở nửa trái thì tay nắm bên trái, nửa phải thì bên phải; nếu đúng giữa màn hình thì ưu tiên bên phải. Trong Cài đặt có thể đổi chế độ sang luôn trái hoặc luôn phải. Có thể chỉnh độ rõ, độ rộng, chiều cao, bo góc, ký hiệu, cỡ ký hiệu, màu nền và màu chữ để tránh che nội dung trên màn hình; tay nắm không lấy focus. Nếu không thấy tay nắm, kiểm tra quyền Hiển thị trên ứng dụng khác và bảo đảm ICB đang ở trạng thái Ẩn chứ không phải Tắt hẳn."),
            Pair("16 • Tự thu gọn, làm mờ và tự ẩn", "Ba bộ đếm độc lập: tự thu gọn chỉ đổi bubble sang dạng nhỏ; tự làm mờ giảm độ rõ nhưng bubble vẫn chạm được; tự ẩn giấu bubble và giữ tay nắm gọi lại. Có thể bật/tắt từng chức năng, đặt thời gian riêng hoặc chọn Không giới hạn. Chạm hoặc kéo bubble sẽ hủy bộ đếm đang chờ và khôi phục độ rõ hoạt động. Chạm tay nắm sẽ hiện lại bubble với độ rõ hoạt động đã cài."),
            Pair("17 • Tốc độ thao tác và phản hồi", "ICB dùng cửa sổ nhận diện chạm đôi để phân biệt chạm đơn với mở Quick Panel, vì vậy chạm đơn có thể có một khoảng chờ ngắn trước khi đọc clipboard. Mặc định 220 ms; vào ☰ > Cài đặt bong bóng & nơi lưu > Tốc độ phản hồi cử chỉ để chọn 150–400 ms. Khuyến nghị 220 ms; chọn 180–200 ms nếu ưu tiên nhanh, hoặc 250–320 ms nếu hay chạm nhầm mở Quick Panel. Nếu thấy thao tác chậm, kiểm tra chế độ tiết kiệm pin, quyền hiển thị nổi và tình trạng ứng dụng đang dùng. ICB không nên chặn thao tác trong lúc thông báo hiện; trạng thái bật/tắt được cập nhật theo xác nhận dịch vụ. Nếu Android chặn clipboard khi ứng dụng khác đang giữ focus, phản hồi đúng là Không thể truy cập, không phải đã lưu."),
            Pair("18 • Cá nhân hóa và hồ sơ", "Các thiết lập bubble, Quick Panel, màu sắc, độ rõ, thời gian tự động và tay nắm được lưu riêng. Hồ sơ Cơ bản/Tập trung/Ban đêm là cấu hình gợi ý, không khóa các mục khác; bạn có thể chỉnh tiếp và lưu hồ sơ cá nhân. Chế độ vị trí tay nắm gồm Tự theo bubble, Cạnh trái và Cạnh phải. Hãy kiểm tra lại các thiết lập sau khi đổi hồ sơ vì hồ sơ sẽ áp dụng các giá trị đã lưu."),
            Pair("19 • Xử lý nhanh khi có lỗi", "Bubble không xuất hiện: kiểm tra quyền overlay và trạng thái dịch vụ. Quick Panel bị mất: chạm đôi bubble để mở lại. Không lưu được tên: xem màu LED và lịch sử để phân biệt clipboard trống, Android không cho truy cập, nội dung trùng hoặc lỗi lưu. Không thấy tay nắm: xác nhận đang Ẩn, không phải Tắt hẳn. Nếu ứng dụng đang dùng bị tải lại khi mở ứng dụng chính, đó là hành vi quản lý bộ nhớ của thiết bị hoặc ứng dụng đang dùng; hãy ưu tiên thao tác trong Quick Panel không focus."),
            Pair("20 • Kiểu phản hồi thao tác", "Vào Cài đặt bong bóng & nơi lưu > Phản hồi thao tác để chọn Đèn LED + thông báo chữ, Chỉ đèn LED, Chỉ thông báo chữ hoặc Tắt phản hồi. Thông báo chữ dùng Toast ngắn, không phải hộp thoại chặn thao tác; bạn có thể tiếp tục chạm ngay. Phản hồi khi thu thập cho biết đã lưu, nội dung trùng, clipboard trống hay Android không cho phép truy cập. Nếu ứng dụng khác vẫn giữ focus, Android 10 trở lên có thể chặn ICB đọc clipboard; bật thông báo chữ chỉ giúp giải thích trạng thái, không vượt qua giới hạn hệ điều hành."),
            Pair("21 • Đèn LED: ý nghĩa từng màu và cách đọc", "Đèn LED là chấm nhỏ ở góc trên bên phải bong bóng; màu LED độc lập với màu nền bong bóng. XANH LÁ: ICB đã đọc được nội dung và lưu nội dung thành công. VÀNG / HỔ PHÁCH: nội dung đã có trong danh sách nên ICB bỏ qua bản trùng khi tùy chọn cho phép trùng đang tắt. ĐỎ: ICB không lưu được dữ liệu dù đã thử xử lý. XANH DƯƠNG SÁNG: không thể xác nhận quyền truy cập clipboard; Android hoặc hệ thống chưa trả nội dung nên ICB không báo đã lưu. XANH DƯƠNG ĐẬM: trạng thái chờ/nhàn, cũng là màu trở về sau khi đèn báo kết quả. LƯU Ý: clipboard rỗng hiện dùng cùng màu xanh dương đậm với trạng thái chờ, vì vậy chỉ nhìn LED sẽ không phân biệt được hai trường hợp; hãy bật thông báo chữ hoặc xem Lịch sử để biết chính xác. Màu kết quả chỉ hiển thị khoảng 1,1 giây rồi trở về xanh dương đậm. Nếu LED bị tắt trong cài đặt, đèn sẽ ẩn nhưng thông báo chữ vẫn có thể hoạt động."),
            Pair("22 • Phong cách giao diện và cá nhân hóa", "Vào ☰ > Cài đặt > Giao diện & cá nhân hóa. Chọn Minimal (tối giản), Premium (sang trọng), Futuristic (công nghệ) hoặc Hybrid (kết hợp). Trong cửa sổ chọn phong cách, chạm từng lựa chọn để xem trước màu nền, viền và màu nhấn; chỉ nhấn Áp dụng khi đã chọn xong. Bạn có thể chọn màu nhấn có sẵn hoặc nhập mã HEX. Chủ đề Sáng/Tối/Theo hệ thống độc lập với phong cách. Mức chuyển động gồm Tắt, Nhẹ và Đầy đủ; ICB vẫn tôn trọng thiết lập giảm hoạt ảnh của Android. Đổi phong cách chỉ thay lớp trình bày, không thay đổi thao tác một chạm, hai chạm hoặc nhấn giữ-kéo."),
            Pair("23 • Checkbox: áp dụng hoặc hủy thay đổi", "Các checkbox trong Cài đặt bóng là bản nháp cho đến khi nhấn Áp dụng cài đặt bong bóng. Chuyển qua làm mới nội dung hoặc tái tạo màn hình khi vẫn ở Settings sẽ giữ bản nháp. Nếu nhấn Trang chính hoặc Quay lại để rời Settings mà chưa áp dụng, ICB hủy các lựa chọn tạm thời; lần mở Settings tiếp theo sẽ hiển thị lại trạng thái đã lưu gần nhất. Chỉ nút Áp dụng mới ghi những checkbox đó vào cài đặt chính thức."),
            Pair("24 • Tắt thông báo bảo mật clipboard", "Thông báo “Quyền truy cập bảng nhớ tạm” do Android hoặc nhà sản xuất thiết bị quản lý, khác với quyền thông báo của ứng dụng ICB. Trong Trạng thái & quyền, mở mục hướng dẫn clipboard rồi nhấn Mở cài đặt quyền riêng tư. Ở trang hệ thống, tìm Clipboard / Bảng nhớ tạm hoặc dùng tìm kiếm trong Cài đặt Android. Nếu có công tắc thông báo truy cập clipboard, bạn có thể tự bật/tắt. Tên mục và đường dẫn thay đổi theo hãng, phiên bản Android; nếu không có mục này thì thiết bị không cung cấp tùy chọn công khai tương ứng. ICB không giả lập công tắc và không tự thay đổi cài đặt hệ thống."),
            Pair("25 • Nhận biết và chỉnh sửa biệt danh", "Chế độ nhận biết biệt danh mặc định tắt. Khi bật, ICB chỉ tách mẫu có cặp ngoặc cân bằng ở cuối, ví dụ zsmao11 (ánh), ʙᴅ‿⁎UI.Raye(j6), -ULTRAINSTINCT-(e4) hoặc ꧁༒Đat.  (D5); không cần dấu cách trước ngoặc. Ngoặc ở giữa hoặc không cân bằng được giữ nguyên. Bạn có thể bật/tắt trong Thư viện hoặc Quick Panel; hai nơi dùng chung một thiết lập. Ở màn hình Kiểm tra và sửa biệt danh, chỉnh riêng từng trường rồi nhấn Lưu ở thanh cố định bên dưới danh sách. Nếu tắt nhận biết, nội dung ngoặc được giữ nguyên như văn bản thông thường."),
            Pair("26 • Tùy chỉnh thao tác và bố cục chọn", "Trong Danh sách nội dung hoặc bên trong từng thư mục, mở ⚙ Tùy chỉnh thao tác nhanh để bật/tắt và sắp xếp các lối tắt Chọn nhiều, Yêu thích, Sắp xếp và Ghim. Thay đổi chỉ áp dụng sau khi nhấn Lưu; Mặc định khôi phục thứ tự ban đầu. Trong thư mục, các lối tắt tự xuống dòng theo từng hàng để không đè lên bộ lọc hoặc nút Chọn tất cả. Khi bật Chọn nhiều, thanh trạng thái chọn nằm riêng ngoài vùng cuộn; nút Thao tác chỉ xuất hiện khi đã chọn ít nhất một mục.")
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
            val lessonIcons = listOf("👆", "📋", "🗂️", "📝", "☑️", "🔎", "♻️", "📦", "💾", "⚙️", "🔤", "🏠", "⚡", "👻", "↔️", "🌙", "⚡", "🧩", "☑️", "🛡️", "💡", "🎨", "☑️", "🔒", "🛠️", "⚙️")
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(themeColor(0xFFF0F3F8.toInt())); cornerRadius = dp(14).toFloat()
                }
                addView(TextView(this@MainActivity).apply {
                    text = lessonIcons.getOrElse(lessons.indexOf(lesson)) { "📘" }; textSize = 25f; gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(TextView(this@MainActivity).apply {
                    text = lesson.first + "\nMở bài hướng dẫn từng bước  ›"; textSize = 14f
                    setTextColor(themeColor(0xFF182235.toInt()))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                setOnClickListener {
                    val body = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4))
                        addView(TextView(this@MainActivity).apply {
                            text = "📘  HƯỚNG DẪN THỰC HIỆN"; textSize = 12f
                            setTextColor(themeColor(0xFF245B8F.toInt()))
                        })
                        addView(TextView(this@MainActivity).apply {
                            text = lesson.second; textSize = 14f; setTextColor(themeColor(0xFF182235.toInt()))
                            setLineSpacing(dp(3).toFloat(), 1f)
                        })
                    }
                    val scroll = android.widget.ScrollView(this@MainActivity).apply { addView(body) }
                    AlertDialog.Builder(this@MainActivity).setTitle(lesson.first).setView(scroll)
                        .setPositiveButton("Đã hiểu", null).show()
                }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.bottomMargin = dp(7)
            listContainer.addView(card, params)
        }
        if (visible.isEmpty()) listContainer.addView(TextView(this).apply { text = "Không tìm thấy bài hướng dẫn phù hợp." })
    }

    private val configurableActionLabels = listOf("Chọn nhiều", "Yêu thích", "Sắp xếp", "Ghim", "Tìm nội dung", "Sao lưu", "Cài đặt")
    // Keep the existing four primary shortcuts and the backup entry visible by default.
    private val defaultConfigurableActions = listOf(0, 1, 2, 3, 5)

    private fun readActionConfig(scope: String): Pair<Set<Int>, List<Int>> {
        val prefs = getSharedPreferences("icb_action_visibility", MODE_PRIVATE)
        val stored = prefs.getString("enabled:$scope", null)
        var enabled = (stored?.split(",")?.mapNotNull { it.toIntOrNull() }
            ?.filter { it in configurableActionLabels.indices } ?: defaultConfigurableActions).toSet()

        // Older builds wrote 0,1,2,3 as the default. Restore the missing backup shortcut
        // once for that legacy default without resetting any other saved user choices.
        val migrationKey = "backup_shortcut_migrated:$scope"
        if (stored == "0,1,2,3" && !prefs.getBoolean(migrationKey, false)) {
            enabled = enabled + 5
            prefs.edit().putString("enabled:$scope", enabled.sorted().joinToString(","))
                .putBoolean(migrationKey, true).apply()
        } else if (stored == null) {
            prefs.edit().putBoolean(migrationKey, true).apply()
        }

        val savedOrder = (prefs.getString("order:$scope", "0,1,2,3,4,5,6") ?: "0,1,2,3,4,5,6")
            .split(",").mapNotNull { it.toIntOrNull() }.filter { it in enabled && it in configurableActionLabels.indices }
        return enabled to (savedOrder + enabled.filter { it !in savedOrder }.sorted())
    }

    private fun saveActionVisibility(scope: String, enabled: Set<Int>, previousOrder: List<Int>) {
        val order = previousOrder.filter { it in enabled } + enabled.filter { it !in previousOrder }.sorted()
        getSharedPreferences("icb_action_visibility", MODE_PRIVATE).edit()
            .putString("enabled:$scope", enabled.sorted().joinToString(","))
            .putString("order:$scope", order.joinToString(","))
            .putBoolean("backup_shortcut_migrated:$scope", true)
            .apply()
    }

    private fun customizeQuickActions(scope: String, scopeLabel: String) {
        val current = readActionConfig(scope)
        val enabled = current.first.toMutableSet()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        panel.addView(TextView(this).apply {
            text = "BẬT / TẮT TỪNG CHỨC NĂNG"
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(dp(4), dp(4), dp(4), dp(6))
        })
        panel.addView(TextView(this).apply {
            text = "Bỏ tích chỉ ẩn nút khỏi màn hình này; không xóa dữ liệu và không tắt chức năng. Bạn có thể bật lại bất cứ lúc nào."
            textSize = 12f
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(dp(4), 0, dp(4), dp(8))
        })
        val checks = configurableActionLabels.mapIndexed { index, label ->
            CheckBox(this).apply {
                text = label
                textSize = 15f
                isChecked = index in enabled
                setPadding(dp(6), dp(7), dp(6), dp(7))
                setOnCheckedChangeListener { _, checked ->
                    if (checked) enabled.add(index) else enabled.remove(index)
                }
            }.also { panel.addView(it, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        }
        panel.addView(actionButton("Khôi phục mặc định") {
            enabled.clear()
            enabled.addAll(defaultConfigurableActions)
            checks.forEachIndexed { index, check -> check.isChecked = index in enabled }
        }, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })

        val dialog = AlertDialog.Builder(this).setTitle("Tùy chỉnh thao tác • $scopeLabel")
            .setView(ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Hủy", null)
            .setNeutralButton("Sắp xếp vị trí", null)
            .setPositiveButton("Lưu bật / tắt", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                saveActionVisibility(scope, enabled, current.second)
                dialog.dismiss()
                refreshList()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (enabled.isEmpty()) {
                    toast("Hãy bật ít nhất một chức năng trước khi sắp xếp.")
                } else {
                    saveActionVisibility(scope, enabled, current.second)
                    dialog.dismiss()
                    showQuickActionOrder(scope, enabled.toList())
                }
            }
        }
        dialog.show()
    }

    private fun showQuickActionOrder(scope: String, enabled: List<Int>) {
        val prefs = getSharedPreferences("icb_action_visibility", MODE_PRIVATE)
        val order = (readActionConfig(scope).second.filter { it in enabled } + enabled.filter { it !in readActionConfig(scope).second }.sorted()).toMutableList()
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        lateinit var dialog: AlertDialog
        fun redraw() {
            panel.removeAllViews()
            order.forEachIndexed { position, index ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(this).apply { text = configurableActionLabels[index]; textSize = 15f; setPadding(dp(8), dp(8), dp(8), dp(8)) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(actionButton("↑") { if (position > 0) { val v = order.removeAt(position); order.add(position - 1, v); redraw() } },
                    LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(3) })
                row.addView(actionButton("↓") { if (position < order.lastIndex) { val v = order.removeAt(position); order.add(position + 1, v); redraw() } },
                    LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(3) })
                panel.addView(row)
            }
        }
        redraw()
        dialog = AlertDialog.Builder(this).setTitle("Sắp xếp thao tác • $scope")
            .setView(ScrollView(this).apply { addView(panel) }).setNegativeButton("Hủy", null)
            .setPositiveButton("Lưu", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                prefs.edit().putString("enabled:$scope", enabled.sorted().joinToString(","))
                    .putString("order:$scope", order.joinToString(",")).apply()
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
            hint = "Ghi chú cho nội dung này"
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

    private fun promptBulkAdd(targetGroupId: String = Store.getDefaultCaptureGroupId(this)) {
        val prefs = getSharedPreferences("icb_nickname_preferences", MODE_PRIVATE)
        val input = EditText(this).apply {
            hint = "Dán mỗi tên trên một dòng"
            minLines = 4
            maxLines = 8
            gravity = Gravity.TOP
            setSingleLine(false)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val recognize = CheckBox(this).apply {
            text = "Nhận diện nội dung + biệt danh ở ngoặc cuối"
            isChecked = prefs.getBoolean("recognize_parentheses", false)
            setTextColor(themeColor(0xFF182235.toInt()))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(input)
            addView(recognize)
            addView(TextView(this@MainActivity).apply {
                text = "Ví dụ: zsmao11 (ánh) → Nội dung gốc: zsmao11 • Biệt danh: ánh. Ngoặc không nằm cuối hoặc không cân bằng sẽ được giữ nguyên để bạn tự sửa."
                textSize = 11f
                setTextColor(themeColor(0xFF667085.toInt()))
                setPadding(0, dp(5), 0, 0)
            })
        }
        val addDialog = AlertDialog.Builder(this).setTitle("Thêm nhiều nội dung")
            .setView(container).setNegativeButton("Hủy", null)
            .setPositiveButton("Tiếp tục") { _, _ ->
                val lines = input.text.toString().split(Regex("\\r?\\n")).filter { it.isNotBlank() }
                val enabled = recognize.isChecked
                prefs.edit().putBoolean("recognize_parentheses", enabled).apply()
                if (!enabled) {
                    val count = Store.addNames(this, lines, targetGroupId)
                    toast("Đã thêm hoặc chuyển $count mục vào thư mục đã chọn.")
                    refreshList()
                } else {
                    val previewRows = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                    }
                    val editors = mutableListOf<Triple<EditText, EditText, String>>()
                    lines.forEachIndexed { index, line ->
                        val parsedNickname = NicknameParser.parse(line)
                        val initialName = parsedNickname?.name ?: line
                        val initialNickname = parsedNickname?.nickname ?: ""
                        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
                        row.addView(TextView(this).apply {
                            text = "Dòng ${index + 1}: $line"
                            textSize = 11f
                            setTextColor(themeColor(0xFF667085.toInt()))
                            maxLines = 2
                        })
                        val fields = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                        val nameField = EditText(this).apply {
                            hint = "Tên / nội dung gốc"
                            setSingleLine(true)
                            textSize = 13f
                            setText(initialName)
                        }
                        val nicknameField = EditText(this).apply {
                            hint = "Biệt danh"
                            setSingleLine(true)
                            textSize = 13f
                            setText(initialNickname)
                        }
                        fields.addView(nameField, LinearLayout.LayoutParams(0, dp(50), 1.5f).apply { marginEnd = dp(5) })
                        fields.addView(nicknameField, LinearLayout.LayoutParams(0, dp(50), 1f))
                        row.addView(fields)
                        previewRows.addView(row, LinearLayout.LayoutParams(-1, -2))
                        editors.add(Triple(nameField, nicknameField, line))
                    }
                    val scroll = ScrollView(this).apply {
                        addView(previewRows)
                        isFillViewport = true
                    }
                    lateinit var previewDialog: AlertDialog
                    val previewDialogContent = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(6), dp(12), dp(4))
                        addView(TextView(this@MainActivity).apply {
                            text = "Kiểm tra từng nội dung và biệt danh. Nút Lưu luôn nằm bên dưới, không cuộn cùng danh sách."
                            textSize = 12f
                            setTextColor(themeColor(0xFF667085.toInt()))
                            setPadding(0, 0, 0, dp(8))
                        })
                        addView(scroll, LinearLayout.LayoutParams(-1, dp(340)))
                        val footer = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.END or Gravity.CENTER_VERTICAL
                            setPadding(0, dp(8), 0, dp(4))
                        }
                        footer.addView(actionButton("Hủy") { previewDialog.dismiss() },
                            LinearLayout.LayoutParams(dp(100), dp(44)).apply { marginEnd = dp(8) })
                        footer.addView(actionButton("Lưu") {
                            var saved = 0
                            var invalid = 0
                            editors.forEach { (nameField, nicknameField, original) ->
                                val name = nameField.text.toString().trim()
                                if (name.isBlank()) {
                                    invalid++
                                } else if (Store.addGameName(this@MainActivity, name, nicknameField.text.toString().trim(), original, targetGroupId)) {
                                    saved++
                                } else {
                                    invalid++
                                }
                            }
                            previewDialog.dismiss()
                            toast("Đã lưu $saved mục" + if (invalid > 0) " • Bỏ qua $invalid mục không hợp lệ" else "")
                            refreshList()
                        }, LinearLayout.LayoutParams(dp(112), dp(44)))
                        addView(footer, LinearLayout.LayoutParams(-1, -2))
                    }
                    previewDialog = AlertDialog.Builder(this)
                        .setTitle("Kiểm tra và sửa biệt danh")
                        .setView(previewDialogContent)
                        .create()
                    previewDialog.show()
                }
            }.create()
        addDialog.setOnShowListener {
            val continueButton = addDialog.getButton(AlertDialog.BUTTON_POSITIVE)
            fun updateContinueState() {
                val hasContent = input.text.toString().lineSequence().any { it.isNotBlank() }
                continueButton.isEnabled = hasContent
                continueButton.alpha = if (hasContent) 1f else 0.45f
            }
            input.addTextChangedListener(SimpleTextWatcher { updateContinueState() })
            updateContinueState()
        }
        addDialog.show()
    }

    private fun moveSelected() {
        if (selectedIds.isEmpty()) { toast("Hãy chọn nội dung trước."); return }
        val groups = Store.getGroups(this)
        val labels = listOf("Chưa phân nhóm") + groups.map { it.name }
        AlertDialog.Builder(this).setTitle("Chuyển nội dung đã chọn")
            .setItems(labels.toTypedArray()) { _, which ->
                val target = if (which == 0) Store.UNCATEGORIZED_ID else groups[which - 1].id
                val ok = Store.moveNames(this, selectedIds, target)
                selectedIds.clear(); selectionMode = false; folderSelectionMode = false; folderEntrySelectionMode = false
                toast(if (ok) "Đã chuyển thư mục." else "Không có thay đổi.")
                refreshList()
            }.show()
    }

    private fun copySelected() {
        val selected = Store.getEntries(this).filter { it.id in selectedIds }
        if (selected.isEmpty()) { toast("Hãy chọn nội dung trước."); return }
        val text = selected.joinToString("\n") { if (it.nickname.isBlank()) it.value else it.value + " (" + it.nickname + ")" }
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
            .setPrimaryClip(android.content.ClipData.newPlainText("ICB names", text))
        toast("Đã sao chép ${selected.size} tên.")
    }

    private var currentFolderParentId: String? = null

    private fun hiddenEntryIds(scope: String): Set<String> =
        getSharedPreferences("icb_entry_visibility", MODE_PRIVATE)
            .getStringSet("hidden:$scope", mutableSetOf<String>())?.toSet() ?: emptySet()

    private fun showEntryVisibilityDialog(scope: String, title: String, entries: List<IcbName>) {
        if (entries.isEmpty()) {
            toast("Không có nội dung để cấu hình hiển thị.")
            return
        }
        val selected = entries.map { it.id }.filterNot { it in hiddenEntryIds(scope) }.toMutableSet()
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMultiChoiceItems(entries.map { it.value }.toTypedArray(),
                BooleanArray(entries.size) { entries[it].id in selected }) { _, which, checked ->
                val id = entries[which].id
                if (checked) selected.add(id) else selected.remove(id)
            }
            .setNeutralButton("Hiện tất cả") { _, _ ->
                getSharedPreferences("icb_entry_visibility", MODE_PRIVATE).edit()
                    .remove("hidden:$scope").apply()
                refreshList()
            }
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Lưu") { _, _ ->
                val hidden = entries.map { it.id }.filterNot { it in selected }.toSet()
                getSharedPreferences("icb_entry_visibility", MODE_PRIVATE).edit()
                    .putStringSet("hidden:$scope", hidden).apply()
                refreshList()
                toast("Đã lưu tùy chọn hiển thị.")
            }
            .show()
    }

    private fun renderGroups() {
        val allGroups = Store.getGroups(this)
        val entries = Store.getEntries(this)
        val currentFolder = currentFolderParentId?.let { id -> allGroups.firstOrNull { it.id == id } }
        if (currentFolderParentId != null && currentFolder == null) currentFolderParentId = null

        if (currentFolder != null) {
            val folderColor = try { android.graphics.Color.parseColor(currentFolder.color) }
                catch (_: Exception) { accentColor() }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(10))
            }
            header.addView(actionButton("‹") {
                currentFolderParentId = null
                folderEntrySelectionMode = false
                selectedIds.clear()
                searchBox.text?.clear()
                refreshList()
            }.apply {
                textSize = 22f
                minWidth = dp(40)
                minHeight = dp(40)
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { bottomMargin = 0 }
            })
            val logo: View = if (currentFolder.logoUri.isNotBlank()) {
                ImageView(this).apply {
                    try { setImageURI(Uri.parse(currentFolder.logoUri)) } catch (_: Exception) {}
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
            } else TextView(this).apply {
                text = currentFolder.icon.ifBlank { "📁" }
                textSize = 22f
                gravity = Gravity.CENTER
            }
            header.addView(logo, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(8); marginEnd = dp(8) })
            header.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = currentFolder.name
                    textSize = 16f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(themeColor(0xFF182235.toInt()))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(TextView(this@MainActivity).apply {
                    text = "${entries.count { it.groupId == currentFolder.id }} nội dung"
                    textSize = 11f
                    setTextColor(themeColor(0xFF667085.toInt()))
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            header.setOnLongClickListener { showFolderActions(currentFolder); true }
            listContainer.addView(header)

            listContainer.addView(actionButton("＋ Thêm nội dung vào thư mục này") {
                promptBulkAdd(currentFolder.id)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
            listContainer.addView(actionButton("👁 Tùy chỉnh mục hiển thị trong thư mục") {
                val folderItems = entries.filter { it.groupId == currentFolder.id }
                showEntryVisibilityDialog("folder:${currentFolder.id}", "Hiển thị trong ${currentFolder.name}", folderItems)
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(6) })
            searchBox.hint = "Tìm trong thư mục này..."
            val folderQuery = searchBox.text.toString().trim()
            val hiddenInFolder = hiddenEntryIds("folder:${currentFolder.id}")
            val folderEntries = entries.filter { entry ->
                entry.id !in hiddenInFolder && entry.groupId == currentFolder.id &&
                    (!folderPinnedOnly || entry.pinned) &&
                    (!folderFavoriteOnly || entry.favorite) &&
                    (folderQuery.isEmpty() || entry.value.contains(folderQuery, true) ||
                        entry.nickname.contains(folderQuery, true) || entry.note.contains(folderQuery, true))
            }.let { filtered ->
                when (folderSortMode) {
                    "az" -> filtered.sortedBy { it.value.lowercase(java.util.Locale.ROOT) }
                    "oldest" -> filtered.sortedBy { it.createdAt }
                    "newest" -> filtered.sortedByDescending { it.createdAt }
                    else -> filtered.sortedWith(compareByDescending<IcbName> { it.pinned }.thenByDescending { it.createdAt })
                }
            }
            val visibleFolderEntries = folderEntries.take(folderVisibleLimit)
            listContainer.addView(TextView(this).apply {
                text = "Đang hiển thị ${visibleFolderEntries.size}/${folderEntries.size} nội dung"
                textSize = 11f
                setTextColor(themeColor(0xFF667085.toInt()))
                setPadding(dp(4), dp(2), dp(4), dp(5))
            })
            // Filters are shown once through the configurable action bar below.
            val actionScope = "folder:${currentFolder.id}"
            val quickConfig = readActionConfig(actionScope)
            val quickOrder = quickConfig.second
            val folderQuickActions = listOf<Pair<String, () -> Unit>>(
                (if (folderEntrySelectionMode) "Thoát chọn" else "Chọn nhiều") to {
                    folderEntrySelectionMode = !folderEntrySelectionMode
                    selectedIds.clear()
                    refreshList()
                },
                (if (folderFavoriteOnly) "✓ Yêu thích" else "Yêu thích") to {
                    folderFavoriteOnly = !folderFavoriteOnly
                    refreshList()
                },
                "Sắp xếp" to {
                    val options = arrayOf("Ghim trước + mới thêm", "A–Z", "Mới thêm trước", "Cũ thêm trước")
                    AlertDialog.Builder(this).setTitle("Sắp xếp nội dung trong thư mục")
                        .setItems(options) { _, which ->
                            folderSortMode = when (which) {
                                1 -> "az"
                                2 -> "newest"
                                3 -> "oldest"
                                else -> "pinned_recent"
                            }
                            refreshList()
                        }.show()
                },
                (if (folderPinnedOnly) "✓ Ghim" else "Ghim") to {
                    folderPinnedOnly = !folderPinnedOnly
                    refreshList()
                },
                "Tìm nội dung" to { searchBox.requestFocus() },
                "Sao lưu" to { showPage(PAGE_BACKUP) },
                "Cài đặt" to { showPage(PAGE_SETTINGS) }
            )
            val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            quickOrder.chunked(2).forEach { chunk ->
                val actionRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                chunk.forEachIndexed { index, actionIndex ->
                    val action = folderQuickActions.getOrNull(actionIndex) ?: return@forEachIndexed
                    actionRow.addView(actionButton(action.first, action.second),
                        LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                            if (index == 0) marginEnd = dp(4) else marginStart = dp(4)
                            topMargin = dp(4)
                            bottomMargin = dp(4)
                        })
                }
                if (chunk.size == 1) actionRow.addView(View(this), LinearLayout.LayoutParams(0, dp(48), 1f))
                controls.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(3) })
            }
            if (folderPinnedOnly || folderFavoriteOnly) {
                controls.addView(actionButton("Bỏ tất cả bộ lọc") {
                    folderPinnedOnly = false
                    folderFavoriteOnly = false
                    refreshList()
                }, LinearLayout.LayoutParams(-1, dp(42)).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(4)
                })
            }
            controls.addView(actionButton("⚙ Tùy chỉnh thao tác") { customizeQuickActions(actionScope, currentFolder.name) },
                LinearLayout.LayoutParams(-1, dp(46)).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(4)
                })
            if (folderEntrySelectionMode) controls.addView(actionButton("Chọn tất cả nội dung") {
                folderEntries.forEach { selectedIds.add(it.id) }
                refreshList()
            }, LinearLayout.LayoutParams(-1, dp(46)).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            })
            listContainer.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            if (folderEntrySelectionMode) {
                selectionActionContainer.removeAllViews()
                val selectionBar = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(this@MainActivity).apply {
                        text = if (selectedIds.isEmpty()) "Chưa chọn mục" else "Đã chọn ${selectedIds.size} mục"
                        textSize = 12f
                        setTextColor(themeColor(0xFF667085.toInt()))
                        gravity = Gravity.CENTER_VERTICAL
                    }, LinearLayout.LayoutParams(0, dp(44), 1f))
                    if (selectedIds.isNotEmpty()) addView(actionButton("Thao tác") { showSelectedActions() },
                        LinearLayout.LayoutParams(dp(124), dp(42)))
                    addView(actionButton("Bỏ chọn") {
                        selectedIds.clear()
                        folderEntrySelectionMode = false
                        selectionActionContainer.visibility = View.GONE
                        refreshList()
                    }, LinearLayout.LayoutParams(dp(96), dp(42)).apply { marginStart = dp(5) })
                }
                selectionActionContainer.addView(selectionBar)
                selectionActionContainer.visibility = View.VISIBLE
            }
            if (folderEntries.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = if (entries.none { it.groupId == currentFolder.id }) "Thư mục chưa có nội dung. Hãy chuyển hoặc lưu nội dung vào thư mục này." else "Không có mục phù hợp. Thử tắt một hoặc cả hai bộ lọc ghim/yêu thích."
                    textSize = 13f
                    setTextColor(themeColor(0xFF667085.toInt()))
                    setPadding(dp(8), dp(18), dp(8), dp(18))
                })
            } else visibleFolderEntries.forEachIndexed { visibleIndex, entry ->
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(if (isDarkTheme()) 0xFF202B3A.toInt() else 0xFFF4F7FB.toInt())
                        cornerRadius = dp(12).toFloat()
                    }
                    isClickable = true
                    isFocusable = true
                }
                if (folderEntrySelectionMode) item.addView(CheckBox(this).apply {
                    isChecked = entry.id in selectedIds
                    buttonTintList = android.content.res.ColorStateList.valueOf(accentColor())
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedIds.add(entry.id) else selectedIds.remove(entry.id)
                        refreshList()
                    }
                })
                item.addView(TextView(this).apply {
                    text = String.format("%03d", visibleIndex + 1)
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(themeColor(0xFF667085.toInt()))
                }, LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT))
                val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                textColumn.addView(TextView(this).apply {
                    text = (if (entry.pinned) "📌 " else "") + entry.value
                    textSize = 14f
                    setTextColor(themeColor(0xFF182235.toInt()))
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (entry.nickname.isNotBlank()) textColumn.addView(TextView(this).apply {
                    text = "Biệt danh: " + entry.nickname
                    textSize = 11f
                    setTextColor(themeColor(0xFF667085.toInt()))
                })
                if (entry.note.isNotBlank()) textColumn.addView(TextView(this).apply {
                    text = entry.note
                    textSize = 11f
                    setTextColor(themeColor(0xFF667085.toInt()))
                    maxLines = 1
                })
                item.addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f))
                item.addView(TextView(this).apply {
                    text = "${entry.value.codePointCount(0, entry.value.length)}\nký tự"
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(themeColor(0xFF667085.toInt()))
                    minWidth = dp(38)
                })
                item.addView(compactEntryToggle(if (entry.pinned) "📌" else "⚐", entry.pinned, "Ghim") {
                    Store.togglePinned(this@MainActivity, entry.id)
                    refreshList()
                }.apply {
                    isEnabled = !folderEntrySelectionMode
                    alpha = if (folderEntrySelectionMode) 0.4f else 1f
                })
                item.addView(compactEntryToggle(if (entry.favorite) "★" else "☆", entry.favorite, "Yêu thích") {
                    Store.toggleFavorite(this@MainActivity, entry.id)
                    refreshList()
                }.apply {
                    isEnabled = !folderEntrySelectionMode
                    alpha = if (folderEntrySelectionMode) 0.4f else 1f
                })
                item.setOnClickListener {
                    if (folderEntrySelectionMode) {
                        if (entry.id in selectedIds) selectedIds.remove(entry.id) else selectedIds.add(entry.id)
                        refreshList()
                    } else copyText(entry.value, "Đã sao chép nội dung.")
                }
                item.setOnLongClickListener { showEntryActions(entry); true }
                listContainer.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
            if (folderEntries.size > visibleFolderEntries.size) {
                listContainer.addView(actionButton("Tải thêm • ${visibleFolderEntries.size}/${folderEntries.size}") {
                    folderVisibleLimit = (folderVisibleLimit + 100).coerceAtMost(folderEntries.size)
                    refreshList()
                })
            }
            return
        }

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(actionButton("+ Thư mục") { promptGroupName() },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(4) })
        controls.addView(actionButton(if (folderSelectionMode) "Hủy chọn" else "Chọn") {
            folderSelectionMode = !folderSelectionMode
            selectedFolderIds.clear()
            refreshList()
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(4) })
        listContainer.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val folders = allGroups
        val visibleFolders = folders.take(folderListVisibleLimit)
        listContainer.addView(TextView(this).apply {
            text = "Đang hiển thị ${visibleFolders.size}/${folders.size} thư mục"
            textSize = 11f
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(dp(4), dp(2), dp(4), dp(5))
        })
        if (folderSelectionMode) {
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(actionButton("Tất cả") {
                selectedFolderIds.addAll(folders.map { it.id })
                refreshList()
            }, weightParams())
            actions.addView(actionButton("Xuất") {
                if (selectedFolderIds.isEmpty()) { toast("Hãy chọn thư mục."); return@actionButton }
                val selectedFolders = Store.getGroups(this).filter { it.id in selectedFolderIds }
                val selectedEntries = Store.getEntries(this).filter { it.groupId in selectedFolderIds }
                chooseExportFormat(selectedEntries, selectedFolders, "ICB-folders")
            }, weightParams())
            actions.addView(actionButton("Xóa") {
                if (selectedFolderIds.isEmpty()) { toast("Hãy chọn thư mục."); return@actionButton }
                AlertDialog.Builder(this).setMessage("Xóa các thư mục đã chọn? Nội dung bên trong vẫn được giữ và chuyển về Chưa phân nhóm.")
                    .setNegativeButton("Hủy", null)
                    .setPositiveButton("Xóa") { _, _ ->
                        var deleted = 0
                        folders.filter { it.id in selectedFolderIds }.forEach {
                            if (Store.deleteGroup(this, it.id)) deleted++
                        }
                        selectedFolderIds.clear()
                        folderSelectionMode = false
                        toast("Đã xóa $deleted thư mục; nội dung vẫn được giữ.")
                        refreshList()
                    }.show()
            }, weightParams())
            listContainer.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        if (folders.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Chưa có thư mục. Nhấn + Thư mục để tạo."
                textSize = 13f
                setTextColor(themeColor(0xFF667085.toInt()))
                setPadding(dp(8), dp(14), dp(8), dp(14))
            })
        }

        visibleFolders.forEachIndexed { folderIndex, group ->
            val count = entries.count { it.groupId == group.id }
            val folderColor = try { android.graphics.Color.parseColor(group.color) }
                catch (_: Exception) { accentColor() }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (isDarkTheme()) 0xFF202B3A.toInt() else 0xFFF4F7FB.toInt())
                    cornerRadius = dp(12).toFloat()
                }
                isClickable = true
                isFocusable = true
            }
            card.addView(TextView(this).apply {
                text = String.format("%03d", folderIndex + 1)
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
            }, LinearLayout.LayoutParams(dp(32), ViewGroup.LayoutParams.WRAP_CONTENT))
            val logo: View = if (group.logoUri.isNotBlank()) {
                ImageView(this).apply {
                    try { setImageURI(Uri.parse(group.logoUri)) } catch (_: Exception) {}
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(folderColor); cornerRadius = dp(10).toFloat()
                    }
                }
            } else TextView(this).apply {
                text = group.icon.ifBlank { "📁" }
                textSize = 22f
                gravity = Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(folderColor); cornerRadius = dp(10).toFloat()
                }
            }
            card.addView(logo, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = group.name
                    textSize = 14f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(themeColor(0xFF182235.toInt()))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(TextView(this@MainActivity).apply {
                    text = buildString {
                        append("$count nội dung • ${group.name.codePointCount(0, group.name.length)} ký tự")
                        if (Store.getDefaultCaptureGroupId(this@MainActivity) == group.id) append(" • Mặc định")
                    }
                    textSize = 11f
                    setTextColor(themeColor(0xFF667085.toInt()))
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (folderSelectionMode) {
                val check = CheckBox(this).apply {
                    isChecked = group.id in selectedFolderIds
                    buttonTintList = android.content.res.ColorStateList.valueOf(accentColor())
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedFolderIds.add(group.id) else selectedFolderIds.remove(group.id)
                    }
                }
                card.addView(check)
            }
            card.setOnClickListener {
                if (folderSelectionMode) {
                    if (group.id in selectedFolderIds) selectedFolderIds.remove(group.id) else selectedFolderIds.add(group.id)
                    refreshList()
                } else {
                    currentFolderParentId = group.id
                    folderVisibleLimit = 100
                    folderPinnedOnly = false
                    folderFavoriteOnly = false
                    folderSelectionMode = false
                    folderEntrySelectionMode = false
                    selectedIds.clear()
                    searchBox.text?.clear()
                    refreshList()
                }
            }
            card.setOnLongClickListener {
                showFolderActions(group)
                true
            }
            listContainer.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        if (folders.size > visibleFolders.size) {
            listContainer.addView(actionButton("Tải thêm thư mục • ${visibleFolders.size}/${folders.size}") {
                folderListVisibleLimit = (folderListVisibleLimit + 100).coerceAtMost(folders.size)
                refreshList()
            })
        }
    }

    private fun showCaptureDestinationChooser() {
        val groups = Store.getGroups(this)
        val labels = listOf("Chưa phân nhóm") + groups.map {
            Store.getGroupPath(this, it.id).joinToString(" / ") { part -> part.name }
        }
        val ids = listOf(Store.UNCATEGORIZED_ID) + groups.map { it.id }
        val selectedIndex = ids.indexOf(Store.getDefaultCaptureGroupId(this)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Chọn nơi lưu nội dung thu thập")
            .setSingleChoiceItems(labels.toTypedArray(), selectedIndex) { dialog, which ->
                val chosenId = ids.getOrNull(which) ?: Store.UNCATEGORIZED_ID
                if (Store.setDefaultCaptureGroupId(this, chosenId)) {
                    toast("Nội dung thu thập tiếp theo sẽ lưu vào " + labels[which] + ".")
                    dialog.dismiss()
                    refreshList()
                } else toast("Không thể đổi nơi lưu.")
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun showFolderActions(group: IcbGroup) {
        val options = arrayOf(
            "Đổi tên",
            "Chỉnh sửa icon / logo / màu",
            "Đặt làm nơi lưu mặc định",
            "Xuất thư mục",
            "Xóa thư mục"
        )
        AlertDialog.Builder(this).setTitle(group.name).setItems(options) { _, which ->
            when (which) {
                0 -> promptGroupName(group.id, group.name)
                1 -> showGroupAppearance(group)
                2 -> {
                    Store.setDefaultCaptureGroupId(this, group.id)
                    toast("Đã đặt nơi lưu mặc định.")
                    refreshList()
                }
                3 -> chooseExportFormat(
                    Store.getEntries(this).filter { it.groupId == group.id },
                    listOf(group), "ICB-folder"
                )
                4 -> AlertDialog.Builder(this)
                    .setMessage("Xóa '${group.name}'? Nội dung bên trong sẽ được chuyển về Chưa phân nhóm và không bị xóa.")
                    .setNegativeButton("Hủy", null)
                    .setPositiveButton("Xóa") { _, _ ->
                        val ok = Store.deleteGroup(this, group.id)
                        if (currentFolderParentId == group.id) currentFolderParentId = null
                        toast(if (ok) "Đã xóa thư mục; nội dung vẫn được giữ." else "Không thể xóa thư mục.")
                        if (ok) sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                        refreshList()
                    }.show()
            }
        }.setNegativeButton("Đóng", null).show()
    }

    private fun promptGroupName(id: String? = null, old: String = "", parentId: String? = null) {
        val input = EditText(this).apply { setText(old); hint = "Tên thư mục" }
        val parentName = parentId?.let { Store.getGroups(this).firstOrNull { group -> group.id == it }?.name }
        AlertDialog.Builder(this).setTitle(if (id == null) "Tạo thư mục" else "Đổi tên thư mục")
            .setMessage(if (id == null && parentName != null) "Tạo bên trong: $parentName" else null)
            .setView(input).setNegativeButton("Hủy", null)
            .setPositiveButton("Lưu") { _, _ ->
                val value = input.text.toString().trim()
                val ok = if (id == null) Store.createGroup(this, value, parentId) else Store.renameGroup(this, id, value)
                toast(if (ok) "Đã lưu thư mục." else "Tên thư mục không hợp lệ hoặc đã tồn tại ở cùng cấp.")
                if (ok) sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                refreshList()
            }.show()
    }

    private fun showGroupAppearance(group: IcbGroup) {
        val options = arrayOf("Chọn icon", "Chọn màu đại diện", "Chọn ảnh làm logo", "Bỏ ảnh logo")
        AlertDialog.Builder(this).setTitle("Tùy chỉnh " + group.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val icons = arrayOf("📁", "⭐", "💬", "👥", "🎮", "📌", "🔗", "📝", "📷", "🎯", "💼", "🧩", "❤️", "⚙️", "📚", "🎵", "🎬", "🛒", "🏠", "🗂️")
                        val grid = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(10), dp(6), dp(10), dp(6))
                        }
                        var selectedIcon = group.icon.ifBlank { "📁" }
                        var selectedLogo = group.logoUri.isNotBlank()

                        fun renderIconGrid() {
                            grid.removeAllViews()
                            val customIconLabel = when {
                                selectedLogo -> "▣ Đang dùng logo tùy chỉnh • Đổi icon"
                                selectedIcon !in icons -> "Đang chọn $selectedIcon • Đổi icon"
                                else -> "⌨ Nhập emoji từ bàn phím"
                            }
                            grid.addView(actionButton(customIconLabel) {
                                val emojiInput = EditText(this).apply {
                                    hint = "Chạm biểu tượng emoji trên bàn phím"
                                    setSingleLine(true)
                                    textSize = 20f
                                }
                                AlertDialog.Builder(this).setTitle("Icon tùy chỉnh")
                                    .setMessage("Có thể dùng emoji hoặc ký tự phù hợp với nhiều mục đích.")
                                    .setView(emojiInput).setNegativeButton("Hủy", null)
                                    .setPositiveButton("Dùng icon") { _, _ ->
                                        val value = emojiInput.text.toString().trim()
                                        if (value.isEmpty() || value.codePointCount(0, value.length) > 8) {
                                            toast("Hãy nhập icon hợp lệ, tối đa 8 ký tự.")
                                        } else if (Store.updateGroupAppearance(this, group.id, icon = value, logoUri = "")) {
                                            selectedIcon = value
                                            selectedLogo = false
                                            refreshList()
                                            renderIconGrid()
                                            toast("Đã áp dụng icon.")
                                        } else toast("Không thể lưu icon.")
                                    }.show()
                            }, LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(5) })

                            icons.toList().chunked(5).forEach { chunk ->
                                val line = LinearLayout(this).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                }
                                chunk.forEach { icon ->
                                    val isSelected = !selectedLogo && selectedIcon == icon
                                    val tile = FrameLayout(this).apply {
                                        contentDescription = if (isSelected) "Đang chọn $icon" else "Chọn $icon"
                                        background = android.graphics.drawable.GradientDrawable().apply {
                                            setColor(if (isSelected) themeColor(0xFFDCEAFF.toInt()) else themeColor(0xFFF3F6FB.toInt()))
                                            cornerRadius = dp(9).toFloat()
                                            if (isSelected) setStroke(dp(2), accentColor())
                                        }
                                        isClickable = true
                                        isFocusable = true
                                        setOnClickListener {
                                            if (Store.updateGroupAppearance(this@MainActivity, group.id, icon = icon, logoUri = "")) {
                                                selectedIcon = icon
                                                selectedLogo = false
                                                refreshList()
                                                renderIconGrid()
                                                toast("Đã áp dụng icon.")
                                            } else toast("Không thể lưu icon.")
                                        }
                                    }
                                    tile.addView(TextView(this).apply {
                                        text = icon
                                        textSize = 20f
                                        gravity = Gravity.CENTER
                                    }, FrameLayout.LayoutParams(-1, -1))
                                    if (isSelected) {
                                        tile.addView(TextView(this).apply {
                                            text = "✓"
                                            textSize = 10f
                                            gravity = Gravity.CENTER
                                            setTextColor(android.graphics.Color.WHITE)
                                            background = android.graphics.drawable.GradientDrawable().apply {
                                                setColor(accentColor())
                                                shape = android.graphics.drawable.GradientDrawable.OVAL
                                            }
                                        }, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.TOP or Gravity.END).apply {
                                            topMargin = dp(2)
                                            marginEnd = dp(2)
                                        })
                                    }
                                    line.addView(tile, LinearLayout.LayoutParams(0, dp(50), 1f).apply {
                                        setMargins(dp(3), dp(3), dp(3), dp(3))
                                    })
                                }
                                repeat(5 - chunk.size) {
                                    line.addView(View(this), LinearLayout.LayoutParams(0, dp(50), 1f))
                                }
                                grid.addView(line)
                            }
                        }
                        renderIconGrid()
                        AlertDialog.Builder(this).setTitle("Chọn icon")
                            .setView(ScrollView(this).apply { addView(grid) })
                            .setNegativeButton("Đóng", null).show()
                    }                    1 -> {
                        val colors = arrayOf(
                            "Xanh dương" to "#356AE6", "Tím" to "#7657D6", "Xanh ngọc" to "#168C8C",
                            "Xanh lá" to "#22A06B", "Cam" to "#D97706", "Đỏ" to "#D9485F",
                            "Hồng" to "#C04491", "Xám" to "#667085"
                        )
                        AlertDialog.Builder(this).setTitle("Chọn màu thư mục")
                            .setItems(colors.map { it.first }.toTypedArray()) { _, index ->
                                Store.updateGroupAppearance(this, group.id, color = colors[index].second)
                                refreshList()
                            }.show()
                    }
                    2 -> {
                        pendingLogoGroupId = group.id
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "image/*"
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        }
                        try { startActivityForResult(intent, REQUEST_GROUP_LOGO) }
                        catch (_: Exception) { pendingLogoGroupId = null; toast("Không mở được trình chọn ảnh.") }
                    }
                    3 -> {
                        Store.updateGroupAppearance(this, group.id, logoUri = "")
                        refreshList()
                    }
                }
            }.show()
    }

    private fun renderHistory() {
        val allRecent = Store.getRecent(this).asReversed()
        val query = searchBox.text.toString()
        val typeFiltered = if (historyFilter == "all") allRecent else allRecent.filter { it.result == historyFilter }
        val recent = typeFiltered.filter { query.isEmpty() || it.value.contains(query, true) || it.result.contains(query, true) || it.detail.contains(query, true) }
        val entries = Store.getEntries(this)
        listContainer.addView(TextView(this).apply {
            text = "Lịch sử gần đây • ${allRecent.size}/100 bản ghi"
            textSize = 14f
            setPadding(0, dp(8), 0, dp(8))
        })
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        val toolbarRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolbarRow.addView(actionButton(if (historySelectionMode) "Đang chọn" else "Chọn") {
            historySelectionMode = !historySelectionMode
            selectedRecentIds.clear()
            refreshList()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(3) })
        toolbarRow.addView(actionButton("Chọn tất cả") {
            historySelectionMode = true
            recent.forEach { selectedRecentIds.add(it.id) }
            refreshList()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        toolbarRow.addView(actionButton(if (historyFilter == "all") "Lọc loại" else "Đang lọc") {
            val labels = arrayOf("Tất cả hoạt động", "Thu thập", "Nội dung trùng", "Chuyển thư mục", "Đã xóa", "Khôi phục", "Đã nhập", "Yêu thích", "Ghi chú")
            val values = arrayOf("all", "saved", "duplicate", "moved", "deleted", "restored", "imported", "favorited", "note_updated")
            AlertDialog.Builder(this).setTitle("Lọc lịch sử")
                .setItems(labels) { _, which -> historyFilter = values[which]; refreshList() }.show()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(3) })
        toolbar.addView(toolbarRow)
        val historyUtilityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        historyUtilityRow.addView(actionButton("Xóa nhật ký") {
            AlertDialog.Builder(this).setMessage("Xóa toàn bộ nhật ký? Danh sách tên chính không bị ảnh hưởng.")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Xóa") { _, _ ->
                    val n = Store.clearRecent(this)
                    selectedRecentIds.clear()
                    toast("Đã xóa $n bản ghi lịch sử.")
                    refreshList()
                }.show()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(3) })
        historyUtilityRow.addView(actionButton("Xuất lịch sử") { launchHistoryExport() },
            LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(3) })
        toolbar.addView(historyUtilityRow, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(3) })
        listContainer.addView(toolbar)
        if (historySelectionMode && selectedRecentIds.isNotEmpty()) {
            val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val actionRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actionRow1.addView(actionButton("Sao chép") { copySelectedHistory() }, weightParams())
            actionRow1.addView(actionButton("Chuyển thư mục") { moveSelectedHistory() }, weightParams())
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
        val historyHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(5), dp(4), dp(5))
            addView(TextView(this@MainActivity).apply {
                text = "STT"
                textSize = 10f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
            }, LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(TextView(this@MainActivity).apply {
                text = "Nội dung hoạt động"
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(themeColor(0xFF667085.toInt()))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@MainActivity).apply {
                text = "Ký tự"
                textSize = 10f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
            }, LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        listContainer.addView(historyHeader)

        recent.forEachIndexed { historyIndex, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(8), dp(4), dp(8))
            }
            if (historySelectionMode) {
                row.addView(CheckBox(this).apply { setTextColor(themeColor(0xFF182235.toInt())); buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()));
                    isChecked = item.id in selectedRecentIds
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedRecentIds.add(item.id) else selectedRecentIds.remove(item.id)
                        refreshList()
                    }
                })
            }
            row.addView(TextView(this).apply {
                text = String.format("%03d", historyIndex + 1)
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
            }, LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT))
            val label = when (item.result) {
                "saved" -> "Đã lưu nội dung"
                "duplicate" -> "Nội dung trùng"
                "failed" -> "Lưu nội dung thất bại"
                "moved" -> "Đã chuyển thư mục"
                "deleted" -> "Đã đưa vào thùng rác"
                "restored" -> "Đã khôi phục"
                "imported" -> "Đã nhập"
                "favorited" -> "Đã thêm yêu thích"
                "unfavorited" -> "Đã bỏ yêu thích"
                "note_updated" -> "Đã sửa ghi chú"
                else -> item.result
            }
            row.addView(TextView(this).apply {
                text = (item.value.ifBlank { "Không có nội dung văn bản" }) +
                    "\n$label • ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.time))}" +
                    (if (item.detail.isNotBlank()) "\n${item.detail}" else "")
                textSize = 14f
                maxLines = 5
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(6), dp(6), dp(6), dp(6))
                setOnClickListener {
                    if (historySelectionMode) {
                        if (item.id in selectedRecentIds) selectedRecentIds.remove(item.id) else selectedRecentIds.add(item.id)
                        refreshList()
                    } else showHistoryActions(item)
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = item.value.codePointCount(0, item.value.length).toString()
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
                minWidth = dp(38)
            })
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
        if (entries.isEmpty()) { toast("Không có nội dung nào trong danh sách chính để chuyển thư mục."); return }
        val groups = Store.getGroups(this)
        AlertDialog.Builder(this).setTitle("Chuyển ${entries.size} nội dung sang thư mục")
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
        val options = mutableListOf("Sao chép nội dung")
        if (entry != null) {
            options.add("Mở trong danh sách")
            options.add("Mở thao tác tên")
        }
        if (trashEntry != null) options.add("Khôi phục từ thùng rác")
        options.add("Chọn bản ghi để thao tác")
        AlertDialog.Builder(this).setTitle(value).setItems(options.toTypedArray()) { _, which ->
            when (options[which]) {
                "Sao chép nội dung" -> {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("ICB", value))
                    toast("Đã sao chép nội dung.")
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
        val visibleTrash = trash.take(trashVisibleLimit)
        listContainer.addView(TextView(this).apply {
            text = "Đang hiển thị ${visibleTrash.size}/${trash.size} mục trong thùng rác"
            textSize = 11f
            setTextColor(themeColor(0xFF667085.toInt()))
            setPadding(dp(4), dp(2), dp(4), dp(5))
        })
        visibleTrash.forEachIndexed { index, item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(3), dp(4), dp(3))
            }
            row.addView(TextView(this).apply {
                text = String.format("%03d", index + 1)
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
            }, LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(CheckBox(this).apply {
                setTextColor(themeColor(0xFF182235.toInt()))
                buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()))
                text = item.value
                isChecked = item.id in selectedTrashIds
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedTrashIds.add(item.id) else selectedTrashIds.remove(item.id)
                    selectedSummary.text = "Đã chọn: ${selectedTrashIds.size}/${trash.size} • Có thể khôi phục hoặc xóa vĩnh viễn."
                }
            })
            row.addView(TextView(this).apply {
                text = "${item.value.codePointCount(0, item.value.length)}"
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(themeColor(0xFF667085.toInt()))
                minWidth = dp(30)
            })
            listContainer.addView(row)
        }
        if (trash.size > visibleTrash.size) {
            listContainer.addView(actionButton("Tải thêm • ${visibleTrash.size}/${trash.size}") {
                trashVisibleLimit = (trashVisibleLimit + 100).coerceAtMost(trash.size)
                refreshList()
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
        val draft = bubbleSettingsDraft ?: mutableMapOf(
            BubbleService.KEY_LED_ENABLED to settings.getBoolean(BubbleService.KEY_LED_ENABLED, true),
            BubbleService.KEY_QUICK_PANEL_AUTO_HIDE to settings.getBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, false),
            BubbleService.KEY_AUTO_DIM_ENABLED to settings.getBoolean(BubbleService.KEY_AUTO_DIM_ENABLED, false),
            BubbleService.KEY_AUTO_HIDE_BUBBLE_ENABLED to settings.getBoolean(BubbleService.KEY_AUTO_HIDE_BUBBLE_ENABLED, false),
            BubbleService.KEY_BUBBLE_LOCKED to settings.getBoolean(BubbleService.KEY_BUBBLE_LOCKED, false),
            BubbleService.KEY_TOUCH_GUARD to settings.getBoolean(BubbleService.KEY_TOUCH_GUARD, false),
            BubbleService.KEY_ONE_HAND to settings.getBoolean(BubbleService.KEY_ONE_HAND, false),
            BubbleService.KEY_BUBBLE_HAPTIC to settings.getBoolean(BubbleService.KEY_BUBBLE_HAPTIC, false)
        ).also { bubbleSettingsDraft = it }
        val sizeValue = settings.getInt(BubbleService.KEY_BUBBLE_SIZE, 54).coerceIn(42, 80)
        val opacityValue = settings.getInt(BubbleService.KEY_BUBBLE_OPACITY, 100).coerceIn(30, 100)
        val lockedValue = settings.getBoolean(BubbleService.KEY_BUBBLE_LOCKED, false)
        val mode = settings.getString(BubbleService.KEY_BUBBLE_MODE, BubbleService.MODE_SMART) ?: BubbleService.MODE_SMART
        val delay = settings.getInt(BubbleService.KEY_SMART_DELAY_SECONDS, 120).coerceAtLeast(0)
        val shape = settings.getString(BubbleService.KEY_BUBBLE_SHAPE, BubbleService.SHAPE_ROUND) ?: BubbleService.SHAPE_ROUND
        val appTheme = visual.getString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT) ?: BubbleService.THEME_LIGHT

        fun section(title: String) {
            val icon = when {
                title.contains("GIAO DIỆN") || title.contains("CHỦ ĐỀ") -> "🎨"
                title.contains("BONG BÓNG") || title.contains("KIỂU DÁNG") -> "🫧"
                title.contains("PHẢN HỒI") || title.contains("LED") -> "💡"
                title.contains("TỐC ĐỘ") || title.contains("THAO TÁC") -> "⚡"
                title.contains("LÀM MỜ") || title.contains("ẨN") -> "🌙"
                title.contains("TAY NẮM") -> "↔️"
                title.contains("HỒ SƠ") -> "🗂️"
                title.contains("KÍCH THƯỚC") -> "📐"
                else -> "⚙️"
            }
            val heading = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(20), dp(2), dp(9))
            }
            heading.addView(TextView(this).apply {
                text = icon
                textSize = 17f
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT))
            heading.addView(TextView(this).apply {
                text = title
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(accentColor())
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            listContainer.addView(heading)
        }
        fun info(message: String) {
            val icon = when {
                message.contains("clipboard", true) || message.contains("bảng nhớ tạm", true) -> "🛡️"
                message.contains("kéo", true) || message.contains("tay nắm", true) -> "👆"
                message.contains("thời gian", true) || message.contains("giây", true) -> "⏱️"
                message.contains("màu", true) || message.contains("LED", true) -> "💡"
                else -> "💬"
            }
            val note = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(themeColor(0xFFF3F6FB.toInt()))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), themeColor(0xFFDCE4EF.toInt()))
                }
            }
            note.addView(TextView(this).apply { text = icon; textSize = 17f; gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT))
            val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val summary = message.substringBefore('\n').substringBefore(". ").trim().let { if (it.endsWith(".")) it else "$it…" }
            header.addView(TextView(this).apply { text = summary; textSize = 12f; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setTextColor(themeColor(0xFF667085.toInt())) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val expand = TextView(this).apply { text = "⌄"; textSize = 18f; setTextColor(accentColor()) }
            header.addView(expand)
            val details = TextView(this).apply { text = message; textSize = 12f; setTextColor(themeColor(0xFF667085.toInt())); setLineSpacing(dp(2).toFloat(), 1f); visibility = View.GONE; setPadding(dp(30), dp(7), dp(4), dp(2)) }
            header.setOnClickListener { val open = details.visibility != View.VISIBLE; details.visibility = if (open) View.VISIBLE else View.GONE; expand.text = if (open) "⌃" else "⌄" }
            val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            content.addView(header)
            content.addView(details)
            note.addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            listContainer.addView(note, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
                bottomMargin = dp(10)
            })
        }

        listContainer.addView(TextView(this).apply {
            text = "Giao diện & bong bóng nổi"
            textSize = 19f
            setTextColor(themeColor(0xFF182235.toInt()))
            setPadding(0, dp(10), 0, dp(8))
        })

        section("GIAO DIỆN & CÁ NHÂN HÓA")
        val styleName = when (visual.getString(KEY_UI_STYLE, STYLE_HYBRID)) {
            STYLE_MINIMAL -> "Minimal • Tối giản"
            STYLE_PREMIUM -> "Premium • Sang trọng"
            STYLE_FUTURISTIC -> "Futuristic • Công nghệ"
            else -> "Hybrid • Kết hợp"
        }
        listContainer.addView(actionButton("🎨 Phong cách: $styleName") { showUiStyleChooser() })
        info("Chọn phong cách, xem trước mẫu giao diện rồi áp dụng. Phong cách chỉ thay đổi lớp trình bày, không đổi thao tác cốt lõi.")
        listContainer.addView(actionButton("🌈 Màu nhấn: " + String.format("#%06X", 0xFFFFFF and accentColor())) { showAccentColorChooser() })
        val motionLabel = when (visual.getString(KEY_MOTION_LEVEL, MOTION_LIGHT)) {
            MOTION_OFF -> "Tắt hiệu ứng"
            MOTION_FULL -> "Đầy đủ, mềm mại"
            else -> "Nhẹ, ưu tiên hiệu năng"
        }
        listContainer.addView(actionButton("✨ Chuyển động: $motionLabel") { showMotionChooser() })
        section("CHỦ ĐỀ SÁNG / TỐI")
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
                    @Suppress("DEPRECATION")
                    if (shouldAnimate()) overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                }.setNegativeButton("Hủy", null).show()
        })
        info("Chế độ hệ thống tự theo Android. Chuyển cảnh dùng hiệu ứng mờ nhẹ và tôn trọng cài đặt giảm hoạt ảnh của thiết bị.")
        listContainer.addView(actionButton("↺ Khôi phục giao diện mặc định") {
            AlertDialog.Builder(this).setMessage("Đưa phong cách, màu nhấn, chủ đề và hiệu ứng về mặc định? Các cài đặt bong bóng và dữ liệu tên không bị thay đổi.")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Khôi phục") { _, _ ->
                    val animateTransition = shouldAnimate()
                    visual.edit().remove(KEY_UI_STYLE).remove(KEY_ACCENT_COLOR).remove(KEY_MOTION_LEVEL)
                        .putString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT).apply()
                    recreate()
                    if (animateTransition) overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
                }.show()
        })

        section("QUYỀN RIÊNG TƯ & CLIPBOARD")
        listContainer.addView(actionButton("🛡️ Hướng dẫn tắt thông báo quyền truy cập clipboard") {
            showClipboardPrivacySettingsInfo()
        })
        info("Thông báo bảo mật do Android / nhà sản xuất quản lý, khác với quyền thông báo của ICB. Đường dẫn và khả năng tắt phụ thuộc thiết bị.")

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
        listContainer.addView(actionButton("Thời gian tự thu gọn: " + formatDuration(delay)) {
            val values = intArrayOf(5, 10, 15, 30, 60, 120, 180, 300, 600, 900, 1800, 3600, 7200, 18000, 43200, 86400, 0)
            val labels = arrayOf("5 giây", "10 giây", "15 giây", "30 giây", "1 phút", "2 phút", "3 phút", "5 phút", "10 phút", "15 phút", "30 phút", "1 giờ", "2 giờ", "5 giờ", "12 giờ", "24 giờ", "Không giới hạn", "Tùy chỉnh...")
            AlertDialog.Builder(this).setTitle("Tự thu gọn khi không thao tác")
                .setItems(labels) { dialog, which ->
                    if (which == values.size) {
                        val input = EditText(this).apply {
                            inputType = InputType.TYPE_CLASS_NUMBER
                            hint = "Số giây (0 = không giới hạn)"
                            setText(delay.toString())
                        }
                        AlertDialog.Builder(this).setTitle("Thời gian tùy chỉnh")
                            .setMessage("Nhập số giây. Có thể đặt thời gian dài hoặc nhập 0 để tắt tự thu gọn.")
                            .setView(input)
                            .setNegativeButton("Hủy", null)
                            .setPositiveButton("Lưu") { _, _ ->
                                val seconds = input.text.toString().toLongOrNull()
                                if (seconds == null || seconds < 0 || seconds > Int.MAX_VALUE.toLong()) toast("Nhập số giây từ 0 trở lên, hoặc dùng Không giới hạn.")
                                else saveSmartDelay(seconds.toInt())
                            }.show()
                    } else saveSmartDelay(values[which])
                    dialog.dismiss()
                }.setNegativeButton("Hủy", null).show()
        })
        info("Thời gian tự thu gọn không còn giới hạn 10 giây: có thể chọn nhiều phút/giờ, tự nhập thời gian dài hoặc chọn Không giới hạn. Thời gian này độc lập với tự làm mờ và tự ẩn.")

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
        // Bubble colors are stored as raw ARGB values and must never pass through the app theme palette.
        val colorValues = intArrayOf(0xFF356AE6.toInt(), 0xFF7657D6.toInt(), 0xFF202938.toInt(), 0xFF168C8C.toInt())
        val currentColor = settings.getInt(BubbleService.KEY_BUBBLE_COLOR, colorValues[0])
        listContainer.addView(actionButton("Màu nền bong bóng: " + (colorLabels.getOrNull(colorValues.indexOf(currentColor)) ?: "Tùy chỉnh")) {
            AlertDialog.Builder(this).setTitle("Chọn màu nền")
                .setSingleChoiceItems(colorLabels, colorValues.indexOf(currentColor).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putInt(BubbleService.KEY_BUBBLE_COLOR, colorValues[which]).apply()
                    sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                    dialog.dismiss()
                    refreshList()
                }.setNegativeButton("Hủy", null).show()
        })
        listContainer.addView(actionButton("Nhập mã màu tùy chỉnh") {
            val input = EditText(this).apply { hint = "#356AE6"; setText(String.format("#%06X", 0xFFFFFF and currentColor)) }
            AlertDialog.Builder(this).setTitle("Màu bong bóng tùy chỉnh")
                .setMessage("Nhập mã HEX dạng #RRGGBB.")
                .setView(input).setNegativeButton("Hủy", null)
                .setPositiveButton("Áp dụng") { _, _ ->
                    try {
                        val color = android.graphics.Color.parseColor(input.text.toString().trim())
                        settings.edit().putInt(BubbleService.KEY_BUBBLE_COLOR, color).apply()
                        sendSettingsChanged()
                        refreshList()
                    } catch (_: Exception) { toast("Mã màu không hợp lệ.") }
                }.show()
        })
        val iconValues = arrayOf("▣", "ICB", "✦", "●")
        val iconLabels = arrayOf("Clipboard", "Chữ ICB", "Ngôi sao", "Chấm tròn")
        val currentIcon = settings.getString(BubbleService.KEY_BUBBLE_ICON, "▣") ?: "▣"
        listContainer.addView(actionButton("Biểu tượng: " + (iconLabels.getOrNull(iconValues.indexOf(currentIcon)) ?: currentIcon)) {
            AlertDialog.Builder(this).setTitle("Chọn biểu tượng bong bóng")
                .setSingleChoiceItems(iconLabels, iconValues.indexOf(currentIcon).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putString(BubbleService.KEY_BUBBLE_ICON, iconValues[which]).apply()
                    sendSettingsChanged()
                    dialog.dismiss()
                    refreshList()
                }.setNegativeButton("Hủy", null).show()
        })
        listContainer.addView(actionButton("Nhập biểu tượng / ký tự riêng") {
            val input = EditText(this).apply { hint = "Ví dụ: ✦, ♡, ICB"; setText(currentIcon) }
            AlertDialog.Builder(this).setTitle("Biểu tượng cá nhân")
                .setMessage("Nhập 1–4 ký tự hoặc emoji.")
                .setView(input).setNegativeButton("Hủy", null)
                .setPositiveButton("Lưu") { _, _ ->
                    val icon = input.text.toString()
                    if (icon.isBlank() || icon.length > 8) toast("Biểu tượng cần từ 1 đến 8 ký tự.")
                    else {
                        settings.edit().putString(BubbleService.KEY_BUBBLE_ICON, icon).apply()
                        sendSettingsChanged()
                    }
                }.show()
        })
        val ledEnabled = CheckBox(this).apply { setTextColor(themeColor(0xFF182235.toInt())); buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()));
            text = "Hiển thị đèn LED trạng thái độc lập"
            setTextColor(themeColor(0xFF182235.toInt()))
            isChecked = draft[BubbleService.KEY_LED_ENABLED] ?: settings.getBoolean(BubbleService.KEY_LED_ENABLED, true)
            setOnCheckedChangeListener { _, checked -> draft[BubbleService.KEY_LED_ENABLED] = checked }
        }
        listContainer.addView(ledEnabled)
        addLedLegend()

        section("PHẢN HỒI THAO TÁC")
        val feedbackMode = settings.getString(BubbleService.KEY_FEEDBACK_MODE, BubbleService.FEEDBACK_BOTH)
            ?: BubbleService.FEEDBACK_BOTH
        val feedbackLabels = arrayOf("Đèn LED + thông báo chữ", "Chỉ đèn LED", "Chỉ thông báo chữ", "Tắt phản hồi")
        val feedbackValues = arrayOf(BubbleService.FEEDBACK_BOTH, BubbleService.FEEDBACK_LED,
            BubbleService.FEEDBACK_TEXT, BubbleService.FEEDBACK_NONE)
        val feedbackLabel = feedbackLabels.getOrNull(feedbackValues.indexOf(feedbackMode)) ?: feedbackLabels[0]
        listContainer.addView(actionButton("Kiểu phản hồi: $feedbackLabel") {
            AlertDialog.Builder(this).setTitle("Chọn cách phản hồi thao tác")
                .setSingleChoiceItems(feedbackLabels, feedbackValues.indexOf(feedbackMode).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putString(BubbleService.KEY_FEEDBACK_MODE, feedbackValues[which]).apply()
                    dialog.dismiss()
                    toast("Đã đổi kiểu phản hồi.")
                    refreshList()
                }.setNegativeButton("Hủy", null).show()
        })
        info("Thông báo chữ dùng Toast ngắn, không phải hộp thoại khóa thao tác. Bạn có thể tiếp tục chạm và thao tác ngay; chế độ chỉ LED sẽ không hiện thông báo chữ.")

        section("BẢNG TÁC VỤ NHANH")
        val quickPanelAutoHide = CheckBox(this).apply {
            text = "Tự ẩn Quick Panel khi không thao tác"
            setTextColor(themeColor(0xFF182235.toInt()))
            buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()))
            isChecked = draft[BubbleService.KEY_QUICK_PANEL_AUTO_HIDE] ?: settings.getBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, false)
            setOnCheckedChangeListener { _, checked -> draft[BubbleService.KEY_QUICK_PANEL_AUTO_HIDE] = checked }
        }
        listContainer.addView(quickPanelAutoHide)
        listContainer.addView(actionButton("Thời gian tự ẩn Quick Panel: " + formatDuration(settings.getInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, 30))) {
            chooseSeconds("Thời gian tự ẩn Quick Panel", settings.getInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, 30)) {
                settings.edit().putInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, it).apply()
                sendSettingsChanged()
                refreshList()
            }
        })
        info("Quick Panel luôn không lấy focus và không tự mở bàn phím. Có thể tắt tự ẩn hoặc đặt thời gian dài riêng.")
        section("TỐC ĐỘ PHẢN HỒI CỬ CHỈ")
        val doubleTapWindow = settings.getInt(BubbleService.KEY_DOUBLE_TAP_WINDOW_MS, 220).coerceIn(150, 400)
        listContainer.addView(actionButton("Khoảng nhận diện chạm đôi: ${doubleTapWindow} ms") {
            val values = intArrayOf(150, 180, 200, 220, 250, 280, 320, 360, 400)
            val labels = values.map { "${it} ms" }.toTypedArray()
            AlertDialog.Builder(this).setTitle("Thời gian phân biệt chạm đơn / chạm đôi")
                .setSingleChoiceItems(labels, values.indexOf(doubleTapWindow).coerceAtLeast(0)) { dialog, which ->
                    settings.edit().putInt(BubbleService.KEY_DOUBLE_TAP_WINDOW_MS, values[which]).apply()
                    sendSettingsChanged()
                    dialog.dismiss()
                    refreshList()
                }.setNegativeButton("Hủy", null).show()
        })
        info("Đề xuất mặc định 220 ms: giảm độ trễ chạm đơn nhưng vẫn có khoảng nhận diện chạm đôi. Nếu thường chạm nhầm mở Quick Panel, tăng lên 250–320 ms; nếu ưu tiên phản hồi nhanh, thử 180–200 ms.")
        
        section("TỰ ĐỘNG LÀM MỜ & ẨN")
        val autoDim = CheckBox(this).apply { setTextColor(themeColor(0xFF182235.toInt())); buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()));
            text = "Tự làm mờ bóng sau một khoảng không thao tác"
            setTextColor(themeColor(0xFF182235.toInt()))
            isChecked = draft[BubbleService.KEY_AUTO_DIM_ENABLED] ?: settings.getBoolean(BubbleService.KEY_AUTO_DIM_ENABLED, false)
            setOnCheckedChangeListener { _, checked -> draft[BubbleService.KEY_AUTO_DIM_ENABLED] = checked }
        }
        listContainer.addView(autoDim)
        listContainer.addView(actionButton("Thời gian làm mờ: " + formatDuration(settings.getInt(BubbleService.KEY_AUTO_DIM_SECONDS, 30))) {
            chooseSeconds("Chọn thời gian tự làm mờ", settings.getInt(BubbleService.KEY_AUTO_DIM_SECONDS, 30)) {
                settings.edit().putInt(BubbleService.KEY_AUTO_DIM_SECONDS, it).apply()
                sendSettingsChanged()
                refreshList()
            }
        })
        val autoHide = CheckBox(this).apply { setTextColor(themeColor(0xFF182235.toInt())); buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()));
            text = "Tự ẩn bubble, giữ tay nắm gọi lại sau một khoảng không thao tác"
            setTextColor(themeColor(0xFF182235.toInt()))
            isChecked = draft[BubbleService.KEY_AUTO_HIDE_BUBBLE_ENABLED] ?: settings.getBoolean(BubbleService.KEY_AUTO_HIDE_BUBBLE_ENABLED, false)
            setOnCheckedChangeListener { _, checked -> draft[BubbleService.KEY_AUTO_HIDE_BUBBLE_ENABLED] = checked }
        }
        listContainer.addView(autoHide)
        listContainer.addView(actionButton("Thời gian tự ẩn: " + formatDuration(settings.getInt(BubbleService.KEY_AUTO_HIDE_BUBBLE_SECONDS, 300))) {
            chooseSeconds("Chọn thời gian tự ẩn", settings.getInt(BubbleService.KEY_AUTO_HIDE_BUBBLE_SECONDS, 300)) {
                settings.edit().putInt(BubbleService.KEY_AUTO_HIDE_BUBBLE_SECONDS, it).apply()
                sendSettingsChanged()
                refreshList()
            }
        })
        listContainer.addView(actionButton("Hiện lại bóng nổi") {
            settings.edit().putBoolean(BubbleService.KEY_BUBBLE_HIDDEN, false).apply()
            sendSettingsChanged()
            toast("Đã yêu cầu hiện lại bóng nổi.")
        })
        section("TAY NẮM GỌI LẠI KHI ĐANG DÙNG ỨNG DỤNG KHÁC")
        info("Khi ICB tự ẩn, một tay nắm nhỏ không lấy focus sẽ nằm sát cạnh màn hình. Chạm tay nắm để gọi bubble trở lại mà không cần thoát ứng dụng đang dùng. Kéo bubble xuống X vẫn là lệnh tắt hẳn dịch vụ.")
        val handleOpacity = settings.getInt(BubbleService.KEY_EDGE_HANDLE_OPACITY, 45).coerceIn(10, 100)
        val handleOpacityLabel = TextView(this).apply {
            text = "Độ rõ tay nắm: $handleOpacity%"
            setTextColor(themeColor(0xFF182235.toInt()))
        }
        listContainer.addView(handleOpacityLabel)
        listContainer.addView(SeekBar(this).apply {
            max = 90
            progress = handleOpacity - 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    handleOpacityLabel.text = "Độ rõ tay nắm: ${progress + 10}%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    settings.edit().putInt(BubbleService.KEY_EDGE_HANDLE_OPACITY, seekBar?.progress?.plus(10) ?: handleOpacity).apply()
                    sendSettingsChanged()
                }
            })
        })
        val handleWidth = settings.getInt(BubbleService.KEY_EDGE_HANDLE_WIDTH, 22).coerceIn(14, 44)
        val handleWidthLabel = TextView(this).apply {
            text = "Độ rộng tay nắm: $handleWidth dp"
            setTextColor(themeColor(0xFF182235.toInt()))
        }
        listContainer.addView(handleWidthLabel)
        listContainer.addView(SeekBar(this).apply {
            max = 30
            progress = handleWidth - 14
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    handleWidthLabel.text = "Độ rộng tay nắm: ${progress + 14} dp"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    settings.edit().putInt(BubbleService.KEY_EDGE_HANDLE_WIDTH, seekBar?.progress?.plus(14) ?: handleWidth).apply()
                    sendSettingsChanged()
                }
            })
        })
        if (!settings.contains(BubbleService.KEY_EDGE_HANDLE_POSITION_MODE) && settings.contains("edge_handle_right")) {
            val legacyMode = if (settings.getBoolean("edge_handle_right", false)) "right" else "left"
            settings.edit().putString(BubbleService.KEY_EDGE_HANDLE_POSITION_MODE, legacyMode).apply()
        }
        val handlePositionMode = settings.getString(BubbleService.KEY_EDGE_HANDLE_POSITION_MODE, "auto") ?: "auto"
        val handlePositionLabel = when (handlePositionMode) {
            "left" -> "Cạnh trái"
            "right" -> "Cạnh phải"
            else -> "Tự theo vị trí bubble (giữa ưu tiên phải)"
        }
        listContainer.addView(actionButton("Vị trí tay nắm: $handlePositionLabel") {
            val next = when (handlePositionMode) { "auto" -> "left"; "left" -> "right"; else -> "auto" }
            settings.edit().putString(BubbleService.KEY_EDGE_HANDLE_POSITION_MODE, next).apply()
            sendSettingsChanged()
            refreshList()
        })
        val handleHeight = settings.getInt(BubbleService.KEY_EDGE_HANDLE_HEIGHT, 76).coerceIn(40, 140)
        val handleHeightLabel = TextView(this).apply { text = "Chiều cao tay nắm: $handleHeight dp"; setTextColor(themeColor(0xFF182235.toInt())) }
        listContainer.addView(handleHeightLabel)
        listContainer.addView(SeekBar(this).apply {
            max = 100; progress = handleHeight - 40
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { handleHeightLabel.text = "Chiều cao tay nắm: ${progress + 40} dp" }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) { settings.edit().putInt(BubbleService.KEY_EDGE_HANDLE_HEIGHT, (seekBar?.progress ?: 36) + 40).apply(); sendSettingsChanged() }
            })
        })
        val handleRadius = settings.getInt(BubbleService.KEY_EDGE_HANDLE_RADIUS, 14).coerceIn(4, 28)
        val handleRadiusLabel = TextView(this).apply { text = "Bo góc tay nắm: $handleRadius dp"; setTextColor(themeColor(0xFF182235.toInt())) }
        listContainer.addView(handleRadiusLabel)
        listContainer.addView(SeekBar(this).apply {
            max = 24; progress = handleRadius - 4
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { handleRadiusLabel.text = "Bo góc tay nắm: ${progress + 4} dp" }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) { settings.edit().putInt(BubbleService.KEY_EDGE_HANDLE_RADIUS, (seekBar?.progress ?: 10) + 4).apply(); sendSettingsChanged() }
            })
        })
        val handleTextSize = settings.getInt(BubbleService.KEY_EDGE_HANDLE_TEXT_SIZE, 16).coerceIn(12, 24)
        val handleTextSizeLabel = TextView(this).apply { text = "Cỡ ký hiệu: $handleTextSize sp"; setTextColor(themeColor(0xFF182235.toInt())) }
        listContainer.addView(handleTextSizeLabel)
        listContainer.addView(SeekBar(this).apply {
            max = 12; progress = handleTextSize - 12
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { handleTextSizeLabel.text = "Cỡ ký hiệu: ${progress + 12} sp" }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) { settings.edit().putInt(BubbleService.KEY_EDGE_HANDLE_TEXT_SIZE, (seekBar?.progress ?: 4) + 12).apply(); sendSettingsChanged() }
            })
        })
        listContainer.addView(actionButton("Ký hiệu tay nắm: " + (settings.getString(BubbleService.KEY_EDGE_HANDLE_LABEL, "‹") ?: "‹")) {
            val input = EditText(this).apply { setText(settings.getString(BubbleService.KEY_EDGE_HANDLE_LABEL, "‹") ?: "‹"); hint = "1–4 ký tự" }
            AlertDialog.Builder(this).setTitle("Ký hiệu gọi lại").setView(input)
                .setNegativeButton("Hủy", null).setPositiveButton("Lưu") { _, _ ->
                    val value = input.text.toString()
                    if (value.isBlank() || value.length > 4) toast("Ký hiệu cần từ 1 đến 4 ký tự.")
                    else { settings.edit().putString(BubbleService.KEY_EDGE_HANDLE_LABEL, value).apply(); sendSettingsChanged(); refreshList() }
                }.show()
        })
        listContainer.addView(actionButton("Màu nền tay nắm") { editHandleColor("Màu nền tay nắm", BubbleService.KEY_EDGE_HANDLE_COLOR) })
        listContainer.addView(actionButton("Màu ký hiệu tay nắm") { editHandleColor("Màu ký hiệu tay nắm", BubbleService.KEY_EDGE_HANDLE_TEXT_COLOR) })
        info("Độ sáng bubble khi hoạt động và độ mờ khi chờ được lưu riêng. Tay nắm có thể chỉnh vị trí, độ rõ, độ rộng, chiều cao, bo góc, ký hiệu, cỡ chữ và màu sắc.")
        info("Tự làm mờ, tự ẩn và tự thu gọn hoạt động độc lập. Chạm/kéo bubble sẽ khôi phục độ hiển thị hoạt động.")
        
        section("HỒ SƠ SỬ DỤNG NHANH")
        listContainer.addView(actionButton("Áp dụng hồ sơ: Tập trung / Quản lý / Ban đêm") {
            val labels = arrayOf("Tập trung – gọn, trong suốt", "Quản lý – dễ nhìn, thao tác", "Ban đêm – tối, dịu mắt")
            AlertDialog.Builder(this).setTitle("Chọn hồ sơ")
                .setItems(labels) { _, which ->
                    val bubbleEdit = settings.edit()
                    val visualEdit = visual.edit()
                    when (which) {
                        0 -> {
                            bubbleEdit.putString(BubbleService.KEY_BUBBLE_MODE, BubbleService.MODE_SMART)
                                .putInt(BubbleService.KEY_SMART_DELAY_SECONDS, 120)
                                .putInt(BubbleService.KEY_BUBBLE_SIZE, 48)
                                .putInt(BubbleService.KEY_BUBBLE_OPACITY, 72)
                                .putBoolean(BubbleService.KEY_AUTO_DIM_ENABLED, false)
                                .putBoolean(BubbleService.KEY_AUTO_HIDE_BUBBLE_ENABLED, false)
                                .putBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, true)
                                .putInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, 180)
                            visualEdit.putString(BubbleService.KEY_APP_THEME, BubbleService.THEME_SYSTEM)
                        }
                        1 -> {
                            bubbleEdit.putString(BubbleService.KEY_BUBBLE_MODE, BubbleService.MODE_MANUAL)
                                .putInt(BubbleService.KEY_BUBBLE_SIZE, 64)
                                .putInt(BubbleService.KEY_BUBBLE_OPACITY, 100)
                                .putBoolean(BubbleService.KEY_AUTO_DIM_ENABLED, false)
                                .putBoolean(BubbleService.KEY_AUTO_HIDE_BUBBLE_ENABLED, false)
                                .putBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, false)
                            visualEdit.putString(BubbleService.KEY_APP_THEME, BubbleService.THEME_LIGHT)
                        }
                        else -> {
                            bubbleEdit.putString(BubbleService.KEY_BUBBLE_MODE, BubbleService.MODE_SMART)
                                .putInt(BubbleService.KEY_SMART_DELAY_SECONDS, 300)
                                .putInt(BubbleService.KEY_BUBBLE_SIZE, 46)
                                .putInt(BubbleService.KEY_BUBBLE_OPACITY, 65)
                                .putBoolean(BubbleService.KEY_AUTO_DIM_ENABLED, true)
                                .putInt(BubbleService.KEY_AUTO_DIM_SECONDS, 60)
                                .putInt(BubbleService.KEY_DIM_OPACITY, 32)
                                .putBoolean(BubbleService.KEY_AUTO_HIDE_BUBBLE_ENABLED, false)
                                .putBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, true)
                                .putInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, 300)
                            visualEdit.putString(BubbleService.KEY_APP_THEME, BubbleService.THEME_DARK)
                        }
                    }
                    bubbleEdit.apply()
                    visualEdit.apply()
                    bubbleSettingsDraft = null
                    sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
                    recreate()
                }.show()
        })
        listContainer.addView(actionButton("Lưu cấu hình hiện tại thành hồ sơ cá nhân") { saveCustomProfile() })
        listContainer.addView(actionButton("Áp dụng hồ sơ cá nhân đã lưu") { applyCustomProfile() })
        listContainer.addView(actionButton("Xóa hồ sơ cá nhân") { deleteCustomProfile() })
        info("Hồ sơ mẫu là điểm bắt đầu, không khóa cài đặt. Có thể chỉnh từng mục rồi lưu nhiều hồ sơ cá nhân; hồ sơ chỉ chứa thiết lập, không chứa danh sách tên hay lịch sử.")

        section("KÍCH THƯỚC & ĐỘ TRONG SUỐT")
        val sizeLabel = TextView(this).apply { text = "Kích thước: $sizeValue dp"; setTextColor(themeColor(0xFF182235.toInt())) }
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
        val opacityLabel = TextView(this).apply { text = "Độ trong suốt: $opacityValue%"; setTextColor(themeColor(0xFF182235.toInt())) }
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
        val locked = CheckBox(this).apply { setTextColor(themeColor(0xFF182235.toInt())); buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()));
            text = "Khóa vị trí (không cho kéo bong bóng)"
            setTextColor(themeColor(0xFF182235.toInt()))
            isChecked = draft[BubbleService.KEY_BUBBLE_LOCKED] ?: lockedValue
            setOnCheckedChangeListener { _, checked -> draft[BubbleService.KEY_BUBBLE_LOCKED] = checked }
        }
        listContainer.addView(locked)
        val touchGuard = CheckBox(this).apply { setTextColor(themeColor(0xFF182235.toInt())); buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()));
            text = "Chống chạm nhầm (bỏ qua chạm quá nhanh)"
            setTextColor(themeColor(0xFF182235.toInt()))
            isChecked = draft[BubbleService.KEY_TOUCH_GUARD] ?: settings.getBoolean(BubbleService.KEY_TOUCH_GUARD, false)
            setOnCheckedChangeListener { _, checked -> draft[BubbleService.KEY_TOUCH_GUARD] = checked }
        }
        listContainer.addView(touchGuard)
        val oneHand = CheckBox(this).apply { setTextColor(themeColor(0xFF182235.toInt())); buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()));
            text = "Ưu tiên vị trí thấp, dễ chạm bằng một tay"
            setTextColor(themeColor(0xFF182235.toInt()))
            isChecked = draft[BubbleService.KEY_ONE_HAND] ?: settings.getBoolean(BubbleService.KEY_ONE_HAND, false)
            setOnCheckedChangeListener { _, checked -> draft[BubbleService.KEY_ONE_HAND] = checked }
        }
        listContainer.addView(oneHand)
        val haptic = CheckBox(this).apply { setTextColor(themeColor(0xFF182235.toInt())); buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()));
            text = "Rung nhẹ khi chạm thu thập"
            setTextColor(themeColor(0xFF182235.toInt()))
            isChecked = draft[BubbleService.KEY_BUBBLE_HAPTIC] ?: settings.getBoolean(BubbleService.KEY_BUBBLE_HAPTIC, false)
            setOnCheckedChangeListener { _, checked -> draft[BubbleService.KEY_BUBBLE_HAPTIC] = checked }
        }
        listContainer.addView(haptic)

        section("THAO TÁC & NƠI LƯU")
        val defaultGroupName = Store.getDefaultCaptureGroupName(this)
        listContainer.addView(actionButton("Nơi lưu nội dung mới: " + defaultGroupName) {
            val groups = Store.getGroups(this)
            val labels = listOf("Chưa phân nhóm") + groups.map { it.name }
            val ids = listOf(Store.UNCATEGORIZED_ID) + groups.map { it.id }
            AlertDialog.Builder(this).setTitle("Chọn nơi lưu mặc định")
                .setItems(labels.toTypedArray()) { _, which ->
                    if (Store.setDefaultCaptureGroupId(this, ids[which])) {
                        toast("Nội dung mới sẽ được lưu vào " + labels[which] + ".")
                    } else toast("Không thể đổi nơi lưu.")
                    refreshList()
                }.show()
        })
        listContainer.addView(actionButton("Áp dụng cài đặt bong bóng") {
            settings.edit()
                .putBoolean(BubbleService.KEY_AUTO_DIM_ENABLED, autoDim.isChecked)
                .putBoolean(BubbleService.KEY_AUTO_HIDE_BUBBLE_ENABLED, autoHide.isChecked)
                .putBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, quickPanelAutoHide.isChecked)
                .putInt(BubbleService.KEY_BUBBLE_SIZE, sizeBar.progress + 42)
                .putInt(BubbleService.KEY_BUBBLE_OPACITY, opacityBar.progress + 30)
                .putBoolean(BubbleService.KEY_BUBBLE_LOCKED, locked.isChecked)
                .putBoolean(BubbleService.KEY_TOUCH_GUARD, touchGuard.isChecked)
                .putBoolean(BubbleService.KEY_ONE_HAND, oneHand.isChecked)
                .putBoolean(BubbleService.KEY_BUBBLE_HAPTIC, haptic.isChecked)
                .putBoolean(BubbleService.KEY_LED_ENABLED, ledEnabled.isChecked)
                .apply()
            bubbleSettingsDraft = null
            sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
            toast("Đã áp dụng cài đặt bong bóng.")
        })
        listContainer.addView(actionButton("Đặt lại vị trí mặc định") {
            settings.edit().remove(BubbleService.KEY_BUBBLE_X).remove(BubbleService.KEY_BUBBLE_Y).apply()
            sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
            toast("Đã đặt lại vị trí.")
        })
        info("Giữ yên đến hết thời gian nhấn giữ rồi thả để mở danh sách quản lý. Kéo bóng sẽ di chuyển ngay khi vượt ngưỡng cảm ứng, không cần chờ 550 ms. Khi kéo, vùng × xuất hiện phía dưới: thả vào đó để tắt hẳn dịch vụ. Muốn chạy lại, mở ứng dụng và bật ICB.")
    }

    private fun showUiStyleChooser() {
        val prefs = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        val names = arrayOf("Minimal • Tối giản", "Premium • Sang trọng", "Futuristic • Công nghệ", "Hybrid • Kết hợp")
        val values = arrayOf(STYLE_MINIMAL, STYLE_PREMIUM, STYLE_FUTURISTIC, STYLE_HYBRID)
        var selected = prefs.getString(KEY_UI_STYLE, STYLE_HYBRID) ?: STYLE_HYBRID
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(4)) }
        val radios = android.widget.RadioGroup(this).apply { orientation = android.widget.RadioGroup.VERTICAL }
        values.forEachIndexed { index, value ->
            radios.addView(android.widget.RadioButton(this).apply {
                id = View.generateViewId(); text = names[index]; textSize = 14f
                setTextColor(themeColor(0xFF182235.toInt())); tag = value; isChecked = value == selected
            })
        }
        val preview = TextView(this).apply {
            text = "ICB  •  Xem trước giao diện\n▣  Bong bóng nổi     ●  Đèn LED\nNội dung và thao tác vẫn giữ nguyên."
            textSize = 13f; setTextColor(themeColor(0xFF182235.toInt()))
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(themeColor(0xFFF3F6FB.toInt())); cornerRadius = dp(18).toFloat()
                setStroke(dp(1), themeColor(0xFFDCE4EF.toInt()))
            }
        }
        fun updateStylePreview() {
            val colors = when (selected) {
                STYLE_MINIMAL -> intArrayOf(0xFFFCFDFE.toInt(), 0xFF536B7A.toInt(), 0xFF20272D.toInt())
                STYLE_PREMIUM -> intArrayOf(0xFFFFFBF6.toInt(), 0xFF946B4D.toInt(), 0xFF342A24.toInt())
                STYLE_FUTURISTIC -> intArrayOf(0xFF071722.toInt(), 0xFF00AFC2.toInt(), 0xFFE4F7FA.toInt())
                else -> intArrayOf(0xFFFFFFFF.toInt(), 0xFF356AE6.toInt(), 0xFF182235.toInt())
            }
            preview.text = "${names[values.indexOf(selected)]}\n▣  Bong bóng nổi     ●  Đèn LED\nMàu nhấn và bề mặt thay đổi theo phong cách."
            preview.setTextColor(colors[2])
            preview.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(colors[0]); cornerRadius = dp(18).toFloat()
                setStroke(dp(1), colors[1])
            }
        }
        radios.setOnCheckedChangeListener { group, checkedId ->
            selected = group.findViewById<android.widget.RadioButton>(checkedId)?.tag as? String ?: STYLE_HYBRID
            updateStylePreview()
        }
        updateStylePreview()
        panel.addView(TextView(this).apply {
            text = "Chọn phong cách. Khung bên dưới là bản xem trước; áp dụng sẽ làm mới giao diện."
            textSize = 12f; setTextColor(themeColor(0xFF667085.toInt())); setPadding(0, 0, 0, dp(8))
        })
        panel.addView(radios); panel.addView(preview)
        AlertDialog.Builder(this).setTitle("🎨 Phong cách giao diện").setView(panel)
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Áp dụng") { _, _ ->
                prefs.edit().putString(KEY_UI_STYLE, selected).apply()
                recreate()
                @Suppress("DEPRECATION")
                if (shouldAnimate()) overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }.show()
    }

    private fun showAccentColorChooser() {
        val prefs = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        val labels = arrayOf("Xanh dương", "Tím", "Xanh ngọc", "Hổ phách", "Hồng", "Nhập mã HEX…")
        val colors = intArrayOf(0xFF356AE6.toInt(), 0xFF7657D6.toInt(), 0xFF168C8C.toInt(), 0xFFB7791F.toInt(), 0xFFD45D8C.toInt())
        AlertDialog.Builder(this).setTitle("🌈 Chọn màu nhấn")
            .setItems(labels) { _, which ->
                if (which < colors.size) {
                    prefs.edit().putInt(KEY_ACCENT_COLOR, colors[which]).apply(); refreshList()
                } else {
                    val input = EditText(this).apply { hint = "#356AE6" }
                    AlertDialog.Builder(this).setTitle("Màu nhấn tùy chỉnh").setView(input)
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Lưu") { _, _ ->
                            try {
                                prefs.edit().putInt(KEY_ACCENT_COLOR, android.graphics.Color.parseColor(input.text.toString().trim())).apply()
                                refreshList()
                            } catch (_: Exception) { toast("Mã màu không hợp lệ.") }
                        }.show()
                }
            }.setNeutralButton("Dùng màu mặc định của phong cách") { _, _ ->
                prefs.edit().remove(KEY_ACCENT_COLOR).apply(); refreshList()
            }.setNegativeButton("Đóng", null).show()
    }

    private fun showMotionChooser() {
        val prefs = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
        val labels = arrayOf("Tắt hiệu ứng", "Nhẹ, ưu tiên hiệu năng", "Đầy đủ, mềm mại")
        val values = arrayOf(MOTION_OFF, MOTION_LIGHT, MOTION_FULL)
        val current = prefs.getString(KEY_MOTION_LEVEL, MOTION_LIGHT) ?: MOTION_LIGHT
        AlertDialog.Builder(this).setTitle("✨ Mức độ chuyển động")
            .setSingleChoiceItems(labels, values.indexOf(current).coerceAtLeast(0)) { dialog, which ->
                prefs.edit().putString(KEY_MOTION_LEVEL, values[which]).apply()
                dialog.dismiss(); refreshList()
            }.setNegativeButton("Hủy", null).show()
    }

    private fun formatDuration(seconds: Int): String = when {
        seconds <= 0 -> "Không giới hạn"
        seconds < 60 -> "$seconds giây"
        seconds % 3600 == 0 -> "${seconds / 3600} giờ"
        seconds % 60 == 0 -> "${seconds / 60} phút"
        else -> "$seconds giây"
    }

    private fun editHandleColor(title: String, key: String) {
        val current = getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE).getInt(
            key, if (key == BubbleService.KEY_EDGE_HANDLE_COLOR) 0xCC26364A.toInt() else android.graphics.Color.WHITE
        )
        val input = EditText(this).apply { hint = "#RRGGBB hoặc #AARRGGBB"; setText(String.format("#%08X", current)) }
        AlertDialog.Builder(this).setTitle(title).setMessage("Nhập mã màu HEX. Có thể dùng 6 hoặc 8 ký tự sau dấu #.")
            .setView(input).setNegativeButton("Hủy", null).setPositiveButton("Lưu") { _, _ ->
                try {
                    val color = android.graphics.Color.parseColor(input.text.toString().trim())
                    getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE).edit().putInt(key, color).apply()
                    sendSettingsChanged()
                } catch (_: Exception) { toast("Mã màu không hợp lệ.") }
            }.show()
    }

    private fun saveSmartDelay(seconds: Int) {
        getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE).edit()
            .putInt(BubbleService.KEY_SMART_DELAY_SECONDS, seconds).apply()
        sendSettingsChanged()
        refreshList()
    }

    private fun sendSettingsChanged() {
        sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
    }

    private fun chooseSeconds(title: String, current: Int, onSelected: (Int) -> Unit) {
        val values = intArrayOf(5, 10, 15, 30, 60, 120, 300, 600, 1800, 3600, 0)
        val labels = arrayOf("5 giây", "10 giây", "15 giây", "30 giây", "1 phút", "2 phút", "5 phút", "10 phút", "30 phút", "1 giờ", "Không giới hạn", "Tùy chỉnh...")
        AlertDialog.Builder(this).setTitle(title).setItems(labels) { _, which ->
            if (which < values.size) onSelected(values[which]) else {
                val input = EditText(this).apply {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    hint = "Số giây (0 = không giới hạn)"
                    setText(current.toString())
                }
                AlertDialog.Builder(this).setTitle("Thời gian tùy chỉnh").setView(input)
                    .setNegativeButton("Hủy", null)
                    .setPositiveButton("Lưu") { _, _ ->
                        val value = input.text.toString().toLongOrNull()
                        if (value == null || value < 0 || value > Int.MAX_VALUE.toLong()) toast("Giá trị thời gian không hợp lệ.")
                        else onSelected(value.toInt())
                    }.show()
            }
        }.setNegativeButton("Hủy", null).show()
    }

    private fun saveCustomProfile() {
        val input = EditText(this).apply { hint = "Tên hồ sơ"; inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(this).setTitle("Lưu hồ sơ cá nhân").setMessage("Lưu các cài đặt hiện tại của bóng nổi và giao diện.")
            .setView(input).setNegativeButton("Hủy", null).setPositiveButton("Lưu") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) { toast("Hãy nhập tên hồ sơ."); return@setPositiveButton }
                val bubblePrefs = getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE)
                val visualPrefs = getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE)
                val bubbleSnapshot = JSONObject()
                bubblePrefs.all.forEach { (key, value) ->
                    if (key !in setOf(BubbleService.KEY_BUBBLE_X, BubbleService.KEY_BUBBLE_Y, BubbleService.KEY_BUBBLE_RUNNING, BubbleService.KEY_BUBBLE_HIDDEN)) {
                        bubbleSnapshot.put(key, value)
                    }
                }
                val visualSnapshot = JSONObject()
                visualPrefs.all.forEach { (key, value) -> visualSnapshot.put(key, value) }
                val prefs = getSharedPreferences("icb_personal_profiles", MODE_PRIVATE)
                val profiles = try { JSONArray(prefs.getString("profiles", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
                val item = JSONObject().put("name", name).put("bubble", bubbleSnapshot).put("visual", visualSnapshot)
                val updated = JSONArray()
                for (i in 0 until profiles.length()) {
                    val old = profiles.optJSONObject(i) ?: continue
                    if (!old.optString("name").equals(name, true)) updated.put(old)
                }
                updated.put(item)
                prefs.edit().putString("profiles", updated.toString()).apply()
                toast("Đã lưu hồ sơ: $name")
            }.show()
    }

    private fun applyCustomProfile() {
        val profiles = try { JSONArray(getSharedPreferences("icb_personal_profiles", MODE_PRIVATE).getString("profiles", "[]") ?: "[]") }
            catch (_: Exception) { JSONArray() }
        if (profiles.length() == 0) { toast("Chưa có hồ sơ cá nhân."); return }
        val items = (0 until profiles.length()).mapNotNull { profiles.optJSONObject(it) }
        AlertDialog.Builder(this).setTitle("Chọn hồ sơ cá nhân")
            .setItems(items.map { it.optString("name") }.toTypedArray()) { _, which ->
                val item = items[which]
                applyProfileObject(getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE), item.optJSONObject("bubble"))
                applyProfileObject(getSharedPreferences(BubbleService.VISUAL_PREFS, MODE_PRIVATE), item.optJSONObject("visual"))
                bubbleSettingsDraft = null
                sendSettingsChanged()
                recreate()
                if (shouldAnimate()) overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }.setNegativeButton("Hủy", null).show()
    }

    private fun applyProfileObject(prefs: android.content.SharedPreferences, values: JSONObject?) {
        if (values == null) return
        val edit = prefs.edit()
        val keys = values.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            when (val value = values.opt(key)) {
                is Boolean -> edit.putBoolean(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Number -> edit.putFloat(key, value.toFloat())
                is String -> edit.putString(key, value)
            }
        }
        edit.apply()
    }

    private fun deleteCustomProfile() {
        val prefs = getSharedPreferences("icb_personal_profiles", MODE_PRIVATE)
        val profiles = try { JSONArray(prefs.getString("profiles", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        if (profiles.length() == 0) { toast("Chưa có hồ sơ cá nhân."); return }
        val items = (0 until profiles.length()).mapNotNull { profiles.optJSONObject(it) }
        AlertDialog.Builder(this).setTitle("Xóa hồ sơ cá nhân")
            .setItems(items.map { it.optString("name") }.toTypedArray()) { _, which ->
                val next = JSONArray()
                items.forEachIndexed { index, item -> if (index != which) next.put(item) }
                prefs.edit().putString("profiles", next.toString()).apply()
                toast("Đã xóa hồ sơ.")
            }.setNegativeButton("Hủy", null).show()
    }

    private fun renderBackup() {
        val backupLabels = Store.getAutomaticBackupLabels(this)
        val entryCount = Store.getEntries(this).size
        val groupCount = Store.getGroups(this).size
        listContainer.addView(TextView(this).apply {
            text = "TRUNG TÂM BẢO VỆ DỮ LIỆU\n$entryCount nội dung • $groupCount thư mục • ${backupLabels.size} điểm khôi phục\nBản sao gần nhất: ${backupLabels.firstOrNull() ?: "Chưa có bản sao tự động"}"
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
                .setMessage("Hiện có $entryCount nội dung, $groupCount thư mục và ${Store.getRecent(this).size} hoạt động gần đây.\n\nBản sao tự động: ${backupLabels.size}/10.\n\nKhuyến nghị: xuất JSON định kỳ và xem trước tệp trước khi gộp hoặc thay thế.")
                .setPositiveButton("Đã hiểu", null).show()
        })
        listContainer.addView(TextView(this).apply {
            text = "Nhập / Xuất dữ liệu • TXT cho danh sách tên, Excel cho bảng quản lý, JSON cho sao lưu đầy đủ. Tự động giữ tối đa 10 điểm khôi phục."
            textSize = 15f; setPadding(0, dp(8), 0, dp(8))
        })
        if (backupLabels.isNotEmpty()) {
            val backupHeader = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(8), dp(6), dp(8))
            }
            backupHeader.addView(TextView(this).apply {
                text = "STT"
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(themeColor(0xFF667085.toInt()))
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.WRAP_CONTENT))
            backupHeader.addView(TextView(this).apply {
                text = "Bản sao lưu"
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(themeColor(0xFF667085.toInt()))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            backupHeader.addView(TextView(this).apply {
                text = "Trạng thái"
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(themeColor(0xFF667085.toInt()))
                gravity = Gravity.END
            }, LinearLayout.LayoutParams(dp(88), ViewGroup.LayoutParams.WRAP_CONTENT))
            listContainer.addView(backupHeader)
            backupLabels.forEachIndexed { index, label ->
                val backupRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6), dp(7), dp(6), dp(7))
                }
                backupRow.addView(TextView(this).apply {
                    text = String.format("%02d", index + 1)
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(themeColor(0xFF667085.toInt()))
                }, LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.WRAP_CONTENT))
                backupRow.addView(TextView(this).apply {
                    text = label
                    textSize = 12f
                    setTextColor(themeColor(0xFF182235.toInt()))
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                backupRow.addView(TextView(this).apply {
                    text = "Đã lưu"
                    textSize = 11f
                    gravity = Gravity.END
                    setTextColor(themeColor(0xFF16804A.toInt()))
                }, LinearLayout.LayoutParams(dp(88), ViewGroup.LayoutParams.WRAP_CONTENT))
                listContainer.addView(backupRow)
                listContainer.addView(View(this).apply {
                    setBackgroundColor(themeColor(0xFFE6EAF0.toInt()))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                })
            }
        }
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
        if (requestCode == REQUEST_GROUP_LOGO) {
            val groupId = pendingLogoGroupId
            pendingLogoGroupId = null
            if (resultCode == RESULT_OK && groupId != null) {
                val logoUri = data?.data
                if (logoUri != null) {
                    try {
                        contentResolver.takePersistableUriPermission(logoUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        Store.updateGroupAppearance(this, groupId, logoUri = logoUri.toString())
                        toast("Đã cập nhật logo thư mục.")
                    } catch (_: Exception) {
                        toast("Không thể lưu quyền truy cập ảnh này.")
                    }
                    refreshList()
                }
            }
            return
        }
        if (resultCode != RESULT_OK) {
            if (requestCode == REQUEST_EXPORT) pendingJsonExport = null
            return
        }
        val uri = data?.data ?: run {
            if (requestCode == REQUEST_EXPORT) pendingJsonExport = null
            return
        }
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
                REQUEST_EXPORT_TXT -> DataTransfer.exportTxtStructured(
                    pendingExportEntries ?: Store.getEntries(this),
                    pendingExportGroups ?: Store.getGroups(this)
                )
                REQUEST_EXPORT_XLSX -> DataTransfer.exportXlsx(
                    pendingExportEntries ?: Store.getEntries(this),
                    pendingExportGroups ?: Store.getGroups(this)
                )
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
            pendingExportEntries = null
            pendingExportGroups = null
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

    private fun readImportBytes(uri: Uri, maxBytes: Int = 25 * 1024 * 1024): ByteArray {
        val input = contentResolver.openInputStream(uri) ?: throw IllegalStateException("Không đọc được tệp")
        input.use { stream ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > maxBytes) throw IllegalArgumentException("Tệp vượt quá giới hạn 25 MB.")
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }

    private fun importExternalFrom(uri: Uri, requestCode: Int) {
        if (!showImportProgress("Đang đọc và phân tích nội dung tệp...")) return
        Thread({
            var rows: List<IcbImportRow>? = null
            var error: String? = null
            try {
                val bytes = readImportBytes(uri)
                rows = if (requestCode == REQUEST_IMPORT_TXT) DataTransfer.importTxt(bytes)
                    else DataTransfer.importXlsx(bytes)
            } catch (e: Exception) {
                error = e.message ?: "Định dạng hoặc nội dung tệp không hợp lệ."
            }
            runOnUiThread {
                dismissImportProgress()
                if (isFinishing || isDestroyed) return@runOnUiThread
                val parsedRows = rows
                if (error != null) {
                    toast("Không thể nhập tệp: $error")
                } else if (parsedRows.isNullOrEmpty()) {
                    toast("Tệp không có nội dung hợp lệ. Dữ liệu hiện tại không bị thay đổi.")
                } else {
                    showExternalImportPreview(parsedRows)
                }
            }
        }, "icb-text-import").start()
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
        val summary = TextView(this).apply {
            text = "Tệp có ${rows.size} dòng • $duplicateCount nội dung đã tồn tại.\nBỏ chọn mục không muốn nhập."
            textSize = 14f
            setTextColor(themeColor(0xFF182235.toInt()))
        }
        box.addView(summary)

        val filterInput = EditText(this).apply {
            hint = "Lọc nội dung hoặc thư mục..."
            setSingleLine(true)
            textSize = 14f
            setTextColor(themeColor(0xFF182235.toInt()))
            setHintTextColor(themeColor(0xFF667085.toInt()))
            backgroundTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF98A2B3.toInt()))
        }
        box.addView(filterInput)
        var syncing = false
        val selectAll = CheckBox(this).apply {
            setTextColor(themeColor(0xFF182235.toInt()))
            buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()))
            text = "Chọn tất cả mục trong kết quả"
            isChecked = true
        }
        box.addView(selectAll)

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val pageLabel = TextView(this).apply {
            textSize = 12f
            setTextColor(themeColor(0xFF667085.toInt()))
            gravity = Gravity.CENTER
        }
        val previousButton = actionButton("‹ Trang trước") {}
        val nextButton = actionButton("Trang sau ›") {}
        val pageSize = 80
        var currentPage = 0

        fun filteredIndices(): List<Int> {
            val query = filterInput.text.toString().trim()
            return rows.indices.filter { index ->
                val item = rows[index]
                query.isEmpty() || item.value.contains(query, true) ||
                    item.groupName.contains(query, true) || item.nickname.contains(query, true)
            }
        }

        fun renderPage() {
            val filtered = filteredIndices()
            val pageCount = maxOf(1, (filtered.size + pageSize - 1) / pageSize)
            currentPage = currentPage.coerceIn(0, pageCount - 1)
            val visible = filtered.drop(currentPage * pageSize).take(pageSize)
            list.removeAllViews()
            visible.forEach { index ->
                val item = rows[index]
                val check = CheckBox(this).apply {
                    setTextColor(themeColor(0xFF182235.toInt()))
                    buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()))
                    text = if (item.groupName == "Chưa phân nhóm") item.value
                        else "${item.value}  •  ${item.groupName}"
                    maxLines = 3
                    isChecked = index in selected
                    setOnCheckedChangeListener { _, checked ->
                        if (!syncing) {
                            if (checked) selected.add(index) else selected.remove(index)
                            syncing = true
                            selectAll.isChecked = filtered.isNotEmpty() && filtered.all { it in selected }
                            syncing = false
                            summary.text = "Tệp có ${rows.size} dòng • $duplicateCount tên đã tồn tại • Đã chọn ${selected.size}."
                        }
                    }
                }
                list.addView(check)
            }
            syncing = true
            selectAll.isChecked = filtered.isNotEmpty() && filtered.all { it in selected }
            syncing = false
            pageLabel.text = if (filtered.isEmpty()) "Không tìm thấy nội dung phù hợp"
                else "Trang ${currentPage + 1}/$pageCount • ${filtered.size} kết quả • Đã chọn ${selected.size}"
            previousButton.isEnabled = currentPage > 0
            previousButton.alpha = if (previousButton.isEnabled) 1f else 0.45f
            nextButton.isEnabled = currentPage < pageCount - 1
            nextButton.alpha = if (nextButton.isEnabled) 1f else 0.45f
        }

        selectAll.setOnCheckedChangeListener { _, checked ->
            if (!syncing) {
                val filtered = filteredIndices()
                if (checked) selected.addAll(filtered) else selected.removeAll(filtered.toSet())
                renderPage()
            }
        }
        previousButton.setOnClickListener { currentPage--; renderPage() }
        nextButton.setOnClickListener { currentPage++; renderPage() }
        filterInput.addTextChangedListener(SimpleTextWatcher {
            currentPage = 0
            renderPage()
        })
        box.addView(ScrollView(this).apply {
            isFillViewport = false
            addView(list)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, importPreviewViewportHeight(300)))
        val pageControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(previousButton, LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(pageLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(nextButton, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        box.addView(pageControls)
        renderPage()

        val dialog = AlertDialog.Builder(this).setTitle("Xem trước dữ liệu")
            .setView(box).setNegativeButton("Hủy", null)
            .setNeutralButton("Gộp", null).setPositiveButton("Thay thế", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (selected.isEmpty()) { toast("Hãy chọn ít nhất một mục nội dung."); return@setOnClickListener }
                val selectedIndexes = selected.toSet()
                dialog.dismiss()
                startExternalImport(rows, selectedIndexes, false)
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (selected.isEmpty()) { toast("Hãy chọn ít nhất một mục nội dung."); return@setOnClickListener }
                AlertDialog.Builder(this).setMessage("Thay thế danh sách tên hiện tại bằng dữ liệu đã chọn?")
                    .setNegativeButton("Hủy", null)
                    .setPositiveButton("Thay thế") { _, _ ->
                        val selectedIndexes = selected.toSet()
                        dialog.dismiss()
                        startExternalImport(rows, selectedIndexes, true)
                    }.show()
            }
        }
        dialog.show()
    }

    private fun startExternalImport(rows: List<IcbImportRow>, selectedIndexes: Set<Int>, replace: Boolean) {
        if (!showImportProgress(if (replace) "Đang thay thế dữ liệu đã chọn..." else "Đang lưu nội dung đã chọn...")) return
        Thread({
            var result: IcbImportResult? = null
            var error: String? = null
            try {
                result = Store.importRows(this, rows, replace, selectedIndexes)
            } catch (e: Exception) {
                error = e.message ?: "Không thể lưu dữ liệu."
            }
            runOnUiThread {
                dismissImportProgress()
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (error != null) toast("Không thể lưu dữ liệu nhập: $error")
                else result?.let { finishExternalImport(it, replace) }
            }
        }, "icb-import-save").start()
    }

    private fun finishExternalImport(result: IcbImportResult, replace: Boolean) {
        when {
            result.addedCount > 0 && result.persisted -> {
                val action = if (replace) "Đã thay thế danh sách" else "Đã nhập"
                val duplicateText = if (result.duplicateCount > 0) " • Bỏ qua ${result.duplicateCount} mục trùng." else "."
                toast("$action: ${result.addedCount} nội dung mới$duplicateText")
                // Imported items must be visible even if the user was viewing a folder,
                // favorites, pinned items, or a search result before starting the import.
                selectedGroup = "all"
                mainVisibleLimit = 100
                folderVisibleLimit = 100
                favoriteOnly = false
                pinnedOnly = false
                currentFolderParentId = null
                folderEntrySelectionMode = false
                selectedIds.clear()
                searchBox.text?.clear()
                if (activePage != PAGE_LIST) showPage(PAGE_LIST) else refreshList()
            }
            result.addedCount > 0 -> toast("Không thể lưu dữ liệu nhập. Dữ liệu hiện tại được giữ nguyên.")
            result.selectedCount > 0 && result.duplicateCount > 0 ->
                toast("Không có nội dung mới được thêm. ${result.duplicateCount} mục đã tồn tại; dữ liệu hiện tại được giữ nguyên.")
            else -> toast("Không có nội dung hợp lệ để nhập. Dữ liệu hiện tại không bị thay đổi.")
        }
    }

    private fun exportTo(uri: Uri) {
        try {
            val payload = pendingJsonExport ?: Store.exportJson(this)
            contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(payload)
            } ?: throw IllegalStateException("Không mở được tệp đích")
            pendingJsonExport = null
            toast("Đã xuất tệp JSON.")
        } catch (e: Exception) {
            pendingJsonExport = null
            toast("Xuất thất bại: ${e.message}")
        }
    }

    private fun importFrom(uri: Uri) {
        if (!showImportProgress("Đang đọc và kiểm tra cấu trúc JSON...")) return
        Thread({
            var raw: String? = null
            var preview: IcbImportPreview? = null
            var error: String? = null
            try {
                raw = String(readImportBytes(uri), Charsets.UTF_8).removePrefix("\uFEFF")
                preview = Store.previewImport(raw!!)
            } catch (e: Exception) {
                error = e.message ?: "Không đọc được JSON."
            }
            runOnUiThread {
                dismissImportProgress()
                if (isFinishing || isDestroyed) return@runOnUiThread
                val parsedRaw = raw
                val parsedPreview = preview
                if (error != null) {
                    toast("Không thể đọc JSON: $error")
                } else if (parsedRaw == null || parsedPreview == null) {
                    toast("JSON không hợp lệ, rỗng hoặc vượt giới hạn 50.000 nội dung, 10.000 thư mục, 1.000 lịch sử / 50.000 mục thùng rác. Dữ liệu hiện tại không bị thay đổi.")
                } else {
                    showJsonImportPreview(parsedRaw, parsedPreview)
                }
            }
        }, "icb-json-import").start()
    }

    private fun showImportProgress(message: String): Boolean {
        if (importProgressDialog?.isShowing == true) {
            toast("Một tệp đang được xử lý. Hãy đợi hoàn tất.")
            return false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            addView(android.widget.ProgressBar(this@MainActivity), LinearLayout.LayoutParams(dp(32), dp(32)))
            addView(TextView(this@MainActivity).apply {
                text = message
                textSize = 13f
                setTextColor(themeColor(0xFF182235.toInt()))
                setPadding(dp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        importProgressDialog = AlertDialog.Builder(this)
            .setTitle("Đang xử lý tệp")
            .setView(content)
            .setCancelable(false)
            .create()
        importProgressDialog?.show()
        return true
    }

    private fun dismissImportProgress() {
        try { importProgressDialog?.dismiss() } catch (_: Exception) {}
        importProgressDialog = null
    }

    private fun showJsonImportPreview(raw: String, preview: IcbImportPreview) {
        val groupPaths = preview.groups.associate { group ->
            group.id to StorePath.groupPath(group, preview.groups)
        }
        val selectedGroups = preview.groups.map { it.id }.toMutableSet()
        val selectedEntries = preview.entries.map { it.id }.toMutableSet()
        val entriesByGroup = preview.entries.groupBy { it.groupId }
        val sortedGroups = preview.groups.sortedBy { groupPaths[it.id]?.count { ch -> ch == '/' } ?: 0 }
        val previewRows = mutableListOf<Pair<IcbGroup?, IcbName?>>()
        sortedGroups.forEach { group ->
            previewRows.add(group to null)
            entriesByGroup[group.id].orEmpty().forEach { entry -> previewRows.add(null to entry) }
        }
        preview.entries.filter {
            it.groupId == Store.UNCATEGORIZED_ID || preview.groups.none { group -> group.id == it.groupId }
        }.forEach { entry -> previewRows.add(null to entry) }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val existingValues = Store.getEntries(this).map { it.value }.toSet()
        val seenJsonValues = mutableSetOf<String>()
        val duplicateCount = preview.entries.count {
            it.value in existingValues || !seenJsonValues.add(it.value)
        }
        val summary = TextView(this).apply {
            text = "Tệp có ${preview.groups.size} thư mục, ${preview.entries.size} nội dung, ${preview.recent.size} lịch sử và ${preview.trash.size} mục thùng rác • Trùng nội dung: $duplicateCount."
            textSize = 13f
            setTextColor(themeColor(0xFF182235.toInt()))
        }
        box.addView(summary)
        val filterInput = EditText(this).apply {
            hint = "Tìm thư mục hoặc nội dung..."
            setSingleLine(true)
            textSize = 14f
            setTextColor(themeColor(0xFF182235.toInt()))
            setHintTextColor(themeColor(0xFF667085.toInt()))
            backgroundTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF98A2B3.toInt()))
        }
        box.addView(filterInput)

        var syncing = false
        val allCheck = CheckBox(this).apply {
            text = "Chọn tất cả kết quả"
            isChecked = true
            setTextColor(themeColor(0xFF182235.toInt()))
            buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()))
        }
        box.addView(allCheck)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val pageLabel = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(themeColor(0xFF667085.toInt()))
        }
        val previousButton = actionButton("‹ Trang trước") {}
        val nextButton = actionButton("Trang sau ›") {}
        val pageSize = 80
        var currentPage = 0

        fun filteredIndexes(): List<Int> {
            val query = filterInput.text.toString().trim()
            return previewRows.indices.filter { index ->
                val (group, entry) = previewRows[index]
                if (group != null) {
                    query.isEmpty() || group.name.contains(query, true) ||
                        (groupPaths[group.id] ?: "").contains(query, true)
                } else {
                    val item = entry ?: return@filter false
                    query.isEmpty() || item.value.contains(query, true) ||
                        item.nickname.contains(query, true) || item.note.contains(query, true)
                }
            }
        }

        fun rowSelected(index: Int): Boolean {
            val (group, entry) = previewRows[index]
            return if (group != null) {
                Store.isGroupSelectionComplete(
                    preview.groups, preview.entries, selectedGroups, selectedEntries, group.id
                )
            } else entry?.let { it.id in selectedEntries } ?: false
        }

        fun updateGroupSelection(groupId: String, checked: Boolean) {
            val subtree = Store.groupSubtreeIds(preview.groups, groupId)
            val subtreeEntries = subtree.flatMap { entriesByGroup[it].orEmpty() }.map { it.id }
            if (checked) {
                selectedGroups.addAll(subtree)
                selectedEntries.addAll(subtreeEntries)
            } else {
                selectedGroups.removeAll(subtree)
                selectedEntries.removeAll(subtreeEntries.toSet())
            }
        }

        fun renderPage() {
            val filtered = filteredIndexes()
            val pageCount = maxOf(1, (filtered.size + pageSize - 1) / pageSize)
            currentPage = currentPage.coerceIn(0, pageCount - 1)
            val visible = filtered.drop(currentPage * pageSize).take(pageSize)
            rows.removeAllViews()
            visible.forEach { index ->
                val (group, entry) = previewRows[index]
                val check = CheckBox(this).apply {
                    setTextColor(themeColor(0xFF182235.toInt()))
                    buttonTintList = android.content.res.ColorStateList.valueOf(themeColor(0xFF356AE6.toInt()))
                    if (group != null) {
                        val iconLabel = if (group.logoUri.isNotBlank()) "▣" else group.icon.ifBlank { "📁" }
                        text = "$iconLabel ${groupPaths[group.id] ?: group.name} • ${entriesByGroup[group.id]?.size ?: 0} nội dung"
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setPadding(0, dp(5), 0, dp(5))
                    } else {
                        val item = entry ?: return@forEach
                        text = item.value + if (item.nickname.isNotBlank()) " • ${item.nickname}" else ""
                        setPadding(dp(22), dp(2), 0, dp(2))
                        maxLines = 3
                    }
                    isChecked = rowSelected(index)
                    setOnCheckedChangeListener { _, checked ->
                        if (!syncing) {
                            if (group != null) {
                                updateGroupSelection(group.id, checked)
                            } else if (entry != null) {
                                if (checked) selectedEntries.add(entry.id) else selectedEntries.remove(entry.id)
                            }
                            syncing = true
                            allCheck.isChecked = filtered.isNotEmpty() && filtered.all { rowSelected(it) }
                            syncing = false
                            summary.text = "Tệp có ${preview.groups.size} thư mục, ${preview.entries.size} nội dung, ${preview.recent.size} lịch sử và ${preview.trash.size} mục thùng rác • Trùng nội dung: $duplicateCount • Đã chọn ${selectedGroups.size} thư mục, ${selectedEntries.size} nội dung."
                        }
                    }
                }
                rows.addView(check)
            }
            syncing = true
            allCheck.isChecked = filtered.isNotEmpty() && filtered.all { rowSelected(it) }
            syncing = false
            pageLabel.text = if (filtered.isEmpty()) "Không tìm thấy kết quả"
                else "Trang ${currentPage + 1}/$pageCount • ${filtered.size} dòng • Đã chọn ${selectedGroups.size} thư mục, ${selectedEntries.size} nội dung"
            previousButton.isEnabled = currentPage > 0
            previousButton.alpha = if (previousButton.isEnabled) 1f else 0.45f
            nextButton.isEnabled = currentPage < pageCount - 1
            nextButton.alpha = if (nextButton.isEnabled) 1f else 0.45f
        }

        allCheck.setOnCheckedChangeListener { _, checked ->
            if (!syncing) {
                filteredIndexes().forEach { index ->
                    val (group, entry) = previewRows[index]
                    if (group != null) {
                        updateGroupSelection(group.id, checked)
                    } else if (entry != null) {
                        if (checked) selectedEntries.add(entry.id) else selectedEntries.remove(entry.id)
                    }
                }
                renderPage()
            }
        }
        previousButton.setOnClickListener { currentPage--; renderPage() }
        nextButton.setOnClickListener { currentPage++; renderPage() }
        filterInput.addTextChangedListener(SimpleTextWatcher {
            currentPage = 0
            renderPage()
        })
        box.addView(ScrollView(this).apply { addView(rows) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, importPreviewViewportHeight(300)))
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(previousButton, LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(pageLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(nextButton, LinearLayout.LayoutParams(0, dp(44), 1f))
        })
        renderPage()

        val dialog = AlertDialog.Builder(this).setTitle("Xem trước dữ liệu JSON")
            .setView(box).setNegativeButton("Hủy", null)
            .setNeutralButton("Gộp toàn bộ", null)
            .setPositiveButton("Tiếp tục chọn", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Gộp toàn bộ bản sao lưu?")
                    .setMessage("Nhập toàn bộ thư mục, nội dung, lịch sử và thùng rác. Dữ liệu hiện tại không bị xóa; mục trùng sẽ được đối chiếu.")
                    .setNegativeButton("Hủy", null)
                    .setPositiveButton("Gộp toàn bộ") { _, _ ->
                        dialog.dismiss()
                        startFullJsonMerge(raw)
                    }.show()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (selectedGroups.isEmpty() && selectedEntries.isEmpty()) {
                    toast("Hãy chọn thư mục hoặc nội dung cần nhập.")
                    return@setOnClickListener
                }
                dialog.dismiss()
                showImportFolderMappings(raw, preview, selectedGroups.toSet(), selectedEntries.toSet())
            }
        }
        dialog.show()
    }

    private fun showImportFolderMappings(
        raw: String,
        preview: IcbImportPreview,
        selectedGroups: Set<String>,
        selectedEntries: Set<String>
    ) {
        // Ask for a destination once per selected root folder; descendants inherit
        // the root mapping while keeping their relative folder structure.
        val selected = preview.groups.filter { it.id in selectedGroups && it.parentId !in selectedGroups }
            .sortedBy { StorePath.groupPath(it, preview.groups).count { ch -> ch == '/' } }
        val mappings = mutableMapOf<String, String?>()
        val renamed = mutableMapOf<String, String>()
        fun next(index: Int) {
            if (index >= selected.size) {
                startJsonImport(raw, selectedGroups, selectedEntries, mappings.toMap(), renamed.toMap(),
                    "Đã nhập dữ liệu đã chọn. Nội dung trùng được giữ an toàn.",
                    "Không có dữ liệu mới được nhập hoặc không thể lưu. Dữ liệu hiện tại được giữ nguyên.")
                return
            }
            val source = selected[index]
            val sourcePath = StorePath.groupPath(source, preview.groups)
            val destinations = Store.getGroups(this)
            val labels = mutableListOf("Giữ cấu trúc • tự ghép cùng đường dẫn", "Đưa vào Chưa phân nhóm")
            labels.addAll(destinations.map { "Ghép vào: " + Store.getGroupPath(this, it.id).joinToString(" / ") { part -> part.name } })
            labels.add("Tạo thư mục mới và đổi tên")
            AlertDialog.Builder(this).setTitle("Nơi lưu: $sourcePath")
                .setItems(labels.toTypedArray()) { _, choice ->
                    when (choice) {
                        0 -> mappings[source.id] = null
                        1 -> mappings[source.id] = Store.UNCATEGORIZED_ID
                        in 2 until 2 + destinations.size -> mappings[source.id] = destinations[choice - 2].id
                        else -> {
                            val input = EditText(this).apply { setText(source.name); hint = "Tên thư mục mới" }
                            AlertDialog.Builder(this).setTitle("Đổi tên thư mục khi nhập").setView(input)
                                .setNegativeButton("Hủy") { _, _ -> next(index) }
                                .setPositiveButton("Lưu") { _, _ ->
                                    val name = input.text.toString().trim()
                                    if (name.isEmpty()) { toast("Tên thư mục không được để trống."); next(index) }
                                    else { mappings[source.id] = null; renamed[source.id] = name; next(index + 1) }
                                }.show()
                            return@setItems
                        }
                    }
                    next(index + 1)
                }.setNegativeButton("Hủy", null).show()
        }
        if (selected.isEmpty()) {
            val destinations = Store.getGroups(this)
            val labels = listOf("Chưa phân nhóm") + destinations.map {
                Store.getGroupPath(this, it.id).joinToString(" / ") { part -> part.name }
            } + "Tạo thư mục mới"
            AlertDialog.Builder(this).setTitle("Chọn nơi lưu nội dung đã chọn")
                .setItems(labels.toTypedArray()) { _, choice ->
                    val sourceGroupIds = preview.entries.filter { it.id in selectedEntries }
                        .map { it.groupId }.filter { it != Store.UNCATEGORIZED_ID }.toSet()
                    val mappings = mutableMapOf<String, String?>()
                    when {
                        choice == 0 -> sourceGroupIds.forEach { mappings[it] = Store.UNCATEGORIZED_ID }
                        choice in 1..destinations.size -> sourceGroupIds.forEach { mappings[it] = destinations[choice - 1].id }
                        else -> {
                            val input = EditText(this).apply { hint = "Tên thư mục mới" }
                            AlertDialog.Builder(this).setTitle("Tạo thư mục đích").setView(input)
                                .setNegativeButton("Hủy", null)
                                .setPositiveButton("Tạo") { _, _ ->
                                    val name = input.text.toString().trim()
                                    if (name.isEmpty()) { toast("Tên thư mục không được để trống."); return@setPositiveButton }
                                    if (!Store.createGroup(this, name)) { toast("Không thể tạo thư mục với tên này."); return@setPositiveButton }
                                    val newGroup = Store.getGroups(this).lastOrNull { it.name.equals(name, true) && it.parentId == null }
                                    if (newGroup != null) sourceGroupIds.forEach { mappings[it] = newGroup.id }
                                    startJsonImport(raw, selectedGroups, selectedEntries, mappings.toMap(), emptyMap(),
                                        "Đã nhập nội dung vào thư mục mới.",
                                        "Không có dữ liệu mới được nhập hoặc không thể lưu. Dữ liệu hiện tại được giữ nguyên.")
                                }.show()
                            return@setItems
                        }
                    }
                    startJsonImport(raw, selectedGroups, selectedEntries, mappings.toMap(), emptyMap(),
                        "Đã nhập nội dung vào vị trí đã chọn.",
                        "Không có dữ liệu mới được nhập hoặc không thể lưu. Dữ liệu hiện tại được giữ nguyên.")
                }.setNegativeButton("Hủy", null).show()
        } else next(0)
    }

    private fun startFullJsonMerge(raw: String) {
        if (!showImportProgress("Đang gộp toàn bộ bản sao lưu...")) return
        Thread({
            var success = false
            var error: String? = null
            try {
                success = Store.importJsonSelected(this, raw, replace = false, selectedIndexes = null)
            } catch (e: Exception) {
                error = e.message ?: "Không thể gộp bản sao lưu."
            }
            runOnUiThread {
                dismissImportProgress()
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (error != null) toast("Không thể gộp JSON: $error")
                else finishJsonImport(
                    success,
                    "Đã gộp toàn bộ bản sao lưu, gồm thư mục, nội dung, lịch sử và thùng rác.",
                    "Không có dữ liệu mới để gộp hoặc không thể lưu. Dữ liệu hiện tại được giữ nguyên."
                )
            }
        }, "icb-json-full-merge").start()
    }

    private fun startJsonImport(
        raw: String,
        selectedGroups: Set<String>,
        selectedEntries: Set<String>,
        mappings: Map<String, String?>,
        renamed: Map<String, String>,
        successMessage: String,
        failureMessage: String
    ) {
        if (!showImportProgress("Đang đối chiếu và lưu dữ liệu JSON...")) return
        Thread({
            var success = false
            var error: String? = null
            try {
                success = Store.importJsonSelective(this, raw, selectedGroups, selectedEntries, mappings, renamed)
            } catch (e: Exception) {
                error = e.message ?: "Không thể lưu dữ liệu JSON."
            }
            runOnUiThread {
                dismissImportProgress()
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (error != null) toast("Không thể lưu JSON: $error")
                else finishJsonImport(success, successMessage, failureMessage)
            }
        }, "icb-json-save").start()
    }

    private fun finishJsonImport(success: Boolean, successMessage: String, failureMessage: String) {
        if (success) {
            toast(successMessage)
            sendBroadcast(Intent(BubbleService.ACTION_SETTINGS_CHANGED).setPackage(packageName))
            selectedGroup = "all"
            mainVisibleLimit = 100
            folderVisibleLimit = 100
            favoriteOnly = false
            pinnedOnly = false
            currentFolderParentId = null
            folderPinnedOnly = false
            folderFavoriteOnly = false
            folderEntrySelectionMode = false
            selectedIds.clear()
            searchBox.text?.clear()
            if (activePage != PAGE_LIST) showPage(PAGE_LIST) else refreshList()
        } else {
            toast(failureMessage)
            refreshList()
        }
    }

    private object StorePath {
        fun groupPath(group: IcbGroup, groups: List<IcbGroup>): String {
            val byId = groups.associateBy { it.id }
            val parts = mutableListOf<String>()
            var current: IcbGroup? = group
            val seen = mutableSetOf<String>()
            while (current != null && seen.add(current.id)) {
                parts.add(current.name)
                current = current.parentId?.let { byId[it] }
            }
            return parts.asReversed().joinToString(" / ")
        }
    }

    private fun showClipboardPrivacySettingsInfo() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(4))
        }
        fun step(icon: String, title: String, detail: String) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(themeColor(0xFFF3F6FB.toInt()))
                    cornerRadius = dp(13).toFloat()
                }
            }
            card.addView(TextView(this).apply { text = icon; textSize = 25f; gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(dp(42), ViewGroup.LayoutParams.WRAP_CONTENT))
            val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            textColumn.addView(TextView(this).apply {
                text = title; textSize = 14f; setTextColor(themeColor(0xFF182235.toInt()))
            })
            textColumn.addView(TextView(this).apply {
                text = detail; textSize = 12f; setTextColor(themeColor(0xFF667085.toInt()))
                setLineSpacing(dp(2).toFloat(), 1f)
            })
            card.addView(textColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            content.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(7)
            })
        }
        step("🛡️", "1. Hiểu thông báo", "Đây là chỉ báo bảo mật do Android / nhà sản xuất quản lý, khác với quyền thông báo của riêng ICB.")
        step("⚙️", "2. Mở cài đặt hệ thống", "Nhấn nút bên dưới để mở trang Quyền riêng tư. Tìm mục Clipboard / Bảng nhớ tạm nếu thiết bị có cung cấp.")
        step("📋", "3. Kiểm tra công tắc", "Nếu có tùy chọn thông báo khi ứng dụng truy cập clipboard, bạn có thể tự bật hoặc tắt tại đây.")
        step("🔎", "4. Nếu không thấy mục này", "Quay lại, dùng ô tìm kiếm trong Cài đặt Android với từ khóa “clipboard” hoặc “bảng nhớ tạm”. Đường dẫn và tên mục khác nhau theo hãng / phiên bản.")
        val scroll = android.widget.ScrollView(this).apply { addView(content) }
        AlertDialog.Builder(this)
            .setTitle("🛡️ Hướng dẫn thông báo clipboard")
            .setView(scroll)
            .setNegativeButton("Đóng", null)
            .setPositiveButton("Mở cài đặt quyền riêng tư") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_PRIVACY_SETTINGS))
                } catch (_: Exception) {
                    try { startActivity(Intent(Settings.ACTION_SETTINGS)) }
                    catch (_: Exception) { toast("Không mở được cài đặt hệ thống trên thiết bị này.") }
                }
            }.show()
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

    private fun requestBubbleState(desiredRunning: Boolean) {
        requestedBubbleRunning = desiredRunning
        updateBubbleToggleLabel()
        if (desiredRunning) {
            if (!Settings.canDrawOverlays(this)) {
                requestedBubbleRunning = null
                toast("Hãy cấp quyền hiển thị trên ứng dụng khác trước.")
                refreshStatusPanel()
                return
            }
            if (!isBubbleRunning()) startBubble()
        } else {
            if (isBubbleRunning()) stopService(Intent(this, BubbleService::class.java))
        }
        serviceStateTimeout?.let { serviceStateHandler.removeCallbacks(it) }
        val timeout = Runnable {
            if (requestedBubbleRunning == desiredRunning) {
                val actual = isBubbleRunning()
                requestedBubbleRunning = null
                if (actual != desiredRunning) {
                    toast(if (desiredRunning) "ICB chưa khởi chạy được. Kiểm tra quyền nổi và trạng thái dịch vụ."
                        else "ICB chưa xác nhận đã tắt.")
                } else if (!desiredRunning) {
                    // Reset only after the service is confirmed stopped; a canceled stop request keeps the target.
                    Store.setDefaultCaptureGroupId(this, Store.UNCATEGORIZED_ID)
                }
                refreshStatusPanel()
            }
        }
        serviceStateTimeout = timeout
        serviceStateHandler.postDelayed(timeout, 2500L)
    }

    private fun updateBubbleToggleLabel() {
        bubbleToggleButton?.text = when (requestedBubbleRunning) {
            true -> "Đang bật… (chạm để hủy)"
            false -> "Đang tắt… (chạm để bật lại)"
            null -> if (isBubbleRunning()) "Tắt ICB" else "Bật ICB"
        }
    }

    private fun startBubble() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Hãy cấp quyền hiển thị trên ứng dụng khác trước."); return
        }
        try {
            ContextCompat.startForegroundService(this, Intent(this, BubbleService::class.java))
        } catch (e: Exception) {
            requestedBubbleRunning = null
            toast("Không bật được dịch vụ: ${e.message}")
            refreshStatusPanel()
        }
    }

    private fun toast(message: String) {
        val mode = getSharedPreferences(BubbleService.BUBBLE_PREFS, MODE_PRIVATE)
            .getString(BubbleService.KEY_FEEDBACK_MODE, BubbleService.FEEDBACK_BOTH)
            ?: BubbleService.FEEDBACK_BOTH
        if (mode == BubbleService.FEEDBACK_BOTH || mode == BubbleService.FEEDBACK_LED) {
            sendBroadcast(Intent(BubbleService.ACTION_LED_FEEDBACK).setPackage(packageName))
        }
        if (mode == BubbleService.FEEDBACK_BOTH || mode == BubbleService.FEEDBACK_TEXT) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val EXTRA_CHOOSE_CAPTURE_GROUP = "icb_extra_choose_capture_group"
        private const val STATE_ACTIVE_PAGE = "icb_state_active_page"
        private const val STATE_PAGE_STACK = "icb_state_page_stack"
        private const val STATE_SELECTED_GROUP = "icb_state_selected_group"
        private const val STATE_FAVORITE_ONLY = "icb_state_favorite_only"
        private const val STATE_STATUS_EXPANDED = "icb_state_status_expanded"
        private const val STATE_HISTORY_FILTER = "icb_state_history_filter"
        private const val STATE_SEARCH_TEXT = "icb_state_search_text"
        private const val STATE_LIST_SCROLL = "icb_state_list_scroll"
        private const val STATE_BUBBLE_SETTINGS_DRAFT = "icb_state_bubble_settings_draft"
        private const val KEY_UI_STYLE = "ui_style"
        private const val KEY_ACCENT_COLOR = "accent_color"
        private const val KEY_MOTION_LEVEL = "motion_level"
        private const val STYLE_MINIMAL = "minimal"
        private const val STYLE_PREMIUM = "premium"
        private const val STYLE_FUTURISTIC = "futuristic"
        private const val STYLE_HYBRID = "hybrid"
        private const val MOTION_OFF = "off"
        private const val MOTION_LIGHT = "light"
        private const val MOTION_FULL = "full"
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
        private const val REQUEST_GROUP_LOGO = 79
    }
}

private class SimpleTextWatcher(val changed: () -> Unit) : android.text.TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { changed() }
    override fun afterTextChanged(s: android.text.Editable?) {}
}
