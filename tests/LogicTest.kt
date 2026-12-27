package com.amine.sante

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class LogicTest {

    private fun at(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test
    fun nextDailyLaterToday() {
        assertEquals(at(20, 0), Logic.nextDaily(at(19, 0), 20, 0))
    }

    @Test
    fun nextDailyTomorrowWhenPassed() {
        assertEquals(at(20, 0) + 24 * 60 * 60_000L, Logic.nextDaily(at(21, 0), 20, 0))
    }

    @Test
    fun nextWaterInsideWindow() {
        // Fenêtre 08:00-22:00, toutes les 60 min, il est 08:30 -> 09:00.
        assertEquals(at(9, 0), Logic.nextWater(at(8, 30), 8, 0, 22, 0, 60))
    }

    @Test
    fun nextWaterTomorrowMorning() {
        // Il est 22:30, fenêtre terminée -> demain 08:00.
        assertEquals(
            at(8, 0) + 24 * 60 * 60_000L,
            Logic.nextWater(at(22, 30), 8, 0, 22, 0, 60)
        )
    }

    @Test
    fun nextWaterInvalidWindow() {
        assertNull(Logic.nextWater(at(10, 0), 22, 0, 8, 0, 60))
    }

    @Test
    fun stepsTodayDifference() {
        assertEquals(3500, Logic.stepsToday(10_000L, 6_500L))
        assertEquals(0, Logic.stepsToday(100L, 200L))
    }
}
