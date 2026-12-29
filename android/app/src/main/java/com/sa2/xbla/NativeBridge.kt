package com.sa2.xbla

import android.os.VibrationEffect
import android.os.Vibrator
import android.os.SystemClock
import android.util.Log
import java.io.File

/**
 * Calls into libmain.so (android/game/src/sa2_android_pad.cpp).
 *
 * The library is loaded here as well as by SDLActivity: loading it does not start the game.
 */
object NativeBridge {
    private val loaded: Boolean by lazy {
        runCatching { System.loadLibrary("main") }
            .onFailure { Log.e("SA2", "libmain.so not loaded", it) }
            .isSuccess
    }

    /** The phone's motor, given by GameActivity. Null: the phone does not vibrate. */
    @Volatile var vibrator: Vibrator? = null

    /** The setting (AppSettings.vibration). */
    @Volatile var vibrationEnabled: Boolean = true

    // Diagnostics (logcat, tag SA2): the rumble calls of the game, counted here and summarised every 5 s.
    private var rumbleCalls = 0L
    private var rumbleOn = 0L
    private var rumbleMax = 0
    private var rumbleFailures = 0L
    private var rumbleSummaryAt = 0L

    /**
     * Called by libmain.so (android/game/src/sa2_android_pad.cpp) with the game's motors, 0..65535 each, on every rumble
     * call of the game. The game sends its rumble again every frame, so each call is a short pulse.
     * Called from the game thread only.
     */
    @JvmStatic fun onPhoneRumble(left: Int, right: Int) {
        val strength = maxOf(left, right)
        rumbleCalls++
        if (strength > 0) {
            rumbleOn++
            if (strength > rumbleMax) rumbleMax = strength
            if (rumbleOn == 1L) Log.i("SA2", "vibración: primer pulso del juego (motor $strength de 65535)")
        }
        val now = SystemClock.elapsedRealtime()
        if (rumbleSummaryAt == 0L) rumbleSummaryAt = now
        if (now - rumbleSummaryAt >= 5000L) {
            Log.i("SA2", "vibración, 5 s: $rumbleCalls llamadas del juego, $rumbleOn con motor, el más fuerte $rumbleMax, " +
                "fallos del teléfono $rumbleFailures, ajuste ${vibrationEnabled}, vibrador ${vibrator != null}")
            rumbleCalls = 0; rumbleOn = 0; rumbleMax = 0
            rumbleSummaryAt = now
        }

        val v = vibrator ?: return
        try {
            if (!vibrationEnabled || strength <= 0) {
                v.cancel()
                return
            }
            val amplitude = (strength * 255 / 65535).coerceIn(1, 255)
            v.vibrate(VibrationEffect.createOneShot(PULSE_MS, amplitude))
        } catch (e: Exception) {
            rumbleFailures++
            if (rumbleFailures == 1L) Log.e("SA2", "vibración: el teléfono rechazó el pulso", e)
        }
    }

    private const val PULSE_MS = 60L

    /** Frames the game has put on the screen since it started (0 without the library). */
    fun presentedFrames(): Long = if (loaded) presentedFramesNative() else 0L

    /** Sends the touch controls' state: XInput button bits and the left stick (-32767..32767, +Y up). */
    fun pad(buttons: Int, lx: Int, ly: Int) {
        if (loaded) setPad(buttons, 0, 0, lx, ly)
    }

    /**
     * Extracts an Xbox LIVE (STFS) package into [outDir] with the SDK's own reader (android/game/src/sa2_android_install.cpp).
     * Returns "" on success, otherwise the message to show.
     */
    fun extractStfs(pkg: File, outDir: File): String =
        if (loaded) extractStfsNative(pkg.absolutePath, outDir.absolutePath)
        else "No se pudo cargar libmain.so"

    @JvmStatic private external fun presentedFramesNative(): Long
    @JvmStatic private external fun setPad(buttons: Int, lt: Int, rt: Int, lx: Int, ly: Int)
    @JvmStatic private external fun extractStfsNative(pkg: String, outDir: String): String
}
