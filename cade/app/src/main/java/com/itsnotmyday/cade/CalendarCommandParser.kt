package com.itsnotmyday.cade

import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class CalendarEventDraft(
    val title: String,
    val date: LocalDate,
    val time: LocalTime?
) {
    fun toToolArguments(): JSONObject {
        val arguments = JSONObject()
            .put("title", title)
            .put("date", date.toString())
            .put("all_day", time == null)
        time?.let {
            val start = date.atTime(it).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            arguments.put("start_epoch_ms", start)
        }
        return arguments
    }

    fun modelDateTime(): String =
        (time?.let { date.atTime(it) } ?: date.atStartOfDay())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
}

/**
 * Conservative parser for explicit calendar creation commands.
 *
 * It only returns a draft when the user explicitly asks to create an event,
 * supplies a recognizable calendar date, and provides a usable title.
 * Ambiguous clock times and dates in the past are left to Gateway for
 * clarification instead of being silently scheduled.
 */
internal object CalendarCommandParser {
    private val createVerb = Regex(
        "(?iu)\\b(?:добавь(?:те)?|добавить|создай(?:те)?|создать|запланируй(?:те)?|запланировать|запиши(?:те)?|записать|" +
            "назначь(?:те)?|назначить|поставь(?:те)?|поставить|внеси(?:те)?|внести|" +
            "schedule|create|add|book)\\b"
    )
    private val isoDate = Regex("(?iu)\\b(\\d{4})-(\\d{1,2})-(\\d{1,2})\\b")
    private val numericDate = Regex("(?iu)\\b(\\d{1,2})[./](\\d{1,2})[./](\\d{4})\\b")
    private val monthDate = Regex(
        "(?iu)\\b(\\d{1,2})\\s+(январ[ьяею]|феврал[ьяею]|март[а-яё]*|апрел[ьяею]|" +
            "ма[йяе]|июн[ьяею]|июл[ьяею]|август[а-яё]*|сентябр[ьяею]|октябр[ьяею]|" +
            "ноябр[ьяею]|декабр[ьяею])(?:\\s+(\\d{4}))?\\b"
    )
    private val relativeDate = Regex(
        "(?iu)\\b(послезавтра|завтра|сегодня|tomorrow|today|day after tomorrow|" +
            "через\\s+(?:\\d+|один|два|три|четыре|пять|шесть)\\s+дн[а-яё]*|через\\s+недел[юи])\\b"
    )
    private val weekdayDate = Regex(
        "(?iu)\\b(?:(в|на|next)\\s+)?(?:(следующ(?:ий|ую|ее|ие)|следующей)\\s+)?" +
            "(понедельник(?:а|у|ом|е)?|вторник(?:а|у|ом|е)?|сред(?:а|у|ы|ой|е)|" +
            "четверг(?:а|у|ом|е)?|пятниц(?:а|у|ей|е)|суббот(?:а|у|ой|е)|" +
            "воскресень(?:е|я|ю|ем|и)|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b"
    )

