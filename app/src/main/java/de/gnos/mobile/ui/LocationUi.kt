package de.gnos.mobile.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import de.gnos.mobile.core.AprsLocation
import de.gnos.mobile.core.AprsPosition
import kotlinx.coroutines.launch

/** Ergebnis der Standortabfrage fuer die Oberflaeche. */
sealed interface LocationResult {
    data class Found(val position: AprsPosition) : LocationResult
    data class Failed(val reason: LocationFailure) : LocationResult
}

enum class LocationFailure { DENIED, UNAVAILABLE }

private val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

/**
 * Liefert eine Funktion, die die Standortberechtigung anfragt (falls noetig)
 * und danach die aktuelle Position ermittelt.
 */
@Composable
fun rememberLocationFetcher(): (onResult: (LocationResult) -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<((LocationResult) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val cb = pending
        pending = null
        if (cb == null) return@rememberLauncherForActivityResult
        if (!AprsLocation.hasPermission(context)) {
            cb(LocationResult.Failed(LocationFailure.DENIED))
        } else {
            scope.launch {
                val pos = AprsLocation.current(context.applicationContext)
                cb(
                    if (pos != null) LocationResult.Found(pos)
                    else LocationResult.Failed(LocationFailure.UNAVAILABLE)
                )
            }
        }
    }
    return { cb ->
        if (AprsLocation.hasPermission(context)) {
            scope.launch {
                val pos = AprsLocation.current(context.applicationContext)
                cb(
                    if (pos != null) LocationResult.Found(pos)
                    else LocationResult.Failed(LocationFailure.UNAVAILABLE)
                )
            }
        } else {
            pending = cb
            launcher.launch(LOCATION_PERMISSIONS)
        }
    }
}

/** Fragt nur die Standortberechtigung an (z. B. beim Einschalten der APRS-Automatik). */
@Composable
fun rememberLocationPermissionRequester(): (onResult: (Boolean) -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val cb = pending
        pending = null
        cb?.invoke(AprsLocation.hasPermission(context))
    }
    return { cb ->
        if (AprsLocation.hasPermission(context)) {
            cb(true)
        } else {
            pending = cb
            launcher.launch(LOCATION_PERMISSIONS)
        }
    }
}
