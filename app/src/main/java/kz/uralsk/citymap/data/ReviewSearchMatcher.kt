package kz.uralsk.citymap.data

import kotlin.math.abs
import kotlin.math.min

internal data class ReviewSnippetMatch(
    val snippet: String,
    val score: Int,
)

/**
 * Умный поиск по текстам отзывов (пользовательских и 2ГИС):
 * поддерживает русские/казахские окончания, частые опечатки (например, «стомотолог» -> «стоматолог»)
 * и выделяет короткую цитату вокруг найденного фрагмента.
 */
internal object ReviewSearchMatcher {

    private val stopWords = setOf(
        "в", "во", "на", "по", "с", "со", "к", "ко", "от", "до", "из", "у", "о", "об",
        "и", "а", "но", "или", "да", "не", "ни", "же", "ли", "бы",
        "где", "тут", "там", "очень", "самый", "самая", "самое", "самые", "просто",
        "есть", "был", "была", "были", "будет", "это", "этот", "эта", "эти", "для", "про",
    )

    private val commonTypos = mapOf(
        "стомотолог" to "стоматолог",
        "стомотология" to "стоматология",
        "стомотологи" to "стоматологи",
        "стаматолог" to "стоматолог",
        "стаматология" to "стоматология",
        "рестаран" to "ресторан",
        "пицерия" to "пиццерия",
        "кафейня" to "кофейня",
        "кофеиня" to "кофейня",
        "шашлычьная" to "шашлычная",
        "парекмахер" to "парикмахер",
        "парекмахерская" to "парикмахерская",
        "бальница" to "больница",
        "поликлинека" to "поликлиника",
        "педеатр" to "педиатр",
        "терапефт" to "терапевт",
        "гиниколог" to "гинеколог",
        "гениколог" to "гинеколог",
        "офтальмолаг" to "офтальмолог",
        "масажист" to "массажист",
        "масаж" to "массаж",
        "гостинеца" to "гостиница",
        "отельчик" to "отель",
        "дешовый" to "дешевый",
        "дешовая" to "дешевая",
        "дешовое" to "дешевое",
        "фкусный" to "вкусный",
        "фкусная" to "вкусная",
        "фкусное" to "вкусное",
        "хароший" to "хороший",
        "харошая" to "хорошая",
    )

    private val tokenRegex = Regex("[\\p{L}\\p{Nd}]+")

    fun normalizeQueryForDgis(rawQuery: String): String {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.split(Regex("\\s+")).joinToString(" ") { word ->
            val lower = word.lowercase().replace('ё', 'е')
            commonTypos[lower] ?: word
        }
    }

    fun extractTokens(raw: String): List<String> {
        val cleaned = normalizeQueryForDgis(raw).lowercase().replace('ё', 'е')
        val all = tokenRegex.findAll(cleaned).map { it.value }.toList()
        val meaningful = all.filter { it.length >= 3 && it !in stopWords }
        return if (meaningful.isNotEmpty()) meaningful else all.filter { it.length >= 2 }
    }

