package com.itsnotmyday.cade

/**
 * Deterministic parsing for explicit map/navigation commands.
 *
 * The Mobile Actions FunctionGemma checkpoint is useful for selecting the
 * function, but a short place query is more reliably extracted from the
 * original utterance than copied from unconstrained model output.
 */
internal object MapQueryParser {
    private val mapIntentPatterns = listOf(
        Regex("(?iu)\\bна\\s+карте\\b"),
        Regex("(?iu)\\b(?:открой(?:те)?|открыть)\\s+карту\\b"),
        Regex("(?iu)\\b(?:покажи(?:те)?|показать)\\s+карту\\b"),
        Regex("(?iu)\\bмаршрут\\b"),
        Regex("(?iu)\\bкак\\s+(?:добраться|доехать|проехать|пройти|попасть)\\b"),
        Regex("(?iu)\\bгде\\s+(?:находится|находятся|расположен|расположена|расположено|расположены)\\b"),
        Regex("(?iu)\\bнайди(?:те)?\\s+ближайш[а-яё]*\\b"),
        Regex("(?iu)\\bshow(?:\\s+me)?\\s+on\\s+(?:the\\s+)?map\\b"),
        Regex("(?iu)\\bshow\\s+.+\\s+on\\s+(?:the\\s+)?map\\b"),
        Regex("(?iu)\\bshow\\s+map\\b"),
        Regex("(?iu)\\bopen\\s+(?:the\\s+)?map\\b"),
        Regex("(?iu)\\bdirections\\s+to\\b"),
        Regex("(?iu)\\bwhere\\s+is\\b")
    )

    private val mapAppOnlyPatterns = listOf(
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?(?:открой(?:те)?|открыть)\\s+(?:мне\\s+)?карту(?:\\s*,?\\s*пожалуйста)?\\s*[.!?]*$"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?(?:покажи(?:те)?|показать)\\s+карту(?:\\s*,?\\s*пожалуйста)?\\s*[.!?]*$"),
        Regex("(?iu)^\\s*(?:please\\s+)?(?:open\\s+(?:the\\s+)?map|show\\s+map)\\s*[.!?]*$")
    )

    private val leadingInstructionPatterns = listOf(
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?(?:покажи(?:те)?|показать)\\s+(?:мне[,]?\\s+)?(?:на\\s+карте\\s+)?"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?(?:открой(?:те)?|открыть)\\s+(?:мне\\s+)?карту\\s*"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?где\\s+(?:находится|находятся|расположен|расположена|расположено|расположены)\\s+"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?как\\s+(?:добраться|доехать|проехать|пройти|попасть)\\s+(?:(?:до|к|ко|в|во)\\s+)?"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?(?:проложи(?:те)?|построй(?:те)?)\\s+маршрут\\s+(?:(?:до|к|ко|в|во)\\s+)?"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?маршрут\\s+(?:(?:до|к|ко|в|во)\\s+)?"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?(?:найди(?:те)?|найти)\\s+ближайш[а-яё]*\\s+"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?(?:и\\s+)?(?:найди(?:те)?|найти|покажи(?:те)?|показать)\\s+(?:мне\\s+)?(?:на\\s+карте\\s+)?"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?(?:show(?:\\s+me)?\\s+on\\s+(?:the\\s+)?map|show\\s+on\\s+(?:the\\s+)?map)\\s+"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?show(?:\\s+me)?\\s+"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?open\\s+(?:the\\s+)?map\\s*"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?directions\\s+to\\s+"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?where\\s+is\\s+"),
        Regex("(?iu)^\\s*(?:пожалуйста\\s+)?(?:до|к|ко|в|во|to|in|at)\\s+")
    )

    private val trailingMapPhrase = Regex("(?iu)\\s+(?:на\\s+карте|на\\s+карту|по\\s+карте|on\\s+(?:the\\s+)?map)\\s*$")
    private val leadingSeparators = Regex("^[\\s,;:.!?—–-]+")
    private val leadingPreposition = Regex("(?iu)^(?:до|к|ко|в|во|на|to|in|at)\\s+")
    private val trailingPoliteness = Regex("(?iu)\\s+(?:пожалуйста|please)\\s*$")
    private val whitespace = Regex("\\s+")

    fun isMapIntent(message: String): Boolean {
        val normalized = message.replace('ё', 'е')
        return mapIntentPatterns.any { it.containsMatchIn(normalized) }
    }

    fun isOpenMapAppRequest(message: String): Boolean =
        mapAppOnlyPatterns.any { it.matches(message) }

    /**
     * Returns only the destination/search phrase, preserving its original
     * spelling and capitalization. Returns null when no place was named.
     */
    fun extractQuery(message: String): String? {
        var query = message.trim()
        var changed = true
        var passes = 0

        while (changed && passes++ < 8) {
            val before = query
            query = leadingSeparators.replace(query, "")
            val prefix = leadingInstructionPatterns.firstOrNull { it.containsMatchIn(query) }
            if (prefix != null) {
                query = prefix.replaceFirst(query, "")
            }
            changed = query != before
        }

        query = trailingMapPhrase.replace(query, "")
        query = trailingPoliteness.replace(query, "")
        query = leadingPreposition.replace(query, "")
        query = leadingSeparators.replace(query, "")
        query = whitespace.replace(query, " ").trim()
        query = query.trim(' ', ',', ';', ':', '.', '!', '?', '«', '»', '"', '\'')

        return query.takeIf { it.isNotBlank() }
    }
}
