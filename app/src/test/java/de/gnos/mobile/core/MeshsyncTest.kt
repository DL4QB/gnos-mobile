package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.Meshsync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater

class MeshsyncTest {

    private fun encodeZlibBase64(json: String): String {
        val input = json.toByteArray(Charsets.UTF_8)
        val deflater = Deflater(9)
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    @Test
    fun getLineFormatsWithAndWithoutLatest() {
        assertEquals(
            "GNOS/1 MESHSYNC GET since=1700000000 groups=*,262",
            Meshsync.getLine(1_700_000_000L),
        )
        assertEquals(
            "GNOS/1 MESHSYNC GET since=1700000000 groups=262,26288 latest=1700001234.5",
            Meshsync.getLine(1_700_000_000L, groups = "262,26288", latestSec = 1_700_001_234.54),
        )
        assertEquals("GNOS/1 MESHSYNC OK 3", Meshsync.okLine(3))
    }

    @Test
    fun sessionDecodesPartsAndSortsEntries() {
        val now = 1_700_000_000.0
        val since = now - 3600.0
        val json = """[
            {"ts":${now - 100},"src":"dl2xyz-1","dst":"262","text":"Hallo MeshCom äöü","msgnum":"42"},
            {"ts":${now - 300},"src":"DL1ABC","dst":"*","text":"Zweiter Eintrag"}
        ]"""
        val b64 = encodeZlibBase64(json)
        val parts = b64.chunked(32)
        val session = Meshsync.Session(sinceSec = since) { now }

        parts.forEachIndexed { idx, p ->
            assertFalse(session.onLine("PART ${idx + 1} ${parts.size} $p"))
        }
        assertTrue(session.onLine("END ${parts.size} 2"))
        assertTrue(session.done)
        assertFalse(session.noop)
        assertNull(session.error)
        assertEquals(2, session.entries.size)
        assertEquals("DL1ABC", session.entries[0].src)
        assertEquals("*", session.entries[0].dst)
        assertNull(session.entries[0].msgnum)
        assertEquals("DL2XYZ-1", session.entries[1].src)
        assertEquals("262", session.entries[1].dst)
        assertEquals("Hallo MeshCom äöü", session.entries[1].text)
        assertEquals("42", session.entries[1].msgnum)
    }

    @Test
    fun sessionHandlesNoopAndEmptyPart() {
        val now = 1_700_000_000.0
        val noopSession = Meshsync.Session(now - 3600.0) { now }
        assertTrue(noopSession.onLine("NOOP 0"))
        assertTrue(noopSession.done)
        assertTrue(noopSession.noop)
        assertNull(noopSession.error)
        assertTrue(noopSession.entries.isEmpty())

        val emptyPartSession = Meshsync.Session(now - 3600.0) { now }
        assertFalse(emptyPartSession.onLine("PART 1 1"))
        assertTrue(emptyPartSession.onLine("END 1 0"))
        assertTrue(emptyPartSession.done)
        assertTrue(emptyPartSession.error?.startsWith("bad data") == true)
    }

    @Test
    fun sessionReportsIncompleteAndOversizedPartsAndErr() {
        val now = 1_700_000_000.0
        val incomplete = Meshsync.Session(now - 3600.0) { now }
        assertFalse(incomplete.onLine("PART 1 2 abc"))
        assertTrue(incomplete.onLine("END 2 1"))
        assertEquals("incomplete (1/2 parts)", incomplete.error)

        val tooLarge = Meshsync.Session(now - 3600.0) { now }
        val bigPart = "A".repeat(Meshsync.MAX_PART_CHARS + 1)
        assertTrue(tooLarge.onLine("PART 1 1 $bigPart"))
        assertEquals("part too large", tooLarge.error)

        val errSession = Meshsync.Session(now - 3600.0) { now }
        assertTrue(errSession.onLine("ERR meshcom disabled"))
        assertEquals("meshcom disabled", errSession.error)
    }

    @Test
    fun cleanRemoteFiltersInvalidBoundsAndLimitsToMaxItems() {
        val now = 1_700_000_000.0
        val since = now - 3 * 3600.0
        val many = (1..15).map { idx ->
            Meshsync.Entry(
                ts = now - (20 - idx) * 10.0,
                src = "DL${idx}ABC",
                dst = "262",
                text = "Nachricht $idx",
            )
        }
        val extraInvalid = listOf(
            Meshsync.Entry(ts = Double.NaN, src = "DL1AAA", dst = "*", text = "NaN"),
            Meshsync.Entry(ts = since - Meshsync.TOLERANCE - 1.0, src = "DL1AAA", dst = "*", text = "Zu alt"),
            Meshsync.Entry(ts = now + Meshsync.TOLERANCE + 1.0, src = "DL1AAA", dst = "*", text = "Zukunft"),
            Meshsync.Entry(ts = now - 5.0, src = "DL1AAA", dst = "bad/dst", text = "Ungueltiges Ziel"),
            Meshsync.Entry(ts = now - 5.0, src = "   ", dst = "*", text = "Leerer Sender"),
            Meshsync.Entry(ts = now - 5.0, src = "dl9zzz", dst = "262-1", text = "  ok\u0007text  ", msgnum = "   "),
        )

        val cleanedMany = Meshsync.cleanRemote(many, sinceSec = since, nowSec = now)
        assertEquals(Meshsync.MAX_ITEMS, cleanedMany.size)
        assertEquals("DL6ABC", cleanedMany.first().src)
        assertEquals("DL15ABC", cleanedMany.last().src)

        val cleanedInvalid = Meshsync.cleanRemote(extraInvalid, sinceSec = since, nowSec = now)
        assertEquals(1, cleanedInvalid.size)
        assertEquals("DL9ZZZ", cleanedInvalid[0].src)
        assertEquals("262-1", cleanedInvalid[0].dst)
        assertEquals("oktext", cleanedInvalid[0].text)
        assertNull(cleanedInvalid[0].msgnum)
    }

    @Test
    fun mergeMatchesMsgnumMeAndTolerancePairwise() {
        val base = 1_700_000_000.0
        val local = listOf(
            Meshsync.Entry(ts = base - 100.0, src = "ME", dst = "262", text = "Hallo   Welt", msgnum = "10"),
            Meshsync.Entry(ts = base - 200.0, src = "DL2BBB", dst = "*", text = "Doppelt"),
        )
        val remote = listOf(
            // Gleiche msgnum trotz leicht abweichendem Text/Zeit
            Meshsync.Entry(ts = base + 900.0, src = "DL1ABC", dst = "262", text = "Anders", msgnum = "10"),
            // ME -> ownCall, Leerraum normalisiert, innerhalb Toleranz
            Meshsync.Entry(ts = base + 100.0, src = "DL1ABC", dst = "262", text = "Hallo Welt"),
            // Erstes "Doppelt" verbraucht lokalen Eintrag, zweites bleibt uebrig
            Meshsync.Entry(ts = base - 150.0, src = "DL2BBB", dst = "*", text = "Doppelt"),
            Meshsync.Entry(ts = base - 140.0, src = "DL2BBB", dst = "*", text = "Doppelt"),
            // Ausserhalb Toleranz
            Meshsync.Entry(ts = base + 500.0, src = "DL2BBB", dst = "*", text = "Doppelt"),
        )

        val missing = Meshsync.merge(local, remote, ownCall = "DL1ABC", tolerance = 600.0)
        assertEquals(2, missing.size)
        assertEquals(base - 140.0, missing[0].ts, 0.001)
        assertEquals(base + 500.0, missing[1].ts, 0.001)
    }
}