    private val explicitTime = Regex(
        "(?iu)\\b(?:в|к|at)\\s*(\\d{1,2})(?::(\\d{2}))?\\s*" +
            "(?:(?:час(?:а|ов)?|ч)\\b\\s*)?(утра|вечера|дня|ночи|am|pm)?\\b"
    )
    private val clockTime = Regex("(?iu)\\b(\\d{1,2})[:.](\\d{2})\\b")
    private val standaloneAmPmTime = Regex("(?iu)\\b(\\d{1,2})\\s*(am|pm)\\b")
    private val specialTime = Regex("(?iu)\\b(?:в|к|at)\\s+(полдень|полночь|noon|midnight)\\b")
    private val vagueTimeOfDay = Regex(
        "(?iu)\\b(?:утром|вечером|дн[её]м|ночью|в\\s+обед|к\\s+обеду|после\\s+обеда|с\\s+утра|с\\s+вечера|" +
            "ближе\\s+к\\s+вечеру|после\\s+работы|до\\s+обеда|в\\s+первой\\s+половине\\s+дня|во\\s+второй\\s+половине\\s+дня|" +
            "in\\s+the\\s+morning|in\\s+the\\s+evening|in\\s+the\\s+afternoon|at\\s+night|at\\s+lunch)\\b"
    )
    private val unsupportedRecurrence = Regex(
        "(?iu)\\b(?:кажд(?:ый|ую|ое|ые|ого|ой|ом)|ежедневно|еженедельно|ежемесячно|ежегодно|" +
            "раз\\s+в\\s+(?:день|неделю|месяц)|повторяющ[а-яё]*|every|daily|weekly|monthly|yearly|repeat)\\b"
    )
    private val unsupportedDuration = Regex(
        "(?iu)\\bна\\s+(?:полчаса|полтора\\s+часа|два\\s+с\\s+половиной\\s+часа|" +
            "(?:\\d+|один|два|три|четыре|пять|шесть|семь|восемь|девять|десять)\\s+час(?:а|ов)?|" +
            "(?:\\d+|пять|десять|пятнадцать|двадцать|тридцать|сорок|сорок\\s+пять|пятьдесят|шестьдесят)\\s+минут[а-яё]*)\\b"
    )
    private val unsupportedTimeRange = Regex(
        "(?iu)\\b(?:с|from)\\s*\\d{1,2}(?::\\d{2})?\\s+(?:до|to)\\s*\\d{1,2}(?::\\d{2})?\\b"
    )
    private val unsupportedBetweenTimeRange = Regex(
        "(?iu)\\b(?:между|between)\\s+\\d{1,2}(?::\\d{2})?\\s+(?:и|and)\\s+\\d{1,2}(?::\\d{2})?\\b"
    )
    private val unsupportedApproximateTime = Regex(
        "(?iu)\\b(?:после|около|примерно|приблизительно|around|about|approximately|after|before)\\s+(?:в\\s+)?" +
            "(?:\\d{1,2}(?::\\d{2})?(?:\\s*(?:час(?:а|ов)?|ч|утра|вечера|дня|ночи|am|pm))?|" +
            "один|одна|два|две|три|тр[её]х|четыре|четыр[её]х|пять|пят[иь]|шесть|шест[иь]|" +
            "семь|восемь|девять|десять|одиннадцать|двенадцать)\\b"
    )
    private val unsupportedTimeDeadline = Regex(
        "(?iu)\\b(?:до|by)\\s+(?:\\d{1,2}(?:[:.]\\d{2})?|полудня|полночи|обеда)\\b"
    )
    private val unsupportedTimeWords = Regex(
        "(?iu)\\b(?:в|к|at)\\s+(?:один|одна|одно|два|две|три|четыре|пять|шесть|семь|" +
            "восемь|девять|десять|одиннадцать|двенадцать|пол(?:овина|овине|второго|третьего|" +
            "четвертого|четв[её]ртого|пятого|шестого|седьмого|восьмого|девятого|десятого)|" +
            "четверть|без\\s+четверти|полудню|полуночи)\\b"
    )

    private val leadingCommand = Regex(
        "(?iu)^\\s*(?:(?:пожалуйста|please)[,;:]?\\s+|(?:could|would)\\s+you\\s+)?" +
            "(?:(?:я\\s+)?хочу\\s+|мне\\s+(?:нужно|надо)\\s+|можешь\\s+|можете\\s+|" +
            "i\\s+want\\s+to\\s+|i\\s+need\\s+to\\s+)?" +
            "(?:добавь(?:те)?|добавить|создай(?:те)?|создать|запланируй(?:те)?|запланировать|" +
            "запиши(?:те)?|записать|назначь(?:те)?|назначить|поставь(?:те)?|поставить|" +
            "внеси(?:те)?|внести|schedule|create|add|book)\\s+(?:мне\\s+)?"
    )
    private val trailingPoliteness = Regex("(?iu)\\s+(?:пожалуйста|please)\\s*$")
    private val calendarFiller = Regex("(?iu)\\b(?:в\\s+)?календар[ьяею]\\b")
    private val leadingConnector = Regex("(?iu)^\\s*(?:(?:на|в|к|до|для)\\s+)+")
    private val trailingConnector = Regex("(?iu)\\s+(?:(?:на|в|к|до|для)\\s+)+$")
    private val whitespace = Regex("\\s+")

