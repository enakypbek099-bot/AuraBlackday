package com.aura.blackday

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Прозрачная Activity: показывает системный диалог захвата экрана прямо поверх игры
 * (запускается из оверлея), отдаёт результат в MediaProjectionService и сразу
 * выполняет отложенное действие: скриншот / запись / лупа.
 *
 * Тема в манифесте: @android:style/Theme.Translucent.NoTitleBar
 */
class CapturePermissionActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PENDING = "pending"
        const val EXTRA_FPS = "fps"
        const val EXTRA_ZOOM = "zoom"

        const val PENDING_NONE = ""
        const val PENDING_SCREENSHOT = "screenshot"
        const val PENDING_RECORD = "record"
        const val PENDING_LENS = "lens"

        /**
         * Запуск из OverlayService (или откуда угодно).
         * @param pending одно из PENDING_* — что выполнить сразу после выдачи разрешения
         */
        fun launch(ctx: Context, pending: String = PENDING_NONE, fps: Int = 60, zoom: Int = 2) {
            ctx.startActivity(
                Intent(ctx, CapturePermissionActivity::class.java)
                    .putExtra(EXTRA_PENDING, pending)
                    .putExtra(EXTRA_FPS, fps)
                    .putExtra(EXTRA_ZOOM, zoom)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
            )
        }
    }

    private var pending = PENDING_NONE
    private var fps = 60
    private var zoom = 2

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val data = r.data
            if (r.resultCode == RESULT_OK && data != null) {
                getSharedPreferences("aura_ui", MODE_PRIVATE).edit().putBoolean("capture", true).apply()
                startCaptureService(
                    Intent(this, MediaProjectionService::class.java)
                        .setAction(MediaProjectionService.ACTION_INIT)
                        .putExtra("resultCode", r.resultCode)
                        .putExtra("data", data)
                )
            } else {
                getSharedPreferences("aura_ui", MODE_PRIVATE).edit().putBoolean("capture", false).apply()
                Toast.makeText(this, "Захват экрана не разрешён", Toast.LENGTH_SHORT).show()
            }
            finish()
            overridePendingTransition(0, 0)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        pending = intent.getStringExtra(EXTRA_PENDING) ?: PENDING_NONE
        fps = intent.getIntExtra(EXTRA_FPS, 60)
        zoom = intent.getIntExtra(EXTRA_ZOOM, 2)

        // Пересоздание (поворот и т.п.): диалог уже показан, второй раз не запускаем
        if (savedInstanceState != null) return

        // Разрешение уже есть — просто выполняем действие
        if (MediaProjectionService.active) {
            val a = pendingServiceAction()
            if (a != null) startCaptureService(Intent(this, MediaProjectionService::class.java).setAction(a).also { putPendingExtras(it) })
            finish()
            overridePendingTransition(0, 0)
            return
        }

        requestCapture()
    }

    private fun requestCapture() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val i = runCatching {
            if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else mpm.createScreenCaptureIntent()
        }.getOrNull()
        if (i == null) {
            Toast.makeText(this, "Захват экрана недоступен", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        runCatching { captureLauncher.launch(i) }.onFailure {
            Toast.makeText(this, "Не удалось показать запрос на захват экрана", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    /** Действие сервиса, соответствующее отложенной команде (или null). */
    private fun pendingServiceAction(): String? = when (pending) {
        PENDING_SCREENSHOT -> MediaProjectionService.ACTION_SCREENSHOT
        PENDING_RECORD -> MediaProjectionService.ACTION_RECORD_START
        PENDING_LENS -> MediaProjectionService.ACTION_LENS
        else -> null
    }

    private fun putPendingExtras(i: Intent) {
        i.putExtra("fps", fps)
        i.putExtra("zoom", zoom)
    }

    /** Запускает сервис; для INIT добавляет отложенное действие, чтобы сервис выполнил его сам, как только получит проекцию. */
    private fun startCaptureService(i: Intent) {
        if (i.action == MediaProjectionService.ACTION_INIT) {
            pendingServiceAction()?.let { i.putExtra("pendingAction", it) }
            putPendingExtras(i)
        }
        ContextCompat.startForegroundService(this, i)
    }
}
