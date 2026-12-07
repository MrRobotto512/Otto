package com.cardash.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.location.Location
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.util.Date
import java.util.Locale

const val STYLE_DARK = "https://tiles.openfreemap.org/styles/dark"
const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/liberty"

/** Colours used to repaint the dark base map so it matches the dashboard style. */
private class MapPalette(
    val bg: String, val land: String, val water: String, val park: String, val building: String,
    val path: String, val minor: String, val majorCase: String, val major: String, val motorCase: String, val motor: String,
    val label: String, val labelMajor: String, val halo: String,
    val route: String, val routeCase: String, val puck: Int,
)

private val PaletteDark = MapPalette(
    "#14171C", "#171A20", "#0E2438", "#16291D", "#1D2129", "#2B313B", "#39414D", "#1E2229", "#535D6E", "#242932", "#7C879B",
    "#A9B2BF", "#D5DBE4", "#101216", "#3D8BFF", "#0B3D91", 0xFF3D8BFF.toInt(),
)
private val PaletteNavy = MapPalette(
    "#0E1526", "#111A2E", "#0B2A4A", "#12283A", "#17213A", "#22304D", "#2C3F63", "#151E33", "#44628F", "#1A2540", "#6C9BD6",
    "#9DB4D8", "#D3E2F8", "#0A0F1C", "#35C8F5", "#0C4C8A", 0xFF35C8F5.toInt(),
)

private val PaletteCyber = MapPalette(
    "#080B12", "#0A0E17", "#06202B", "#0A1A1A", "#101A28", "#1A4654", "#21606F", "#0B1A22", "#2A95AB", "#0B1A22", "#00C8D8",
    "#6FD7E3", "#B8F6FF", "#05070C", "#00F0FF", "#005A66", 0xFF00F0FF.toInt(),
)

/** Space a full-screen style asks the map to keep clear of its own controls and the car marker (the Glass style's panels). */
/** When the map takes the whole screen. Tested in PagesTest.kt. */
object MapRules {
    /** While somewhere is being looked for and no route is running. Not while music has the big slot: the map is then only a small button. */
    fun full(searchOpen: Boolean, pins: Boolean, routing: Boolean, musicBig: Boolean) = (searchOpen || pins) && !routing && !musicBig
}

object MapPad {
    private var askedStart by mutableStateOf(0.dp)
    private var askedTop by mutableStateOf(0.dp)
    /** Room a layout asks the map to leave for its panels. None while the map has the whole screen and the panels are away. */
    var start: androidx.compose.ui.unit.Dp
        get() = if (Ui.mapFull) 0.dp else askedStart
        set(v) { askedStart = v }
    var top: androidx.compose.ui.unit.Dp
        get() = if (Ui.mapFull) 0.dp else askedTop
        set(v) { askedTop = v }
    /** True while the layout shows the speed limit beside its own speed readout, so the map does not repeat it. */
    val limitInCluster get() = limitHolders > 0
    /** How many things on screen are showing the limit themselves. Counted, because one style's panel can leave after the next one has arrived. */
    var limitHolders by mutableIntStateOf(0)
}

/** Colours of the controls drawn over the map (search box, chips, round buttons); cyan in the Holo style. */
internal object Chrome {
    // the Green and Olive themes recolour the map's cards like everything else, so no blue is left on them
    private fun pick(base: Long, holo: Long) = if (Theme.alt) tc(base) else Color(if (Prefs.theme == 10) holo else base)
    val glass get() = pick(0xF0151920, 0xE6061420)
    val chip get() = pick(0xFF242B36, 0xFF0D2B3A)
    val accent get() = pick(0xFF8FB8FF, 0xFF63E6FF)
    val line get() = pick(0xFF262C36, 0xFF12303E)
    val dim get() = pick(0xFF8B94A1, 0xFF6E97A8)
    val locate get() = pick(0xFF3D8BFF, 0xFF63E6FF)
    val strong get() = pick(0xFF1456C8, 0xFF0F6F8F)
    /** What is written on [strong]: dark where a theme's fill is light. */
    val onStrong: Color get() = if (Theme.alt && Theme.Green.luminance() > 0.4f) Theme.Bg else Color.White
    val selected get() = pick(0xFF16284A, 0xFF0C3444)
}

/** Glowing cyan linework on near-black, for the Holo style. */
private val PaletteHolo = MapPalette(
    "#040A12", "#06101A", "#062233", "#07171D", "#0B2433", "#0F3D4E", "#156078", "#050D15", "#2196B4", "#050D15", "#4FD8F5",
    "#62BCD0", "#BDF3FF", "#03070C", "#EAFDFF", "#0E7A9A", 0xFF7FE9FF.toInt(),
)

private fun paletteFor(theme: Int) = when (theme) { 9 -> PaletteNavy; 6 -> PaletteCyber; 10 -> PaletteHolo; else -> PaletteDark }

/** Owns the MapLibre map: vehicle marker, route line, search pins and the follow camera. */
class MapCtl {
    var map by mutableStateOf<MapLibreMap?>(null)
    var styleGen by mutableIntStateOf(0)
    var following by mutableStateOf(true)
    /** When the map was last touched (elapsed ms); the zoom buttons only show for a few seconds after that. */
    var touchedAt by mutableLongStateOf(0L)
    private var style: Style? = null
    private var bearing = 0.0
    private var first = true
    private var trafficGen = 0
    private var is3d = false
    /** The Navigator layout: track-up camera with the car low on the screen, zoom by speed, auto-recentre. */
    var navigator = false
    private var dark = true
    /** When the camera last stopped following for a reason other than a touch (overview). */
    private var idleFrom = 0L

    /** Shows or hides the extruded buildings and re-aims the camera for 3D navigation. */
    fun set3d(on: Boolean) {
        is3d = on
        style?.getLayer("bld3d")?.setProperties(visibility(if (on || Prefs.theme >= 9) Property.VISIBLE else Property.NONE))
    }

    /** While driving in the Navigator layout, hides shop icons and the smallest place names so roads stand out. */
    fun declutter(on: Boolean) {
        val s = style ?: return
        val v = visibility(if (on) Property.NONE else Property.VISIBLE)
        for (id in listOf("place_other", "place_suburb", "poi_r20", "poi_r7", "poi_r1", "poi_transit", "label_other")) s.getLayer(id)?.setProperties(v)
    }

