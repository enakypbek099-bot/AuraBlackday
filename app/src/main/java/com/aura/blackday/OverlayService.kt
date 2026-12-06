package com.aura.blackday

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as WP
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs

class OverlayService : Service() {

    private val GLASS = 0xCC0C0C12.toInt()
    private val ACC = 0xFFE11D48.toInt()
    private val GRN = 0xFF22C55E.toInt()
    private val AMB = 0xFFF59E0B.toInt()
    private val SKY = 0xFF38BDF8.toInt()
    private val GRY = 0xFF9CA3AF.toInt()
    private val OFF = 0xFFA1A1AA.toInt()
    private val NF = WP.FLAG_NOT_FOCUSABLE
    private val NT = WP.FLAG_NOT_TOUCHABLE
    private val FULL = WP.FLAG_LAYOUT_IN_SCREEN or WP.FLAG_LAYOUT_NO_LIMITS
    private val MP = ViewGroup.LayoutParams.MATCH_PARENT
    private val WC = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var wm: WindowManager
    private lateinit var tabLp: WP
    private val ui = Handler(Looper.getMainLooper())

    private var pkg = ""
    private var prof = GameProfile()

    private var tab: FrameLayout? = null
    private var cockpit: FrameLayout? = null
    private var cockLp: WP? = null
    private var cross: CrosshairView? = null
    private var filter: View? = null
    private var lockV: View? = null
    private var hud: LinearLayout? = null
    private var hudA: TextView? = null
    private var hudB: TextView? = null
    private var crossPanel: View? = null

    private var night = 0
    private var therm = false
    private var counter = false
    private var lockOn = false
    private var crossOn = false
    private var steps = false
    private var silent = false
    private var amoled = false
    private var keepAwake = false
    private var lens = 0
    private var timerMode = 0
    private var timerStart = 0L
    private var timerTotal = 0L
    private var ping = -2
    private var tk = 0
    private var warnBr = false

    private var portrait = false
    private var monitoring = false
    private var inGame = false
    private var lastFg: String? = null
    private var lastQ = 0L

    private val syncs = mutableListOf<() -> Unit>()
    private val panels = mutableListOf<View>()

    private val tick = object : Runnable {
        override fun run() {
            if (tk++ % 5 == 0 && (counter || cockpit != null)) pingOnce()
            updateHud()
            if (cockpit != null) syncAll()
            ui.postDelayed(this, 1000)
        }
    }

    private val watch = object : Runnable {
        override fun run() {
            pollForeground()
            ui.postDelayed(this, 1500)
        }
    }

