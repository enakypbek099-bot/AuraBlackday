package com.aura.blackday

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.telephony.TelephonyManager
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.LruCache
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.PathParser
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import org.json.JSONObject

// ---- палитра из Безымянный.html (:root) ----
private val RED = 0xFFE11D48.toInt()
private val CARD = 0xFF0B0B0E.toInt()
private val LINE = 0xFF1E1E24.toInt()
private val MUTED = 0xFF8A8A94.toInt()
private val TEXT = 0xFFF4F4F6.toInt()
private val AMBER = 0xFFF59E0B.toInt()
private val SKY = 0xFF38BDF8.toInt()
private val C_ECO = 0xFF16A34A.toInt()
private val C_BAL = 0xFFCA8A04.toInt()
private val C_RISE = 0xFFDC2626.toInt()
private val ATMOS_OFF = 0xFF71717A.toInt()
private val DOT_OFF = 0xFF3A3A44.toInt()
private const val MP = ViewGroup.LayoutParams.MATCH_PARENT
private const val INTRO_MS = 1300f

// ---- векторные пути иконок (сетка 24x24, как в AuraIcons) ----
private const val PATH_PLUS = "M12 5v14M5 12h14"
private const val PATH_PAD_BODY =
    "M6.5 7.5h11a4.5 4.5 0 0 1 4.4 3.6l0.9 4.6a2.7 2.7 0 0 1 -4.6 2.3L15.8 16.5H8.2L6.3 18a2.7 2.7 0 0 1 -4.6 -2.3l0.9 -4.6A4.5 4.5 0 0 1 6.5 7.5z"
private const val PATH_PAD_DPAD = "M7.5 10.5v3.5M5.75 12.25h3.5"
private const val PATH_PAD_BTN_A = "M15.6 11.2a0.6 0.6 0 1 0 0.01 0z"
private const val PATH_PAD_BTN_B = "M17.9 13.2a0.6 0.6 0 1 0 0.01 0z"

/** Популярные игры: попадают в стартовый список, даже если у них нет категории «Игра». */
private val POPULAR_GAMES = setOf(
    "com.tencent.ig", "com.pubg.imobile", "com.pubg.krmobile", "com.vng.pubgmobile", "com.rekoo.pubgm",
    "com.activision.callofduty.shooter", "com.garena.game.codm", "com.dts.freefireth", "com.dts.freefiremax",
    "com.supercell.clashofclans", "com.supercell.clashroyale", "com.supercell.brawlstars", "com.supercell.hayday",
    "com.miHoYo.GenshinImpact", "com.HoYoverse.hkrpgoversea", "com.HoYoverse.Nap", "com.mojang.minecraftpe",
    "com.roblox.client", "com.king.candycrushsaga", "com.mobile.legends", "com.riotgames.league.wildrift",
    "com.epicgames.fortnite", "com.kiloo.subwaysurf", "com.innersloth.spacemafia", "com.ea.gp.fifamobile",
    "com.ea.gp.apexlegendsmobilefps", "com.netease.lztgglobal", "com.proximabeta.mf.uamo", "com.nianticlabs.pokemongo",
    "com.blizzard.diablo.immortal", "com.gameloft.android.ANMP.GloftA9HM", "com.gameloft.android.ANMP.GloftA8HM",
    "com.levelinfinite.sgameGlobal", "com.tencent.tmgp.sgame", "com.netease.newspike", "com.criticalforceentertainment.criticalops",
    "com.axlebolt.standoff2", "com.camelgames.mxmotorbikes", "com.mojiang.mc", "com.ubisoft.rainbowsixmobile.r6.fps.pvp.shooter"
)

/** Системные игровые лаунчеры — не игры. */
private val SEED_SKIP = setOf(
    "com.google.android.play.games", "com.samsung.android.game.gamehome", "com.samsung.android.game.gametools",
    "com.samsung.android.gametuner.thin", "com.xiaomi.gamecenter.sdk.service", "com.miui.gameassistant"
)
private const val WC = ViewGroup.LayoutParams.WRAP_CONTENT

class MainActivity : AppCompatActivity() {

    private class AppRow(val pkg: String, val label: String, val ri: ResolveInfo)
    private class Q(val kind: String, val box: FrameLayout, val img: ImageView, val radius: Int) { var on: Boolean? = null }
    private class PingChip(val img: ImageView, val tag: TextView, val value: TextView)

    private val ui = Handler(Looper.getMainLooper())
    private val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val gameAdapter = GameAdapter()
    private val iconColors = HashMap<String, Int>()
    private val iconCache = HashMap<String, Drawable>()
    private val artCache = HashMap<String, Bitmap>()
    private val pingChips = mutableListOf<PingChip>()
    private val qBtns = mutableListOf<Q>()
    private val holders = mutableListOf<H>()