    /** Shows the whole remaining route, north up. Following resumes by itself a few seconds later. */
    fun overview() {
        val m = map ?: return
        val r = Nav.route ?: return
        following = false
        idleFrom = android.os.SystemClock.elapsedRealtime()
        runCatching {
            val b = LatLngBounds.Builder()
            val stride = (r.lat.size / 200).coerceAtLeast(1)
            var i = 0
            while (i < r.lat.size) { b.include(LatLng(r.lat[i], r.lon[i])); i += stride }
            b.include(LatLng(r.lat.last(), r.lon.last()))
            val d = density
            m.animateCamera(
                CameraUpdateFactory.newLatLngBounds(b.build(), 0.0, 0.0, (MapPad.start.value * d + 70 * d).toInt(), (MapPad.top.value * d + 150 * d).toInt(), (100 * d).toInt(), (190 * d).toInt()), 700,
            )
        }
    }

    /** A white arrow painted on the road through the next manoeuvre. */
    fun setTurn(r: Route?, st: Step?) {
        val s = style ?: return
        val line = s.getSourceAs<GeoJsonSource>("turn-src") ?: return
        val head = s.getSourceAs<GeoJsonSource>("turnhead-src") ?: return
        val empty = FeatureCollection.fromFeatures(emptyList<Feature>())
        if (r == null || st == null || st.type == "arrive" || r.lat.size < 2) { line.setGeoJson(empty); head.setGeoJson(empty); return }
        fun at(m: Double): Point {
            val mm = m.coerceIn(0.0, r.cum.last())
            var i = r.cum.binarySearch(mm)
            if (i < 0) i = -i - 2
            i = i.coerceIn(0, r.lat.size - 2)
            val span = r.cum[i + 1] - r.cum[i]
            val t = if (span < 1e-6) 0.0 else (mm - r.cum[i]) / span
            return Point.fromLngLat(r.lon[i] + (r.lon[i + 1] - r.lon[i]) * t, r.lat[i] + (r.lat[i + 1] - r.lat[i]) * t)
        }
        val c = r.cum[st.idx]
        val a = c - 40; val b = c + 45
        val pts = ArrayList<Point>()
        pts += at(a)
        for (i in r.lat.indices) if (r.cum[i] > a + 1 && r.cum[i] < b - 1) pts += Point.fromLngLat(r.lon[i], r.lat[i])
        pts += at(b)
        val p1 = at(b - 12); val p2 = pts.last()
        val dy = (p2.latitude() - p1.latitude()) * 110540.0
        val dx = (p2.longitude() - p1.longitude()) * 111320.0 * Math.cos(Math.toRadians(p2.latitude()))
        val brg = (Math.toDegrees(Math.atan2(dx, dy)) + 360.0) % 360.0
        line.setGeoJson(LineString.fromLngLats(pts))
        head.setGeoJson(Feature.fromGeometry(p2).apply { addNumberProperty("bearing", brg) })
    }

