package io.nekoview.player.core.scraper

import io.nekoview.player.core.media.FilenameParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

@Serializable
enum class MediaCategory {
    ANIME,
    MOVIE,
    SERIES,
    UNKNOWN,
}

@Serializable
data class ScrapedMetadata(
    val source: String, // "bangumi" | "tmdb" | "local"
    val externalId: String,
    val title: String,
    val originalTitle: String = "",
    val overview: String = "",
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val rating: Double? = null,
    val year: Int? = null,
    val category: MediaCategory = MediaCategory.UNKNOWN,
)

data class BangumiCandidate(
    val id: String,
    val type: Int,
    val nameCn: String,
    val nameOrig: String,
    val summary: String,
    val posterUrl: String?,
    val rating: Double?,
    val year: Int?,
)

class DualSourceScraper(
    private val tmdbCredentialProvider: () -> String,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    // Bounded in-memory cache avoids hammering APIs for 12+ episodes of the same anime.
    private val queryCache = object : LinkedHashMap<String, ScrapedMetadata?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ScrapedMetadata?>?): Boolean =
            size > MAX_QUERY_CACHE_SIZE
    }

    /**
     * @param rawFileName video filename (e.g. "01.mkv" or "[Lilith-Raws] 暗杀教室 - 01.mkv")
     * @param parentFolderName optional parent folder name (e.g. "暗杀教室"), used when filename is episode-only.
     */
    suspend fun scrape(
        rawFileName: String,
        parentFolderName: String? = null,
    ): ScrapedMetadata = withContext(Dispatchers.IO) {
        val parsed = FilenameParser.parse(rawFileName)
        val candidates = buildQueryCandidates(parsed.title, parentFolderName, parsed.isLikelyAnime)
        val primaryQuery = candidates.firstOrNull().orEmpty().ifBlank { parsed.title }
        val useAnimeHint = parsed.isLikelyAnime || looksLikeAnimeFolder(parentFolderName)
        val cacheKey = "${primaryQuery.lowercase(Locale.ROOT)}|${parsed.year ?: ""}|$useAnimeHint"

        synchronized(queryCache) {
            if (queryCache.containsKey(cacheKey)) {
                queryCache[cacheKey]?.let { return@withContext it }
            }
        }

        val tmdbToken = tmdbCredentialProvider().trim()
        var fetched: ScrapedMetadata? = null
        for (query in candidates) {
            fetched = if (useAnimeHint) {
                searchBangumi(query, parsed.year, subjectType = 2)
                    ?: if (tmdbToken.isNotBlank()) searchTmdb(query, parsed.year, preferTv = true, tmdbToken) else null
            } else {
                val preferTv = parsed.season != null || parsed.episode != null
                (if (tmdbToken.isNotBlank()) searchTmdb(query, parsed.year, preferTv, tmdbToken) else null)
                    ?: searchBangumi(query, parsed.year, subjectType = 2)
                    ?: searchBangumi(query, parsed.year, subjectType = 6)
            }
            if (fetched != null) break
        }

        synchronized(queryCache) {
            queryCache[cacheKey] = fetched
        }

        fetched ?: ScrapedMetadata(
            source = "local",
            externalId = cacheKey,
            title = primaryQuery.ifBlank { parsed.title },
            year = parsed.year,
            category = when {
                useAnimeHint -> MediaCategory.ANIME
                parsed.season != null || parsed.episode != null -> MediaCategory.SERIES
                else -> MediaCategory.MOVIE
            },
        )
    }

    /**
     * Manual override search by user-corrected title from the poster detail dialog.
     */
    suspend fun scrapeByManualTitle(
        manualTitle: String,
        preferAnime: Boolean = true,
    ): Result<ScrapedMetadata> = withContext(Dispatchers.IO) {
        val trimmed = manualTitle.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("片名不能为空"))
        }
        val tmdbToken = tmdbCredentialProvider().trim()
        val meta = if (preferAnime) {
            searchBangumi(trimmed, null, subjectType = 2)
                ?: if (tmdbToken.isNotBlank()) searchTmdb(trimmed, null, preferTv = true, tmdbToken) else null
        } else {
            (if (tmdbToken.isNotBlank()) searchTmdb(trimmed, null, preferTv = false, tmdbToken) else null)
                ?: (if (tmdbToken.isNotBlank()) searchTmdb(trimmed, null, preferTv = true, tmdbToken) else null)
                ?: searchBangumi(trimmed, null, subjectType = 2)
        }
        if (meta != null) Result.success(meta)
        else Result.failure(NoSuchElementException("没有搜到「$trimmed」的匹配条目"))
    }

    /**
     * Bangumi v0 search API with strict filter.type + client-side similarity reranking.
     * Prevents matching unrelated anime, manga, music, or live-action adaptations.
     */
    private fun searchBangumi(
        title: String,
        expectedYear: Int?,
        subjectType: Int = 2,
    ): ScrapedMetadata? = runCatching {
        val bodyJson = buildJsonObject {
            put("keyword", title)
            put("sort", "match")
            putJsonObject("filter") {
                putJsonArray("type") { add(subjectType) }
            }
        }.toString()

        val req = Request.Builder()
            .url("https://api.bgm.tv/v0/search/subjects?limit=10&offset=0")
            .post(bodyJson.toRequestBody(JSON_TYPE))
            .header("User-Agent", BANGUMI_UA)
            .header("Accept", "application/json")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val items = root["data"]?.jsonArray ?: return@runCatching null
            val candidates = items.mapNotNull { elem ->
                val obj = elem.jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val type = obj["type"]?.jsonPrimitive?.intOrNull ?: 0
                val images = obj["images"]?.jsonObject
                val poster = images?.get("large")?.jsonPrimitive?.contentOrNull
                    ?: images?.get("common")?.jsonPrimitive?.contentOrNull
                    ?: images?.get("medium")?.jsonPrimitive?.contentOrNull
                BangumiCandidate(
                    id = id,
                    type = type,
                    nameCn = obj["name_cn"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    nameOrig = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    summary = obj["summary"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    posterUrl = poster,
                    rating = obj["rating"]?.jsonObject?.get("score")?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0.0 },
                    year = obj["date"]?.jsonPrimitive?.contentOrNull?.take(4)?.toIntOrNull(),
                )
            }

            val best = pickBestBangumiCandidate(title, expectedYear, candidates) ?: return@runCatching null
            ScrapedMetadata(
                source = "bangumi",
                externalId = best.id,
                title = best.nameCn.ifBlank { best.nameOrig.ifBlank { title } },
                originalTitle = best.nameOrig,
                overview = best.summary,
                posterUrl = best.posterUrl,
                backdropUrl = best.posterUrl,
                rating = best.rating,
                year = best.year,
                category = if (best.type == 2) MediaCategory.ANIME else MediaCategory.SERIES,
            )
        }
    }.getOrNull()

    private fun searchTmdb(
        title: String,
        year: Int?,
        preferTv: Boolean,
        credential: String,
    ): ScrapedMetadata? = runCatching {
        val isBearer = credential.length > 48 || credential.startsWith("eyJ")
        val encoded = URLEncoder.encode(title, "UTF-8")
        val endpoint = if (preferTv) "tv" else "movie"
        val yearParam = when {
            year == null -> ""
            preferTv -> "&first_air_date_year=$year"
            else -> "&year=$year"
        }
        val keyParam = if (isBearer) "" else "&api_key=$credential"
        val url = "https://api.themoviedb.org/3/search/$endpoint?query=$encoded&language=zh-CN$yearParam$keyParam"

        val reqBuilder = Request.Builder().url(url).get().header("Accept", "application/json")
        if (isBearer) {
            reqBuilder.header("Authorization", "Bearer $credential")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val results = root["results"]?.jsonArray ?: return@runCatching null
            val qNorm = normalizeForMatch(title)
            val item = results.mapNotNull { runCatching { it.jsonObject }.getOrNull() }
                .maxByOrNull { obj ->
                    val t1 = normalizeForMatch(obj["title"]?.jsonPrimitive?.contentOrNull ?: obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    val t2 = normalizeForMatch(obj["original_title"]?.jsonPrimitive?.contentOrNull ?: obj["original_name"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    val y = (obj["release_date"]?.jsonPrimitive?.contentOrNull ?: obj["first_air_date"]?.jsonPrimitive?.contentOrNull.orEmpty()).take(4).toIntOrNull()
                    var s = when {
                        t1 == qNorm || t2 == qNorm -> 1000
                        t1.startsWith(qNorm) || t2.startsWith(qNorm) -> 600
                        t1.contains(qNorm) || t2.contains(qNorm) -> 350
                        else -> (qNorm.toSet().intersect(t1.toSet().union(t2.toSet())).size * 100) / qNorm.length.coerceAtLeast(1)
                    }
                    if (year != null && y == year) s += 200
                    s += ((obj["vote_average"]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 4).toInt()
                    s
                } ?: return@runCatching null
            val id = item["id"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
            val displayTitle = item["title"]?.jsonPrimitive?.contentOrNull
                ?: item["name"]?.jsonPrimitive?.contentOrNull
                ?: title
            val origTitle = item["original_title"]?.jsonPrimitive?.contentOrNull
                ?: item["original_name"]?.jsonPrimitive?.contentOrNull
                ?: ""
            val overview = item["overview"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val posterPath = item["poster_path"]?.jsonPrimitive?.contentOrNull
            val backdropPath = item["backdrop_path"]?.jsonPrimitive?.contentOrNull
            val rating = item["vote_average"]?.jsonPrimitive?.doubleOrNull
            val releaseDate = item["release_date"]?.jsonPrimitive?.contentOrNull
                ?: item["first_air_date"]?.jsonPrimitive?.contentOrNull
                ?: ""

            ScrapedMetadata(
                source = "tmdb",
                externalId = id,
                title = displayTitle,
                originalTitle = origTitle,
                overview = overview,
                posterUrl = posterPath?.let { "https://image.tmdb.org/t/p/w500$it" },
                backdropUrl = backdropPath?.let { "https://image.tmdb.org/t/p/w1280$it" },
                rating = rating?.takeIf { it > 0.0 },
                year = releaseDate.take(4).toIntOrNull(),
                category = if (preferTv) MediaCategory.SERIES else MediaCategory.MOVIE,
            )
        }
    }.getOrNull()

    fun clearCache() {
        synchronized(queryCache) { queryCache.clear() }
    }

    companion object {
        private const val MAX_QUERY_CACHE_SIZE = 300
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val BANGUMI_UA = "Nekoview/1.6 (https://github.com/caohaodong18-a11y/nekoview)"

        private val GENERIC_FOLDER_NAMES = setOf(
            "全部文件", "视频", "电影", "动漫", "番剧", "剧集", "电视剧", "download", "downloads", "movies", "anime", "tv", "video", "videos", "season 1", "season 2", "s1", "s2", "s01", "s02",
        )
        private val EPISODE_ONLY_REGEX = Regex("""(?i)^(ep?\.?\s*)?\d{1,4}(v\d+)?$|^s\d{1,2}e\d{1,4}$|^第\s*\d+\s*[话集期]$""")
        private val NOISE_TOKENS = Regex("""(?i)(全\d+[话集]|完结|未删减|国语|粤语|日配|中字|双语|简繁|简体|繁体|高清|蓝光|超清|合集|ova|sp|bd|web|4k|1080p|720p|2160p|hevc|x265|x264)""")
        private val PUNCT_AND_SPACE = Regex("""[\s._\-:：·,，!！?？/\\()（）\[\]【】《》「」『』~～]+""")

        /**
         * Builds an ordered list of clean search queries (bilingual split, CJK-first extraction,
         * and parent-folder fallback) so subgroup filenames like "[Sub][葬送的芙莉莲 / Sousou no Frieren][01]"
         * hit the exact Bangumi/TMDB entry instead of failing on mixed-language strings.
         */
        fun buildQueryCandidates(
            parsedTitle: String,
            parentFolderName: String?,
            isLikelyAnime: Boolean,
        ): List<String> {
            val out = LinkedHashSet<String>()

            fun addVariants(raw: String) {
                val clean = sanitizeKeyword(raw)
                if (clean.length < 2 || EPISODE_ONLY_REGEX.matches(clean) || clean.all { it.isDigit() }) return
                // Split bilingual titles separated by "/" or "|" (e.g. "葬送的芙莉莲 / Sousou no Frieren")
                if (clean.contains('/') || clean.contains('|') || clean.contains('｜')) {
                    val parts = clean.split('/', '|', '｜').map { sanitizeKeyword(it) }.filter { it.length >= 2 }
                    // Prioritize CJK segment first, then others
                    parts.filter { containsCjk(it) }.forEach(out::add)
                    parts.filterNot { containsCjk(it) }.forEach(out::add)
                }
                // If mixed CJK + long Latin tail (e.g. "进击的巨人 Attack on Titan"), prefer pure CJK prefix first
                val cjkPrefix = Regex("""^([\u4E00-\u9FFF\u3040-\u30FF0-9：:！!？?·\s]{2,})[\s\-]+[A-Za-z].*$""").find(clean)?.groupValues?.get(1)?.trim()
                if (!cjkPrefix.isNullOrBlank() && cjkPrefix.length >= 2) {
                    out.add(cjkPrefix)
                }
                out.add(clean)
            }

            val cleanedFile = sanitizeKeyword(parsedTitle)
            val cleanedFolder = parentFolderName?.let { sanitizeKeyword(FilenameParser.parse(it).title) }.orEmpty()
            val folderIsUseful = cleanedFolder.length >= 2 &&
                cleanedFolder.lowercase(Locale.ROOT) !in GENERIC_FOLDER_NAMES &&
                !EPISODE_ONLY_REGEX.matches(cleanedFolder)

            val fileIsWeak = cleanedFile.isBlank() ||
                cleanedFile.length < 2 ||
                EPISODE_ONLY_REGEX.matches(cleanedFile) ||
                cleanedFile.all { it.isDigit() }

            // If file title is pure Romaji/English while parent folder has clean CJK title, try CJK folder first!
            if (folderIsUseful && (fileIsWeak || (!containsCjk(cleanedFile) && containsCjk(cleanedFolder)))) {
                addVariants(cleanedFolder)
                addVariants(cleanedFile)
            } else {
                addVariants(cleanedFile)
                if (folderIsUseful) addVariants(cleanedFolder)
            }

            return out.toList().ifEmpty { listOf(parsedTitle.trim()).filter { it.isNotEmpty() } }
        }

        private fun containsCjk(s: String): Boolean = s.any { ch ->
            ch in '\u4E00'..'\u9FFF' || ch in '\u3040'..'\u30FF'
        }

        /**
         * Pure helper choosing the cleanest primary search keyword.
         */
        fun chooseBestQueryTitle(
            parsedTitle: String,
            parentFolderName: String?,
            isLikelyAnime: Boolean,
        ): String = buildQueryCandidates(parsedTitle, parentFolderName, isLikelyAnime).firstOrNull() ?: parsedTitle.trim()

        private fun sanitizeKeyword(raw: String): String {
            var s = raw.replace("《", "").replace("》", "").trim()
            s = NOISE_TOKENS.replace(s, " ")
            s = s.replace(Regex("""\s+"""), " ").trim(' ', '-', '_', '.', '—', '–')
            return s
        }

        private fun looksLikeAnimeFolder(folderName: String?): Boolean {
            if (folderName.isNullOrBlank()) return false
            val f = folderName.lowercase(Locale.ROOT)
            return f.contains("动漫") || f.contains("番剧") || f.contains("anime") ||
                f.contains("第") && (f.contains("季") || f.contains("期")) ||
                f.contains("bdrip") || f.contains("字幕")
        }

        private fun normalizeForMatch(text: String): String = PUNCT_AND_SPACE
            .replace(text.lowercase(Locale.ROOT), "")
            .replace('殺', '杀')
            .replace('編', '篇')
            .replace('進', '进')
            .replace('擊', '击')
            .replace('滅', '灭')
            .replace('藥', '药')
            .replace('無', '无')
            .replace('職', '职')
            .replace('轉', '转')
            .replace('劍', '剑')
            .replace('龍', '龙')
            .replace('國', '国')
            .replace('學', '学')
            .replace('園', '园')
            .replace('戀', '恋')
            .replace('愛', '爱')
            .replace('戰', '战')
            .replace('記', '记')
            .replace('傳', '传')
            .replace('說', '说')
            .replace('櫻', '樱')
            .replace('間', '间')
            .replace('諜', '谍')
            .replace("第2期", "第二季")
            .replace("第2季", "第二季")
            .replace("第二期", "第二季")
            .replace("2ndseason", "第二季")
            .replace("season2", "第二季")
            .replace("s02", "第二季")
            .replace("s2", "第二季")
            .replace("第3期", "第三季")
            .replace("第3季", "第三季")
            .replace("第三期", "第三季")
            .replace("3rdseason", "第三季")
            .replace("season3", "第三季")
            .replace("s03", "第三季")
            .replace("s3", "第三季")

        private const val MIN_BANGUMI_ACCEPT_SCORE = 85

        /**
         * Rerank Bangumi candidates strictly with a minimum relevance threshold so unrelated
         * titles are rejected instead of being falsely attached to the poster wall.
         */
        fun pickBestBangumiCandidate(
            query: String,
            expectedYear: Int?,
            candidates: List<BangumiCandidate>,
        ): BangumiCandidate? {
            if (candidates.isEmpty()) return null
            val qNorm = normalizeForMatch(query)
            if (qNorm.isEmpty()) return null
            val queryWantsExtra = qNorm.contains("剧场版") || qNorm.contains("movie") ||
                qNorm.contains("修学旅行") || qNorm.contains("课外授课") || qNorm.contains("ova") ||
                qNorm.contains("sp") || qNorm.contains("episode0")
            val queryWantsS2 = qNorm.contains("第二季")
            val queryWantsS3 = qNorm.contains("第三季")

            val scored = candidates.map { c ->
                val cnNorm = normalizeForMatch(c.nameCn)
                val origNorm = normalizeForMatch(c.nameOrig)
                var score = 0

                // Exact title match gets massive priority
                when {
                    cnNorm == qNorm || origNorm == qNorm -> score += 1000
                    cnNorm.startsWith(qNorm) -> score += 520 - ((cnNorm.length - qNorm.length).coerceAtLeast(0) * 6)
                    origNorm.startsWith(qNorm) -> score += 520 - ((origNorm.length - qNorm.length).coerceAtLeast(0) * 6)
                    cnNorm.contains(qNorm) || origNorm.contains(qNorm) -> score += 280
                    qNorm.contains(cnNorm) && cnNorm.length >= 2 -> score += 240
                    qNorm.contains(origNorm) && origNorm.length >= 3 -> score += 220
                    else -> {
                        val overlap = qNorm.toSet().intersect(cnNorm.toSet().union(origNorm.toSet())).size
                        score += (overlap * 100) / qNorm.length.coerceAtLeast(1)
                    }
                }

                // Penalize spin-offs / movies / OVAs unless the query asks for them
                if (!queryWantsExtra) {
                    val combined = cnNorm + origNorm
                    if (combined.contains("剧场版") || combined.contains("劇場版") ||
                        combined.contains("课外授课") || combined.contains("修学旅行") ||
                        combined.contains("episode0") || combined.contains("总集篇") ||
                        combined.contains("大家的时间") || combined.contains("365天")
                    ) {
                        score -= 220
                    }
                }

                // Season alignment
                val combined = cnNorm + origNorm
                val candIsS2 = combined.contains("第二季")
                val candIsS3 = combined.contains("第三季")
                if (queryWantsS2 && candIsS2) score += 260
                if (!queryWantsS2 && candIsS2) score -= 180
                if (queryWantsS3 && candIsS3) score += 260
                if (!queryWantsS3 && candIsS3) score -= 180

                // Year tie-breaker
                if (expectedYear != null && c.year == expectedYear) {
                    score += 180
                }
                // Slight tie-breaker towards well-rated main entries
                score += ((c.rating ?: 0.0) * 5).toInt()
                c to score
            }

            val best = scored.maxByOrNull { it.second } ?: return null
            return if (best.second >= MIN_BANGUMI_ACCEPT_SCORE) best.first else null
        }
    }
}
