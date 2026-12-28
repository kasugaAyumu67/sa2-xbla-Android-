package com.sa2.xbla

import android.content.Context
import java.io.File

/**
 * Shader preparation on the phone, from the user's own game files (the first start after the install).
 *
 * The game plays a fixed route through the menus and one stage (the same route sa2-nx uses for its own shader
 * collection, docs/1.0.6/switch-testing.md, "Scripted pad input"); every pipeline and shader the route creates is
 * stored by the SDK and the driver, so the next starts build them before the first frame of play, and nothing is
 * compiled on the way. The route is wall-clock: the game reads it late on a slow phone, never out of order.
 *
 * Nothing from the game is distributed: the stored shaders are made here, from the files the user installed.
 */
object Sa2Prepare {
    /** Menus, the stage map, then City Escape for 30 s. Same syntax as sa2-nx's input_script. */
    const val SCRIPT = "26:START,31:A,33:LEFT,35:A,40:A,46:RIGHT:0.5,48:A,70:LY-:30"

    /** Where the game writes prepare.progress (0..100) and prepare.done. Cleared before each run. */
    fun dir(context: Context): File = File(Sa2Paths.appRoot(context), "prepare")

    /** The mark that the preparation finished for the game files installed now (the installed file's timestamp). */
    private fun marker(context: Context): File = File(Sa2Paths.appRoot(context), "shaders-ready")

    fun signature(context: Context): String =
        File(Sa2Paths.gameDir(context), "default.xex").lastModified().toString()

    fun isPrepared(context: Context): Boolean {
        val m = marker(context)
        return m.isFile && m.readText().trim() == signature(context)
    }

    /** The game wrote its end mark with "ok" (it finished the route; "stopped" means it did not). */
    fun finishedOk(context: Context): Boolean {
        val done = File(dir(context), "prepare.done")
        return done.isFile && done.readText().trim() == "ok"
    }

    fun markPrepared(context: Context) {
        marker(context).apply { parentFile?.mkdirs() }.writeText(signature(context))
    }

    fun clearRun(context: Context) {
        dir(context).apply { mkdirs() }.listFiles()?.forEach { it.delete() }
    }
}
