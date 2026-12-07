package com.aura.blackday

import android.app.*
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.*
import android.view.WindowManager.LayoutParams.*
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.*

/**
 * Захват экрана: скриншот, запись, лупа.
 * Android 14: один MediaProjection и один VirtualDisplay на сервис; foregroundServiceType=mediaProjection
 * объявляется только после согласия пользователя; registerCallback вызывается до createVirtualDisplay.
 * ACTION_INIT принимает resultCode + data и (опционально) pendingAction/fps/zoom от CapturePermissionActivity.
 */
class MediaProjectionService : Service() {

    companion object {
        const val ACTION_INIT = "com.aura.blackday.CAP_INIT"
        const val ACTION_SCREENSHOT = "com.aura.blackday.CAP_SHOT"
        const val ACTION_RECORD_START = "com.aura.blackday.CAP_REC_START"
        const val ACTION_RECORD_STOP = "com.aura.blackday.CAP_REC_STOP"
        const val ACTION_LENS = "com.aura.blackday.CAP_LENS"
        /** Пауза перед отложенным действием после выдачи разрешения, мс */
        private const val PENDING_DELAY_MS = 600L
        @Volatile var active = false
        @Volatile var recording = false
    }

    private val ui = Handler(Looper.getMainLooper())
    private val cap = HandlerThread("aura-cap").apply { start() }
    private val ch = Handler(cap.looper)
    private lateinit var wm: WindowManager

    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var held: Image? = null
    private var rw = 0
    private var rh = 0

    private var rec: MediaRecorder? = null
    private var recPfd: ParcelFileDescriptor? = null
    private var recUri: Uri? = null

    @Volatile private var pendingShot = false
    @Volatile private var lensZoom = 0
    @Volatile private var lens: LensView? = null
    private var lensBmp: Bitmap? = null
    private var lensBuf: ByteBuffer? = null
    private val lensLock = Any()

