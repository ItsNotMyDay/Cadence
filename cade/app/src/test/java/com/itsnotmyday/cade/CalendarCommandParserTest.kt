package com.itsnotmyday.cade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class CalendarCommandParserTest {
    private val now = LocalDateTime.of(2026, 12, 15, 12, 0)

    @Test
    fun parsesTomorrowMeetingWithExplicit24HourTime() {
        val draft = CalendarCommandParser.parse("Добавь встречу с Аней завтра в 15:30", now)
        assertNotNull(draft)
        assertEquals("Встреча с Аней", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 16), draft?.date)
        assertEquals(LocalTime.of(15, 30), draft?.time)
        assertEquals("2026-12-16T15:30:00", draft?.modelDateTime())
    }

    @Test
    fun parsesAllDayEventFromNumericDate() {
        val draft = CalendarCommandParser.parse(
            "Добавь в календарь День рождения мамы 20.12.2026",
            now
        )
        assertNotNull(draft)
        assertEquals("День рождения мамы", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 20), draft?.date)
        assertNull(draft?.time)
    }

    @Test
    fun parsesRussianMonthAndAfternoonTime() {
        val draft = CalendarCommandParser.parse(
            "Запланируй звонок клиенту 18 декабря 2026 в 3 часа дня",
            now
        )
        assertNotNull(draft)
        assertEquals("Звонок клиенту", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 18), draft?.date)
        assertEquals(LocalTime.of(15, 0), draft?.time)
    }

    @Test
    fun parsesNextWeekday() {
        val draft = CalendarCommandParser.parse("Назначь встречу с врачом в следующую пятницу в 10:00", now)
        assertNotNull(draft)
        assertEquals(LocalDate.of(2026, 12, 18), draft?.date)
        assertEquals(LocalTime.of(10, 0), draft?.time)
    }

    @Test
    fun parsesRelativeWeekdayAsUpcomingDay() {
        val draft = CalendarCommandParser.parse("Запланируй звонок клиенту в пятницу в 15:00", now)
        assertNotNull(draft)
        assertEquals(LocalDate.of(2026, 12, 18), draft?.date)
    }

    @Test
    fun refusesAmbiguousClockTime() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в 9", now))
    }

    @Test
    fun refusesVagueTimeOfDayInsteadOfCreatingAnAllDayEvent() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра вечером", now))
    }

    @Test
    fun refusesPastTimedEvent() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней сегодня в 09:00", now))
        assertNull(CalendarCommandParser.parse("Добавь в календарь событие на 10.12.2026", now))
    }

    @Test
    fun doesNotTreatCalendarQuestionsAsCreation() {
        assertFalse(CalendarCommandParser.isCreateIntent("Какие у меня встречи завтра?"))
        assertNull(CalendarCommandParser.parse("Какие у меня встречи завтра?", now))
        assertFalse(CalendarCommandParser.isCreateIntent("Создай заметку о встрече завтра"))
        assertNull(CalendarCommandParser.parse("Создай заметку о встрече завтра", now))
        assertFalse(CalendarCommandParser.isCreateIntent("Запиши заметку о встрече в календарь завтра"))
        assertNull(CalendarCommandParser.parse("Запиши заметку о встрече в календарь завтра", now))
    }

    @Test
    fun doesNotTreatHowToQuestionsOrNegatedCommandsAsCreation() {
        assertFalse(CalendarCommandParser.isCreateIntent("Как добавить встречу в календарь завтра?"))
        assertFalse(CalendarCommandParser.isCreateIntent("Can I add a meeting to my calendar tomorrow?"))
        assertFalse(CalendarCommandParser.isCreateIntent("Не добавь встречу завтра"))
    }

    @Test
    fun refusesConflictingDateAndTimeMentions() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в пятницу в 15:00", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в 15:00 и 16:00", now))
    }

    @Test
    fun removesNaturalLanguagePrefixesFromTheEventTitle() {
        val wanted = CalendarCommandParser.parse("Я хочу создать встречу с Аней завтра в 15:00", now)
        assertEquals("Встреча с Аней", wanted?.title)

        val polite = CalendarCommandParser.parse("Пожалуйста, добавь встречу с Аней завтра в 15:00", now)
        assertEquals("Встреча с Аней", polite?.title)

        val english = CalendarCommandParser.parse("Could you add meeting with Alice tomorrow 3 pm", now)
        assertEquals("Meeting with Alice", english?.title)
    }

