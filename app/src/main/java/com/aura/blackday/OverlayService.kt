package com.aura.blackday

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as WP
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Семантический цвет активной кнопки (CSS v7 из Безымянный.html): --ar, --ab, граница, свечение. */
private class Sem(val c: Int, val bg: Float = .22f, val line: Float = .8f, val glow: Float = .38f)

/** Фон кнопки/карточки: заливка + внутреннее свечение + рамка. */
private class BtnBg(private val radius: Float, private val sw: Float) : Drawable() {
    var fill = 0
    var line = 0
    var glow = 0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rf = RectF()
    private val clip = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        rf.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        p.style = Paint.Style.FILL
        p.color = fill
        c.drawRoundRect(rf, radius, radius, p)
        if (glow != 0) {
            c.save()
            clip.reset()
            clip.addRoundRect(rf, radius, radius, Path.Direction.CW)
            c.clipPath(clip)
            p.style = Paint.Style.STROKE
            p.strokeWidth = sw * 5f
            p.color = glow
            c.drawRoundRect(rf, radius, radius, p)
            c.restore()
        }
        if (line != 0 && sw > 0f) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = sw
            p.color = line
            rf.inset(sw / 2f, sw / 2f)
            c.drawRoundRect(rf, radius, radius, p)
        }
    }

    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Фон всплывающего уведомления (.toast): тёмная карточка, рамка и акцентная полоса слева. */
private class ToastBg(private val r: Float, private val bar: Float, private val accent: Int) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rf = RectF()
    private val clip = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        rf.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        p.style = Paint.Style.FILL
        p.color = 0xF2101016.toInt()
        c.drawRoundRect(rf, r, r, p)
        c.save()
        clip.reset()
        clip.addRoundRect(rf, r, r, Path.Direction.CW)
        c.clipPath(clip)
        p.color = accent
        c.drawRect(rf.left, rf.top, rf.left + bar, rf.bottom, p)
        c.restore()
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1f
        p.color = 0x24FFFFFF
        rf.inset(.5f, .5f)
        c.drawRoundRect(rf, r, r, p)
    }

    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

class OverlayService : Service() {

    // ======================================================== палитра (Безымянный.html, .game v2–v12)
    private val ACC = 0xFFE11D48.toInt()
    private val GRN = 0xFF22C55E.toInt()
    private val AMB = 0xFFF59E0B.toInt()
    private val MUTED = 0xFF9CA3AF.toInt()
    private val TXT_OFF = 0xFFA1A1AA.toInt()      // .tile / .mrow / .ntile / .pw
    private val TXT_XB = 0xFFD4D4D8.toInt()       // .xb, иконки .pi
    private val TXT_PN = 0xFFF4F4F6.toInt()       // .pn
    private val TXT_Q = 0xFF8A8A94.toInt()        // .q
    private val PANEL = 0x8F0C0C12.toInt()        // rgba(12,12,18,.56)
    private val PANEL_LINE = 0x29FFFFFF           // --gl rgba(255,255,255,.16)

    private fun rgb(r: Int, g: Int, b: Int) = Color.rgb(r, g, b)

    private val S_DEF = Sem(rgb(226, 232, 240))
    private val S_WIFI = Sem(rgb(22, 163, 74))            // [data-q=wifi], [data-q=data]
    private val S_BLUE = Sem(rgb(59, 130, 246))           // [data-q=bt], #tAtm
    private val S_CNT = Sem(rgb(56, 189, 248))            // #pCnt
    private val S_AMBER = Sem(rgb(245, 158, 11))          // #tHdr, #tAwake, #pLock, NV mode 2
    private val S_VIOLET = Sem(rgb(139, 92, 246))         // #tVoice, #tMic3, #tDnd
    private val S_NV = Sem(rgb(34, 197, 94))              // #pNV
    private val S_STEPS = Sem(rgb(20, 184, 166))          // #tSteps
    private val S_THERM = Sem(rgb(249, 115, 22))          // #pTherm
    private val S_ROSE = Sem(rgb(225, 29, 72))            // #tRec, #pCross, #tCall
    private val S_NOTE = Sem(rgb(226, 232, 240), .12f, .45f, .12f)   // #tNote
    private val S_AM = Sem(Color.WHITE, .22f, 1f, .3f)    // #tAm
    private val S_ZOOM = Sem(rgb(34, 211, 238))           // #pZoom
    private val S_TIMER = Sem(rgb(244, 114, 182))         // #pTimer
    private val S_ECO = Sem(rgb(22, 163, 74), .22f, 1f, .22f)      // .mrow[data-m=Eco]
    private val S_BAL = Sem(rgb(202, 138, 4), .22f, 1f, .22f)      // .mrow[data-m=Balance]
    private val S_RISE = Sem(rgb(220, 38, 38), .22f, 1f, .22f)     // .mrow[data-m=Rise]

    private val NF = WP.FLAG_NOT_FOCUSABLE
    private val NT = WP.FLAG_NOT_TOUCHABLE
    private val FULL = WP.FLAG_LAYOUT_IN_SCREEN or WP.FLAG_LAYOUT_NO_LIMITS
    private val MP = ViewGroup.LayoutParams.MATCH_PARENT
    private val WC = ViewGroup.LayoutParams.WRAP_CONTENT

    private val XCOL = listOf("#22C55E", "#E11D48", "#38BDF8", "#FFFFFF")
    private val XSZ = listOf(20, 30, 44)
    private val TM_L = arrayOf("Таймер", "10с", "30с", "60с", "Секундомер")
    private val FPS_L = intArrayOf(60, 90, 120)

    // ======================================================== состояние
    private lateinit var wm: WindowManager
    private lateinit var tabLp: WP
    private val ui = Handler(Looper.getMainLooper())

    private var pkg = ""
    private var prof = GameProfile()

    private var tab: FrameLayout? = null
    private var cockpit: FrameLayout? = null
    private var cockLp: WP? = null
    private var cross: CrosshairView? = null
    private var filter: FilterView? = null
    private var lockV: View? = null
    private var hud: LinearLayout? = null
    private var hudCnt: TextView? = null
    private var hudRec: LinearLayout? = null
    private var hudRecDot: View? = null
    private var hudRecT: TextView? = null
    private var hudRecF: TextView? = null
    private var hudTmr: LinearLayout? = null
    private var hudTmrT: TextView? = null
    private var tickerV: TickerView? = null
    private var toastV: TextView? = null

    private var crossOn = false
    private var lockOn = false
    private var lens = 0
    private var lensDeadline = 0L
    private var timerMode = 0
    private var timerStart = 0L
    private var timerTotal = 0L
    private var recFps = 60
    private var recStart = 0L
    private var ping = -2
    private var tk = 0
    private var warnBr = false
    private var boosted = false
    private var fgNote: Notification? = null
    private var fgMic = false
    private var telem: Telemetry? = null
    private var openedAt = 0L

    private var insL = 0
    private var insT = 0
    private var insR = 0
    private var insB = 0

    private var portrait = false
    private var monitoring = false
    private var inGame = false
    private var lastFg: String? = null
    private var lastQ = 0L

    private val syncs = mutableListOf<() -> Unit>()
    private val panels = mutableListOf<Pair<View, Int>>()

    private val mqListener: () -> Unit = { ui.post { tickerPump() } }

    private val tick = object : Runnable {
        override fun run() {
            tk++
            if (tk % 2 == 0) telem = SystemControllers.getTelemetry(this@OverlayService)
            if (tk % 10 == 1 && (PrefsStore.counter || cockpit != null)) pingOnce()
            timerTick()
            trackRec()
            checkLensAlive()
            updateHud()
            tickerPump()
            if (cockpit != null && tk % 2 == 0) syncAll()
            ui.postDelayed(this, 500)
        }
    }

    private val watch = object : Runnable {
        override fun run() {
            pollForeground()
            ui.postDelayed(this, 1500)
        }
    }

    private val hideToast = Runnable { toastV?.visibility = View.GONE }

    // ======================================================== helpers
    private fun Int.dp() = (this * resources.displayMetrics.density).toInt()
    private fun Float.dp() = (this * resources.displayMetrics.density).toInt()
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private fun al(c: Int, a: Float) = (c and 0xFFFFFF) or ((a * 255f).toInt() shl 24)
    private fun tw() = 18.dp()
    private fun th() = 80.dp()
    private fun saveProf() { if (pkg.isNotEmpty()) PrefsStore.saveProfile(pkg, prof) }
    private fun syncAll() = syncs.toList().forEach { it() }
    private fun tel(): Telemetry = telem ?: SystemControllers.getTelemetry(this).also { telem = it }
    private fun hz() = tel().refreshHz
    private fun temp() = tel().tempC.toInt()

    private fun toast(s: String) {
        if (!::wm.isInitialized) {
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
            return
        }
        val v = toastV ?: makeToast().also { toastV = it }
        v.text = s
        v.visibility = View.VISIBLE
        ui.removeCallbacks(hideToast)
        ui.postDelayed(hideToast, 2000)
    }

