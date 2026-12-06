package com.aura.blackday

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser

object AuraIcons {

    private const val SW = 1.7f

    private class Shape(val path: Path, val fillA: Float, val strokeW: Float)

    private fun parse(d: String): Path = PathParser.createPathFromPathData(d)

    private class B {
        val list = ArrayList<Shape>()

        fun s(d: String) = apply { list += Shape(parse(d), 0f, SW) }
        fun f(d: String, a: Float = 1f) = apply { list += Shape(parse(d), a, 0f) }
        fun fs(d: String, a: Float = 1f) = apply { list += Shape(parse(d), a, SW) }

        fun circle(cx: Float, cy: Float, r: Float, fill: Float = 0f, stroke: Boolean = true) = apply {
            val p = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
            list += Shape(p, fill, if (stroke) SW else 0f)
        }

        fun oval(cx: Float, cy: Float, rx: Float, ry: Float, fill: Float = 0f, stroke: Boolean = true) = apply {
            val p = Path().apply { addOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW) }
            list += Shape(p, fill, if (stroke) SW else 0f)
        }

        fun rrect(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Float = 0f, stroke: Boolean = true) = apply {
            val p = Path().apply { addRoundRect(RectF(x, y, x + w, y + h), r, r, Path.Direction.CW) }
            list += Shape(p, fill, if (stroke) SW else 0f)
        }
    }

    private fun density() = Resources.getSystem().displayMetrics.density

    private fun withAlpha(color: Int, a: Float): Int {
        val na = ((color ushr 24) * a.coerceIn(0f, 1f)).toInt()
        return (na shl 24) or (color and 0xFFFFFF)
    }

    private class VIcon(
        private val dp: Float,
        private val color: Int,
        private val vw: Float,
        private val vh: Float,
        private val shapes: List<Shape>
    ) : Drawable() {

        private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var alphaMul = 1f

        override fun getIntrinsicWidth() = (vw * dp * density() / 24f).toInt()
        override fun getIntrinsicHeight() = (vh * dp * density() / 24f).toInt()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val sc = minOf(b.width() / vw, b.height() / vh)
            canvas.save()
            canvas.translate(b.left + (b.width() - vw * sc) / 2f, b.top + (b.height() - vh * sc) / 2f)
            canvas.scale(sc, sc)
            for (s in shapes) {
                if (s.fillA > 0f) {
                    fillP.color = withAlpha(color, s.fillA * alphaMul)
                    canvas.drawPath(s.path, fillP)
                }
                if (s.strokeW > 0f) {
                    strokeP.color = withAlpha(color, alphaMul)
                    strokeP.strokeWidth = s.strokeW
                    canvas.drawPath(s.path, strokeP)
                }
            }
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {
            alphaMul = alpha / 255f
            invalidateSelf()
        }

        override fun setColorFilter(cf: ColorFilter?) {
            strokeP.colorFilter = cf
            fillP.colorFilter = cf
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private class BadgeIcon(private val text: String, dp: Float, private val color: Int) : Drawable() {
        private val h = dp * density()
        private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = h * 0.56f
            textAlign = Paint.Align.CENTER
        }
        private val borderP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val pad = h * 0.26f
        private val w = textP.measureText(text) + pad * 2f
        private val rect = RectF()
        private var alphaMul = 1f

        override fun getIntrinsicWidth() = w.toInt()
        override fun getIntrinsicHeight() = h.toInt()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val bw = maxOf(1f, b.height() * 0.08f)
            borderP.strokeWidth = bw
            borderP.color = withAlpha(color, alphaMul)
            textP.color = withAlpha(color, alphaMul)
            textP.textSize = b.height() * 0.56f
            rect.set(b.left + bw / 2f, b.top + bw / 2f, b.right - bw / 2f, b.bottom - bw / 2f)
            val r = b.height() * 0.2f
            canvas.drawRoundRect(rect, r, r, borderP)
            val fm = textP.fontMetrics
            val y = rect.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText(text, rect.centerX(), y, textP)
        }

        override fun setAlpha(alpha: Int) {
            alphaMul = alpha / 255f
            invalidateSelf()
        }

        override fun setColorFilter(cf: ColorFilter?) {
            textP.colorFilter = cf
            borderP.colorFilter = cf
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private fun make(dp: Float, color: Int, vw: Float = 24f, vh: Float = 24f, f: B.() -> Unit): Drawable =
        VIcon(dp, color, vw, vh, B().apply(f).list)

    fun eye(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12z")
        circle(12f, 12f, 3f)
    }

    fun crosshair(dp: Float, color: Int): Drawable = make(dp, color) {
        circle(12f, 12f, 7f)
        s("M12 2v5M12 17v5M2 12h5M17 12h5")
    }

    fun gauge(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M4 18a8 8 0 1 1 16 0")
        s("M12 18l4-6")
    }

    fun lock(dp: Float, color: Int): Drawable = make(dp, color) {
        rrect(5f, 11f, 14f, 9f, 2f)
        s("M8 11V8a4 4 0 0 1 8 0v3")
    }

    fun thermometer(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M10 14.5V5a2 2 0 0 1 4 0v9.5a4 4 0 1 1-4 0z")
        s("M12 9v7")
    }

    fun power(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M12 3v8")
        s("M6.3 6.3a8 8 0 1 0 11.4 0")
    }

    fun leaf(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M5 19c0-8 5-13 14-14 0 9-5 14-13 14z")
        s("M5 19c3-5 6-8 10-10")
    }

    fun sliders(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M5 7h14M5 12h14M5 17h14")
        circle(9f, 7f, 1.7f)
        circle(15f, 12f, 1.7f)
        circle(8f, 17f, 1.7f)
    }

    fun flame(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M12 3c1 3.5 5 5.5 5 10a5 5 0 0 1-10 0c0-2 1-3.5 2.5-4.5 0 2 .8 3 2 3 .5-3-1-5.5.5-8.5z")
    }

    fun moon(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z")
    }

    fun steps(dp: Float, color: Int): Drawable = make(dp, color) {
        oval(8f, 8f, 2.6f, 4f)
        s("M6 15h4v1.5a2 2 0 0 1-4 0z")
        oval(16f, 6.5f, 2.6f, 4f)
        s("M14 13.5h4V15a2 2 0 0 1-4 0z")
    }

    fun wifi(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M2 9a15 15 0 0 1 20 0")
        s("M5.5 12.5a10 10 0 0 1 13 0")
        s("M9 16a5 5 0 0 1 6 0")
        circle(12f, 19.5f, 1f, fill = 1f)
    }

    fun bt(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M7 7l10 10-5 5V2l5 5L7 17")
    }

    fun data(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M8 20V6M4.5 9.5L8 6l3.5 3.5")
        s("M16 4v14M12.5 14.5L16 18l3.5-3.5")
    }

    fun bell(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M6 10a6 6 0 0 1 12 0c0 5 2 6 2 7H4c0-1 2-2 2-7z")
        s("M10 20a2 2 0 0 0 4 0")
    }

    fun mic(dp: Float, color: Int): Drawable = make(dp, color) {
        rrect(9f, 3f, 6f, 11f, 3f)
        s("M5 11a7 7 0 0 0 14 0M12 18v3M8 21h8")
    }

    fun voiceWave(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M3 12h2M7 8v8M11 4v16M15 8v8M19 10v4M22 12h0")
    }

    fun atmos(dp: Float, color: Int): Drawable = make(dp, color, 24f, 14f) {
        f("M1 1h4.5C9 1 11 3.7 11 7s-2 6-5.5 6H1V1z")
        f("M23 1h-4.5C15 1 13 3.7 13 7s2 6 5.5 6H23V1z")
    }

    fun hdrBadge(text: String, dp: Float, color: Int): Drawable = BadgeIcon(text, dp, color)

    fun noCalls(dp: Float, color: Int): Drawable = make(dp, color) {
        fs("M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a2 2 0 0 1-2 2A16 16 0 0 1 3 6a2 2 0 0 1 2-2z", 0.4f)
        s("M3 3l18 18")
    }

    fun screenshot(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M4 8V5h3M17 5h3v3M20 16v3h-3M7 19H4v-3")
        circle(12f, 12f, 3.6f, fill = 1f)
    }

    fun record(dp: Float, color: Int): Drawable = make(dp, color) {
        circle(12f, 12f, 8.5f)
        circle(12f, 12f, 4.4f, fill = 1f)
    }

    fun exit(dp: Float, color: Int): Drawable = make(dp, color) {
        fs("M10 4H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h4", 0.4f)
        s("M14 7.5l4.5 4.5-4.5 4.5M18.5 12H9")
    }

    fun amoled(dp: Float, color: Int): Drawable = make(dp, color) {
        rrect(6f, 2f, 12f, 20f, 2.5f, fill = 0.25f)
        circle(12f, 12f, 4f)
        fs("M12 8a4 4 0 0 1 0 8z")
    }

    fun bulb(dp: Float, color: Int): Drawable = make(dp, color) {
        s("M9 18h6M10 21h4")
        fs("M12 3a6 6 0 0 0-3.5 10.9c.6.5 1 1.3 1 2.1h5c0-.8.4-1.6 1-2.1A6 6 0 0 0 12 3z", 0.4f)
    }

    fun zoom(dp: Float, color: Int): Drawable = make(dp, color) {
        circle(10.5f, 10.5f, 6f)
        s("M15 15l5 5M10.5 8v5M8 10.5h5")
    }

    fun timer(dp: Float, color: Int): Drawable = make(dp, color) {
        circle(12f, 13.5f, 7.5f)
        s("M12 9.5v4l2.5 1.5M9.5 3h5")
    }
}