    private fun Int.dp() = (this * resources.displayMetrics.density).toInt()
    private fun lp(w: Int, h: Int, f: Int) =
        WindowManager.LayoutParams(w, h, TYPE_APPLICATION_OVERLAY, f, PixelFormat.TRANSLUCENT)
    private fun toast(s: String) { ui.post { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() } }
    private fun ts() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("aura_capture", "AURA Capture", NotificationManager.IMPORTANCE_LOW)
        )
    }

    /**
     * @param asProjection true — объявляем тип mediaProjection (только если проекция уже выдана или идёт ACTION_INIT).
     * Android 14 бросает SecurityException при типе mediaProjection без согласия пользователя,
     * поэтому для «пустых» запусков используем specialUse и тут же останавливаем сервис.
     */
    private fun fg(asProjection: Boolean) {
        val n = NotificationCompat.Builder(this, "aura_capture")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("AURA Blackday")
            .setContentText("Захват экрана")
            .setOngoing(true).build()
        when {
            Build.VERSION.SDK_INT >= 34 -> startForeground(
                2, n,
                if (asProjection) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
            Build.VERSION.SDK_INT >= 29 -> startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            else -> startForeground(2, n)
        }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val a = i?.action
        val canProject = a == ACTION_INIT || projection != null
        try {
            fg(canProject)
        } catch (e: Exception) {
            askPermission(i); stopSelf(); return START_NOT_STICKY
        }
        if (i == null || a == null) { stopSelf(); return START_NOT_STICKY }
        if (a != ACTION_INIT && projection == null) {
            // Проекции нет (сервис был остановлен) — просим разрешение заново прямо поверх игры
            askPermission(i); stopSelf(); return START_NOT_STICKY
        }
        if (a == ACTION_INIT) {
            init(i)
            // Действие, ради которого просили разрешение (скриншот / запись / лупа)
            val pa = i.getStringExtra("pendingAction")
            if (projection != null && pa != null) {
                // небольшая пауза, чтобы системный диалог и прозрачная Activity успели закрыться и не попали в кадр
                ui.postDelayed({ if (projection != null) handle(pa, i) }, PENDING_DELAY_MS)
            }
        } else handle(a, i)
        return START_NOT_STICKY
    }

    private fun handle(a: String, i: Intent) {
        when (a) {
            ACTION_SCREENSHOT -> ch.post { screenshot() }
            ACTION_RECORD_START -> {
                val fps = i.getIntExtra("fps", 60).coerceIn(15, 120)
                ch.post { startRec(fps) }
            }
            ACTION_RECORD_STOP -> ch.post { if (recording) finishRec() }
            ACTION_LENS -> {
                val z = i.getIntExtra("zoom", 0).let { if (it <= 0) 0 else it.coerceIn(2, 3) }
                lensZoom = z
                ui.post { if (z > 0) showLens(z) else hideLens() }
                ch.post { if (z > 0) { if (!recording) attach() } else resume() }
            }
        }
    }

    /** Запускает прозрачную Activity с запросом MediaProjection и передаёт ей отложенное действие. */
    private fun askPermission(i: Intent?) {
        val pending = when (i?.action) {
            ACTION_SCREENSHOT -> CapturePermissionActivity.PENDING_SCREENSHOT
            ACTION_RECORD_START -> CapturePermissionActivity.PENDING_RECORD
            ACTION_LENS -> if ((i?.getIntExtra("zoom", 0) ?: 0) > 0) CapturePermissionActivity.PENDING_LENS else return
            else -> return
        }
        val fps = i?.getIntExtra("fps", 60) ?: 60
        val zoom = i?.getIntExtra("zoom", 2) ?: 2
        ui.post { runCatching { CapturePermissionActivity.launch(this, pending, fps, zoom) } }
    }

    private fun init(i: Intent) {
        if (projection != null) return
        val d: Intent? = if (Build.VERSION.SDK_INT >= 33)
            i.getParcelableExtra("data", Intent::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra("data")
        try {
            val p = getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(i.getIntExtra("resultCode", 0), d!!)
            p.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { ui.post { stopSelf() } }
            }, ui)
            projection = p
            active = true
        } catch (e: Exception) {
            toast("Ошибка захвата: ${e.message}"); stopSelf()
        }
    }

    // ---------- VirtualDisplay (один на проекцию — требование Android 14) ----------
    @Suppress("DEPRECATION")
    private fun attach(): Boolean {
        val p = projection ?: return false
        val dm = DisplayMetrics()
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm)
        val w = dm.widthPixels and 1.inv()
        val h = dm.heightPixels and 1.inv()
        if (reader == null || (!recording && (w != rw || h != rh))) {
            held?.close(); held = null
            val nr = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
            nr.setOnImageAvailableListener({ onFrame(it) }, ch)
            val d = vd
            if (d == null) vd = p.createVirtualDisplay(
                "aura", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                nr.surface, null, null
            ) else { d.resize(w, h, dm.densityDpi); d.surface = nr.surface }
            reader?.close(); reader = nr; rw = w; rh = h
        } else if (!recording) vd?.surface = reader?.surface
        return true
    }

    private fun resume() {
        if (recording) return
        if (lensZoom > 0 || pendingShot) attach()
        else { vd?.surface = null; held?.close(); held = null }
    }

    private fun onFrame(r: ImageReader) {
        val img = r.acquireLatestImage() ?: return
        held?.close(); held = img
        if (pendingShot) { pendingShot = false; saveShot(img); resume() }
    }

    // ---------- MediaStore ----------
    private fun insert(video: Boolean, name: String, mime: String, dir: String): Uri? {
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/AURA Blackday")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val coll = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return contentResolver.insert(coll, cv)
    }

    private fun publish(u: Uri) {
        if (Build.VERSION.SDK_INT >= 29)
            contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    // ---------- Screenshot ----------
    private fun screenshot() {
        if (recording) { toast("Идёт запись — скриншот недоступен"); return }
        val h = held
        if (h != null) { saveShot(h); return }
        pendingShot = true
        attach()
        ch.postDelayed({
            if (pendingShot) { pendingShot = false; toast("Кадр не получен"); resume() }
        }, 2000)
    }

    private fun saveShot(img: Image) {
        try {
            val pl = img.planes[0]
            val padded = Bitmap.createBitmap(pl.rowStride / pl.pixelStride, img.height, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(pl.buffer.duplicate().also { it.rewind() })
            val bmp = Bitmap.createBitmap(padded, 0, 0, img.width, img.height)
            val u = insert(false, "AURA_${ts()}.png", "image/png", Environment.DIRECTORY_PICTURES)
                ?: throw IllegalStateException("insert")
            contentResolver.openOutputStream(u)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            publish(u)
            padded.recycle(); bmp.recycle()
            toast("Скриншот сохранён в Галерею")
        } catch (e: Exception) {
            toast("Ошибка скриншота")
        }
    }

    // ---------- Recording ----------
    private fun startRec(fps: Int) {
        if (recording) return
        if (!attach()) { toast("Нет разрешения на захват экрана"); return }
        held?.close(); held = null
        var u: Uri? = null
        var pfd: ParcelFileDescriptor? = null
        var mr: MediaRecorder? = null
        try {
            u = insert(true, "AURA_${ts()}.mp4", "video/mp4", Environment.DIRECTORY_MOVIES)!!
            pfd = contentResolver.openFileDescriptor(u, "w")!!
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this)
            else @Suppress("DEPRECATION") MediaRecorder()
            mr = r
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setVideoSize(rw, rh)
            r.setVideoFrameRate(fps)
            r.setVideoEncodingBitRate((rw.toLong() * rh * fps / 12).toInt().coerceIn(4_000_000, 30_000_000))
            r.setOutputFile(pfd.fileDescriptor)
            r.prepare()
            vd!!.surface = r.surface
            r.start()
            rec = r; recPfd = pfd; recUri = u
            recording = true
            ui.post { syncLens() }
            toast("Запись началась")
        } catch (e: Exception) {
            runCatching { mr?.release() }
            runCatching { pfd?.close() }
            u?.let { runCatching { contentResolver.delete(it, null, null) } }
            recording = false
            resume()
            toast("Ошибка записи")
        }
    }

    private fun finishRec() {
        recording = false
        vd?.surface = null
        val ok = runCatching { rec?.stop() }.isSuccess
        runCatching { rec?.release() }; rec = null
        runCatching { recPfd?.close() }; recPfd = null
        recUri?.let {
            if (ok) { publish(it); toast("Видео сохранено в Галерею") }
            else runCatching { contentResolver.delete(it, null, null) }
        }
        recUri = null
        ui.post { syncLens() }
        resume()
    }

    // ---------- Lens ----------
    private inner class LensView(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3f; color = 0xFF00E5FF.toInt()
        }
        private val ret = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f; color = 0xCCFF3B30.toInt() }
        private val clip = Path()
        private val dst = RectF()

        /** true на момент кадра: внутри круга ничего не рисуем (виден только внешний обод), чтобы лупа не снимала саму себя. */
        @Volatile var capturing = false

        override fun onDraw(c: Canvas) {
            val r = width / 2f
            if (capturing) {
                c.drawCircle(r, r, r - 1.5f, ring)
                return
            }
            clip.reset(); clip.addCircle(r, r, r - 2f, Path.Direction.CW)
            c.save(); c.clipPath(clip)
            c.drawColor(Color.BLACK)
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            synchronized(lensLock) { lensBmp?.let { c.drawBitmap(it, null, dst, p) } }
            c.restore()
            c.drawCircle(r, r, r - 1.5f, ring)
            c.drawLine(r * 0.5f, r, r * 1.5f, r, ret)
            c.drawLine(r, r * 0.5f, r, r * 1.5f, ret)
        }
    }

    /**
     * Лупа стоит строго по центру экрана (Gravity.CENTER, y = 0) и увеличивает область под собой.
     * Чтобы не было «призрачного» отражения (лупа снимала бы саму себя), каждые ~280 мс на ~80 мс
     * содержимое круга скрывается (остаётся только обод), берётся чистый кадр, и круг рисуется заново.
     */
    private val lensCycle = object : Runnable {
        override fun run() {
            val v = lens ?: return
            if (lensZoom <= 0) return
            if (!recording) {
                v.capturing = true
                v.invalidate()
                ch.postDelayed({
                    val h = held
                    if (h != null && lensZoom > 0) runCatching { updateLens(h) }
                    ui.post { lens?.let { it.capturing = false; it.invalidate() } }
                }, 80)
            }
            ui.postDelayed(this, 280)
        }
    }

    private fun showLens(z: Int) {
        val d = 110.dp()
        val v = lens
        if (v == null) {
            val nv = LensView(this)
            lens = nv
            wm.addView(nv, lp(d, d, FLAG_NOT_FOCUSABLE or FLAG_NOT_TOUCHABLE or FLAG_LAYOUT_NO_LIMITS).apply {
                gravity = Gravity.CENTER; x = 0; y = 0
            })
        } else {
            val p = v.layoutParams as WindowManager.LayoutParams
            p.gravity = Gravity.CENTER; p.x = 0; p.y = 0
            wm.updateViewLayout(v, p)
        }
        syncLens()
        ui.removeCallbacks(lensCycle)
        ui.postDelayed(lensCycle, 150)
    }

    private fun hideLens() {
        ui.removeCallbacks(lensCycle)
        lens?.let { it.capturing = false; runCatching { wm.removeViewImmediate(it) } }
        lens = null
    }
    private fun syncLens() { lens?.visibility = if (recording) View.GONE else View.VISIBLE }

    private fun updateLens(img: Image) {
        val v = lens ?: return
        val z = lensZoom.takeIf { it > 0 } ?: return
        val s = 110.dp() / z
        val pl = img.planes[0]
        val src = pl.buffer; val rs = pl.rowStride; val ps = pl.pixelStride
        val x0 = (img.width - s) / 2; val y0 = (img.height - s) / 2
        val rb = s * ps
        val out = lensBuf?.takeIf { it.capacity() == rb * s }
            ?: ByteBuffer.allocateDirect(rb * s).also { lensBuf = it }
        out.clear()
        for (r in 0 until s) {
            val d = src.duplicate()
            val o = (y0 + r) * rs + x0 * ps
            d.limit(o + rb); d.position(o)
            out.put(d)
        }
        out.rewind()
        synchronized(lensLock) {
            val b = lensBmp?.takeIf { it.width == s }
                ?: Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888).also { lensBmp = it }
            b.copyPixelsFromBuffer(out)
        }
        v.postInvalidate()
    }

    // ---------- Cleanup ----------
    override fun onDestroy() {
        active = false
        recording = false
        hideLens()
        ch.post {
            runCatching { rec?.stop() }
            runCatching { rec?.release() }
            runCatching { recPfd?.close() }
            held?.close()
            vd?.release()
            reader?.close()
            projection?.stop()
        }
        cap.quitSafely()
        super.onDestroy()
    }
}
