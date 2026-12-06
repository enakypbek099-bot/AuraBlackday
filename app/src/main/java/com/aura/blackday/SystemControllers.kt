package com.aura.blackday

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings

object SystemControllers {

    private var eq: Equalizer? = null

    /** @return false, если нет разрешения WRITE_SETTINGS (его выдаёт пользователь в системных настройках) */
    fun setBrightness(ctx: Context, percent: Int): Boolean {
        if (!Settings.System.canWrite(ctx)) return false
        val v = (percent.coerceIn(0, 100) * 255 / 100).coerceAtLeast(1)
        val cr = ctx.contentResolver
        return runCatching {
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, v)
        }.isSuccess
    }

    fun setMediaVolume(ctx: Context, percent: Int) {
        val am = ctx.getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, percent.coerceIn(0, 100) * max / 100, 0)
    }

    /** @return false, если нет доступа к режиму «Не беспокоить» */
    fun setDnd(ctx: Context, on: Boolean): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) return false
        nm.setInterruptionFilter(
            if (on) NotificationManager.INTERRUPTION_FILTER_ALARMS
            else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        return true
    }

    /** Эквалайзер «шаги»: буст 2.5–4 кГц, срез басов (<250 Гц). */
    fun setStepsEq(on: Boolean): Boolean {
        if (!on) {
            runCatching { eq?.enabled = false; eq?.release() }
            eq = null
            return true
        }
        return runCatching {
            val e = eq ?: Equalizer(0, 0).also { eq = it }
            val lo = e.bandLevelRange[0]
            val hi = e.bandLevelRange[1]
            for (b in 0 until e.numberOfBands) {
                val r = e.getBandFreqRange(b.toShort())   // миллигерцы
                val center = e.getCenterFreq(b.toShort())
                val level = when {
                    r[0] < 4_000_000 && r[1] > 2_500_000 -> minOf(hi.toInt(), 800)
                    center < 250_000 -> maxOf(lo.toInt(), -800)
                    else -> 0
                }
                e.setBandLevel(b.toShort(), level.toShort())
            }
            e.enabled = true
        }.isSuccess.also { if (!it) { runCatching { eq?.release() }; eq = null } }
    }

    /** @return Pair(заряд %, температура °C) */
    fun getBatteryInfo(ctx: Context): Pair<Int, Float> {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return 0 to 0f
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        return (level * 100 / scale) to temp
    }

    fun openInternetPanel(ctx: Context) {
        val action = if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY
        else Settings.ACTION_WIFI_SETTINGS
        ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * До Android 13 переключает Bluetooth напрямую, на 13+ система это запрещает
     * обычным приложениям, поэтому открываются настройки Bluetooth.
     * @return true, если переключено напрямую
     */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun toggleBluetooth(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) {
            val ok = runCatching {
                val a = ctx.getSystemService(BluetoothManager::class.java).adapter ?: return@runCatching false
                if (a.isEnabled) a.disable() else a.enable()
            }.getOrDefault(false)
            if (ok) return true
        }
        ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return false
    }
}
