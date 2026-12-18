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

    // In-memory cache avoids hammering APIs for 12+ episodes of the same anime.
    private val queryCache = linkedMapOf<String, ScrapedMetadata?>()

    /**
     * @param rawFileName video filename (e.g. "01.mkv" or "[Lilith-Raws] 暗杀教室 - 01.mkv")
     * @param parentFolderName optional parent folder name (e.g. "暗杀教室"), used when filename is episode-only.
     */
    suspend fun scrape(
        rawFileName: String,
        parentFolderName: String? = null,
    ): ScrapedMetadata = withContext(Dispatchers.IO) {
        val parsed = FilenameParser.parse(rawFileName)
        val cleanQuery = chooseBestQueryTitle(parsed.title, parentFolderName, parsed.isLikelyAnime)
        val useAnimeHint = parsed.isLikelyAnime || looksLikeAnimeFolder(parentFolderName)
        val cacheKey = "${cleanQuery.lowercase(Locale.ROOT)}|${parsed.year ?: ""}|$useAnimeHint"

        synchronized(queryCache) {
            if (queryCache.containsKey(cacheKey)) {
                queryCache[cacheKey]?.let { return@withContext it }
            }
        }

        val tmdbToken = tmdbCredentialProvider().trim()
        val fetched: ScrapedMetadata? = if (useAnimeHint) {
            searchBangumi(cleanQuery, parsed.year, subjectType = 2)
                ?: if (tmdbToken.isNotBlank()) searchTmdb(cleanQuery, parsed.year, preferTv = true, tmdbToken) else null
        } else {
            val preferTv = parsed.season != null || parsed.episode != null
            (if (tmdbToken.isNotBlank()) searchTmdb(cleanQuery, parsed.year, preferTv, tmdbToken) else null)
                ?: searchBangumi(cleanQuery, parsed.year, subjectType = 2)
                ?: searchBangumi(cleanQuery, parsed.year, subjectType = 6)
        }

        synchronized(queryCache) {
            queryCache[cacheKey] = fetched
        }

        fetched ?: ScrapedMetadata(
            source = "local",
            externalId = cacheKey,
            title = cleanQuery.ifBlank { parsed.title },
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
            val item = root["results"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@runCatching null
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
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val BANGUMI_UA = "Nekoview/0.5 (https://github.com/caohaodong18-a11y/nekoview)"

        private val GENERIC_FOLDER_NAMES = setOf(
            "全部文件", "视频", "电影", "动漫", "番剧", "剧集", "电视剧", "download", "downloads", "movies", "anime", "tv", "video", "videos", "season 1", "season 2", "s1", "s2", "s01", "s02",
        )
        private val EPISODE_ONLY_REGEX = Regex("""(?i)^(ep?\.?\s*)?\d{1,4}(v\d+)?$|^s\d{1,2}e\d{1,4}$|^第\s*\d+\s*[话集期]$""")
        private val NOISE_TOKENS = Regex("""(?i)(全\d+[话集]|完结|未删减|国语|粤语|日配|中字|双语|简繁|简体|繁体|高清|蓝光|超清|合集|ova|sp|bd|web|4k|1080p|720p|2160p|hevc|x265|x264)""")
        private val PUNCT_AND_SPACE = Regex("""[\s._\-:：·,，!！?？/\\()（）\[\]【】《》「」『』~～]+""")

        /**
         * Pure helper choosing the cleanest search keyword (falls back to parent folder for episode-only files like "01.mkv").
         */
        fun chooseBestQueryTitle(
            parsedTitle: String,
            parentFolderName: String?,
            isLikelyAnime: Boolean,
        ): String {
            val cleanedFileTitle = sanitizeKeyword(parsedTitle)
            val cleanedFolder = parentFolderName?.let { sanitizeKeyword(FilenameParser.parse(it).title) }.orEmpty()
            val folderIsUseful = cleanedFolder.length >= 2 &&
                cleanedFolder.lowercase(Locale.ROOT) !in GENERIC_FOLDER_NAMES &&
                !EPISODE_ONLY_REGEX.matches(cleanedFolder)

            val fileIsWeak = cleanedFileTitle.isBlank() ||
                cleanedFileTitle.length < 2 ||
                EPISODE_ONLY_REGEX.matches(cleanedFileTitle) ||
                cleanedFileTitle.all { it.isDigit() }

            return when {
                fileIsWeak && folderIsUseful -> cleanedFolder
                cleanedFileTitle.isNotBlank() -> cleanedFileTitle
                folderIsUseful -> cleanedFolder
                else -> parsedTitle.trim()
            }
        }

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
            .replace('教', '教')
            .replace('編', '篇')
            .replace("第2期", "第2季")
            .replace("第二期", "第二季")
            .replace("2ndseason", "第二季")
            .replace("season2", "第二季")
            .replace("s2", "第二季")

        /**
         * Rerank Bangumi candidates strictly so "暗杀教室" picks the main TV anime (id=106818)
         * rather than OVAs, spin-offs, movies, or vaguely related titles.
         */
        fun pickBestBangumiCandidate(
            query: String,
            expectedYear: Int?,
            candidates: List<BangumiCandidate>,
        ): BangumiCandidate? {
            if (candidates.isEmpty()) return null
            val qNorm = normalizeForMatch(query)
            val queryWantsExtra = qNorm.contains("剧场版") || qNorm.contains("movie") ||
                qNorm.contains("修学旅行") || qNorm.contains("课外授课") || qNorm.contains("ova") ||
                qNorm.contains("sp") || qNorm.contains("episode0")
            val queryWantsS2 = qNorm.contains("第二季") || qNorm.contains("2期") || qNorm.contains("s02")

            return candidates.maxByOrNull { c ->
                val cnNorm = normalizeForMatch(c.nameCn)
                val origNorm = normalizeForMatch(c.nameOrig)
                var score = 0

                // Exact title match gets massive priority
                when {
                    cnNorm == qNorm || origNorm == qNorm -> score += 1000
                    cnNorm.startsWith(qNorm) || origNorm.startsWith(qNorm) -> score += 500 - ((cnNorm.length - qNorm.length).coerceAtLeast(0) * 6)
                    cnNorm.contains(qNorm) || origNorm.contains(qNorm) -> score += 260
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
                val candIsS2 = (cnNorm + origNorm).let { it.contains("第二季") || it.contains("第2期") || it.contains("2期") }
                if (queryWantsS2 && candIsS2) score += 250
                if (!queryWantsS2 && candIsS2) score -= 180

                // Year tie-breaker
                if (expectedYear != null && c.year == expectedYear) {
                    score += 180
                }
                // Slight tie-breaker towards well-rated main entries
                score += ((c.rating ?: 0.0) * 5).toInt()
                score
            }
        }
    }
}
