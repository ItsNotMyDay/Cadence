package com.itsnotmyday.cade

import org.json.JSONObject
import java.util.Locale

/**
 * Parses explicit timer requests without relying on FunctionGemma to invent
 * duration arguments. Android's system Clock app receives the final seconds.
 */
internal object TimerCommandParser {
    private val numberWords = mapOf(
        "один" to 1.0, "одна" to 1.0, "одну" to 1.0, "одно" to 1.0,
        "два" to 2.0, "две" to 2.0, "три" to 3.0, "четыре" to 4.0,
        "пять" to 5.0, "шесть" to 6.0, "семь" to 7.0, "восемь" to 8.0,
        "девять" to 9.0, "десять" to 10.0, "одиннадцать" to 11.0,
        "двенадцать" to 12.0, "тринадцать" to 13.0, "четырнадцать" to 14.0,
        "пятнадцать" to 15.0, "шестнадцать" to 16.0, "семнадцать" to 17.0,
        "восемнадцать" to 18.0, "девятнадцать" to 19.0, "двадцать" to 20.0,
        "тридцать" to 30.0, "сорок" to 40.0, "пятьдесят" to 50.0,
        "шестьдесят" to 60.0, "полтора" to 1.5, "полторы" to 1.5
    )

    private val durationPart = Regex(
        """(?iu)(\\d+(?:[.,]\\d+)?|полтора|полторы|одиннадцать|двенадцать|тринадцать|четырнадцать|пятнадцать|шестнадцать|семнадцать|восемнадцать|девятнадцать|двадцать|тридцать|сорок|пятьдесят|шестьдесят|один|одна|одну|одно|два|две|три|четыре|пять|шесть|семь|восемь|девять|десять)\\s*(час(?:а|ов)?|ч\\.?|h(?:ours?|rs?)?|мин(?:ут(?:а|ы|у)?)?\\.?|м\\.?|m(?:in(?:ute)?s?)?|сек(?:унд(?:а|ы|у)?)?\\.?|с\\.?|s(?:ec(?:ond)?s?)?)(?=\\s|[,.;!?]|$)"""
    )
    private val clockDuration = Regex("""(?<!\\d)(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?!\\d)""")
    private val startVerb = Regex(
        """(?iu)\\b(?:постав\\w*|установ\\w*|запуст\\w*|завед\\w*|включ\\w*|созда\\w*|начни|start|set)\\b"""
    )
    private val cancelOrStatus = listOf(
        "отмен", "удал", "выключ", "останов", "стоп", "сколько осталось",
        "проверь", "покажи", "состояние", "статус"
    )

    fun isSetIntent(userMessage: String): Boolean {
        val text = normalize(userMessage)
        if (!Regex("""(?iu)\\b(?:таймер|timer)\\b""").containsMatchIn(text)) return false
        if (cancelOrStatus.any { it in text }) return false
        return startVerb.containsMatchIn(text) || parseSeconds(text) != null
    }

    fun parseArguments(userMessage: String): JSONObject? =
        parseSeconds(userMessage)?.let { seconds ->
            JSONObject().put("seconds", seconds).put("label", "Таймер Cade")
        }

    fun parseSeconds(userMessage: String): Int? {
        val text = normalize(userMessage)
        val clock = clockDuration.find(text)
        if (clock != null) {
            val first = clock.groupValues[1].toLongOrNull() ?: return null
            val second = clock.groupValues[2].toLongOrNull() ?: return null
            val third = clock.groupValues[3].takeIf { it.isNotBlank() }?.toLongOrNull()
            val seconds = if (third == null) first * 60L + second
                else first * 3600L + second * 60L + third
            return seconds.takeIf { it in 1L..86_400L }?.toInt()
        }

        var totalSeconds = if (Regex("""(?iu)\\bполчаса\\b""").containsMatchIn(text)) 1_800.0 else 0.0
        var foundQuantity = totalSeconds > 0.0

        for (match in durationPart.findAll(text)) {
            val quantityText = match.groupValues[1].lowercase(Locale.ROOT)
            val quantity = quantityText.replace(',', '.').toDoubleOrNull() ?: numberWords[quantityText]
                ?: continue
            val unit = match.groupValues[2].lowercase(Locale.ROOT).replace(".", "")
            val multiplier = when {
                unit.startsWith("ч") || unit == "h" || unit.startsWith("hr") || unit.startsWith("hour") -> 3_600.0
                unit.startsWith("м") || unit == "m" || unit.startsWith("min") -> 60.0
                else -> 1.0
            }
            totalSeconds += quantity * multiplier
            foundQuantity = true
        }

        if (!foundQuantity) {
            totalSeconds = when {
                Regex("""(?iu)\\bчас(?:а|ов)?\\b""").containsMatchIn(text) -> 3_600.0
                Regex("""(?iu)\\bминут\\w*\\b""").containsMatchIn(text) -> 60.0
                Regex("""(?iu)\\bсекунд\\w*\\b""").containsMatchIn(text) -> 1.0
                else -> return null
            }
        }

        val rounded = totalSeconds.toLong()
        return rounded.takeIf { it in 1L..86_400L }?.toInt()
    }

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace('ё', 'е').replace(Regex("""\\s+"""), " ").trim()
}
