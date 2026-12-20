package de.gnos.mobile.core

import java.io.StringReader
import java.util.Properties

/**
 * Metadaten einer verfuegbaren App-Aktualisierung aus update.properties.
 */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val sha256: String,
    val size: Long,
)

private val VERSION_NAME_REGEX = Regex("^[0-9A-Za-z.-]{1,32}$")
private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
private const val MAX_APK_SIZE_BYTES = 100_000_000L

/**
 * Parst update.properties (Format java.util.Properties) und prueft alle Felder streng.
 * Gibt bei fehlenden oder ungueltigen Werten null zurueck.
 */
fun parseUpdateInfo(text: String): UpdateInfo? {
    if (text.isBlank()) return null
    val props = Properties()
    try {
        props.load(StringReader(text))
    } catch (_: IllegalArgumentException) {
        return null
    }

    val versionCode = props.getProperty("versionCode")?.trim()?.toIntOrNull() ?: return null
    if (versionCode <= 0) return null

    val versionName = props.getProperty("versionName")?.trim() ?: return null
    if (!VERSION_NAME_REGEX.matches(versionName)) return null

    val sha256 = props.getProperty("sha256")?.trim() ?: return null
    if (!SHA256_REGEX.matches(sha256)) return null

    val size = props.getProperty("size")?.trim()?.toLongOrNull() ?: return null
    if (size !in 1L..MAX_APK_SIZE_BYTES) return null

    return UpdateInfo(
        versionCode = versionCode,
        versionName = versionName,
        sha256 = sha256,
        size = size,
    )
}
