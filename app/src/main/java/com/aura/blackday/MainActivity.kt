package com.aura.blackday

import android.Manifest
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
import android.view.Gravity
import android.view.MotionEvent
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
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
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
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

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
        buildUi()
        refresh(null)
        updateBattery()
        refreshQuick()
    }

    override fun onResume() {
        super.onResume()
        tick = 0
        ui.post(ticker)
        refreshQuick()
        loadUsage()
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

    /** Горизонтальный слайдер .knob: дорожка 4dp, заливка цветом, белый бегунок 8x14. */
    private inner class Knob(ctx: Context, tint: Int, private val onChange: (Int) -> Unit) : View(ctx) {
        var value = 0
            set(v) { field = v.coerceIn(0, 100); invalidate() }
        private val trackP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1FFFFFFF }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
        private val thumbP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val rect = RectF()

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), 20.dp)

        override fun onDraw(c: Canvas) {
            val pad = 4.dp.toFloat()
            val x0 = pad
            val x1 = width - pad
            val x = x0 + (x1 - x0) * value / 100f
            val r2 = 2.dp.toFloat()
            rect.set(x0, 8.dp.toFloat(), x1, 12.dp.toFloat())
            c.drawRoundRect(rect, r2, r2, trackP)
            rect.set(x0, 8.dp.toFloat(), x, 12.dp.toFloat())
            c.drawRoundRect(rect, r2, r2, fillP)
            rect.set(x - 4.dp, 3.dp.toFloat(), x + 4.dp, 17.dp.toFloat())
            c.drawRoundRect(rect, 3.dp.toFloat(), 3.dp.toFloat(), thumbP)
        }

        private fun setFrom(x: Float) {
            val pad = 4.dp.toFloat()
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
                270.dp.coerceAtMost(dm.widthPixels - 60.dp),
                WC,
                Gravity.END or Gravity.BOTTOM
            ).apply { marginEnd = 30.dp; bottomMargin = 10.dp }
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

    private fun buildEmpty(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(40.dp, 28.dp, 40.dp, 28.dp)
        background = bg(CARD, 24, 1, LINE)
        addView(tv("🎮", 40f))
        addView(tv("Пока нет игр", 20f, TEXT, 700), lpTop(6).apply { width = WC })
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
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun loadUsage() {
        if (items.isEmpty() || !usageOk()) return
        val pk = items.map { it.pkg }
        Thread {
            val now = System.currentTimeMillis()
            val usm = getSystemService(UsageStatsManager::class.java)
            val agg = runCatching { usm.queryAndAggregateUsageStats(now - 365L * 24 * 3600 * 1000, now) }.getOrNull()
                ?: return@Thread
            val map = HashMap<String, Pair<Long, Long>>()
            pk.forEach { p -> agg[p]?.let { map[p] = it.totalTimeInForeground to it.lastTimeUsed } }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                items = items.map { g ->
                    val u = map[g.pkg]
                    if (u == null) g.copy(usageMs = 0L, lastUsed = 0L, hours = 0, lastPlayed = "—")
                    else g.copy(
                        usageMs = u.first,
                        lastUsed = u.second,
                        hours = (u.first / 3_600_000L).toInt(),
                        lastPlayed = fmtLast(u.second)
                    )
                }
                gameAdapter.notifyDataSetChanged()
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

            // размытый затемнённый арт
            val art = artCache[g.pkg] ?: d?.let { blurredArt(it).also { b -> artCache[g.pkg] = b } }
            if (art != null) {
                h.hero.setImageBitmap(art)
                h.hero.animate().cancel()
                h.hero.alpha = 0f
                h.hero.animate().alpha(0.5f).setDuration(600).start()
            } else {
                h.hero.setImageDrawable(null)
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

    private fun knob(parent: LinearLayout, label: String, color: Int, onChange: (Int) -> Unit): Pair<Knob, TextView> {
        val v = tv("0%", 11f, Color.WHITE, 700)
        val head = LinearLayout(this).apply {
            addView(tv(label, 11f, MUTED, 700), ll(0, WC, 1f))
            addView(v)
        }
        val k = Knob(this, color) { p ->
            v.text = "$p%"
            onChange(p)
        }
        parent.addView(head, ll(MP, WC).apply { topMargin = 4.dp })
        parent.addView(k, ll(MP, 20.dp))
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
        tv(t, 12f, TEXT, 600).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(6.dp, 0, 6.dp, 0)
            background = ripple(Color.BLACK, 10, 1, LINE)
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

    private fun buildPanel(): ScrollView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12.dp, 10.dp, 12.dp, 10.dp)
        }

        // заголовок: «Профиль игры» + название, кнопка ×
        pTitle = tv("", 11f, MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv("Профиль игры", 14f, Color.WHITE, 700))
            addView(pTitle)
        }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(titles, ll(0, WC, 1f))
            addView(tv("×", 14f, TEXT).apply {
                gravity = Gravity.CENTER
                background = bg(Color.BLACK, 10, 1, LINE)
                setOnClickListener { closePanel() }
            }, ll(26.dp, 26.dp).apply { marginStart = 8.dp })
        })

        // Не беспокоить (DND)
        pDnd = Sw(this).apply { onToggle = { c -> edit { it.dnd = c } } }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10.dp, 7.dp, 10.dp, 7.dp)
            background = bg(0x0DFFFFFF, 12, 1, 0x14FFFFFF)
            addView(tv("Не беспокоить (DND)", 12f, TEXT, 600), ll(0, WC, 1f))
            addView(pDnd, ll(44.dp, 26.dp))
        }, lpTop(6))

        // Яркость / Звук медиа
        val knobs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10.dp, 2.dp, 10.dp, 6.dp)
            background = bg(0x0AFFFFFF, 12, 1, 0x14FFFFFF)
        }
        knob(knobs, "Яркость", AMBER) { p -> edit { it.bright = p } }.let { pBright = it.first; pBrightV = it.second }
        knob(knobs, "Звук медиа", SKY) { p -> edit { it.sound = p } }.let { pSound = it.first; pSoundV = it.second }
        col.addView(knobs, lpTop(6))

        // Режим: Эко / Баланс / Турбо
        col.addView(tv("Режим", 10f, TEXT), lpTop(6))
        val seg = LinearLayout(this).apply {
            background = bg(Color.BLACK, 10, 1, LINE)
            setPadding(3.dp, 3.dp, 3.dp, 3.dp)
        }
        PerfMode.values().forEachIndexed { i, m ->
            val t = tv(modeLabel(m), 12f, MUTED, 600).apply {
                gravity = Gravity.CENTER
                setOnClickListener { edit { it.mode = m }; paintSeg() }
            }
            pSeg.add(t)
            seg.addView(t, ll(0, 30.dp, 1f).apply { if (i > 0) marginStart = 5.dp })
        }
        col.addView(seg, lpTop(4))

        // + Добавить игру / Разрешения
        col.addView(LinearLayout(this).apply {
            addView(mini("+ Добавить игру") { showAddGame() }, ll(0, 32.dp, 1f))
            addView(mini("Разрешения") { showPermissions() }, ll(0, 32.dp, 1f).apply { marginStart = 6.dp })
        }, lpTop(6))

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
