package com.aura.blackday

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.NoiseSuppressor
import android.media.audiofx.Virtualizer
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.Display
import androidx.annotation.RequiresApi
import java.util.UUID
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Снимок телеметрии для HUD / тепловизора. */
data class Telemetry(
    /** Заряд батареи, % */
    val batteryPercent: Int,
    /** Температура батареи, °C */
    val tempC: Float,
    val charging: Boolean,
    /** Текущая частота обновления экрана, Гц */
    val refreshHz: Int,
    /** Занято ОЗУ, % */
    val ramPercent: Int,
    val ramUsedMb: Long,
    val ramTotalMb: Long,
    /** PowerManager.THERMAL_STATUS_* (0..6), либо -1, если API < 29 / нет данных */
    val thermalStatus: Int,
    /** Русская подпись теплового статуса */
    val thermalLabel: String
)

/** Итог применения режима Эко / Баланс / Турбо. */
data class PerfResult(
    /** Сколько приложений получили запрос на очистку фоновых процессов */
    val cleaned: Int,
    /** Удалось ли выставить яркость (нужен WRITE_SETTINGS) */
    val brightnessSet: Boolean,
    /** Итоговая яркость, % */
    val brightness: Int,
    /** Готовый текст для тоста */
    val message: String
)

object SystemControllers {

    private val fxLock = Any()
    private val micLock = Any()

    // ======================================================================
    //  Яркость / громкость / DND
    // ======================================================================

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

    // ======================================================================
    //  ATMOS: Virtualizer + BassBoost + LoudnessEnhancer (глобальная сессия 0)
    // ======================================================================

    private var virtualizer: Virtualizer? = null
    private var bassBoost: BassBoost? = null
    private var loudness: LoudnessEnhancer? = null

    @Volatile
    var atmosOn: Boolean = false
        private set

    const val ATMOS_UNSUPPORTED = "Dolby Atmos / 3D не поддерживается системой или для 32-bit аудиопотока"

    /** Есть ли в системе эффект данного типа (AudioEffect.queryEffects). */
    private fun effectSupported(type: UUID): Boolean = runCatching {
        AudioEffect.queryEffects()?.any { it.type == type } == true
    }.getOrDefault(false)

