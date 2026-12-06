package com.aura.blackday

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.WindowManager.LayoutParams as WP
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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

    private fun tog(w: Int, h: Int, lbl: () -> String, acc: Int, on: () -> Boolean, click: () -> Unit): TextView {
        val t = TextView(this).apply {
            gravity = Gravity.CENTER; textSize = 10.5f; typeface = Typeface.DEFAULT_BOLD; maxLines = 2
            setPadding(3.dp(), 0, 3.dp(), 0)
            layoutParams = LinearLayout.LayoutParams(w, h).apply { setMargins(3.dp(), 3.dp(), 3.dp(), 3.dp()) }
        }
        val paint = {
            val o = on()
            t.text = lbl()
            t.setTextColor(if (o) Color.WHITE else 0xFFD1D5DB.toInt())
            t.background = bg(if (o) (acc and 0xFFFFFF) or 0x55000000 else 0x1AFFFFFF, 12, if (o) acc else 0x22FFFFFF)
        }
        syncs += paint; paint()
        t.setOnClickListener { click(); syncAll() }
        return t
    }

    private fun info(lbl: () -> String, color: () -> Int): TextView {
        val t = TextView(this).apply {
            textSize = 11f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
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

    // ================= lifecycle
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        i?.getStringExtra("pkg")?.takeIf { it.isNotEmpty() }?.let { pkg = it; prof = PrefsStore.getProfile(it) }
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
        wm = getSystemService(WindowManager::class.java)
        addTab()
        ui.postDelayed(tick, 1000)
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (!::wm.isInitialized) return
        closeCockpit()
        tab?.let {
            val b = bounds()
            tabLp.x = if (PrefsStore.gtabRight) b.width() - tw() else 0
            tabLp.y = tabLp.y.coerceIn(0, b.height() - th())
            wm.updateViewLayout(it, tabLp)
        }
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
    }

    // ================= cockpit
    private fun closeCockpit() {
        cockpit?.let { runCatching { wm.removeViewImmediate(it) } }
        cockpit = null; cockLp = null; crossPanel = null
        syncs.clear(); panels.clear()
        tab?.visibility = View.VISIBLE
    }

    private fun openCockpit() {
        if (cockpit != null) return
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

        fun col(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(6.dp(), 6.dp(), 6.dp(), 6.dp())
            isClickable = true
            panels += this; paintPanel(this)
        }
        fun b1(l: () -> String, a: Int, on: () -> Boolean, c: () -> Unit) = tog(70.dp(), 44.dp(), l, a, on, c)
        fun b2(l: () -> String, a: Int, on: () -> Boolean, c: () -> Unit) = tog(66.dp(), 34.dp(), l, a, on, c)
        fun b3(l: () -> String, a: Int, on: () -> Boolean, c: () -> Unit) = tog(66.dp(), 44.dp(), l, a, on, c)
        fun b4(l: () -> String, a: Int, on: () -> Boolean, c: () -> Unit) = tog(56.dp(), 44.dp(), l, a, on, c)

        // ---- колонка 1
        val c1 = col().apply {
            addView(b1({ when (night) { 1 -> "🌙 Night: ВКЛ"; 2 -> "🌗 Shadow Lift"; else -> "🌙 Night Vision" } }, GRN, { night != 0 }) {
                night = (night + 1) % 3; if (night != 0) therm = false; applyFilter()
            })
            addView(b1({ "➕ Прицел" }, ACC, { crossOn }) { toggleCrossPanel() })
            addView(b1({ "📊 Счётчик" }, SKY, { counter }) { counter = !counter; if (counter) pingOnce(); updateHud() })
            addView(b1({ "🔒 Touch Lock" }, AMB, { lockOn }) { setLock(!lockOn) })
            addView(b1({ "🌡 Тепловизор" }, 0xFFFF5500.toInt(), { therm }) {
                therm = !therm; if (therm) night = 0; applyFilter()
            })
        }

        // ---- колонка 2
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
                    addView(b2({ "🍃 Эко" }, GRN, { prof.mode == PerfMode.ECO }) { prof.mode = PerfMode.ECO; saveProf() })
                    addView(b2({ "⚖ Баланс" }, SKY, { prof.mode == PerfMode.BALANCE }) { prof.mode = PerfMode.BALANCE; saveProf() })
                    addView(b2({ "🚀 Турбо" }, ACC, { prof.mode == PerfMode.RISE }) { prof.mode = PerfMode.RISE; saveProf() })
                    addView(b2({ "🔕 DND" }, 0xFF6366F1.toInt(), { prof.dnd }) { toggleDnd() })
                    addView(b2({ "👣 Шаги+" }, AMB, { steps }) {
                        val n = !steps
                        if (SystemControllers.setStepsEq(n)) steps = n else toast("Эквалайзер недоступен")
                    })
                })
                addView(bright, LinearLayout.LayoutParams(28.dp(), 200.dp()).apply { marginStart = 6.dp() })
            })
        }

        // ---- колонка 3
        val vol = VSeg(if (silent) 0 else prof.sound) { p ->
            prof.sound = p; silent = false; saveProf()
            runCatching { SystemControllers.setMediaVolume(this, p) }
        }
        val c3 = col().apply {
            addView(info({ "Ping ${pingTxt()}" }, { pingColor() }), LinearLayout.LayoutParams(MP, WC))
            addView(LinearLayout(this@OverlayService).apply {
                addView(vol, LinearLayout.LayoutParams(28.dp(), 200.dp()).apply { marginEnd = 6.dp() })
                addView(LinearLayout(this@OverlayService).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(b3({ "🔇 Тишина" }, ACC, { silent }) {
                        silent = !silent
                        val v = if (silent) 0 else prof.sound
                        runCatching { SystemControllers.setMediaVolume(this@OverlayService, v) }
                        vol.pct = v; vol.invalidate()
                    })
                    addView(b3({ "📶 Wi-Fi" }, SKY, { false }) { closeCockpit(); SystemControllers.openInternetPanel(this@OverlayService) })
                    addView(b3({ "🔵 BT" }, SKY, { false }) { if (!SystemControllers.toggleBluetooth(this@OverlayService)) closeCockpit() })
                    addView(b3({ "📡 Данные" }, SKY, { false }) { closeCockpit(); SystemControllers.openInternetPanel(this@OverlayService) })
                })
            })
        }

        // ---- колонка 4
        val c4 = col().apply {
            listOf(
                listOf(
                    b4({ "🔊 ATMOS" }, ACC, { prof.atmos }) { prof.atmos = !prof.atmos; saveProf() },
                    b4({ "✨ HDR+" }, AMB, { prof.hdr != 0 }) { prof.hdr = if (prof.hdr != 0) 0 else 1; saveProf() }
                ),
                listOf(
                    b4({ "📵 Звонки" }, ACC, { prof.noCalls }) { prof.noCalls = !prof.noCalls; saveProf() },
                    b4({ "📸 Снимок" }, SKY, { false }) { shot() }
                ),
                listOf(
                    b4({ if (MediaProjectionService.recording) "⏹ Стоп" else "⏺ Запись" }, ACC, { MediaProjectionService.recording }) { rec() },
                    b4({ "🚪 Выход" }, ACC, { false }) { closeCockpit() }
                ),
                listOf(
                    b4({ "⚫ AMOLED" }, 0xFFA855F7.toInt(), { amoled }) { amoled = !amoled; panels.forEach { paintPanel(it) } },
                    b4({ "☀ Не спать" }, AMB, { keepAwake }) { keepAwake = !keepAwake; applyAwake() }
                )
            ).forEach { r ->
                addView(LinearLayout(this@OverlayService).apply { r.forEach { addView(it) } })
            }
        }

        // ---- нижняя капсула
        val capsule = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(6.dp(), 3.dp(), 6.dp(), 3.dp())
            isClickable = true
            panels += this; paintPanel(this)
            addView(tog(84.dp(), 36.dp(), { if (lens == 0) "🔍 Лупа" else "🔍 Лупа ${lens}x" }, SKY, { lens != 0 }) { toggleLens() })
            addView(tog(104.dp(), 36.dp(), { timerLabel() }, AMB, { timerMode != 0 }) { cycleTimer() })
        }

        // ---- мини-панель прицела
        val cp = col().apply {
            visibility = View.GONE
            addView(tog(186.dp(), 30.dp(), { if (crossOn) "Прицел: ВКЛ" else "Прицел: ВЫКЛ" }, ACC, { crossOn }) {
                crossOn = !crossOn; applyCross()
            })
            addView(LinearLayout(this@OverlayService).apply {
                listOf("cross" to "✛ Крест", "dot" to "● Точка", "circle" to "◯ Круг").forEach { (s, l) ->
                    addView(tog(58.dp(), 34.dp(), { l }, ACC, { PrefsStore.crossShape == s }) {
                        PrefsStore.crossShape = s; applyCross()
                    })
                }
            })
            addView(LinearLayout(this@OverlayService).apply {
                gravity = Gravity.CENTER
                listOf("#FF0000", "#00FF00", "#00E5FF", "#FFFFFF", "#FFEB3B", "#FF00FF").forEach { addView(swatch(it)) }
            })
            addView(LinearLayout(this@OverlayService).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(tog(40.dp(), 32.dp(), { "−" }, ACC, { false }) {
                    PrefsStore.crossSize = (PrefsStore.crossSize - 8).coerceAtLeast(16); applyCross()
                })
                addView(info({ "${PrefsStore.crossSize}" }, { Color.WHITE }), LinearLayout.LayoutParams(60.dp(), WC))
                addView(tog(40.dp(), 32.dp(), { "+" }, ACC, { false }) {
                    PrefsStore.crossSize = (PrefsStore.crossSize + 8).coerceAtMost(160); applyCross()
                })
            })
        }
        crossPanel = cp

        root.addView(c1, FrameLayout.LayoutParams(WC, WC, Gravity.START or Gravity.CENTER_VERTICAL))
        root.addView(c2, FrameLayout.LayoutParams(WC, WC, Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = 96.dp() })
        root.addView(c4, FrameLayout.LayoutParams(WC, WC, Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(c3, FrameLayout.LayoutParams(WC, WC, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = 144.dp() })
        root.addView(capsule, FrameLayout.LayoutParams(WC, WC, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        root.addView(cp, FrameLayout.LayoutParams(WC, WC, Gravity.CENTER))

        val l = lp(MP, MP, NF or FULL or (if (keepAwake) WP.FLAG_KEEP_SCREEN_ON else 0))
        cockLp = l; cockpit = root
        wm.addView(root, l)
        tab?.visibility = View.GONE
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
            text = "🔓 Разблокировать"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE); setPadding(16.dp(), 8.dp(), 16.dp(), 8.dp())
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
        0 -> "⏱ Таймер"; 1 -> "⏱ 10 с"; 2 -> "⏱ 30 с"; 3 -> "⏱ 60 с"; else -> "⏱ Секундомер"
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
        if (timerMode == 4) return "⏱ " + mmss(el)
        val left = timerTotal - el
        if (left <= 0) {
            timerMode = 0
            toast("⏱ Время вышло")
            ui.post { updateHud(); syncAll() }
            return "⏱ 00:00"
        }
        return "⏱ " + mmss(left)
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
