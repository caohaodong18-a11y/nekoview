package io.nekoview.player.core.media

import java.util.Locale

data class ParsedMediaInfo(
    val rawName: String,
    val title: String,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val releaseGroup: String? = null,
    val resolution: String? = null,
    val videoCodec: String? = null,
    val dynamicRange: String? = null,
    val isLikelyAnime: Boolean = false,
) {
    val episodeLabel: String?
        get() = when {
            season != null && episode != null -> "S%02dE%02d".format(Locale.ROOT, season, episode)
            episode != null -> "E%02d".format(Locale.ROOT, episode)
            else -> null
        }

    val badges: List<String>
        get() = buildList {
            resolution?.let(this::add)
            dynamicRange?.let(this::add)
            videoCodec?.let(this::add)
            if (isLikelyAnime) add("Anime")
        }
}

/**
 * Pure, deterministic parser for messy anime/movie/TV release filenames.
 * Tested against real-world subgroup naming conventions.
 */
object FilenameParser {

    private val VIDEO_EXTENSIONS = setOf(
        "mkv", "mp4", "avi", "mov", "wmv", "flv", "webm", "m2ts", "ts", "mpg", "mpeg", "m4v", "rmvb", "iso",
    )

    private val SUBTITLE_EXTENSIONS = setOf("ass", "ssa", "srt", "vtt", "sup", "sub", "idx")

    private val LEADING_BRACKET_GROUP = Regex("""^\s*[\[\(【（]([^\]\)】）]{1,36})[\]\)】）]\s*""")
    private val BRACKET_TAG = Regex("""[\[\(【（]([^\]\)】）]*)[\]\)】）]""")
    private val BRACKET_EP_ONLY = Regex("""(?i)^(?:ep?\.?\s*)?(\d{1,4})(?:v\d+)?$|^第\s*(\d{1,4})\s*[话集期]$""")
    private val BRACKET_NOISE_TAG = Regex(
        """(?i)^(?:\d{1,2}月新番|新番|完结|全\d+[话集]|合集|简繁|简体|繁体|双语|简日|繁日|中字|内嵌|内封|外挂|国语|粤语|日配|baha|webrip|web-?dl|bdrip|bluray|hevc|avc|x265|x264|h\.?265|h\.?264|10bit|8bit|hi10p?|1080p|2160p|720p|4k|uhd|aac|flac|opus|ass|srt|mp4|mkv|chs|cht|jpn|sc|tc|gb|big5|v\d+|sp|ova|oad|raws?|[\da-f]{8})$""",
    )
    private val RESOLUTION_REGEX = Regex("""(?i)\b(2160p|4k|uhd|1440p|1080p|1080i|720p|480p)\b""")
    private val CODEC_REGEX = Regex("""(?i)\b(x265|h\.?265|hevc|x264|h\.?264|avc|av1|vp9|hi10p?|10bit|8bit)\b""")
    private val DV_REGEX = Regex("""(?i)(?<![a-z0-9])(dolby[\s._-]*vision|dovi|dv)(?![a-z0-9])""")
    private val HDR10_PLUS_REGEX = Regex("""(?i)(?<![a-z0-9])(hdr10\+|hdr10plus)(?![a-z0-9])""")
    private val HDR_REGEX = Regex("""(?i)(?<![a-z0-9])(hdr10|hdr|hlg)(?![a-z0-9])""")
    private val SEASON_EP_REGEX = Regex("""(?i)(?<![a-z0-9])S(\d{1,2})[\s._-]*E(\d{1,4})(?:v\d+)?(?![a-z0-9])""")
    private val X_SEASON_EP_REGEX = Regex("""(?i)\b(\d{1,2})x(\d{2,3})\b""")
    private val CN_EP_REGEX = Regex("""第\s*(\d{1,4})\s*[话集期]""")
    private val DASH_EP_REGEX = Regex("""(?:\s+-\s+|\s+EP?\.?\s*)(\d{1,4})(?:v\d+)?(?:\b|\s|\[|$)""", RegexOption.IGNORE_CASE)
    private val YEAR_REGEX = Regex("""(?<!\d)(19\d{2}|20\d{2})(?!\d)""")
    private val JUNK_SUFFIX_REGEX = Regex(
        """(?i)\b(bluray|bdrip|remux|web-?dl|webrip|hdtv|dts-?hd|truehd|atmos|flac|aac|ac3|ddp\d?\.\d?|opus|ma|dual[\s._-]*audio|multi|chs|cht|sc|tc|gb|big5|ass|srt|sub|subs|v\d+|proper|repack|internal|hdr|hdr10\+?|hlg|dovi|dv|hevc|avc|av1|x264|x265|h\.?264|h\.?265|10bit|8bit|hi10p?|2160p|1440p|1080p|1080i|720p|480p|4k|uhd|nf|amzn|atvp|dsnp|max|baha|cr|bilibili)\b.*$""",
    )
    private val ANIME_HINT_REGEX = Regex(
        """(?i)\b(bdrip|10bit|hi10p|flac|opus|ass|chs|cht|sub|subs|lilith-raws|vcbs|vcb-studio|nekomoe|kisssub|dmhy|loli|sweet|subsplease|erai-raws|judas|yameii)\b|第\s*\d+\s*话|字幕组|压制|新番|动漫|番剧""",
    )
    private val MULTI_SPACE = Regex("""\s+""")