    private val eventAfterCreateCommand = Regex(
        "(?iu)\\b(?:добавь(?:те)?|добавить|создай(?:те)?|создать|запланируй(?:те)?|запланировать|запиши(?:те)?|записать|" +
            "назначь(?:те)?|назначить|поставь(?:те)?|поставить|внеси(?:те)?|внести|schedule|create|add|book)\\s+" +
            "(?:(?:мне|пожалуйста)\\s+)*(?:(?:в\\s+)?календар[ьяею]\\s+)?" +
            "(?:событи[еяию]|встреч[уаеи]|мероприяти[еяюи]|совещани[еяею]|звонок|при[её]м|визит|appointment|meeting|event)\\b"
    )
    private val addToCalendarCommand = Regex(
        "(?iu)\\b(?:добавь(?:те)?|добавить|создай(?:те)?|создать|запланируй(?:те)?|запланировать|запиши(?:те)?|записать|" +
            "назначь(?:те)?|назначить|поставь(?:те)?|поставить|внеси(?:те)?|внести|schedule|create|add|book)\\b" +
            ".{0,80}\\b(?:в\\s+календар[ьяею]|to\\s+(?:my\\s+)?calendar)\\b"
    )
    private val nonEventCreateCommand = Regex(
        "(?iu)\\b(?:добавь(?:те)?|добавить|создай(?:те)?|создать|запиши(?:те)?|записать|" +
            "сохрани(?:те)?|сохранить)\\s+(?:мне\\s+)?" +
            "(?:заметк[а-яё]*|задач[а-яё]*|записк[а-яё]*|список)\\b"
    )
    private val informationalCreateQuestion = Regex(
        "(?iu)^\\s*(?:как\\s+(?:мне\\s+)?(?:добавить|создать|запланировать|назначить|записать)|" +
            "how\\s+to\\s+(?:add|create|schedule)|can\\s+i\\s+(?:add|create|schedule)|" +
            "можно\\s+ли\\s+(?:добавить|создать|запланировать|назначить|записать)|" +
            "могу\\s+ли\\s+я\\s+(?:добавить|создать|запланировать|назначить|записать))\\b"
    )
    private val negatedCreateCommand = Regex(
        "(?iu)\\b(?:не|don't|do not)\\s+(?:добавь(?:те)?|создай(?:те)?|запланируй(?:те)?|" +
            "назначь(?:те)?|поставь(?:те)?|внеси(?:те)?|запиши(?:те)?|add|create|schedule|book)\\b"
    )

    fun isCreateIntent(message: String): Boolean {
        val normalized = message.replace('ё', 'е')
        if (nonEventCreateCommand.containsMatchIn(normalized) ||
            informationalCreateQuestion.containsMatchIn(normalized) ||
            negatedCreateCommand.containsMatchIn(normalized)
        ) return false
        return eventAfterCreateCommand.containsMatchIn(normalized) ||
            (createVerb.containsMatchIn(normalized) && addToCalendarCommand.containsMatchIn(normalized))
    }

    fun parse(
        message: String,
        now: LocalDateTime = LocalDateTime.now()
    ): CalendarEventDraft? {
        if (!isCreateIntent(message)) return null
        if (unsupportedRecurrence.containsMatchIn(message) ||
            unsupportedDuration.containsMatchIn(message) ||
            unsupportedTimeRange.containsMatchIn(message) ||
            unsupportedBetweenTimeRange.containsMatchIn(message) ||
            unsupportedTimeDeadline.containsMatchIn(message) ||
            unsupportedApproximateTime.containsMatchIn(message) ||
            unsupportedTimeWords.containsMatchIn(message)
        ) return null

        if (hasMultipleDateMentions(message)) return null
        val parsedDate = parseDate(message, now.toLocalDate()) ?: return null
        var remainder = message.removeRange(parsedDate.start, parsedDate.end)
        if (hasMultipleTimeMentions(remainder)) return null

        val parsedTime = parseTime(remainder)
        if (parsedTime.ambiguous) return null
        if (parsedTime.time == null && vagueTimeOfDay.containsMatchIn(remainder)) return null
        parsedTime.start?.let { start ->
            remainder = remainder.removeRange(start, parsedTime.end ?: start)
        }

        val title = extractTitle(remainder)
        if (title.isBlank()) return null

        if (parsedDate.date.isBefore(now.toLocalDate())) return null
        val scheduledAt = parsedTime.time?.let { parsedDate.date.atTime(it) }
        if (scheduledAt != null && scheduledAt.isBefore(now)) return null

        return CalendarEventDraft(title, parsedDate.date, parsedTime.time)
    }

