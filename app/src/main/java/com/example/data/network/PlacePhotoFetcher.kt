package com.example.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class PlacePhotoResult(
    val url: String,
    val title: String,
    val source: String
)

/**
 * Fetches a real photograph of a searched place using Wikipedia / Wikimedia Commons
 * (no API key required) with in-memory caching.
 */
object PlacePhotoFetcher {

    private val cache = ConcurrentHashMap<String, PlacePhotoResult?>()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun fetchPlacePhoto(
        name: String,
        region: String = "",
        country: String = ""
    ): PlacePhotoResult? = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return@withContext null

        val cacheKey = "${cleanName.lowercase()}|${region.lowercase()}|${country.lowercase()}"
        if (cache.containsKey(cacheKey)) {
            return@withContext cache[cacheKey]
        }

        val result = fetchFromWikipediaSummary(cleanName)
            ?: fetchFromWikipediaSummary("Tourism in $cleanName")
            ?: fetchFromWikipediaSummary("Tourism in the $cleanName")
            ?: fetchFromWikipediaSearch(listOf(cleanName, region.ifBlank { country }).filter { it.isNotBlank() }.joinToString(" "))

        cache[cacheKey] = result
        result
    }

    private val blockedUrlRegex = Regex(
        "(flag_of|flag-of|coat_of_arms|emblem_of|seal_of|locator_map|blank_map|location_map|_locator\\.|_map\\.|insignia|crest_of|wikimedia-logo)",
        RegexOption.IGNORE_CASE
    )

    private fun isUsablePhotoUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase().substringBefore('?')
        if (lower.contains(".svg") || lower.endsWith(".ogg") || lower.endsWith(".ogv") || lower.endsWith(".pdf")) {
            return false
        }
        return !blockedUrlRegex.containsMatchIn(lower)
    }

    private fun fetchFromWikipediaSummary(title: String): PlacePhotoResult? {
        return try {
            val encoded = URLEncoder.encode(title.replace(" ", "_"), "UTF-8")
            val request = Request.Builder()
                .url("https://en.wikipedia.org/api/rest_v1/page/summary/$encoded")
                .header("User-Agent", "AtmosphericWeatherApp/1.0")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val json = JSONObject(body)
                if (json.optString("type") == "disambiguation") return null

                val origUrl = json.optJSONObject("originalimage")?.optString("source")
                val thumbUrl = json.optJSONObject("thumbnail")?.optString("source")
                val chosen = listOf(origUrl, thumbUrl).firstOrNull { isUsablePhotoUrl(it) } ?: return null

                PlacePhotoResult(
                    url = chosen,
                    title = json.optString("title", title),
                    source = "Wikipedia / Wikimedia"
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromWikipediaSearch(query: String): PlacePhotoResult? {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$encoded&gsrlimit=5&prop=pageimages&piprop=original|thumbnail&pithumbsize=1280&format=json"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "AtmosphericWeatherApp/1.0")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val pages = JSONObject(body)
                    .optJSONObject("query")
                    ?.optJSONObject("pages")
                    ?: return null

                val pageList = mutableListOf<JSONObject>()
                val keys = pages.keys()
                while (keys.hasNext()) {
                    pages.optJSONObject(keys.next())?.let { pageList.add(it) }
                }
                pageList.sortBy { it.optInt("index", 99) }

                for (page in pageList) {
                    val origUrl = page.optJSONObject("original")?.optString("source")
                    val thumbUrl = page.optJSONObject("thumbnail")?.optString("source")
                    val chosen = listOf(origUrl, thumbUrl).firstOrNull { isUsablePhotoUrl(it) }
                    if (chosen != null) {
                        return PlacePhotoResult(
                            url = chosen,
                            title = page.optString("title", query),
                            source = "Wikipedia / Wikimedia"
                        )
                    }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
