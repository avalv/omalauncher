package dev.omalauncher.ui.desk

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.omalauncher.R
import dev.omalauncher.ui.desk.chrome.DeskStyle
import dev.omalauncher.ui.desk.chrome.Glyph

@SuppressLint("ViewConstructor")
class Launchpad(
    private val screen: DeskScreen,
) : FrameLayout(screen.context) {
    private val style: DeskStyle = screen.style
    private val grid = GridLayout(context)
    private val query = StringBuilder()
    private val field: TextView
    private var all: List<DeskApp> = emptyList()
    private var shown: List<DeskApp> = emptyList()
    private var selected = 0

    init {
        elevation = style.dp(55).toFloat()
        setBackgroundColor(0xD80C0C10.toInt())
        setOnClickListener { screen.closeLaunchpad() }
        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER_HORIZONTAL
        val search = LinearLayout(context)
        search.gravity = Gravity.CENTER_VERTICAL
        search.background = style.round(0x26FFFFFF, 10f, style.line)
        search.setPadding(style.dp(12), 0, style.dp(12), 0)
        search.addView(ImageView(context).apply { setImageDrawable(Glyph(Glyph.Kind.SEARCH, style.textDim)) }, LinearLayout.LayoutParams(style.dp(18), style.dp(18)))
        field = style.text("", 15f, style.text)
        field.hint = context.getString(R.string.desk_search)
        field.setHintTextColor(style.textFaint)
        field.setPadding(style.dp(10), 0, 0, 0)
        search.addView(field, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        search.isClickable = true
        column.addView(search, LinearLayout.LayoutParams(style.dp(360), style.dp(38)).apply { topMargin = style.dp(56) })
        val scroll = ScrollView(context)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(grid)
        column.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 0, 1f).apply { topMargin = style.dp(28) })
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun open() {
        all = screen.apps.all(style)
        query.clear()
        filter()
    }

    fun type(text: CharSequence) {
        for (ch in text) {
            if (ch == '\n') {
                launchSelected()
                return
            }
            if (!ch.isISOControl()) query.append(ch)
        }
        filter()
    }

    fun backspace() {
        if (query.isEmpty()) return
        query.setLength(query.length - 1)
        filter()
    }

    fun moveSelection(step: Int) {
        if (shown.isEmpty()) return
        selected = (selected + step).coerceIn(0, shown.size - 1)
        highlight()
    }

    fun launchSelected() {
        val app = shown.getOrNull(selected) ?: return
        screen.closeLaunchpad()
        screen.activate(app)
    }

    private fun filter() {
        field.text = query
        val q = query.toString().trim().lowercase()
        shown = if (q.isEmpty()) all else all.filter { it.label.lowercase().contains(q) }.sortedBy { if (it.label.lowercase().startsWith(q)) 0 else 1 }
        selected = 0
        render()
    }

    private fun render() {
        grid.removeAllViews()
        val cell = style.dp(112)
        val columns = ((screen.root.width - style.dp(160)) / cell).coerceIn(4, 9)
        grid.columnCount = columns
        for (app in shown) {
            val v = LinearLayout(context)
            v.orientation = LinearLayout.VERTICAL
            v.gravity = Gravity.CENTER_HORIZONTAL
            v.setPadding(style.dp(6), style.dp(10), style.dp(6), style.dp(8))
            v.addView(ImageView(context).apply { setImageDrawable(app.icon) }, LinearLayout.LayoutParams(style.dp(58), style.dp(58)))
            val name = style.text(app.label, 12f, style.text)
            name.gravity = Gravity.CENTER
            v.addView(name, LinearLayout.LayoutParams(cell - style.dp(16), LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = style.dp(8) })
            if (app.kind == DeskApp.Kind.LINUX) {
                v.addView(style.text(context.getString(R.string.desk_linux_badge), 10f, style.textFaint).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(cell - style.dp(16), LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = style.dp(2) })
            }
            style.hoverable(v, 12f)
            v.setOnClickListener {
                screen.closeLaunchpad()
                screen.activate(app)
            }
            grid.addView(v, GridLayout.LayoutParams().apply { width = cell })
        }
        highlight()
    }

    private fun highlight() {
        for (i in 0 until grid.childCount) {
            val v = grid.getChildAt(i)
            v.background = style.round(if (i == selected && query.isNotEmpty()) style.selected else 0, 12f)
        }
    }
}