    private fun makeToast(): TextView {
        val v = TextView(this).apply {
            textSize = 13f
            setTextColor(TXT_PN)
            gravity = Gravity.CENTER
            setPadding(16.dp(), 11.dp(), 16.dp(), 11.dp())
            maxWidth = bounds().width() - 40.dp()
            background = ToastBg(12.dp().toFloat(), 3.dp().toFloat(), ACC)
            visibility = View.GONE
        }
        val top = max(insT, 4.dp()) + (if (bounds().height() < 380.dp()) 46 else 56).dp()
        wm.addView(v, lp(WC, WC, NF or NT or WP.FLAG_LAYOUT_NO_LIMITS).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = top
        })
        return v
    }

    private fun pingTxt() = when { ping == -2 -> "… мс"; ping < 0 -> "Нет сети"; else -> "$ping мс" }
    private fun pingColor() = when {
        ping < 0 -> if (ping == -2) MUTED else TXT_Q
        ping < 60 -> GRN
        ping < 120 -> AMB
        else -> ACC
    }

    private fun pingOnce() = Thread {
        val ms = try {
            val t = System.nanoTime()
            Socket().use { it.connect(InetSocketAddress("1.1.1.1", 443), 1500) }
            ((System.nanoTime() - t) / 1_000_000).toInt()
        } catch (e: Exception) { -1 }
        ui.post { ping = ms }
    }.start()

    @Suppress("DEPRECATION")
    private fun bounds(): Rect =
        if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.bounds
        else DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }.let { Rect(0, 0, it.widthPixels, it.heightPixels) }

    private fun lp(w: Int, h: Int, f: Int) =
        WP(w, h, WP.TYPE_APPLICATION_OVERLAY, f, PixelFormat.TRANSLUCENT).apply {
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= 30) WP.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WP.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

    private fun addOv(v: View, p: WP) {
        runCatching { wm.addView(v, p) }
        v.visibility = if (showOn()) View.VISIBLE else View.GONE
    }

    private fun rm(v: View?) { v?.let { runCatching { wm.removeViewImmediate(it) } } }

    /** Ширины колонок как в CSS: --pc / --wn / --tl (dp). */
    private fun dims(wdp: Float): Triple<Int, Int, Int> = Triple(
        (wdp * .10f).coerceIn(80f, 108f).toInt(),
        (wdp * .15f).coerceIn(116f, 168f).toInt(),
        (wdp * .14f).coerceIn(108f, 136f).toInt()
    )

    private fun paintPanel(v: View, r: Int) {
        val am = PrefsStore.amoled
        v.background = GradientDrawable().apply {
            setColor(if (am) 0xFF000000.toInt() else PANEL)
            cornerRadius = r.dp().toFloat()
            setStroke(1.dp(), if (am) 0x1FFFFFFF else PANEL_LINE)
        }
    }

    private fun repaintPanels() = panels.forEach { paintPanel(it.first, it.second) }

    private fun panel(r: Int = 16): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        panels += this to r
        paintPanel(this, r)
    }

    /** Внутренняя карточка (.pc / .ind / .net): rgba(255,255,255,.05), в AMOLED — .03 + рамка .12. */
    private fun <T : View> card(v: T, r: Int = 12): T {
        val d = BtnBg(r.dp().toFloat(), 1.dp().toFloat())
        v.background = d
        val s = {
            val am = PrefsStore.amoled
            d.fill = if (am) 0x08FFFFFF else 0x0DFFFFFF
            d.line = if (am) 0x1FFFFFFF else 0x12FFFFFF
            d.invalidateSelf()
        }
        syncs += s
        s()
        return v
    }

    private fun lpv(w: Int, h: Int, weight: Float = 0f, top: Int = 0, start: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top.dp(); marginStart = start.dp() }

    /** Прокручиваемая колонка: если экран низкий — элементы не сжимаются, а прокручиваются; если высокий — растягиваются по весу. */
    private fun scroller(content: View): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(content, ViewGroup.LayoutParams(MP, WC))
    }

    // ======================================================== кнопка
    private inner class Btn(
        private val icon: ((Float, Int) -> Drawable)?,
        private val iconDp: Float,
        private val label: () -> String,
        private val sem: () -> Sem,
        private val isOn: () -> Boolean,
        vertical: Boolean,
        radius: Int,
        textSp: Int,
        private val upper: Boolean,
        private val offText: Int,
        lines: Int,
        private val iconSem: Boolean,
        iconBox: Int
    ) : LinearLayout(this@OverlayService) {

        private val iv: ImageView? =
            if (icon != null) ImageView(this@OverlayService).apply { scaleType = ImageView.ScaleType.CENTER_INSIDE } else null
        private val tv = TextView(this@OverlayService)
        private val bgd = BtnBg(radius.dp().toFloat(), 1.dp().toFloat())

        init {
            background = bgd
            gravity = Gravity.CENTER
            tv.typeface = Typeface.DEFAULT_BOLD
            tv.maxLines = lines
            tv.includeFontPadding = false
            tv.gravity = Gravity.CENTER
            if (upper) tv.letterSpacing = 0.05f
            if (vertical) {
                orientation = VERTICAL
                setPadding(1.dp(), 3.dp(), 1.dp(), 3.dp())
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(tv, 6, textSp, 1, TypedValue.COMPLEX_UNIT_SP)
                iv?.let { addView(it, LayoutParams(MP, iconBox.dp())) }
                addView(tv, LayoutParams(MP, WC).apply { topMargin = if (iv != null) 3.dp() else 0 })
            } else {
                orientation = HORIZONTAL
                setPadding(10.dp(), 0, 10.dp(), 0)
                tv.textSize = textSp.toFloat()
                iv?.let { addView(it, LayoutParams(iconBox.dp(), iconBox.dp())) }
                addView(tv, LayoutParams(WC, WC).apply { marginStart = if (iv != null) 6.dp() else 0 })
            }
        }

        fun refresh() {
            val on = isOn()
            val s = sem()
            val am = PrefsStore.amoled
            val t = label()
            tv.text = if (upper) t.uppercase() else t
            tv.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
            val txt = if (on) Color.WHITE else offText
            tv.setTextColor(txt)
            val ic = if (on && iconSem) s.c else txt
            val f = icon
            if (iv != null && f != null) iv.setImageDrawable(f(iconDp, ic))
            if (on) {
                bgd.fill = al(s.c, s.bg)
                bgd.line = al(s.c, s.line)
                bgd.glow = al(s.c, s.glow * .5f)
            } else {
                bgd.fill = if (am) 0x08FFFFFF else 0x0DFFFFFF
                bgd.line = if (am) 0x1FFFFFFF else 0x12FFFFFF
                bgd.glow = 0
            }
            bgd.invalidateSelf()
        }
    }

    private fun mk(
        icon: ((Float, Int) -> Drawable)?,
        iconDp: Float,
        label: () -> String,
        sem: () -> Sem,
        on: () -> Boolean,
        vertical: Boolean,
        radius: Int,
        textSp: Int,
        upper: Boolean = false,
        offText: Int = TXT_OFF,
        lines: Int = 1,
        iconSem: Boolean = false,
        iconBox: Int = 18,
        onLong: (() -> Unit)? = null,
        click: () -> Unit
    ): Btn {
        val b = Btn(icon, iconDp, label, sem, on, vertical, radius, textSp, upper, offText, lines, iconSem, iconBox)
        syncs += { b.refresh() }
        b.refresh()
        b.setOnClickListener { click(); syncAll() }
        onLong?.let { f -> b.setOnLongClickListener { f(); syncAll(); true } }
        return b
    }

    // ======================================================== вертикальный 12-сегментный слайдер (.vs)
    private inner class VSlider(
        private val icon: (Float, Int) -> Drawable,
        private val get: () -> Int,
        private val put: (Int) -> Unit
    ) : View(this@OverlayService) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            textSize = sp(10f)
        }
        private val bgd = BtnBg(12.dp().toFloat(), 1.dp().toFloat())
        private val rf = RectF()
        private var barTop = 0f
        private var barBottom = 1f

        override fun onDraw(c: Canvas) {
            val am = PrefsStore.amoled
            bgd.fill = if (am) 0x08FFFFFF else 0x0DFFFFFF
            bgd.line = if (am) 0x1FFFFFFF else 0x12FFFFFF
            bgd.setBounds(0, 0, width, height)
            bgd.draw(c)

            val pad = 6.dp()
            val isz = 16.dp()
            val ic = icon(16f, Color.WHITE)
            ic.setBounds((width - isz) / 2, pad, (width + isz) / 2, pad + isz)
            ic.draw(c)

            val fm = tp.fontMetrics
            val base = height - pad - fm.descent
            val v = get().coerceIn(0, 100)
            c.drawText("$v%", width / 2f, base, tp)

            barTop = (pad + isz + 4.dp()).toFloat()
            barBottom = base + fm.ascent - 4.dp()
            val n = 12
            val g = 3.dp().toFloat()
            val sg = max(3.dp().toFloat(), ((barBottom - barTop) - g * (n - 1)) / n)
            val bw = min(22.dp(), width - 8.dp()).toFloat()
            val l = (width - bw) / 2f
            val lit = (v * n + 50) / 100
            for (i in 0 until n) {
                val bt = barBottom - i * (sg + g)
                p.color = if (i < lit) 0xD1FFFFFF.toInt() else 0x17FFFFFF
                rf.set(l, bt - sg, l + bw, bt)
                c.drawRoundRect(rf, 3.dp().toFloat(), 3.dp().toFloat(), p)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                parent?.requestDisallowInterceptTouchEvent(true)
                val span = max(1f, barBottom - barTop)
                val fr = 1f - ((e.y - barTop) / span).coerceIn(0f, 1f)
                val v = Math.round(fr * 12) * 100 / 12
                if (v != get()) put(v)
                invalidate()
            }
            return true
        }
    }

    // ======================================================== мини-панель прицела (.xhp): формы / цвета / размеры
    private inner class XPick(
        private val kind: Int,            // 0 — форма, 1 — цвет, 2 — текст (S/M/L)
        private val arg: String,
        private val sel: () -> Boolean,
        private val pick: () -> Unit
    ) : View(this@OverlayService) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bgd = BtnBg(8.dp().toFloat(), 1.dp().toFloat())

        init { setOnClickListener { pick(); syncAll() } }

        override fun onDraw(c: Canvas) {
            val s = sel()
            val cx = width / 2f
            val cy = height / 2f
            if (kind == 1) {
                val r = 10.dp().toFloat()
                p.style = Paint.Style.FILL
                p.color = Color.parseColor(arg)
                c.drawCircle(cx, cy, r, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.dp().toFloat()
                p.color = if (s) Color.WHITE else 0x33FFFFFF
                c.drawCircle(cx, cy, r, p)
                if (s) {
                    p.color = 0x59FFFFFF
                    c.drawCircle(cx, cy, r + 2.dp(), p)
                }
                return
            }
            bgd.fill = if (s) 0x33FFFFFF else 0x0DFFFFFF
            bgd.line = if (s) Color.WHITE else 0x1AFFFFFF
            bgd.setBounds(0, 0, width, height)
            bgd.draw(c)
            val col = if (s) Color.WHITE else TXT_XB
            p.color = col
            if (kind == 2) {
                p.style = Paint.Style.FILL
                p.typeface = Typeface.DEFAULT_BOLD
                p.textAlign = Paint.Align.CENTER
                p.textSize = sp(11f)
                val fm = p.fontMetrics
                c.drawText(arg, cx, cy - (fm.ascent + fm.descent) / 2f, p)
                return
            }
            p.strokeWidth = 1.8f.dp().toFloat()
            p.strokeCap = Paint.Cap.ROUND
            when (arg) {
                "dot" -> { p.style = Paint.Style.FILL; c.drawCircle(cx, cy, 2.6f.dp().toFloat(), p) }
                "circle" -> {
                    p.style = Paint.Style.STROKE
                    c.drawCircle(cx, cy, 5.dp().toFloat(), p)
                    p.style = Paint.Style.FILL
                    c.drawCircle(cx, cy, 1.2f.dp().toFloat(), p)
                }
                else -> {
                    p.style = Paint.Style.STROKE
                    val a = 5.dp().toFloat()
                    c.drawLine(cx, cy - a, cx, cy + a, p)
                    c.drawLine(cx - a, cy, cx + a, cy, p)
                }
            }
        }
    }

    // ======================================================== цветовой фильтр поверх игры (HDR / Night Vision / Shadow Lift / Тепловизор)
    /**
     * Без root нельзя применить цветовую матрицу к окну чужой игры, поэтому фильтр — это сквозной (NOT_TOUCHABLE)
     * слой с реальной цветокоррекцией поверх экрана. Параметры подобраны по CSS из эталона:
     *  HDR  = saturate(1.25) contrast(1.08)                    → холодно-тёплый тон + виньетка
     *  HDR+ = saturate(1.55) contrast(1.18) brightness(1.04)   → то же сильнее (+ яркость через системную подсветку)
     *  NV   = зелёное усиление (+ яркость 1.45 через effBright)
     *  Lift = светлая вуаль: поднимает чёрный, белый остаётся белым (тени осветляются без засвета)
     *  Therm = градиент «тепловизора»
     */
    private inner class FilterView : View(this@OverlayService) {
        var nv = 0
        var th = false
        var hdr = 0

        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var vig: RadialGradient? = null
        private var tone: LinearGradient? = null
        private var heat: LinearGradient? = null

        fun active() = nv != 0 || th || hdr != 0

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            val wf = w.toFloat()
            val hf = h.toFloat()
            val r = max(1f, sqrt(wf * wf + hf * hf) / 2f)
            vig = RadialGradient(
                wf / 2f, hf / 2f, r,
                intArrayOf(0x00000000, 0x00000000, 0xFF000000.toInt()),
                floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP
            )
            tone = LinearGradient(
                0f, 0f, 0f, hf,
                intArrayOf(0x4038BDF8, 0x00000000, 0x40F59E0B),
                floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP
            )
            heat = LinearGradient(
                0f, 0f, 0f, hf,
                intArrayOf(0x704C1D95, 0x70E11D48, 0x70F97316, 0x70FDE047),
                floatArrayOf(0f, .38f, .7f, 1f), Shader.TileMode.CLAMP
            )
        }

        private fun fillShader(c: Canvas, s: Shader?, a: Int) {
            p.shader = s
            p.color = Color.BLACK
            p.alpha = a
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        }

        private fun fillColor(c: Canvas, col: Int) {
            p.shader = null
            p.color = col
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        }

        override fun onDraw(c: Canvas) {
            if (th) fillShader(c, heat, 255)
            when (nv) {
                1 -> fillColor(c, 0x4A22FF66)
                2 -> fillColor(c, 0x30FFEBD2)
            }
            if (hdr > 0) {
                val k = if (hdr == 2) 1f else .55f
                fillShader(c, tone, (255 * k).toInt())
                fillShader(c, vig, (if (hdr == 2) 150 else 80))
            }
            p.shader = null
        }
    }

    private fun addFilter() {
        val v = FilterView()
        v.visibility = View.GONE
        filter = v
        runCatching { wm.addView(v, lp(MP, MP, NF or NT or FULL)) }
    }

    // ======================================================== бегущая строка (.ticker)
    private inner class TickerView : View(this@OverlayService) {
        private inner class Seg(val text: String, val color: Int, val bold: Boolean, val w: Float, val sep: Boolean)

        private var segs: List<Seg> = emptyList()
        private var total = 0f
        private var t0 = 0L
        var running = false
            private set
        var compact = false
            set(v) { field = v; invalidate() }

        private val boldP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = sp(12f)
        }
        private val normP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = sp(12f)
            color = 0xD9F4F4F6.toInt()
        }
        private val bgP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rf = RectF()
        private val clip = Path()
        private var grad: LinearGradient? = null

        private val speed get() = 0.075f * resources.displayMetrics.density   // пикселей в миллисекунду
        private val sepGap get() = 16.dp().toFloat()

        private fun kindColor(k: Char) = when (k) {
            'w' -> 0xFF4ADE80.toInt()
            't' -> 0xFF38BDF8.toInt()
            'd' -> 0xFF8B9CFF.toInt()
            's' -> 0xFFCBD5E1.toInt()
            'm' -> 0xFFFBBF24.toInt()
            else -> 0xFFE5E7EB.toInt()
        }

        fun play(list: List<MarqueeMsg>) {
            val out = ArrayList<Seg>()
            list.forEachIndexed { i, m ->
                if (i > 0) out += Seg("", 0, false, sepGap * 2f + 5.dp(), true)
                out += Seg(m.app, kindColor(m.kind), true, boldP.measureText(m.app), false)
                val body = " " + m.text
                out += Seg(body, 0, false, normP.measureText(body), false)
            }
            segs = out
            total = out.sumOf { it.w.toDouble() }.toFloat()
            t0 = 0L
            running = true
            removeCallbacks(frame)
            postOnAnimation(frame)
            invalidate()
        }

        fun stopNow() {
            running = false
            removeCallbacks(frame)
        }

        private val frame = object : Runnable {
            override fun run() {
                if (!running) return
                if (width == 0) { postOnAnimation(this); return }
                val now = SystemClock.uptimeMillis()
                if (t0 == 0L) t0 = now
                val x = width - (now - t0) * speed
                if (x + total < 0f) {
                    running = false
                    invalidate()
                    tickerPump()
                    return
                }
                invalidate()
                postOnAnimation(this)
            }
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            val c = 0xC708080C.toInt()
            val z = c and 0xFFFFFF
            grad = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(z, c, c, z), floatArrayOf(0f, .08f, .92f, 1f), Shader.TileMode.CLAMP)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (compact) {
                val r = 13.dp().toFloat()
                bgP.shader = null
                bgP.style = Paint.Style.FILL
                bgP.color = 0xD108080C.toInt()
                rf.set(0f, 0f, w, h)
                c.drawRoundRect(rf, r, r, bgP)
                bgP.style = Paint.Style.STROKE
                bgP.strokeWidth = 1f
                bgP.color = 0x1FFFFFFF
                rf.inset(.5f, .5f)
                c.drawRoundRect(rf, r, r, bgP)
                c.save()
                clip.reset()
                clip.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
                c.clipPath(clip)
            } else {
                bgP.style = Paint.Style.FILL
                bgP.shader = grad
                c.drawRect(0f, 0f, w, h, bgP)
                bgP.shader = null
            }
            if (running && t0 != 0L) {
                var x = w - (SystemClock.uptimeMillis() - t0) * speed
                val fm = normP.fontMetrics
                val base = h / 2f - (fm.ascent + fm.descent) / 2f
                for (s in segs) {
                    if (x > w) break
                    if (x + s.w >= 0f) {
                        if (s.sep) {
                            bgP.style = Paint.Style.FILL
                            bgP.color = 0x59FFFFFF
                            c.drawCircle(x + s.w / 2f, h / 2f, 2.5f.dp().toFloat(), bgP)
                        } else {
                            val pp = if (s.bold) boldP else normP
                            if (s.bold) pp.color = s.color
                            c.drawText(s.text, x, base, pp)
                        }
                    }
                    x += s.w
                }
            }
            if (compact) c.restore()
        }
    }

    private fun tickerPump() {
        if (!::wm.isInitialized) return
        if (!PrefsStore.marqueeOn) {
            MarqueeQueue.clear()
            tickerV?.let { it.stopNow(); it.visibility = View.GONE }
            return
        }
        if (!showOn()) return
        val v = tickerV
        if (v != null && v.running) return
        val batch = ArrayList<MarqueeMsg>()
        while (batch.size < 5) {
            val m = MarqueeQueue.poll() ?: break
            batch.add(m)
        }
        if (batch.isEmpty()) {
            v?.visibility = View.GONE
            return
        }
        val t = v ?: TickerView().also {
            tickerV = it
            addOv(it, lp(MP, 26.dp(), NF or NT or WP.FLAG_LAYOUT_NO_LIMITS).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            })
            applyTickerLayout()
        }
        t.visibility = View.VISIBLE
        t.play(batch)
    }

    /** Закрытая панель: строка на всю ширину. Открытая (.uopen): капсула между левой и правой колонками. */
    private fun applyTickerLayout() {
        val v = tickerV ?: return
        val p = v.layoutParams as? WP ?: return
        val b = bounds()
        p.height = 26.dp()
        if (cockpit != null) {
            val (pc, wn, tl) = dims(b.width() / resources.displayMetrics.density)
            val left = max(insL, 16.dp()) + (pc + wn + 8).dp()
            val right = max(insR, 16.dp()) + (tl + wn + 8).dp()
            p.width = max(80.dp(), b.width() - left - right)
            p.x = (left - right) / 2
            p.y = max(insT, 4.dp()) + 8.dp()
            v.compact = true
        } else {
            p.width = MP
            p.x = 0
            p.y = max(insT, 4.dp())
            v.compact = false
        }
        runCatching { wm.updateViewLayout(v, p) }
    }

    // ======================================================== проверка «игра на экране»
    private fun usageOk(): Boolean {
        val ao = getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        else @Suppress("DEPRECATION")
        ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun showOn() = !portrait && (!monitoring || inGame)
    private fun tabAllowed() = showOn()

    private fun updateTab() {
        tab?.visibility = if (cockpit == null && tabAllowed()) View.VISIBLE else View.GONE
    }

    /** Всё, что рисуется поверх игры, видно только когда игра на экране. */
    private fun updateVisibility() {
        val vis = if (showOn()) View.VISIBLE else View.GONE
        listOfNotNull(cross, lockV, hud).forEach { it.visibility = vis }
        filter?.let { it.visibility = if (showOn() && it.active()) View.VISIBLE else View.GONE }
        tickerV?.let { if (!showOn()) it.visibility = View.GONE }
        updateTab()
    }

    private fun gate() {
        if (!tabAllowed() && cockpit != null) closeCockpit()
        updateVisibility()
        tickerPump()
    }

    private fun resetWatch() {
        lastFg = null
        lastQ = 0L
        monitoring = pkg.isNotEmpty() && usageOk()
        inGame = !monitoring
    }

    @Suppress("DEPRECATION")
    private fun pollForeground() {
        val m = pkg.isNotEmpty() && usageOk()
        if (!m) {
            if (monitoring) { monitoring = false; inGame = true; gate() }
            return
        }
        if (!monitoring) { monitoring = true; inGame = false; lastFg = null; lastQ = 0L }
        val um = getSystemService(UsageStatsManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val from = if (lastQ == 0L) now - 60_000L else lastQ - 1_000L
        lastQ = now
        runCatching {
            val ev = um.queryEvents(from, now)
            val e = UsageEvents.Event()
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND && e.packageName != "com.android.systemui") {
                    lastFg = e.packageName
                }
            }
        }
        if (lastFg == null) {
            runCatching {
                um.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 600_000L, now)
                    ?.filter { it.packageName != "com.android.systemui" }
                    ?.maxByOrNull { it.lastTimeUsed }
                    ?.let { lastFg = it.packageName }
            }
        }
        val fg = lastFg ?: return
        val now2 = fg == pkg
        if (now2 != inGame) { inGame = now2; gate() }
    }

    // ======================================================== жизненный цикл
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        i?.getStringExtra("pkg")?.takeIf { it.isNotEmpty() }?.let {
            pkg = it
            prof = PrefsStore.getProfile(it)
            resetWatch()
            if (::wm.isInitialized) { beginGame(); gate() }
        }
        return START_STICKY
    }

    private fun startFg(nt: Notification) {
        fgNote = nt
        val micOk = SystemControllers.hasMicPermission(this)
        if (Build.VERSION.SDK_INT >= 34) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (micOk) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            try {
                startForeground(1, nt, type)
                fgMic = micOk
                return
            } catch (e: Exception) {
                // манифест без foregroundServiceType="specialUse|microphone" или нет права FOREGROUND_SERVICE_MICROPHONE
            }
            fgMic = false
            startForeground(1, nt, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else if (Build.VERSION.SDK_INT >= 30 && micOk) {
            try {
                startForeground(1, nt, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                fgMic = true
                return
            } catch (e: Exception) {
            }
            fgMic = false
            startForeground(1, nt)
        } else {
            fgMic = false
            startForeground(1, nt)
        }
    }

    /** Разрешение на микрофон могли выдать уже после старта сервиса — переобъявляем тип foreground-сервиса. */
    private fun ensureMicFg() {
        if (fgMic || !SystemControllers.hasMicPermission(this)) return
        fgNote?.let { n -> runCatching { startFg(n) } }
    }

    override fun onCreate() {
        super.onCreate()
        PrefsStore.init(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("aura_overlay", "AURA Overlay", NotificationManager.IMPORTANCE_LOW)
        )
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val st = PendingIntent.getService(this, 1,
            Intent(this, OverlayService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val nt = NotificationCompat.Builder(this, "aura_overlay")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("AURA Blackday").setContentText("Оверлей активен")
            .setContentIntent(pi).addAction(0, "Остановить", st).setOngoing(true).build()
        startFg(nt)

        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        wm = getSystemService(WindowManager::class.java)
        refreshInsets()
        addFilter()
        addTab()
        MarqueeQueue.addListener(mqListener)
        ui.postDelayed(tick, 500)
        ui.postDelayed(watch, 1500)
        if (pkg.isNotEmpty()) beginGame()
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (!::wm.isInitialized) return
        portrait = c.orientation == Configuration.ORIENTATION_PORTRAIT
        closeCockpit()
        refreshInsets()
        tab?.let {
            val b = bounds()
            tabLp.x = if (PrefsStore.gtabRight) b.width() - tw() else 0
            tabLp.y = tabLp.y.coerceIn(0, maxOf(0, b.height() - th()))
            wm.updateViewLayout(it, tabLp)
        }
        applyTickerLayout()
        updateVisibility()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        MarqueeQueue.removeListener(mqListener)

        // запись и лупа не должны остаться висеть после выхода
        if (MediaProjectionService.active) {
            if (MediaProjectionService.recording) cap(MediaProjectionService.ACTION_RECORD_STOP)
            if (lens != 0) cap(MediaProjectionService.ACTION_LENS, zoom = 0)
        }

        // обязательно выключаем сброс звонков и все звуковые эффекты
        PrefsStore.callBlockActive = false
        PrefsStore.resetOverlayState()
        PrefsStore.callBlockActive = false
        SystemControllers.releaseAll()
        if (boosted && pkg.isNotEmpty()) runCatching { SystemControllers.setBrightness(this, prof.bright) }

        tickerV?.stopNow()
        if (::wm.isInitialized) listOfNotNull(tab, cockpit, cross, filter, lockV, hud, tickerV, toastV)
            .forEach { runCatching { wm.removeViewImmediate(it) } }
        super.onDestroy()
    }

    // ======================================================== начало игры (сброс состояния, как T в HTML)
    private fun beginGame() {
        if (!::wm.isInitialized) return
        closeCockpit()
        setLock(false)
        PrefsStore.resetOverlayState()
        PrefsStore.amoled = false
        PrefsStore.keepAwake = false
        PrefsStore.marqueeOn = !prof.noMsg
        normCross()

        crossOn = false
        if (lens != 0 && MediaProjectionService.active) cap(MediaProjectionService.ACTION_LENS, zoom = 0)
        lens = 0
        timerMode = 0
        recStart = 0L
        MarqueeQueue.clear()

        SystemControllers.setStepsEq(false)
        SystemControllers.setVoice(this, 0)
        SystemControllers.setMic3(this, false)

        if (prof.atmos) {
            val err = SystemControllers.setAtmos(true, this)
            if (err != null) {
                prof.atmos = false
                saveProf()
                ui.postDelayed({ toast(err) }, 600)
            }
        }
        if (!prof.atmos) SystemControllers.setAtmos(false)

        if (prof.noCalls && !callPermOk()) {
            prof.noCalls = false
            ui.postDelayed({ toast("Для сброса звонков выдайте разрешение «Телефон» в AURA") }, 600)
        }
        PrefsStore.callBlockActive = prof.noCalls

        applyFilter()
        applyCross()
        applyAwake()
        applyBrightness()
        updateHud()
        updateVisibility()
    }

    private fun normCross() {
        if (XCOL.none { it.equals(PrefsStore.crossColor, true) }) PrefsStore.crossColor = "#FFFFFF"
        if (PrefsStore.crossSize !in XSZ) PrefsStore.crossSize = 30
        if (PrefsStore.crossShape !in listOf("cross", "dot", "circle")) PrefsStore.crossShape = "cross"
    }

    private fun callPermOk(): Boolean =
        Build.VERSION.SDK_INT >= 28 &&
            checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED

    // ======================================================== вставки экрана
    @Suppress("DEPRECATION")
    private fun refreshInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            val c = runCatching { wm.currentWindowMetrics.windowInsets.displayCutout }.getOrNull()
            if (c != null) { insL = c.safeInsetLeft; insT = c.safeInsetTop; insR = c.safeInsetRight; insB = c.safeInsetBottom }
        }
    }

    // ======================================================== боковая вкладка (.gtab)
    private fun styleTab(v: View, right: Boolean, drag: Boolean = false) {
        val r = 12.dp().toFloat()
        v.background = GradientDrawable().apply {
            setColor(0xD914080C.toInt())
            setStroke(1.dp(), if (drag) ACC else PANEL_LINE)
            cornerRadii = when {
                drag -> floatArrayOf(r, r, r, r, r, r, r, r)
                right -> floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
                else -> floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addTab() {
        val v = FrameLayout(this)
        v.addView(View(this).apply {
            background = GradientDrawable().apply { setColor(ACC); cornerRadius = 2.dp().toFloat() }
        }, FrameLayout.LayoutParams(3.dp(), 20.dp()).apply { leftMargin = 6.dp(); topMargin = 30.dp() })
        val right = PrefsStore.gtabRight
        val b0 = bounds()
        tabLp = lp(tw(), th(), NF or WP.FLAG_LAYOUT_NO_LIMITS).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (right) b0.width() - tw() else 0
            y = PrefsStore.gtabY.takeIf { it >= 0 } ?: (b0.height() / 3)
        }
        styleTab(v, right)
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var mv = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = tabLp.x; sy = tabLp.y; mv = false }
                MotionEvent.ACTION_MOVE -> {
                    val mx = e.rawX - dx; val my = e.rawY - dy
                    if (!mv && (abs(mx) > 8.dp() || abs(my) > 8.dp())) {
                        mv = true
                        styleTab(v, tabLp.x + tw() / 2 > bounds().width() / 2, true)
                    }
                    if (mv) {
                        val b = bounds()
                        tabLp.x = (sx + mx).toInt().coerceIn(0, b.width() - tw())
                        tabLp.y = (sy + my).toInt().coerceIn(0, b.height() - th())
                        wm.updateViewLayout(v, tabLp)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!mv) { if (cockpit != null) closeCockpit() else openCockpit() }
                    else {
                        val b = bounds()
                        val r = tabLp.x + tw() / 2 > b.width() / 2
                        tabLp.x = if (r) b.width() - tw() else 0
                        styleTab(v, r)
                        wm.updateViewLayout(v, tabLp)
                        PrefsStore.gtabRight = r
                        PrefsStore.gtabY = tabLp.y
                    }
                }
                MotionEvent.ACTION_CANCEL -> styleTab(v, tabLp.x + tw() / 2 > bounds().width() / 2)
            }
            true
        }
        wm.addView(v, tabLp)
        tab = v
        updateTab()
    }

    // ======================================================== кокпит
    private fun closeCockpit() {
        cockpit?.let { runCatching { wm.removeViewImmediate(it) } }
        cockpit = null; cockLp = null
        syncs.clear(); panels.clear()
        applyTickerLayout()
        updateTab()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun openCockpit() {
        if (cockpit != null || !tabAllowed()) return
        warnBr = false
        val b = bounds()
        val (pcW, wnW, tlW) = dims(b.width() / resources.displayMetrics.density)

        val root = FrameLayout(this)
        fun pad() {
            root.setPadding(
                max(insL, 16.dp()),
                max(insT, 4.dp()) + 8.dp(),
                max(insR, 16.dp()),
                max(insB, 4.dp()) + 8.dp()
            )
        }
        pad()
        root.setOnClickListener { if (SystemClock.uptimeMillis() - openedAt > 500) closeCockpit() }
        root.setOnApplyWindowInsetsListener { _, ins ->
            if (Build.VERSION.SDK_INT >= 28) ins.displayCutout?.let {
                insL = it.safeInsetLeft; insT = it.safeInsetTop; insR = it.safeInsetRight; insB = it.safeInsetBottom
            }
            pad()
            applyTickerLayout()
            ins
        }

        // ------------------------------------------------ #plug (левая колонка плагинов)
        // Высота карточки: делим доступную высоту на 5, но не меньше 64dp. Если экран низкий — колонка прокручивается.
        val padV = (max(insT, 4.dp()) + 8.dp()) + (max(insB, 4.dp()) + 8.dp())
        val availPx = b.height() - padV - 12.dp()
        val cardH = max(64.dp(), (availPx - 4 * 4.dp()) / 5)

        fun pcard(
            ic: (Float, Int) -> Drawable, name: () -> String, sem: () -> Sem, on: () -> Boolean, first: Boolean, click: () -> Unit
        ): View {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(3.dp(), 4.dp(), 3.dp(), 4.dp())
            }
            card(box, 12)
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = false
            }
            val nm = TextView(this).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                setTextColor(TXT_PN)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(nm, 6, 9, 1, TypedValue.COMPLEX_UNIT_SP)
            val s = {
                nm.text = name()
                iv.setImageDrawable(ic(20f, if (on()) sem().c else TXT_XB))
            }
            syncs += s; s()
            val pw = mk(AuraIcons::power, 14f, { "" }, sem, on, false, 7, 9, iconSem = true, iconBox = 14, click = click)
            box.addView(iv, lpv(20.dp(), 20.dp()))
            box.addView(nm, lpv(MP, WC, top = 3))
            box.addView(pw, lpv(MP, 20.dp(), top = 4))
            box.layoutParams = lpv(MP, cardH, top = if (first) 0 else 4)
            return box
        }

        val plugList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(pcard(AuraIcons::eye, { if (PrefsStore.night == 2) "Shadow Lift" else "Night Vision" },
                { if (PrefsStore.night == 2) S_AMBER else S_NV }, { PrefsStore.night != 0 }, true) { cycleNight() })
            addView(pcard(AuraIcons::crosshair, { "Прицел" }, { S_ROSE }, { crossOn }, false) { toggleCross() })
            addView(pcard(AuraIcons::gauge, { "Счётчик" }, { S_CNT }, { PrefsStore.counter }, false) { toggleCounter() })
            addView(pcard(AuraIcons::lock, { "Touch Lock" }, { S_AMBER }, { lockOn }, false) { setLock(!lockOn) })
            addView(pcard(AuraIcons::thermometer, { "Тепловизор" }, { S_THERM }, { PrefsStore.therm }, false) { toggleTherm() })
        }

        val plug = panel().apply {
            setPadding(5.dp(), 6.dp(), 5.dp(), 6.dp())
            addView(scroller(plugList), lpv(MP, MP))
        }

        // ------------------------------------------------ .lw (левое крыло)
        fun modeRow(ic: (Float, Int) -> Drawable, lbl: String, sem: Sem, mode: PerfMode, first: Boolean) =
            mk(ic, 16f, { lbl }, { sem }, { prof.mode == mode }, true, 12, 11, iconSem = true) { setMode(mode) }
                .also { it.layoutParams = lpv(MP, 0, 1f, top = if (first) 0 else 6) }

        fun xrRow(ic: (Float, Int) -> Drawable, lbl: String, sem: Sem, on: () -> Boolean, click: () -> Unit) =
            mk(ic, 16f, { lbl }, { sem }, on, true, 12, 11, click = click)
                .also { it.layoutParams = lpv(MP, 0, 1f, top = 6) }

        val ind = card(TextView(this).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setPadding(6.dp(), 7.dp(), 6.dp(), 7.dp())
            setTextColor(Color.WHITE)
            textSize = 11f
        }, 12)
        val indS = { ind.text = indText() }
        syncs += indS; indS()

        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(modeRow(AuraIcons::leaf, "Эко", S_ECO, PerfMode.ECO, true))
            addView(modeRow(AuraIcons::sliders, "Баланс", S_BAL, PerfMode.BALANCE, false))
            addView(modeRow(AuraIcons::flame, "Турбо", S_RISE, PerfMode.RISE, false))
            addView(xrRow(AuraIcons::moon, "DND", S_VIOLET, { prof.dnd }) { toggleDnd() })
            addView(xrRow(AuraIcons::steps, "Шаги+", S_STEPS, { PrefsStore.steps }) { toggleSteps() })
        }
        val bright = VSlider(AuraIcons::sun, { prof.bright }) { p ->
            prof.bright = p; saveProf(); applyBrightness()
        }
        syncs += { bright.invalidate() }

        val lw = panel().apply {
            setPadding(8.dp(), 10.dp(), 8.dp(), 10.dp())
            addView(ind, lpv(MP, WC))
            addView(LinearLayout(this@OverlayService).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(modes, lpv(0, MP, 1f))
                addView(bright, lpv(44.dp(), MP, start = 6))
            }, lpv(MP, 0, 1f, top = 6))
        }

        // ------------------------------------------------ #tools (правая сетка 2×4)
        fun tile(
            ic: (Float, Int) -> Drawable, iconDp: Float, l: () -> String, sem: Sem, on: () -> Boolean, second: Boolean, click: () -> Unit
        ) = mk(ic, iconDp, l, { sem }, on, true, 12, 9, upper = true, iconBox = 26, click = click)
            .also { it.layoutParams = lpv(0, MP, 1f, start = if (second) 5 else 0) }

        val hdrLabels = arrayOf("Выкл", "HDR", "HDR+")
        fun row(a: View, c: View, first: Boolean) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(a); addView(c)
            layoutParams = lpv(MP, 0, 1f, top = if (first) 0 else 5)
        }

        val tools = panel().apply {
            setPadding(8.dp(), 10.dp(), 8.dp(), 10.dp())
            addView(row(
                tile({ d, c -> AuraIcons.atmos(d, c) }, 26f, { "Atmos" }, S_BLUE, { prof.atmos }, false) { toggleAtmos() },
                tile({ _, c -> AuraIcons.hdrBadge("HDR+", 15f, c) }, 15f, { hdrLabels[prof.hdr.coerceIn(0, 2)] }, S_AMBER, { prof.hdr != 0 }, true) { cycleHdr() },
                true))
            addView(row(
                tile(AuraIcons::noCalls, 24f, { if (prof.noCalls) "Блок" else "Звонки" }, S_ROSE, { prof.noCalls }, false) { toggleCalls() },
                tile(AuraIcons::screenshot, 24f, { "Снимок" }, S_DEF, { false }, true) { shot() },
                false))
            addView(row(
                tile(AuraIcons::record, 24f, { if (MediaProjectionService.recording) "$recFps FPS" else "Запись" }, S_ROSE,
                    { MediaProjectionService.recording }, false) { rec() },
                tile(AuraIcons::exit, 24f, { "Выход" }, S_DEF, { false }, true) { exitGame() },
                false))
            addView(row(
                tile(AuraIcons::amoled, 24f, { "AMOLED" }, S_AM, { PrefsStore.amoled }, false) { toggleAmoled() },
                tile(AuraIcons::bulb, 24f, { "Не спать" }, S_AMBER, { PrefsStore.keepAwake }, true) { toggleAwake() },
                false))
        }

        // ------------------------------------------------ .rw (правое крыло)
        val pingBox = card(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(6.dp(), 7.dp(), 6.dp(), 7.dp())
            isClickable = true
            setOnClickListener { pingOnce() }
        }, 12)
        val pingIc = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER }
        val pingTv = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            includeFontPadding = false
        }
        pingBox.addView(pingIc, lpv(16.dp(), 16.dp()))
        pingBox.addView(pingTv, lpv(WC, WC, start = 6))
        val pingS = {
            val col = pingColor()
            pingTv.text = pingTxt()
            pingIc.setImageDrawable(if (onWifi()) AuraIcons.wifi(16f, col) else AuraIcons.cell(16f, col))
        }
        syncs += pingS; pingS()

        val vol = VSlider(AuraIcons::speaker, { prof.sound }) { p ->
            prof.sound = p; saveProf()
            runCatching { SystemControllers.setMediaVolume(this, p) }
        }
        syncs += { vol.invalidate() }

        fun ntile(
            ic: (Float, Int) -> Drawable, l: () -> String, sem: Sem, on: () -> Boolean, click: () -> Unit
        ) = mk(ic, 16f, l, { sem }, on, true, 12, 10, lines = 1, iconBox = 16, click = click)
            .also { it.layoutParams = lpv(MP, 46.dp(), top = 5) }

        // Wi-Fi / BT / Данные: вес 1, но не ниже 36dp — иконка 22dp не сжимается
        fun qbtn(kind: String, sem: Sem, on: () -> Boolean, click: () -> Unit) =
            mk({ d, c -> AuraIcons.quick(kind, d, c, on()) }, 18f, { "" }, { sem }, on, true, 12, 9,
                offText = TXT_Q, iconBox = 22, click = click)
                .also {
                    it.minimumHeight = 36.dp()
                    it.layoutParams = lpv(MP, 0, 1f, top = 5)
                }

        // «Строка» / «Тишина» — компактно, 1 строка, фиксированная высота
        val bell = mk(AuraIcons::bell, 14f, { if (PrefsStore.marqueeOn) "Строка" else "Тишина" }, { S_NOTE },
            { PrefsStore.marqueeOn }, true, 12, 10, lines = 1, iconBox = 14) { toggleMarquee() }
            .also { it.layoutParams = lpv(MP, 38.dp()) }

        val rcol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bell)
            addView(qbtn("wifi", S_WIFI, { wifiOn() }) { closeCockpit(); SystemControllers.openInternetPanel(this@OverlayService) })
            addView(qbtn("bt", S_BLUE, { btOn() }) { if (!SystemControllers.toggleBluetooth(this@OverlayService)) closeCockpit() })
            addView(qbtn("data", S_WIFI, { dataOn() }) { closeCockpit(); SystemControllers.openInternetPanel(this@OverlayService) })
            addView(ntile(AuraIcons::voiceWave, { arrayOf("Голос", "Низкий", "Высокий", "Робот")[PrefsStore.voice.coerceIn(0, 3)] },
                S_VIOLET, { PrefsStore.voice > 0 }) { cycleVoice() })
            addView(ntile(AuraIcons::mic, { "Микро 3D" }, S_VIOLET, { PrefsStore.mic3 }) { toggleMic3() })
        }

        val rw = panel().apply {
            setPadding(8.dp(), 10.dp(), 8.dp(), 10.dp())
            addView(pingBox, lpv(MP, WC))
            addView(LinearLayout(this@OverlayService).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(vol, lpv(44.dp(), MP))
                addView(scroller(rcol), lpv(0, MP, 1f, start = 6))
            }, lpv(MP, 0, 1f, top = 6))
        }

        // ------------------------------------------------ .xcap (Лупа / Таймер)
        val xcap = panel().apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(8.dp(), 6.dp(), 8.dp(), 6.dp())
            addView(mk(AuraIcons::zoom, 16f, { "Лупа " + (if (lens == 0) 2 else lens) + "x" }, { S_ZOOM }, { lens != 0 },
                false, 12, 11, offText = TXT_XB, iconBox = 16) { toggleLens() }
                .also { it.layoutParams = lpv(WC, 34.dp()) })
            addView(mk(AuraIcons::timer, 16f, { TM_L[timerMode] }, { S_TIMER }, { timerMode != 0 },
                false, 12, 11, offText = TXT_XB, iconBox = 16) { cycleTimer() }
                .also { it.layoutParams = lpv(WC, 34.dp(), start = 6) })
        }

        // ------------------------------------------------ .xhp (панель прицела, видна при включённом прицеле)
        fun sep() = View(this).apply {
            setBackgroundColor(0x24FFFFFF)
            layoutParams = lpv(1.dp(), 16.dp()).apply { marginStart = 6.dp(); marginEnd = 6.dp() }
        }

        fun pick(kind: Int, arg: String, sel: () -> Boolean, act: () -> Unit): XPick {
            val x = XPick(kind, arg, sel, act)
            syncs += { x.invalidate() }
            x.layoutParams = lpv(if (kind == 1) 26.dp() else 26.dp(), 26.dp(), start = if (kind == 1) 0 else 4)
            return x
        }

        val xhp = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8.dp(), 5.dp(), 8.dp(), 5.dp())
            isClickable = true
            panels += this to 14
            paintPanel(this, 14)
            listOf("cross", "dot", "circle").forEach { s ->
                addView(pick(0, s, { PrefsStore.crossShape == s }) { PrefsStore.crossShape = s; applyCross() })
            }
            addView(sep())
            XCOL.forEach { c ->
                addView(pick(1, c, { PrefsStore.crossColor.equals(c, true) }) { PrefsStore.crossColor = c; applyCross() })
            }
            addView(sep())
            listOf("S" to 20, "M" to 30, "L" to 44).forEach { (t, v) ->
                addView(pick(2, t, { PrefsStore.crossSize == v }) { PrefsStore.crossSize = v; applyCross() })
            }
        }
        val xhw = FrameLayout(this).apply {
            addView(xhp, FrameLayout.LayoutParams(WC, WC, Gravity.CENTER_HORIZONTAL))
        }
        syncs += { xhw.visibility = if (crossOn) View.VISIBLE else View.GONE }
        xhw.visibility = if (crossOn) View.VISIBLE else View.GONE

        // ------------------------------------------------ сборка
        root.addView(plug, FrameLayout.LayoutParams(pcW.dp(), MP, Gravity.START))
        root.addView(lw, FrameLayout.LayoutParams(wnW.dp(), MP, Gravity.START).apply { marginStart = (pcW + 8).dp() })
        root.addView(tools, FrameLayout.LayoutParams(tlW.dp(), MP, Gravity.END))
        root.addView(rw, FrameLayout.LayoutParams(wnW.dp(), MP, Gravity.END).apply { marginEnd = (tlW + 8).dp() })
        root.addView(xcap, FrameLayout.LayoutParams(WC, WC, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        root.addView(xhw, FrameLayout.LayoutParams(MP, WC, Gravity.TOP).apply {
            marginStart = (pcW + wnW + 8).dp()
            marginEnd = (tlW + wnW + 8).dp()
            topMargin = 54.dp()
        })

        val l = lp(MP, MP, NF or FULL or (if (PrefsStore.keepAwake) WP.FLAG_KEEP_SCREEN_ON else 0))
        cockLp = l
        cockpit = root
        wm.addView(root, l)
        openedAt = SystemClock.uptimeMillis()
        applyTickerLayout()
        updateTab()
        syncAll()
    }

    private fun indText(): CharSequence {
        val sb = SpannableStringBuilder()
        fun b(s: String) {
            val st = sb.length
            sb.append(s)
            sb.setSpan(StyleSpan(Typeface.BOLD), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        b("${hz()}")
        sb.append(" Гц ")
        val st = sb.length
        sb.append("•")
        sb.setSpan(ForegroundColorSpan(MUTED), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append(" ")
        b("${temp()}°C")
        return sb
    }

    // ======================================================== состояние сети
    private fun onWifi(): Boolean = runCatching {
        val cm = getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(true)

    private fun wifiOn(): Boolean = runCatching {
        applicationContext.getSystemService(WifiManager::class.java).isWifiEnabled
    }.getOrDefault(false)

    private fun dataOn(): Boolean = runCatching {
        Settings.Global.getInt(contentResolver, "mobile_data", 1) == 1
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun btOn(): Boolean = runCatching {
        getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true
    }.getOrDefault(false)

    // ======================================================== действия: плагины
    /** Яркость экрана: профиль × режим (Эко 0,6) × Night Vision (1,45 / 1,22) × HDR. Реально меняет системную яркость. */
    private fun effBright(): Int {
        var f = 1.0
        if (prof.mode == PerfMode.ECO) f *= 0.6
        f *= when (PrefsStore.night) { 1 -> 1.45; 2 -> 1.22; else -> 1.0 }
        f *= when (prof.hdr) { 1 -> 1.06; 2 -> 1.12; else -> 1.0 }
        boosted = f != 1.0
        return Math.round(prof.bright * f).toInt().coerceIn(1, 100)
    }

    private fun applyBrightness() {
        if (!SystemControllers.setBrightness(this, effBright()) && !warnBr) {
            warnBr = true
            toast("Нужно разрешение «Изменение системных настроек»")
        }
    }

    private fun cycleNight() {
        val n = (PrefsStore.night + 1) % 3
        PrefsStore.night = n
        if (n != 0) PrefsStore.therm = false
        applyFilter()
        applyBrightness()
        toast(arrayOf("Night Vision выключен", "Night Vision включён", "Shadow Lift включён: тени осветлены без засвета")[n])
    }

    private fun toggleTherm() {
        val n = !PrefsStore.therm
        PrefsStore.therm = n
        if (n) PrefsStore.night = 0
        applyFilter()
        applyBrightness()
        toast(if (n) "Тепловизор включён • нагрев: ${tel().thermalLabel}" else "Тепловизор выключен")
    }

    private fun toggleCross() {
        crossOn = !crossOn
        applyCross()
    }

    private fun toggleCounter() {
        val n = !PrefsStore.counter
        PrefsStore.counter = n
        if (n) pingOnce()
        updateHud()
    }

    private fun toggleDnd() {
        val n = !prof.dnd
        if (SystemControllers.setDnd(this, n)) { prof.dnd = n; saveProf() }
        else { toast("Выдайте доступ «Не беспокоить»"); open(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) }
    }

    private fun setMode(m: PerfMode) {
        prof.mode = m
        saveProf()
        applyBrightness()
        Thread {
            val r = SystemControllers.applyPerfMode(this, m, pkg, prof)
            ui.post { applyBrightness(); toast(r.message); syncAll() }
        }.start()
    }

    private fun toggleSteps() {
        val n = !PrefsStore.steps
        if (SystemControllers.setStepsEq(n)) {
            PrefsStore.steps = n
            toast(if (n) "Шаги+ включён: срез ниже 150 Гц, усиление 2,5–5 кГц" else "Шаги+ выключен")
        } else toast("Эквалайзер недоступен на этом устройстве")
    }

    private fun toggleAtmos() {
        val n = !prof.atmos
        val err = SystemControllers.setAtmos(n, this)
        if (err == null) {
            prof.atmos = n; saveProf()
            toast(if (n) "Atmos включён" else "Atmos выключен")
        } else {
            prof.atmos = false; saveProf()
            toast(err)
        }
    }

    private fun cycleHdr() {
        prof.hdr = (prof.hdr + 1) % 3
        saveProf()
        applyFilter()
        applyBrightness()
        toast(
            arrayOf(
                "HDR выключен",
                "HDR: тёплые и холодные тона, глубже контраст",
                "HDR+: максимум — ярче экран, насыщенные тона, тёмные края"
            )[prof.hdr]
        )
    }

    private fun toggleCalls() {
        val n = !prof.noCalls
        if (n) {
            if (Build.VERSION.SDK_INT < 28) { toast("Сброс звонков работает на Android 9 и новее"); return }
            if (!callPermOk()) {
                toast("Нужно разрешение «Телефон» — включите его в настройках AURA")
                open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
                return
            }
        }
        prof.noCalls = n
        PrefsStore.callBlockActive = n
        saveProf()
        toast(if (n) "Звонки заблокированы" else "Звонки разрешены")
    }

    private fun listenerOk(): Boolean =
        runCatching { NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName) }.getOrDefault(false)

    private fun toggleMarquee() {
        val n = !PrefsStore.marqueeOn
        PrefsStore.marqueeOn = n
        prof.noMsg = !n
        saveProf()
        if (!n) { MarqueeQueue.clear(); tickerV?.let { it.stopNow(); it.visibility = View.GONE } }
        else tickerPump()
        if (n && !listenerOk()) {
            toast("Дайте AURA доступ к уведомлениям — тогда они побегут строкой")
            open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        } else toast(if (n) "Уведомления: бегущая строка" else "Уведомления: тишина")
    }

    /** Оверлей не может запросить runtime-разрешение сам — показываем понятный Toast и открываем настройки AURA. */
    private fun needMic(): Boolean {
        if (SystemControllers.hasMicPermission(this)) return false
        PrefsStore.voice = 0
        PrefsStore.mic3 = false
        toast("Нужно разрешение «Микрофон» — включите его в настройках AURA")
        open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
        return true
    }

    private fun cycleVoice() {
        if (needMic()) return
        ensureMicFg()
        val v = (PrefsStore.voice + 1) % 4
        if (SystemControllers.setVoice(this, v)) {
            PrefsStore.voice = v
            toast(
                if (v > 0) "Голос: " + arrayOf("", "низкий", "высокий", "робот")[v] + " (слышно в наушниках)"
                else "Голос: выкл"
            )
        } else {
            PrefsStore.voice = 0
            PrefsStore.mic3 = false
            toast(SystemControllers.micError.ifEmpty { "Микрофон недоступен" })
        }
    }

    private fun toggleMic3() {
        if (needMic()) return
        ensureMicFg()
        val n = !PrefsStore.mic3
        if (SystemControllers.setMic3(this, n)) {
            PrefsStore.mic3 = n
            toast(if (n) "Микро 3D: только ваш голос (слышно в наушниках)" else "Микро 3D выключен")
        } else {
            PrefsStore.voice = 0
            PrefsStore.mic3 = false
            toast(SystemControllers.micError.ifEmpty { "Микрофон недоступен" })
        }
    }

    private fun toggleAmoled() {
        val n = !PrefsStore.amoled
        PrefsStore.amoled = n
        repaintPanels()
        toast(if (n) "AMOLED Blackout включён" else "AMOLED Blackout выключен")
    }

    private fun toggleAwake() {
        val n = !PrefsStore.keepAwake
        PrefsStore.keepAwake = n
        applyAwake()
        toast(if (n) "Экран не погаснет" else "Экран гаснет как обычно")
    }

    /** Выход: закрыть кокпит, снять блокировку касаний, вернуться в AURA (или на рабочий стол) и остановить оверлей. */
    private fun exitGame() {
        closeCockpit()
        setLock(false)
        val ok = runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }.isSuccess
        if (!ok) {
            runCatching {
                startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        ui.postDelayed({ stopSelf() }, 300)
    }

    private fun open(a: String, withPkg: Boolean = false) {
        closeCockpit()
        runCatching {
            startActivity(Intent(a).apply {
                if (withPkg) data = Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    // ======================================================== фильтры, прицел, блокировка касаний
    /**
     * Единый сквозной слой FilterView (FLAG_NOT_TOUCHABLE: касания идут в игру) + реальное изменение
     * системной яркости (см. effBright()). Слой создаётся один раз и лежит под кокпитом.
     */
    private fun applyFilter() {
        val v = filter ?: return
        v.nv = PrefsStore.night
        v.th = PrefsStore.therm
        v.hdr = prof.hdr.coerceIn(0, 2)
        v.invalidate()
        updateVisibility()
    }

    private fun applyCross() {
        if (!crossOn) { rm(cross); cross = null; return }
        val s = PrefsStore.crossSize.dp()
        val v = cross ?: CrosshairView(this).also { cross = it }
        v.shape = PrefsStore.crossShape
        v.color = runCatching { Color.parseColor(PrefsStore.crossColor) }.getOrDefault(Color.WHITE)
        v.invalidate()
        val p = (v.layoutParams as? WP)
            ?: lp(s, s, NF or NT or WP.FLAG_LAYOUT_NO_LIMITS).apply { gravity = Gravity.CENTER }
        p.width = s; p.height = s
        if (v.parent != null) wm.updateViewLayout(v, p) else addOv(v, p)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setLock(on: Boolean) {
        lockOn = on
        if (!on) { rm(lockV); lockV = null; return }
        closeCockpit()
        val f = FrameLayout(this)
        f.setOnTouchListener { _, _ -> true }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        col.addView(TextView(this).apply {
            text = "Касания заблокированы"
            textSize = 12f
            setTextColor(MUTED)
            gravity = Gravity.CENTER
        }, lpv(WC, WC))
        col.addView(TextView(this).apply {
            text = "Разблокировать"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE); setPadding(16.dp(), 8.dp(), 16.dp(), 8.dp())
            setCompoundDrawablesWithIntrinsicBounds(AuraIcons.lock(14f, Color.WHITE), null, null, null)
            compoundDrawablePadding = 6.dp()
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(PANEL); cornerRadius = 14.dp().toFloat(); setStroke(1.dp(), PANEL_LINE)
            }
            setOnClickListener { setLock(false) }
        }, lpv(WC, WC, top = 6))
        f.addView(col, FrameLayout.LayoutParams(WC, WC, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 20.dp() })
        addOv(f, lp(MP, MP, NF or FULL))
        lockV = f
    }

    private fun applyAwake() {
        fun fl(p: WP) {
            p.flags = if (PrefsStore.keepAwake) p.flags or WP.FLAG_KEEP_SCREEN_ON else p.flags and WP.FLAG_KEEP_SCREEN_ON.inv()
        }
        tab?.let { fl(tabLp); runCatching { wm.updateViewLayout(it, tabLp) } }
        cockpit?.let { v -> cockLp?.let { fl(it); runCatching { wm.updateViewLayout(v, it) } } }
    }

    // ======================================================== захват экрана (MediaProjectionService)
    private fun cap(a: String, fps: Int = 0, zoom: Int = -1) {
        val i = Intent(this, MediaProjectionService::class.java).setAction(a)
        if (fps > 0) i.putExtra("fps", fps)
        if (zoom >= 0) i.putExtra("zoom", zoom)
        runCatching { ContextCompat.startForegroundService(this, i) }
    }

    /** Разрешение на захват экрана запрашивается прямо поверх игры (прозрачная Activity), действие выполнится сразу после «Разрешить». */
    private fun askCapture(pending: String, fps: Int = 60, zoom: Int = 2) {
        toast("Разрешите захват экрана — запрос появится поверх игры")
        val ok = runCatching { CapturePermissionActivity.launch(this, pending, fps, zoom) }.isSuccess
        if (!ok) toast("Не удалось открыть запрос захвата экрана")
    }

    private fun shot() {
        closeCockpit()
        if (!MediaProjectionService.active) {
            askCapture(CapturePermissionActivity.PENDING_SCREENSHOT)
            return
        }
        ui.postDelayed({ cap(MediaProjectionService.ACTION_SCREENSHOT) }, 350)
        ui.postDelayed({ flash() }, 800)
    }

    private fun flash() {
        if (!showOn()) return
        val v = View(this)
        v.setBackgroundColor(Color.WHITE)
        v.alpha = .85f
        addOv(v, lp(MP, MP, NF or NT or FULL))
        v.animate().alpha(0f).setDuration(400).withEndAction { rm(v) }.start()
    }

    private fun rec() {
        if (MediaProjectionService.recording) {
            cap(MediaProjectionService.ACTION_RECORD_STOP)
            toast("Запись остановлена")
            ui.postDelayed({ syncAll() }, 800)
            return
        }
        closeCockpit()
        if (!MediaProjectionService.active) {
            askCapture(CapturePermissionActivity.PENDING_RECORD, fps = recFps)
            return
        }
        ui.postDelayed({ cap(MediaProjectionService.ACTION_RECORD_START, fps = recFps) }, 350)
        toast("Запись экрана началась • $recFps FPS")
    }

    private fun toggleLens() {
        val z = when (lens) { 0 -> 2; 2 -> 3; else -> 0 }
        if (z > 0 && !MediaProjectionService.active) {
            lens = z
            lensDeadline = SystemClock.elapsedRealtime() + 20_000L
            closeCockpit()
            askCapture(CapturePermissionActivity.PENDING_LENS, zoom = z)
            return
        }
        cap(MediaProjectionService.ACTION_LENS, zoom = z)
        lens = z
        toast(if (z > 0) "Лупа ${z}x включена" else "Лупа выключена")
    }

    /** Если разрешение не выдали или проекция остановлена — сбрасываем состояние лупы. */
    private fun checkLensAlive() {
        if (lens != 0 && !MediaProjectionService.active && SystemClock.elapsedRealtime() > lensDeadline) lens = 0
    }

    private fun trackRec() {
        val r = MediaProjectionService.recording
        if (r && recStart == 0L) recStart = SystemClock.elapsedRealtime()
        if (!r) recStart = 0L
    }

    // ======================================================== таймер и HUD
    private fun cycleTimer() {
        timerMode = (timerMode + 1) % 5
        timerStart = SystemClock.elapsedRealtime()
        timerTotal = when (timerMode) { 1 -> 10_000L; 2 -> 30_000L; 3 -> 60_000L; else -> 0L }
        updateHud()
        toast(
            when (timerMode) {
                0 -> "Таймер выключен"
                4 -> "Секундомер запущен"
                else -> "Таймер: ${timerTotal / 1000} с"
            }
        )
    }

    private fun timerTick() {
        if (timerMode in 1..3 && SystemClock.elapsedRealtime() - timerStart >= timerTotal) {
            val s = timerTotal / 1000
            timerMode = 0
            toast("Таймер $s с: время вышло")
            syncAll()
        }
    }

    private fun mmss(ms: Long): String { val s = ms / 1000; return "%02d:%02d".format(s / 60, s % 60) }

    private fun timerText(): String {
        val el = SystemClock.elapsedRealtime() - timerStart
        if (timerMode == 4) return mmss(el)
        val left = max(0L, timerTotal - el)
        return mmss(ceil(left / 1000.0).toLong() * 1000L)
    }

    private fun pill(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(9.dp(), 4.dp(), 9.dp(), 4.dp())
        background = GradientDrawable().apply {
            setColor(0x8C000000.toInt()); cornerRadius = 20.dp().toFloat(); setStroke(1.dp(), 0x1FFFFFFF)
        }
    }

    private fun pillText(bold: Boolean = false, color: Int = Color.WHITE) = TextView(this).apply {
        textSize = 11f
        includeFontPadding = false
        setTextColor(color)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun buildHud() {
        val cnt = pill()
        val cntT = pillText()
        cnt.addView(cntT)

        val rec = pill()
        val dot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFDC2626.toInt()) }
        }
        val recT = pillText(bold = true)
        val recF = pillText(color = MUTED)
        rec.addView(dot, lpv(7.dp(), 7.dp()))
        rec.addView(recT, lpv(WC, WC, start = 6))
        rec.addView(recF, lpv(WC, WC, start = 6))

        val tmr = pill()
        val tmrI = ImageView(this).apply { setImageDrawable(AuraIcons.timer(12f, 0xFFF472B6.toInt())) }
        val tmrT = pillText(bold = true)
        tmr.addView(tmrI, lpv(12.dp(), 12.dp()))
        tmr.addView(tmrT, lpv(WC, WC, start = 6))

        val h = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(cnt)
            addView(rec, lpv(WC, WC, start = 6))
            addView(tmr, lpv(WC, WC, start = 6))
        }
        hud = h; hudCnt = cntT; hudRec = rec; hudRecDot = dot; hudRecT = recT; hudRecF = recF; hudTmr = tmr; hudTmrT = tmrT
        addOv(h, lp(WC, WC, NF or NT or WP.FLAG_LAYOUT_NO_LIMITS).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = max(insT, 4.dp()) + 26.dp()
        })
    }

    private fun updateHud() {
        val recOn = MediaProjectionService.recording
        val cntOn = PrefsStore.counter
        val tmrOn = timerMode != 0
        if (!cntOn && !recOn && !tmrOn) {
            rm(hud); hud = null
            return
        }
        if (hud == null) buildHud()
        hudCnt?.parent?.let { (it as View).visibility = if (cntOn) View.VISIBLE else View.GONE }
        hudCnt?.text = "${hz()} Гц • ${pingTxt()} • ${temp()}°C"
        hudRec?.visibility = if (recOn) View.VISIBLE else View.GONE
        if (recOn) {
            val el = if (recStart > 0L) SystemClock.elapsedRealtime() - recStart else 0L
            hudRecT?.text = mmss(el)
            hudRecF?.text = "$recFps FPS"
            hudRecDot?.alpha = if (tk % 2 == 0) 1f else .2f
        }
        hudTmr?.visibility = if (tmrOn) View.VISIBLE else View.GONE
        if (tmrOn) hudTmrT?.text = timerText()
    }

    // ======================================================== прицел (.cross)
    private class CrosshairView(c: Context) : View(c) {
        var shape = "cross"
        var color = Color.WHITE
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = c.resources.displayMetrics.density

        override fun onDraw(cv: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val half = min(width, height) / 2f
            val line = 1.5f * d
            val dotR = max(4f * d, width * .16f) / 2f
            val outline = 0x99000000.toInt()

            fun fillDot() {
                p.style = Paint.Style.FILL
                p.color = outline
                cv.drawCircle(cx, cy, dotR + d, p)
                p.color = color
                cv.drawCircle(cx, cy, dotR, p)
            }

            when (shape) {
                "dot" -> fillDot()
                "circle" -> {
                    val r = half - d
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = line + 2f * d
                    p.color = outline
                    cv.drawCircle(cx, cy, r, p)
                    p.strokeWidth = line
                    p.color = color
                    cv.drawCircle(cx, cy, r, p)
                    fillDot()
                }
                else -> {
                    val a = half - d
                    p.style = Paint.Style.STROKE
                    p.strokeCap = Paint.Cap.BUTT
                    p.strokeWidth = line + 2f * d
                    p.color = outline
                    cv.drawLine(cx - a, cy, cx + a, cy, p)
                    cv.drawLine(cx, cy - a, cx, cy + a, p)
                    p.strokeWidth = line
                    p.color = color
                    cv.drawLine(cx - a, cy, cx + a, cy, p)
                    cv.drawLine(cx, cy - a, cx, cy + a, p)
                }
            }
        }
    }
}
