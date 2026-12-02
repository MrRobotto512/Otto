package com.cardash.app

import android.content.Context
import android.location.Location
import android.os.SystemClock
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import java.util.Locale
import kotlin.math.cos

/** Current conditions (Open-Meteo, no key) and town name (TomTom) for the status strip. */
object Weather {
    var tempC by mutableStateOf<Float?>(null)
    var code by mutableIntStateOf(-1)
    var isDay by mutableStateOf(true)
    var place by mutableStateOf<String?>(null)

    private var lastAt = 0L
    private var lastLat = 0.0
    private var lastLon = 0.0
    private val scope = CoroutineScope(Dispatchers.IO)

    fun maybeRefresh(l: Location) {
        val now = SystemClock.elapsedRealtime()
        if (lastAt != 0L && now - lastAt < 15 * 60_000 && haversine(lastLat, lastLon, l.latitude, l.longitude) < 8000) return
        lastAt = now; lastLat = l.latitude; lastLon = l.longitude
        val at = String.format(Locale.US, "%.3f,%.3f", l.latitude, l.longitude)
        scope.launch {
            runCatching {
                val (la, lo) = at.split(',')
                val c = JSONObject(Nav.httpGet("https://api.open-meteo.com/v1/forecast?latitude=$la&longitude=$lo&current=temperature_2m,weather_code,is_day"))
                    .getJSONObject("current")
                tempC = c.getDouble("temperature_2m").toFloat()
                code = c.getInt("weather_code")
                isDay = c.optInt("is_day", 1) == 1
            }
            if (BuildConfig.TOMTOM_KEY.isNotEmpty()) runCatching {
                val a = JSONObject(Nav.httpGet("https://api.tomtom.com/search/2/reverseGeocode/$at.json?key=${BuildConfig.TOMTOM_KEY}"))
                    .getJSONArray("addresses").getJSONObject(0).getJSONObject("address")
                val town = a.optString("municipality")
                val state = a.optString("countrySubdivisionCode").ifBlank { a.optString("countrySubdivision") }
                if (town.isNotBlank()) place = if (state.isNotBlank()) "$town, $state" else town
            }
        }
    }

    val text: String
        get() = when (code) {
            0 -> "Clear"
            1, 2 -> "Partly cloudy"
            3 -> "Cloudy"
            45, 48 -> "Fog"
            in 51..67, in 80..82 -> "Rain"
            in 71..77, 85, 86 -> "Snow"
            in 95..99 -> "Storms"
            else -> ""
        }

    val icon: ImageVector
        get() = when (code) {
            0 -> if (isDay) Icons.Filled.WbSunny else Icons.Filled.Bedtime
            1, 2 -> Icons.Filled.WbCloudy
            in 51..67, in 80..82 -> Icons.Filled.WaterDrop
            in 71..77, 85, 86 -> Icons.Filled.AcUnit
            in 95..99 -> Icons.Filled.Thunderstorm
            else -> Icons.Filled.Cloud
        }
}

class OfflineArea(val name: String, val regions: List<OfflineRegion>, val bytes: Long)

/** Downloaded map areas, so the map still draws with no signal. (Search, routing and traffic stay online-only.) */
object Offline {
    var areas by mutableStateOf(listOf<OfflineArea>())
    /** 0..1 while a download is running. */
    var progress by mutableStateOf<Float?>(null)
    var message by mutableStateOf<String?>(null)

    private var mgr: OfflineManager? = null
    private var density = 2f

    fun init(ctx: Context) {
        if (mgr != null) return
        MapLibre.getInstance(ctx.applicationContext)
        density = ctx.resources.displayMetrics.density
        val m = OfflineManager.getInstance(ctx.applicationContext)
        mgr = m
        m.setOfflineMapboxTileCountLimit(400_000)
        // Also keep much more of whatever you've simply looked at.
        m.setMaximumAmbientCacheSize(600L * 1024 * 1024, null)
        refresh()
    }

