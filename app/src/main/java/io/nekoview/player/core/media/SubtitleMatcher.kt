package io.nekoview.player.core.media

import io.nekoview.player.core.cloud.CloudFileEntry
import java.util.Locale

data class SubtitleMatch(
    val entry: CloudFileEntry,
    val score: Int,
    val languageHint: String,
)

/**
 * Pure heuristic matcher that finds best external subtitle files in the same folder
 * for a given video file (e.g. "Frieren - 01.mkv" -> "Frieren - 01.sc.ass").
 */
object SubtitleMatcher {

    private val LANG_TOKENS = listOf(
        "chs" to ("简中" to 30),
        "sc" to ("简中" to 28),
        "gb" to ("简中" to 25),
        "zh-cn" to ("简中" to 30),
        "zh-hans" to ("简中" to 30),
        "cht" to ("繁中" to 22),
        "tc" to ("繁中" to 20),
        "big5" to ("繁中" to 18),
        "zh-tw" to ("繁中" to 22),
        "zh-hant" to ("繁中" to 22),
        "zh" to ("中文" to 24),
        "jpsc" to ("简日双语" to 36),
        "jptc" to ("繁日双语" to 32),
        "scjp" to ("简日双语" to 36),
        "tcjp" to ("繁日双语" to 32),
        "bilingual" to ("双语" to 34),
        "eng" to ("英文" to 10),
        "en" to ("英文" to 8),
        "jpn" to ("日文" to 6),
    )

    private val FORMAT_BONUS = mapOf(
        "ass" to 18,
        "ssa" to 16,
        "srt" to 10,
        "vtt" to 6,
    )

    fun findMatches(videoName: String, folderEntries: List<CloudFileEntry>): List<SubtitleMatch> {
        val videoStem = videoName.substringBeforeLast('.', videoName).trim()
        val videoStemLower = videoStem.lowercase(Locale.ROOT)
        val parsedVideo = FilenameParser.parse(videoName)

        return folderEntries
            .asSequence()
            .filter { !it.isDirectory && FilenameParser.isSubtitleFile(it.name) }
            .mapNotNull { entry ->
                val subStem = entry.name.substringBeforeLast('.', entry.name).trim()
                val subStemLower = subStem.lowercase(Locale.ROOT)
                val ext = entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT)

                var score = 0
                when {
                    subStemLower == videoStemLower -> score += 120
                    subStemLower.startsWith(videoStemLower) -> score += 100
                    videoStemLower.startsWith(subStemLower) -> score += 85
                    else -> {
                        val parsedSub = FilenameParser.parse(entry.name)
                        val sameEpisode = parsedVideo.episode != null &&
                            parsedVideo.episode == parsedSub.episode &&
                            (parsedVideo.season == null || parsedSub.season == null || parsedVideo.season == parsedSub.season)
                        if (sameEpisode) {
                            score += 65
                            val videoTitleTokens = tokenize(parsedVideo.title)
                            val subTitleTokens = tokenize(parsedSub.title)
                            if (videoTitleTokens.isNotEmpty() && videoTitleTokens.intersect(subTitleTokens).isNotEmpty()) {
                                score += 25
                            }
                        } else {
                            return@mapNotNull null
                        }
                    }
                }

                // Prefer ASS/SSA for styled anime subtitles.
                score += FORMAT_BONUS[ext] ?: 0

                val (langLabel, langScore) = detectLanguage(subStemLower)
                score += langScore

                SubtitleMatch(entry = entry, score = score, languageHint = langLabel)
            }
            .sortedByDescending { it.score }
            .toList()
    }

    private fun detectLanguage(lowerName: String): Pair<String, Int> {
        val tokens = tokenize(lowerName)
        var bestLabel = "默认"
        var bestScore = 0
        for ((token, pair) in LANG_TOKENS) {
            if (token in tokens || lowerName.contains(".$token") || lowerName.contains("_$token") || lowerName.contains("[$token]")) {
                if (pair.second > bestScore) {
                    bestLabel = pair.first
                    bestScore = pair.second
                }
            }
        }
        return bestLabel to bestScore
    }

    private fun tokenize(text: String): Set<String> = text
        .lowercase(Locale.ROOT)
        .split(Regex("""[\s._\-\[\]()【】（）]+"""))
        .filter { it.isNotBlank() }
        .toSet()
}
