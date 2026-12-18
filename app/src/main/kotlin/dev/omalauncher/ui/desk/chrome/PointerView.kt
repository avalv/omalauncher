package dev.omalauncher.ui.desk.chrome

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

class PointerView(
    context: Context,
    private val style: DeskStyle,
) : View(context) {
    enum class Shape { ARROW, HORIZONTAL, VERTICAL, DIAGONAL, ANTI_DIAGONAL, MOVE }

    var x0 = 0f
        private set
    var y0 = 0f
        private set
    var shape = Shape.ARROW
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val edge =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
    private val arrow = Path()
    private val twoWay = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        build()
    }

    fun build() {
        val s = style.density
        edge.strokeWidth = 1.4f * s
        arrow.reset()
        arrow.moveTo(0f, 0f)
        arrow.lineTo(0f, 17f * s)
        arrow.lineTo(4.3f * s, 13.2f * s)
        arrow.lineTo(7.2f * s, 19.6f * s)
        arrow.lineTo(9.9f * s, 18.4f * s)
        arrow.lineTo(7.1f * s, 12.2f * s)
        arrow.lineTo(12.6f * s, 12.2f * s)
        arrow.close()
        twoWay.reset()
        val l = 9f * s
        val w = 2.2f * s
        val h = 4.6f * s
        twoWay.moveTo(-l, 0f)
        twoWay.lineTo(-l + h, -h)
        twoWay.lineTo(-l + h, -w)
        twoWay.lineTo(l - h, -w)
        twoWay.lineTo(l - h, -h)
        twoWay.lineTo(l, 0f)
        twoWay.lineTo(l - h, h)
        twoWay.lineTo(l - h, w)
        twoWay.lineTo(-l + h, w)
        twoWay.lineTo(-l + h, h)
        twoWay.close()
    }

    fun moveTo(
        x: Float,
        y: Float,
    ) {
        x0 = x
        y0 = y
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(x0, y0)
        when (shape) {
            Shape.ARROW -> {
                canvas.drawPath(arrow, fill)
                canvas.drawPath(arrow, edge)
            }
            else -> {
                canvas.rotate(
                    when (shape) {
                        Shape.VERTICAL -> 90f
                        Shape.DIAGONAL -> 45f
                        Shape.ANTI_DIAGONAL -> -45f
                        else -> 0f
                    },
                )
                canvas.drawPath(twoWay, fill)
                canvas.drawPath(twoWay, edge)
                if (shape == Shape.MOVE) {
                    canvas.rotate(90f)
                    canvas.drawPath(twoWay, fill)
                    canvas.drawPath(twoWay, edge)
                }
            }
        }
        canvas.restore()
    }
}
