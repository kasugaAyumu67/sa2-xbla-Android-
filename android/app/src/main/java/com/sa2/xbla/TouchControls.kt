package com.sa2.xbla

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

fun Context.dp(v: Float): Float = v * resources.displayMetrics.density

/**
 * The four touch layouts of sa2 touch (the reference pictures "layout de ...", 2772 x 1280 px, shown at 1568 x 724).
 * Positions are fractions of the screen width (x) and height (y). Sizes are fractions of the screen height, so the
 * controls keep their proportions on any phone. The reference pictures put every control in the right-hand corner, and
 * so does the default: on an ultrawide screen the game's black bars are where they sit.
 */
object PadLayout {
    /** The gear that opens edit mode: the same place in every reference picture. */
    const val EDIT_X = 1497f / 1568f
    const val EDIT_Y = 165f / 724f
    const val EDIT_RADIUS = 40f / 724f
}

enum class PadKind { STICK, BUTTON }

/** One on-screen control. [mask] is the XInput button bit it sends (0 for the stick). */
class PadControl(
    val id: String,
    val kind: PadKind,
    val mask: Int,
    /** Picture (res/drawable-nodpi). The stick uses two: [image] is its ring, [knob] its thumb. */
    val image: Int,
    val knob: Int,
    private val defX: Float,
    private val defY: Float,
    private val defRadius: Float,
) {
    private val defAlpha = if (kind == PadKind.STICK) 0.6f else 0.85f

    var cx = defX
    var cy = defY
    var scale = 1f       // 0.5 .. 2.0
    var alpha = defAlpha // 0.1 .. 1.0
    /** Radius as a fraction of the screen height, before [scale]. */
    val radius: Float get() = defRadius

    fun reset() {
        cx = defX; cy = defY; scale = 1f; alpha = defAlpha
    }
}

/** The layouts by profile. Button-to-XInput mapping is an assumption until checked on the device (see README). */
object PadProfiles {
    const val SONIC = "sonic"        // "layout de sonic-shadow"
    const val TAILS = "tails"        // "layout de tails-eggman"
    const val KNUCKLES = "knuckles"  // "layout de knuckles-rouge"
    const val CHAO = "chao"          // "layout del chai garden"

    val all = listOf(SONIC, TAILS, KNUCKLES, CHAO)

    fun label(profile: String): String = when (profile) {
        SONIC -> "Sonic y Shadow"
        TAILS -> "Tails y Eggman"
        KNUCKLES -> "Knuckles y Rouge"
        CHAO -> "Jardín Chao"
        else -> profile
    }

    // XInput masks
    private const val A = 0x1000
    private const val B = 0x2000
    private const val X = 0x4000
    private const val Y = 0x8000
    private const val START = 0x0010

    private fun stick() = PadControl(
        "stick", PadKind.STICK, 0, R.drawable.pad_stick_base, R.drawable.pad_stick_knob,
        165f / 1568f, 580f / 724f, 97f / 724f,
    )

    private fun start() = PadControl(
        "start", PadKind.BUTTON, START, R.drawable.pad_start, 0,
        1497f / 1568f, 72f / 724f, 45f / 724f,
    )