    // арт игр: память (LruCache) + диск (cacheDir/art) + iTunes Search API
    private val artExec: ExecutorService = Executors.newFixedThreadPool(2)
    private val artPending = HashSet<String>()
    private val heroCache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 12L).toInt().coerceIn(8 * 1024, 64 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private var intro: IntroView? = null
    private var seededCount = 0
    private val usageLater = Runnable { loadUsage() }

    private lateinit var root: FrameLayout
    private lateinit var pager: ViewPager2
    private lateinit var dots: LinearLayout
    private lateinit var emptyCard: View
    private lateinit var clock: TextView
    private lateinit var battText: TextView
    private lateinit var battImg: ImageView
    private lateinit var toastV: TextView

    private lateinit var panel: ScrollView
    private lateinit var scrim: View
    private val cfgViews = mutableListOf<View>()
    private var pendingGame: String? = null
    private val uiPrefs by lazy { getSharedPreferences("aura_ui", MODE_PRIVATE) }
    private lateinit var pTitle: TextView
    private lateinit var pDnd: Sw
    private lateinit var pBright: Knob
    private lateinit var pBrightV: TextView
    private lateinit var pSound: Knob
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

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
            toast(if (r.isNotEmpty() && r.values.all { it }) "Разрешение выдано" else "Разрешение не выдано")
        }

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
            if (tick % 2 == 0) refreshQuick()
            tick++
            ui.postDelayed(this, 1000)
        }
    }

    private val hideToast = Runnable {
        toastV.animate().alpha(0f).setDuration(250).withEndAction { toastV.visibility = View.GONE }.start()
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()
    private val Float.dp: Int get() = (this * resources.displayMetrics.density).toInt()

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
        seededCount = runCatching { seedGames() }.getOrDefault(0)
        buildUi()
        refresh(null)
        updateBattery()
        refreshQuick()
        if (savedInstanceState == null) showIntro()
        if (seededCount > 0) {
            ui.postDelayed({
                toast("Найдено игр: $seededCount")
            }, 2000)
        }
    }

    override fun onResume() {
        super.onResume()
        tick = 0
        ui.post(ticker)
        refreshQuick()
        loadUsage()
        // после возврата из системных настроек (Usage Stats) цифры могут появиться с задержкой
        ui.removeCallbacks(usageLater)
        ui.postDelayed(usageLater, 900)
    }

    override fun onPause() {
        ui.removeCallbacks(ticker)
        ui.removeCallbacks(usageLater)
        super.onPause()
    }

    override fun onDestroy() {
        intro?.cancel()
        intro = null
        ui.removeCallbacksAndMessages(null)
        artExec.shutdownNow()
        super.onDestroy()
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
    /** Тост как в HTML (.toast): карточка, рамка, красная полоска слева. */
    private fun toast(s: String) {
        if (!::toastV.isInitialized) {
            Toast.makeText(this, s, Toast.LENGTH_LONG).show()
            return
        }
        ui.removeCallbacks(hideToast)
        toastV.animate().cancel()
        toastV.text = s
        toastV.visibility = View.VISIBLE
        toastV.alpha = 0f
        toastV.translationY = (-10).dp.toFloat()
        toastV.animate().alpha(1f).translationY(0f).setDuration(250).start()
        ui.postDelayed(hideToast, 2800)
    }

    private fun bg(fill: Int, r: Int = 0, stroke: Int = 0, sc: Int = 0) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = r.dp.toFloat()
        if (stroke > 0) setStroke(stroke.dp, sc)
    }

    private fun ripple(fill: Int, r: Int, stroke: Int = 0, sc: Int = 0): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg(fill, r, stroke, sc), bg(Color.BLACK, r))

    private fun tf(w: Int): Typeface =
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, w, false)
        else if (w >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

    private fun tv(t: String, sp: Float, color: Int = Color.WHITE, w: Int = 400) =
        TextView(this).apply {
            text = t
            textSize = sp
            setTextColor(color)
            typeface = tf(w)
        }

    private fun lpTop(t: Int) = LinearLayout.LayoutParams(MP, WC).apply { topMargin = t.dp }
    private fun mlp(start: Int) = LinearLayout.LayoutParams(WC, WC).apply { marginStart = start.dp }
    private fun ll(w: Int, h: Int, wt: Float = 0f) = LinearLayout.LayoutParams(w, h, wt)

    private fun alpha(c: Int, a: Int) = (a shl 24) or (c and 0xFFFFFF)

    private fun roundOutline(rDp: Int) = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, rDp.dp.toFloat())
        }
    }

    private fun dialog(content: View, wDp: Int): AlertDialog {
        content.background = bg(0xFF111114.toInt(), 20, 1, 0x22FFFFFF)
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

    /** Сильно уменьшенная копия иконки: при растягивании на слайд даёт мягкий размытый «арт». */
    private fun blurredArt(d: Drawable): Bitmap {
        val a = d.toBitmap(48, 48)
        val b = Bitmap.createScaledBitmap(a, 24, 24, true)
        return Bitmap.createScaledBitmap(b, 12, 12, true)
    }

    private fun grad(o: GradientDrawable.Orientation, cols: IntArray, offs: FloatArray) =
        GradientDrawable(o, cols).apply { if (Build.VERSION.SDK_INT >= 29) setColors(cols, offs) }

    // ====================================================== custom controls
    /** Переключатель .sw: 44x26, трек #26262D / акцент, бегунок 20 белый. */
    private inner class Sw(ctx: Context) : FrameLayout(ctx) {
        var onToggle: ((Boolean) -> Unit)? = null
        private val thumb = View(ctx).apply { background = bg(Color.WHITE, 10) }
        var checked = false
            private set

        init {
            addView(thumb, LayoutParams(20.dp, 20.dp).apply { leftMargin = 3.dp; topMargin = 3.dp })
            minimumWidth = 44.dp
            minimumHeight = 26.dp
            paint(false)
            setOnClickListener {
                set(!checked, true)
                onToggle?.invoke(checked)
            }
        }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(44.dp, 26.dp)

        private fun paint(animate: Boolean) {
            background = bg(if (checked) RED else 0xFF26262D.toInt(), 13)
            val tx = if (checked) 18.dp.toFloat() else 0f
            if (animate) thumb.animate().translationX(tx).setDuration(200).start() else thumb.translationX = tx
        }

        fun set(v: Boolean, animate: Boolean) {
            checked = v
            paint(animate)
        }
    }

    /** Крупный горизонтальный слайдер: дорожка 8dp, заливка цветом, белый бегунок 12x28. */
    private inner class Knob(ctx: Context, tint: Int, private val onChange: (Int) -> Unit) : View(ctx) {
        var value = 0
            set(v) { field = v.coerceIn(0, 100); invalidate() }
        private val trackP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1FFFFFFF }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
        private val thumbP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val rect = RectF()

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), 38.dp)

        override fun onDraw(c: Canvas) {
            val pad = 9.dp.toFloat()
            val x0 = pad
            val x1 = width - pad
            val x = x0 + (x1 - x0) * value / 100f
            val cy = height / 2f
            val th = 4.dp.toFloat()
            rect.set(x0, cy - th, x1, cy + th)
            c.drawRoundRect(rect, th, th, trackP)
            rect.set(x0, cy - th, x, cy + th)
            c.drawRoundRect(rect, th, th, fillP)
            rect.set(x - 6.dp, cy - 14.dp, x + 6.dp, cy + 14.dp)
            c.drawRoundRect(rect, 5.dp.toFloat(), 5.dp.toFloat(), thumbP)
        }

        private fun setFrom(x: Float) {
            val pad = 9.dp.toFloat()
            val span = (width - 2 * pad).coerceAtLeast(1f)
            val v = (((x - pad) / span) * 100f).roundToInt().coerceIn(0, 100)
            if (v != value) {
                value = v
                onChange(v)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    setFrom(e.x)
                }
                MotionEvent.ACTION_MOVE -> setFrom(e.x)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    parent?.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }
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

        root.addView(buildTopBar(), FrameLayout.LayoutParams(MP, 60.dp, Gravity.TOP))

        scrim = View(this).apply {
            visibility = View.GONE
            setOnClickListener { closePanel() }
        }
        root.addView(scrim, FrameLayout.LayoutParams(MP, MP))

        val dm = resources.displayMetrics
        panel = buildPanel().apply { visibility = View.GONE }
        root.addView(
            panel,
            FrameLayout.LayoutParams(
                panelWidthPx(),
                WC,
                Gravity.END or Gravity.BOTTOM
            ).apply { marginEnd = 44.dp; bottomMargin = 12.dp }
        )

        toastV = tv("", 13f, TEXT, 500).apply {
            gravity = Gravity.CENTER
            setPadding(16.dp, 11.dp, 16.dp, 11.dp)
            maxWidth = (dm.widthPixels - 40.dp)
            visibility = View.GONE
            background = LayerDrawable(arrayOf<Drawable>(bg(RED, 12), bg(CARD, 12, 1, LINE))).apply {
                setLayerInset(1, 3.dp, 0, 0, 0)
            }
        }
        root.addView(toastV, FrameLayout.LayoutParams(WC, WC, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 46.dp })

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
            val c = ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(c.left, c.top, c.right, c.bottom)
            ins
        }
        setContentView(root)
    }

    // ---------- верхняя панель (.top) ----------
    private fun qState(kind: String): Boolean = when (kind) {
        "wifi" -> runCatching { applicationContext.getSystemService(WifiManager::class.java).isWifiEnabled }.getOrDefault(false)
        "bt" -> runCatching { getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true }.getOrDefault(false)
        else -> dataOn()
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun dataOn(): Boolean = runCatching {
        getSystemService(TelephonyManager::class.java).isDataEnabled
    }.getOrElse {
        runCatching {
            val cm = getSystemService(ConnectivityManager::class.java)
            cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true }
        }.getOrDefault(false)
    }

    private fun paintQ(q: Q, on: Boolean) {
        if (q.on == on) return
        q.on = on
        q.box.background = bg(
            if (on) 0x38E11D48 else 0xB8121218.toInt(),
            q.radius, 1,
            if (on) 0xB3E11D48.toInt() else 0x24FFFFFF
        )
        q.img.setImageDrawable(AuraIcons.quick(q.kind, 17f, if (on) Color.WHITE else MUTED, on))
    }

    private fun refreshQuick() {
        if (qBtns.isEmpty()) return
        Thread {
            val st = qBtns.map { it to qState(it.kind) }
            runOnUiThread { st.forEach { (q, on) -> paintQ(q, on) } }
        }.start()
    }

    private fun quickBtn(kind: String, size: Int, radius: Int, rotated: Boolean, onClick: () -> Unit): View {
        val img = ImageView(this).apply { if (rotated) rotation = -45f }
        val box = FrameLayout(this).apply {
            if (rotated) rotation = 45f
            addView(img, FrameLayout.LayoutParams(17.dp, 17.dp, Gravity.CENTER))
            setOnClickListener { onClick() }
        }
        val q = Q(kind, box, img, radius)
        qBtns.add(q)
        paintQ(q, false)
        return box.also { it.tag = size }
    }

    private fun buildTopBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(32.dp, 14.dp, 36.dp, 14.dp)
        background = grad(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF000000.toInt(), 0xD9000000.toInt(), 0x00000000),
            floatArrayOf(0f, 0.45f, 1f)
        )

        val logo = SpannableString("AURA BLACKDAY").apply {
            setSpan(ForegroundColorSpan(RED), 5, 13, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        addView(tv("", 12f, Color.WHITE, 700).apply { text = logo; letterSpacing = 0.22f; maxLines = 1 })
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        // «+» — добавить игру в один клик
        addView(addGameBtn(), ll(32.dp, 32.dp).apply { marginEnd = 8.dp })

        // Wi-Fi — круг, BT — ромб (квадрат 27 с поворотом 45°), данные — скруглённый квадрат
        addView(quickBtn("wifi", 32, 16, false) { SystemControllers.openInternetPanel(this@MainActivity) }, ll(32.dp, 32.dp))
        addView(
            quickBtn("bt", 27, 8, true) {
                if (SystemControllers.toggleBluetooth(this@MainActivity)) toast("Bluetooth переключён")
                ui.postDelayed({ refreshQuick() }, 600)
            },
            ll(27.dp, 27.dp).apply { marginStart = 16.dp; marginEnd = 4.dp }
        )
        addView(quickBtn("data", 32, 10, false) { SystemControllers.openInternetPanel(this@MainActivity) },
            ll(32.dp, 32.dp).apply { marginStart = 8.dp })

        clock = tv("--:--", 12f, MUTED, 500).apply { maxLines = 1 }
        addView(clock, mlp(18))

        battText = tv("…", 12f, MUTED, 500).apply { maxLines = 1 }
        addView(battText, mlp(10))
        battImg = ImageView(context).apply { setImageDrawable(AuraIcons.battery(65, MUTED, TEXT)) }
        addView(battImg, LinearLayout.LayoutParams(WC, WC).apply { marginStart = 5.dp })
    }

    private fun addGameBtn(): View = FrameLayout(this).apply {
        background = bg(0xB8121218.toInt(), 16, 1, 0x24FFFFFF)
        contentDescription = "Добавить игру"
        addView(
            ImageView(context).apply { setImageDrawable(VecIcon(17f, TEXT, 2f, PATH_PLUS to false)) },
            FrameLayout.LayoutParams(17.dp, 17.dp, Gravity.CENTER)
        )
        setOnClickListener { showAddGame() }
    }

    private fun buildEmpty(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(40.dp, 28.dp, 40.dp, 28.dp)
        background = bg(CARD, 24, 1, LINE)
        addView(
            FrameLayout(context).apply {
                background = bg(0x1AE11D48, 36, 1, 0x66E11D48)
                addView(
                    ImageView(context).apply {
                        setImageDrawable(
                            VecIcon(
                                36f, RED, 1.7f,
                                PATH_PAD_BODY to false, PATH_PAD_DPAD to false,
                                PATH_PAD_BTN_A to true, PATH_PAD_BTN_B to true
                            )
                        )
                    },
                    FrameLayout.LayoutParams(36.dp, 36.dp, Gravity.CENTER)
                )
            },
            LinearLayout.LayoutParams(72.dp, 72.dp)
        )
        addView(tv("Пока нет игр", 20f, TEXT, 700), lpTop(12).apply { width = WC })
        addView(tv("Добавьте игру, чтобы настроить профиль и запустить", 13f, MUTED), lpTop(4).apply { width = WC })
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER
                background = ripple(RED, 14)
                setPadding(22.dp, 0, 22.dp, 0)
                addView(tv("+ Добавить игру", 15f, Color.WHITE, 700))
                setOnClickListener { showAddGame() }
            },
            lpTop(18).apply { width = WC; height = 48.dp }
        )
    }

    // ====================================================== data
    private fun loadItem(pkg: String): GameItem? = try {
        val ai = packageManager.getApplicationInfo(pkg, 0)
        val game = ai.category == ApplicationInfo.CATEGORY_GAME
        GameItem(pkg, packageManager.getApplicationLabel(ai).toString(), if (game) "ИГРА" else "ПРИЛОЖЕНИЕ", 0, "—")
    } catch (e: Exception) { null }

    private fun refresh(select: String?) {
        val old = items.associateBy { it.pkg }
        items = PrefsStore.getGames().mapNotNull { loadItem(it) }.map { n ->
            old[n.pkg]?.let { n.copy(hours = it.hours, lastPlayed = it.lastPlayed, usageMs = it.usageMs, lastUsed = it.lastUsed) } ?: n
        }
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
        loadUsage()
    }

    // ---------- реальная статистика из UsageStatsManager ----------
    private fun usageOk(): Boolean {
        val ao = getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        else @Suppress("DEPRECATION")
        ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName)
        return mode == AppOpsManager.MODE_ALLOWED ||
            (mode == AppOpsManager.MODE_DEFAULT &&
                checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED)
    }

    /** Часы игры и последний запуск. Вызывается из onResume — сразу после выдачи доступа цифры заменяют «—». */
    private fun loadUsage() {
        if (items.isEmpty()) return
        val pk = items.map { it.pkg }.toSet()
        Thread {
            val now = System.currentTimeMillis()
            val usm = getSystemService(UsageStatsManager::class.java)
            val agg = runCatching { usm.queryAndAggregateUsageStats(now - 365L * 24 * 3600 * 1000, now) }.getOrNull()
                ?: return@Thread
            // без доступа система возвращает пустую карту — оставляем «—»
            if (agg.isEmpty() && !usageOk()) return@Thread
            val map = HashMap<String, Pair<Long, Long>>()
            pk.forEach { p -> agg[p]?.let { map[p] = it.totalTimeInForeground to it.lastTimeUsed } }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                items = items.map { g ->
                    val u = map[g.pkg]
                    when {
                        g.pkg !in pk -> g
                        u == null -> g.copy(usageMs = 0L, lastUsed = 0L, hours = 0, lastPlayed = "—")
                        else -> g.copy(
                            usageMs = u.first,
                            lastUsed = u.second,
                            hours = (u.first / 3_600_000L).toInt(),
                            lastPlayed = fmtLast(u.second)
                        )
                    }
                }
                gameAdapter.notifyDataSetChanged()
                if (items.any { it.pkg !in pk }) loadUsage()
            }
        }.start()
    }

    private fun fmtHours(ms: Long): String {
        val m = ms / 60_000L
        return when {
            ms < 0 -> "—"
            m <= 0 -> "0 ч"
            m < 60 -> "$m мин"
            else -> "${m / 60} ч"
        }
    }

    private fun startOfDay(t: Long): Long = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun plural(n: Int, one: String, few: String, many: String): String {
        val a = n % 100
        val b = n % 10
        return when {
            a in 11..14 -> many
            b == 1 -> one
            b in 2..4 -> few
            else -> many
        }
    }

    private fun fmtLast(t: Long): String {
        if (t <= 0L) return "—"
        val days = ((startOfDay(System.currentTimeMillis()) - startOfDay(t) + 43_200_000L) / 86_400_000L).toInt()
        val hm = fmt.format(Date(t))
        return when {
            days <= 0 -> "Сегодня, $hm"
            days == 1 -> "Вчера, $hm"
            else -> "$days ${plural(days, "день", "дня", "дней")} назад"
        }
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
        val (p, _) = SystemControllers.getBatteryInfo(this)
        battText.text = "$p%"
        battImg.setImageDrawable(AuraIcons.battery(p, MUTED, TEXT))
    }

    // ---------- сеть и пинг ----------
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

    /** 0 = нет сети, 1 = Wi-Fi/прочее, 2 = мобильная сеть */
    private fun netKind(): Int {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return 0
        val cell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        return if (cell && !wifi) 2 else 1
    }

    @SuppressLint("MissingPermission")
    private fun cellLabel(): String {
        val t = runCatching { getSystemService(TelephonyManager::class.java).dataNetworkType }.getOrDefault(0)
        return when (t) {
            20 -> "5G"
            13, 19 -> "4G"
            3, 8, 9, 10, 15 -> "3G"
            1, 2, 4, 7, 11, 16 -> "2G"
            else -> "4G"
        }
    }

    private fun pcol(v: Int) = if (v < 45) C_ECO else if (v <= 90) C_BAL else C_RISE

    private fun stylePing(c: PingChip) {
        val kind = netKind()
        val off = kind == 0 || lastPing == -1
        val col = when {
            off || lastPing == -2 -> MUTED
            else -> pcol(lastPing)
        }
        c.value.text = when {
            off -> "Нет сети"
            lastPing == -2 -> "… ms"
            else -> "$lastPing ms"
        }
        if (kind == 2) {
            c.img.setImageDrawable(AuraIcons.cell(16f, col))
            c.tag.text = cellLabel()
            c.tag.setTextColor(col)
            c.tag.visibility = View.VISIBLE
        } else {
            c.img.setImageDrawable(AuraIcons.quick("wifi", 16f, col, true))
            c.tag.visibility = View.GONE
        }
    }

    private fun modeLabel(m: PerfMode) = when (m) {
        PerfMode.ECO -> "Эко"
        PerfMode.BALANCE -> "Баланс"
        PerfMode.RISE -> "Турбо"
    }

    private fun modeColor(m: PerfMode) = when (m) {
        PerfMode.ECO -> C_ECO
        PerfMode.BALANCE -> C_BAL
        PerfMode.RISE -> C_RISE
    }

    // ====================================================== game slides
    private fun pillBg(stroke: Int = LINE): Drawable = bg(CARD, 30, 1, stroke)

    private fun cfgBg(active: Boolean): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg(CARD, 14, 1, if (active) RED else LINE), bg(Color.BLACK, 14))

    private fun paintCfgAll() {
        val open = ::panel.isInitialized && panel.visibility == View.VISIBLE
        cfgViews.forEach { it.background = cfgBg(open) }
    }

    /** Размер иконки игры: clamp(96px, min(30vh, 32vw), 140px) */
    private fun iconSizePx(): Int {
        val dm = resources.displayMetrics
        val hdp = dm.heightPixels / dm.density
        val wdp = dm.widthPixels / dm.density
        return minOf(hdp * 0.30f, wdp * 0.32f).coerceIn(96f, 140f).dp
    }

    /** Размер заголовка: ландшафт clamp(28px,3.6vw,44px) при высоте > 600, иначе clamp(22px,5.2vw,34px) */
    private fun titleSp(): Float {
        val dm = resources.displayMetrics
        val hdp = dm.heightPixels / dm.density
        val wdp = dm.widthPixels / dm.density
        return if (hdp > 600f) (wdp * 0.036f).coerceIn(28f, 44f) else (wdp * 0.052f).coerceIn(22f, 34f)
    }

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

    /** Как .s1/.s2/.s3 .banner: тёмный линейный градиент + два мягких радиальных свечения. */
    private fun slideBg(c: Int): Drawable {
        val w = resources.displayMetrics.widthPixels.toFloat()
        fun radial(cx: Float, cy: Float, r: Float, col: Int) = GradientDrawable().apply {
            setGradientType(GradientDrawable.RADIAL_GRADIENT)
            setGradientRadius(r)
            setGradientCenter(cx, cy)
            setColors(intArrayOf(col, alpha(col, 0)))
        }
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[0] = (hsv[0] + 40f) % 360f
        val c2 = Color.HSVToColor(hsv)
        val dark = 0xFF000000.toInt() or ((Color.red(c) / 9) shl 16) or ((Color.green(c) / 9) shl 8) or (Color.blue(c) / 9)
        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(dark, 0xFF0A0A0E.toInt()))
        return LayerDrawable(
            arrayOf(
                base,
                radial(0.70f, 0.18f, w * 0.55f, alpha(c, 0x8C)),
                radial(0.15f, 0.35f, w * 0.40f, alpha(c2, 0x47))
            )
        )
    }

    private inner class H(val v: FrameLayout) : RecyclerView.ViewHolder(v) {
        var boundPkg: String? = null
        var heroReal = false
        val bgV = View(v.context)
        val hero = ImageView(v.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        val iconBox = FrameLayout(v.context)
        val initials = tv("", 28f, MUTED, 700).apply { gravity = Gravity.CENTER; letterSpacing = 0.04f }
        val icon = ImageView(v.context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val tagV = tv("", 12f, TEXT, 500).apply {
            maxLines = 1
            setPadding(8.dp, 4.dp, 8.dp, 4.dp)
            background = pillBg()
        }
        val name = tv("", titleSp(), TEXT, 800).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            letterSpacing = -0.02f
            setLineSpacing(0f, 1.05f)
        }
        val hoursV = tv("", 16f, TEXT, 600).apply { maxLines = 1 }
        val lastV = tv("", 16f, TEXT, 600).apply { maxLines = 1 }

        // чипы
        val dotDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(RED); setSize(6.dp, 6.dp) }
        val prof = tv("", 12f, TEXT, 600).apply {
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = 6.dp
            setPadding(10.dp, 5.dp, 10.dp, 5.dp)
            background = pillBg()
        }
        val atmosBox = LinearLayout(v.context)
        val atmosImg = ImageView(v.context)
        val atmosTxt = tv("DOLBY ATMOS", 11f, ATMOS_OFF, 700).apply { letterSpacing = 0.08f; maxLines = 1 }
        val pingBox = LinearLayout(v.context)
        val pingImg = ImageView(v.context)
        val pingTag = tv("", 9f, MUTED, 700).apply { maxLines = 1 }
        val pingVal = tv("", 12f, TEXT, 600).apply { maxLines = 1; minWidth = 42.dp }
        val ping = PingChip(pingImg, pingTag, pingVal)

        val btnPlay = LinearLayout(v.context).apply {
            gravity = Gravity.CENTER
            background = ripple(RED, 14)
            addView(ImageView(v.context).apply { setImageDrawable(AuraIcons.play(14f, Color.WHITE)) }, ll(WC, WC))
            addView(tv("Играть", 16f, Color.WHITE, 700).apply { letterSpacing = 0.02f }, ll(WC, WC).apply { marginStart = 10.dp })
            setOnClickListener { items.getOrNull(bindingAdapterPosition)?.let { launchGame(it.pkg) } }
        }
        val cfg = FrameLayout(v.context).apply {
            background = cfgBg(false)
            addView(
                ImageView(v.context).apply { setImageDrawable(AuraIcons.settings(20f, TEXT)) },
                FrameLayout.LayoutParams(20.dp, 20.dp, Gravity.CENTER)
            )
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
            v.addView(hero, FrameLayout.LayoutParams(MP, MP))
            v.addView(View(v.context).apply { background = slideScrim() }, FrameLayout.LayoutParams(MP, MP))

            // иконка игры (.gicon): 20dp скругление, градиент 145°, рамка rgba(255,255,255,.15)
            val sz = iconSizePx()
            iconBox.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1B1B22.toInt(), CARD)
            ).apply { cornerRadius = 20.dp.toFloat() }
            iconBox.foreground = bg(0, 20, 1, 0x26FFFFFF)
            iconBox.clipToOutline = true
            iconBox.outlineProvider = roundOutline(20)
            iconBox.addView(initials, FrameLayout.LayoutParams(WC, WC, Gravity.CENTER))
            iconBox.addView(icon, FrameLayout.LayoutParams(MP, MP))

            val lcol = LinearLayout(v.context).apply {
                orientation = LinearLayout.VERTICAL
                addView(iconBox, ll(sz, sz))
                addView(tagV, ll(WC, WC).apply { topMargin = 8.dp })
            }
            val stats = LinearLayout(v.context).apply {
                addView(stat(hoursV, "Наиграно"))
                addView(stat(lastV, "Последний запуск"), mlp(24))
            }
            val info = LinearLayout(v.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = sz
                addView(name, ll(MP, WC))
                addView(stats, lpTop(8))
            }
            val row2 = LinearLayout(v.context).apply {
                gravity = Gravity.TOP
                addView(lcol, ll(WC, WC))
                addView(info, ll(0, WC, 1f).apply { marginStart = 16.dp })
            }

            // DOLBY ATMOS
            atmosBox.apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(10.dp, 4.dp, 10.dp, 4.dp)
                background = pillBg()
                addView(atmosImg, ll(22.dp, 14.dp))
                addView(atmosTxt, ll(WC, WC).apply { marginStart = 7.dp })
            }
            // пинг
            pingBox.apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(10.dp, 5.dp, 10.dp, 5.dp)
                background = pillBg()
                addView(pingImg, ll(16.dp, 16.dp))
                addView(pingTag, ll(WC, WC).apply { marginStart = 3.dp })
                addView(pingVal, ll(WC, WC).apply { marginStart = 6.dp })
            }

            val chips = LinearLayout(v.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(prof)
                addView(atmosBox, mlp(6))
                addView(pingBox, mlp(6))
            }
            val actions = LinearLayout(v.context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(btnPlay, ll(0, 52.dp, 1f))
                addView(cfg, ll(52.dp, 52.dp).apply { marginStart = 12.dp })
            }
            val bottom = LinearLayout(v.context).apply {
                orientation = LinearLayout.VERTICAL
                addView(chips, ll(MP, WC))
                addView(actions, lpTop(10))
            }

            val content = LinearLayout(v.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(20.dp, 38.dp, 20.dp, 14.dp)
                addView(row2, ll(MP, WC))
                addView(View(v.context), ll(MP, 0, 1f))
                addView(bottom, ll(MP, WC))
            }
            val cw = 540.dp.coerceAtMost(resources.displayMetrics.widthPixels)
            v.addView(content, FrameLayout.LayoutParams(cw, MP, Gravity.START))

            pingChips.add(ping)
            cfgViews.add(cfg)
            holders.add(this)
        }

        fun paintAtmos(on: Boolean) {
            val c = if (on) Color.WHITE else ATMOS_OFF
            atmosImg.setImageDrawable(AuraIcons.atmos(22f, c))
            atmosTxt.setTextColor(c)
            atmosBox.background = pillBg(if (on) 0x99FFFFFF.toInt() else LINE)
        }
    }

    private inner class GameAdapter : RecyclerView.Adapter<H>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = H(FrameLayout(this@MainActivity))
        override fun getItemCount() = items.size

        override fun onBindViewHolder(h: H, i: Int) {
            val g = items[i]
            val d = runCatching { packageManager.getApplicationIcon(g.pkg) }.getOrNull()
            h.icon.setImageDrawable(d)
            h.icon.visibility = if (d == null) View.GONE else View.VISIBLE
            h.initials.text = g.name.split(Regex("[\\s:]+")).filter { it.isNotEmpty() }.take(2)
                .joinToString("") { it.first().uppercase() }

            val c = iconColors.getOrPut(g.pkg) { d?.let { dominant(it) } ?: RED }
            h.bgV.background = slideBg(c)

            // фон: настоящий арт/скриншот (iTunes, кэш) → иначе мягкий градиент по цвету иконки
            val same = h.boundPkg == g.pkg
            h.boundPkg = g.pkg
            val real = heroCache.get(g.pkg)
            if (real != null) {
                if (!(same && h.heroReal)) showHero(h, real, 1f, true)
            } else {
                if (!same || h.heroReal || h.hero.drawable == null) {
                    val art = artCache[g.pkg] ?: d?.let { blurredArt(it).also { b -> artCache[g.pkg] = b } }
                    if (art != null) showHero(h, art, 0.5f, false)
                    else { h.hero.setImageDrawable(null); h.heroReal = false }
                }
                fetchHero(g)
            }

            h.name.text = g.name
            h.tagV.text = g.tag
            h.hoursV.text = fmtHours(g.usageMs)
            h.lastV.text = g.lastPlayed

            val p = PrefsStore.getProfile(g.pkg)
            val modeTxt = "${p.bright}% • ${modeLabel(p.mode)}"
            if (p.dnd) {
                h.prof.text = "DND • $modeTxt"
                h.prof.setCompoundDrawablesWithIntrinsicBounds(h.dotDrawable, null, null, null)
            } else {
                h.prof.text = modeTxt
                h.prof.setCompoundDrawables(null, null, null, null)
            }

            h.paintAtmos(p.atmos)
            h.atmosBox.setOnClickListener {
                val pr = PrefsStore.getProfile(g.pkg)
                pr.atmos = !pr.atmos
                PrefsStore.saveProfile(g.pkg, pr)
                h.paintAtmos(pr.atmos)
            }
            stylePing(h.ping)
            h.cfg.background = cfgBg(panel.visibility == View.VISIBLE)
        }
    }

    // ====================================================== первый запуск: автопоиск игр
    /**
     * Если список игр пуст (первый запуск), добавляет установленные приложения с категорией CATEGORY_GAME,
     * флагом isGame и популярные игры — главный экран открывается сразу с играми.
     * @return сколько игр добавлено
     */
    @Suppress("DEPRECATION")
    private fun seedGames(): Int {
        if (PrefsStore.getGames().isNotEmpty()) return 0
        if (uiPrefs.getBoolean("seeded", false)) return 0
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchable = runCatching {
            pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.toSet()
        }.getOrDefault(emptySet())

        val found = ArrayList<Pair<String, String>>()
        for (pkg in launchable) {
            if (pkg == packageName || pkg in SEED_SKIP) continue
            val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: continue
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            if (isSystem) continue
            val legacyGame = (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            val isGame = ai.category == ApplicationInfo.CATEGORY_GAME || legacyGame || pkg in POPULAR_GAMES
            if (!isGame) continue
            val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg)
            found.add(label to pkg)
        }
        found.sortBy { it.first.lowercase() }
        val take = found.take(40)
        take.forEach { PrefsStore.addGame(it.second) }
        if (take.isNotEmpty()) uiPrefs.edit().putBoolean("seeded", true).apply()
        return take.size
    }

    // ====================================================== интро
    private fun showIntro() {
        val v = IntroView(this).apply {
            isClickable = true
            isFocusable = true
        }
        intro = v
        root.addView(v, FrameLayout.LayoutParams(MP, MP))
        v.start {
            v.animate().alpha(0f).setDuration(450).withEndAction {
                root.removeView(v)
                if (intro === v) intro = null
            }.start()
        }
    }

    // ====================================================== арт игр (iTunes Search API + кэш)
    private fun showHero(h: H, bmp: Bitmap, a: Float, real: Boolean) {
        // настоящий арт плавно проявляется поверх временного градиента, без «моргания» через ноль
        val startA = if (real && h.hero.drawable != null) h.hero.alpha else 0f
        h.hero.setImageBitmap(bmp)
        h.heroReal = real
        h.hero.animate().cancel()
        h.hero.alpha = startA
        h.hero.animate().alpha(a).setDuration(600).start()
    }

    private fun fetchHero(g: GameItem) {
        val key = g.pkg
        if (heroCache.get(key) != null || !artPending.add(key)) return
        val name = g.name
        val started = runCatching {
            artExec.execute {
                val bmp = runCatching { loadHeroBlocking(key, name) }.getOrNull()
                runOnUiThread {
                    artPending.remove(key)
                    if (bmp != null && !isDestroyed) {
                        heroCache.put(key, bmp)
                        holders.forEach { h ->
                            if (h.boundPkg == key && !h.heroReal) showHero(h, bmp, 1f, true)
                        }
                    }
                }
            }
        }.isSuccess
        if (!started) artPending.remove(key)
    }

    /** Диск → сеть. Вызывается только из фонового потока. */
    private fun loadHeroBlocking(key: String, name: String): Bitmap? {
        val dir = File(cacheDir, "art").apply { mkdirs() }
        val img = File(dir, "$key.img")
        val none = File(dir, "$key.none")

        if (img.exists() && img.length() > 0) {
            val d = decodeSampled(img.readBytes())
            if (d != null) return d
            img.delete()
        }
        if (none.exists() && System.currentTimeMillis() - none.lastModified() < 3L * 24 * 3600 * 1000) return null

        val api = "https://itunes.apple.com/search?entity=software&limit=1&term=" + URLEncoder.encode(name, "UTF-8")
        val json = httpGet(api, 6000)?.toString(Charsets.UTF_8) ?: return null   // нет сети — не помечаем «нет арта»
        val r = JSONObject(json).optJSONArray("results")?.optJSONObject(0)
        val shot: String? = r?.let { o ->
            val a = o.optJSONArray("screenshotUrls")
            val b = o.optJSONArray("ipadScreenshotUrls")
            val arr = if (a != null && a.length() > 0) a else b
            if (arr != null && arr.length() > 0) arr.optString(0) else null
        }
        if (shot.isNullOrEmpty()) {
            runCatching { none.writeText("1"); none.setLastModified(System.currentTimeMillis()) }
            return null
        }
        val url = shot.replace(Regex("/\\d+x\\d+bb\\."), "/1920x1080bb.")
        val bytes = httpGet(url, 10000) ?: return null
        val bmp = decodeSampled(bytes) ?: return null
        runCatching { img.writeBytes(bytes) }
        return bmp
    }

    private fun httpGet(u: String, timeoutMs: Int): ByteArray? {
        var c: HttpURLConnection? = null
        return try {
            val conn = URL(u).openConnection() as HttpURLConnection
            c = conn
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "AuraBlackday/1.0")
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                null
            } else {
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var tooBig = false
                conn.inputStream.use { ins ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > 6_000_000) { tooBig = true; break }
                    }
                }
                if (tooBig) null else out.toByteArray()
            }
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }

    private fun decodeSampled(b: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= 1280 && o.outHeight / (sample * 2) >= 720) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(b, 0, b.size, o2)
    }

    // ====================================================== play
    private fun launchGame(pkg: String) {
        val p = PrefsStore.getProfile(pkg)
        val miss = mutableListOf<String>()
        if (!SystemControllers.setBrightness(this, p.bright)) miss += "яркость"
        runCatching { SystemControllers.setMediaVolume(this, p.sound) }
        if (p.dnd && !SystemControllers.setDnd(this, true)) miss += "DND"
        if (miss.isNotEmpty()) toast("Нет доступа: ${miss.joinToString()} — настройки → Разрешения")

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
        if (pos in items.indices) gameAdapter.notifyItemChanged(pos)
    }

    private fun knob(parent: LinearLayout, label: String, color: Int, gap: Int, onChange: (Int) -> Unit): Pair<Knob, TextView> {
        val v = tv("0%", 28f, color, 800)
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(tv(label, 13f, MUTED, 700), ll(0, WC, 1f))
            addView(v)
        }
        val k = Knob(this, color) { p ->
            v.text = "$p%"
            onChange(p)
        }
        parent.addView(head, ll(MP, WC).apply { topMargin = gap.dp })
        parent.addView(k, ll(MP, 38.dp))
        return k to v
    }

    private fun paintSeg() {
        PerfMode.values().forEachIndexed { i, m ->
            val t = pSeg.getOrNull(i) ?: return@forEachIndexed
            val sel = m == pProf.mode
            t.background = if (sel) bg(modeColor(m), 10) else null
            t.setTextColor(if (sel) Color.WHITE else MUTED)
            t.typeface = tf(if (sel) 700 else 600)
        }
    }

    private fun mini(t: String, onClick: () -> Unit) =
        tv(t, 13f, TEXT, 600).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(8.dp, 0, 8.dp, 0)
            background = ripple(Color.BLACK, 12, 1, LINE)
            setOnClickListener { onClick() }
        }

    private fun panelBg(): Drawable = LayerDrawable(
        arrayOf(
            bg(0xFF0B0B0F.toInt(), 16),
            grad(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0x12FFFFFF, 0x00FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.45f, 1f)
            ).apply { cornerRadius = 16.dp.toFloat() },
            bg(0, 16, 1, 0x24FFFFFF)
        )
    )

    /** Ширина панели «Профиль игры»: ~500dp, но не больше 65% ширины экрана (как v5 в HTML). */
    private fun panelWidthPx(): Int {
        val w = resources.displayMetrics.widthPixels
        val target = minOf(500.dp, (w * 0.65f).toInt())
        return target.coerceAtLeast(minOf(340.dp, w - 60.dp)).coerceAtMost(w - 60.dp)
    }

    private fun buildPanel(): ScrollView {
        val pw = panelWidthPx()
        val twoCols = pw >= 340.dp
        val btnRow = pw >= 470.dp
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 14.dp, 16.dp, 14.dp)
        }

        // заголовок: «Профиль игры» + название, кнопка ×
        pTitle = tv("", 12f, MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv("Профиль игры", 17f, Color.WHITE, 700))
            addView(pTitle)
        }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(titles, ll(0, WC, 1f))
            addView(tv("×", 17f, TEXT).apply {
                gravity = Gravity.CENTER
                background = bg(Color.BLACK, 12, 1, LINE)
                setOnClickListener { closePanel() }
            }, ll(32.dp, 32.dp).apply { marginStart = 8.dp })
        })

        // ---- левая колонка: DND, режим, кнопки ----
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        pDnd = Sw(this).apply { onToggle = { c -> edit { it.dnd = c } } }
        left.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12.dp, 9.dp, 12.dp, 9.dp)
            background = bg(0x0DFFFFFF, 14, 1, 0x14FFFFFF)
            addView(tv("Не беспокоить (DND)", 14f, TEXT, 600), ll(0, WC, 1f))
            addView(pDnd, ll(44.dp, 26.dp))
        }, ll(MP, WC))

        left.addView(tv("Режим", 11f, MUTED, 700).apply { letterSpacing = 0.06f }, lpTop(12))
        val seg = LinearLayout(this).apply {
            background = bg(Color.BLACK, 12, 1, LINE)
            setPadding(3.dp, 3.dp, 3.dp, 3.dp)
        }
        PerfMode.values().forEachIndexed { i, m ->
            val t = tv(modeLabel(m), 13f, MUTED, 600).apply {
                gravity = Gravity.CENTER
                setOnClickListener { edit { it.mode = m }; paintSeg() }
            }
            pSeg.add(t)
            seg.addView(t, ll(0, 36.dp, 1f).apply { if (i > 0) marginStart = 5.dp })
        }
        left.addView(seg, lpTop(4))

        val btns = LinearLayout(this).apply {
            orientation = if (btnRow) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        if (btnRow) {
            btns.addView(mini("+ Добавить игру") { showAddGame() }, ll(0, 38.dp, 1f))
            btns.addView(mini("Разрешения") { showPermissions() }, ll(0, 38.dp, 1f).apply { marginStart = 6.dp })
        } else {
            btns.addView(mini("+ Добавить игру") { showAddGame() }, ll(MP, 38.dp))
            btns.addView(mini("Разрешения") { showPermissions() }, ll(MP, 38.dp).apply { topMargin = 6.dp })
        }
        left.addView(btns, lpTop(12))

        left.addView(tv("Убрать игру из списка", 12f, MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, 10.dp, 0, 4.dp)
            setOnClickListener {
                if (pPkg.isNotEmpty()) {
                    PrefsStore.removeGame(pPkg)
                    hidePanel()
                    refresh(null)
                }
            }
        }, ll(MP, WC))

        // ---- правая колонка: крупные слайдеры ----
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14.dp, 10.dp, 14.dp, 14.dp)
            background = bg(0x0AFFFFFF, 16, 1, 0x14FFFFFF)
        }
        knob(right, "Яркость", AMBER, 0) { p -> edit { it.bright = p } }.let { pBright = it.first; pBrightV = it.second }
        knob(right, "Звук медиа", SKY, 14) { p -> edit { it.sound = p } }.let { pSound = it.first; pSoundV = it.second }

        val body = LinearLayout(this).apply {
            orientation = if (twoCols) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        if (twoCols) {
            body.addView(left, ll(0, WC, 1f))
            body.addView(right, ll(0, MP, 1f).apply { marginStart = 12.dp })
        } else {
            body.addView(left, ll(MP, WC))
            body.addView(right, ll(MP, WC).apply { topMargin = 10.dp })
        }
        col.addView(body, lpTop(12))

        val maxH = (resources.displayMetrics.heightPixels - 64.dp).coerceAtLeast(160.dp)
        return CappedScroll(this, maxH).apply {
            background = panelBg()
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
        pDnd.set(pProf.dnd, false)
        pBright.value = pProf.bright; pBrightV.text = "${pProf.bright}%"
        pSound.value = pProf.sound; pSoundV.text = "${pProf.sound}%"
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
    private class CappedScroll(c: Context, val maxH: Int) : ScrollView(c) {
        override fun onMeasure(w: Int, h: Int) =
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }

    private fun openSettings(i: Intent) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { toast("Не удалось открыть настройки") }
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun showPermissions() {
        val uri = Uri.parse("package:$packageName")
        val nm = getSystemService(NotificationManager::class.java)
        val battOk = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val capOn = MediaProjectionService.active
        val listenerOk = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        val phoneOk = granted(Manifest.permission.ANSWER_PHONE_CALLS) && granted(Manifest.permission.READ_PHONE_STATE)
        val micOk = granted(Manifest.permission.RECORD_AUDIO)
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
            Perm("Доступ к уведомлениям (для бегущей строки)", listenerOk) {
                openSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            Perm("Звонки: сброс входящих (ANSWER_PHONE_CALLS)" + if (Build.VERSION.SDK_INT < 28) " — Android 9+" else "", phoneOk) {
                if (phoneOk) openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                else permLauncher.launch(arrayOf(Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_PHONE_STATE))
            },
            Perm("Микрофон (RECORD_AUDIO)", micOk) {
                if (micOk) openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                else permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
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
            addView(tv("Разрешения", 17f, Color.WHITE, 700))
            addView(tv("Нажмите на пункт, чтобы открыть системные настройки", 12f, MUTED), lpTop(4))
            addView(CappedScroll(context, maxH).apply {
                isVerticalScrollBarEnabled = false
                addView(listCol)
            }, lpTop(4))
        }
        val dlg = dialog(col, 420)
        list.forEach { p ->
            listCol.addView(tv((if (p.ok) "✓  " else "✕  ") + p.label, 14f, if (p.ok) C_ECO else Color.WHITE, 700).apply {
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
                    addView(tv("", 14f, Color.WHITE, 700).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(tv("", 11f, MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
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
        col.addView(tv("Добавить игру", 17f, Color.WHITE, 700))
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

// ==========================================================================
//  Векторная иконка в стиле AURA (сетка 24x24, скруглённые линии) — без эмодзи
// ==========================================================================
private class VecIcon(
    private val sizeDp: Float,
    color: Int,
    private val sw: Float,
    vararg parts: Pair<String, Boolean>
) : Drawable() {
    private val paths: List<Pair<Path, Boolean>> = parts.map { PathParser.createPathFromPathData(it.first) to it.second }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = sw
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun px() = (sizeDp * android.content.res.Resources.getSystem().displayMetrics.density).toInt()
    override fun getIntrinsicWidth() = px()
    override fun getIntrinsicHeight() = px()

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        c.save()
        c.translate(b.left.toFloat(), b.top.toFloat())
        c.scale(b.width() / 24f, b.height() / 24f)
        for ((path, fill) in paths) {
            p.style = if (fill) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
            c.drawPath(path, p)
        }
        c.restore()
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf; invalidateSelf() }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

// ==========================================================================
//  Интро 1,3 с: красный «туман» по краям (.fog), AURA загорается белым,
//  BLACKDAY появляется с глитчем (красные/голубые RGB-сдвиги, мерцание, смещение по X).
// ==========================================================================
private class IntroView(ctx: Context) : View(ctx) {
    private var t = 0f
    private var anim: ValueAnimator? = null
    private var cancelled = false
    private val rnd = Random()

    private val auraP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = Color.WHITE
        letterSpacing = 0.30f
    }
    private val blackP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = Color.WHITE
        letterSpacing = 0.50f
    }
    private val fogP = Paint()

    private var fogEdges: Array<LinearGradient> = emptyArray()
    private var fogCorners: Array<RadialGradient> = emptyArray()
    private var auraSize = 0f
    private var blackSize = 0f
    private var auraBase = 0f
    private var blackBase = 0f

    fun start(onEnd: () -> Unit) {
        anim = ValueAnimator.ofFloat(0f, INTRO_MS).apply {
            duration = INTRO_MS.toLong()
            interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { if (!cancelled) onEnd() }
            })
            start()
        }
    }

    fun cancel() {
        cancelled = true
        anim?.cancel()
        anim = null
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w <= 0 || h <= 0) return
        val wf = w.toFloat()
        val hf = h.toFloat()

        // туман: 4 линейных градиента от краёв + 4 радиальных в углах
        val e = 0x8CE11D48.toInt()
        val z = 0x00E11D48
        val ey = hf * 0.40f
        val ex = wf * 0.22f
        fogEdges = arrayOf(
            LinearGradient(0f, 0f, 0f, ey, e, z, Shader.TileMode.CLAMP),
            LinearGradient(0f, hf, 0f, hf - ey, e, z, Shader.TileMode.CLAMP),
            LinearGradient(0f, 0f, ex, 0f, e, z, Shader.TileMode.CLAMP),
            LinearGradient(wf, 0f, wf - ex, 0f, e, z, Shader.TileMode.CLAMP)
        )
        val cr = min(wf, hf) * 0.9f
        val cc = 0x80E11D48.toInt()
        fogCorners = arrayOf(
            RadialGradient(0f, 0f, cr, cc, z, Shader.TileMode.CLAMP),
            RadialGradient(wf, 0f, cr, cc, z, Shader.TileMode.CLAMP),
            RadialGradient(0f, hf, cr, cc, z, Shader.TileMode.CLAMP),
            RadialGradient(wf, hf, cr, cc, z, Shader.TileMode.CLAMP)
        )

        // размеры текста: ширина BLACKDAY = ширине AURA
        auraSize = min(wf * 0.20f, hf * 0.26f)
        auraP.textSize = auraSize
        val aw = textW(auraP, "AURA")
        blackP.textSize = auraSize * 0.4f
        val bw = textW(blackP, "BLACKDAY")
        if (bw > 0f) blackP.textSize = blackP.textSize * (aw / bw)
        blackSize = blackP.textSize

        val capA = auraSize * 0.72f
        val capB = blackSize * 0.72f
        val gap = auraSize * 0.16f
        val block = capA + gap + capB
        val top = (hf - block) / 2f
        auraBase = top + capA
        blackBase = auraBase + gap + capB
    }

    private fun textW(p: Paint, s: String): Float = p.measureText(s) - p.letterSpacing * p.textSize

    private fun textX(p: Paint, s: String): Float = (width - textW(p, s)) / 2f

    private fun smooth(x: Float): Float {
        val k = x.coerceIn(0f, 1f)
        return k * k * (3f - 2f * k)
    }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0 || fogEdges.isEmpty()) return
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawColor(0xFF000000.toInt())

        // ---- fog: появляется за 300 мс и «дышит» ----
        val breathe = 0.80f + 0.20f * sin((t / INTRO_MS * 2.0 * PI).toFloat())
        fogP.alpha = (255f * smooth(t / 300f) * breathe).toInt().coerceIn(0, 255)
        fogP.shader = fogEdges[0]; c.drawRect(0f, 0f, w, h * 0.40f, fogP)
        fogP.shader = fogEdges[1]; c.drawRect(0f, h * 0.60f, w, h, fogP)
        fogP.shader = fogEdges[2]; c.drawRect(0f, 0f, w * 0.22f, h, fogP)
        fogP.shader = fogEdges[3]; c.drawRect(w * 0.78f, 0f, w, h, fogP)
        for (g in fogCorners) { fogP.shader = g; c.drawRect(0f, 0f, w, h, fogP) }
        fogP.shader = null

        // ---- AURA: плавно загорается белым светом ----
        val a = smooth((t - 100f) / 550f)
        if (a > 0f) {
            val pulse = if (t > 650f) 0.9f + 0.1f * sin(((t - 650f) / 160f)) else 1f
            auraP.alpha = (255f * a).toInt().coerceIn(0, 255)
            auraP.setShadowLayer(auraSize * 0.20f * a * pulse + 1f, 0f, 0f, ((a * 235f).toInt() shl 24) or 0xFFFFFF)
            c.drawText("AURA", textX(auraP, "AURA"), auraBase, auraP)
            // второй проход — ядро света
            auraP.setShadowLayer(auraSize * 0.06f * a + 1f, 0f, 0f, ((a * 255f).toInt() shl 24) or 0xFFFFFF)
            c.drawText("AURA", textX(auraP, "AURA"), auraBase, auraP)
        }

        // ---- BLACKDAY: глитч 520–900 мс, затем стабилизация ----
        val gs = 520f
        val ge = 900f
        if (t >= gs) {
            val glitching = t < ge
            rnd.setSeed((t / 38f).toLong() * 7919L + 13L)
            var alpha = 1f
            var dx = 0f
            var split = 0f
            var settle = 0f
            if (glitching) {
                val fl = rnd.nextFloat()
                alpha = if (fl < 0.26f) 0f else if (fl < 0.46f) 0.35f else 1f
                val big = rnd.nextFloat() < 0.5f
                dx = (rnd.nextFloat() - 0.5f) * 2f * blackSize * (if (big) 0.55f else 0.14f)
                split = blackSize * (0.10f + 0.22f * rnd.nextFloat())
            } else {
                settle = ((t - ge) / 240f).coerceIn(0f, 1f)
                split = blackSize * 0.10f * (1f - settle)
            }
            if (alpha > 0f) {
                val x = textX(blackP, "BLACKDAY") + dx
                val ia = (255f * alpha).toInt().coerceIn(0, 255)
                blackP.setShadowLayer(0f, 0f, 0f, 0)

                if (split > 0.5f) {
                    blackP.color = 0xFFFF1744.toInt()
                    blackP.alpha = (ia * 0.85f).toInt()
                    c.drawText("BLACKDAY", x - split, blackBase, blackP)
                    blackP.color = 0xFF00E5FF.toInt()
                    blackP.alpha = (ia * 0.85f).toInt()
                    c.drawText("BLACKDAY", x + split, blackBase, blackP)
                }

                // основной слой: белый в глитче → фирменный красный после стабилизации
                blackP.color = blend(Color.WHITE, RED, settle)
                blackP.alpha = ia
                if (settle > 0f) blackP.setShadowLayer(blackSize * 0.28f * settle, 0f, 0f, 0xAAE11D48.toInt())
                c.drawText("BLACKDAY", x, blackBase, blackP)
                blackP.setShadowLayer(0f, 0f, 0f, 0)

                // горизонтальный «разрыв» кадра
                if (glitching && rnd.nextFloat() < 0.65f) {
                    val by = blackBase - blackSize * 0.75f + rnd.nextFloat() * blackSize * 0.5f
                    val bh = blackSize * (0.12f + 0.2f * rnd.nextFloat())
                    val sh = (rnd.nextFloat() - 0.5f) * blackSize * 1.1f
                    c.save()
                    c.clipRect(0f, by, w, by + bh)
                    blackP.color = 0xFF00E5FF.toInt()
                    blackP.alpha = ia
                    c.drawText("BLACKDAY", x + sh + split, blackBase, blackP)
                    blackP.color = Color.WHITE
                    blackP.alpha = ia
                    c.drawText("BLACKDAY", x + sh, blackBase, blackP)
                    c.restore()
                }
                blackP.alpha = 255
            }
        }
    }

    private fun blend(a: Int, b: Int, k: Float): Int {
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        return Color.rgb(r, g, bl)
    }
}
