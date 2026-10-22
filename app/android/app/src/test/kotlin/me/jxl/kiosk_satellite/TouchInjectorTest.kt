package me.jxl.kiosk_satellite

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TouchInjectorTest {
    @Test
    fun tapIsAPressAndALift() {
        val points = assertNotNull(parseTouchPoints(listOf(listOf(0.25, 0.5, 0), listOf(0.25, 0.5, 90))))
        assertEquals(listOf(0.25f, 0.25f), points.map { it.x })
        assertEquals(listOf(0.5f, 0.5f), points.map { it.y })
        assertEquals(listOf(0L, 90L), points.map { it.ms })
    }

    @Test
    fun dragOutsideThePictureStaysOnTheWindowEdge() {
        val points = assertNotNull(parseTouchPoints(listOf(
            listOf(0.5, 0.5, 0), listOf(1.2, -0.1, 40), listOf(-3, 2, 80),
        )))
        assertEquals(listOf(0.5f, 1f, 0f), points.map { it.x })
        assertEquals(listOf(0.5f, 0f, 1f), points.map { it.y })
    }

    @Test
    fun refusesWhatIsNotAGesture() {
        assertNull(parseTouchPoints(null))
        assertNull(parseTouchPoints(listOf(listOf(0.5, 0.5, 0))))
        assertNull(parseTouchPoints(List(TouchInjector.MAX_POINTS + 1) { listOf(0.5, 0.5, it) }))
        // The first point is the press, at time zero.
        assertNull(parseTouchPoints(listOf(listOf(0.5, 0.5, 10), listOf(0.5, 0.5, 20))))
        // Time never runs backwards, and a gesture ends within the limit.
        assertNull(parseTouchPoints(listOf(listOf(0.5, 0.5, 0), listOf(0.5, 0.5, 50), listOf(0.5, 0.5, 40))))
        assertNull(parseTouchPoints(listOf(listOf(0.5, 0.5, 0), listOf(0.5, 0.5, TouchInjector.MAX_MS + 1))))
        assertNull(parseTouchPoints(listOf(listOf(0.5, 0.5, 0), listOf("0.5", 0.5, 20))))
        assertNull(parseTouchPoints(listOf(listOf(0.5, 0.5, 0), listOf(0.5, 20))))
        assertNull(parseTouchPoints(listOf(listOf(0.5, 0.5, 0), listOf(Double.NaN, 0.5, 20))))
    }
}
