package com.aura.blackday

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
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
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
        root.addView(dots, FrameLayout.LayoutParams(WC, WC, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = 14.dp })

        emptyCard = buildEmpty()
        root.addView(emptyCard, FrameLayout.LayoutParams(WC, WC, Gravity.CENTER))

        root.addView(buildTopBar(), FrameLayout.LayoutParams(MP, 52.dp, Gravity.TOP))

        panel = buildPanel().apply { visibility = View.GONE }
        root.addView(panel, FrameLayout.LayoutParams(320.dp, WC, Gravity.END or Gravity.TOP).apply {
            topMargin = 56.dp; marginEnd = 40.dp; bottomMargin = 10.dp
        })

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
                dots.addView(View(this), LinearLayout.LayoutParams(6.dp, 6.dp).apply { topMargin = 4.dp; bottomMargin = 4.dp })
            }
        }
        for (i in 0 until dots.childCount) {
            val d = dots.getChildAt(i)
            val a = i == pos
            d.background = bg(if (a) RED else 0x55FFFFFF, 3)
            d.layoutParams = (d.layoutParams as LinearLayout.LayoutParams).apply { height = (if (a) 18 else 6).dp }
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
        t.background = bg(if (on) 0x33E11D48 else 0x26FFFFFF, 20, 1, if (on) RED else 0x22FFFFFF)
        t.setTextColor(if (on) RED else Color.WHITE)
    }

    private fun modeLabel(m: PerfMode) = when (m) {
        PerfMode.ECO -> "Эко"
        PerfMode.BALANCE -> "Баланс"
        PerfMode.RISE -> "Турбо"
    }

    // ====================================================== game slides
    private inner class H(val v: FrameLayout) : RecyclerView.ViewHolder(v) {
        val bgV = View(v.context)
        val icon = ImageView(v.context)
        val tagV = chip("", 0x22E11D48, 0x44E11D48).apply { setTextColor(RED); textSize = 11f }
        val name = tv("", 34f, Color.WHITE, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val prof = chip("")
        val atmos = chip("DOLBY ATMOS")
        val ping = chip("")
        val btnPlay = btn("▶  Играть", RED, 19f) {
            items.getOrNull(bindingAdapterPosition)?.let { launchGame(it.pkg) }
        }
        val cfg = btn("⚙", 0x26FFFFFF, 20f) {
            items.getOrNull(bindingAdapterPosition)?.let { g ->
                if (panel.visibility == View.VISIBLE && pPkg == g.pkg) closePanel() else openPanel(g.pkg)
            }
        }

        init {
            v.layoutParams = RecyclerView.LayoutParams(MP, MP)
            v.addView(bgV, FrameLayout.LayoutParams(MP, MP))
            v.addView(View(v.context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0xAA000000.toInt(), 0, 0xDD000000.toInt())
                )
            }, FrameLayout.LayoutParams(MP, MP))

            icon.scaleType = ImageView.ScaleType.FIT_CENTER
            icon.clipToOutline = true
            icon.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 28.dp.toFloat())
                }
            }

            val chips = LinearLayout(v.context).apply {
                addView(prof); addView(atmos, mlp(8)); addView(ping, mlp(8))
            }
            val btns = LinearLayout(v.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(btnPlay); addView(cfg, mlp(12))
            }
            val col = LinearLayout(v.context).apply {
                orientation = LinearLayout.VERTICAL
                addView(tagV, LinearLayout.LayoutParams(WC, WC))
                addView(name, lpTop(10)); addView(chips, lpTop(14)); addView(btns, lpTop(18))
            }
            val content = LinearLayout(v.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(64.dp, 56.dp, 72.dp, 14.dp)
                addView(icon, LinearLayout.LayoutParams(132.dp, 132.dp))
                addView(col, LinearLayout.LayoutParams(0, WC, 1f).apply { marginStart = 32.dp })
            }
            v.addView(content, FrameLayout.LayoutParams(MP, MP))
            pingChips.add(ping)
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
            h.bgV.background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = resources.displayMetrics.widthPixels * 0.8f
                setGradientCenter(0.25f, 0.55f)
                setColors(intArrayOf(alpha(c, 0xAA), Color.BLACK))
            }
            h.name.text = g.name
            h.tagV.text = g.tag
            val p = PrefsStore.getProfile(g.pkg)
            h.prof.text = "DND ${if (p.dnd) "вкл" else "выкл"} • ${p.bright}% • ${modeLabel(p.mode)}"
            paintAtmos(h.atmos, p.atmos)
            h.atmos.setOnClickListener {
                val pr = PrefsStore.getProfile(g.pkg)
                pr.atmos = !pr.atmos
                PrefsStore.saveProfile(g.pkg, pr)
                paintAtmos(h.atmos, pr.atmos)
            }
            stylePing(h.ping)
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
        runCatching {
            ContextCompat.startForegroundService(this, Intent(this, OverlayService::class.java).putExtra("pkg", pkg))
        }
        val li = packageManager.getLaunchIntentForPackage(pkg)
        if (li == null) { toast("Не удалось запустить игру"); return }
        startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ====================================================== profile panel
    private fun edit(f: (GameProfile) -> Unit) {
        if (binding || pPkg.isEmpty()) return
        pProf = PrefsStore.getProfile(pPkg).also(f)
        PrefsStore.saveProfile(pPkg, pProf)
    }

    private fun slider(col: LinearLayout, label: String, color: Int, onChange: (Int) -> Unit): Pair<SeekBar, TextView> {
        val v = tv("", 13f, color, true)
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(label, 14f), LinearLayout.LayoutParams(0, WC, 1f))
            addView(v)
        }
        val sb = SeekBar(this).apply {
            max = 100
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
        col.addView(row, lpTop(12))
        col.addView(sb, LinearLayout.LayoutParams(MP, WC))
        return sb to v
    }

    private fun paintSeg() {
        pSeg.forEachIndexed { i, t ->
            val sel = PerfMode.values()[i] == pProf.mode
            t.background = if (sel) bg(RED, 10) else null
            t.setTextColor(if (sel) Color.WHITE else GRAY)
        }
    }

    private fun buildPanel(): ScrollView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 14.dp, 16.dp, 16.dp)
        }

        pTitle = tv("", 12f, GRAY).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv("Профиль игры", 16f, Color.WHITE, true))
            addView(pTitle)
        }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(titles, LinearLayout.LayoutParams(0, WC, 1f))
            addView(tv("✕", 18f, GRAY).apply {
                setPadding(12.dp, 4.dp, 4.dp, 4.dp)
                setOnClickListener { closePanel() }
            })
        })

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        pDnd = SwitchCompat(this).apply {
            thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, GRAY))
            trackTintList = ColorStateList(states, intArrayOf(RED, 0x44FFFFFF))
            setOnCheckedChangeListener { _, c -> edit { it.dnd = c } }
        }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(tv("Не беспокоить", 14f), LinearLayout.LayoutParams(0, WC, 1f))
            addView(pDnd)
        }, lpTop(12))

        slider(col, "Яркость", AMBER) { p -> edit { it.bright = p } }.let { pBright = it.first; pBrightV = it.second }
        slider(col, "Звук", SKY) { p -> edit { it.sound = p } }.let { pSound = it.first; pSoundV = it.second }

        val seg = LinearLayout(this).apply {
            background = bg(0x1AFFFFFF, 12)
            setPadding(3.dp, 3.dp, 3.dp, 3.dp)
        }
        listOf(PerfMode.ECO to "Эко", PerfMode.BALANCE to "Баланс", PerfMode.RISE to "Турбо").forEach { (m, l) ->
            val t = tv(l, 13f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, 8.dp, 0, 8.dp)
                setOnClickListener { edit { it.mode = m }; paintSeg() }
            }
            pSeg.add(t)
            seg.addView(t, LinearLayout.LayoutParams(0, WC, 1f))
        }
        col.addView(seg, lpTop(14))

        col.addView(LinearLayout(this).apply {
            addView(btn("Разрешения", 0x26FFFFFF, 13f) { showPermissions() }, LinearLayout.LayoutParams(0, WC, 1f))
            addView(btn("+ Добавить игру", RED, 13f) { showAddGame() }, LinearLayout.LayoutParams(0, WC, 1f).apply { marginStart = 8.dp })
        }, lpTop(14))

        col.addView(tv("Убрать игру из списка", 12f, GRAY).apply {
            gravity = Gravity.CENTER
            setPadding(0, 12.dp, 0, 0)
            setOnClickListener {
                if (pPkg.isNotEmpty()) {
                    PrefsStore.removeGame(pPkg)
                    hidePanel()
                    refresh(null)
                }
            }
        }, LinearLayout.LayoutParams(MP, WC))

        return ScrollView(this).apply {
            background = bg(PANEL, 18, 1, 0x22FFFFFF)
            isVerticalScrollBarEnabled = false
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
        backCb.isEnabled = true
    }

    private fun hidePanel() {
        panel.visibility = View.GONE
        backCb.isEnabled = false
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

    private fun showPermissions() {
        val uri = Uri.parse("package:$packageName")
        val nm = getSystemService(NotificationManager::class.java)
        val list = listOf(
            Triple("Поверх других окон (Overlay)", Settings.canDrawOverlays(this), Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri)),
            Triple("Изменение системных настроек", Settings.System.canWrite(this), Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, uri)),
            Triple("Не беспокоить (DND)", nm.isNotificationPolicyAccessGranted, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)),
            Triple("Статистика использования (Usage Stats)", usageOk(), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        )
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 14.dp, 16.dp, 16.dp)
        }
        col.addView(tv("Разрешения", 17f, Color.WHITE, true))
        col.addView(tv("Нажмите на пункт, чтобы открыть системные настройки", 12f, GRAY), lpTop(4))
        val dlg = dialog(col, 420)
        list.forEach { (label, ok, ix) ->
            col.addView(tv((if (ok) "✓  " else "✕  ") + label, 14f, if (ok) GREEN else Color.WHITE, true).apply {
                setPadding(14.dp, 12.dp, 14.dp, 12.dp)
                background = bg(0x14FFFFFF, 12)
                setOnClickListener {
                    dlg.dismiss()
                    try { startActivity(ix.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    catch (e: Exception) { toast("Не удалось открыть настройки") }
                }
            }, lpTop(8))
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