    private fun arrowHead(): Bitmap {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val path = Path().apply { moveTo(size / 2f, 8f); lineTo(size - 10f, size - 22f); lineTo(size / 2f, size - 40f); lineTo(10f, size - 22f); close() }
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.FILL; p.color = 0xFFFFFFFF.toInt(); c.drawPath(path, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 6f; p.color = 0xFF14161A.toInt(); p.strokeJoin = Paint.Join.ROUND; c.drawPath(path, p)
        return bmp
    }
    var density = 2f
    /** Left inset (px) that keeps pins clear of the results list, or 0 when the map is too narrow for that. */
    private fun listInset(m: MapLibreMap): Int = if (m.width > 520 * density) (334 * density).toInt() else 0

    fun attach(m: MapLibreMap) {
        m.uiSettings.isCompassEnabled = false
        m.uiSettings.isLogoEnabled = false
        m.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) following = false
        }
        m.addOnMapClickListener { ll ->
            val hit = m.queryRenderedFeatures(m.projection.toScreenLocation(ll), "poi").firstOrNull()
            val idx = hit?.getNumberProperty("i")?.toInt()
            if (idx != null) { Nav.selected = Nav.results.getOrNull(idx); true } else false
        }
        m.addOnMapLongClickListener { _ ->
            Apps.openMaps(Otto.app)
            true
        }
        m.cameraPosition = CameraPosition.Builder().target(LatLng(39.5, -98.35)).zoom(3.0).build()
        map = m
    }

    fun loadStyle(dark: Boolean, theme: Int, nav: Boolean = false) {
        val m = map ?: return
        style = null
        this.dark = dark
        val pal = paletteFor(theme)
        m.setStyle(Style.Builder().fromUri(if (dark) STYLE_DARK else STYLE_LIGHT)) { s ->
            if (dark) restyle(s, pal) else if (nav) paleDay(s)
            s.addSource(GeoJsonSource("route-src"))
            if (nav) {
                // one saturated colour no road uses, inside a dark casing, both widening as the map zooms in
                val z = Expression.zoom()
                s.addLayer(
                    LineLayer("route-case", "route-src").withProperties(
                        lineColor(if (dark) "#2A0626" else "#4A0A42"), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
                        lineWidth(Expression.interpolate(Expression.exponential(1.5f), z, Expression.stop(10, 6f), Expression.stop(15, 13f), Expression.stop(18, 22f))),
                    )
                )
                s.addLayer(
                    LineLayer("route-line", "route-src").withProperties(
                        lineColor(if (dark) "#F04FD8" else "#D81BC0"), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
                        lineWidth(Expression.interpolate(Expression.exponential(1.5f), z, Expression.stop(10, 3.5f), Expression.stop(15, 8f), Expression.stop(18, 14f))),
                    )
                )
            } else {
            s.addLayer(
                LineLayer("route-case", "route-src").withProperties(
                    lineColor(pal.routeCase), lineWidth(12f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
            s.addLayer(
                LineLayer("route-line", "route-src").withProperties(
                    lineColor(pal.route), lineWidth(7.5f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
            }
            // the arrow through the next manoeuvre (only ever filled in by the Navigator layout)
            s.addSource(GeoJsonSource("turn-src")); s.addSource(GeoJsonSource("turnhead-src"))
            s.addLayer(LineLayer("turn-case", "turn-src").withProperties(lineColor("#14161A"), lineWidth(11f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
            s.addLayer(LineLayer("turn-line", "turn-src").withProperties(lineColor("#FFFFFF"), lineWidth(6f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
            s.addImage("turnhead", arrowHead())
            s.addLayer(
                SymbolLayer("turn-head", "turnhead-src").withProperties(
                    iconImage("turnhead"), iconSize(0.62f), iconRotate(Expression.get("bearing")),
                    iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
                    iconAllowOverlap(true), iconIgnorePlacement(true),
                )
            )
            // 3D buildings, drawn under the route so the line is never hidden behind a block
            runCatching {
                val color = when (theme) { 10 -> "#1E86A6"; 9 -> "#27375A"; 6 -> "#123847"; else -> if (dark) "#2B313C" else if (nav) "#D3D6DB" else "#D9D4CC" }
                s.addLayerBelow(
                    FillExtrusionLayer("bld3d", "openmaptiles").apply { sourceLayer = "building"; minZoom = 14.5f }.withProperties(
                        fillExtrusionColor(color), fillExtrusionHeight(Expression.get("render_height")),
                        fillExtrusionBase(Expression.get("render_min_height")), fillExtrusionOpacity(if (theme == 10) 0.4f else if (nav && !dark) 0.6f else 0.82f),
                        visibility(if (is3d || theme >= 9) Property.VISIBLE else Property.NONE),
                    ), "route-case",
                )
            }
            s.addSource(GeoJsonSource("dest-src"))
            s.addLayer(
                CircleLayer("dest", "dest-src").withProperties(
                    circleRadius(10f), circleColor("#FF4D4D"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f),
                )
            )
            val sel = Expression.eq(Expression.get("s"), Expression.literal(1))
            s.addSource(GeoJsonSource("poi-src"))
            s.addLayer(
                CircleLayer("poi", "poi-src").withProperties(
                    circleRadius(Expression.switchCase(sel, Expression.literal(21f), Expression.literal(15f))),
                    circleColor(Expression.switchCase(sel, Expression.color(0xFF2F7BFF.toInt()), Expression.color(0xFFFF7A1A.toInt()))),
                    circleStrokeColor("#FFFFFF"), circleStrokeWidth(2.5f),
                )
            )
            s.addLayer(
                SymbolLayer("poi-num", "poi-src").withProperties(
                    textField(Expression.get("n")), textSize(15f), textColor("#FFFFFF"),
                    textFont(arrayOf("Noto Sans Regular")), textAllowOverlap(true), textIgnorePlacement(true),
                )
            )
            s.addSource(GeoJsonSource("puck-src"))
            s.addImage("puck", puckBitmap(pal.puck))
            s.addLayer(
                SymbolLayer("puck", "puck-src").withProperties(
                    iconImage("puck"), iconRotate(Expression.get("bearing")),
                    iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                    iconAllowOverlap(true), iconIgnorePlacement(true),
                )
            )
            style = s
            styleGen++
        }
    }

    /**
     * The Navigator's day map: pale grey land, white streets with grey edges, soft yellow main roads and highways,
     * muted parks and water. Only colours change, so the map data, labels, shields and saved offline area stay the same.
     * The yellows are kept pale on purpose so they are not mistaken for the saturated colours of live traffic.
     */
    private fun paleDay(s: Style) {
        (s.getLayer("background") as? BackgroundLayer)?.setProperties(backgroundColor("#ECEDEF"))
        s.getLayer("natural_earth")?.setProperties(visibility(Property.NONE))
        for (l in s.layers) {
            val id = l.id
            when (l) {
                is FillLayer -> when {
                    id == "water" -> "#B9D4EA"
                    id == "park" || id == "landcover_wood" -> "#D3E4CB"
                    id == "landcover_grass" -> "#DCE9D5"
                    id == "landcover_sand" -> "#EDEBE2"
                    id == "landuse_residential" -> "#E7E8EB"
                    id.startsWith("landuse_") -> "#E2E4E8"
                    id == "aeroway_fill" -> "#DCDEE2"
                    id == "building" -> "#D9DBDF"
                    else -> null
                }?.let { l.setProperties(fillColor(it)); if (id == "building" || id == "park") l.setProperties(fillOutlineColor(if (id == "park") "#C5D9BB" else "#C6C9CF")) }
                is LineLayer -> {
                    val casing = id.endsWith("_casing")
                    when {
                        id.startsWith("waterway") -> "#B9D4EA"
                        id == "park_outline" -> "#C5D9BB"
                        id.startsWith("aeroway") -> "#FFFFFF"
                        id.contains("rail") -> "#BFC3C9"
                        id.startsWith("boundary") -> null
                        id.contains("motorway") -> if (casing) "#C9A24A" else "#F7DE94"
                        id.contains("trunk_primary") || id.endsWith("_link") || id.endsWith("_link_casing") -> if (casing) "#CDB064" else "#FBEDBE"
                        id.contains("secondary_tertiary") -> if (casing) "#A8AEB7" else "#FFFFFF"
                        id.contains("path_pedestrian") -> if (casing) "#D0D3D8" else "#F7F8F9"
                        id.contains("minor") || id.contains("street") || id.contains("service_track") -> if (casing) "#BDC2C9" else "#FFFFFF"
                        else -> null
                    }?.let { l.setProperties(lineColor(it)) }
                }
                is SymbolLayer -> when {
                    id.startsWith("highway-name") -> l.setProperties(textColor("#30353C"), textHaloColor("#FFFFFF"), textHaloWidth(1.6f))
                    id.startsWith("label_") -> l.setProperties(textColor("#1B1F25"), textHaloColor("#FFFFFF"), textHaloWidth(1.6f))
                    id.startsWith("water") -> l.setProperties(textColor("#4E7396"), textHaloColor("#FFFFFF"))
                }
                else -> {}
            }
        }
    }

    /** The stock dark style is nearly black-on-black; recolour it so roads read at a glance. */
    private fun restyle(s: Style, p: MapPalette) {
        fun fill(id: String, c: String) { (s.getLayer(id) as? FillLayer)?.setProperties(fillColor(c)) }
        fun line(id: String, c: String) { (s.getLayer(id) as? LineLayer)?.setProperties(lineColor(c)) }
        (s.getLayer("background") as? BackgroundLayer)?.setProperties(backgroundColor(p.bg))
        fill("landuse_residential", p.land); fill("water", p.water); line("waterway", p.water)
        fill("landcover_wood", p.park); fill("landuse_park", p.park); fill("building", p.building)
        line("highway_path", p.path); line("highway_minor", p.minor)
        line("highway_major_casing", p.majorCase); line("highway_major_inner", p.major); line("highway_major_subtle", p.major)
        line("highway_motorway_casing", p.motorCase); line("highway_motorway_inner", p.motor); line("highway_motorway_subtle", p.motor)
        for (l in s.layers) {
            if (l !is SymbolLayer) continue
            val c = when {
                l.id == "highway_name_motorway" -> p.labelMajor
                l.id.startsWith("highway_name") -> p.label
                l.id.startsWith("place_") -> p.labelMajor
                l.id == "water_name" -> "#5F86A8"
                else -> continue
            }
            l.setProperties(textColor(c), textHaloColor(p.halo), textHaloWidth(1.3f))
        }
    }

    private fun puckBitmap(color: Int): Bitmap {
        val size = 120
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val path = Path().apply {
            moveTo(size / 2f, 10f)
            lineTo(size - 22f, size - 18f)
            lineTo(size / 2f, size - 40f)
            lineTo(22f, size - 18f)
            close()
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.FILL; p.color = color
        p.setShadowLayer(8f, 0f, 3f, 0x80000000.toInt())
        c.drawPath(path, p)
        p.clearShadowLayer()
        p.style = Paint.Style.STROKE; p.strokeWidth = 7f; p.color = 0xFFFFFFFF.toInt(); p.strokeJoin = Paint.Join.ROUND
        c.drawPath(path, p)
        return bmp
    }

    // ---- smooth positioning: GPS arrives once a second, the map is redrawn many times a second in between
    private var fixLat = 0.0; private var fixLon = 0.0
    private var fixSpeed = 0f; private var fixBearing = 0.0
    private var fixAt = 0L; private var hasFix = false
    private var dispLat = 0.0; private var dispLon = 0.0
    private var dispBearing = 0.0; private var dispZoom = 16.5
    private var lastFrame = 0L

    /** Records a new GPS fix. Drawing happens in [frame]. */
    fun updatePuck(l: Location?) {
        if (l == null) return
        fixLat = l.latitude; fixLon = l.longitude
        fixSpeed = if (l.hasSpeed()) l.speed else 0f
        // below walking pace the heading is noise: hold the last good one so the marker never spins at a stop
        if (l.hasBearing() && fixSpeed > (if (navigator) 0.9f else 1.5f)) fixBearing = l.bearing.toDouble()
        fixAt = android.os.SystemClock.elapsedRealtime()
        if (!hasFix) { dispLat = fixLat; dispLon = fixLon; dispBearing = fixBearing; hasFix = true }
    }

    // What the map was last told, so a parked car does not make it redraw the same picture many times a second.
    private var sentStyle: Style? = null
    private var sentLat = 0.0; private var sentLon = 0.0; private var sentBearing = -1.0
    private var sentPos: CameraPosition? = null
    private var sentAt = 0L

    /** Moves the camera only when the view changes; the same view is repeated once a second in case something else moved the map. */
    private fun aim(m: MapLibreMap, pos: CameraPosition, now: Long) {
        if (pos == sentPos && now - sentAt < 1000) return
        sentPos = pos; sentAt = now
        m.moveCamera(CameraUpdateFactory.newCameraPosition(pos))
    }

    /** Called every screen frame: glides the marker and camera towards where the car is now. */
    fun frame() {
        val s = style ?: return
        val m = map ?: return
        if (!hasFix) return
        val now = android.os.SystemClock.elapsedRealtime()
        val nav = navigator
        if (!nav && now - lastFrame < 40) return // about 25 updates a second is plenty; the Navigator layout draws every frame
        val dtF = if (lastFrame == 0L) 0.016 else ((now - lastFrame) / 1000.0).coerceIn(0.001, 0.25)
        lastFrame = now

        // Where the car should be right now: last fix carried forward along its heading (for at most 1.5 s).
        val dt = ((now - fixAt).coerceIn(0, 1500)) / 1000.0
        val dist = fixSpeed * dt
        val br = Math.toRadians(fixBearing)
        val tLat = fixLat + dist * Math.cos(br) / 110540.0
        val tLon = fixLon + dist * Math.sin(br) / (111320.0 * Math.cos(Math.toRadians(fixLat)).coerceAtLeast(0.01))

        // Ease towards it. A big jump (first fix, tunnel exit) snaps instead of sliding across the map.
        val gap = haversine(dispLat, dispLon, tLat, tLon)
        // per-frame easing; in the Navigator layout it is worked out from the time since the last frame, so it looks the same at any frame rate
        val kp = if (nav) 1 - Math.exp(-dtF / 0.15) else 0.22
        val kb = if (nav) 1 - Math.exp(-dtF / 0.30) else 0.12
        // the last few centimetres and hundredths of a degree are taken in one step, so the glide ends instead of creeping for ever
        if (gap > 300 || gap < 0.03) { dispLat = tLat; dispLon = tLon } else { dispLat += (tLat - dispLat) * kp; dispLon += (tLon - dispLon) * kp }
        var dB = (fixBearing - dispBearing) % 360.0
        if (dB > 180) dB -= 360.0 else if (dB < -180) dB += 360.0
        dispBearing = if (Math.abs(dB) < 0.03) (fixBearing + 360.0) % 360.0 else (dispBearing + dB * kb + 360.0) % 360.0

        if (s !== sentStyle) { sentStyle = s; sentBearing = -1.0; sentPos = null }
        if (dispLat != sentLat || dispLon != sentLon || dispBearing != sentBearing) {
            sentLat = dispLat; sentLon = dispLon; sentBearing = dispBearing
            s.getSourceAs<GeoJsonSource>("puck-src")?.setGeoJson(
                Feature.fromGeometry(Point.fromLngLat(dispLon, dispLat)).apply { addNumberProperty("bearing", dispBearing) }
            )
        }
        if (!following) {
            sentPos = null
            // Navigator: a panned or overview map goes back to following after 8 quiet seconds (not while search pins are up)
            if (nav && Nav.results.isEmpty() && now - maxOf(touchedAt, idleFrom) > 8000) following = true else return
        }
        if (nav) {
            val mph = (currentSpeed().first ?: (fixSpeed * 3.6f)) * 0.621371
            // close in town, pulled back on the highway, and close again for the last 150 m before a manoeuvre
            var z = 17.6 - ((mph - 25.0) / 30.0).coerceIn(0.0, 1.0) * 2.4
            if (Nav.route != null && Nav.nextStep != null && Nav.nextDistM < 150) z = maxOf(z, 17.8)
            if (!is3d) z -= 0.8
            dispZoom = if (first || Math.abs(z - dispZoom) < 0.002) z else dispZoom + (z - dispZoom) * (1 - Math.exp(-dtF / 1.1))
            val left = MapPad.start.value * density.toDouble()
            val bottom = 92.0 * density
            // the car sits in the lower third, clear of the trip bar, so most of the screen is road ahead
            val b = CameraPosition.Builder().target(LatLng(dispLat, dispLon)).zoom(dispZoom)
            val pos = (if (is3d) b.bearing(dispBearing).tilt(50.0).padding(left, m.height * 0.40 + bottom, 0.0, bottom)
                else b.bearing(0.0).tilt(0.0).padding(left, m.height * 0.10 + bottom, 0.0, bottom)).build()
            first = false
            aim(m, pos, now)
            return
        }
        val v = fixSpeed
        val zoom = if (is3d) when {
            v > 28 -> 15.6; v > 18 -> 16.3; v > 8 -> 17.0; else -> 17.6
        } else when {
            v > 28 -> 14.3; v > 18 -> 15.2; v > 8 -> 16.0; else -> 16.8
        }
        dispZoom = if (first || Math.abs(zoom - dispZoom) < 0.002) zoom else dispZoom + (zoom - dispZoom) * 0.04
        val pos = CameraPosition.Builder()
            .target(LatLng(dispLat, dispLon))
            .zoom(dispZoom).bearing(dispBearing).tilt(if (is3d) 60.0 else if (Nav.route != null) 30.0 else if (Prefs.theme == 6 || Prefs.theme >= 9) 58.0 else 40.0)
            .padding(MapPad.start.value * density.toDouble(), m.height * (if (is3d) 0.4 else 0.35), 0.0, 0.0)
            .build()
        first = false
        aim(m, pos, now)
    }
    fun setRoute(r: Route?) {
        val s = style ?: return
        val empty = FeatureCollection.fromFeatures(emptyList<Feature>())
        val line = s.getSourceAs<GeoJsonSource>("route-src")
        val dest = s.getSourceAs<GeoJsonSource>("dest-src")
        if (r == null) { line?.setGeoJson(empty); dest?.setGeoJson(empty); return }
        line?.setGeoJson(LineString.fromLngLats(List(r.lat.size) { Point.fromLngLat(r.lon[it], r.lat[it]) }))
        dest?.setGeoJson(Point.fromLngLat(r.lon.last(), r.lat.last()))
    }

    /** Numbered pins for search results. */
    fun setPois(list: List<Place>, selected: Place?) {
        val s = style ?: return
        val feats = list.mapIndexed { i, p ->
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                addNumberProperty("i", i); addStringProperty("n", "${i + 1}"); addNumberProperty("s", if (p == selected) 1 else 0)
            }
        }
        s.getSourceAs<GeoJsonSource>("poi-src")?.setGeoJson(FeatureCollection.fromFeatures(feats))
    }

    /** Frames all results (and the car) in the part of the map not covered by the list. */
    fun fitPois(list: List<Place>, me: Location?) {
        val m = map ?: return
        if (list.isEmpty()) return
        following = false
        try {
            val b = LatLngBounds.Builder()
            list.forEach { b.include(LatLng(it.lat, it.lon)) }
            me?.let { b.include(LatLng(it.latitude, it.longitude)) }
            val inset = listInset(m)
            // a full-screen style's own panels (MapPad) cover the left and top of the map as well
            val left = (if (inset > 0) inset + 60 else 70) + (MapPad.start.value * density).toInt()
            val top = (if (inset > 0) 90 else (250 * density).toInt()) + (MapPad.top.value * density).toInt()
            m.animateCamera(CameraUpdateFactory.newLatLngBounds(b.build(), 0.0, 0.0, left, top, 90, 90), 800)
        } catch (e: Exception) {
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(list[0].lat, list[0].lon), 14.0), 800)
        }
    }

    fun focus(p: Place) {
        following = false
        val m = map ?: return
        val inset = listInset(m)
        val pos = CameraPosition.Builder(m.cameraPosition).target(LatLng(p.lat, p.lon))
            .padding(inset.toDouble() + MapPad.start.value * density, (if (inset > 0) 0.0 else 230.0 * density) + MapPad.top.value * density, 0.0, 0.0).build()
        m.animateCamera(CameraUpdateFactory.newCameraPosition(pos), 500)
    }

    /** Live traffic-flow overlay (TomTom). Re-adding the source forces fresh tiles. */
    fun setTraffic(on: Boolean) {
        val s = style ?: return
        s.getLayer("traffic")?.let { s.removeLayer(it) }
        s.getSource("traffic-src")?.let { s.removeSource(it) }
        val key = Keys.tomtom
        if (!on || key.isEmpty()) return
        val flavor = if (dark) "relative0-dark" else "relative0"
        val tiles = TileSet("2.1.0", "https://api.tomtom.com/traffic/map/4/tile/flow/$flavor/{z}/{x}/{y}.png?tileSize=512&key=$key&t=${trafficGen++}")
        tiles.maxZoom = 22f
        s.addSource(RasterSource("traffic-src", tiles, 512))
        s.addLayerBelow(RasterLayer("traffic", "traffic-src").withProperties(rasterOpacity(0.92f), rasterFadeDuration(0f)), "route-case")
    }

    fun recenter() {
        following = true
    }

    fun zoomBy(delta: Double) {
        following = false
        touchedAt = android.os.SystemClock.elapsedRealtime()
        map?.animateCamera(CameraUpdateFactory.zoomBy(delta), 250)
    }
}

@Composable
fun MapPanel(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val ctl = remember { MapCtl() }
    ctl.density = androidx.compose.ui.platform.LocalDensity.current.density
    val mapView = remember {
        MapLibre.getInstance(ctx)
        MapView(ctx, MapLibreMapOptions.createFromAttributes(ctx).textureMode(true)).apply {
            onCreate(null)
            // a small processor (four cores or fewer) draws the map at half rate, which leaves it room for everything else
            if (Runtime.getRuntime().availableProcessors() <= 4) setMaximumFps(30)
            getMapAsync { ctl.attach(it) }
            // Any touch on the map brings the zoom buttons up for a few seconds; the touch itself is left to the map.
            @Suppress("ClickableViewAccessibility")
            setOnTouchListener { _, _ -> ctl.touchedAt = android.os.SystemClock.elapsedRealtime(); false }
        }
    }
    DisposableEffect(Unit) {
        val lifecycle = (ctx as ComponentActivity).lifecycle
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); mapView.onDestroy() }
    }

    val noFix by remember { derivedStateOf { Gps.loc == null } }
    val route = Nav.route
    val results = Nav.results
    val selected = Nav.selected
    val navi = Prefs.mapLayout == 1
    ctl.navigator = navi
    // Navigator picks day or night colours itself (or as told); Classic keeps its own Dark map switch
    LaunchedEffect(navi) { while (navi) { DayNight.update(Gps.loc); delay(60_000) } }
    val dark = if (navi) navNight else Prefs.darkMap
    LaunchedEffect(ctl.map, dark, Prefs.theme, navi) { ctl.loadStyle(dark, Prefs.theme, navi) }
    LaunchedEffect(Nav.nextStep, route, navi, ctl.styleGen) { ctl.setTurn(if (navi) route else null, Nav.nextStep) }
    val moving by remember { derivedStateOf { (currentSpeed().first ?: 0f) > 6f } }
    LaunchedEffect(moving, navi, ctl.styleGen) { ctl.declutter(navi && moving) }
    LaunchedEffect(ctl.styleGen, Prefs.traffic) {
        while (true) { ctl.setTraffic(Prefs.traffic); delay(180_000) }
    }
    LaunchedEffect(route != null, Prefs.nav3d, navi, ctl.styleGen) { ctl.set3d(Prefs.nav3d && (navi || route != null)) }
    // position fixes go straight to the map controller, without redrawing this whole panel once a second
    LaunchedEffect(ctl.styleGen) { snapshotFlow { Gps.loc }.collect { ctl.updatePuck(it) } }
    LaunchedEffect(ctl.styleGen) { while (true) { withFrameNanos { }; ctl.frame() } }
    LaunchedEffect(route, ctl.styleGen) {
        ctl.setRoute(route)
        if (route != null) ctl.recenter()
    }
    LaunchedEffect(results, ctl.styleGen) {
        ctl.setPois(results, Nav.selected)
        if (results.isNotEmpty()) ctl.fitPois(results, Gps.loc)
    }
    LaunchedEffect(route?.dest, results.isNotEmpty()) { if (route != null || results.isNotEmpty()) Ui.mediaFocus = false }
    LaunchedEffect(Ui.mediaFocus) { if (Nav.results.isEmpty()) ctl.recenter() }
    LaunchedEffect(selected) {
        ctl.setPois(Nav.results, selected)
        selected?.let { ctl.focus(it) }
    }

    BoxWithConstraints(modifier.background(Color(0xFF0B0D11))) {
        val narrow = maxWidth < 520.dp
        // Zoom buttons stay out of the way until the map is touched, then leave again after a few quiet seconds.
        var zoomShown by remember { mutableStateOf(false) }
        LaunchedEffect(ctl.touchedAt) { if (ctl.touchedAt != 0L) { zoomShown = true; delay(6000); zoomShown = false } }
        AndroidView({ mapView }, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().padding(start = MapPad.start, top = MapPad.top)) {

        if (navi && !narrow) NavigatorHud(ctl) else {
        Column(Modifier.align(Alignment.TopStart).padding(12.dp).widthIn(max = if (route == null && results.isNotEmpty()) 310.dp else 430.dp)) {
            when {
                route != null -> NavBanner(narrow)
                Ui.mediaFocus -> {}
                results.isNotEmpty() -> ResultsPanel(if (narrow) 132.dp else 330.dp)
                else -> SearchBox()
            }
            Nav.error?.let {
                Spacer(Modifier.height(8.dp))
                Glass(Modifier.clickable { Nav.error = null }) { Text(it, Modifier.padding(14.dp), color = Color(0xFFFFB4A8), fontSize = 16.sp) }
            }
            if (Nav.busy || Nav.searching) {
                Spacer(Modifier.height(8.dp))
                Glass {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp)); Text(if (Nav.busy) "Finding route…" else "Searching nearby…", fontSize = 16.sp)
                    }
                }
            }
        }

        if (!Ui.mediaFocus) Column(Modifier.align(if (route == null && results.isNotEmpty()) Alignment.BottomEnd else Alignment.CenterStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (route != null) Surface(
                Modifier.size(56.dp).clip(CircleShape).clickable { Prefs.nav3d = !Prefs.nav3d; Prefs.save(); ctl.following = true },
                shape = CircleShape, color = if (Prefs.nav3d) Chrome.strong else Chrome.glass, shadowElevation = 6.dp,
            ) { Box(contentAlignment = Alignment.Center) { Text(if (Prefs.nav3d) "3D" else "2D", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (Prefs.nav3d) Chrome.onStrong else Color.White) } }
            if (!ctl.following) MapButton(Icons.Filled.MyLocation, tint = Chrome.locate) { ctl.recenter() }
            if (zoomShown) {
                MapButton(Icons.Filled.Add) { ctl.zoomBy(1.0) }
                MapButton(Icons.Filled.Remove) { ctl.zoomBy(-1.0) }
            }
        }

        val limit = SpeedLimit.kmh
        if (limit != null && !MapPad.limitInCluster && !Ui.mediaFocus && !(narrow && results.isNotEmpty())) {
            val now = currentSpeed().first
            SpeedLimitSign(
                limit, speeding = now != null && now > limit + 8f,
                modifier = Modifier.align(if (!narrow) Alignment.TopEnd else if (route != null) Alignment.CenterEnd else Alignment.BottomEnd).padding(12.dp),
            )
        }
        if (route != null && !Ui.mediaFocus) {
            Glass(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                Row(Modifier.padding(horizontal = if (narrow) 12.dp else 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(Fmt.duration(Nav.remainingS), fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF6FE08A), maxLines = 1)
                        val eta = DateFormat.getTimeFormat(ctx).format(Date(System.currentTimeMillis() + (Nav.remainingS * 1000).toLong()))
                        Text("${Fmt.dist(Nav.remainingM)} · arrive $eta" + (Fuel.routeCost()?.let { " · ≈${Fuel.money(it)} gas" } ?: ""), fontSize = if (narrow) 13.sp else 15.sp, color = Color(0xFFB6BEC9), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (route.liveTraffic) {
                            val delay = route.delayS
                            Text(
                                if (delay >= 60) "+${Fmt.duration(delay)} traffic" else "Live traffic · no delays",
                                fontSize = if (narrow) 12.sp else 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (delay >= 300) Color(0xFFFF6B5E) else if (delay >= 60) Color(0xFFFFB02E) else Chrome.dim,
                            )
                        }
                    }
                    Spacer(Modifier.width(if (narrow) 8.dp else 16.dp))
                    if (narrow) Box(
                        Modifier.size(48.dp).clip(CircleShape).background(Color(0xFFC6392F)).clickable { Nav.stop() }, contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "End route", Modifier.size(28.dp), tint = Color.White) }
                    else Button(
                        onClick = { Nav.stop() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC6392F), contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                    ) { Text("End", fontSize = 18.sp) }
                }
            }
        } else if (noFix) {
            Glass(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                Text("Waiting for GPS…", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), fontSize = 15.sp, color = Color(0xFFB6BEC9))
            }
        }
        }
        }
    }
}

@Composable
private fun Glass(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(22.dp), color = Chrome.glass, contentColor = Color.White, shadowElevation = 8.dp, content = content)
}

@Composable
private fun MapButton(icon: ImageVector, tint: Color = Color.White, onClick: () -> Unit) {
    Surface(
        Modifier.size(56.dp).clip(CircleShape).clickable(onClick = onClick),
        shape = CircleShape, color = Chrome.glass, shadowElevation = 6.dp,
    ) { Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(28.dp), tint = tint) } }
}