    /**
     * Активен ли сейчас поток, который обходит микшер и глобальные эффекты (сессия 0):
     * USB-ЦАП / Hi-Res с 32-bit (float / PCM 32 / 24 packed) или частотой от 96 кГц, либо прямое (Direct) воспроизведение.
     * Проверка идёт по реальным активным плеерам AudioManager и по возможностям их устройства вывода.
     */
    private fun bypassStreamActive(ctx: Context?): Boolean {
        if (ctx == null || Build.VERSION.SDK_INT < 28) return false
        val am = ctx.getSystemService(AudioManager::class.java) ?: return false
        val cfgs = runCatching { am.activePlaybackConfigurations }.getOrNull().orEmpty()
        return cfgs.any { c ->
            val usage = c.audioAttributes.usage
            if (usage != AudioAttributes.USAGE_MEDIA && usage != AudioAttributes.USAGE_GAME) return@any false
            val d = c.audioDeviceInfo ?: return@any false
            val usb = d.type == AudioDeviceInfo.TYPE_USB_DEVICE || d.type == AudioDeviceInfo.TYPE_USB_HEADSET
            if (!usb) return@any false
            val wide = d.encodings.any {
                it == AudioFormat.ENCODING_PCM_FLOAT ||
                    (Build.VERSION.SDK_INT >= 31 &&
                        (it == AudioFormat.ENCODING_PCM_32BIT || it == AudioFormat.ENCODING_PCM_24BIT_PACKED))
            }
            val hiRate = d.sampleRates.any { it >= 96000 }
            val direct = Build.VERSION.SDK_INT >= 33 && runCatching {
                val f = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(48000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
                AudioManager.getDirectPlaybackSupport(f, c.audioAttributes) != AudioManager.DIRECT_PLAYBACK_NOT_SUPPORTED
            }.getOrDefault(false)
            wide || hiRate || direct
        }
    }

    /**
     * Реальный «объёмный» эффект поверх всего звука системы (audioSession 0): Virtualizer + BassBoost (+ LoudnessEnhancer как бонус).
     * Статус «включено» ставится только если ОБА обязательных эффекта поддерживаются и setEnabled(true) вернул AudioEffect.SUCCESS.
     * @param ctx нужен для проверки активного Hi-Res / 32-bit / Direct потока (без него эта проверка пропускается)
     * @return null — всё включилось; иначе текст ошибки ([ATMOS_UNSUPPORTED]); при on = false всегда null
     */
    fun setAtmos(on: Boolean, ctx: Context? = null): String? = synchronized(fxLock) {
        if (!on) {
            releaseAtmosLocked()
            return@synchronized null
        }
        fun fail(): String? { releaseAtmosLocked(); return ATMOS_UNSUPPORTED }

        if (!effectSupported(AudioEffect.EFFECT_TYPE_VIRTUALIZER) || !effectSupported(AudioEffect.EFFECT_TYPE_BASS_BOOST))
            return@synchronized fail()
        if (bypassStreamActive(ctx)) return@synchronized fail()

        val v = virtualizer ?: runCatching { Virtualizer(0, 0) }.getOrNull()?.also { virtualizer = it }
        val b = bassBoost ?: runCatching { BassBoost(0, 0) }.getOrNull()?.also { bassBoost = it }
        if (v == null || b == null) return@synchronized fail()

        if (Build.VERSION.SDK_INT >= 28) {
            val can = runCatching {
                v.canVirtualize(AudioFormat.CHANNEL_OUT_STEREO, Virtualizer.VIRTUALIZATION_MODE_AUTO)
            }.getOrDefault(true)
            if (!can) return@synchronized fail()
        }

        val vOk = runCatching {
            if (v.strengthSupported) v.setStrength(800.toShort())
            v.setEnabled(true) == AudioEffect.SUCCESS && v.enabled
        }.getOrDefault(false)
        val bOk = runCatching {
            if (b.strengthSupported) b.setStrength(450.toShort())
            b.setEnabled(true) == AudioEffect.SUCCESS && b.enabled
        }.getOrDefault(false)
        if (!vOk || !bOk) return@synchronized fail()

        if (loudness == null) loudness = runCatching { LoudnessEnhancer(0) }.getOrNull()
        loudness?.let { l ->
            runCatching {
                l.setTargetGain(500)   // +5 дБ, мБ
                l.setEnabled(true)
            }
        }

        atmosOn = true
        null
    }

    private fun releaseAtmosLocked() {
        runCatching { virtualizer?.setEnabled(false); virtualizer?.release() }
        runCatching { bassBoost?.setEnabled(false); bassBoost?.release() }
        runCatching { loudness?.setEnabled(false); loudness?.release() }
        virtualizer = null; bassBoost = null; loudness = null
        atmosOn = false
    }

    // ======================================================================
    //  ШАГИ+: Equalizer + DynamicsProcessing (API 28+)
    //  срез ниже 150 Гц, буст 2,5–5 кГц
    // ======================================================================

    private var eq: Equalizer? = null

    @Volatile
    var stepsOn: Boolean = false
        private set

    /** Усиление в мБ по центральной частоте полосы эквалайзера (Гц). */
    private fun stepsGainMb(hz: Int): Int = when {
        hz < 100 -> -1500
        hz < 150 -> -1200
        hz < 300 -> -700
        hz < 1500 -> 0
        hz < 2000 -> 200
        hz < 6000 -> 900      // 2,5–5 кГц и соседние центры грубых 5-полосных эквалайзеров
        hz < 9000 -> 300
        else -> 0
    }

    /**
     * Эквалайзер «шаги»: срез <150 Гц, буст 2,5–5 кГц.
     * Классический Equalizer + (на API 28+) DynamicsProcessing с лимитером, чтобы не клиповало.
     * @return true, если включился хотя бы один из них
     */
    fun setStepsEq(on: Boolean): Boolean = synchronized(fxLock) {
        if (!on) {
            releaseStepsLocked()
            return@synchronized true
        }

        var eqOk = false
        var dpOk = false

        eqOk = runCatching {
            val e = eq ?: Equalizer(0, 0).also { eq = it }
            val lo = e.bandLevelRange[0].toInt()
            val hi = e.bandLevelRange[1].toInt()
            for (b in 0 until e.numberOfBands) {
                val hz = e.getCenterFreq(b.toShort()) / 1000          // миллигерцы → Гц
                e.setBandLevel(b.toShort(), stepsGainMb(hz).coerceIn(lo, hi).toShort())
            }
            e.setEnabled(true) == AudioEffect.SUCCESS
        }.getOrDefault(false)
        if (!eqOk) { runCatching { eq?.release() }; eq = null }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            dpOk = StepsDsp.enable()
        }

        stepsOn = eqOk || dpOk
        stepsOn
    }

