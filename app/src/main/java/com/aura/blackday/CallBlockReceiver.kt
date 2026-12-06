package com.aura.blackday

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.TelecomManager
import android.telephony.TelephonyManager

/**
 * Сбрасывает входящий звонок, пока включён PrefsStore.callBlockActive (его включает оверлей на время игры).
 * Без root: TelecomManager.endCall() + разрешение ANSWER_PHONE_CALLS. Работает на Android 9+ (API 28+).
 */
class CallBlockReceiver : BroadcastReceiver() {

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        if (intent.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_RINGING) return
        if (Build.VERSION.SDK_INT < 28) return

        PrefsStore.init(ctx)
        if (!PrefsStore.callBlockActive) return
        if (ctx.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return

        runCatching { ctx.getSystemService(TelecomManager::class.java).endCall() }
    }
}