    private fun hasMultipleDateMentions(message: String): Boolean {
        val patterns = listOf(isoDate, numericDate, monthDate, relativeDate, weekdayDate)
        return patterns.sumOf { pattern -> pattern.findAll(message).count() } > 1
    }

    private fun hasMultipleTimeMentions(message: String): Boolean {
        val ranges = listOf(explicitTime, standaloneAmPmTime, clockTime, specialTime)
            .flatMap { pattern -> pattern.findAll(message).map { it.range } }
            .sortedBy { it.first }
        var uniqueMentions = 0
        var previousEnd = -1
        for (range in ranges) {
            if (range.first > previousEnd) {
                uniqueMentions++
                previousEnd = range.last
            } else {
                previousEnd = maxOf(previousEnd, range.last)
            }
        }
        return uniqueMentions > 1
    }

    private data class ParsedDate(val date: LocalDate, val start: Int, val end: Int)
    private data class ParsedTime(
        val time: LocalTime?,
        val start: Int? = null,
        val end: Int? = null,
        val ambiguous: Boolean = false
    )

    private fun parseDate(message: String, today: LocalDate): ParsedDate? {
        isoDate.find(message)?.let { match ->
            val date = runCatching {
                LocalDate.of(
                    match.groupValues[1].toInt(),
                    match.groupValues[2].toInt(),
                    match.groupValues[3].toInt()
                )
            }.getOrNull() ?: return null
            return ParsedDate(date, match.range.first, match.range.last + 1)
        }

        numericDate.find(message)?.let { match ->
            val date = runCatching {
                LocalDate.of(
                    match.groupValues[3].toInt(),
                    match.groupValues[2].toInt(),
                    match.groupValues[1].toInt()
                )
            }.getOrNull() ?: return null
            return ParsedDate(date, match.range.first, match.range.last + 1)
        }

        monthDate.find(message)?.let { match ->
            val day = match.groupValues[1].toInt()
            val month = monthNumber(match.groupValues[2]) ?: return null
            val explicitYear = match.groupValues[3].toIntOrNull()
            var date = runCatching {
                LocalDate.of(explicitYear ?: today.year, month, day)
            }.getOrNull() ?: return null
            if (explicitYear == null && date.isBefore(today)) date = date.plusYears(1)
            return ParsedDate(date, match.range.first, match.range.last + 1)
        }

        relativeDate.find(message)?.let { match ->
            val phrase = match.groupValues[1].lowercase(Locale.ROOT).replace('ё', 'е')
            val days = when {
                phrase == "сегодня" || phrase == "today" -> 0L
                phrase == "завтра" || phrase == "tomorrow" -> 1L
                phrase == "послезавтра" || phrase == "day after tomorrow" -> 2L
                phrase == "через неделю" -> 7L
                phrase.startsWith("через ") -> {
                    val count = phrase.substringAfter("через ").substringBefore(" ").toIntOrNull()
                        ?: when (phrase.substringAfter("через ").substringBefore(" ")) {
                            "один" -> 1
                            "два" -> 2
                            "три" -> 3
                            "четыре" -> 4
                            "пять" -> 5
                            "шесть" -> 6
                            else -> return null
                        }
                    count.toLong()
                }
                else -> return null
            }
            return ParsedDate(today.plusDays(days), match.range.first, match.range.last + 1)
        }

        weekdayDate.find(message)?.let { match ->
            val phrase = match.groupValues[3].lowercase(Locale.ROOT).replace('ё', 'е')
            val nextWeek = match.groupValues[1].equals("next", ignoreCase = true) || match.groupValues[2].isNotBlank()
            val day = weekdayNumber(phrase) ?: return null
            val target = DayOfWeek.of(day)
            val date = today.with(if (nextWeek) TemporalAdjusters.next(target) else TemporalAdjusters.nextOrSame(target))
            return ParsedDate(date, match.range.first, match.range.last + 1)
        }

        return null
    }

