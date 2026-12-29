package com.sa2.xbla

import android.content.Context
import java.io.File

/**
 * Where the app keeps its files. The game is in `<appRoot>/game` (the game reads it from REX_APP_FOLDER, see
 * android/game/src/sa2_android_app.cpp). Saves, settings and logs stay beside it.
 */
object Sa2Paths {
    fun appRoot(context: Context): File = File(context.filesDir, "sa2")

    fun gameDir(context: Context): File = File(appRoot(context), "game")

    /** The DLC packages the launcher imports; the game installs them at its next start. */
    fun dlcDir(context: Context): File = File(appRoot(context), "dlc")
}
