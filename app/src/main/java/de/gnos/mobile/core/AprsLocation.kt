package de.gnos.mobile.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Liefert die aktuelle Position ueber den Android-Standortdienst (GPS oder
 * Netz). Benoetigt die Standortberechtigung; ohne Berechtigung null.
 */
object AprsLocation {
    private const val MAX_LAST_AGE_MS = 5 * 60_000L
    private const val FRESH_TIMEOUT_MS = 8_000L

    fun hasFinePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

    fun hasPermission(context: Context): Boolean {
        if (hasFinePermission(context)) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun current(context: Context): AprsPosition? {
        if (!hasPermission(context)) return null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val fine = hasFinePermission(context)
        val providers = buildList {
            if (fine && manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                add(LocationManager.GPS_PROVIDER)
            }
            if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                add(LocationManager.NETWORK_PROVIDER)
            }
            if (fine && LocationManager.GPS_PROVIDER !in this &&
                manager.isProviderEnabled(LocationManager.GPS_PROVIDER)
            ) {
                add(LocationManager.GPS_PROVIDER)
            }
        }
        // Zuerst eine frische Abfrage; bei Fehlschlag den naechsten Anbieter.
        for (provider in providers) {
            val fresh: Location? = withTimeoutOrNull(FRESH_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val cancel = CancellationSignal()
                    cont.invokeOnCancellation { cancel.cancel() }
                    try {
                        LocationManagerCompat.getCurrentLocation(
                            manager,
                            provider,
                            cancel,
                            ContextCompat.getMainExecutor(context),
                        ) { location ->
                            if (cont.isActive) cont.resume(location)
                        }
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
            if (fresh != null) return fresh.toAprsPosition()
        }
        // Nur eine wirklich junge letzte Position als Rueckfall verwenden.
        val now = System.currentTimeMillis()
        val last = providers
            .mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .filter { now - it.time in 0..MAX_LAST_AGE_MS }
            .maxByOrNull { it.time }
        return last?.toAprsPosition()
    }

    private fun Location.toAprsPosition(): AprsPosition = AprsPosition(
        latitude = latitude,
        longitude = longitude,
        accuracyM = if (hasAccuracy()) accuracy else null,
        timeMs = time,
    )
}
