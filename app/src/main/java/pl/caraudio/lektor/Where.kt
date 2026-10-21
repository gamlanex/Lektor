package pl.caraudio.lektor

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Where the phone is, for the chat ("jaka będzie pogoda", "gdzie zjem obiad"): coarse is enough.
 * Plain Android LocationManager, no Google Play services. In the car the app has no screen of its
 * own, so the location is read while the mic foreground service runs (it carries the location type)
 * and kept for the following chat question.
 */
object Where {
    private const val TAG = "Lektor"

    /** A fix older than this is refreshed when possible. */
    private const val FRESH_MS = 10 * 60_000L

    data class Place(val lat: Double, val lon: Double, val city: String?, val region: String?, val at: Long) {
        /** "Płock (mazowieckie), współrzędne 52.547, 19.706" for the prompt. */
        fun describe(): String = listOfNotNull(
            city,
            region?.let { "($it)" },
        ).joinToString(" ").ifEmpty { "nieznana miejscowość" } + ", współrzędne %.3f, %.3f".format(Locale.ROOT, lat, lon)
    }

    @Volatile
    var last: Place? = null
        private set

    private val executor = Executors.newSingleThreadExecutor()

    fun granted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * Blocking (call off the main thread): newest known fix, or a fresh one within [waitMs].
     * Never throws; returns the previous place when nothing new can be read.
     */
    @SuppressLint("MissingPermission")
    fun refresh(context: Context, waitMs: Long = 3_000): Place? {
        if (!granted(context)) return last
        val manager = context.getSystemService(LocationManager::class.java) ?: return last
        val location = try {
            val known = manager.getProviders(true).mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
            if (known != null && System.currentTimeMillis() - known.time < FRESH_MS) known
            else current(manager, waitMs) ?: known
        } catch (e: Exception) {
            Log.w(TAG, "Location failed", e)
            null
        } ?: return last
        val place = Place(location.latitude, location.longitude, null, null, System.currentTimeMillis()).let { p ->
            // Same spot as before: keep the known town name, no new geocoding.
            val previous = last
            if (previous != null && previous.city != null && distanceKm(previous, p) < 2.0) p.copy(city = previous.city, region = previous.region)
            else name(context, p)
        }
        last = place
        Log.i(TAG, "Location: ${place.describe()}")
        return place
    }

    @SuppressLint("MissingPermission")
    private fun current(manager: LocationManager, waitMs: Long): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val provider = when {
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            else -> return null
        }
        var result: Location? = null
        val latch = CountDownLatch(1)
        manager.getCurrentLocation(provider, null, executor) { location ->
            result = location
            latch.countDown()
        }
        latch.await(waitMs, TimeUnit.MILLISECONDS)
        return result
    }

    /** Town and region by Android's geocoder (Polish names); without it, coordinates only. */
    @Suppress("DEPRECATION")
    private fun name(context: Context, place: Place): Place {
        if (!Geocoder.isPresent()) return place
        return runCatching {
            val address = Geocoder(context, Locale("pl", "PL")).getFromLocation(place.lat, place.lon, 1)?.firstOrNull()
                ?: return place
            place.copy(
                city = address.locality ?: address.subAdminArea ?: address.subLocality,
                region = address.adminArea?.removePrefix("Województwo ")?.removePrefix("województwo "),
            )
        }.getOrElse { place }
    }

    private fun distanceKm(a: Place, b: Place): Double {
        val out = FloatArray(1)
        Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, out)
        return out[0] / 1000.0
    }
}
