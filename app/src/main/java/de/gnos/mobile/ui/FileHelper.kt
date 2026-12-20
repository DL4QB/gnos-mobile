package de.gnos.mobile.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import de.gnos.mobile.core.Store
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.ceil

sealed interface PickedFileResult {
    data class Ok(val name: String, val data: ByteArray) : PickedFileResult
    data class Error(val reason: String) : PickedFileResult
}

/** Liest eine ueber ACTION_OPEN_DOCUMENT gewaehlte Datei mit Groessenpruefung. */
fun readPickedDocument(context: Context, uri: Uri, maxBytes: Int): PickedFileResult {
    val resolver = context.contentResolver
    var displayName = "datei.bin"
    var reportedSize = -1L
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    reportedSize = cursor.getLong(sizeIdx)
                }
            }
        }
    if (reportedSize > maxBytes) {
        return PickedFileResult.Error(
            "Datei zu gross (${formatBytes(reportedSize.toInt().coerceAtLeast(0))}, max. ${formatBytes(maxBytes)})",
        )
    }
    return try {
        resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    return PickedFileResult.Error(
                        "Datei zu gross (> ${formatBytes(maxBytes)})",
                    )
                }
                out.write(buf, 0, n)
            }
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) {
                PickedFileResult.Error("Datei ist leer")
            } else {
                PickedFileResult.Ok(displayName, bytes)
            }
        } ?: PickedFileResult.Error("Datei konnte nicht geoeffnet werden")
    } catch (e: Exception) {
        PickedFileResult.Error(e.message ?: "Lesefehler")
    }
}

/** Schreibt Bytes in eine ueber ACTION_CREATE_DOCUMENT gewaehlte Ziel-URI. */
fun saveBytesToUri(context: Context, uri: Uri, data: ByteArray): Boolean {
    return try {
        context.contentResolver.openOutputStream(uri)?.use { out ->
            out.write(data)
            out.flush()
            true
        } ?: false
    } catch (_: Exception) {
        false
    }
}

/** Teilt eine Datei ueber FileProvider (nur shared_files/ freigegeben). */
fun shareBytes(
    context: Context,
    displayName: String,
    storedName: String? = null,
    data: ByteArray? = null,
): Boolean {
    val dir = File(context.filesDir, Store.SHARED_FILES_DIR)
    if (!dir.exists()) dir.mkdirs()
    val file = if (!storedName.isNullOrBlank() && '/' !in storedName && '\\' !in storedName && ".." !in storedName) {
        File(dir, storedName)
    } else {
        if (data == null) return false
        val target = File(dir, "share_${UUID.randomUUID()}.bin")
        target.writeBytes(data)
        target
    }
    if (!file.isFile) return false
    // Unter dem richtigen Namen teilen, nicht unter dem internen Ablagenamen
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file, displayName)
    val extension = displayName.substringAfterLast('.', "").lowercase()
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, displayName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, displayName))
    return true
}

fun formatBytes(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    else -> String.format(java.util.Locale.GERMANY, "%.1f kB", bytes / 1024.0)
}

/** Geschaetzte Uebertragungsdauer ueber Funk (2400 Bd, ca. 100 Byte/s). */
fun estimateRadioDuration(bytes: Int): String {
    val totalSec = ceil(bytes.coerceAtLeast(1) / 100.0).toInt().coerceAtLeast(1)
    val min = totalSec / 60
    val sec = totalSec % 60
    return when {
        min == 0 -> "ca. $sec Sek."
        sec == 0 -> "ca. $min Min."
        else -> "ca. $min Min. $sec Sek."
    }
}