    fun isVideoFile(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in VIDEO_EXTENSIONS
    }

    fun isSubtitleFile(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUBTITLE_EXTENSIONS
    }

    fun parse(rawFileName: String): ParsedMediaInfo {
        val withoutExt = rawFileName.substringBeforeLast('.', rawFileName).trim()
        var working = withoutExt

        var releaseGroup: String? = null
        val leadingGroupMatch = LEADING_BRACKET_GROUP.find(working)
        if (leadingGroupMatch != null) {
            val candidate = leadingGroupMatch.groupValues[1].trim()
            if (candidate.isNotEmpty() && !candidate.all { it.isDigit() }) {
                releaseGroup = candidate
                working = working.removeRange(leadingGroupMatch.range).trim()
            }
        }

        val resolution = RESOLUTION_REGEX.find(withoutExt)?.groupValues?.get(1)?.let { token ->
            when (token.lowercase(Locale.ROOT)) {
                "2160p", "4k", "uhd" -> "4K"
                else -> token.uppercase(Locale.ROOT).replace("P", "p").replace("I", "i")
            }
        }

        val dynamicRange = when {
            DV_REGEX.containsMatchIn(withoutExt) -> "DV"
            HDR10_PLUS_REGEX.containsMatchIn(withoutExt) -> "HDR10+"
            HDR_REGEX.containsMatchIn(withoutExt) -> HDR_REGEX.find(withoutExt)!!.groupValues[1].uppercase(Locale.ROOT)
            else -> null
        }

        val videoCodec = CODEC_REGEX.find(withoutExt)?.groupValues?.get(1)?.let { token ->
            when (val lower = token.lowercase(Locale.ROOT).replace(".", "")) {
                "x265", "h265", "hevc" -> "HEVC"
                "x264", "h264", "avc" -> "H.264"
                "av1" -> "AV1"
                "vp9" -> "VP9"
                "hi10", "hi10p" -> "Hi10P"
                "10bit" -> "10bit"
                else -> lower.uppercase(Locale.ROOT)
            }
        }

        var season: Int? = null
        var episode: Int? = null
        var cutIndex = working.length

        val seMatch = SEASON_EP_REGEX.find(working)
        val xSeMatch = X_SEASON_EP_REGEX.find(working)
        val cnEpMatch = CN_EP_REGEX.find(working)
        val dashEpMatch = DASH_EP_REGEX.find(working)

        when {
            seMatch != null -> {
                season = seMatch.groupValues[1].toIntOrNull()
                episode = seMatch.groupValues[2].toIntOrNull()
                cutIndex = minOf(cutIndex, seMatch.range.first)
            }
            xSeMatch != null -> {
                season = xSeMatch.groupValues[1].toIntOrNull()
                episode = xSeMatch.groupValues[2].toIntOrNull()
                cutIndex = minOf(cutIndex, xSeMatch.range.first)
            }
            cnEpMatch != null -> {
                episode = cnEpMatch.groupValues[1].toIntOrNull()
                cutIndex = minOf(cutIndex, cnEpMatch.range.first)
            }
            dashEpMatch != null -> {
                val ep = dashEpMatch.groupValues[1].toIntOrNull()
                // Guard against years like "- 2024" being misread as episode numbers.
                if (ep != null && ep in 1..1999 && !(ep in 1900..2099)) {
                    episode = ep
                    cutIndex = minOf(cutIndex, dashEpMatch.range.first)
                }
            }
        }

        val yearMatches = YEAR_REGEX.findAll(working).toList()
        val year = yearMatches.firstOrNull { match ->
            val value = match.groupValues[1].toIntOrNull() ?: return@firstOrNull false
            value in 1920..2035 && match.range.first > 0
        }?.let { match ->
            if (episode == null) {
                cutIndex = minOf(cutIndex, match.range.first)
            }
            match.groupValues[1].toIntOrNull()
        }

        var titleCandidate = working.substring(0, cutIndex)
        // Handle multi-bracket subgroup releases like "[Nekomoe kissaten][7月新番][败犬女主太多了！][01][1080p]"
        // where stripping all [...] would otherwise wipe out the actual anime title!
        val strippedOutside = BRACKET_TAG.replace(titleCandidate, " ").trim(' ', '-', '_', '.', '—', '–')
        if (strippedOutside.length < 2) {
            val bracketTokens = BRACKET_TAG.findAll(working).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
            val pickedTitle = bracketTokens.firstOrNull { tok ->
                !BRACKET_EP_ONLY.matches(tok) &&
                    !BRACKET_NOISE_TAG.matches(tok) &&
                    !RESOLUTION_REGEX.matches(tok) &&
                    !CODEC_REGEX.matches(tok) &&
                    !tok.all { it.isDigit() }
            }
            if (episode == null) {
                for (tok in bracketTokens) {
                    val m = BRACKET_EP_ONLY.find(tok)
                    if (m != null) {
                        val ep = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull()
                        if (ep != null && ep in 1..1999 && !(ep in 1900..2099)) {
                            episode = ep
                            break
                        }
                    }
                }
            }
            if (!pickedTitle.isNullOrBlank()) {
                titleCandidate = pickedTitle
            }
        } else {
            titleCandidate = strippedOutside
        }

        titleCandidate = titleCandidate.replace('_', ' ').replace('.', ' ')
        titleCandidate = JUNK_SUFFIX_REGEX.replace(titleCandidate, "")
        titleCandidate = titleCandidate.trim(' ', '-', '_', '.', '—', '–')
        titleCandidate = MULTI_SPACE.replace(titleCandidate, " ").trim()

        val finalTitle = titleCandidate.ifEmpty {
            withoutExt.replace('_', ' ').replace('.', ' ').trim()
        }

        val hasLeadingAnimeGroup = releaseGroup != null &&
            !releaseGroup.equals("4K", ignoreCase = true) &&
            !releaseGroup.equals("HDR", ignoreCase = true)
        val isLikelyAnime = (hasLeadingAnimeGroup && episode != null && season == null) ||
            ANIME_HINT_REGEX.containsMatchIn(withoutExt)

        return ParsedMediaInfo(
            rawName = rawFileName,
            title = finalTitle,
            year = year,
            season = season,
            episode = episode,
            releaseGroup = releaseGroup,
            resolution = resolution,
            videoCodec = videoCodec,
            dynamicRange = dynamicRange,
            isLikelyAnime = isLikelyAnime,
        )
    }
}
