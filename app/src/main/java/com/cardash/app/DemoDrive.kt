package com.cardash.app

import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import kotlin.math.atan2
import kotlin.math.cos

/**
 * Demo drive: with demo mode on, a route that is started is driven by a made-up position moving along its line at a
 * steady speed, so the turn card, the spoken directions and the arrival can be seen at a desk.
 *
 * It only ever runs in demo mode with a route active. While it runs the real position is set aside, the screen says
 * "Demo drive", and when the route ends or demo mode is switched off the real position comes straight back. No
 * position, real or made-up, is saved.
 */
object DemoDrive {
    /** Metres a second: about 31 mph. */
    const val SPEED = 14.0

    /** The point [m] metres along the line, and the compass direction of travel there: latitude, longitude, bearing. Pure. */
    fun along(lat: DoubleArray, lon: DoubleArray, cum: DoubleArray, m: Double): DoubleArray {
        val d = m.coerceIn(0.0, cum.last())
        var i = 0
        while (i < cum.size - 2 && cum[i + 1] < d) i++
        val seg = cum[i + 1] - cum[i]
        val t = if (seg > 0) (d - cum[i]) / seg else 0.0
        val la = lat[i] + t * (lat[i + 1] - lat[i])
        val lo = lon[i] + t * (lon[i + 1] - lon[i])
        val dx = (lon[i + 1] - lon[i]) * cos(Math.toRadians(la))
        val dy = lat[i + 1] - lat[i]
        return doubleArrayOf(la, lo, (Math.toDegrees(atan2(dx, dy)) + 360) % 360)
    }

    /**
     * Test builds only, for pictures of the app: with demo mode on and no route, the made-up position is a public
     * landmark (the Space Needle in Seattle) instead of wherever the tablet really is.
     */
    var showcase = false
    private const val SHOW_LAT = 47.6205
    private const val SHOW_LON = -122.3493

    private var m = 0.0
    private var forRoute: Route? = null

    /** Called once a second. */
    fun tick() {
        val r = Nav.route
        if (Prefs.demo && showcase && (r == null || r.lat.size < 2)) {
            forRoute = null
            val l = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = SHOW_LAT; longitude = SHOW_LON; bearing = 0f; speed = 0f; accuracy = 3f
                time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            Gps.simulate(l)
            // the weather and the street name follow the made-up place too, so nothing of the real one is left on screen
            Weather.maybeRefresh(l); SpeedLimit.maybeUpdate(l)
            return
        }
        if (!Prefs.demo || r == null || r.lat.size < 2) { forRoute = null; Gps.endSimulation(); return }
        // a new route (or a refreshed one, which starts where the made-up truck is) is driven from its start
        if (r !== forRoute) { forRoute = r; m = 0.0 } else m += SPEED
        val p = along(r.lat, r.lon, r.cum, m)
        Gps.simulate(Location(LocationManager.GPS_PROVIDER).apply {
            latitude = p[0]; longitude = p[1]; bearing = p[2].toFloat(); speed = SPEED.toFloat(); accuracy = 3f
            time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })
    }
}