    fun refresh() {
        mgr?.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                val regs = offlineRegions?.toList() ?: emptyList()
                val sizes = HashMap<Long, Long>()
                fun publish() {
                    areas = regs.groupBy { String(it.metadata) }
                        .map { (n, rs) -> OfflineArea(n, rs, rs.sumOf { sizes[it.id] ?: 0L }) }
                        .sortedBy { it.name }
                }
                publish()
                regs.forEach { r ->
                    r.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                        override fun onStatus(status: OfflineRegionStatus?) {
                            sizes[r.id] = status?.completedResourceSize ?: 0L
                            publish()
                        }

                        override fun onError(error: String?) {}
                    })
                }
            }

            override fun onError(error: String) {}
        })
    }

    /** Downloads a square of roughly [miles] in every direction around the point, for both map styles. */
    fun download(lat: Double, lon: Double, miles: Int, name: String) {
        val m = mgr ?: return
        if (progress != null) return
        val dLat = miles * 1609.34 / 110540.0
        val dLon = miles * 1609.34 / (111320.0 * cos(Math.toRadians(lat)))
        val bounds = LatLngBounds.Builder()
            .include(LatLng(lat - dLat, lon - dLon)).include(LatLng(lat + dLat, lon + dLon)).build()
        val styles = listOf(STYLE_DARK, STYLE_LIGHT)
        val prog = FloatArray(styles.size)
        progress = 0f; message = "Starting download…"
        styles.forEachIndexed { i, style ->
            val def = OfflineTilePyramidRegionDefinition(style, bounds, 0.0, 14.0, density)
            m.createOfflineRegion(def, name.toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) {
                    offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                        override fun onStatusChanged(status: OfflineRegionStatus) {
                            if (progress == null) return
                            prog[i] = if (status.isComplete) 1f
                            else if (status.requiredResourceCount > 0) (status.completedResourceCount.toFloat() / status.requiredResourceCount).coerceAtMost(0.99f)
                            else 0f
                            progress = prog.average().toFloat()
                            message = "Downloading $name…"
                            if (status.isComplete) offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                            if (prog.all { it >= 1f }) { progress = null; message = "$name is saved for offline use"; refresh() }
                        }

                        override fun onError(error: OfflineRegionError) {
                            message = "Download problem: ${error.message}"
                        }

                        override fun mapboxTileCountLimitExceeded(limit: Long) {
                            progress = null; message = "That area is too large to download"
                        }
                    })
                    offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
                }

                override fun onError(error: String) {
                    progress = null; message = "Couldn't start download: $error"
                }
            })
        }
    }

    fun delete(area: OfflineArea) {
        var left = area.regions.size
        area.regions.forEach { r ->
            r.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
                override fun onDelete() { if (--left == 0) { message = "${area.name} removed"; refresh() } }
                override fun onError(error: String) { refresh() }
            })
        }
    }
}

/** Posted speed limit and street name for the road the car is on (TomTom reverse geocoding). */
object SpeedLimit {
    var kmh by mutableStateOf<Float?>(null)
    var street by mutableStateOf<String?>(null)

    private var lastAt = 0L
    private var lastLat = 0.0
    private var lastLon = 0.0
    private var busy = false
    private var misses = 0
    private val scope = CoroutineScope(Dispatchers.IO)

    /** Called on every GPS fix; only asks the service after the car has moved on, to stay inside the free quota. */
    fun maybeUpdate(l: Location) {
        if (BuildConfig.TOMTOM_KEY.isEmpty() || busy) return
        val now = SystemClock.elapsedRealtime()
        val moved = haversine(lastLat, lastLon, l.latitude, l.longitude)
        if (lastAt != 0L && (now - lastAt < 10_000 || (moved < 120 && now - lastAt < 120_000))) return
        lastAt = now; lastLat = l.latitude; lastLon = l.longitude
        busy = true
        var url = String.format(Locale.US, "https://api.tomtom.com/search/2/reverseGeocode/%.5f,%.5f.json?returnSpeedLimit=true&radius=40&key=%s", l.latitude, l.longitude, BuildConfig.TOMTOM_KEY)
        // The travel direction helps pick the right road at junctions and next to frontage roads.
        if (l.hasBearing() && l.hasSpeed() && l.speed > 2f) url += "&heading=" + l.bearing.toInt()
        scope.launch {
            try {
                val a = JSONObject(Nav.httpGet(url)).getJSONArray("addresses").getJSONObject(0).getJSONObject("address")
                street = a.optString("streetName").takeIf { it.isNotBlank() }
                val m = Regex("([0-9.]+)\\s*(MPH|KPH)", RegexOption.IGNORE_CASE).find(a.optString("speedLimit"))
                kmh = m?.let { it.groupValues[1].toFloat() * if (it.groupValues[2].equals("MPH", true)) 1.609344f else 1f }
                misses = 0
            } catch (e: Exception) {
                // Keep showing the last known limit through a brief dropout, but not indefinitely.
                if (++misses >= 3) { kmh = null; street = null }
            } finally {
                busy = false
            }
        }
    }
}