    fun defaults(profile: String): MutableList<PadControl> = when (profile) {
        TAILS -> mutableListOf(
            stick(), start(),
            PadControl("saltar", PadKind.BUTTON, A, R.drawable.pad_saltar, 0, 1303f / 1568f, 622f / 724f, 54f / 724f),
            PadControl("disparar", PadKind.BUTTON, X, R.drawable.pad_disparar, 0, 1397f / 1568f, 570f / 724f, 62f / 724f),
            PadControl("boost", PadKind.BUTTON, Y, R.drawable.pad_boost, 0, 1483f / 1568f, 504f / 724f, 46f / 724f),
        )
        KNUCKLES -> mutableListOf(
            stick(), start(),
            PadControl("b", PadKind.BUTTON, B, R.drawable.pad_b_blue, 0, 1250f / 1568f, 555f / 724f, 48f / 724f),
            PadControl("radar", PadKind.BUTTON, Y, R.drawable.pad_y_radar, 0, 1338f / 1568f, 468f / 724f, 48f / 724f),
            PadControl("golpear", PadKind.BUTTON, X, R.drawable.pad_golpear, 0, 1458f / 1568f, 491f / 724f, 48f / 724f),
            PadControl("planear", PadKind.BUTTON, A, R.drawable.pad_planear, 0, 1370f / 1568f, 590f / 724f, 66f / 724f),
        )
        CHAO -> mutableListOf(
            stick(), start(),
            PadControl("y", PadKind.BUTTON, Y, R.drawable.pad_y, 0, 1433f / 1568f, 468f / 724f, 54f / 724f),
            PadControl("b", PadKind.BUTTON, B, R.drawable.pad_b_red, 0, 1306f / 1568f, 538f / 724f, 55f / 724f),
            PadControl("a", PadKind.BUTTON, A, R.drawable.pad_a, 0, 1421f / 1568f, 605f / 724f, 58f / 724f),
        )
        else -> mutableListOf( // SONIC
            stick(), start(),
            PadControl("a", PadKind.BUTTON, A, R.drawable.pad_a, 0, 1405f / 1568f, 605f / 724f, 63f / 724f),
            PadControl("b", PadKind.BUTTON, B, R.drawable.pad_b_red, 0, 1508f / 1568f, 527f / 724f, 38f / 724f),
            PadControl("x", PadKind.BUTTON, X, R.drawable.pad_x, 0, 1300f / 1568f, 553f / 724f, 37f / 724f),
            PadControl("y", PadKind.BUTTON, Y, R.drawable.pad_y, 0, 1415f / 1568f, 490f / 724f, 38f / 724f),
        )
    }
}

/** Saves each profile's layout in SharedPreferences as JSON. */
object LayoutStore {
    private fun key(profile: String) = "layout_v1_$profile"

    fun load(prefs: SharedPreferences, profile: String): MutableList<PadControl> {
        val list = PadProfiles.defaults(profile)
        val raw = prefs.getString(key(profile), null) ?: return list
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val c = list.find { it.id == o.getString("id") } ?: continue
                c.cx = o.getDouble("cx").toFloat().coerceIn(0f, 1f)
                c.cy = o.getDouble("cy").toFloat().coerceIn(0f, 1f)
                c.scale = o.getDouble("scale").toFloat().coerceIn(0.5f, 2f)
                c.alpha = o.getDouble("alpha").toFloat().coerceIn(0.1f, 1f)
            }
        } catch (e: Exception) {
            return PadProfiles.defaults(profile)
        }
        return list
    }

    fun save(prefs: SharedPreferences, profile: String, list: List<PadControl>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("cx", c.cx.toDouble())
                    .put("cy", c.cy.toDouble())
                    .put("scale", c.scale.toDouble())
                    .put("alpha", c.alpha.toDouble())
            )
        }
        prefs.edit().putString(key(profile), arr.toString()).apply()
    }
}

/**
 * Full-screen touch layer over the game: the left stick and the buttons of the current profile, and a gear that opens
 * edit mode. In edit mode a control is selected by touching it and dragged; [EditorPanel] changes its size and opacity.
 * Pad state goes to the game through [sink] as XInput values (buttons, left stick).
 */