@SuppressLint("ViewConstructor")
class Switcher(
    private val screen: DeskScreen,
) : FrameLayout(screen.context) {
    private val style: DeskStyle = screen.style
    private val row = LinearLayout(context)
    private var order: List<DeskWindow> = emptyList()
    var index = 0
        private set

    init {
        elevation = style.dp(58).toFloat()
        row.gravity = Gravity.CENTER
        row.background = style.round(style.panel, 18f, style.line)
        row.setPadding(style.dp(14), style.dp(14), style.dp(14), style.dp(14))
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    fun open(windows: List<DeskWindow>) {
        order = windows
        index = if (order.size > 1) 1 else 0
        render()
    }

    fun refresh() = render()

    fun step(delta: Int) {
        if (order.isEmpty()) return
        index = ((index + delta) % order.size + order.size) % order.size
        highlight()
    }

    fun chosen() = order.getOrNull(index)

    private fun render() {
        row.removeAllViews()
        val maxCards = ((screen.root.width - style.dp(80)) / style.dp(228)).coerceAtLeast(1)
        for ((i, w) in order.take(maxCards).withIndex()) {
            val card = LinearLayout(context)
            card.orientation = LinearLayout.VERTICAL
            card.gravity = Gravity.CENTER_HORIZONTAL
            card.setPadding(style.dp(8), style.dp(8), style.dp(8), style.dp(8))
            val thumb = ImageView(context)
            thumb.scaleType = ImageView.ScaleType.FIT_CENTER
            val snap = w.snapshot
            if (snap != null) thumb.setImageBitmap(snap) else thumb.setImageDrawable(w.content.icon)
            thumb.background = style.round(0xFF0E0E11.toInt(), 8f)
            thumb.clipToOutline = true
            card.addView(thumb, LinearLayout.LayoutParams(style.dp(196), style.dp(124)))
            val label = LinearLayout(context)
            label.gravity = Gravity.CENTER
            label.addView(ImageView(context).apply { setImageDrawable(w.content.icon) }, LinearLayout.LayoutParams(style.dp(16), style.dp(16)).apply { rightMargin = style.dp(6) })
            label.addView(style.text(w.title.text, 12f, style.text), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            card.addView(label, LinearLayout.LayoutParams(style.dp(196), style.dp(26)).apply { topMargin = style.dp(6) })
            card.setOnClickListener {
                index = i
                screen.closeSwitcher(commit = true)
            }
            card.setOnHoverListener { _, e ->
                if (e.actionMasked == android.view.MotionEvent.ACTION_HOVER_ENTER) {
                    index = i
                    highlight()
                }
                false
            }
            row.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(style.dp(4), 0, style.dp(4), 0) })
        }
        highlight()
    }

    private fun highlight() {
        for (i in 0 until row.childCount) row.getChildAt(i).background = style.round(if (i == index) style.selected else 0, 12f)
    }
}

@SuppressLint("ViewConstructor")
class Overview(
    private val screen: DeskScreen,
) : FrameLayout(screen.context) {
    private val style: DeskStyle = screen.style

    init {
        elevation = style.dp(56).toFloat()
        setBackgroundColor(0xCC0C0C10.toInt())
        setOnClickListener { screen.closeOverview() }
    }

    fun open(windows: List<DeskWindow>) {
        removeAllViews()
        val area = android.graphics.Rect(style.dp(60), style.dp(70), screen.root.width - style.dp(60), screen.root.height - style.dp(60))
        val cells = DeskLayout.grid(windows.size, area, style.dp(28), 16f / 10f)
        if (windows.isEmpty()) {
            addView(style.text(context.getString(R.string.desk_no_windows), 15f, style.textDim).apply { gravity = Gravity.CENTER }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            return
        }
        for ((w, cell) in windows.zip(cells)) {
            val card = LinearLayout(context)
            card.orientation = LinearLayout.VERTICAL
            val thumb = ImageView(context)
            thumb.scaleType = ImageView.ScaleType.FIT_CENTER
            val snap = w.snapshot
            if (snap != null) thumb.setImageBitmap(snap) else thumb.setImageDrawable(w.content.icon)
            thumb.background = style.round(0xFF0E0E11.toInt(), 10f, style.line)
            thumb.clipToOutline = true
            card.addView(thumb, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            val label = LinearLayout(context)
            label.gravity = Gravity.CENTER
            label.addView(ImageView(context).apply { setImageDrawable(w.content.icon) }, LinearLayout.LayoutParams(style.dp(18), style.dp(18)).apply { rightMargin = style.dp(6) })
            label.addView(style.text(w.title.text, 13f, style.text))
            card.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, style.dp(30)))
            card.setOnClickListener {
                screen.closeOverview()
                screen.focus(w)
            }
            card.setOnHoverListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_HOVER_ENTER -> v.animate().scaleX(1.03f).scaleY(1.03f).setDuration(120).start()
                    android.view.MotionEvent.ACTION_HOVER_EXIT -> v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }
                false
            }
            addView(card, LayoutParams(cell.width(), cell.height() + style.dp(30)).apply {
                leftMargin = cell.left
                topMargin = cell.top
            })
        }
    }
}
