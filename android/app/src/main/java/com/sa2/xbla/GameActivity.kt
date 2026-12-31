package com.sa2.xbla

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Vibrator
import android.system.ErrnoException
import android.system.Os
import android.util.Log
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.app.AlertDialog
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.TextView
import org.libsdl.app.SDLActivity
import java.io.File
import java.util.Locale
import kotlin.math.abs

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

    // Frame counter: the game's presented frames, sampled every half second (the on-screen counter and the session summary).
    private var fpsText: TextView? = null
    private var sampleFrames = -1L
    private var sampleTime = 0L
    private var firstFrames = -1L
    private var firstTime = 0L
    private var worstFps = Float.MAX_VALUE
    private val sampleFps = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val frames = NativeBridge.presentedFrames()
            if (sampleFrames >= 0 && frames > sampleFrames) {
                val fps = (frames - sampleFrames) * 1000f / (now - sampleTime).coerceAtLeast(1L)
                if (firstFrames < 0) {
                    firstFrames = sampleFrames
                    firstTime = sampleTime
                }
                if (fps < worstFps) worstFps = fps
                fpsText?.text = String.format(Locale.US, "%.1f fps · %.1f ms", fps, 1000f / fps.coerceAtLeast(0.1f))
            }
            sampleFrames = frames
            sampleTime = now
            handler.postDelayed(this, 500)
        }
    }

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

        NativeBridge.vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        NativeBridge.vibrationEnabled = AppSettings.vibration(this)
        Log.i("SA2", "vibración: ajuste ${AppSettings.vibration(this)}, vibrador ${NativeBridge.vibrator != null}, " +
            "motor ${NativeBridge.vibrator?.hasVibrator()}, control de amplitud ${NativeBridge.vibrator?.hasAmplitudeControl()}, " +
            "permiso VIBRATE ${checkSelfPermission("android.permission.VIBRATE") == android.content.pm.PackageManager.PERMISSION_GRANTED}")

        if (!prepareMode) {
            val pad8 = dp(8f).toInt()
            fpsText = TextView(this).apply {
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.argb(150, 0, 0, 0))
                textSize = 13f
                setPadding(pad8, dp(4f).toInt(), pad8, dp(4f).toInt())
                text = "— fps"
                visibility = if (AppSettings.showFps(this@GameActivity)) View.VISIBLE else View.GONE
            }
            addContentView(fpsText, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = pad8
                rightMargin = pad8
            })
            handler.post(sampleFps)
        }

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
        // Ajustes button, top right: the settings panel of the game (the options apply at the next start).
        val menuButton = Button(this).apply {
            text = "Ajustes"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
            setOnClickListener { showGameMenu() }
        }
        addContentView(
            menuButton,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END).apply {
                topMargin = m
                rightMargin = m
            }
        )
        if (prepareMode) {
            // Shader preparation (Sa2Prepare): the game runs underneath, but the player does not see it and cannot
            // touch it. An opaque cover takes the whole screen and eats every touch until prepare.done appears; only
            // then the player gets the game. The game never shows a frame of play during the preparation.
            val label = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 16f
                gravity = Gravity.CENTER
                setPadding(dp(24f).toInt(), dp(16f).toInt(), dp(24f).toInt(), dp(16f).toInt())
                text = "Preparando shaders en el teléfono…"
            }
            val cover = FrameLayout(this).apply {
                setBackgroundColor(Color.BLACK)
                isClickable = true
                isFocusable = true
                addView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            }
            progressText = label
            addContentView(cover, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT))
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
    override fun getArguments(): Array<String> {
        // Vsync on: FIFO (the presentation waits for the refresh; the Vulkan presenter's MAILBOX and IMMEDIATE are off).
        // Off: the presenter takes IMMEDIATE or MAILBOX, which do not wait. Read once, when the swapchain is made.
        val unsynced = !AppSettings.vsync(this)
        return arrayOf(
            "--present_letterbox=true",
            "--vulkan_allow_present_mode_immediate=$unsynced",
            "--vulkan_allow_present_mode_mailbox=$unsynced",
            // The painting thread's breakdown, every 600 frames in sa2.log ([presenter] PaintAndPresent breakdown). Off on
            // Android by default; a few clock reads per frame. Read at start-up.
            "--present_painted_profile=true",
            // Options of the Ajustes panel (launcher or the in-game button). Read at start-up.
            "--present_own_thread=${AppSettings.presentOwnThread(this)}",
            "--vulkan_dynamic_rendering=${AppSettings.dynamicRendering(this)}",
            "--gpu_allow_invalid_fetch_constants=${AppSettings.allowInvalidFetch(this)}",
            "--vulkan_extended_dynamic_state=${AppSettings.extendedDynamicState(this)}",
            "--occlusion_query_enable=${AppSettings.occlusionQueries(this)}",
        )
    }

    /** The Ajustes dialog: the same options as the launcher's Rendimiento section. Applied at the next start. */
    private fun showGameMenu() {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f).toInt(), dp(8f).toInt(), dp(20f).toInt(), 0)
        }
        fun box(label: String, checked: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
            text = label
            isChecked = checked
            setOnCheckedChangeListener { _, on -> onChange(on) }
        }
        column.addView(box("Sincronizar con la pantalla (vsync)", AppSettings.vsync(this)) {
            AppSettings.setVsync(this, it)
        })
        column.addView(box("Presentar en hilo propio", AppSettings.presentOwnThread(this)) {
            AppSettings.setPresentOwnThread(this, it)
        })
        column.addView(box("Render dinámico de Vulkan", AppSettings.dynamicRendering(this)) {
            AppSettings.setDynamicRendering(this, it)
        })
        column.addView(box("Tolerar texturas vacías (prueba)", AppSettings.allowInvalidFetch(this)) {
            AppSettings.setAllowInvalidFetch(this, it)
        })
        column.addView(box("Estado dinámico extendido (cull y front face)", AppSettings.extendedDynamicState(this)) {
            AppSettings.setExtendedDynamicState(this, it)
        })
        column.addView(box("Consultas de oclusión (prueba en Mali: desactivar)", AppSettings.occlusionQueries(this)) {
            AppSettings.setOcclusionQueries(this, it)
        })
        AlertDialog.Builder(this)
            .setTitle("Ajustes del juego")
            .setMessage("Los cambios se aplican al reiniciar el juego.")
            .setView(column)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    /** A physical gamepad is in use: the touch controls go away (AppSettings.hideTouchWithGamepad), and the pad sends nothing. */
    private fun gamepadUsed() {
        if (!::pad.isInitialized || pad.visibility == View.GONE || !AppSettings.hideTouchWithGamepad(this)) return
        pad.visibility = View.GONE
        NativeBridge.pad(0, 0, 0)
    }

    /** A touch on the screen brings the touch controls back. */
    private fun touchUsed() {
        if (::pad.isInitialized && pad.visibility != View.VISIBLE) pad.visibility = View.VISIBLE
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && KeyEvent.isGamepadButton(event.keyCode)) gamepadUsed()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val fromJoystick = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        if (fromJoystick && event.actionMasked == MotionEvent.ACTION_MOVE) {
            // A stick or trigger pushed past half its travel counts; the drift near the centre does not.
            val moved = listOf(
                MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ,
                MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER,
            ).any { abs(event.getAxisValue(it)) > 0.5f }
            if (moved) gamepadUsed()
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) touchUsed()
        return super.dispatchTouchEvent(ev)
    }

    override fun onStop() {
        handler.removeCallbacks(sampleFps)
        if (!prepareMode && firstTime != 0L && sampleFrames > firstFrames) {
            val seconds = (sampleTime - firstTime).coerceAtLeast(1L) / 1000f
            val frames = sampleFrames - firstFrames
            AppSettings.saveSession(this, AppSettings.SessionStats(
                avgFps = frames / seconds,
                worstFps = if (worstFps == Float.MAX_VALUE) 0f else worstFps,
                frames = frames,
            ))
        }
        super.onStop()
    }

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