    private fun releaseStepsLocked() {
        runCatching { eq?.setEnabled(false); eq?.release() }
        eq = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) StepsDsp.release()
        stepsOn = false
    }

    /** Вынесено в отдельный объект, чтобы класс DynamicsProcessing не грузился на Android 8.x. */
    @RequiresApi(Build.VERSION_CODES.P)
    private object StepsDsp {
        private var dp: DynamicsProcessing? = null

        // верхние границы полос, Гц, и усиление, дБ
        private val cutoffs = floatArrayOf(60f, 150f, 2500f, 3500f, 5000f, 8000f, 20000f)
        private val gains = floatArrayOf(-18f, -12f, 0f, 6f, 7f, 0f, 0f)

        fun enable(): Boolean = runCatching {
            release()
            val n = cutoffs.size
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,                // каналов
                true, n,          // pre-EQ
                false, 0,         // MBC не нужен
                false, 0,         // post-EQ не нужен
                true              // лимитер
            ).build()
            val d = DynamicsProcessing(0, 0, cfg)
            d.setPreEqAllChannelsTo(DynamicsProcessing.Eq(true, true, n))
            for (i in 0 until n) {
                d.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, cutoffs[i], gains[i]))
            }
            d.setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -2f, 0f)
            )
            val ok = d.setEnabled(true) == AudioEffect.SUCCESS
            if (ok) dp = d else d.release()
            ok
        }.getOrDefault(false)

        fun release() {
            runCatching { dp?.setEnabled(false); dp?.release() }
            dp = null
        }
    }

    // ======================================================================
    //  ГОЛОС (0 выкл, 1 Низкий, 2 Высокий, 3 Робот) и МИКРО 3D
    //  Низколатентный AudioRecord → DSP → AudioTrack. Слышно только в наушниках.
    // ======================================================================

    private var mic: MicEngine? = null
    private var voiceMode = 0
    private var mic3On = false

    /** Текст последней ошибки микрофона (на русском) — показать тостом, если set* вернул false. */
    @Volatile
    var micError: String = ""
        private set

    fun hasMicPermission(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Есть ли подключённые наушники (проводные, USB, Bluetooth). Без них микрофон «свистит». */
    fun headphonesConnected(ctx: Context): Boolean {
        val am = ctx.getSystemService(AudioManager::class.java)
        // 3 проводные гарнитуры, 4 проводные наушники, 7 BT SCO, 8 BT A2DP, 11 USB-устройство,
        // 22 USB-гарнитура, 23 слуховой аппарат, 26 BLE-гарнитура
        val types = intArrayOf(3, 4, 7, 8, 11, 22, 23, 26)
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
    }

    /** @return false при ошибке (причина в [micError]); режим при этом сбрасывается. */
    fun setVoice(ctx: Context, mode: Int): Boolean {
        voiceMode = mode.coerceIn(0, 3)
        return syncMic(ctx)
    }

    /** @return false при ошибке (причина в [micError]); режим при этом сбрасывается. */
    fun setMic3(ctx: Context, on: Boolean): Boolean {
        mic3On = on
        return syncMic(ctx)
    }

    private fun syncMic(ctx: Context): Boolean = synchronized(micLock) {
        if (voiceMode == 0 && !mic3On) {
            mic?.stop(); mic = null
            micError = ""
            return@synchronized true
        }
        val e = mic ?: MicEngine().also { mic = it }
        if (e.isRunning) {
            e.updateFlags(voiceMode, mic3On)
            micError = ""
            return@synchronized true
        }

        val err = when {
            !hasMicPermission(ctx) -> "Нет доступа к микрофону — выдайте разрешение в AURA"
            !headphonesConnected(ctx) -> "Подключите наушники — через динамик микрофон будет свистеть"
            else -> e.start(voiceMode, mic3On)
        }
        if (err != null) {
            mic?.stop(); mic = null
            voiceMode = 0; mic3On = false
            micError = err
            return@synchronized false
        }
        micError = ""
        true
    }

    private fun stopMic() = synchronized(micLock) {
        mic?.stop(); mic = null
        voiceMode = 0; mic3On = false
    }

    /** Простой питч-шифтер на двух кроссфейдящих линиях задержки (как в HTML-эталоне). */
    private class PitchShifter(private val window: Int) {
        private val size = 8192
        private val mask = size - 1
        private val buf = FloatArray(size)
        private val hann = FloatArray(1024) { (0.5 - 0.5 * kotlin.math.cos(2.0 * PI * it / 1024.0)).toFloat() }
        private var w = 0
        private var ph = 0f
        @Volatile var ratio = 1f

        fun process(x: Float): Float {
            buf[w] = x
            val inc = (1f - ratio) / window
            var s = 0f
            for (k in 0..1) {
                var p = ph + k * 0.5f
                p -= floor(p)
                val r = w - p * window
                val ri = floor(r).toInt()
                val f = r - ri
                val a = buf[ri and mask]
                val b = buf[(ri + 1) and mask]
                s += (a * (1f - f) + b * f) * hann[(p * 1023f).toInt()]
            }
            ph += inc
            ph -= floor(ph)
            w = (w + 1) and mask
            return s
        }
    }

    private class MicEngine {
        private val rate = 48_000
        private val block = rate / 100          // 10 мс

        @Volatile var voice = 0
        @Volatile var mic3 = false
        @Volatile private var running = false
        private var worker: Thread? = null
        private var agc: AutomaticGainControl? = null

        val isRunning: Boolean get() = running

        fun updateFlags(v: Int, m3: Boolean) {
            voice = v; mic3 = m3
            runCatching { agc?.setEnabled(!m3) }
        }

        /** @return null при успехе, иначе текст ошибки */
        @SuppressLint("MissingPermission")
        fun start(v: Int, m3: Boolean): String? {
            voice = v; mic3 = m3

            val minRec = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val minTrk = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minRec <= 0 || minTrk <= 0) return "Микрофон недоступен на этом устройстве"

            val rec = try {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(max(minRec, block * 2 * 4))
                    .build()
            } catch (e: Exception) {
                return "Не удалось открыть микрофон"
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return "Не удалось открыть микрофон"
            }

            val trk = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(max(minTrk, block * 2 * 2))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            } catch (e: Exception) {
                rec.release()
                return "Не удалось открыть вывод звука"
            }

            // системное шумоподавление / эхоподавление / АРУ, если есть на устройстве
            val fx = ArrayList<AudioEffect>(3)
            val sid = rec.audioSessionId
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(sid)?.also { it.setEnabled(true); fx.add(it) }
            }
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler.create(sid)?.also { it.setEnabled(true); fx.add(it) }
            }
            if (AutomaticGainControl.isAvailable()) {
                AutomaticGainControl.create(sid)?.also { it.setEnabled(!m3); agc = it; fx.add(it) }
            }

            try {
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw IllegalStateException("busy")
                }
                trk.play()
            } catch (e: Exception) {
                fx.forEach { runCatching { it.release() } }
                agc = null
                runCatching { rec.release() }
                runCatching { trk.release() }
                return "Микрофон занят другим приложением"
            }

            running = true
            worker = Thread({ loop(rec, trk, fx) }, "aura-mic").also { it.start() }
            return null
        }

        fun stop() {
            running = false
            worker?.let { runCatching { it.join(600) } }
            worker = null
        }

        private fun loop(rec: AudioRecord, trk: AudioTrack, fx: List<AudioEffect>) {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }

            val inBuf = ShortArray(block)
            val outBuf = ShortArray(block)
            val flt = FloatArray(block)
            val dt = 1.0 / rate

            // фильтры: ФВЧ 100 Гц, ФНЧ 9 кГц
            val rcHp = 1.0 / (2.0 * PI * 100.0)
            val hpA = (rcHp / (rcHp + dt)).toFloat()
            val rcLp = 1.0 / (2.0 * PI * 9000.0)
            val lpA = (dt / (rcLp + dt)).toFloat()
            var hpY = 0f; var hpX = 0f; var lpY = 0f

            val shifter = PitchShifter(1200)

            // ворота для «Микро 3D»: пропускают только близкий громкий голос
            var gate = 1f
            var floorLvl = 0.01f
            var hold = 0
            val atkCoef = (1.0 - exp(-dt / 0.010)).toFloat()
            val relCoef = (1.0 - exp(-dt / 0.150)).toFloat()

            var robotPh = 0.0
            val robotInc = 2.0 * PI * 55.0 / rate

            try {
                while (running) {
                    val n = rec.read(inBuf, 0, block)
                    if (n < 0) break
                    if (n == 0) continue

                    val v = voice
                    val m3 = mic3
                    shifter.ratio = if (v == 1) 0.75f else 1.45f

                    var sumSq = 0.0
                    for (i in 0 until n) {
                        val x = inBuf[i] / 32768f
                        hpY = hpA * (hpY + x - hpX); hpX = x
                        lpY += lpA * (hpY - lpY)
                        flt[i] = lpY
                        sumSq += (lpY * lpY).toDouble()
                    }
                    val rms = sqrt(sumSq / n).toFloat()

                    var target = 1f
                    if (m3) {
                        floorLvl = minOf(floorLvl * 1.00075f + 2.5e-6f, max(rms, 0.003f))
                        val open = rms > max(0.02f, floorLvl * 3f)
                        if (open) hold = 15 else if (hold > 0) hold--
                        target = if (open || hold > 0) 1f else 0.04f
                    }
                    val coef = if (target > gate) atkCoef else relCoef

                    for (i in 0 until n) {
                        val x = flt[i]
                        var y = when (v) {
                            1, 2 -> shifter.process(x)
                            3 -> {
                                val s = sin(robotPh).toFloat()
                                robotPh += robotInc
                                if (robotPh > 2.0 * PI) robotPh -= 2.0 * PI
                                x * s * 1.6f
                            }
                            else -> x
                        }
                        gate += (target - gate) * coef
                        y = tanh(y * gate * 1.2f)             // мягкий лимитер
                        outBuf[i] = (y * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                    }
                    trk.write(outBuf, 0, n)
                }
            } catch (e: Exception) {
            } finally {
                running = false
                runCatching { rec.stop() }
                runCatching { rec.release() }
                runCatching { trk.pause(); trk.flush() }
                runCatching { trk.release() }
                fx.forEach { runCatching { it.release() } }
                agc = null
            }
        }
    }

    // ======================================================================
    //  РЕЖИМЫ ЭКО / БАЛАНС / ТУРБО (без root)
    // ======================================================================

    /**
     * Эко   — яркость 60 % от профиля + очистка фона.
     * Баланс — значения профиля как есть, фон не трогаем.
     * Турбо — значения профиля + очистка фона.
     * Звук (громкость медиа) во всех режимах берётся из профиля.
     * Вызывать лучше не из главного потока: перебор установленных приложений занимает время.
     */
    fun applyPerfMode(ctx: Context, mode: PerfMode, gamePkg: String?, profile: GameProfile): PerfResult {
        val bright = when (mode) {
            PerfMode.ECO -> (profile.bright * 60 / 100).coerceAtLeast(10)
            else -> profile.bright
        }.coerceIn(1, 100)

        val brOk = setBrightness(ctx, bright)
        runCatching { setMediaVolume(ctx, profile.sound) }

        val cleaned = if (mode == PerfMode.BALANCE) 0 else cleanBackground(ctx, gamePkg)

        val title = when (mode) {
            PerfMode.ECO -> "Эко"
            PerfMode.BALANCE -> "Баланс"
            PerfMode.RISE -> "Турбо"
        }
        val msg = buildString {
            append("Режим «").append(title).append("»")
            if (brOk) append(": яркость ").append(bright).append("%")
            else append(": нет доступа к яркости")
            if (cleaned > 0) append(", запрошена очистка фона (").append(cleaned).append(" прил.)")
        }
        return PerfResult(cleaned, brOk, bright, msg)
    }

    /** Пакеты, которые нельзя трогать: сама AURA, игра, лаунчер, клавиатура, звонилка, SMS, мессенджеры. */
    private fun protectedPackages(ctx: Context, gamePkg: String?): Set<String> {
        val s = HashSet<String>()
        s.add(ctx.packageName)
        if (gamePkg != null) s.add(gamePkg)
        val pm = ctx.packageManager
        runCatching {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.let { s.add(it) }
        }
        runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/')?.let { s.add(it) }
        }
        runCatching { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let { s.add(it) } }
        runCatching { Telephony.Sms.getDefaultSmsPackage(ctx)?.let { s.add(it) } }
        return s
    }

    /**
     * killBackgroundProcesses для пользовательских приложений (нужен KILL_BACKGROUND_PROCESSES).
     * Система убивает только фоновые процессы; приложения с активной службой/музыкой остаются.
     * @return сколько приложений получили запрос
     */
    fun cleanBackground(ctx: Context, gamePkg: String?): Int {
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return 0
        val pm = ctx.packageManager
        val keep = protectedPackages(ctx, gamePkg)

        val apps: List<ApplicationInfo> = runCatching {
            if (Build.VERSION.SDK_INT >= 33) pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            else @Suppress("DEPRECATION") pm.getInstalledApplications(0)
        }.getOrDefault(emptyList())

        var n = 0
        for (ai in apps) {
            val pkg = ai.packageName
            if (pkg in keep) continue
            if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            if (ai.flags and ApplicationInfo.FLAG_STOPPED != 0) continue
            if (MarqueeQueue.kindOf(pkg) != 'o') continue            // мессенджеры не трогаем, чтобы шли уведомления
            if (runCatching { am.killBackgroundProcesses(pkg) }.isSuccess) n++
        }
        return n
    }

    // ======================================================================
    //  ТЕЛЕМЕТРИЯ
    // ======================================================================

    /** @return Pair(заряд %, температура °C) */
    fun getBatteryInfo(ctx: Context): Pair<Int, Float> {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return 0 to 0f
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        return (level * 100 / scale) to temp
    }

    /** Текущая частота обновления экрана, Гц (0, если не удалось определить). */
    fun getRefreshHz(ctx: Context): Int {
        val d = ctx.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        return d?.refreshRate?.let { Math.round(it) } ?: 0
    }

    /** Тепловой статус системы (PowerManager, API 29+); -1 — нет данных. */
    fun getThermalStatus(ctx: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
        return runCatching { ctx.getSystemService(PowerManager::class.java).currentThermalStatus }.getOrDefault(-1)
    }

    fun thermalLabel(status: Int): String = when (status) {
        0 -> "Норма"
        1 -> "Лёгкий нагрев"
        2 -> "Умеренный нагрев"
        3 -> "Сильный нагрев"
        4 -> "Критический"
        5 -> "Аварийный"
        6 -> "Выключение"
        else -> "Нет данных"
    }

    fun getTelemetry(ctx: Context): Telemetry {
        val bi = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val scale = (bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val temp = (bi?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val st = bi?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL

        val mi = ActivityManager.MemoryInfo()
        runCatching { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(mi) }
        val total = mi.totalMem
        val used = (total - mi.availMem).coerceAtLeast(0L)
        val pct = if (total > 0) (used * 100 / total).toInt() else 0

        val ts = getThermalStatus(ctx)
        return Telemetry(
            batteryPercent = level * 100 / scale,
            tempC = temp,
            charging = charging,
            refreshHz = getRefreshHz(ctx),
            ramPercent = pct,
            ramUsedMb = used / (1024 * 1024),
            ramTotalMb = total / (1024 * 1024),
            thermalStatus = ts,
            thermalLabel = thermalLabel(ts)
        )
    }

    // ======================================================================
    //  Сеть / Bluetooth
    // ======================================================================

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

    // ======================================================================
    //  Полная остановка (вызывать из OverlayService.onDestroy)
    // ======================================================================

    fun releaseAll() {
        synchronized(fxLock) {
            releaseAtmosLocked()
            releaseStepsLocked()
        }
        stopMic()
    }
}
