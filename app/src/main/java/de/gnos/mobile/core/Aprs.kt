package de.gnos.mobile.core

import java.util.Locale
import kotlin.math.abs

/**
 * Aktuelle Position fuer APRS. Wird vom Android-Standortdienst geliefert
 * oder in Tests direkt gesetzt.
 */
data class AprsPosition(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float? = null,
    val timeMs: Long = System.currentTimeMillis(),
)

/** Ergebnis eines Uploads an einen APRS-IS-Server. */
sealed interface AprsUploadResult {
    data class Ok(val server: String) : AprsUploadResult
    data class Error(val message: String) : AprsUploadResult
}

/**
 * Reine APRS-Formatierung (ohne Android-Abhaengigkeiten), damit sie in
 * Unit-Tests geprueft werden kann.
 */
object AprsFormat {
    /** aprs.fi-Zoom: zeigt mindestens etwa 10 km Umkreis um die Position. */
    const val APRS_FI_ZOOM = 11

    /** APRS-Passcode: 1 bis 5 Ziffern, 0..32767. */
    fun isValidPasscode(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty() || s.length > 5 || !s.all { it.isDigit() }) return false
        return s.toInt() in 0..32767
    }

    /** Anmeldezeile fuer APRS-IS (Port 14580). */
    fun loginLine(callsign: String, passcode: String, version: String): String {
        val call = callsign.trim().uppercase(Locale.US)
        return "user $call pass ${passcode.trim()} vers gnosmobile $version\n"
    }

    /** Unkomprimierte APRS-Positionsmeldung ohne Zeitstempel. */
    fun positionBody(position: AprsPosition, comment: String = "gnos mobile"): String {
        require(position.latitude in -90.0..90.0) { "Breitengrad ausserhalb -90..90" }
        require(position.longitude in -180.0..180.0) { "Laengengrad ausserhalb -180..180" }
        val latAbs = abs(position.latitude)
        val lonAbs = abs(position.longitude)
        // Hundertstel-Bogenminuten runden, damit 59.995 nicht als 60.00 erscheint.
        val latUnits = Math.round(latAbs * 6000.0)
        val lonUnits = Math.round(lonAbs * 6000.0)
        val latDeg = latUnits / 6000
        val latMin = (latUnits % 6000) / 100
        val latHundredths = (latUnits % 6000) % 100
        val lonDeg = lonUnits / 6000
        val lonMin = (lonUnits % 6000) / 100
        val lonHundredths = (lonUnits % 6000) % 100
        val lat = String.format(
            Locale.US,
            "%02d%02d.%02d%c",
            latDeg,
            latMin,
            latHundredths,
            if (position.latitude >= 0) 'N' else 'S',
        )
        val lon = String.format(
            Locale.US,
            "%03d%02d.%02d%c",
            lonDeg,
            lonMin,
            lonHundredths,
            if (position.longitude >= 0) 'E' else 'W',
        )
        val cleanComment = comment.replace("\r", " ").replace("\n", " ").trim()
        return if (cleanComment.isEmpty()) "!$lat/$lon>" else "!$lat/$lon>$cleanComment"
    }

    /** Vollstaendige TNC2-Zeile fuer APRS-IS. */
    fun packetLine(callsign: String, position: AprsPosition, comment: String = "gnos mobile"): String {
        val call = callsign.trim().uppercase(Locale.US)
        return "$call>APRS,TCPIP*:${positionBody(position, comment)}\n"
    }

    /**
     * aprs.fi-Link auf die aktuelle Position. Zoom 11 zeigt deutlich mehr als
     * 10 km Umkreis (nicht zu weit hineingezoomt).
     */
    fun aprsFiUrl(latitude: Double, longitude: Double, zoom: Int = APRS_FI_ZOOM): String {
        val z = zoom.coerceIn(1, APRS_FI_ZOOM)
        return String.format(Locale.US, "https://aprs.fi/#!lat=%.5f&lng=%.5f&z=%d", latitude, longitude, z)
    }

    /** aprs.fi-Link auf das eigene Rufzeichen (ohne Koordinaten im Link). */
    fun aprsFiCallUrl(callsign: String, zoom: Int = APRS_FI_ZOOM): String {
        val z = zoom.coerceIn(1, APRS_FI_ZOOM)
        val call = callsign.trim().uppercase(Locale.US)
        return "https://aprs.fi/#!call=a%2F$call&z=$z"
    }
}