package com.itsnotmyday.cade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class CalendarCommandParserTest {
    private val now = LocalDateTime.of(2026, 12, 15, 12, 0)

    @Test
    fun parsesTomorrowMeetingWithExplicit24HourTime() {
        val draft = CalendarCommandParser.parse("Добавь встречу с Аней завтра в 15:30", now)
        assertNotNull(draft)
        assertEquals("Встреча с Аней", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 16), draft?.date)
        assertEquals(LocalTime.of(15, 30), draft?.time)
        assertEquals("2026-12-16T15:30:00", draft?.modelDateTime())
    }

    @Test
    fun parsesAllDayEventFromNumericDate() {
        val draft = CalendarCommandParser.parse(
            "Добавь в календарь День рождения мамы 20.12.2026",
            now
        )
        assertNotNull(draft)
        assertEquals("День рождения мамы", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 20), draft?.date)
        assertNull(draft?.time)
    }

    @Test
    fun parsesRussianMonthAndAfternoonTime() {
        val draft = CalendarCommandParser.parse(
            "Запланируй звонок клиенту 18 декабря 2026 в 3 часа дня",
            now
        )
        assertNotNull(draft)
        assertEquals("Звонок клиенту", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 18), draft?.date)
        assertEquals(LocalTime.of(15, 0), draft?.time)
    }

    @Test
    fun parsesNextWeekday() {
        val draft = CalendarCommandParser.parse("Назначь встречу с врачом в следующую пятницу в 10:00", now)
        assertNotNull(draft)
        assertEquals(LocalDate.of(2026, 12, 18), draft?.date)
        assertEquals(LocalTime.of(10, 0), draft?.time)
    }

    @Test
    fun parsesRelativeWeekdayAsUpcomingDay() {
        val draft = CalendarCommandParser.parse("Запланируй звонок клиенту в пятницу в 15:00", now)
        assertNotNull(draft)
        assertEquals(LocalDate.of(2026, 12, 18), draft?.date)
    }

    @Test
    fun refusesAmbiguousClockTime() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в 9", now))
    }

    @Test
    fun refusesVagueTimeOfDayInsteadOfCreatingAnAllDayEvent() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра вечером", now))
    }

    @Test
    fun refusesPastTimedEvent() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней сегодня в 09:00", now))
        assertNull(CalendarCommandParser.parse("Добавь в календарь событие на 10.12.2026", now))
    }

    @Test
    fun doesNotTreatCalendarQuestionsAsCreation() {
        assertFalse(CalendarCommandParser.isCreateIntent("Какие у меня встречи завтра?"))
        assertNull(CalendarCommandParser.parse("Какие у меня встречи завтра?", now))
        assertFalse(CalendarCommandParser.isCreateIntent("Создай заметку о встрече завтра"))
        assertNull(CalendarCommandParser.parse("Создай заметку о встрече завтра", now))
        assertFalse(CalendarCommandParser.isCreateIntent("Запиши заметку о встрече в календарь завтра"))
        assertNull(CalendarCommandParser.parse("Запиши заметку о встрече в календарь завтра", now))
    }

    @Test
    fun doesNotTreatHowToQuestionsOrNegatedCommandsAsCreation() {
        assertFalse(CalendarCommandParser.isCreateIntent("Как добавить встречу в календарь завтра?"))
        assertFalse(CalendarCommandParser.isCreateIntent("Can I add a meeting to my calendar tomorrow?"))
        assertFalse(CalendarCommandParser.isCreateIntent("Не добавь встречу завтра"))
    }

    @Test
    fun refusesConflictingDateAndTimeMentions() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в пятницу в 15:00", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в 15:00 и 16:00", now))
    }

    @Test
    fun supportsWriteMeetingVerb() {
        val draft = CalendarCommandParser.parse("Запиши встречу с Аней завтра в 15:00", now)
        assertNotNull(draft)
        assertEquals("Встреча с Аней", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 16), draft?.date)
        assertEquals(LocalTime.of(15, 0), draft?.time)
    }

    @Test
    fun refusesRecurringEventsThatTheNativeCalendarToolCannotRepresent() {
        assertNull(CalendarCommandParser.parse("Запланируй встречу с врачом каждый понедельник в 10:00", now))
    }

    @Test
    fun refusesUnsupportedDurationAndTimeRanges() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра на два часа", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра на пять часов", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра на двадцать минут", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра с 15:00 до 16:30", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра до 16:00", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра до 16", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра до полудня", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра между 15:00 и 16:00", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра примерно в 15:00", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в три часа", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в половине четвертого", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра около трех", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра around 3 pm", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра ближе к вечеру", now))
    }

    @Test
    fun requiresAnExplicitDateAndEventTitle() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней", now))
        assertNull(CalendarCommandParser.parse("Создай событие завтра", now))
    }

    @Test
    fun parsesStandaloneAmPmTimeAndRejectsAmbiguousClockTime() {
        val draft = CalendarCommandParser.parse("Add meeting with Alice tomorrow 3 pm", now)
        assertNotNull(draft)
        assertEquals(LocalTime.of(15, 0), draft?.time)
        assertNull(CalendarCommandParser.parse("Add meeting with Alice tomorrow at 3:30", now))
    }

    @Test
    fun supportsEnglishCreateCommand() {
        val draft = CalendarCommandParser.parse("Add meeting with Alice tomorrow at 3 pm", now)
        assertNotNull(draft)
        assertEquals("Meeting with Alice", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 16), draft?.date)
        assertEquals(LocalTime.of(15, 0), draft?.time)
    }
}

        val draft = CalendarCommandParser.parse("Запиши встречу с Аней завтра в 15:00", now)
        assertNotNull(draft)
        assertEquals("Встреча с Аней", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 16), draft?.date)
        assertEquals(LocalTime.of(15, 0), draft?.time)
    }

    @Test
    fun refusesRecurringEventsThatTheNativeCalendarToolCannotRepresent() {
        assertNull(CalendarCommandParser.parse("Запланируй встречу с врачом каждый понедельник в 10:00", now))
    }

    @Test
    fun refusesUnsupportedDurationAndTimeRanges() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра на два часа", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра на пять часов", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра на двадцать минут", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра с 15:00 до 16:30", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра до 16:00", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра до 16", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра до полудня", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра между 15:00 и 16:00", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра примерно в 15:00", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в три часа", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра в половине четвертого", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра около трех", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра around 3 pm", now))
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней завтра ближе к вечеру", now))
    }

    @Test
    fun requiresAnExplicitDateAndEventTitle() {
        assertNull(CalendarCommandParser.parse("Добавь встречу с Аней", now))
        assertNull(CalendarCommandParser.parse("Создай событие завтра", now))
    }

    @Test
    fun parsesStandaloneAmPmTimeAndRejectsAmbiguousClockTime() {
        val draft = CalendarCommandParser.parse("Add meeting with Alice tomorrow 3 pm", now)
        assertNotNull(draft)
        assertEquals(LocalTime.of(15, 0), draft?.time)
        assertNull(CalendarCommandParser.parse("Add meeting with Alice tomorrow at 3:30", now))
    }

    @Test
    fun supportsEnglishCreateCommand() {
        val draft = CalendarCommandParser.parse("Add meeting with Alice tomorrow at 3 pm", now)
        assertNotNull(draft)
        assertEquals("Meeting with Alice", draft?.title)
        assertEquals(LocalDate.of(2026, 12, 16), draft?.date)
        assertEquals(LocalTime.of(15, 0), draft?.time)
    }
}