    fun matchText(
        reviewText: String,
        queryTokens: List<String>,
        placeContext: String = "",
    ): ReviewSnippetMatch? {
        if (reviewText.isBlank() || queryTokens.isEmpty()) return null
        val lowerText = reviewText.lowercase().replace('ё', 'е')
        val wordMatches = tokenRegex.findAll(lowerText).toList()
        if (wordMatches.isEmpty()) return null

        val contextWords = if (placeContext.isNotBlank()) {
            tokenRegex.findAll(placeContext.lowercase().replace('ё', 'е')).map { it.value }.toList()
        } else {
            emptyList()
        }

        var matchedInReview = 0
        var matchedInContext = 0
        var totalScore = 0
        var firstHitRange: IntRange? = null

        for (q in queryTokens) {
            val qStem = stem(q)
            var bestForToken = 0
            var bestRange: IntRange? = null
            for (wm in wordMatches) {
                val w = wm.value
                val score = tokenSimilarityScore(q, qStem, w)
                if (score > bestForToken) {
                    bestForToken = score
                    bestRange = wm.range
                    if (score >= 10) break
                }
            }
            if (bestForToken > 0) {
                matchedInReview++
                totalScore += bestForToken
                if (firstHitRange == null) firstHitRange = bestRange
            } else if (contextWords.isNotEmpty()) {
                val inCtx = contextWords.any { tokenSimilarityScore(q, qStem, it) >= 6 }
                if (inCtx) {
                    matchedInContext++
                    totalScore += 4
                }
            }
        }

        // Хотя бы 1 значимое слово запроса обязано совпасть непосредственно в тексте отзыва.
        if (matchedInReview == 0) return null

        val covered = matchedInReview + matchedInContext
        val required = when {
            queryTokens.size <= 2 -> queryTokens.size
            else -> ((queryTokens.size * 2) + 2) / 3
        }
        if (covered < required) return null

        val hitRange = firstHitRange ?: return null
        val snippet = buildSnippet(reviewText.trim().replace(Regex("\\s+"), " "), hitRange)
        val fullReviewBonus = if (matchedInReview >= queryTokens.size) 25 else 0
        return ReviewSnippetMatch(
            snippet = snippet,
            score = totalScore + matchedInReview * 6 + fullReviewBonus,
        )
    }

    private fun tokenSimilarityScore(q: String, qStem: String, word: String): Int {
        if (word == q) return 10
        if (qStem.length >= 4 && word.startsWith(qStem)) return 9
        if (q.length >= 4 && word.contains(q)) return 8
        val wStem = stem(word)
        if (qStem.length >= 4 && wStem == qStem) return 8
        if (qStem.length >= 5 && wStem.length >= 5 && abs(qStem.length - wStem.length) <= 2) {
            val maxDist = if (qStem.length >= 8) 2 else 1
            val dist = levenshtein(qStem, wStem, maxDist)
            if (dist <= maxDist) return 7 - dist
        }
        if (q.length >= 5 && word.length >= 5 && abs(q.length - word.length) <= 2) {
            val maxDist = if (q.length >= 8) 2 else 1
            val dist = levenshtein(q, word, maxDist)
            if (dist <= maxDist) return 6 - dist
        }
        return 0
    }

    private fun stem(word: String): String {
        if (word.length <= 4) return word
        val suffixes = listOf(
            "остями", "ами", "ями", "ого", "его", "ому", "ему", "ыми", "ими",
            "иях", "ать", "ять", "ить", "еть", "ова", "ева", "ная", "ный", "ное", "ные",
            "ий", "ый", "ой", "ая", "яя", "ое", "ее", "ые", "ие", "ов", "ев", "ей",
            "ом", "ем", "ам", "ям", "ах", "ях", "ую", "юю", "их", "ых", "ть", "ся",
            "а", "я", "о", "е", "и", "ы", "у", "ю",
        )
        for (suf in suffixes) {
            if (word.length - suf.length >= 4 && word.endsWith(suf)) {
                return word.dropLast(suf.length)
            }
        }
        return word
    }

    private fun levenshtein(a: String, b: String, limit: Int): Int {
        val m = a.length
        val n = b.length
        if (abs(m - n) > limit) return limit + 1
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            var rowMin = curr[0]
            val ai = a[i - 1]
            for (j in 1..n) {
                val cost = if (ai == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                if (curr[j] < rowMin) rowMin = curr[j]
            }
            if (rowMin > limit) return limit + 1
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }

    private fun buildSnippet(cleanText: String, hitRange: IntRange): String {
        if (cleanText.length <= 105) return "«$cleanText»"
        val start = (hitRange.first - 28).coerceAtLeast(0)
        val end = (start + 102).coerceAtMost(cleanText.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < cleanText.length) "…" else ""
        return "«$prefix${cleanText.substring(start, end).trim()}$suffix»"
    }
}
