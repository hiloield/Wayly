package kz.uralsk.citymap

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import ru.dgis.sdk.coordinates.GeoPoint

internal data class LiveLocation(
    val point: GeoPoint,
    val bearing: Float? = null,
    val speedMps: Float? = null,
)

internal object LocationHelper {
    val locationPermissions = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    fun getLastKnownGeoPoint(context: Context): GeoPoint? {
        if (!hasLocationPermission(context)) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        var best: Location? = null
        for (provider in providers) {
            try {
                if (!manager.isProviderEnabled(provider)) continue
                val candidate = manager.getLastKnownLocation(provider) ?: continue
                if (best == null || candidate.time > best.time) {
                    best = candidate
                }
            } catch (error: SecurityException) {
                Log.w("LocationHelper", "Location permission revoked at runtime", error)
                return null
            } catch (_: Exception) {
                // Skip unavailable provider
            }
        }
        return best?.let { GeoPoint(it.latitude, it.longitude) }
    }

    fun startUpdates(
        context: Context,
        fastMode: Boolean = false,
        onLiveLocation: ((LiveLocation) -> Unit)? = null,
        onLocation: (GeoPoint) -> Unit,
    ): () -> Unit {
        if (!hasLocationPermission(context)) return {}
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return {}
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val point = GeoPoint(location.latitude, location.longitude)
                onLocation(point)
                onLiveLocation?.invoke(
                    LiveLocation(
                        point = point,
                        bearing = if (location.hasBearing()) location.bearing else null,
                        speedMps = if (location.hasSpeed()) location.speed else null,
                    ),
                )
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }

        val minTimeMs = if (fastMode) 1_000L else 8_000L
        val minDistM = if (fastMode) 2f else 15f
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        var registered = false
        for (provider in providers) {
            try {
                if (manager.isProviderEnabled(provider)) {
                    manager.requestLocationUpdates(provider, minTimeMs, minDistM, listener, Looper.getMainLooper())
                    registered = true
                }
            } catch (error: SecurityException) {
                Log.w("LocationHelper", "Unable to start location updates", error)
                return {}
            } catch (_: Exception) {
                // Ignore provider errors
            }
        }

        return {
            if (registered) {
                try {
                    manager.removeUpdates(listener)
                } catch (_: Exception) {
                    // Ignore cleanup errors
                }
            }
        }
    }
}
