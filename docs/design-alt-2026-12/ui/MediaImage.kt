package de.gnos.mobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream

/** Ergebnis der lokalen Bildkompression fuer Media (max. 6 KB). */
data class CompressedMediaImage(val bytes: ByteArray, val mime: String)

/**
 * Komprimiert ein ausgewaehltes Bild auf hoechstens [maxBytes] Byte WebP
 * (wie die Weboberflaeche: max. 640x480, adaptive Verkleinerung, Qualitaet
 * per Binaersuche).  Verwendet nur Android-Bordmittel, keine externen Codecs.
 */
fun compressImageForMedia(
    context: Context,
    uri: Uri,
    maxBytes: Int = 6144,
): Result<CompressedMediaImage> = runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val headerInput = resolver.openInputStream(uri) ?: error("Bild nicht lesbar")
    headerInput.use { input -> BitmapFactory.decodeStream(input, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Bild nicht lesbar")

    var sample = 1
    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val source = resolver.openInputStream(uri)?.use { input ->
        BitmapFactory.decodeStream(input, null, opts)
    } ?: error("Bild nicht lesbar")

    val maxSizes = listOf(640 to 480, 480 to 360, 320 to 240, 240 to 180, 160 to 120)
    try {
        for ((maxW, maxH) in maxSizes) {
            val scaled = scaleToFit(source, maxW, maxH)
            val encoded = encodeWebpFit(scaled, maxBytes)
            if (scaled !== source) scaled.recycle()
            if (encoded != null) {
                return@runCatching CompressedMediaImage(encoded, "image/webp")
            }
        }
        error("Bild kann nicht auf max. ${maxBytes / 1024} KB komprimiert werden")
    } finally {
        source.recycle()
    }
}

private fun scaleToFit(source: Bitmap, maxW: Int, maxH: Int): Bitmap {
    val w = source.width
    val h = source.height
    val scale = minOf(1f, maxW.toFloat() / w, maxH.toFloat() / h)
    val cw = maxOf(1, (w * scale).toInt())
    val ch = maxOf(1, (h * scale).toInt())
    if (cw == w && ch == h) return source
    return Bitmap.createScaledBitmap(source, cw, ch, true)
}

private fun encodeWebpFit(bitmap: Bitmap, maxBytes: Int): ByteArray? {
    var lo = 0
    var hi = 100
    var best: ByteArray? = null
    while (lo <= hi) {
        val q = (lo + hi) / 2
        val out = ByteArrayOutputStream()
        val ok = compressWebp(bitmap, q, out)
        val bytes = out.toByteArray()
        if (ok && bytes.isNotEmpty() && bytes.size <= maxBytes) {
            best = bytes
            lo = q + 1
        } else {
            hi = q - 1
        }
    }
    return best
}

@Suppress("DEPRECATION")
private fun compressWebp(bitmap: Bitmap, quality: Int, out: ByteArrayOutputStream): Boolean {
    val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Bitmap.CompressFormat.WEBP_LOSSY
    } else {
        Bitmap.CompressFormat.WEBP
    }
    return bitmap.compress(format, quality, out)
}
