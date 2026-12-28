package hu.zseton.assistant.tools

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float = 0f,
    val provider: String = ""
)

data class NearbyPlace(
    val name: String,
    val category: String,
    val distanceMeters: Int,
    val latitude: Double,
    val longitude: Double,
    val address: String = ""
)

class LocationAndPoiHelper(private val context: Context) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    suspend fun getBestCurrentLocation(): GeoPoint? = withContext(Dispatchers.IO) {
        if (!hasLocationPermission()) return@withContext null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@withContext null

        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).filter {
            try {
                lm.isProviderEnabled(it)
            } catch (_: Exception) {
                false
            }
        }

        // First collect best fresh last-known location (< 3 minutes old)
        var bestLast: Location? = null
        for (p in listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )) {
            val loc = try {
                lm.getLastKnownLocation(p)
            } catch (_: Exception) {
                null
            } ?: continue
            if (bestLast == null || loc.time > bestLast.time) {
                bestLast = loc
            }
        }

        val now = System.currentTimeMillis()
        if (bestLast != null && (now - bestLast.time) < 25_000L) {
            return@withContext GeoPoint(bestLast.latitude, bestLast.longitude, bestLast.accuracy, bestLast.provider ?: "")
        }

        // Try requesting a fresh fix on API 30+ (short 3.5s timeout so we stay snappy)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && providers.isNotEmpty()) {
            val preferred = providers.firstOrNull { it != LocationManager.PASSIVE_PROVIDER } ?: providers.first()
            val fresh = withTimeoutOrNull(3_500L) {
                suspendCancellableCoroutine<Location?> { cont ->
                    try {
                        lm.getCurrentLocation(
                            preferred,
                            null,
                            context.mainExecutor
                        ) { location ->
                            if (cont.isActive) cont.resume(location)
                        }
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
            if (fresh != null) {
                return@withContext GeoPoint(fresh.latitude, fresh.longitude, fresh.accuracy, fresh.provider ?: preferred)
            }
        }

        bestLast?.let {
            GeoPoint(it.latitude, it.longitude, it.accuracy, it.provider ?: "")
        }
    }

    @Suppress("DEPRECATION")
    suspend fun reverseGeocode(lat: Double, lon: Double): String = withContext(Dispatchers.IO) {
        try {
            if (Geocoder.isPresent()) {
                val geocoder = Geocoder(context, Locale("hu", "HU"))
                val list = geocoder.getFromLocation(lat, lon, 1)
                if (!list.isNullOrEmpty()) {
                    val addr = list[0]
                    val line = addr.getAddressLine(0)
                    if (!line.isNullOrBlank()) return@withContext line
                    val parts = listOfNotNull(addr.locality, addr.thoroughfare, addr.subThoroughfare)
                    if (parts.isNotEmpty()) return@withContext parts.joinToString(", ")
                }
            }
        } catch (_: Exception) {
        }

        // Nominatim fallback
        try {
            val url = "https://nominatim.openstreetmap.org/reverse?format=json&lat=$lat&lon=$lon&accept-language=hu"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "DeepSeekAssistantAndroid/1.0")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string() ?: "{}")
                    val display = obj.optString("display_name")
                    if (display.isNotBlank()) return@withContext display
                }
            }
        } catch (_: Exception) {
        }

        String.format(Locale.US, "%.5f, %.5f", lat, lon)
    }

    @Suppress("DEPRECATION")
    suspend fun geocodeAddress(query: String): GeoPoint? = withContext(Dispatchers.IO) {
        try {
            if (Geocoder.isPresent()) {
                val geocoder = Geocoder(context, Locale("hu", "HU"))
                val list = geocoder.getFromLocationName(query, 1)
                if (!list.isNullOrEmpty()) {
                    return@withContext GeoPoint(list[0].latitude, list[0].longitude, 0f, "geocoder")
                }
            }
        } catch (_: Exception) {
        }

        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://nominatim.openstreetmap.org/search?format=json&limit=1&q=$encoded&accept-language=hu"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "DeepSeekAssistantAndroid/1.0")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONArray(resp.body?.string() ?: "[]")
                    if (arr.length() > 0) {
                        val obj = arr.getJSONObject(0)
                        return@withContext GeoPoint(
                            obj.getString("lat").toDouble(),
                            obj.getString("lon").toDouble(),
                            0f,
                            "nominatim"
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }
        null
    }

    suspend fun searchNearbyPlaces(
        lat: Double,
        lon: Double,
        categoryOrQuery: String,
        radiusMeters: Int = 500,
        extraKeywords: List<String> = emptyList()
    ): List<NearbyPlace> = withContext(Dispatchers.IO) {
        val radius = radiusMeters.coerceIn(50, 5000)
        val overpassQuery = buildOverpassQuery(lat, lon, categoryOrQuery, radius, extraKeywords)

        val endpoints = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )

        var rawJson: String? = null
        for (endpoint in endpoints) {
            try {
                val form = FormBody.Builder().add("data", overpassQuery).build()
                val req = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", "DeepSeekAssistantAndroid/1.0")
                    .post(form)
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        rawJson = resp.body?.string()
                    }
                }
                if (!rawJson.isNullOrBlank()) break
            } catch (_: Exception) {
            }
        }

        if (rawJson.isNullOrBlank()) return@withContext emptyList()

        val root = JSONObject(rawJson!!)
        val elements = root.optJSONArray("elements") ?: return@withContext emptyList()
        val places = mutableListOf<NearbyPlace>()
        val seenKeys = HashSet<String>()

        for (i in 0 until elements.length()) {
            val el = elements.getJSONObject(i)
            val tags = el.optJSONObject("tags") ?: continue
            val pLat = if (el.has("lat")) el.optDouble("lat") else el.optJSONObject("center")?.optDouble("lat") ?: continue
            val pLon = if (el.has("lon")) el.optDouble("lon") else el.optJSONObject("center")?.optDouble("lon") ?: continue
            val shopTag = tags.optString("shop")
            val amenityTag = tags.optString("amenity")
            val category = shopTag.ifBlank { amenityTag.ifBlank { tags.optString("leisure", "hely") } }
            val name = tags.optString("name")
                .ifBlank { tags.optString("brand") }
                .ifBlank { localizeOsmCategory(category) }

            val street = tags.optString("addr:street")
            val house = tags.optString("addr:housenumber")
            val city = tags.optString("addr:city")
            val addr = listOf(city, "$street $house".trim()).filter { it.isNotBlank() }.joinToString(", ")

            val dist = haversineMeters(lat, lon, pLat, pLon).roundToInt()
            val dedupKey = "${name.lowercase()}_${(pLat * 1000).roundToInt()}_${(pLon * 1000).roundToInt()}"
            if (seenKeys.add(dedupKey)) {
                places.add(
                    NearbyPlace(
                        name = name,
                        category = localizeOsmCategory(category),
                        distanceMeters = dist,
                        latitude = pLat,
                        longitude = pLon,
                        address = addr
                    )
                )
            }
        }

        places.sortedBy { it.distanceMeters }.take(25)
    }

    suspend fun getWeather(lat: Double, lon: Double): JSONObject = withContext(Dispatchers.IO) {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=2"
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string() ?: "{}"
            if (!resp.isSuccessful) {
                return@withContext JSONObject().put("error", "Időjárás API hiba: HTTP ${resp.code}")
            }
            val root = JSONObject(raw)
            val current = root.optJSONObject("current") ?: JSONObject()
            val daily = root.optJSONObject("daily") ?: JSONObject()
            val code = current.optInt("weather_code", -1)
            JSONObject().apply {
                put("temperature_c", current.optDouble("temperature_2m"))
                put("feels_like_c", current.optDouble("apparent_temperature"))
                put("humidity_pct", current.optInt("relative_humidity_2m"))
                put("wind_kmh", current.optDouble("wind_speed_10m"))
                put("precipitation_mm", current.optDouble("precipitation"))
                put("condition", describeWeatherCodeHu(code))
                put("today_max_c", daily.optJSONArray("temperature_2m_max")?.optDouble(0))
                put("today_min_c", daily.optJSONArray("temperature_2m_min")?.optDouble(0))
                put("rain_chance_pct", daily.optJSONArray("precipitation_probability_max")?.optInt(0))
            }
        }
    }

    companion object {
        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2.0) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return r * c
        }

        fun buildOverpassQuery(
            lat: Double,
            lon: Double,
            categoryOrQuery: String,
            radiusMeters: Int,
            extraKeywords: List<String> = emptyList()
        ): String {
            val norm = categoryOrQuery.trim().lowercase(Locale.getDefault())
            val filters = mutableListOf<String>()

            when {
                norm.contains("kisbolt") || norm.contains("bolt") || norm.contains("élelmiszer") ||
                    norm.contains("elelmiszer") || norm.contains("grocery") || norm.contains("supermarket") ||
                    norm.contains("szupermarket") || norm.contains("convenience") || norm.contains("abc") ||
                    norm.contains("bevásárl") || norm.contains("bevasarl") -> {
                    filters += """["shop"~"^(convenience|supermarket|greengrocer|bakery|general|deli|butcher)$"]"""
                }
                norm.contains("gyógyszer") || norm.contains("gyogyszer") || norm.contains("patika") ||
                    norm.contains("pharmacy") -> {
                    filters += """["amenity"="pharmacy"]"""
                }
                norm.contains("benzin") || norm.contains("üzemanyag") || norm.contains("fuel") ||
                    norm.contains("gas") -> {
                    filters += """["amenity"="fuel"]"""
                }
                norm.contains("kávé") || norm.contains("kave") || norm.contains("cafe") || norm.contains("coffee") -> {
                    filters += """["amenity"="cafe"]"""
                }
                norm.contains("étterem") || norm.contains("etterem") || norm.contains("restaurant") ||
                    norm.contains("gyorsétterem") || norm.contains("food") -> {
                    filters += """["amenity"~"^(restaurant|fast_food|pub|bar)$"]"""
                }
                norm.contains("drogéria") || norm.contains("drogeria") || norm.contains("dm") ||
                    norm.contains("rossmann") -> {
                    filters += """["shop"~"^(chemist|cosmetics)$"]"""
                }
                norm.contains("bank") || norm.contains("atm") || norm.contains("automata") -> {
                    filters += """["amenity"~"^(atm|bank)$"]"""
                }
                norm.contains("posta") || norm.contains("csomag") || norm.contains("post") -> {
                    filters += """["amenity"~"^(post_office|parcel_locker)$"]"""
                }
                norm.contains("pékség") || norm.contains("pekseg") || norm.contains("bakery") -> {
                    filters += """["shop"="bakery"]"""
                }
                norm.contains("barkács") || norm.contains("barkacs") || norm.contains("hardware") -> {
                    filters += """["shop"~"^(doityourself|hardware)$"]"""
                }
                norm.contains("edző") || norm.contains("edzo") || norm.contains("gym") || norm.contains("fitness") -> {
                    filters += """["leisure"="fitness_centre"]"""
                }
                norm.isNotBlank() -> {
                    val escaped = escapeRegex(norm)
                    filters += """["name"~"$escaped",i]"""
                }
            }

            // Also include any specific shop/brand keywords requested
            val cleanKeywords = extraKeywords
                .map { it.trim() }
                .filter { it.length >= 2 }
                .map { escapeRegex(it) }
            if (cleanKeywords.isNotEmpty()) {
                val pattern = cleanKeywords.joinToString("|")
                filters += """["name"~"$pattern",i]"""
            }

            if (filters.isEmpty()) {
                filters += """["shop"~"^(convenience|supermarket)$"]"""
            }

            val statements = filters.joinToString("\n") { f ->
                """  nwr(around:$radiusMeters,$lat,$lon)$f;"""
            }

            return """
                [out:json][timeout:15];
                (
                $statements
                );
                out center 30;
            """.trimIndent()
        }

        private fun escapeRegex(input: String): String {
            return input.replace(Regex("""[.*+?^${'$'}()|\[\]\\"]""")) { "\\${it.value}" }
        }

        private fun localizeOsmCategory(cat: String): String = when (cat.lowercase(Locale.US)) {
            "convenience" -> "Kisbolt"
            "supermarket" -> "Szupermarket"
            "greengrocer" -> "Zöldséges"
            "bakery" -> "Pékség"
            "butcher" -> "Hentes"
            "general" -> "Vegyesbolt"
            "deli" -> "Csemegebolt"
            "pharmacy" -> "Gyógyszertár"
            "fuel" -> "Benzinkút"
            "cafe" -> "Kávézó"
            "restaurant" -> "Étterem"
            "fast_food" -> "Gyorsétterem"
            "chemist", "cosmetics" -> "Drogéria"
            "atm" -> "ATM"
            "bank" -> "Bank"
            "post_office" -> "Posta"
            "parcel_locker" -> "Csomagautomata"
            else -> cat
        }

        private fun describeWeatherCodeHu(code: Int): String = when (code) {
            0 -> "Derült, napos"
            1, 2 -> "Gyengén felhős"
            3 -> "Borult"
            45, 48 -> "Ködös"
            51, 53, 55 -> "Szitáló eső"
            61, 63, 65 -> "Eső"
            71, 73, 75 -> "Havazás"
            80, 81, 82 -> "Zápor"
            95, 96, 99 -> "Zivatar"
            else -> "Változékony (kód: $code)"
        }
    }
}
