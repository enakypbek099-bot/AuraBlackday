package com.aura.blackday

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RED = 0xFFE11D48.toInt()
private val AMBER = 0xFFF59E0B.toInt()
private val SKY = 0xFF38BDF8.toInt()
private val GREEN = 0xFF22C55E.toInt()
private val GRAY = 0xFF9CA3AF.toInt()
private val PANEL = 0xFF111114.toInt()
private val CARD = 0xFF0B0B0E.toInt()
private val LINE = 0xFF1E1E24.toInt()
private val MUTED = 0xFF8A8A94.toInt()
private val TEXT = 0xFFF4F4F6.toInt()
private val DOT_OFF = 0xFF3A3A44.toInt()
private const val MP = ViewGroup.LayoutParams.MATCH_PARENT
private const val WC = ViewGroup.LayoutParams.WRAP_CONTENT

class MainActivity : AppCompatActivity() {

    private class AppRow(val pkg: String, val label: String, val ri: ResolveInfo)

    private val ui = Handler(Looper.getMainLooper())
    private val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val gameAdapter = GameAdapter()
    private val iconColors = HashMap<String, Int>()
    private val iconCache = HashMap<String, Drawable>()
    private val pingChips = mutableListOf<TextView>()

    private lateinit var root: FrameLayout
    private lateinit var pager: ViewPager2
    private lateinit var dots: LinearLayout
    private lateinit var emptyCard: View
    private lateinit var clock: TextView
    private lateinit var battery: TextView

    private lateinit var panel: ScrollView
    private lateinit var scrim: View
    private val cfgViews = mutableListOf<TextView>()
    private var pendingGame: String? = null
    private val uiPrefs by lazy { getSharedPreferences("aura_ui", MODE_PRIVATE) }
    private lateinit var pTitle: TextView
    private lateinit var pDnd: SwitchCompat
    private lateinit var pBright: SeekBar
    private lateinit var pBrightV: TextView
    private lateinit var pSound: SeekBar
    private lateinit var pSoundV: TextView
    private val pSeg = mutableListOf<TextView>()
    private var pPkg = ""
    private var pProf = GameProfile()
    private var binding = false

    private var items = listOf<GameItem>()
    private var pos = 0
    private var lastPing = -2
    private var tick = 0

