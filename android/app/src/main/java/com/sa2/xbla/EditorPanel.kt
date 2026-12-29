package com.sa2.xbla

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The edit-mode panel, top left: the layout (profile), the selected control's size and opacity, reset, done.
 * Touching a control selects it; dragging moves it (TouchControls).
 */
class EditorPanel(context: Context, private val pad: TouchControls) : LinearLayout(context) {

    private val profileButton = button("")
    private val vibrationButton = button("")
    private val gamepadButton = button("")
    private val selectedText = TextView(context).apply { setTextColor(Color.WHITE); textSize = 14f }

    init {
        orientation = VERTICAL
        gravity = Gravity.START
        setBackgroundColor(Color.argb(200, 20, 20, 24))
        val pad8 = (8 * context.resources.displayMetrics.density).toInt()
        setPadding(pad8, pad8, pad8, pad8)

        addView(TextView(context).apply {
            text = "Editar controles táctiles"
            setTextColor(Color.WHITE)
            textSize = 16f
        })
        addView(profileButton.apply {
            setOnClickListener {
                val all = PadProfiles.all
                val next = all[(all.indexOf(pad.profile) + 1) % all.size]
                pad.setProfile(next)
                refresh()
            }
        })
        addView(selectedText)
        addView(row(
            button("Más grande") { pad.scaleSelected(1.1f) },
            button("Más pequeño") { pad.scaleSelected(1f / 1.1f) },
        ))
        addView(row(
            button("Más opaco") { pad.fadeSelected(0.1f) },
            button("Más transparente") { pad.fadeSelected(-0.1f) },
        ))
        addView(row(
            button("Restablecer") { pad.resetLayout(); refresh() },
            button("Listo") { pad.editing = false },
        ))
        addView(row(
            vibrationButton.apply {
                setOnClickListener {
                    val on = !AppSettings.vibration(context)
                    AppSettings.setVibration(context, on)
                    NativeBridge.vibrationEnabled = on
                    refresh()
                }
            },
            gamepadButton.apply {
                setOnClickListener {
                    val on = !AppSettings.hideTouchWithGamepad(context)
                    AppSettings.setHideTouchWithGamepad(context, on)
                    if (!on) pad.visibility = View.VISIBLE  // the touch controls stay when the setting is off
                    refresh()
                }
            },
        ))
        refresh()
    }

    /** Updates the labels from the pad's profile and selection. */
    fun refresh() {
        profileButton.text = "Diseño: " + PadProfiles.label(pad.profile)
        selectedText.text = pad.selected?.let { "Seleccionado: ${it.id}" } ?: "Toca un control para elegirlo"
        vibrationButton.text = "Vibración: " + siNo(AppSettings.vibration(context))
        gamepadButton.text = "Ocultar táctil con mando: " + siNo(AppSettings.hideTouchWithGamepad(context))
    }

    private fun siNo(on: Boolean) = if (on) "sí" else "no"

    private fun row(vararg buttons: View): LinearLayout = LinearLayout(context).apply {
        orientation = HORIZONTAL
        buttons.forEach { addView(it) }
    }

    private fun button(label: String, onClick: (() -> Unit)? = null): Button = Button(context).apply {
        text = label
        isAllCaps = false
        if (onClick != null) setOnClickListener {
            onClick()
            refresh()
        }
    }
}
