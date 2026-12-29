package com.sa2.xbla

import android.os.VibrationEffect
import android.os.Vibrator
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

    /**
     * Called by libmain.so (android/game/src/sa2_android_pad.cpp) with the game's motors, 0..65535 each, on every rumble
     * call of the game. The game sends its rumble again every frame, so each call is a short pulse.
     */
    @JvmStatic fun onPhoneRumble(left: Int, right: Int) {
        val v = vibrator ?: return
        if (!vibrationEnabled) {
            v.cancel()
            return
        }
        val strength = maxOf(left, right)
        if (strength <= 0) {
            v.cancel()
            return
        }
        val amplitude = (strength * 255 / 65535).coerceIn(1, 255)
        v.vibrate(VibrationEffect.createOneShot(PULSE_MS, amplitude))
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
