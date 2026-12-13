package com.alex.impresoravirtual.core

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator

/** Aviso sonoro y vibración al recibir un ticket, para distinguir pedidos en pruebas de mostrador. */
object Alerts {
    fun fire(ctx: Context, s: Settings) {
        if (s.alertSound) try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 200)
            Handler(Looper.getMainLooper()).postDelayed({ tg.release() }, 500)
        } catch (_: Exception) { }
        if (s.alertVibrate) try {
            ctx.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Exception) { }
    }
}
