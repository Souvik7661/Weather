package com.example.data.network

import com.example.data.model.WeatherLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Fallback worldwide place search using OpenStreetMap Nominatim so any
 * city, town, village, neighborhood, park, or landmark on Earth is searchable.
 */
object GlobalPlaceSearch {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun searchNominatim(query: String, limit: Int = 8): List<WeatherLocation> =
        withContext(Dispatchers.IO) {
            try {
                val encoded = URLEncoder.encode(query.trim(), "UTF-8")
                val url =
                    "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=$limit&addressdetails=1"
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "AtmosphericWeatherApp/1.0")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext emptyList()
                    val body = response.body?.string() ?: return@withContext emptyList()
                    val arr = JSONArray(body)
                    val results = mutableListOf<WeatherLocation>()

                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val lat = item.optString("lat").toDoubleOrNull() ?: continue
                        val lon = item.optString("lon").toDoubleOrNull() ?: continue
                        val addr = item.optJSONObject("address")

                        val rawName = item.optString("name").ifBlank {
                            addr?.optString("city")?.takeIf { it.isNotBlank() }
                                ?: addr?.optString("town")?.takeIf { it.isNotBlank() }
                                ?: addr?.optString("village")?.takeIf { it.isNotBlank() }
                                ?: item.optString("display_name").substringBefore(",").trim()
                        }
                        if (rawName.isBlank()) continue

                        val region = listOfNotNull(
                            addr?.optString("state")?.takeIf { it.isNotBlank() },
                            addr?.optString("county")?.takeIf { it.isNotBlank() }
                        ).firstOrNull() ?: ""
                        val country = addr?.optString("country") ?: ""

                        results.add(
                            WeatherLocation(
                                name = rawName,
                                region = region,
                                country = country,
                                latitude = lat,
                                longitude = lon,
                                isGpsLocation = false
                            )
                        )
                    }
                    results
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

    /**
     * Typo-tolerant / fuzzy global search via Photon (Komoot OSM),
     * e.g. finding "Barrackpore" even when typed as "barackpore".
     */
    suspend fun searchPhoton(query: String, limit: Int = 8): List<WeatherLocation> =
        withContext(Dispatchers.IO) {
            try {
                val encoded = URLEncoder.encode(query.trim(), "UTF-8")
                val url = "https://photon.komoot.io/api/?q=$encoded&limit=$limit&lang=en"
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "AtmosphericWeatherApp/1.0")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext emptyList()
                    val body = response.body?.string() ?: return@withContext emptyList()
                    val features = JSONObject(body).optJSONArray("features") ?: return@withContext emptyList()
                    val results = mutableListOf<WeatherLocation>()

                    for (i in 0 until features.length()) {
                        val feature = features.optJSONObject(i) ?: continue
                        val props = feature.optJSONObject("properties") ?: continue
                        val coords = feature.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                        if (coords.length() < 2) continue

                        val lon = coords.optDouble(0, Double.NaN)
                        val lat = coords.optDouble(1, Double.NaN)
                        if (lat.isNaN() || lon.isNaN()) continue

                        val name = listOf("name", "city", "town", "village", "county", "state", "country")
                            .firstNotNullOfOrNull { key -> props.optString(key).takeIf { it.isNotBlank() } }
                            ?: continue

                        val region = listOfNotNull(
                            props.optString("state").takeIf { it.isNotBlank() },
                            props.optString("county").takeIf { it.isNotBlank() }
                        ).firstOrNull() ?: ""
                        val country = props.optString("country", "")

                        results.add(
                            WeatherLocation(
                                name = name,
                                region = region,
                                country = country,
                                latitude = lat,
                                longitude = lon,
                                isGpsLocation = false
                            )
                        )
                    }
                    results
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
}
