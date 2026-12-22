package com.example.gis

import com.example.data.model.MapPlace
import com.example.data.model.PlaceCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.maplibre.android.geometry.LatLngBounds
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 100% free OpenStreetMap establishment & geocoding client (zero API keys, zero billing).
 * - Nearby POIs: Overpass API (with automatic mirror fallback)
 * - Autocomplete search: Photon by Komoot
 */
class OsmPlacesClient {
    private val overpassEndpoints = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter"
    )
    private val photonBaseUrl = "https://photon.komoot.io/api/"
    private val userAgent = "ROOMLY-Android/1.0 (OpenStreetMap GIS)"

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, CacheEntry>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > 24
    }

    private data class CacheEntry(
        val timestampMs: Long,
        val places: List<MapPlace>
    )

    suspend fun fetchNearbyPlaces(
        bounds: LatLngBounds,
        category: PlaceCategory,
        maxResults: Int = 60
    ): Result<List<MapPlace>> = withContext(Dispatchers.IO) {
        val south = bounds.latitudeSouth
        val west = bounds.longitudeWest
        val north = bounds.latitudeNorth
        val east = bounds.longitudeEast

        // Guard against oversized queries when zoomed out too far
        val latSpan = north - south
        val lonSpan = east - west
        if (latSpan <= 0.0 || lonSpan <= 0.0) {
            return@withContext Result.success(emptyList())
        }
        val clampedBounds = if (latSpan > 0.06 || lonSpan > 0.06) {
            val midLat = (south + north) / 2.0
            val midLon = (west + east) / 2.0
            val half = 0.025
            doubleArrayOf(midLat - half, midLon - half, midLat + half, midLon + half)
        } else {
            doubleArrayOf(south, west, north, east)
        }

        val cacheKey = buildString {
            append(category.id)
            append('_')
            append((clampedBounds[0] * 250).roundToInt())
            append('_')
            append((clampedBounds[1] * 250).roundToInt())
            append('_')
            append((clampedBounds[2] * 250).roundToInt())
            append('_')
            append((clampedBounds[3] * 250).roundToInt())
        }

        synchronized(cacheLock) {
            val cached = cache[cacheKey]
            if (cached != null && System.currentTimeMillis() - cached.timestampMs < 180_000L) {
                return@withContext Result.success(cached.places)
            }
        }

        val bbox = String.format(
            Locale.US,
            "%.5f,%.5f,%.5f,%.5f",
            clampedBounds[0], clampedBounds[1], clampedBounds[2], clampedBounds[3]
        )
        val query = buildOverpassQuery(bbox, category, maxResults)
        val body = "data=" + URLEncoder.encode(query, "UTF-8")

        var lastError: Exception? = null
        for (endpoint in overpassEndpoints) {
            try {
                val jsonText = httpPost(endpoint, body)
                val parsed = parseOverpassResponse(jsonText, category, maxResults)
                synchronized(cacheLock) {
                    cache[cacheKey] = CacheEntry(System.currentTimeMillis(), parsed)
                }
                return@withContext Result.success(parsed)
            } catch (e: Exception) {
                lastError = e
            }
        }
        Result.failure(lastError ?: IllegalStateException("Could not load nearby establishments."))
    }

    suspend fun searchPlaces(
        rawQuery: String,
        biasLat: Double?,
        biasLon: Double?,
        limit: Int = 8
    ): Result<List<MapPlace>> = withContext(Dispatchers.IO) {
        val q = rawQuery.trim()
        if (q.length < 2) return@withContext Result.success(emptyList())

        return@withContext try {
            val encoded = URLEncoder.encode(q, "UTF-8")
            val urlBuilder = StringBuilder("$photonBaseUrl?q=$encoded&limit=$limit&lang=en")
            if (biasLat != null && biasLon != null) {
                urlBuilder.append(String.format(Locale.US, "&lat=%.5f&lon=%.5f", biasLat, biasLon))
            }
            val jsonText = httpGet(urlBuilder.toString())
            Result.success(parsePhotonResponse(jsonText))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun buildOverpassQuery(bbox: String, category: PlaceCategory, limit: Int): String {
        val clauses = when (category) {
            PlaceCategory.FOOD -> """
                nwr["amenity"~"restaurant|cafe|fast_food|bakery|bar|pub|food_court|ice_cream"]["name"]($bbox);
                nwr["shop"="bakery"]["name"]($bbox);
            """.trimIndent()
            PlaceCategory.SHOPS -> """
                nwr["shop"]["name"]($bbox);
                nwr["amenity"="marketplace"]["name"]($bbox);
            """.trimIndent()
            PlaceCategory.HEALTH -> """
                nwr["amenity"~"hospital|clinic|pharmacy|doctors|dentist|veterinary"]["name"]($bbox);
                nwr["healthcare"]["name"]($bbox);
            """.trimIndent()
            PlaceCategory.FUEL -> """
                nwr["amenity"~"fuel|charging_station|parking|car_wash|car_repair"]["name"]($bbox);
            """.trimIndent()
            PlaceCategory.BANKS -> """
                nwr["amenity"~"bank|atm|bureau_de_change"]["name"]($bbox);
            """.trimIndent()
            PlaceCategory.HOTELS -> """
                nwr["tourism"~"hotel|motel|hostel|guest_house|resort|apartment"]["name"]($bbox);
            """.trimIndent()
            PlaceCategory.PUBLIC -> """
                nwr["amenity"~"school|university|college|library|police|fire_station|post_office|townhall|place_of_worship|community_centre"]["name"]($bbox);
            """.trimIndent()
            PlaceCategory.ALL -> """
                nwr["amenity"~"restaurant|cafe|fast_food|bakery|bar|hospital|clinic|pharmacy|fuel|bank|atm|school|police|post_office|parking|place_of_worship"]["name"]($bbox);
                nwr["shop"~"supermarket|convenience|mall|department_store|bakery|hardware|clothes|electronics"]["name"]($bbox);
                nwr["tourism"~"hotel|motel|hostel|guest_house|attraction"]["name"]($bbox);
            """.trimIndent()
        }
        return "[out:json][timeout:12];($clauses);out center tags $limit;"
    }

    private fun parseOverpassResponse(
        jsonText: String,
        requestedCategory: PlaceCategory,
        maxResults: Int
    ): List<MapPlace> {
        val root = JSONObject(jsonText)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val seen = HashSet<String>()
        val results = mutableListOf<MapPlace>()

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val tags = el.optJSONObject("tags") ?: continue
            val name = tags.optString("name").trim()
            if (name.isEmpty()) continue

            val lat = when {
                el.has("lat") -> el.optDouble("lat", Double.NaN)
                el.has("center") -> el.optJSONObject("center")?.optDouble("lat", Double.NaN) ?: Double.NaN
                else -> Double.NaN
            }
            val lon = when {
                el.has("lon") -> el.optDouble("lon", Double.NaN)
                el.has("center") -> el.optJSONObject("center")?.optDouble("lon", Double.NaN) ?: Double.NaN
                else -> Double.NaN
            }
            if (lat.isNaN() || lon.isNaN()) continue

            // Deduplicate identical names at nearly identical coords
            val dedupKey = "${name.lowercase()}_${(lat * 4000).roundToInt()}_${(lon * 4000).roundToInt()}"
            if (!seen.add(dedupKey)) continue

            val amenity = tags.optString("amenity").ifBlank { null }
            val shop = tags.optString("shop").ifBlank { null }
            val tourism = tags.optString("tourism").ifBlank { null }
            val healthcare = tags.optString("healthcare").ifBlank { null }
            val cat = if (requestedCategory != PlaceCategory.ALL) requestedCategory
            else PlaceCategory.fromOsmTags(amenity, shop, tourism, healthcare)

            val rawSubType = amenity ?: shop ?: tourism ?: healthcare ?: "place"
            val address = buildList {
                val house = tags.optString("addr:housenumber").trim()
                val street = tags.optString("addr:street").trim()
                val streetLine = listOf(house, street).filter { it.isNotEmpty() }.joinToString(" ")
                if (streetLine.isNotEmpty()) add(streetLine)
                val barangayOrDistrict = tags.optString("addr:suburb").trim()
                    .ifEmpty { tags.optString("addr:district").trim() }
                if (barangayOrDistrict.isNotEmpty()) add(barangayOrDistrict)
                val city = tags.optString("addr:city").trim()
                    .ifEmpty { tags.optString("addr:municipality").trim() }
                if (city.isNotEmpty()) add(city)
            }.joinToString(", ")

            val phone = tags.optString("phone").ifBlank { tags.optString("contact:phone") }.trim()
            val website = tags.optString("website").ifBlank { tags.optString("contact:website") }.trim()
            val openingHours = tags.optString("opening_hours").trim()

            results.add(
                MapPlace(
                    id = "${el.optString("type")}_${el.optLong("id")}",
                    name = name,
                    category = cat,
                    subType = formatOsmSubtype(rawSubType),
                    latitude = lat,
                    longitude = lon,
                    address = address,
                    openingHours = openingHours,
                    phone = phone,
                    website = website,
                    source = "OpenStreetMap"
                )
            )
            if (results.size >= maxResults) break
        }
        return results
    }

    private fun parsePhotonResponse(jsonText: String): List<MapPlace> {
        val root = JSONObject(jsonText)
        val features = root.optJSONArray("features") ?: return emptyList()
        val results = mutableListOf<MapPlace>()
        val seen = HashSet<String>()

        for (i in 0 until features.length()) {
            val feature = features.optJSONObject(i) ?: continue
            val geometry = feature.optJSONObject("geometry") ?: continue
            val coords = geometry.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue
            val lon = coords.optDouble(0, Double.NaN)
            val lat = coords.optDouble(1, Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue

            val props = feature.optJSONObject("properties") ?: continue
            val name = props.optString("name").trim()
                .ifEmpty { props.optString("street").trim() }
                .ifEmpty { props.optString("city").trim() }
            if (name.isEmpty()) continue

            val osmKey = props.optString("osm_key").ifBlank { null }
            val osmValue = props.optString("osm_value").ifBlank { null }
            val dedupKey = "${name.lowercase()}_${(lat * 3000).roundToInt()}_${(lon * 3000).roundToInt()}"
            if (!seen.add(dedupKey)) continue

            val address = buildList {
                val house = props.optString("housenumber").trim()
                val street = props.optString("street").trim()
                val streetLine = listOf(house, street).filter { it.isNotEmpty() }.joinToString(" ")
                if (streetLine.isNotEmpty() && streetLine != name) add(streetLine)
                val district = props.optString("district").trim()
                if (district.isNotEmpty() && district != name) add(district)
                val city = props.optString("city").trim()
                if (city.isNotEmpty() && city != name) add(city)
                val state = props.optString("state").trim()
                if (state.isNotEmpty() && state != city) add(state)
                val country = props.optString("country").trim()
                if (country.isNotEmpty()) add(country)
            }.joinToString(", ")

            val category = PlaceCategory.fromOsmTags(
                amenity = if (osmKey == "amenity") osmValue else null,
                shop = if (osmKey == "shop") osmValue else null,
                tourism = if (osmKey == "tourism") osmValue else null,
                healthcare = if (osmKey == "healthcare") osmValue else null,
                osmClass = osmValue
            )

            results.add(
                MapPlace(
                    id = "photon_${props.optString("osm_type")}_${props.optLong("osm_id")}_$i",
                    name = name,
                    category = category,
                    subType = formatOsmSubtype(osmValue ?: osmKey ?: "place"),
                    latitude = lat,
                    longitude = lon,
                    address = address,
                    source = "OpenStreetMap / Photon"
                )
            )
        }
        return results
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "application/json")
        }
        return readConnection(conn)
    }

    private fun httpPost(urlString: String, formBody: String): String {
        val bytes = formBody.toByteArray(Charsets.UTF_8)
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 7_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            outputStream.use { it.write(bytes) }
        }
        return readConnection(conn)
    }

    private fun readConnection(conn: HttpURLConnection): String {
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it)).use(BufferedReader::readText) }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("OSM service returned HTTP $code")
            }
            return body
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        fun formatOsmSubtype(raw: String): String {
            return raw.replace('_', ' ')
                .split(' ')
                .filter { it.isNotBlank() }
                .joinToString(" ") { word ->
                    word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
                }
                .ifBlank { "Establishment" }
        }

        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val earthRadiusM = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
            val c = 2 * asin(sqrt(a.coerceIn(0.0, 1.0)))
            return earthRadiusM * c
        }

        fun formatDistance(meters: Double): String {
            return if (meters < 1000.0) {
                "${meters.roundToInt()} m away"
            } else {
                String.format(Locale.US, "%.1f km away", meters / 1000.0)
            }
        }
    }
}