    // ================= helpers
    private fun Int.dp() = (this * resources.displayMetrics.density).toInt()
    private fun tw() = 16.dp()
    private fun th() = 76.dp()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun saveProf() { if (pkg.isNotEmpty()) PrefsStore.saveProfile(pkg, prof) }
    private fun syncAll() = syncs.toList().forEach { it() }
    private fun temp() = SystemControllers.getBatteryInfo(this).second.toInt()
    private fun hz() = runCatching {
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).refreshRate.toInt()
    }.getOrDefault(60)

    private fun pingTxt() = when { ping == -2 -> "…"; ping < 0 -> "нет сети"; else -> "$ping мс" }
    private fun pingColor() = when {
        ping < 0 -> if (ping == -2) GRY else ACC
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

    private fun bg(fill: Int, r: Int, stroke: Int = 0x33FFFFFF, w: Int = 1) = GradientDrawable().apply {
        setColor(fill); cornerRadius = r.dp().toFloat(); setStroke(w.dp(), stroke)
    }

    private fun paintPanel(v: View) { v.background = bg(if (amoled) 0xFF000000.toInt() else GLASS, 16) }

    private fun pill() = TextView(this).apply {
        textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
        setPadding(12.dp(), 5.dp(), 12.dp(), 5.dp()); background = bg(GLASS, 14)
    }

    private class CutBg(fill: Int, private val cut: Float) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
        private val path = Path()

        override fun onBoundsChange(b: Rect) {
            path.reset()
            path.moveTo(b.left + cut, b.top.toFloat())
            path.lineTo(b.right.toFloat(), b.top.toFloat())
            path.lineTo(b.right.toFloat(), b.bottom - cut)
            path.lineTo(b.right - cut, b.bottom.toFloat())
            path.lineTo(b.left.toFloat(), b.bottom.toFloat())
            path.lineTo(b.left.toFloat(), b.top + cut)
            path.close()
        }

        override fun draw(c: Canvas) { c.drawPath(path, p) }
        override fun setAlpha(a: Int) { p.alpha = a }
        override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private fun btn(
        vertical: Boolean,
        iconDp: Float,
        icon: ((Float, Int) -> Drawable)?,
        lbl: () -> String,
        acc: Int,
        on: () -> Boolean,
        click: () -> Unit,
        cut: Boolean = false,
        sp: Int = 9
    ): LinearLayout {
        val box = LinearLayout(this)
        val iv = if (icon != null) ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER } else null
        val t = TextView(this).apply {
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setSingleLine()
            includeFontPadding = false
            gravity = if (vertical || icon == null) Gravity.CENTER else Gravity.CENTER_VERTICAL or Gravity.START
        }
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(t, 7, sp, 1, TypedValue.COMPLEX_UNIT_SP)
        if (vertical) {
            box.orientation = LinearLayout.VERTICAL
            box.gravity = Gravity.CENTER
            box.setPadding(1.dp(), 2.dp(), 1.dp(), 2.dp())
            iv?.let { box.addView(it, LinearLayout.LayoutParams(MP, 22.dp())) }
            box.addView(t, LinearLayout.LayoutParams(MP, WC).apply { topMargin = if (iv != null) 2.dp() else 0 })
        } else {
            box.orientation = LinearLayout.HORIZONTAL
            box.gravity = Gravity.CENTER_VERTICAL
            box.setPadding(6.dp(), 0, 6.dp(), 0)
            iv?.let { box.addView(it, LinearLayout.LayoutParams(18.dp(), 18.dp())) }
            box.addView(t, LinearLayout.LayoutParams(0, WC, 1f).apply { marginStart = if (iv != null) 4.dp() else 0 })
        }
        val paint = {
            val o = on()
            val col = if (o) Color.WHITE else OFF
            t.text = lbl().uppercase()
            t.setTextColor(col)
            if (iv != null && icon != null) iv.setImageDrawable(icon(iconDp, col))
            box.background =
                if (cut) CutBg(if (o) 0x2EFFFFFF else 0x0FFFFFFF, 6.dp().toFloat())
                else bg(if (o) (acc and 0xFFFFFF) or 0x55000000 else 0x1AFFFFFF, 10, if (o) acc else 0x22FFFFFF)
        }
        syncs += paint; paint()
        box.setOnClickListener { click(); syncAll() }
        return box
    }

    private fun info(lbl: () -> String, color: () -> Int): TextView {
        val t = TextView(this).apply {
            textSize = 10.5f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(0, 2.dp(), 0, 4.dp())
        }
        val s = { t.text = lbl(); t.setTextColor(color()) }
        syncs += s; s()
        return t
    }

    private fun swatch(hex: String): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(24.dp(), 24.dp()).apply { setMargins(4.dp(), 4.dp(), 4.dp(), 4.dp()) }
        val c = Color.parseColor(hex)
        val p = {
            val sel = PrefsStore.crossColor.equals(hex, true)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(c)
                setStroke(if (sel) 3.dp() else 1.dp(), if (sel) Color.WHITE else 0x66FFFFFF)
            }
        }
        syncs += p; p()
        setOnClickListener { PrefsStore.crossColor = hex; applyCross(); syncAll() }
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

    // ================= foreground watch
    private fun usageOk(): Boolean {
        val ao = getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        else @Suppress("DEPRECATION")
        ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun tabAllowed() = !portrait && (!monitoring || inGame)

    private fun updateTab() {
        tab?.visibility = if (cockpit == null && tabAllowed()) View.VISIBLE else View.GONE
    }

    private fun gate() {
        if (!tabAllowed() && cockpit != null) closeCockpit()
        updateTab()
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

    // ================= lifecycle
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        i?.getStringExtra("pkg")?.takeIf { it.isNotEmpty() }?.let {
            pkg = it
            prof = PrefsStore.getProfile(it)
            resetWatch()
            if (::wm.isInitialized) gate()
        }
        return START_STICKY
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
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, nt, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, nt)

        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        wm = getSystemService(WindowManager::class.java)
        addTab()
        ui.postDelayed(tick, 1000)
        ui.postDelayed(watch, 1500)
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (!::wm.isInitialized) return
        portrait = c.orientation == Configuration.ORIENTATION_PORTRAIT
        closeCockpit()
        tab?.let {
            val b = bounds()
            tabLp.x = if (PrefsStore.gtabRight) b.width() - tw() else 0
            tabLp.y = tabLp.y.coerceIn(0, maxOf(0, b.height() - th()))
            wm.updateViewLayout(it, tabLp)
        }
        updateTab()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        if (::wm.isInitialized) listOfNotNull(tab, cockpit, cross, filter, lockV, hud)
            .forEach { runCatching { wm.removeViewImmediate(it) } }
        SystemControllers.setStepsEq(false)
        super.onDestroy()
    }

    // ================= gtab
    private fun styleTab(v: View, right: Boolean) {
        val r = 8.dp().toFloat()
        v.background = GradientDrawable().apply {
            setColor(GLASS); setStroke(1.dp(), 0x33FFFFFF)
            cornerRadii = if (right) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            else floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addTab() {
        val v = FrameLayout(this)
        v.addView(View(this).apply { background = bg(ACC, 2, 0, 0) },
            FrameLayout.LayoutParams(3.dp(), 40.dp(), Gravity.CENTER))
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
                    if (abs(mx) > 8.dp() || abs(my) > 8.dp()) mv = true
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
            }
            true
        }
        wm.addView(v, tabLp)
        tab = v
        updateTab()
    }

    // ================= cockpit
    private fun closeCockpit() {
        cockpit?.let { runCatching { wm.removeViewImmediate(it) } }
        cockpit = null; cockLp = null; crossPanel = null
        syncs.clear(); panels.clear()
        updateTab()
    }

    private fun openCockpit() {
        if (cockpit != null || !tabAllowed()) return
        warnBr = false
        val root = FrameLayout(this).apply {
            setBackgroundColor(0x66000000)
            setPadding(10.dp(), 8.dp(), 10.dp(), 8.dp())
            setOnClickListener { closeCockpit() }
            setOnApplyWindowInsetsListener { v, ins ->
                var l = 0; var r = 0
                if (Build.VERSION.SDK_INT >= 28) ins.displayCutout?.let { l = it.safeInsetLeft; r = it.safeInsetRight }
                v.setPadding(l + 10.dp(), 8.dp(), r + 10.dp(), 8.dp())
                ins
            }
        }

        fun col(pad: Int = 6): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad.dp(), pad.dp(), pad.dp(), pad.dp())
            isClickable = true
            panels += this; paintPanel(this)
        }

        fun lbtn(ic: (Float, Int) -> Drawable, l: () -> String, a: Int, on: () -> Boolean, c: () -> Unit) =
            btn(true, 18f, ic, l, a, on, c).also {
                it.layoutParams = LinearLayout.LayoutParams(64.dp(), 44.dp()).apply { setMargins(0, 3.dp(), 0, 3.dp()) }
            }

        fun wbtn(h: Int, ic: (Float, Int) -> Drawable, l: () -> String, a: Int, on: () -> Boolean, c: () -> Unit) =
            btn(false, 16f, ic, l, a, on, c).also {
                it.layoutParams = LinearLayout.LayoutParams(70.dp(), h.dp()).apply { setMargins(0, 2.dp(), 0, 2.dp()) }
            }

        // ---- колонка 1 (76dp)
        val c1 = col().apply {
            addView(lbtn(AuraIcons::eye, { when (night) { 1 -> "Ночь+"; 2 -> "Shadow"; else -> "Ночь" } }, GRN, { night != 0 }) {
                night = (night + 1) % 3; if (night != 0) therm = false; applyFilter()
            })
            addView(lbtn(AuraIcons::crosshair, { "Прицел" }, ACC, { crossOn }) { toggleCrossPanel() })
            addView(lbtn(AuraIcons::gauge, { "Счётчик" }, SKY, { counter }) { counter = !counter; if (counter) pingOnce(); updateHud() })
            addView(lbtn(AuraIcons::lock, { "Lock" }, AMB, { lockOn }) { setLock(!lockOn) })
            addView(lbtn(AuraIcons::thermometer, { "Тепловиз" }, 0xFFFF5500.toInt(), { therm }) {
                therm = !therm; if (therm) night = 0; applyFilter()
            })
        }

        // ---- левое крыло (122dp, слайдер 34dp)
        val bright = VSeg(prof.bright) { p ->
            prof.bright = p; saveProf()
            if (!SystemControllers.setBrightness(this, p) && !warnBr) {
                warnBr = true; toast("Нужно разрешение «Изменение системных настроек»")
            }
        }
        val c2 = col().apply {
            addView(info({ "${hz()} Гц • ${temp()}°C" }, { AMB }), LinearLayout.LayoutParams(MP, WC))
            addView(LinearLayout(this@OverlayService).apply {
                addView(LinearLayout(this@OverlayService).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(wbtn(36, AuraIcons::leaf, { "Эко" }, GRN, { prof.mode == PerfMode.ECO }) { prof.mode = PerfMode.ECO; saveProf() })
                    addView(wbtn(36, AuraIcons::sliders, { "Баланс" }, SKY, { prof.mode == PerfMode.BALANCE }) { prof.mode = PerfMode.BALANCE; saveProf() })
                    addView(wbtn(36, AuraIcons::flame, { "Турбо" }, ACC, { prof.mode == PerfMode.RISE }) { prof.mode = PerfMode.RISE; saveProf() })
                    addView(wbtn(36, AuraIcons::moon, { "DND" }, 0xFF6366F1.toInt(), { prof.dnd }) { toggleDnd() })
                    addView(wbtn(36, AuraIcons::steps, { "Шаги+" }, AMB, { steps }) {
                        val n = !steps
                        if (SystemControllers.setStepsEq(n)) steps = n else toast("Эквалайзер недоступен")
                    })
                })
                addView(bright, LinearLayout.LayoutParams(34.dp(), 200.dp()).apply { marginStart = 6.dp() })
            })
        }

        // ---- правое крыло (122dp, слайдер 34dp)
        val vol = VSeg(if (silent) 0 else prof.sound) { p ->
            prof.sound = p; silent = false; saveProf()
            runCatching { SystemControllers.setMediaVolume(this, p) }
        }
        val c3 = col().apply {
            addView(info({ "Ping ${pingTxt()}" }, { pingColor() }), LinearLayout.LayoutParams(MP, WC))
            addView(LinearLayout(this@OverlayService).apply {
                addView(vol, LinearLayout.LayoutParams(34.dp(), 200.dp()).apply { marginEnd = 6.dp() })
                addView(LinearLayout(this@OverlayService).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(wbtn(46, AuraIcons::bell, { "Тишина" }, ACC, { silent }) {
                        silent = !silent
                        val v = if (silent) 0 else prof.sound
                        runCatching { SystemControllers.setMediaVolume(this@OverlayService, v) }
                        vol.pct = v; vol.invalidate()
                    })
                    addView(wbtn(46, AuraIcons::wifi, { "Wi-Fi" }, SKY, { false }) { closeCockpit(); SystemControllers.openInternetPanel(this@OverlayService) })
                    addView(wbtn(46, AuraIcons::bt, { "BT" }, SKY, { false }) { if (!SystemControllers.toggleBluetooth(this@OverlayService)) closeCockpit() })
                    addView(wbtn(46, AuraIcons::data, { "Данные" }, SKY, { false }) { closeCockpit(); SystemControllers.openInternetPanel(this@OverlayService) })
                })
            })
        }

        // ---- правая сетка #tools (104dp)
        fun tile(
            ic: (Float, Int) -> Drawable, iconDp: Float, l: () -> String, on: () -> Boolean, c: () -> Unit
        ) = btn(true, iconDp, ic, l, ACC, on, c, cut = true).also {
            it.layoutParams = LinearLayout.LayoutParams(0, MP, 1f).apply { setMargins(2.dp(), 2.dp(), 2.dp(), 2.dp()) }
        }

        val hdrLabels = arrayOf("Выкл", "HDR", "HDR+")
        val c4 = col(4).apply {
            listOf(
                listOf(
                    tile({ d, c -> AuraIcons.atmos(d, c) }, 24f, { "Atmos" }, { prof.atmos }) { prof.atmos = !prof.atmos; saveProf() },
                    tile({ _, c -> AuraIcons.hdrBadge("HDR+", 13f, c) }, 13f, { hdrLabels[prof.hdr.coerceIn(0, 2)] }, { prof.hdr != 0 }) {
                        prof.hdr = (prof.hdr + 1) % 3; saveProf()
                    }
                ),
                listOf(
                    tile(AuraIcons::noCalls, 22f, { "Звонки" }, { prof.noCalls }) { prof.noCalls = !prof.noCalls; saveProf() },
                    tile(AuraIcons::screenshot, 22f, { "Снимок" }, { false }) { shot() }
                ),
                listOf(
                    tile(AuraIcons::record, 22f, { "Запись" }, { MediaProjectionService.recording }) { rec() },
                    tile(AuraIcons::exit, 22f, { "Выход" }, { false }) { closeCockpit() }
                ),
                listOf(
                    tile(AuraIcons::amoled, 22f, { "AMOLED" }, { amoled }) { amoled = !amoled; panels.forEach { paintPanel(it) } },
                    tile(AuraIcons::bulb, 22f, { "Не спать" }, { keepAwake }) { keepAwake = !keepAwake; applyAwake() }
                )
            ).forEach { r ->
                addView(LinearLayout(this@OverlayService).apply { r.forEach { addView(it) } }, LinearLayout.LayoutParams(MP, 48.dp()))
            }
        }

        // ---- нижняя капсула
        val capsule = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4.dp(), 2.dp(), 4.dp(), 2.dp())
            isClickable = true
            panels += this; paintPanel(this)
            addView(
                btn(false, 16f, AuraIcons::zoom, { if (lens == 0) "Лупа" else "Лупа ${lens}x" }, SKY, { lens != 0 }, { toggleLens() }, sp = 10),
                LinearLayout.LayoutParams(92.dp(), 32.dp()).apply { setMargins(2.dp(), 2.dp(), 2.dp(), 2.dp()) }
            )
            addView(
                btn(false, 16f, AuraIcons::timer, { timerLabel() }, AMB, { timerMode != 0 }, { cycleTimer() }, sp = 10),
                LinearLayout.LayoutParams(108.dp(), 32.dp()).apply { setMargins(2.dp(), 2.dp(), 2.dp(), 2.dp()) }
            )
        }

        // ---- мини-панель прицела
        val cp = col().apply {
            visibility = View.GONE
            addView(
                btn(false, 0f, null, { if (crossOn) "Прицел: ВКЛ" else "Прицел: ВЫКЛ" }, ACC, { crossOn }, {
                    crossOn = !crossOn; applyCross()
                }, sp = 10),
                LinearLayout.LayoutParams(186.dp(), 30.dp()).apply { setMargins(3.dp(), 3.dp(), 3.dp(), 3.dp()) }
            )
            addView(LinearLayout(this@OverlayService).apply {
                listOf("cross" to "Крест", "dot" to "Точка", "circle" to "Круг").forEach { (s, l) ->
                    addView(
                        btn(false, 0f, null, { l }, ACC, { PrefsStore.crossShape == s }, {
                            PrefsStore.crossShape = s; applyCross()
                        }, sp = 10),
                        LinearLayout.LayoutParams(58.dp(), 34.dp()).apply { setMargins(3.dp(), 3.dp(), 3.dp(), 3.dp()) }
                    )
                }
            })
            addView(LinearLayout(this@OverlayService).apply {
                gravity = Gravity.CENTER
                listOf("#FF0000", "#00FF00", "#00E5FF", "#FFFFFF", "#FFEB3B", "#FF00FF").forEach { addView(swatch(it)) }
            })
            addView(LinearLayout(this@OverlayService).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    btn(false, 0f, null, { "−" }, ACC, { false }, {
                        PrefsStore.crossSize = (PrefsStore.crossSize - 8).coerceAtLeast(16); applyCross()
                    }, sp = 10),
                    LinearLayout.LayoutParams(40.dp(), 32.dp()).apply { setMargins(3.dp(), 3.dp(), 3.dp(), 3.dp()) }
                )
                addView(info({ "${PrefsStore.crossSize}" }, { Color.WHITE }), LinearLayout.LayoutParams(60.dp(), WC))
                addView(
                    btn(false, 0f, null, { "+" }, ACC, { false }, {
                        PrefsStore.crossSize = (PrefsStore.crossSize + 8).coerceAtMost(160); applyCross()
                    }, sp = 10),
                    LinearLayout.LayoutParams(40.dp(), 32.dp()).apply { setMargins(3.dp(), 3.dp(), 3.dp(), 3.dp()) }
                )
            })
        }
        crossPanel = cp

        root.addView(c1, FrameLayout.LayoutParams(76.dp(), WC, Gravity.START or Gravity.CENTER_VERTICAL))
        root.addView(c2, FrameLayout.LayoutParams(122.dp(), WC, Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = 80.dp() })
        root.addView(c4, FrameLayout.LayoutParams(104.dp(), WC, Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(c3, FrameLayout.LayoutParams(122.dp(), WC, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = 108.dp() })
        root.addView(capsule, FrameLayout.LayoutParams(WC, WC, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        root.addView(cp, FrameLayout.LayoutParams(WC, WC, Gravity.CENTER))

        val l = lp(MP, MP, NF or FULL or (if (keepAwake) WP.FLAG_KEEP_SCREEN_ON else 0))
        cockLp = l; cockpit = root
        wm.addView(root, l)
        updateTab()
        syncAll()
    }

    // ================= действия
    private fun toggleCrossPanel() {
        val p = crossPanel ?: return
        if (!crossOn) { crossOn = true; applyCross(); p.visibility = View.VISIBLE }
        else p.visibility = if (p.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun toggleDnd() {
        val n = !prof.dnd
        if (SystemControllers.setDnd(this, n)) { prof.dnd = n; saveProf() }
        else { toast("Выдайте доступ «Не беспокоить»"); open(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) }
    }

    private fun applyFilter() {
        val c = when { therm -> 0x40FF5500; night == 1 -> 0x4D00FF55; night == 2 -> 0x30FFD59E; else -> 0 }
        if (c == 0) { filter?.let { runCatching { wm.removeViewImmediate(it) } }; filter = null; return }
        val v = filter ?: View(this).also { filter = it; wm.addView(it, lp(MP, MP, NF or NT or FULL)) }
        v.setBackgroundColor(c)
    }

    private fun applyCross() {
        if (!crossOn) { cross?.let { runCatching { wm.removeViewImmediate(it) } }; cross = null; return }
        val s = PrefsStore.crossSize.dp()
        val v = cross ?: CrosshairView(this).also { cross = it }
        v.shape = PrefsStore.crossShape
        v.color = runCatching { Color.parseColor(PrefsStore.crossColor) }.getOrDefault(Color.RED)
        v.invalidate()
        val p = (v.layoutParams as? WP)
            ?: lp(s, s, NF or NT or WP.FLAG_LAYOUT_NO_LIMITS).apply { gravity = Gravity.CENTER }
        p.width = s; p.height = s
        if (v.parent != null) wm.updateViewLayout(v, p) else wm.addView(v, p)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setLock(on: Boolean) {
        lockOn = on
        if (!on) { lockV?.let { runCatching { wm.removeViewImmediate(it) } }; lockV = null; return }
        closeCockpit()
        val f = FrameLayout(this)
        f.setOnTouchListener { _, _ -> true }
        f.addView(TextView(this).apply {
            text = "Разблокировать"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE); setPadding(16.dp(), 8.dp(), 16.dp(), 8.dp())
            setCompoundDrawablesWithIntrinsicBounds(AuraIcons.lock(14f, Color.WHITE), null, null, null)
            compoundDrawablePadding = 6.dp()
            gravity = Gravity.CENTER_VERTICAL
            background = bg(GLASS, 14)
            setOnClickListener { setLock(false) }
        }, FrameLayout.LayoutParams(WC, WC, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 20.dp() })
        wm.addView(f, lp(MP, MP, NF or FULL))
        lockV = f
    }

    private fun applyAwake() {
        fun fl(p: WP) { p.flags = if (keepAwake) p.flags or WP.FLAG_KEEP_SCREEN_ON else p.flags and WP.FLAG_KEEP_SCREEN_ON.inv() }
        tab?.let { fl(tabLp); wm.updateViewLayout(it, tabLp) }
        cockpit?.let { v -> cockLp?.let { fl(it); wm.updateViewLayout(v, it) } }
    }

    private fun capOk(): Boolean {
        if (!MediaProjectionService.active) toast("Нет разрешения на захват экрана — откройте AURA и разрешите его")
        return MediaProjectionService.active
    }

    private fun cap(a: String, fps: Int = 0, zoom: Int = -1) {
        val i = Intent(this, MediaProjectionService::class.java).setAction(a)
        if (fps > 0) i.putExtra("fps", fps)
        if (zoom >= 0) i.putExtra("zoom", zoom)
        ContextCompat.startForegroundService(this, i)
    }

    private fun shot() {
        if (!capOk()) return
        closeCockpit()
        ui.postDelayed({ cap(MediaProjectionService.ACTION_SCREENSHOT) }, 350)
    }

    private fun rec() {
        if (!capOk()) return
        if (MediaProjectionService.recording) {
            cap(MediaProjectionService.ACTION_RECORD_STOP)
            ui.postDelayed({ syncAll() }, 800)
        } else {
            closeCockpit()
            ui.postDelayed({ cap(MediaProjectionService.ACTION_RECORD_START, fps = 60) }, 350)
        }
    }

    private fun toggleLens() {
        if (!capOk()) return
        val z = when (lens) { 0 -> 2; 2 -> 3; else -> 0 }
        cap(MediaProjectionService.ACTION_LENS, zoom = z)
        lens = z
    }

    private fun timerLabel() = when (timerMode) {
        0 -> "Таймер"; 1 -> "10 с"; 2 -> "30 с"; 3 -> "60 с"; else -> "Секундомер"
    }

    private fun cycleTimer() {
        timerMode = (timerMode + 1) % 5
        timerStart = SystemClock.elapsedRealtime()
        timerTotal = when (timerMode) { 1 -> 10_000L; 2 -> 30_000L; 3 -> 60_000L; else -> 0L }
        updateHud()
    }

    private fun mmss(ms: Long): String { val s = ms / 1000; return "%02d:%02d".format(s / 60, s % 60) }

    private fun timerText(): String {
        val el = SystemClock.elapsedRealtime() - timerStart
        if (timerMode == 4) return mmss(el)
        val left = timerTotal - el
        if (left <= 0) {
            timerMode = 0
            toast("Время вышло")
            ui.post { updateHud(); syncAll() }
            return "00:00"
        }
        return mmss(left)
    }

    private fun updateHud() {
        if (!counter && timerMode == 0) {
            hud?.let { runCatching { wm.removeViewImmediate(it) } }
            hud = null
            return
        }
        if (hud == null) {
            val a = pill(); val b = pill()
            hudA = a; hudB = b
            val h = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                addView(a)
                addView(b, LinearLayout.LayoutParams(WC, WC).apply { marginStart = 6.dp() })
            }
            wm.addView(h, lp(WC, WC, NF or NT or WP.FLAG_LAYOUT_NO_LIMITS).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 6.dp()
            })
            hud = h
        }
        hudA?.apply {
            visibility = if (counter) View.VISIBLE else View.GONE
            text = "${pingTxt()} • ${temp()}°C"
        }
        hudB?.apply {
            visibility = if (timerMode != 0) View.VISIBLE else View.GONE
            if (timerMode != 0) text = timerText()
        }
    }

    // ================= views
    private class CrosshairView(c: Context) : View(c) {
        var shape = "cross"
        var color = Color.RED
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            val r = minOf(width, height) / 2f - 2f
            p.color = color
            p.strokeWidth = maxOf(2f, r / 12f)
            when (shape) {
                "dot" -> { p.style = Paint.Style.FILL; cv.drawCircle(cx, cy, r / 3f, p) }
                "circle" -> {
                    p.style = Paint.Style.STROKE; cv.drawCircle(cx, cy, r, p)
                    p.style = Paint.Style.FILL; cv.drawCircle(cx, cy, p.strokeWidth, p)
                }
                else -> { cv.drawLine(cx - r, cy, cx + r, cy, p); cv.drawLine(cx, cy - r, cx, cy + r, p) }
            }
        }
    }

    private inner class VSeg(var pct: Int, val onChange: (Int) -> Unit) : View(this@OverlayService) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        override fun onDraw(cv: Canvas) {
            val n = 12
            val g = 3.dp().toFloat()
            val sg = (height - g * (n - 1)) / n
            val lit = (pct * n + 50) / 100
            for (i in 0 until n) {
                val b = height - i * (sg + g)
                p.color = if (i < lit) Color.WHITE else 0x33FFFFFF
                r.set(0f, b - sg, width.toFloat(), b)
                cv.drawRoundRect(r, 4.dp().toFloat(), 4.dp().toFloat(), p)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                parent?.requestDisallowInterceptTouchEvent(true)
                val seg = Math.round((1f - (e.y / height).coerceIn(0f, 1f)) * 12)
                pct = seg * 100 / 12
                onChange(pct)
                invalidate()
            }
            return true
        }
    }
}
