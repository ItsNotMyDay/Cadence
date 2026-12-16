package com.itsnotmyday.cade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerCommandParserTest {
    @Test
    fun parsesNumericAndWrittenDurations() {
        assertEquals(300, TimerCommandParser.parseSeconds("Поставь таймер на 5 минут"))
        assertEquals(300, TimerCommandParser.parseSeconds("Поставь таймер на пять минут"))
        assertEquals(5_400, TimerCommandParser.parseSeconds("Установи таймер на 1 час 30 минут"))
        assertEquals(1_800, TimerCommandParser.parseSeconds("Поставь таймер на полчаса"))
        assertEquals(330, TimerCommandParser.parseSeconds("Запусти таймер на 5 минут и 30 секунд"))
    }

    @Test
    fun parsesClockStyleDurations() {
        assertEquals(90, TimerCommandParser.parseSeconds("Поставь таймер на 1:30"))
        assertEquals(5_430, TimerCommandParser.parseSeconds("Поставь таймер на 1:30:30"))
    }

    @Test
    fun asksForDurationWhenOnlyTimerIntentWasGiven() {
        assertTrue(TimerCommandParser.isSetIntent("Поставь таймер"))
        assertNull(TimerCommandParser.parseArguments("Поставь таймер"))
    }

    @Test
    fun doesNotTreatCancelOrStatusAsTimerCreation() {
        assertFalse(TimerCommandParser.isSetIntent("Отмени таймер на 5 минут"))
        assertFalse(TimerCommandParser.isSetIntent("Проверь, сколько осталось на таймере"))
    }

    @Test
    fun rejectsDurationsOutsideSystemTimerRange() {
        assertNull(TimerCommandParser.parseSeconds("Поставь таймер на 25 часов"))
    }
}