class TouchControls(
    context: Context,
    private val sink: (buttons: Int, lx: Int, ly: Int) -> Unit,
) : View(context) {

    private val prefs = context.getSharedPreferences("sa2_pad", Context.MODE_PRIVATE)
    var profile: String = prefs.getString("profile", PadProfiles.SONIC) ?: PadProfiles.SONIC
        private set
    var controls: MutableList<PadControl> = LayoutStore.load(prefs, profile)
        private set
    private val dp = context.dp(1f)

    var onEditingChanged: ((Boolean) -> Unit)? = null
    var onSelectionChanged: (() -> Unit)? = null

    var selected: PadControl? = controls.firstOrNull { it.kind == PadKind.BUTTON }
        set(value) {
            field = value
            onSelectionChanged?.invoke()
            invalidate()
        }

    var editing = false
        set(value) {
            if (field == value) return
            field = value
            releaseAll()
            if (!value) LayoutStore.save(prefs, profile, controls)
            onEditingChanged?.invoke(value)
            invalidate()
        }

    /** Switches to another profile's layout (saves the current one first). */
    fun setProfile(name: String) {
        LayoutStore.save(prefs, profile, controls)
        profile = name
        prefs.edit().putString("profile", name).apply()
        controls = LayoutStore.load(prefs, name)
        selected = controls.firstOrNull { it.kind == PadKind.BUTTON }
        invalidate()
    }

    fun resetLayout() {
        controls.forEach { it.reset() }
        LayoutStore.save(prefs, profile, controls)
        invalidate()
    }

    /** Changes the selected control's size (factor > 1 grows it). */
    fun scaleSelected(factor: Float) {
        val c = selected ?: return
        c.scale = (c.scale * factor).coerceIn(0.5f, 2f)
        LayoutStore.save(prefs, profile, controls)
        invalidate()
    }

    /** Changes the selected control's opacity by [delta]. */
    fun fadeSelected(delta: Float) {
        val c = selected ?: return
        c.alpha = (c.alpha + delta).coerceIn(0.1f, 1f)
        LayoutStore.save(prefs, profile, controls)
        invalidate()
    }

    // Play-mode input state
    private val buttonPointers = HashMap<Int, PadControl>()
    private var stickPointer = -1
    private var stickDx = 0f  // -1..1, right is positive
    private var stickDy = 0f  // -1..1, down is positive (screen space)
    private var lastButtons = -1
    private var lastLx = Int.MIN_VALUE
    private var lastLy = Int.MIN_VALUE

    // Edit-mode input state
    private var dragPointer = -1

    // Pictures, decoded once and scaled when drawn.
    private val pictures = HashMap<Int, Bitmap>()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * dp
    }
    private val dash = Paint(stroke).apply {
        pathEffect = DashPathEffect(floatArrayOf(10 * dp, 8 * dp), 0f)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val gear = RectF()

    private fun radiusPx(c: PadControl) = c.radius * height * c.scale
    private fun cxPx(c: PadControl) = c.cx * width
    private fun cyPx(c: PadControl) = c.cy * height

    private fun hit(c: PadControl, x: Float, y: Float, slop: Float = 1f) =
        hypot(x - cxPx(c), y - cyPx(c)) <= radiusPx(c) * slop

    private fun editRadius() = PadLayout.EDIT_RADIUS * height

    private fun updateGear() {
        val cx = PadLayout.EDIT_X * width
        val cy = PadLayout.EDIT_Y * height
        val r = editRadius()
        gear.set(cx - r, cy - r, cx + r, cy + r)
    }

    private fun picture(res: Int): Bitmap = pictures.getOrPut(res) { BitmapFactory.decodeResource(resources, res) }

    override fun onDraw(canvas: Canvas) {
        updateGear()
        fill.style = Paint.Style.FILL
        fill.color = Color.argb(if (editing) 160 else 90, 0, 0, 0)
        canvas.drawCircle(gear.centerX(), gear.centerY(), editRadius(), fill)
        paint.alpha = if (editing) 255 else 200
        canvas.drawBitmap(picture(R.drawable.pad_edit), null, gear, paint)

        for (c in controls) drawControl(canvas, c)
    }

    private fun drawControl(canvas: Canvas, c: PadControl) {
        val x = cxPx(c)
        val y = cyPx(c)
        val r = radiusPx(c)
        val a = (c.alpha * 255).toInt()

        if (c.kind == PadKind.STICK) {
            val active = stickPointer != -1
            paint.alpha = a
            canvas.drawBitmap(picture(c.image), null, RectF(x - r, y - r, x + r, y + r), paint)
            val k = r * 0.5f
            val kx = x + if (active) stickDx * r * 0.5f else 0f
            val ky = y + if (active) stickDy * r * 0.5f else 0f
            canvas.drawBitmap(picture(c.knob), null, RectF(kx - k, ky - k, kx + k, ky + k), paint)
        } else {
            val pressed = buttonPointers.containsValue(c)
            // The pictures have no pressed state: a pressed button is drawn fully opaque and a little smaller.
            val k = if (pressed) 0.94f else 1f
            paint.alpha = if (pressed) 255 else a
            val half = r * k
            canvas.drawBitmap(picture(c.image), null, RectF(x - half, y - half, x + half, y + half), paint)
        }

        if (editing) {
            dash.color = if (c === selected) Color.YELLOW else Color.WHITE
            canvas.drawCircle(x, y, r + 6 * dp, dash)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean =
        if (editing) handleEdit(e) else handlePlay(e)

    private fun handlePlay(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i)
                val y = e.getY(i)
                if (gear.contains(x, y)) {
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) editing = true
                    return true
                }
                val target = controls.firstOrNull { hit(it, x, y) } ?: return true
                if (target.kind == PadKind.STICK) {
                    if (stickPointer == -1) {
                        stickPointer = id
                        updateStick(e, i)
                    }
                } else {
                    buttonPointers[id] = target
                    flush()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (stickPointer != -1) {
                    val i = e.findPointerIndex(stickPointer)
                    if (i >= 0) updateStick(e, i)
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> release(e.getPointerId(e.actionIndex))
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        return true
    }

    private fun handleEdit(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val x = e.getX(i)
                val y = e.getY(i)
                if (gear.contains(x, y)) {
                    editing = false
                    return true
                }
                val target = controls.lastOrNull { hit(it, x, y, slop = 1.3f) }
                if (target != null) {
                    selected = target
                    dragPointer = e.getPointerId(i)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val c = selected ?: return true
                val i = e.findPointerIndex(dragPointer)
                if (i >= 0) {
                    c.cx = (e.getX(i) / width).coerceIn(0.02f, 0.98f)
                    c.cy = (e.getY(i) / height).coerceIn(0.02f, 0.98f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_POINTER_UP ->
                if (e.getPointerId(e.actionIndex) == dragPointer) dragPointer = -1
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragPointer = -1
        }
        return true
    }

    private fun updateStick(e: MotionEvent, i: Int) {
        val c = controls.first { it.kind == PadKind.STICK }
        val r = radiusPx(c)
        var dx = (e.getX(i) - cxPx(c)) / r
        var dy = (e.getY(i) - cyPx(c)) / r
        val mag = hypot(dx, dy)
        if (mag > 1f) {
            dx /= mag
            dy /= mag
        }
        stickDx = dx
        stickDy = dy
        flush()
    }

    private fun release(id: Int) {
        buttonPointers.remove(id)
        if (id == stickPointer) {
            stickPointer = -1
            stickDx = 0f
            stickDy = 0f
        }
        flush()
    }

    private fun releaseAll() {
        buttonPointers.clear()
        stickPointer = -1
        stickDx = 0f
        stickDy = 0f
        dragPointer = -1
        flush()
    }

    /** Sends the state to the game when it changes, then redraws. */
    private fun flush() {
        var buttons = 0
        for (c in buttonPointers.values) buttons = buttons or c.mask
        val lx = (stickDx * 32767).toInt()
        val ly = (-stickDy * 32767).toInt()  // XInput: up is positive
        if (buttons != lastButtons || lx != lastLx || ly != lastLy) {
            lastButtons = buttons
            lastLx = lx
            lastLy = ly
            sink(buttons, lx, ly)
        }
        invalidate()
    }
}
