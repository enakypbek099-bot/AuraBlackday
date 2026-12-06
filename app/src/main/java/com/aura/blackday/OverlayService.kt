package com.aura.blackday

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.*
import android.view.WindowManager.LayoutParams.*
import android.webkit.*
import android.widget.Button
import android.widget.FrameLayout
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var tabLp: WindowManager.LayoutParams
    private var tab: View? = null
    private var web: WebView? = null
    private var cross: CrosshairView? = null
    private var filter: View? = null
    private var lock: View? = null
    private var cockpitOpen = false

    private val NT = FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCHABLE
    private val FULL = FLAG_LAYOUT_IN_SCREEN or FLAG_LAYOUT_NO_LIMITS

    private fun Int.dp() = (this * resources.displayMetrics.density).toInt()
    private fun sw() = resources.displayMetrics.widthPixels
    private fun sh() = resources.displayMetrics.heightPixels
    private fun lp(w: Int, h: Int, f: Int) =
        WindowManager.LayoutParams(w, h, TYPE_APPLICATION_OVERLAY, f, PixelFormat.TRANSLUCENT)

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("aura_overlay", "AURA Overlay", NotificationManager.IMPORTANCE_LOW)
        )
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, "aura_overlay")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("AURA Blackday")
            .setContentText("Оверлей активен")
            .setContentIntent(pi).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)

        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        wm = getSystemService(WindowManager::class.java)
        addTab()
    }

    override fun onDestroy() {
        if (::wm.isInitialized) {
            listOfNotNull(tab, cross, filter, lock, web.takeIf { cockpitOpen })
                .forEach { runCatching { wm.removeViewImmediate(it) } }
        }
        web?.destroy()
        super.onDestroy()
    }

    // ---------- gtab ----------
    private fun styleTab(v: View, right: Boolean) {
        val r = 9.dp().toFloat()
        v.background = GradientDrawable().apply {
            setColor(0xCC00E5FF.toInt())
            cornerRadii = if (right) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            else floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addTab() {
        val w = 18.dp(); val h = 80.dp()
        val v = View(this)
        tabLp = lp(w, h, FLAG_NOT_FOCUSABLE or FLAG_LAYOUT_NO_LIMITS).apply {
            gravity = Gravity.TOP or Gravity.START
            x = sw() - w; y = sh() / 3
        }
        styleTab(v, true)
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = tabLp.x; sy = tabLp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val mx = e.rawX - dx; val my = e.rawY - dy
                    if (abs(mx) > 8.dp() || abs(my) > 8.dp()) moved = true
                    if (moved) {
                        tabLp.x = (sx + mx).toInt().coerceIn(0, sw() - w)
                        tabLp.y = (sy + my).toInt().coerceIn(0, sh() - h)
                        wm.updateViewLayout(v, tabLp)
                    }
                }
                MotionEvent.ACTION_UP ->
                    if (!moved) { if (cockpitOpen) closeCockpitUi() else openCockpit() }
                    else {
                        val right = tabLp.x + w / 2 > sw() / 2
                        tabLp.x = if (right) sw() - w else 0
                        styleTab(v, right)
                        wm.updateViewLayout(v, tabLp)
                    }
            }
            true
        }
        wm.addView(v, tabLp)
        tab = v
    }

    // ---------- cockpit ----------
    @SuppressLint("SetJavaScriptEnabled")
    private fun openCockpit() {
        if (cockpitOpen) return
        val v = web ?: WebView(this).apply {
            setBackgroundColor(0)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                mediaPlaybackRequiresUserGesture = false
            }
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(r: PermissionRequest) { ui.post { r.grant(r.resources) } }
            }
            addJavascriptInterface(OverlayBridge(), "OverlayBridge")
            loadUrl("file:///android_asset/index.html?overlay=1")
        }.also { web = it }
        wm.addView(v, lp(MATCH_PARENT, MATCH_PARENT, FULL))
        v.onResume()
        tab?.visibility = View.GONE
        cockpitOpen = true
    }

    private fun closeCockpitUi() {
        if (!cockpitOpen) return
        web?.let { it.onPause(); wm.removeViewImmediate(it) }
        tab?.visibility = View.VISIBLE
        cockpitOpen = false
    }

    // ---------- crosshair ----------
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

    private fun applyCrosshair(on: Boolean, shape: String, hex: String, size: Int) {
        if (!on) { cross?.let { wm.removeViewImmediate(it) }; cross = null; return }
        val s = size.coerceIn(8, 800)
        val v = cross ?: CrosshairView(this).also { cross = it }
        v.shape = shape
        v.color = runCatching { Color.parseColor(hex) }.getOrDefault(Color.RED)
        v.invalidate()
        val p = (v.layoutParams as? WindowManager.LayoutParams)
            ?: lp(s, s, NT or FLAG_LAYOUT_NO_LIMITS).apply { gravity = Gravity.CENTER }
        p.width = s; p.height = s
        if (v.parent != null) wm.updateViewLayout(v, p) else wm.addView(v, p)
    }

    // ---------- screen filter ----------
    private fun applyFilter(mode: String, brightness: Int) {
        val tint = when (mode) {
            "night" -> 0x4D00FF55
            "shadow" -> 0x30FFD59E
            "therm" -> 0x40FF5500
            "amoled" -> 0x59000000
            else -> 0
        }
        val dim = ((100 - brightness.coerceIn(0, 100)) * 1.78f).toInt() shl 24
        if (tint == 0 && dim == 0) { filter?.let { wm.removeViewImmediate(it) }; filter = null; return }
        val v = filter ?: View(this).also {
            filter = it
            wm.addView(it, lp(MATCH_PARENT, MATCH_PARENT, NT or FULL))
        }
        v.background = LayerDrawable(arrayOf(ColorDrawable(tint), ColorDrawable(dim)))
    }

    // ---------- touch lock ----------
    @SuppressLint("ClickableViewAccessibility")
    private fun applyLock(on: Boolean) {
        if (!on) { lock?.let { wm.removeViewImmediate(it) }; lock = null; return }
        if (lock != null) return
        val f = FrameLayout(this)
        f.setOnTouchListener { _, _ -> true }
        val btn = Button(this).apply {
            text = "🔓 Разблокировать"; textSize = 12f; alpha = 0.7f
            setOnClickListener { applyLock(false) }
        }
        f.addView(btn, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 24.dp() })
        wm.addView(f, lp(MATCH_PARENT, MATCH_PARENT, FLAG_NOT_FOCUSABLE or FULL))
        lock = f
    }

    // ---------- keep awake ----------
    private fun applyAwake(on: Boolean) {
        val t = tab ?: return
        tabLp.flags = if (on) tabLp.flags or FLAG_KEEP_SCREEN_ON else tabLp.flags and FLAG_KEEP_SCREEN_ON.inv()
        wm.updateViewLayout(t, tabLp)
    }

    // ---------- JS bridge ----------
    inner class OverlayBridge {
        @JavascriptInterface fun closeCockpit() { ui.post { closeCockpitUi() } }

        @JavascriptInterface
        fun setCrosshair(enabled: Boolean, shape: String, colorHex: String, sizePx: Int) {
            ui.post { applyCrosshair(enabled, shape, colorHex, sizePx) }
        }

        @JavascriptInterface
        fun setScreenFilter(mode: String, brightness: Int) { ui.post { applyFilter(mode, brightness) } }

        @JavascriptInterface fun setTouchLock(locked: Boolean) { ui.post { applyLock(locked) } }

        @JavascriptInterface fun setKeepAwake(awake: Boolean) { ui.post { applyAwake(awake) } }
    }
}
