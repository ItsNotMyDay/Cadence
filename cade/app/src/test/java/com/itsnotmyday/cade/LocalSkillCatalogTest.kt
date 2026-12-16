package com.itsnotmyday.cade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSkillCatalogTest {
    @Test
    fun contactRequestExposesCommunicationTools() {
        val skills = LocalSkillCatalog.selectCandidateSkills("Позвони Анне")
        assertTrue("communication" in skills)
        assertTrue("call_contact" in LocalSkillCatalog.toolNamesFor(skills))
        assertTrue("search_contacts" in LocalSkillCatalog.toolNamesFor(skills))
    }

    @Test
    fun contactLookupRequestExposesSearchTool() {
        val skills = LocalSkillCatalog.selectCandidateSkills("Покажи телефон Марии")
        assertTrue("communication" in skills)
        assertTrue("search_contacts" in LocalSkillCatalog.toolNamesFor(skills))
    }

    @Test
    fun calendarRequestExposesOrganizerTools() {
        val skills = LocalSkillCatalog.selectCandidateSkills("Создай событие на завтра")
        assertTrue("organizer" in skills)
        assertTrue("create_calendar_event" in LocalSkillCatalog.toolNamesFor(skills))
        assertTrue("list_calendar_events" in LocalSkillCatalog.toolNamesFor(skills))
    }

    @Test
    fun systemSettingsDoNotExposeGenericAppLaunchTools() {
        val skills = LocalSkillCatalog.selectCandidateSkills("Открой настройки телефона")
        assertEquals(setOf("device_control"), skills)
        assertTrue("open_settings" in LocalSkillCatalog.toolNamesFor(skills))
        assertTrue("open_app" !in LocalSkillCatalog.toolNamesFor(skills))
    }

    @Test
    fun webSearchRequestExposesNavigationTools() {
        val skills = LocalSkillCatalog.selectCandidateSkills("Поищи в интернете погоду в Амстердаме")
        assertTrue("navigation" in skills)
        assertTrue("search_web" in LocalSkillCatalog.toolNamesFor(skills))
    }

    @Test
    fun appLaunchRequestExposesMediaTools() {
        val skills = LocalSkillCatalog.selectCandidateSkills("Открой YouTube")
        assertTrue("media" in skills)
        assertTrue("open_app" in LocalSkillCatalog.toolNamesFor(skills))
    }

    @Test
    fun timerRequestSelectsTheNativeTimerToolOnly() {
        val message = "Поставь таймер на 5 минут"
        val skills = LocalSkillCatalog.selectCandidateSkills(message)

        assertEquals(setOf("organizer"), skills)
        assertEquals(setOf("set_timer"), LocalSkillCatalog.selectCandidateToolNames(message, skills))
    }

    @Test
    fun englishTimerRequestAlsoSelectsTheNativeTimerTool() {
        val message = "Set a timer for 5 minutes"
        val skills = LocalSkillCatalog.selectCandidateSkills(message)

        assertTrue("organizer" in skills)
        assertEquals(setOf("set_timer"), LocalSkillCatalog.selectCandidateToolNames(message, skills))
    }

    @Test
    fun noteDeletionExposesLookupAndDeleteTools() {
        val message = "Удали заметку про покупки"
        val skills = LocalSkillCatalog.selectCandidateSkills(message)
        val tools = LocalSkillCatalog.selectCandidateToolNames(message, skills)

        assertTrue("organizer" in skills)
        assertEquals(setOf("search_notes", "delete_note"), tools)
    }

    @Test
    fun reminderListExposesOnlyListTool() {
        val message = "Покажи мои напоминания"
        val skills = LocalSkillCatalog.selectCandidateSkills(message)

        assertEquals(setOf("list_reminders"), LocalSkillCatalog.selectCandidateToolNames(message, skills))
    }

    @Test
    fun taskCompletionExposesLookupAndCompletionTools() {
        val message = "Отметь задачу как выполненную"
        val skills = LocalSkillCatalog.selectCandidateSkills(message)

        assertEquals(setOf("list_tasks", "complete_task"), LocalSkillCatalog.selectCandidateToolNames(message, skills))
    }

    @Test
    fun deviceStatusQuestionsExposeReadOnlyTools() {
        val flashlightSkills = LocalSkillCatalog.selectCandidateSkills("Проверь, включён ли фонарик")
        assertTrue("torch_status" in LocalSkillCatalog.toolNamesFor(flashlightSkills))

        val wifiSkills = LocalSkillCatalog.selectCandidateSkills("Какой сейчас статус Wi-Fi?")
        assertTrue("get_wifi_status" in LocalSkillCatalog.toolNamesFor(wifiSkills))

        val bluetoothSkills = LocalSkillCatalog.selectCandidateSkills("Проверь состояние Bluetooth")
        assertTrue("get_bluetooth_status" in LocalSkillCatalog.toolNamesFor(bluetoothSkills))
    }
}