    private val notifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val game = pendingGame
            pendingGame = null
            val data = r.data
            if (r.resultCode == RESULT_OK && data != null) {
                uiPrefs.edit().putBoolean("capture", true).apply()
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, MediaProjectionService::class.java)
                        .setAction(MediaProjectionService.ACTION_INIT)
                        .putExtra("resultCode", r.resultCode)
                        .putExtra("data", data)
                )
                toast("Захват экрана разрешён")
            } else {
                uiPrefs.edit().putBoolean("capture", false).apply()
                toast("Захват экрана не разрешён")
            }
            game?.let { startGame(it) }
        }

    private val backCb = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { closePanel() }
    }

    private val ticker = object : Runnable {
        override fun run() {
            clock.text = fmt.format(Date())
            if (tick % 20 == 0) updateBattery()
            if (tick % 8 == 0) pingOnce()
            tick++
            ui.postDelayed(this, 1000)
        }
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    // ====================================================== lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PrefsStore.init(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)

        onBackPressedDispatcher.addCallback(this, backCb)
        buildUi()
        refresh(null)
    }

    override fun onResume() {
        super.onResume()
        tick = 0
        ui.post(ticker)
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars(window)
    }

    private fun hideBars(w: Window) {
        WindowInsetsControllerCompat(w, w.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // ====================================================== helpers
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun bg(fill: Int, r: Int = 0, stroke: Int = 0, sc: Int = 0) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = r.dp.toFloat()
        if (stroke > 0) setStroke(stroke.dp, sc)
    }

    private fun tv(t: String, sp: Float, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = t
            textSize = sp
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun chip(t: String, fill: Int = 0x26FFFFFF, stroke: Int = 0x22FFFFFF) =
        tv(t, 12f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(12.dp, 7.dp, 12.dp, 7.dp)
            background = bg(fill, 20, 1, stroke)
        }

    private fun btn(t: String, fill: Int = RED, sp: Float = 15f, onClick: () -> Unit) =
        tv(t, sp, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(18.dp, 12.dp, 18.dp, 12.dp)
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg(fill, 14), bg(Color.BLACK, 14))
            setOnClickListener { onClick() }
        }

    private fun lpTop(t: Int) = LinearLayout.LayoutParams(MP, WC).apply { topMargin = t.dp }
    private fun mlp(start: Int) = LinearLayout.LayoutParams(WC, WC).apply { marginStart = start.dp }

    private fun alpha(c: Int, a: Int) = (a shl 24) or (c and 0xFFFFFF)

    private fun dialog(content: View, wDp: Int): AlertDialog {
        content.background = bg(PANEL, 20, 1, 0x22FFFFFF)
        val d = AlertDialog.Builder(this).setView(content).create()
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.setOnShowListener {
            d.window?.let { w ->
                hideBars(w)
                w.setLayout(wDp.dp.coerceAtMost((resources.displayMetrics.widthPixels * 0.9f).toInt()), WC)
            }
        }
        return d
    }

    private fun dominant(d: Drawable): Int {
        val b = d.toBitmap(24, 24)
        val hsv = FloatArray(3)
        var r = 0f; var g = 0f; var bl = 0f; var w = 0f
        for (x in 0 until 24) for (y in 0 until 24) {
            val px = b.getPixel(x, y)
            if (Color.alpha(px) < 128) continue
            Color.colorToHSV(px, hsv)
            val wt = hsv[1] * hsv[2] + 0.02f
            r += Color.red(px) * wt; g += Color.green(px) * wt; bl += Color.blue(px) * wt; w += wt
        }
        if (w <= 0f) return RED
        Color.colorToHSV(Color.rgb((r / w).toInt(), (g / w).toInt(), (bl / w).toInt()), hsv)
        hsv[1] = hsv[1].coerceAtLeast(0.55f)
        hsv[2] = hsv[2].coerceIn(0.55f, 0.9f)
        return Color.HSVToColor(hsv)
    }

    // ====================================================== UI
    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        pager = ViewPager2(this).apply {
            orientation = ViewPager2.ORIENTATION_VERTICAL
            adapter = gameAdapter
            offscreenPageLimit = 1
            (getChildAt(0) as? RecyclerView)?.overScrollMode = View.OVER_SCROLL_NEVER
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    pos = position
                    updateDots()
                    if (::panel.isInitialized && panel.visibility == View.VISIBLE)
                        items.getOrNull(position)?.let { openPanel(it.pkg) }
                }
            })
        }
        root.addView(pager, FrameLayout.LayoutParams(MP, MP))

        dots = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        root.addView(dots, FrameLayout.LayoutParams(WC, WC, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = 18.dp })

        emptyCard = buildEmpty()
        root.addView(emptyCard, FrameLayout.LayoutParams(WC, WC, Gravity.CENTER))

        root.addView(buildTopBar(), FrameLayout.LayoutParams(MP, 52.dp, Gravity.TOP))

        scrim = View(this).apply {
            visibility = View.GONE
            setOnClickListener { closePanel() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(MP, MP))

        panel = buildPanel().apply { visibility = View.GONE }
        root.addView(
            panel,
            FrameLayout.LayoutParams(
                270.dp.coerceAtMost((resources.displayMetrics.widthPixels * 0.5f).toInt()),
                WC,
                Gravity.END or Gravity.BOTTOM
            ).apply { topMargin = 46.dp; marginEnd = 30.dp; bottomMargin = 10.dp }
        )

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
            val c = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(c.left, c.top, c.right, c.bottom)
            ins
        }
        setContentView(root)
    }

    private fun qbtn(t: String, a: () -> Unit) = chip(t).apply { setOnClickListener { a() } }

    private fun buildTopBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(18.dp, 0, 18.dp, 0)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xDD000000.toInt(), 0))

        val logo = SpannableString("AURA BLACKDAY").apply {
            setSpan(ForegroundColorSpan(RED), 5, 13, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        addView(tv("", 15f, Color.WHITE, true).apply { text = logo; letterSpacing = 0.14f })
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        addView(qbtn("Wi-Fi") { SystemControllers.openInternetPanel(this@MainActivity) })
        addView(qbtn("BT") { if (SystemControllers.toggleBluetooth(this@MainActivity)) toast("Bluetooth переключён") }, mlp(6))
        addView(qbtn("Данные") { SystemControllers.openInternetPanel(this@MainActivity) }, mlp(6))

        clock = tv("--:--", 20f, Color.WHITE, true)
        addView(clock, mlp(18))
        battery = chip("…")
        addView(battery, mlp(12))
    }

    private fun buildEmpty(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(40.dp, 28.dp, 40.dp, 28.dp)
        background = bg(PANEL, 24, 1, 0x22FFFFFF)
        addView(tv("🎮", 40f))
        addView(tv("Пока нет игр", 20f, Color.WHITE, true), lpTop(6).apply { width = WC })
        addView(tv("Добавьте игру, чтобы настроить профиль и запустить", 13f, GRAY), lpTop(4).apply { width = WC })
        addView(btn("+ Добавить игру") { showAddGame() }, lpTop(18).apply { width = WC })
    }

    // ====================================================== data
    private fun loadItem(pkg: String): GameItem? = try {
        val ai = packageManager.getApplicationInfo(pkg, 0)
        val game = ai.category == ApplicationInfo.CATEGORY_GAME
        GameItem(pkg, packageManager.getApplicationLabel(ai).toString(), if (game) "ИГРА" else "ПРИЛОЖЕНИЕ", 0, "—")
    } catch (e: Exception) { null }

    private fun refresh(select: String?) {
        items = PrefsStore.getGames().mapNotNull { loadItem(it) }
        gameAdapter.notifyDataSetChanged()
        val empty = items.isEmpty()
        emptyCard.visibility = if (empty) View.VISIBLE else View.GONE
        pager.visibility = if (empty) View.GONE else View.VISIBLE
        dots.visibility = pager.visibility
        if (empty) hidePanel()
        val idx = select?.let { s -> items.indexOfFirst { it.pkg == s } } ?: -1
        val target = (if (idx >= 0) idx else pos).coerceIn(0, maxOf(0, items.size - 1))
        pos = target
        updateDots()
        pager.post { pager.setCurrentItem(target, idx >= 0) }
    }

    private fun updateDots() {
        if (dots.childCount != items.size) {
            dots.removeAllViews()
            repeat(items.size) {
                dots.addView(View(this), LinearLayout.LayoutParams(3.dp, 16.dp).apply { topMargin = 4.dp; bottomMargin = 4.dp })
            }
        }
        for (i in 0 until dots.childCount) {
            val d = dots.getChildAt(i)
            val a = i == pos
            d.background = bg(if (a) RED else DOT_OFF, 2)
            d.layoutParams = (d.layoutParams as LinearLayout.LayoutParams).apply { height = (if (a) 34 else 16).dp }
        }
    }

    private fun updateBattery() {
        val (p, t) = SystemControllers.getBatteryInfo(this)
        battery.text = "🔋 $p% • ${t.toInt()}°C"
    }

    private fun pingOnce() {
        Thread {
            val ms = try {
                val t = System.nanoTime()
                Socket().use { it.connect(InetSocketAddress("1.1.1.1", 443), 1500) }
                ((System.nanoTime() - t) / 1_000_000).toInt()
            } catch (e: Exception) { -1 }
            runOnUiThread { lastPing = ms; pingChips.forEach { stylePing(it) } }
        }.start()
    }

    private fun stylePing(t: TextView) {
        val (txt, c) = when {
            lastPing == -2 -> "Пинг …" to GRAY
            lastPing < 0 -> "Нет сети" to RED
            lastPing < 60 -> "$lastPing мс" to GREEN
            lastPing < 120 -> "$lastPing мс" to AMBER
            else -> "$lastPing мс" to RED
        }
        t.text = "● $txt"
        t.setTextColor(c)
    }

    private fun paintAtmos(t: TextView, on: Boolean) {
        t.background = bg(CARD, 20, 1, if (on) 0x99FFFFFF.toInt() else LINE)
        t.setTextColor(if (on) Color.WHITE else 0xFF71717A.toInt())
    }

    private fun modeLabel(m: PerfMode) = when (m) {
        PerfMode.ECO -> "Эко"
        PerfMode.BALANCE -> "Баланс"
        PerfMode.RISE -> "Турбо"
    }

    // ====================================================== game slides
    private fun ll(w: Int, h: Int, wt: Float = 0f) = LinearLayout.LayoutParams(w, h, wt)

    private fun pill(t: String, sp: Float, color: Int, bold: Boolean, ph: Int, pv: Int) =
        tv(t, sp, color, bold).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(ph.dp, pv.dp, ph.dp, pv.dp)
            background = bg(CARD, 20, 1, LINE)
        }

    private fun cfgBg(active: Boolean): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg(CARD, 14, 1, if (active) RED else LINE), bg(Color.BLACK, 14))

    private fun paintCfgAll() {
        val open = ::panel.isInitialized && panel.visibility == View.VISIBLE
        cfgViews.forEach { it.background = cfgBg(open) }
    }

    private fun grad(o: GradientDrawable.Orientation, cols: IntArray, offs: FloatArray) =
        GradientDrawable(o, cols).apply { if (Build.VERSION.SDK_INT >= 29) setColors(cols, offs) }

    private fun slideScrim(): Drawable = LayerDrawable(
        arrayOf(
            grad(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF000000.toInt(), 0xE0000000.toInt(), 0x66000000, 0x00000000, 0x00000000),
                floatArrayOf(0f, 0.24f, 0.5f, 0.78f, 1f)
            ),
            grad(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xFF000000.toInt(), 0xB3000000.toInt(), 0x00000000, 0x00000000),
                floatArrayOf(0f, 0.24f, 0.55f, 1f)
            )
        )
    )

    private fun slideBg(c: Int): Drawable {
        val w = resources.displayMetrics.widthPixels.toFloat()
        fun radial(cx: Float, cy: Float, r: Float, col: Int) = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = r
            setGradientCenter(cx, cy)
            setColors(intArrayOf(col, alpha(col, 0)))
        }
        val dark = 0xFF000000.toInt() or ((Color.red(c) / 9) shl 16) or ((Color.green(c) / 9) shl 8) or (Color.blue(c) / 9)
        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(dark, 0xFF050507.toInt()))
        return LayerDrawable(arrayOf(base, radial(0.7f, 0.18f, w * 0.55f, alpha(c, 0x8C)), radial(0.88f, 0.6f, w * 0.4f, alpha(c, 0x44))))
    }

    private inner class H(val v: FrameLayout) : RecyclerView.ViewHolder(v) {
        val bgV = View(v.context)
        val icon = ImageView(v.context)
        val tagV = pill("", 12f, TEXT, false, 8, 4)
        val name = tv("", 28f, TEXT, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            letterSpacing = -0.02f
            setLineSpacing(0f, 1.05f)
        }
        val hoursV = tv("", 14f, TEXT, true).apply { maxLines = 1 }
        val lastV = tv("", 14f, TEXT, true).apply { maxLines = 1 }
        val prof = pill("", 12f, TEXT, true, 10, 5)
        val atmos = pill("DOLBY ATMOS", 11f, 0xFF71717A.toInt(), true, 10, 5).apply { letterSpacing = 0.08f }
        val ping = pill("", 12f, GRAY, true, 10, 5)
        val btnPlay = tv("▶  Играть", 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.02f
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg(RED, 14), bg(Color.BLACK, 14))
            setOnClickListener { items.getOrNull(bindingAdapterPosition)?.let { launchGame(it.pkg) } }
        }
        val cfg = tv("⚙", 20f, TEXT).apply {
            gravity = Gravity.CENTER
            background = cfgBg(false)
            setOnClickListener {
                items.getOrNull(bindingAdapterPosition)?.let { g ->
                    if (panel.visibility == View.VISIBLE && pPkg == g.pkg) closePanel() else openPanel(g.pkg)
                }
            }
        }

        private fun stat(value: TextView, label: String) = LinearLayout(v.context).apply {
            orientation = LinearLayout.VERTICAL
            addView(value)
            addView(tv(label, 11f, MUTED).apply { maxLines = 1 })
        }

        init {
            v.layoutParams = RecyclerView.LayoutParams(MP, MP)
            v.addView(bgV, FrameLayout.LayoutParams(MP, MP))
            v.addView(View(v.context).apply { background = slideScrim() }, FrameLayout.LayoutParams(MP, MP))

            icon.scaleType = ImageView.ScaleType.FIT_CENTER
            icon.background = bg(CARD, 20)
            icon.clipToOutline = true
            icon.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 20.dp.toFloat())
                }
            }

            val lcol = LinearLayout(v.context).apply {
                orientation = LinearLayout.VERTICAL
                addView(icon, ll(96.dp, 96.dp))
                addView(tagV, ll(WC, WC).apply { topMargin = 8.dp })
            }
            val stats = LinearLayout(v.context).apply {
                addView(stat(hoursV, "Наиграно"))
                addView(stat(lastV, "Последний запуск"), mlp(24))
            }
            val info = LinearLayout(v.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = 96.dp
                addView(name, ll(MP, WC))
                addView(stats, lpTop(8))
            }
            val row2 = LinearLayout(v.context).apply {
                addView(lcol, ll(WC, WC))
                addView(info, ll(0, WC, 1f).apply { marginStart = 16.dp })
            }

            val chips = LinearLayout(v.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(prof); addView(atmos, mlp(6)); addView(ping, mlp(6))
            }
            val actions = LinearLayout(v.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(btnPlay, ll(0, 48.dp, 1f))
                addView(cfg, ll(48.dp, 48.dp).apply { marginStart = 12.dp })
            }
            val bottom = LinearLayout(v.context).apply {
                orientation = LinearLayout.VERTICAL
                addView(chips, ll(MP, WC))
                addView(actions, lpTop(10))
            }

            val content = LinearLayout(v.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24.dp, 46.dp, 20.dp, 18.dp)
                addView(row2, ll(MP, WC))
                addView(View(v.context), ll(MP, 0, 1f))
                addView(bottom, ll(MP, WC))
            }
            val cw = 540.dp.coerceAtMost((resources.displayMetrics.widthPixels * 0.65f).toInt())
            v.addView(content, FrameLayout.LayoutParams(cw, MP, Gravity.START))

            pingChips.add(ping)
            cfgViews.add(cfg)
        }
    }

    private inner class GameAdapter : RecyclerView.Adapter<H>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = H(FrameLayout(this@MainActivity))
        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: H, i: Int) {
            val g = items[i]
            val d = runCatching { packageManager.getApplicationIcon(g.pkg) }.getOrNull()
            h.icon.setImageDrawable(d)
            val c = iconColors.getOrPut(g.pkg) { d?.let { dominant(it) } ?: RED }
            h.bgV.background = slideBg(c)
            h.name.text = g.name
            h.tagV.text = g.tag
            h.hoursV.text = "${g.hours} ч"
            h.lastV.text = g.lastPlayed
            val p = PrefsStore.getProfile(g.pkg)
            h.prof.text = SpannableString("●  DND ${if (p.dnd) "вкл" else "выкл"} • ${p.bright}% • ${modeLabel(p.mode)}").apply {
                setSpan(ForegroundColorSpan(RED), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            paintAtmos(h.atmos, p.atmos)
            h.atmos.setOnClickListener {
                val pr = PrefsStore.getProfile(g.pkg)
                pr.atmos = !pr.atmos
                PrefsStore.saveProfile(g.pkg, pr)
                paintAtmos(h.atmos, pr.atmos)
            }
            stylePing(h.ping)
            h.cfg.background = cfgBg(panel.visibility == View.VISIBLE)
        }
    }

    // ====================================================== play
    private fun launchGame(pkg: String) {
        val p = PrefsStore.getProfile(pkg)
        val miss = mutableListOf<String>()
        if (!SystemControllers.setBrightness(this, p.bright)) miss += "яркость"
        runCatching { SystemControllers.setMediaVolume(this, p.sound) }
        if (p.dnd && !SystemControllers.setDnd(this, true)) miss += "DND"
        if (miss.isNotEmpty()) toast("Нет доступа: ${miss.joinToString()} — ⚙ → Разрешения")

        if (!Settings.canDrawOverlays(this)) {
            toast("Разрешите «Поверх других окон» и нажмите «Играть» снова")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (uiPrefs.getBoolean("capture", false) && !MediaProjectionService.active) {
            pendingGame = pkg
            requestCapture()
            return
        }
        startGame(pkg)
    }

    private fun startGame(pkg: String) {
        runCatching {
            ContextCompat.startForegroundService(this, Intent(this, OverlayService::class.java).putExtra("pkg", pkg))
        }
        val li = packageManager.getLaunchIntentForPackage(pkg)
        if (li == null) { toast("Не удалось запустить игру"); return }
        startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun requestCapture() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val i = if (Build.VERSION.SDK_INT >= 34)
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else mpm.createScreenCaptureIntent()
        try {
            captureLauncher.launch(i)
        } catch (e: Exception) {
            toast("Не удалось запросить захват экрана")
            pendingGame?.let { pendingGame = null; startGame(it) }
        }
    }

    private fun stopCapture() {
        uiPrefs.edit().putBoolean("capture", false).apply()
        stopService(Intent(this, MediaProjectionService::class.java))
        toast("Захват экрана выключен")
    }

    // ====================================================== profile panel
    private fun edit(f: (GameProfile) -> Unit) {
        if (binding || pPkg.isEmpty()) return
        pProf = PrefsStore.getProfile(pPkg).also(f)
        PrefsStore.saveProfile(pPkg, pProf)
    }

    private fun slider(col: LinearLayout, label: String, color: Int, onChange: (Int) -> Unit): Pair<SeekBar, TextView> {
        val v = tv("", 11f, color, true)
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(label, 11f, MUTED), ll(0, WC, 1f))
            addView(v)
        }
        val sb = SeekBar(this).apply {
            max = 100
            setPadding(8.dp, 0, 8.dp, 0)
            progressTintList = ColorStateList.valueOf(color)
            thumbTintList = ColorStateList.valueOf(color)
            progressBackgroundTintList = ColorStateList.valueOf(0x33FFFFFF)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    v.text = "$p%"
                    if (fromUser) onChange(p)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        col.addView(row, lpTop(6))
        col.addView(sb, ll(MP, 24.dp))
        return sb to v
    }

    private fun paintSeg() {
        pSeg.forEachIndexed { i, t ->
            val sel = PerfMode.values()[i] == pProf.mode
            t.background = if (sel) bg(RED, 8) else null
            t.setTextColor(if (sel) Color.WHITE else MUTED)
        }
    }

    private fun mini(t: String, fill: Int, onClick: () -> Unit) =
        tv(t, 12f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(6.dp, 0, 6.dp, 0)
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg(fill, 10), bg(Color.BLACK, 10))
            setOnClickListener { onClick() }
        }

    private fun buildPanel(): ScrollView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp, 10.dp, 12.dp, 10.dp)
        }

        pTitle = tv("", 11f, MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv("Профиль игры", 14f, TEXT, true))
            addView(pTitle)
        }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(titles, ll(0, WC, 1f))
            addView(tv("✕", 14f, TEXT).apply {
                gravity = Gravity.CENTER
                background = bg(Color.BLACK, 10, 1, LINE)
                setOnClickListener { closePanel() }
            }, ll(26.dp, 26.dp).apply { marginStart = 8.dp })
        })

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        pDnd = SwitchCompat(this).apply {
            thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, GRAY))
            trackTintList = ColorStateList(states, intArrayOf(RED, 0x44FFFFFF))
            setOnCheckedChangeListener { _, c -> edit { it.dnd = c } }
        }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10.dp, 3.dp, 6.dp, 3.dp)
            background = bg(0x0DFFFFFF, 12, 1, 0x14FFFFFF)
            addView(tv("Не беспокоить", 12f, TEXT, true), ll(0, WC, 1f))
            addView(pDnd)
        }, lpTop(6))

        slider(col, "ЯРКОСТЬ", AMBER) { p -> edit { it.bright = p } }.let { pBright = it.first; pBrightV = it.second }
        slider(col, "ЗВУК", SKY) { p -> edit { it.sound = p } }.let { pSound = it.first; pSoundV = it.second }

        val seg = LinearLayout(this).apply {
            background = bg(Color.BLACK, 10, 1, LINE)
            setPadding(3.dp, 3.dp, 3.dp, 3.dp)
        }
        listOf(PerfMode.ECO to "Эко", PerfMode.BALANCE to "Баланс", PerfMode.RISE to "Турбо").forEachIndexed { i, (m, l) ->
            val t = tv(l, 12f, MUTED, true).apply {
                gravity = Gravity.CENTER
                setOnClickListener { edit { it.mode = m }; paintSeg() }
            }
            pSeg.add(t)
            seg.addView(t, ll(0, 30.dp, 1f).apply { if (i > 0) marginStart = 4.dp })
        }
        col.addView(seg, lpTop(8))

        col.addView(LinearLayout(this).apply {
            addView(mini("Разрешения", 0x26FFFFFF) { showPermissions() }, ll(0, 32.dp, 1f))
            addView(mini("+ Добавить игру", RED) { showAddGame() }, ll(0, 32.dp, 1f).apply { marginStart = 6.dp })
        }, lpTop(8))

        col.addView(tv("Убрать игру из списка", 11f, MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, 8.dp, 0, 2.dp)
            setOnClickListener {
                if (pPkg.isNotEmpty()) {
                    PrefsStore.removeGame(pPkg)
                    hidePanel()
                    refresh(null)
                }
            }
        }, ll(MP, WC))

        return ScrollView(this).apply {
            background = bg(CARD, 16, 1, LINE)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(col)
        }
    }

    private fun openPanel(pkg: String) {
        pPkg = pkg
        pProf = PrefsStore.getProfile(pkg)
        pTitle.text = items.firstOrNull { it.pkg == pkg }?.name ?: pkg
        binding = true
        pDnd.isChecked = pProf.dnd
        pBright.progress = pProf.bright; pBrightV.text = "${pProf.bright}%"
        pSound.progress = pProf.sound; pSoundV.text = "${pProf.sound}%"
        paintSeg()
        binding = false
        panel.visibility = View.VISIBLE
        scrim.visibility = View.VISIBLE
        backCb.isEnabled = true
        paintCfgAll()
    }

    private fun hidePanel() {
        panel.visibility = View.GONE
        if (::scrim.isInitialized) scrim.visibility = View.GONE
        backCb.isEnabled = false
        paintCfgAll()
    }

    private fun closePanel() {
        hidePanel()
        if (pos in items.indices) gameAdapter.notifyItemChanged(pos)
    }

    // ====================================================== permissions dialog
    private fun usageOk(): Boolean {
        val ao = getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        else @Suppress("DEPRECATION")
        ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private class CappedScroll(c: Context, val maxH: Int) : ScrollView(c) {
        override fun onMeasure(w: Int, h: Int) =
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }

    private fun openSettings(i: Intent) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { toast("Не удалось открыть настройки") }
    }

    private fun showPermissions() {
        val uri = Uri.parse("package:$packageName")
        val nm = getSystemService(NotificationManager::class.java)
        val battOk = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val capOn = MediaProjectionService.active
        class Perm(val label: String, val ok: Boolean, val act: () -> Unit)
        val list = listOf(
            Perm("Поверх других окон (Overlay)", Settings.canDrawOverlays(this)) {
                openSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
            },
            Perm("Изменение системных настроек", Settings.System.canWrite(this)) {
                openSettings(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, uri))
            },
            Perm("Не беспокоить (DND)", nm.isNotificationPolicyAccessGranted) {
                openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            },
            Perm("Статистика использования (Usage Stats)", usageOk()) {
                openSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            },
            Perm("Без ограничений батареи", battOk) {
                if (battOk) openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                else try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            },
            Perm("Захват экрана (скриншот, запись)", capOn) {
                if (capOn) stopCapture() else requestCapture()
            }
        )
        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val maxH = ((resources.displayMetrics.heightPixels * 0.9f).toInt() - 90.dp).coerceAtLeast(120.dp)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 14.dp, 16.dp, 14.dp)
            addView(tv("Разрешения", 17f, Color.WHITE, true))
            addView(tv("Нажмите на пункт, чтобы открыть системные настройки", 12f, GRAY), lpTop(4))
            addView(CappedScroll(context, maxH).apply {
                isVerticalScrollBarEnabled = false
                addView(listCol)
            }, lpTop(4))
        }
        val dlg = dialog(col, 420)
        list.forEach { p ->
            listCol.addView(tv((if (p.ok) "✓  " else "✕  ") + p.label, 14f, if (p.ok) GREEN else Color.WHITE, true).apply {
                setPadding(14.dp, 10.dp, 14.dp, 10.dp)
                background = bg(0x14FFFFFF, 12)
                setOnClickListener {
                    dlg.dismiss()
                    p.act()
                }
            }, lpTop(6))
        }
        dlg.show()
    }

    // ====================================================== add game dialog
    private inner class AppAdapter(val all: List<AppRow>) : BaseAdapter() {
        var shown = all

        fun filter(q: String) {
            shown = if (q.isBlank()) all
            else all.filter { it.label.contains(q, true) || it.pkg.contains(q, true) }
            notifyDataSetChanged()
        }

        override fun getCount() = shown.size
        override fun getItem(p: Int) = shown[p]
        override fun getItemId(p: Int) = p.toLong()

        override fun getView(p: Int, cv: View?, parent: ViewGroup?): View {
            val row = cv as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8.dp, 8.dp, 8.dp, 8.dp)
                addView(ImageView(context), LinearLayout.LayoutParams(36.dp, 36.dp))
                val t = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv("", 14f, Color.WHITE, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(tv("", 11f, GRAY).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                }
                addView(t, LinearLayout.LayoutParams(0, WC, 1f).apply { marginStart = 12.dp })
            }
            val r = shown[p]
            (row.getChildAt(0) as ImageView).setImageDrawable(iconCache.getOrPut(r.pkg) { r.ri.loadIcon(packageManager) })
            val t = row.getChildAt(1) as LinearLayout
            (t.getChildAt(0) as TextView).text = r.label
            (t.getChildAt(1) as TextView).text = r.pkg
            return row
        }
    }

    private fun showAddGame() {
        Thread {
            val have = PrefsStore.getGames().toSet()
            val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val rows = packageManager.queryIntentActivities(q, 0)
                .map { AppRow(it.activityInfo.packageName, it.loadLabel(packageManager).toString(), it) }
                .filter { it.pkg != packageName && it.pkg !in have }
                .distinctBy { it.pkg }
                .sortedBy { it.label.lowercase() }
            runOnUiThread { if (!isFinishing) addGameDialog(rows) }
        }.start()
    }

    private fun addGameDialog(rows: List<AppRow>) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 14.dp, 16.dp, 14.dp)
        }
        col.addView(tv("Добавить игру", 17f, Color.WHITE, true))
        val search = EditText(this).apply {
            hint = "Поиск приложения"
            setHintTextColor(0xFF6B7280.toInt())
            setTextColor(Color.WHITE)
            textSize = 14f
            setSingleLine()
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
            background = bg(0x1AFFFFFF, 12)
            setPadding(14.dp, 10.dp, 14.dp, 10.dp)
        }
        col.addView(search, lpTop(10))

        val ad = AppAdapter(rows)
        val lv = ListView(this).apply {
            adapter = ad
            divider = null
            selector = ColorDrawable(0x22FFFFFF)
        }
        val listH = ((resources.displayMetrics.heightPixels * 0.9f).toInt() - 150.dp).coerceIn(120.dp, 300.dp)
        col.addView(lv, LinearLayout.LayoutParams(MP, listH).apply { topMargin = 8.dp })

        val dlg = dialog(col, 460)
        search.doAfterTextChanged { ad.filter(it?.toString().orEmpty()) }
        lv.setOnItemClickListener { _, _, p, _ ->
            val r = ad.shown[p]
            PrefsStore.addGame(r.pkg)
            dlg.dismiss()
            refresh(r.pkg)
        }
        dlg.show()
    }
}
