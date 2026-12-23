package com.jarvis.perso

import android.app.Application
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import android.view.OrientationEventListener.ORIENTATION_UNKNOWN
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowSensor

/** Quand on tourne le téléphone, la caméra doit le savoir : sinon elle montre des mains couchées. */
@RunWith(RobolectricTestRunner::class)
class PostureTest {
    @Test fun `l'image suit l'ecran quand il tourne`() {
        val turns = mutableListOf<Int>()
        val posture = Posture(ApplicationProvider.getApplicationContext<Application>()) { turns += it }
        fun turn(qualifier: String) { RuntimeEnvironment.setQualifiers(qualifier); shadowOf(Looper.getMainLooper()).idle() }
        assertEquals(listOf(Surface.ROTATION_0), turns)
        turn("+land"); assertEquals(listOf(Surface.ROTATION_0, Surface.ROTATION_90), turns)
        turn("+port"); assertEquals(Surface.ROTATION_0, turns.last())
        assertEquals("téléphone posé à plat ou droit", 0, posture.quarters)
        posture.stop()
        turn("+land"); assertEquals("ne suit plus une fois la caméra éteinte", 3, turns.size)
    }

    @Test fun `telephone couche alors que l'ecran reste droit`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val sensors = shadowOf(context.getSystemService(SensorManager::class.java))
        val gravity = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER)
        sensors.addSensor(gravity)
        val posture = Posture(context) {}
        /** [x] vers la droite du téléphone, [y] vers son haut, [z] vers celui qui regarde : la pesanteur mesurée pointe vers le ciel. */
        fun quarters(x: Float, y: Float, z: Float): Int {
            sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder().setSensor(gravity).setValues(floatArrayOf(x, y, z)).build())
            return posture.quarters
        }
        assertEquals("droit", 0, quarters(0f, 9.8f, 0f))
        assertEquals("côté gauche en haut", 3, quarters(-9.8f, 0f, 0f))
        assertEquals("côté droit en haut", 1, quarters(9.8f, 0f, 0f))
        assertEquals("tête en bas", 0, quarters(0f, -9.8f, 0f))
        assertEquals("côté droit en haut", 1, quarters(9.8f, 0f, 0f))
        assertEquals("posé à plat", 0, quarters(0f, 0f, 9.8f))
        posture.stop()
        assertEquals("ne mesure plus une fois la caméra éteinte", 0, quarters(9.8f, 0f, 0f))
    }

    @Test fun `sens du telephone d'apres son inclinaison`() {
        fun held(orientation: Int, before: Int? = null) = Posture.held(orientation, before)
        assertEquals(Surface.ROTATION_0, held(0)); assertEquals(Surface.ROTATION_0, held(345)); assertEquals(Surface.ROTATION_0, held(20))
        assertEquals("côté gauche en haut", Surface.ROTATION_270, held(90)); assertEquals("côté droit en haut", Surface.ROTATION_90, held(265))
        assertEquals(Surface.ROTATION_180, held(180))
        assertEquals("entre deux, on ne change pas", Surface.ROTATION_90, held(45, Surface.ROTATION_90))
        assertNull("à plat", held(ORIENTATION_UNKNOWN, Surface.ROTATION_90))
    }
}
