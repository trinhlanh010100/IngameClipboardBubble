package com.example.ingameclipboardbubble

import android.content.ClipData
import android.content.Intent
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.HorizontalScrollView
import android.widget.TextView
import android.widget.Toast
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher

/**
 * Non-focusable-by-default quick panel. It stays above the game without
 * taking input focus; focus is requested only after the user taps Search.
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
    private var searchInput: EditText? = null
    private var expanded = false
    private var filter = FILTER_ALL
    private var selectedGroupId: String? = null
    private var query = ""
    private var searchFocused = false
    private val panelHandler = Handler(Looper.getMainLooper())
    private val autoHideRunnable = Runnable {
        if (!searchFocused) dismiss()
    }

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
    private val accent = 0xFF356AE6.toInt()

    fun show() {
        if (root != null) return
        expanded = false
        render()
    }

    fun dismiss() {
        panelHandler.removeCallbacks(autoHideRunnable)
        hideKeyboard()
        root?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        root = null
        params = null
        onDismiss()
    }

    fun collapseOrDismiss() {
        if (expanded) {
            hideKeyboard()
            expanded = false
            render()
        } else dismiss()
    }

    private fun render() {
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
                            if (kotlin.math.abs(dy) >= dp(18) && kotlin.math.abs(dy) > dx) {
                                trackingEdgeSwipe = false
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!completedEdgeSwipe) trackingEdgeSwipe = false
                    }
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
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = rounded(surface, dp(18))
            elevation = dp(16).toFloat()
        }
        root?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        root = panel
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = if (expanded) "ICB · Tác vụ nhanh" else "ICB Quick"
            textSize = 16f
            setTextColor(primary)
            setTypeface(null, Typeface.BOLD)
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(42), 1f))
        var dragRawX = 0f
        var dragRawY = 0f
        var dragStartX = 0
        var dragStartY = 0
        title.setOnTouchListener { _, event ->
            val lp = params
            if (lp == null) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragRawX = event.rawX
                    dragRawY = event.rawY
                    dragStartX = lp.x
                    dragStartY = lp.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (dragStartX + event.rawX - dragRawX).toInt()
                        .coerceIn(0, (context.resources.displayMetrics.widthPixels - lp.width).coerceAtLeast(0))
                    lp.y = (dragStartY + event.rawY - dragRawY).toInt()
                        .coerceIn(0, (context.resources.displayMetrics.heightPixels - lp.height).coerceAtLeast(0))
                    try { root?.let { windowManager.updateViewLayout(it, lp) } } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(BubbleService.KEY_QUICK_PANEL_X, lp.x)
                        .putInt(BubbleService.KEY_QUICK_PANEL_Y, lp.y)
                        .apply()
                    true
                }
                else -> true
            }
        }
        header.addView(actionText("←") { collapseOrDismiss() })
        header.addView(actionText(if (expanded) "Thu nhỏ" else "Mở rộng") {
            if (expanded) {
                hideKeyboard()
                expanded = false
                render()
            } else {
                expanded = true
                render()
            }
        })
        header.addView(actionText("×") { dismiss() })
        panel.addView(header)

        if (!expanded) {
            val hint = TextView(context).apply {
                text = "Chọn chức năng · Không rời game"
                textSize = 12f
                setTextColor(secondary)
                setPadding(0, 0, 0, dp(10))
            }
            panel.addView(hint)
            val actions = listOf(
                "Tìm nội dung" to FILTER_ALL,
                "Yêu thích" to FILTER_FAVORITES,
                "Danh sách" to FILTER_ALL,
                "Gần đây" to FILTER_RECENT,
                "Mở ứng dụng chính" to "open_manager"
            )
            actions.chunked(2).forEach { rowItems ->
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                rowItems.forEach { (label, selectedFilter) ->
                    val item = actionText(label) {
                        if (selectedFilter == "open_manager") {
                            dismiss()
                            context.startActivity(Intent(context, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                        } else {
                            filter = selectedFilter
                            expanded = true
                            render()
                            if (label == "Tìm kiếm") focusSearch()
                        }
                    }
                    row.addView(item, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                        marginEnd = dp(5)
                    })
                }
                panel.addView(row)
            }
        } else {
            val search = EditText(context).apply {
                hint = "Tìm nội dung hoặc ghi chú..."
                textSize = 14f
                setTextColor(primary)
                setHintTextColor(secondary)
                setSingleLine(true)
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                isFocusable = false
                isFocusableInTouchMode = false
                setPadding(dp(10), 0, dp(10), 0)
                background = rounded(secondarySurface, dp(10))
                setText(query)
                setOnClickListener { noteInteraction(); focusSearch() }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { noteInteraction() }
                    override fun afterTextChanged(s: Editable?) {}
                })
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                        query = text?.toString().orEmpty()
                        hideKeyboard()
                        render()
                        true
                    } else false
                }
            }
            searchInput = search
            panel.addView(search, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(8) })

            val filterStrip = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
            }
            val filters = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("Tất cả" to FILTER_ALL, "Yêu thích" to FILTER_FAVORITES, "Gần đây" to FILTER_RECENT)
                .forEach { (label, value) ->
                    filters.addView(actionText(label) {
                        filter = value
                        selectedGroupId = null
                        render()
                    }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(5) })
                }
            Store.getGroups(context).forEach { group ->
                filters.addView(actionText(group.name) {
                    filter = FILTER_GROUP
                    selectedGroupId = group.id
                    render()
                }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(5) })
            }
            filterStrip.addView(filters)
            panel.addView(filterStrip)

            val scroll = ScrollView(context).apply {
                setOnTouchListener { _, event ->
                    if (event.action == android.view.MotionEvent.ACTION_DOWN) noteInteraction()
                    false
                }
            }
            val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val entries = Store.getEntries(context)
            val recentValues = Store.getRecent(context).asReversed().map { it.value }.distinct()
            val filtered = when (filter) {
                FILTER_FAVORITES -> entries.filter { it.favorite }
                FILTER_RECENT -> entries.filter { it.value in recentValues }.sortedBy { recentValues.indexOf(it.value) }
                FILTER_GROUP -> entries.filter { it.groupId == selectedGroupId }
                else -> entries
            }.filter { it.value.contains(query, ignoreCase = true) || it.note.contains(query, ignoreCase = true) }

            if (filtered.isEmpty()) {
                list.addView(TextView(context).apply {
                    text = if (query.isEmpty()) "Chưa có nội dung trong mục này." else "Không tìm thấy nội dung phù hợp."
                    setTextColor(secondary)
                    textSize = 13f
                    setPadding(dp(8), dp(18), dp(8), dp(18))
                })
            } else {
                filtered.take(80).forEach { entry ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(8), dp(5), dp(4), dp(5))
                        background = rounded(secondarySurface, dp(10))
                    }
                    val nameColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    nameColumn.addView(TextView(context).apply {
                        text = entry.value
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
                    row.addView(actionText(if (entry.favorite) "★" else "☆") {
                        Store.toggleFavorite(context, entry.id)
                        render()
                    })
                    row.addView(actionText("Sao chép") { copyName(entry.value) })
                    list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
                }
            }
            scroll.addView(list)
            panel.addView(scroll, LinearLayout.LayoutParams(-1, dp(238)))
            panel.addView(TextView(context).apply {
                text = "${filtered.size} mục · Chạm Sao chép để đưa nội dung vào clipboard"
                textSize = 11f
                setTextColor(secondary)
                setPadding(dp(2), dp(7), dp(2), 0)
            })
            val autoHideEnabled = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
                .getBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, false)
            val autoHideSeconds = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
                .getInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, 30).coerceIn(10, 120)
            val settingsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            settingsRow.addView(actionText(if (autoHideEnabled) "Tự ẩn: Bật" else "Tự ẩn: Tắt") {
                val store = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
                store.edit().putBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, !autoHideEnabled).apply()
                render()
            }, LinearLayout.LayoutParams(0, dp(38), 1f))
            settingsRow.addView(actionText("Sau ${autoHideSeconds}s") {
                val next = when (autoHideSeconds) { 15 -> 30; 30 -> 60; 60 -> 90; else -> 15 }
                context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE).edit()
                    .putInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, next).apply()
                render()
            }, LinearLayout.LayoutParams(0, dp(38), 1f))
            val allowDuplicates = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
                .getBoolean(BubbleService.KEY_ALLOW_DUPLICATE_CLIPBOARD, false)
            panel.addView(actionText(if (allowDuplicates) "Lưu nội dung trùng: Bật" else "Lưu nội dung trùng: Tắt") {
                context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(BubbleService.KEY_ALLOW_DUPLICATE_CLIPBOARD, !allowDuplicates).apply()
                render()
            }, LinearLayout.LayoutParams(-1, dp(38)))
            panel.addView(settingsRow)
        }

        val width = if (expanded) (context.resources.displayMetrics.widthPixels - dp(28)).coerceAtMost(dp(420)) else dp(292)
        val height = if (expanded) dp(480) else WindowManager.LayoutParams.WRAP_CONTENT
        val positionPrefs = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
        val lp = params ?: WindowManager.LayoutParams(
            width, height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = positionPrefs.getInt(BubbleService.KEY_QUICK_PANEL_X,
                ((context.resources.displayMetrics.widthPixels - width) / 2).coerceAtLeast(0))
            y = positionPrefs.getInt(BubbleService.KEY_QUICK_PANEL_Y, dp(72))
        }
        lp.width = width
        lp.height = height
        lp.x = lp.x.coerceIn(0, (context.resources.displayMetrics.widthPixels - width).coerceAtLeast(0))
        lp.y = lp.y.coerceIn(0, (context.resources.displayMetrics.heightPixels - height).coerceAtLeast(0))
        params = lp
        try {
            if (panel.parent == null) windowManager.addView(panel, lp)
            scheduleAutoHide()
        } catch (_: Exception) {
            root = null
            Toast.makeText(context, "Không thể hiển thị cửa sổ ICB. Hãy kiểm tra quyền hiển thị trên ứng dụng khác.", Toast.LENGTH_LONG).show()
        }
    }

    private fun noteInteraction() {
        panelHandler.removeCallbacks(autoHideRunnable)
        scheduleAutoHide()
    }

    private fun scheduleAutoHide() {
        panelHandler.removeCallbacks(autoHideRunnable)
        val settings = context.getSharedPreferences(BubbleService.BUBBLE_PREFS, Context.MODE_PRIVATE)
        if (!settings.getBoolean(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE, false) || searchFocused) return
        val seconds = settings.getInt(BubbleService.KEY_QUICK_PANEL_AUTO_HIDE_SECONDS, 30).coerceIn(10, 120)
        panelHandler.postDelayed(autoHideRunnable, seconds * 1000L)
    }

    private fun focusSearch() {
        val input = searchInput ?: return
        val lp = params ?: return
        lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        try { root?.let { windowManager.updateViewLayout(it, lp) } } catch (_: Exception) {}
        input.isFocusableInTouchMode = true
        input.isFocusable = true
        input.requestFocus()
        searchFocused = true
        input.post {
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        if (!searchFocused) return
        val input = searchInput
        query = input?.text?.toString().orEmpty()
        try {
            input?.let {
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(it.windowToken, 0)
            }
        } catch (_: Exception) {}
        searchFocused = false
        params?.let { lp ->
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            try { root?.let { windowManager.updateViewLayout(it, lp) } } catch (_: Exception) {}
        }
        scheduleAutoHide()
    }

    private fun copyName(value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ICB", value))
        Toast.makeText(context, "Đã sao chép tên", Toast.LENGTH_SHORT).show()
        context.sendBroadcast(
            android.content.Intent(BubbleService.ACTION_CAPTURE_RESULT)
                .setPackage(context.packageName)
                .putExtra(BubbleService.EXTRA_CAPTURE_STATUS, BubbleService.STATUS_COPIED)
        )
    }

    private fun actionText(label: String, action: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(primary)
            setPadding(dp(7), dp(6), dp(7), dp(6))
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
        private const val FILTER_ALL = "all"
        private const val FILTER_FAVORITES = "favorites"
        private const val FILTER_RECENT = "recent"
        private const val FILTER_GROUP = "group"
    }
}
