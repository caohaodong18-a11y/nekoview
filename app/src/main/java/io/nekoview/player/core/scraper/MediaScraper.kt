package io.nekoview.player.core.scraper

import io.nekoview.player.core.media.FilenameParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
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

class DualSourceScraper(
    private val tmdbCredentialProvider: () -> String,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    // In-memory cache avoids hammering APIs for 12 episodes of the same anime.
    private val queryCache = linkedMapOf<String, ScrapedMetadata?>()

    suspend fun scrape(rawFileName: String): ScrapedMetadata = withContext(Dispatchers.IO) {
        val parsed = FilenameParser.parse(rawFileName)
        val cacheKey = "${parsed.title.lowercase()}|${parsed.year ?: ""}|${parsed.isLikelyAnime}"
        synchronized(queryCache) {
            if (queryCache.containsKey(cacheKey)) {
                queryCache[cacheKey]?.let { return@withContext it }
            }
        }

        val tmdbToken = tmdbCredentialProvider().trim()
        val fetched: ScrapedMetadata? = if (parsed.isLikelyAnime) {
            searchBangumi(parsed.title)
                ?: if (tmdbToken.isNotBlank()) searchTmdb(parsed.title, parsed.year, preferTv = true, tmdbToken) else null
        } else {
            val preferTv = parsed.season != null || parsed.episode != null
            (if (tmdbToken.isNotBlank()) searchTmdb(parsed.title, parsed.year, preferTv, tmdbToken) else null)
                ?: searchBangumi(parsed.title)
        }

        synchronized(queryCache) {
            queryCache[cacheKey] = fetched
        }

        fetched ?: ScrapedMetadata(
            source = "local",
            externalId = cacheKey,
            title = parsed.title,
            year = parsed.year,
            category = when {
                parsed.isLikelyAnime -> MediaCategory.ANIME
                parsed.season != null || parsed.episode != null -> MediaCategory.SERIES
                else -> MediaCategory.MOVIE
            },
        )
    }

    /**
     * Bangumi v0 search API — requires no API key, ideal for Chinese anime posters & ratings.
     */
    private fun searchBangumi(title: String): ScrapedMetadata? = runCatching {
        val bodyJson = buildJsonObject {
            put("keyword", title)
            put("sort", "match")
        }.toString()

        val req = Request.Builder()
            .url("https://api.bgm.tv/v0/search/subjects?limit=3&offset=0")
            .post(bodyJson.toRequestBody(JSON_TYPE))
            .header("User-Agent", BANGUMI_UA)
            .header("Accept", "application/json")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val items = root["data"]?.jsonArray ?: return@runCatching null
            // Prefer anime subject type (2) when available.
            val best = items.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.intOrNull == 2 }?.jsonObject
                ?: items.firstOrNull()?.jsonObject
                ?: return@runCatching null

            val id = best["id"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
            val nameCn = best["name_cn"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val nameOrig = best["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val summary = best["summary"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val images = best["images"]?.jsonObject
            val poster = images?.get("large")?.jsonPrimitive?.contentOrNull
                ?: images?.get("common")?.jsonPrimitive?.contentOrNull
                ?: images?.get("medium")?.jsonPrimitive?.contentOrNull
            val score = best["rating"]?.jsonObject?.get("score")?.jsonPrimitive?.doubleOrNull
            val date = best["date"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val year = date.take(4).toIntOrNull()

            ScrapedMetadata(
                source = "bangumi",
                externalId = id,
                title = nameCn.ifBlank { nameOrig.ifBlank { title } },
                originalTitle = nameOrig,
                overview = summary,
                posterUrl = poster,
                backdropUrl = poster,
                rating = score?.takeIf { it > 0.0 },
                year = year,
                category = MediaCategory.ANIME,
            )
        }
    }.getOrNull()

    /**
     * TMDB v3 search supporting either a v4 Bearer token or a v3 API key automatically.
     */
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
        private const val BANGUMI_UA = "Nekoview/0.2 (https://github.com/caohaodong18-a11y/nekoview)"
    }
}