private val CATEGORIES = listOf(
    Triple("Gas", "gas station", Icons.Filled.LocalGasStation),
    Triple("Food", "restaurant", Icons.Filled.Restaurant),
    Triple("Coffee", "coffee shop", Icons.Filled.LocalCafe),
    Triple("Parking", "parking", Icons.Filled.LocalParking),
    Triple("Charging", "EV charging station", Icons.Filled.EvStation),
    Triple("Groceries", "grocery store", Icons.Filled.ShoppingCart),
    Triple("Hotels", "hotel", Icons.Filled.Hotel),
)

@Composable
internal fun SearchBox() {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(listOf<Place>()) }
    var focused by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var open by Ui::searchOpen
    // Opening the search widens the map, which can move this box to another place in the layout: the old one leaves and
    // a new one arrives in the same pass. Only when none is left does the search close.
    DisposableEffect(Unit) {
        Ui.searchBoxes++
        onDispose { Ui.searchBoxes--; android.os.Handler(android.os.Looper.getMainLooper()).post { if (Ui.searchBoxes <= 0) Ui.searchOpen = false } }
    }
    val focus = LocalFocusManager.current

    LaunchedEffect(query) {
        if (query.trim().length < 3) { results = emptyList(); searching = false; return@LaunchedEffect }
        delay(450)
        searching = true
        results = try {
            withContext(Dispatchers.IO) { Nav.search(query.trim(), Gps.loc) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        searching = false
    }

    fun showOnMap(q: String) {
        if (q.isBlank()) return
        query = ""; focus.clearFocus(); Nav.showOnMap(q.trim())
    }

    // Closed, the search is one small pill so the map stays clear; it opens on a tap and closes itself when left alone.
    LaunchedEffect(open, focused, query) { if (open && !focused && query.isBlank()) { delay(10_000); open = false } }
    if (!open) Surface(
        Modifier.clip(RoundedCornerShape(50)).clickable { open = true },
        shape = RoundedCornerShape(50), color = Chrome.glass, contentColor = Color.White, shadowElevation = 8.dp,
    ) {
        Row(Modifier.height(56.dp).padding(start = 18.dp, end = 26.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, "Search", Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text("Where to?", fontSize = 19.sp, color = Chrome.dim, maxLines = 1)
        }
    } else Glass {
        Column {
            TextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                placeholder = { Text("Where to?", fontSize = 20.sp, color = Chrome.dim, maxLines = 1) },
                leadingIcon = { Icon(Icons.Filled.Search, null, Modifier.size(28.dp)) },
                trailingIcon = {
                    if (searching) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else IconButton({ if (query.isEmpty()) open = false; query = ""; focus.clearFocus() }) { Icon(Icons.Filled.Close, "Close") }
                },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 20.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { showOnMap(query) }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
            )
            // Quick categories: one tap shows every match nearby as pins.
            BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
              // as many chips as fit across; no sideways scrolling
              val shown = (maxWidth / 116.dp).toInt().coerceIn(2, CATEGORIES.size)
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CATEGORIES.take(shown).forEach { (label, q, icon) ->
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(50)).background(Chrome.chip).clickable { showOnMap(q) }
                            .padding(horizontal = 5.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(icon, null, Modifier.size(18.dp), tint = Chrome.accent)
                        Spacer(Modifier.width(4.dp))
                        Text(label, fontSize = 15.sp, maxLines = 1)
                    }
                }
              }
            }
            if (query.trim().length >= 2) {
                HorizontalDivider(color = Chrome.line)
                Row(
                    Modifier.fillMaxWidth().clickable { showOnMap(query) }.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Map, null, tint = Chrome.accent)
                    Spacer(Modifier.width(14.dp))
                    Text("Show “${query.trim()}” on the map", fontSize = 17.sp, color = Chrome.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val list = if (query.isBlank() && focused) Prefs.recents else results
            list.take(5).forEach { p ->
                HorizontalDivider(color = Chrome.line)
                Row(
                    Modifier.fillMaxWidth().clickable { query = ""; focus.clearFocus(); open = false; Nav.navigateTo(p) }
                        .padding(horizontal = 18.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (query.isBlank()) Icons.Filled.History else Icons.Filled.Place, null, tint = Chrome.dim)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(p.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (p.detail.isNotBlank()) Text(p.detail, fontSize = 13.sp, color = Chrome.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** List that accompanies the numbered pins; tap a row (or a pin) to select, then Go. */
@Composable
internal fun ResultsPanel(maxList: androidx.compose.ui.unit.Dp) {
    val results = Nav.results
    val selected = Nav.selected
    val me = Gps.loc
    val per = if (maxList < 200.dp) 2 else 4
    var page by remember(results) { mutableIntStateOf(0) }
    LaunchedEffect(selected) {
        val i = results.indexOf(selected)
        if (i >= 0) page = i / per
    }
    Glass {
        Column {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null, tint = Chrome.dim)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(Nav.resultsQuery.replaceFirstChar { it.uppercase() }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${results.size} nearby", fontSize = 13.sp, color = Chrome.dim)
                }
                IconButton({ Nav.clearResults() }) { Icon(Icons.Filled.Close, "Close results") }
            }
            Column {
                results.withIndex().drop(page * per).take(per).forEach { (i, p) ->
                    val sel = p == selected
                    HorizontalDivider(color = Chrome.line)
                    Row(
                        Modifier.fillMaxWidth().background(if (sel) Chrome.selected else Color.Transparent)
                            .clickable { Nav.selected = p }.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(30.dp).clip(CircleShape).background(if (sel) tc(0xFF2F7BFF) else Color(0xFFFF7A1A)),
                            contentAlignment = Alignment.Center,
                        ) { Text("${i + 1}", fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val dist = me?.let { Fmt.dist(haversine(it.latitude, it.longitude, p.lat, p.lon)) }
                            Text(
                                listOfNotNull(dist, p.detail.takeIf { it.isNotBlank() }).joinToString(" · "),
                                fontSize = 13.sp, color = Chrome.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (sel) Button(
                            onClick = { Nav.navigateTo(p) },
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier.padding(start = 8.dp),
                        ) {
                            Icon(Icons.Filled.Navigation, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp)); Text("Go", fontSize = 16.sp)
                        }
                    }
                }
            }
            if (results.size > per) PagerBar(page, (results.size + per - 1) / per, modifier = Modifier.padding(start = 10.dp, bottom = 8.dp)) { page = it }
        }
    }
}

@Composable
private fun NavBanner(narrow: Boolean = false) {
    val step = Nav.nextStep
    Surface(shape = RoundedCornerShape(22.dp), color = Chrome.strong, contentColor = Chrome.onStrong, shadowElevation = 8.dp) {
        Row(Modifier.fillMaxWidth().stepIn(step).padding(if (narrow) 10.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(maneuverIcon(step), null, Modifier.size(if (narrow) 40.dp else 56.dp))
            Spacer(Modifier.width(if (narrow) 8.dp else 12.dp))
            Column {
                Text(if (step != null) Fmt.dist(Nav.nextDistM) else "", fontSize = if (narrow) 26.sp else 30.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(
                    step?.text ?: "Continue to ${Nav.route?.dest?.name ?: "destination"}",
                    fontSize = if (narrow) 16.sp else 18.sp, maxLines = if (narrow) 3 else 2, overflow = TextOverflow.Ellipsis, lineHeight = if (narrow) 19.sp else 22.sp,
                )
            }
        }
    }
}

internal fun maneuverIcon(s: Step?): ImageVector = when {
    s == null -> Icons.Filled.Straight
    s.type == "arrive" -> Icons.Filled.Flag
    s.type == "roundabout" || s.type == "rotary" -> Icons.Filled.RoundaboutRight
    s.type == "merge" -> Icons.Filled.Merge
    s.modifier == "left" -> Icons.Filled.TurnLeft
    s.modifier == "right" -> Icons.Filled.TurnRight
    s.modifier == "slight left" -> Icons.Filled.TurnSlightLeft
    s.modifier == "slight right" -> Icons.Filled.TurnSlightRight
    s.modifier == "sharp left" -> Icons.Filled.TurnSharpLeft
    s.modifier == "sharp right" -> Icons.Filled.TurnSharpRight
    s.modifier == "uturn" -> Icons.Filled.UTurnLeft
    else -> Icons.Filled.Straight
}

/** The posted limit in the driver's units, rounded to the steps signs use (5 mph, 10 km/h). */
fun limitText(limitKmh: Float): String =
    Fmt.speed(limitKmh).let { if (Prefs.imperial) Math.round(it / 5f) * 5 else Math.round(it / 10f) * 10 }.toString()

/** True when the vehicle is clearly over the posted limit. */
fun speeding(kmh: Float?, limitKmh: Float?): Boolean = kmh != null && limitKmh != null && kmh > limitKmh + 8f

/**
 * The speed-limit sign for a layout to put beside its own speed readout. While it is on screen the map leaves
 * its own copy out. Draws nothing when the limit of the road is not known.
 */
@Composable
fun ClusterLimit(kmh: Float?, modifier: Modifier = Modifier) {
    DisposableEffect(Unit) { MapPad.limitHolders++; onDispose { MapPad.limitHolders-- } }
    val limit = SpeedLimit.kmh ?: return
    SpeedLimitSign(limit, speeding(kmh, limit), modifier)
}

/** Road-sign style speed limit: a US "SPEED LIMIT" plate in imperial units, a red-ring roundel in metric. Turns red when speeding. */
@Composable
fun SpeedLimitSign(limitKmh: Float, speeding: Boolean, modifier: Modifier) {
    val number = limitText(limitKmh)
    val ink = if (speeding) Color(0xFFD9261C) else Color(0xFF111111)
    if (Prefs.imperial) {
        val shape = RoundedCornerShape(9.dp)
        Column(
            modifier.shadow(8.dp, shape).clip(shape).background(Color.White).padding(3.dp)
                .border(2.5.dp, ink, RoundedCornerShape(7.dp)).padding(horizontal = 9.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("SPEED", fontSize = 10.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = ink)
            Text("LIMIT", fontSize = 10.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = ink)
            Text(number, fontSize = 30.sp, lineHeight = 32.sp, fontWeight = FontWeight.Black, color = ink)
        }
    } else {
        Box(
            modifier.size(66.dp).shadow(8.dp, CircleShape).clip(CircleShape).background(Color.White).border(7.dp, Color(0xFFD9261C), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text(number, fontSize = if (number.length > 2) 22.sp else 26.sp, fontWeight = FontWeight.Black, color = ink) }
    }
}
