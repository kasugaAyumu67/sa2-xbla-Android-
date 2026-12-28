package com.sa2.xbla

import android.util.Log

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

    /** Sends the touch controls' state: XInput button bits and the left stick (-32767..32767, +Y up). */
    fun pad(buttons: Int, lx: Int, ly: Int) {
        if (loaded) setPad(buttons, 0, 0, lx, ly)
    }

    @JvmStatic private external fun setPad(buttons: Int, lt: Int, rt: Int, lx: Int, ly: Int)
}
