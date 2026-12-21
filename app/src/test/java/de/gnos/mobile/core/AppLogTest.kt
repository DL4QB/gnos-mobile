package de.gnos.mobile.core

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppLogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun writesReadableLinesAndErrors() {
        val dir = tempFolder.newFolder("log_basic")
        val file = File(dir, AppLog.FILE_NAME)
        AppLog.initFile(file)
        AppLog.info("Test", "Hallo Protokoll")
        AppLog.warn("Test", "Warnung", IllegalStateException("kaputt"))

        val text = AppLog.readText()
        assertTrue(text.contains("I/Test: Hallo Protokoll"))
        assertTrue(text.contains("W/Test: Warnung"))
        assertTrue(text.contains("IllegalStateException"))
        assertTrue(file.isFile && file.length() > 0)
    }

    @Test
    fun rotatesWhenLimitReached() {
        val dir = tempFolder.newFolder("log_rotate")
        val file = File(dir, AppLog.FILE_NAME)
        AppLog.initFile(file)
        val chunk = "x".repeat(2000)
        for (i in 0 until 200) {
            AppLog.info("Rot", "$i $chunk")
        }

        val backup = File(dir, AppLog.FILE_NAME + ".1")
        assertTrue(backup.isFile && backup.length() > 0)
        assertTrue(file.length() <= AppLog.MAX_BYTES)
        val text = AppLog.readText()
        assertTrue(text.contains("Rot: 199 "))
        assertTrue(text.contains("Rot: 198 "))
    }
}
