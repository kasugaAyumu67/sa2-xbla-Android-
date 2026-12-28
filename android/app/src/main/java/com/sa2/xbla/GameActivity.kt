package com.sa2.xbla

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.system.ErrnoException
import android.system.Os
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import org.libsdl.app.SDLActivity
import java.io.File

/**
 * The game runs in SDLActivity: SDL creates the window and the Vulkan surface, and the SDK's SDL_main in libmain.so runs
 * the game. This activity passes the game's folders, keeps the screen on, and puts the touch controls over SDL's view.
 *
 * The game is 16:9 inside the screen (--present_letterbox=true): on ultrawide and tall screens the black bars are where
 * the touch controls sit. The image is never stretched.
 */
class GameActivity : SDLActivity() {
    private lateinit var pad: TouchControls
    private val prepareMode: Boolean by lazy { intent?.getBooleanExtra(EXTRA_PREPARE, false) == true }
    private val handler = Handler(Looper.getMainLooper())
    private var progressText: TextView? = null

    companion object {
        const val EXTRA_PREPARE = "prepare"
    }

    private val pollPrepare = object : Runnable {
        override fun run() {
            val dir = Sa2Prepare.dir(this@GameActivity)
            val percent = File(dir, "prepare.progress").takeIf { it.isFile }?.readText()?.trim()
            progressText?.text = "Preparando shaders en el teléfono: ${percent ?: 0}%. No cierres la app."
            if (File(dir, "prepare.done").isFile) {
                // The game has stopped (it wrote the end mark on shutdown): report back to the launcher.
                setResult(RESULT_OK)
                finish()
            } else {
                handler.postDelayed(this, 500)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val appRoot = Sa2Paths.appRoot(this).apply { mkdirs() }
        if (prepareMode) {
            Sa2Prepare.clearRun(this)
            try {
                Os.setenv("REX_SA2_PREPARE_SCRIPT", Sa2Prepare.SCRIPT, true)
                Os.setenv("REX_SA2_PREPARE_DIR", Sa2Prepare.dir(this).absolutePath, true)
            } catch (e: ErrnoException) {
                Log.e("SA2", "preparation environment not set", e)
            }
        }
        try {
            // Settings, saves, logs and the shader cache stay in the app's folder (the SDK reads this at startup).
            Os.setenv("REX_APP_FOLDER", appRoot.absolutePath, true)
            // App processes have no HOME, and the SDK looks there for its data folder.
            Os.setenv("HOME", filesDir.absolutePath, false)
            // SDL's event wait pushes a poll sentinel on every pass, so the UI thread spins a core (measured on the
            // Earthworm Jim HD port: 100% -> about 0%).
            Os.setenv("SDL_POLL_SENTINEL", "0", true)
        } catch (e: ErrnoException) {
            Log.w("SA2", "environment for the game not set", e)
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        super.onCreate(savedInstanceState)
        hideSystemBars()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        pad = TouchControls(this) { buttons, lx, ly -> NativeBridge.pad(buttons, lx, ly) }
        addContentView(pad, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val editor = EditorPanel(this, pad).apply { visibility = View.GONE }
        val m = dp(8f).toInt()
        addContentView(
            editor,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START).apply {
                topMargin = m
                leftMargin = m
            }
        )
        if (prepareMode) {
            val label = TextView(this).apply {
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.argb(170, 0, 0, 0))
                textSize = 14f
                setPadding(dp(10f).toInt(), dp(6f).toInt(), dp(10f).toInt(), dp(6f).toInt())
                text = "Preparando shaders en el teléfono…"
            }
            progressText = label
            addContentView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(12f).toInt()
            })
            handler.postDelayed(pollPrepare, 500)
        }
        pad.onEditingChanged = { on ->
            editor.visibility = if (on) View.VISIBLE else View.GONE
            editor.refresh()
        }
        pad.onSelectionChanged = { editor.refresh() }
    }

    /** Libraries, in order: the C++ runtime, SDL3, the ReXGlue runtime, then the game (libmain.so, which holds SDL_main). */
    override fun getLibraries(): Array<String> = arrayOf("c++_shared", "SDL3", "rexruntime", "main")

    /** The game folder and the save folder come from REX_APP_FOLDER (set in onCreate). The only argument is the letterbox. */
    override fun getArguments(): Array<String> = arrayOf("--present_letterbox=true")

    override fun onBackPressed() {
        if (::pad.isInitialized && pad.editing) pad.editing = false else super.onBackPressed()
    }

    private fun hideSystemBars() {
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        }
    }
}
