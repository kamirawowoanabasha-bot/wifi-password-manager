package com.jarvis.perso

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.OrientationEventListener
import android.view.Surface
import kotlin.math.abs

/**
 * Suit l'écran et le téléphone quand on les tourne. Sans cela, dès que le téléphone est à l'horizontale,
 * la caméra montre des mains couchées et plus aucun geste n'est reconnu.
 */
class Posture(context: Context, private val onScreenTurned: (Int) -> Unit) : DisplayManager.DisplayListener {
    private val displays = context.getSystemService(DisplayManager::class.java)
    @Volatile private var screen = rotation()
    @Volatile private var phone: Int? = null

    private val sensor = object : OrientationEventListener(context) {
        override fun onOrientationChanged(orientation: Int) { phone = held(orientation, phone) }
    }

    /**
     * Quarts de tour à droite qui remettent l'image droite quand l'écran n'a pas suivi : l'accueil, par exemple, reste souvent droit
     * sur un téléphone couché. Tête en bas, on ne change rien : on est allongé, téléphone au-dessus du visage, et 👍 deviendrait 👎.
     */
    val quarters: Int get() = phone?.let { (it - screen).mod(4) }?.takeIf { it != 2 } ?: 0

    init {
        displays.registerDisplayListener(this, null)
        if (sensor.canDetectOrientation()) sensor.enable()
        onScreenTurned(screen)
    }

    fun stop() {
        displays.unregisterDisplayListener(this)
        sensor.disable()
    }

    override fun onDisplayChanged(displayId: Int) {
        if (displayId != Display.DEFAULT_DISPLAY) return
        val now = rotation()
        if (now != screen) { screen = now; onScreenTurned(now) }
    }

    override fun onDisplayAdded(displayId: Int) = Unit
    override fun onDisplayRemoved(displayId: Int) = Unit

    private fun rotation(): Int = displays.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

    companion object {
        /** Rotation du téléphone d'après son inclinaison en degrés. Posé à plat, impossible à savoir ; entre deux positions, on garde [before]. */
        fun held(orientation: Int, before: Int?): Int? {
            if (orientation == OrientationEventListener.ORIENTATION_UNKNOWN) return null
            val turns = (orientation + 45) / 90 % 4
            val off = abs((orientation - turns * 90 + 540) % 360 - 180)
            return if (off <= 30) (4 - turns) % 4 else before
        }
    }
}
