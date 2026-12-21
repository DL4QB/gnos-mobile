package de.gnos.mobile.radio

/**
 * Reine Auswahl des CI-V-Anschlusses, losgeloest von Android-USB-Typen, damit
 * sie direkt in der JVM (Unit-Test) testbar ist. Seriennummern muessen vorher
 * aufgeloest sein (lesbar erst mit USB-Berechtigung).
 */

/** Ein gefundener USB-Seriell-Kandidat. */
data class CivCandidate(
    val vendorId: Int,
    val productId: Int,
    val serialNumber: String?,
    val deviceName: String,
)

/** Gewaehlter Anschluss: Kandidat plus Port-Index innerhalb des Geraets. */
data class CivSelection(val candidate: CivCandidate, val portIndex: Int)

/** Passt der Kandidat zum CI-V-Geraet (Hersteller/Produkt)? */
fun CivDevice.matches(candidate: CivCandidate): Boolean = when (this) {
    CivDevice.IC7100, CivDevice.IC7300, CivDevice.IC9700 ->
        candidate.vendorId == UsbPermissionHelper.CP210X_VENDOR_ID

    CivDevice.IC705 ->
        candidate.vendorId == UsbPermissionHelper.ICOM_VENDOR_ID &&
            candidate.productId == UsbPermissionHelper.ICOM_705_PRODUCT_ID
}

/**
 * Waehlt den CI-V-Anschluss passend zum Geraet. Kandidaten werden auf das
 * Geraet gefiltert und nach Geraetepfad sortiert (stabile Reihenfolge).
 *
 * - IC-7100: zwei CP210x, CI-V auf dem Anschluss "A" (nicht "B").
 * - IC-7300: ein CP210x.
 * - IC-705: CDC-ACM mit zwei Ports, CI-V auf dem ersten ("A", Port 0).
 * - IC-9700: zwei CP210x, CI-V auf dem Anschluss "A" (CAT), PTT ueber DTR (B).
 */
fun selectCivPort(device: CivDevice, candidates: List<CivCandidate>): CivSelection? {
    val relevant = candidates.filter { device.matches(it) }.sortedBy { it.deviceName }
    val chosen = when (device) {
        CivDevice.IC7100, CivDevice.IC9700 -> relevant.firstOrNull { !CivPtt.isSecondPort(it.serialNumber) }
        CivDevice.IC7300 -> relevant.firstOrNull()
        CivDevice.IC705 -> relevant.firstOrNull()
    } ?: return null
    return CivSelection(candidate = chosen, portIndex = 0)
}
