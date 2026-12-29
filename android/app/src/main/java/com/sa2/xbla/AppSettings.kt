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

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun vibration(context: Context): Boolean = prefs(context).getBoolean(VIBRATION, true)

    fun setVibration(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(VIBRATION, on).apply()
    }

    fun hideTouchWithGamepad(context: Context): Boolean = prefs(context).getBoolean(HIDE_TOUCH_WITH_GAMEPAD, true)

    fun setHideTouchWithGamepad(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(HIDE_TOUCH_WITH_GAMEPAD, on).apply()
    }
}
