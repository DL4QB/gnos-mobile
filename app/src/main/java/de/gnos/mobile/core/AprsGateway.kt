package de.gnos.mobile.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Schnittstelle fuer Standort und APRS-IS, damit der Kern in Unit-Tests ohne
 * Android-Standortdienst und ohne Netzwerk laeuft.
 */
interface AprsGateway {
    suspend fun currentPosition(): AprsPosition?
    suspend fun upload(callsign: String, passcode: String, position: AprsPosition): AprsUploadResult
}

/** Standard fuer Tests: kein Standort, kein Upload. */
object NoAprsGateway : AprsGateway {
    override suspend fun currentPosition(): AprsPosition? = null
    override suspend fun upload(
        callsign: String,
        passcode: String,
        position: AprsPosition,
    ): AprsUploadResult = AprsUploadResult.Error("APRS nicht verfuegbar")
}

/** Android-Umsetzung: Standortdienst und APRS-IS ueber TCP. */
class AndroidAprsGateway(
    private val context: Context,
    private val version: String = AprsIsClient.VERSION,
) : AprsGateway {
    override suspend fun currentPosition(): AprsPosition? = AprsLocation.current(context)

    override suspend fun upload(
        callsign: String,
        passcode: String,
        position: AprsPosition,
    ): AprsUploadResult = withContext(Dispatchers.IO) {
        AprsIsClient.upload(callsign, passcode, position, version)
    }
}
