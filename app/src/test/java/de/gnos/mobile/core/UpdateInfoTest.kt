package de.gnos.mobile.core

import de.gnos.mobile.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateInfoTest {

    private val validSha = "a".repeat(64)

    @Test
    fun validPropertiesParsesCorrectly() {
        val text = """
            # Kommentar
            versionCode=3
            versionName=1.1.0-rc1
            sha256=$validSha
            size=12345678
        """.trimIndent()

        val info = parseUpdateInfo(text)
        assertEquals(
            UpdateInfo(
                versionCode = 3,
                versionName = "1.1.0-rc1",
                sha256 = validSha,
                size = 12_345_678L,
            ),
            info,
        )
    }

    @Test
    fun validUpperAndMixedCaseSha256IsAccepted() {
        val mixedSha = "0123456789ABCDEFabcdef".repeat(2) + "0123456789ABCDEFabcd"
        val text = """
            versionCode=4
            versionName=1.2.0
            sha256=$mixedSha
            size=100000000
        """.trimIndent()

        val info = parseUpdateInfo(text)
        assertEquals(mixedSha, info?.sha256)
        assertEquals(100_000_000L, info?.size)
    }

    @Test
    fun missingFieldsReturnNull() {
        assertNull(parseUpdateInfo("versionName=1.1.0\nsha256=$validSha\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=3\nsha256=$validSha\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0\nsha256=$validSha"))
        assertNull(parseUpdateInfo(""))
    }

    @Test
    fun invalidVersionCodeReturnsNull() {
        assertNull(parseUpdateInfo("versionCode=0\nversionName=1.1.0\nsha256=$validSha\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=-1\nversionName=1.1.0\nsha256=$validSha\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=abc\nversionName=1.1.0\nsha256=$validSha\nsize=100"))
    }

    @Test
    fun maliciousOrInvalidVersionNameReturnsNull() {
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0/../../evil\nsha256=$validSha\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=..\\\\evil\nsha256=$validSha\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=\nsha256=$validSha\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=${"1".repeat(33)}\nsha256=$validSha\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0 beta\nsha256=$validSha\nsize=100"))
    }

    @Test
    fun invalidSha256ReturnsNull() {
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0\nsha256=${"a".repeat(63)}\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0\nsha256=${"a".repeat(65)}\nsize=100"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0\nsha256=${"g".repeat(64)}\nsize=100"))
    }

    @Test
    fun invalidSizeReturnsNull() {
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0\nsha256=$validSha\nsize=0"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0\nsha256=$validSha\nsize=-5"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0\nsha256=$validSha\nsize=100000001"))
        assertNull(parseUpdateInfo("versionCode=3\nversionName=1.1.0\nsha256=$validSha\nsize=big"))
    }

    @Test
    fun htmlInsteadOfPropertiesReturnsNull() {
        val html = """
            <!DOCTYPE html>
            <html>
            <head><title>404 Not Found</title></head>
            <body><h1>Not Found</h1></body>
            </html>
        """.trimIndent()
        assertNull(parseUpdateInfo(html))
    }

    @Test
    fun apkUrlUsesVersionedFilename() {
        val info = UpdateInfo(
            versionCode = 15,
            versionName = "1.1.11",
            sha256 = validSha,
            size = 9_800_000L,
        )
        assertEquals("gnos-mobile-1.1.11.apk", Updater.apkFileName(info))
        assertEquals(
            "https://github.com/DL4QB/gnos-mobile/releases/download/v1.1.11/gnos-mobile-1.1.11.apk",
            Updater.apkUrl(info),
        )
    }
}
