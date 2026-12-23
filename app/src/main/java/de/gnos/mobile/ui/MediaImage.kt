package de.gnos.mobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Ergebnis der lokalen Bildkompression fuer Media (max. 6 KB) samt optionaler
 * Vorschau (50 %, hoechstens ~4 KB), damit andere Stationen sie sofort zeigen.
 */
data class CompressedMediaImage(
    val bytes: ByteArray,
    val mime: String,
    val thumbBytes: ByteArray = ByteArray(0),
    val thumbMime: String = "",
)

/**
 * Komprimiert ein ausgewaehltes Bild auf hoechstens [maxBytes] Byte WebP
 * (wie die Weboberflaeche: max. 640x480, adaptive Verkleinerung, Qualitaet
 * per Binaersuche).  Die EXIF-Ausrichtung (Hochformat/Querformat) wird vor
 * dem Verkleinern angewendet, damit das Bild richtig herum ankommt.
 * Verwendet nur Android-Bordmittel, keine externen Codecs.
 */
fun compressImageForMedia(
    context: Context,
    uri: Uri,
    maxBytes: Int = 6144,
): Result<CompressedMediaImage> = runCatching {
    val resolver = context.contentResolver
    val orientation = readExifOrientation {
        resolver.openInputStream(uri)?.use { input -> ExifInterface(input) }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val headerInput = resolver.openInputStream(uri) ?: error("Bild nicht lesbar")
    headerInput.use { input -> BitmapFactory.decodeStream(input, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Bild nicht lesbar")

    var sample = 1
    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = resolver.openInputStream(uri)?.use { input ->
        BitmapFactory.decodeStream(input, null, opts)
    } ?: error("Bild nicht lesbar")
    val source = applyExifOrientation(decoded, orientation)
    if (source !== decoded) decoded.recycle()

    val maxSizes = listOf(640 to 480, 480 to 360, 320 to 240, 240 to 180, 160 to 120)
    try {
        for ((maxW, maxH) in maxSizes) {
            val scaled = scaleToFit(source, maxW, maxH)
            val encoded = encodeWebpFit(scaled, maxBytes)
            if (encoded != null) {
                val thumb = encodeThumbnail(scaled, encoded.size)
                if (scaled !== source) scaled.recycle()
                return@runCatching CompressedMediaImage(
                    bytes = encoded,
                    mime = "image/webp",
                    thumbBytes = thumb?.first ?: ByteArray(0),
                    thumbMime = if (thumb != null) "image/webp" else "",
                )
            }
            if (scaled !== source) scaled.recycle()
        }
        error("Bild kann nicht auf max. ${maxBytes / 1024} KB komprimiert werden")
    } finally {
        source.recycle()
    }
}

/**
 * Dekodiert Bilddaten und dreht bzw. spiegelt sie anhand der EXIF-Ausrichtung
 * (z.B. Handyfotos, die im Sensor-Querformat gespeichert sind).
 */
fun decodeOrientedBitmap(bytes: ByteArray): Bitmap? {
    val decoded = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        ?: return null
    val orientation = readExifOrientation {
        ByteArrayInputStream(bytes).use { input -> ExifInterface(input) }
    }
    val oriented = applyExifOrientation(decoded, orientation)
    if (oriented !== decoded) decoded.recycle()
    return oriented
}

/** Liest die EXIF-Ausrichtung; bei fehlenden Daten gilt ORIENTATION_NORMAL. */
private inline fun readExifOrientation(open: () -> ExifInterface?): Int =
    runCatching {
        open()?.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        ) ?: ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

/** Wendet die EXIF-Ausrichtung auf ein Bitmap an (gibt bei "normal" das Original zurueck). */
internal fun applyExifOrientation(source: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
            matrix.setRotate(180f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return source
    }
    return runCatching {
        Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }.getOrDefault(source)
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

/**
 * Erzeugt eine kleine Vorschau (halbe Groesse, mindestens 160x120) aus dem
 * bereits skalierten Bild. Obergrenze wie in der Weboberflaeche: hoechstens
 * 4096 Byte bzw. die Haelfte des Vollbilds, mindestens 1024 Byte.
 */
private fun encodeThumbnail(bitmap: Bitmap, fullBytes: Int): Pair<ByteArray, String>? {
    val maxThumb = minOf(4096, maxOf(1024, fullBytes / 2))
    val candidates = listOf(
        maxOf(1, bitmap.width / 2) to maxOf(1, bitmap.height / 2),
        160 to 120,
        120 to 90,
    )
    for ((w, h) in candidates) {
        val thumbBitmap = scaleToFit(bitmap, w, h)
        val encoded = encodeWebpFit(thumbBitmap, maxThumb)
        if (thumbBitmap !== bitmap) thumbBitmap.recycle()
        if (encoded != null) return encoded to "image/webp"
    }
    return null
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
