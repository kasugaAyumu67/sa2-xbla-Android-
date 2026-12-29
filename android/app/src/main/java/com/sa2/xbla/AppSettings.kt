package com.sa2.xbla

import android.content.Context

/**
 * The app's options, changed from the panel of the touch editor (EditorPanel):
 * the phone's vibration, and hiding the touch controls while a physical gamepad is in use.
 */
object AppSettings {
    private const val FILE = "sa2_settings"
    private const val VIBRATION = "vibration"
    private const val HIDE_TOUCH_WITH_GAMEPAD = "hide_touch_with_gamepad"
    private const val VSYNC = "vsync"
    private const val SHOW_FPS = "show_fps"
    private const val LAST_FPS_AVG = "last_fps_avg"
    private const val LAST_FPS_WORST = "last_fps_worst"
    private const val LAST_FRAMES = "last_frames"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun vibration(context: Context): Boolean = prefs(context).getBoolean(VIBRATION, true)

    fun setVibration(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(VIBRATION, on).apply()
    }

    fun hideTouchWithGamepad(context: Context): Boolean = prefs(context).getBoolean(HIDE_TOUCH_WITH_GAMEPAD, true)

    fun setHideTouchWithGamepad(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(HIDE_TOUCH_WITH_GAMEPAD, on).apply()
    }

    /** Vertical sync (on by default): the frames wait for the display's refresh, with no tearing. Read at start-up. */
    fun vsync(context: Context): Boolean = prefs(context).getBoolean(VSYNC, true)

    fun setVsync(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(VSYNC, on).apply()
    }

    /** The frame-rate counter on screen during the game (off by default). */
    fun showFps(context: Context): Boolean = prefs(context).getBoolean(SHOW_FPS, false)

    fun setShowFps(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(SHOW_FPS, on).apply()
    }

    /** The last game session, written when the game stops: average fps, the worst half-second, frames presented. */
    data class SessionStats(val avgFps: Float, val worstFps: Float, val frames: Long)

    fun saveSession(context: Context, stats: SessionStats) {
        prefs(context).edit()
            .putFloat(LAST_FPS_AVG, stats.avgFps)
            .putFloat(LAST_FPS_WORST, stats.worstFps)
            .putLong(LAST_FRAMES, stats.frames)
            .apply()
    }

    fun lastSession(context: Context): SessionStats? {
        val p = prefs(context)
        val frames = p.getLong(LAST_FRAMES, 0L)
        if (frames <= 0L) return null
        return SessionStats(p.getFloat(LAST_FPS_AVG, 0f), p.getFloat(LAST_FPS_WORST, 0f), frames)
    }
}
