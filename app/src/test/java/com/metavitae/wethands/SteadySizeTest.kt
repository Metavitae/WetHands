package com.metavitae.wethands

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.cos

/** The hand's size for its distance must not change when the hand tilts (founder's tape measuring, Oct 27). */
class SteadySizeTest {
    // a flat palm in metres: wrist at 0, knuckles 5 (index), 9 (middle), 13 (ring), 17 (little) across the top
    private val palm = mapOf(0 to P(0f, 0f), 5 to P(-0.03f, -0.085f), 9 to P(0f, -0.09f), 13 to P(0.022f, -0.085f), 17 to P(0.04f, -0.075f))
    private fun hand(pts: Map<Int, P>) = List(21) { pts[it] ?: P(0f, 0f) }

    /** The palm seen [scale] big in a picture of [aspect] (width / height), leaning back by [tiltDeg] (tops away from the camera). */
    private fun picture(scale: Float, tiltDeg: Double, aspect: Float): List<P> {
        val c = cos(Math.toRadians(tiltDeg)).toFloat()
        return hand(palm.mapValues { (_, p) -> P(0.5f + p.x * scale / aspect, 0.6f + p.y * scale * c) })
    }

    @Test fun openPalmFacingTheCameraIsTheOldMeasure() {
        val lm = picture(3f, 0.0, 0.75f)
        assertEquals(Gestures.handSize(lm), Gestures.steadySize(lm, hand(palm), 0.75f), 0.01f)
    }

    @Test fun tiltingTheHandKeepsItsSize() {
        val flat = Gestures.steadySize(picture(3f, 0.0, 0.75f), hand(palm), 0.75f)
        val tilted = Gestures.steadySize(picture(3f, 70.0, 0.75f), hand(palm), 0.75f)
        assertEquals(flat, tilted, flat * 0.2f)
    }

    @Test fun twiceAsFarIsHalfAsBig() {
        val near = Gestures.steadySize(picture(3f, 0.0, 0.75f), hand(palm), 0.75f)
        val far = Gestures.steadySize(picture(1.5f, 0.0, 0.75f), hand(palm), 0.75f)
        assertEquals(near / 2, far, near * 0.02f)
    }
}
