package dev.omalauncher.ui.desk

import android.graphics.Rect

object DeskLayout {
    fun resize(
        start: Rect,
        edge: Int,
        dx: Int,
        dy: Int,
        minWidth: Int,
        minHeight: Int,
        bounds: Rect,
    ): Rect {
        var l = start.left
        var t = start.top
        var r = start.right
        var b = start.bottom
        if (edge and DeskWindow.LEFT != 0) l = minOf(start.left + dx, r - minWidth)
        if (edge and DeskWindow.RIGHT != 0) r = maxOf(start.right + dx, l + minWidth)
        if (edge and DeskWindow.TOP != 0) t = maxOf(bounds.top, minOf(start.top + dy, b - minHeight))
        if (edge and DeskWindow.BOTTOM != 0) b = maxOf(start.bottom + dy, t + minHeight)
        return Rect(l, t, r, b)
    }

    fun snapZone(
        x: Float,
        y: Float,
        width: Int,
        work: Rect,
        reach: Int,
    ): Rect? =
        when {
            y <= work.top + reach -> Rect(work)
            x <= reach -> Rect(work.left, work.top, work.centerX(), work.bottom)
            x >= width - 1 - reach -> Rect(work.centerX(), work.top, work.right, work.bottom)
            else -> null
        }

    fun cascade(
        index: Int,
        work: Rect,
        width: Int,
        height: Int,
        step: Int,
    ): Rect {
        val w = minOf(width, work.width())
        val h = minOf(height, work.height())
        val room = maxOf(1, minOf((work.width() - w) / step, (work.height() - h) / step))
        val n = index % (room + 1)
        val left = work.left + (work.width() - w) / 2 - room * step / 2 + n * step
        val top = work.top + maxOf(0, (work.height() - h) / 2 - room * step / 2) + n * step
        return Rect(left.coerceIn(work.left, work.right - w), top.coerceIn(work.top, work.bottom - h), 0, 0).let { Rect(it.left, it.top, it.left + w, it.top + h) }
    }

    fun grid(
        count: Int,
        area: Rect,
        gap: Int,
        aspect: Float,
    ): List<Rect> {
        if (count == 0) return emptyList()
        var best = 1
        var bestSize = 0f
        for (cols in 1..count) {
            val rows = (count + cols - 1) / cols
            val cellW = (area.width() - gap * (cols + 1)) / cols.toFloat()
            val cellH = (area.height() - gap * (rows + 1)) / rows.toFloat()
            val w = minOf(cellW, cellH * aspect)
            if (w > bestSize) {
                bestSize = w
                best = cols
            }
        }
        val cols = best
        val rows = (count + cols - 1) / cols
        val w = bestSize.toInt()
        val h = (bestSize / aspect).toInt()
        val totalH = rows * h + (rows - 1) * gap
        val top0 = area.top + (area.height() - totalH) / 2
        return List(count) { i ->
            val row = i / cols
            val inRow = if (row == rows - 1) count - row * cols else cols
            val rowW = inRow * w + (inRow - 1) * gap
            val left = area.left + (area.width() - rowW) / 2 + (i % cols) * (w + gap)
            val top = top0 + row * (h + gap)
            Rect(left, top, left + w, top + h)
        }
    }
}