    private fun monthNumber(month: String): Int? {
        val value = month.lowercase(Locale.ROOT).replace('ё', 'е')
        return when {
            value.startsWith("январ") -> 1
            value.startsWith("феврал") -> 2
            value.startsWith("март") -> 3
            value.startsWith("апрел") -> 4
            value.startsWith("ма") -> 5
            value.startsWith("июн") -> 6
            value.startsWith("июл") -> 7
            value.startsWith("август") -> 8
            value.startsWith("сентябр") -> 9
            value.startsWith("октябр") -> 10
            value.startsWith("ноябр") -> 11
            value.startsWith("декабр") -> 12
            else -> null
        }
    }

    private fun weekdayNumber(day: String): Int? = when {
        day.startsWith("понедельник") || day == "monday" -> 1
        day.startsWith("вторник") || day == "tuesday" -> 2
        day.startsWith("сред") || day == "wednesday" -> 3
        day.startsWith("четверг") || day == "thursday" -> 4
        day.startsWith("пятниц") || day == "friday" -> 5
        day.startsWith("суббот") || day == "saturday" -> 6
        day.startsWith("воскресень") || day == "sunday" -> 7
        else -> null
    }

    private fun parseTime(message: String): ParsedTime {
        specialTime.find(message)?.let { match ->
            val word = match.groupValues[1].lowercase(Locale.ROOT)
            val time = if (word == "полдень" || word == "noon") LocalTime.NOON else LocalTime.MIDNIGHT
            return ParsedTime(time, match.range.first, match.range.last + 1)
        }

        val explicit = explicitTime.find(message)
        val amPm = standaloneAmPmTime.find(message)
        val match = explicit ?: amPm ?: clockTime.find(message) ?: return ParsedTime(null)
        val hour = match.groupValues[1].toIntOrNull() ?: return ParsedTime(null, ambiguous = true)
        val hasExplicitMinutes = amPm == null && match.groupValues[2].isNotBlank()
        val minute = if (amPm != null) 0 else {
            match.groupValues[2].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        }
        val suffix = when {
            explicit != null -> match.groupValues[3].lowercase(Locale.ROOT)
            amPm != null -> match.groupValues[2].lowercase(Locale.ROOT)
            else -> ""
        }
        val hasEnglishAtPrefix = explicit != null && match.value.startsWith("at", ignoreCase = true)
        if (hour !in 0..23 || minute !in 0..59) return ParsedTime(null, ambiguous = true)

        if (suffix.isBlank() && hour in 1..12 && (!hasExplicitMinutes || hasEnglishAtPrefix)) {
            return ParsedTime(null, match.range.first, match.range.last + 1, ambiguous = true)
        }

        val normalizedHour = when (suffix) {
            "вечера", "дня", "pm" -> if (hour in 1..11) hour + 12 else hour
            "утра", "ночи", "am" -> if (hour == 12) 0 else hour
            else -> hour
        }
        if (normalizedHour !in 0..23) return ParsedTime(null, ambiguous = true)
        return ParsedTime(
            LocalTime.of(normalizedHour, minute),
            match.range.first,
            match.range.last + 1
        )
    }

    private fun extractTitle(message: String): String {
        var title = message.trim()
        title = leadingCommand.replaceFirst(title, "")
        title = calendarFiller.replace(title, " ")
        title = trailingConnector.replace(title, "")
        title = leadingConnector.replace(title, "")
        title = whitespace.replace(title, " ").trim(' ', ',', ';', ':', '.', '!', '?', '«', '»', '"', '\'')
        title = when {
            Regex("(?iu)^встречу\\b").containsMatchIn(title) ->
                "Встреча" + title.replaceFirst(Regex("(?iu)^встречу"), "").let { rest -> rest }
            Regex("(?iu)^(?:событие|мероприятие)\\b\\s*[:,-]?\\s*").containsMatchIn(title) ->
                Regex("(?iu)^(?:событие|мероприятие)\\b\\s*[:,-]?\\s*").replaceFirst(title, "")
            else -> title
        }
        title = trailingPoliteness.replace(title, "")
        title = whitespace.replace(title, " ").trim(' ', ',', ';', ':', '.', '!', '?', '«', '»', '"', '\'')
        if (title.isBlank()) return ""
        return title.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
    }
}
