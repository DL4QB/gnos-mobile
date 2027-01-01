package de.gnos.mobile.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.Base64

class StoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundtripSettingsWithSpecialCharacters() {
        val dir = tempFolder.newFolder("settings")
        val store = Store(dir)
        val expected = AppSettings(
            callsign = "DL1ABC-7",
            forwarder = "DL4QB-2",
            forwarderPath = "DB0AAA,DB0BBB-1",
            interfaceType = InterfaceType.IC7100,
            txAllowed = true,
            notifyBroadcasts = true,
            notifySounds = false,
            beaconEnabled = false,
            rxLevelPercent = 145,
            txLevelPercent = 73,
            txDelayMs = 450,
            civBaud = 9600,
            civAddress = 0x88,
            hamnetHost = "host\tmit\\umbruch\nund-äöüß",
            hamnetPort = 8099,
            hamnetKey = "geheim\\Schlüssel\n\tÄÖÜ",
            aprsPasscode = "16885",
            aprsAutoSend = true,
        )

        store.saveSettings(expected)
        val actual = store.loadSettings()

        assertEquals(expected, actual)
    }

    @Test
    fun roundtripMailsWithUmlautsNewlinesAndTabs() {
        val dir = tempFolder.newFolder("mails")
        val store = Store(dir)
        val expected = listOf(
            MailItem(
                id = "id-1",
                from = "DL1ABC",
                to = "DL4QB-2",
                subject = "Grüße\tmit\\Umlauten äöüßÄÖÜ",
                body = "Erste Zeile\nZweite Zeile\tmit Tab\r\nDritte mit \\ Backslash",
                timeMs = 1_700_000_000_000L,
                state = MailState.RECEIVED,
                read = false,
            ),
            MailItem(
                id = "id-2",
                from = "DL2XYZ-1",
                to = "DL1ABC",
                subject = "Test 2",
                body = "Kurz",
                timeMs = 1_700_000_123_456L,
                state = MailState.SENT,
                read = true,
            ),
        )

        store.saveMails(expected)
        val actual = store.loadMails()

        assertEquals(expected, actual)
    }

    @Test
    fun roundtripChatsAndLimitTo500() {
        val dir = tempFolder.newFolder("chats")
        val store = Store(dir)
        val messages = (1..550).map { idx ->
            ChatMessage(
                peer = "DL2XYZ",
                outgoing = idx % 2 == 0,
                text = "Nachricht $idx: äöüß\nZeile 2\tTab\\",
                timeMs = 1_000_000L + idx,
            )
        }

        store.saveChats(messages)
        val actual = store.loadChats()

        assertEquals(500, actual.size)
        assertEquals(messages.takeLast(500), actual)
    }

    @Test
    fun roundtripChatFilesAndSharedStorage() {
        val dir = tempFolder.newFolder("chatfiles")
        val store = Store(dir)
        val payload = byteArrayOf(10, 20, 30, 40)
        val storedName = store.saveSharedFile(payload)
        assertTrue(payload.contentEquals(store.readSharedFile(storedName)))
        assertEquals(null, store.readSharedFile("../escape.bin"))

        val messages = listOf(
            ChatMessage(
                peer = "DL2XYZ",
                outgoing = false,
                text = "Datei: test.bin",
                timeMs = 1_000L,
                file = ChatFileInfo(
                    transferId = "abcd1234",
                    name = "test.bin",
                    size = 4,
                    transferred = 4,
                    total = 4,
                    state = FileTransferState.DONE,
                    detail = "Empfangen",
                    storedName = storedName,
                ),
            ),
            ChatMessage(
                peer = "DL2XYZ",
                outgoing = true,
                text = "Datei: laufend.bin",
                timeMs = 2_000L,
                file = ChatFileInfo(
                    transferId = "1234abcd",
                    name = "laufend.bin",
                    size = 100,
                    transferred = 50,
                    total = 100,
                    state = FileTransferState.TRANSFERRING,
                    detail = "Sende …",
                ),
            ),
        )
        store.saveChats(messages)
        val loaded = store.loadChats()
        assertEquals(2, loaded.size)
        assertEquals(messages[0], loaded[0])
        assertEquals(FileTransferState.FAILED, loaded[1].file?.state)
        assertEquals("Abgebrochen", loaded[1].file?.detail)
    }

    @Test
    fun roundtripBroadcastsAndLimitTo500() {
        val dir = tempFolder.newFolder("broadcasts")
        val store = Store(dir)
        val broadcasts = (1..520).map { idx ->
            BroadcastMessage(
                from = "DL1ABC",
                outgoing = idx % 3 == 0,
                text = "Rundruf $idx\tmit\nUmlauten äöüß",
                timeMs = 2_000_000L + idx,
            )
        }

        store.saveBroadcasts(broadcasts)
        val actual = store.loadBroadcasts()

        assertEquals(500, actual.size)
        assertEquals(broadcasts.takeLast(500), actual)
    }

    @Test
    fun corruptFilesDoNotCrash() {
        val dir = tempFolder.newFolder("corrupt")
        File(dir, "settings.dat").writeBytes(byteArrayOf(0xFF.toByte(), 0x00, 0xFE.toByte(), 0x0A))
        File(dir, "mails.dat").writeText("kaputt\tzuwenig\n1\t2\t3\t4\t5\tnotlong\tBADSTATE\ttrue\n")
        File(dir, "chats.dat").writeText("nur_ein_feld\nDL1ABC\tnotbool\ttext\t123\n")
        File(dir, "broadcasts.dat").writeText("kaputte\\sequenz\\\n\n\t\t\t\n")
        File(dir, "mheard.dat").writeText("zu_wenig\tUKW\nDL1ABC\tBOGUS\t100\t\t\t1\n")

        val store = Store(dir)

        val settings = store.loadSettings()
        assertEquals(AppSettings(), settings)
        assertTrue(store.loadMails().isEmpty())
        assertTrue(store.loadChats().isEmpty())
        assertTrue(store.loadBroadcasts().isEmpty())
        assertTrue(store.loadMHeard().isEmpty())
    }

    @Test
    fun missingFilesReturnDefaults() {
        val dir = tempFolder.newFolder("empty")
        val store = Store(dir)

        assertEquals(AppSettings(), store.loadSettings())
        assertTrue(store.loadMails().isEmpty())
        assertTrue(store.loadChats().isEmpty())
        assertTrue(store.loadBroadcasts().isEmpty())
        assertTrue(store.loadMHeard().isEmpty())
    }

    @Test
    fun roundtripMHeardLimit200AndOrder() {
        val dir = tempFolder.newFolder("mheard")
        val store = Store(dir)
        val entries = (1..220).map { idx ->
            MHeardEntry(
                call = "DL${idx}AA-${idx % 16}",
                medium = if (idx % 2 == 0) MHeardMedium.UKW else MHeardMedium.HAMNET,
                timeMs = 1_000_000L + idx,
                path = if (idx % 3 == 0) "DB0AAA,DB0BBB-1" else "",
                beaconText = "Bake $idx\tmit\\Sonderzeichen\näöüß",
                count = idx,
            )
        }

        store.saveMHeard(entries)
        val actual = store.loadMHeard()

        assertEquals(200, actual.size)
        // Neueste zuerst
        assertEquals(entries.sortedByDescending { it.timeMs }.take(200), actual)
    }

    @Test
    fun transfersPersistAcrossStoreInstances() {
        // Teilstaende abgebrochener Mail-Uebertragungen ueberleben einen
        // "Neustart" (neue Store-Instanz auf derselben Datei).
        val dir = tempFolder.newFolder("transfers")
        val scope = "smtp:DL4QB-2:DL4QB-2:DL1ABC-7"
        val data = "Mail-Inhalt für Fortsetzung äöüß".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString("") { "%02x".format(it) }
        val block = Base64.getEncoder().encodeToString(data)

        val store1 = Store(dir)
        assertEquals(0, store1.transfers.begin(scope, digest, data.size, "plain", 65536))
        assertEquals(data.size, store1.transfers.append(scope, digest, 0, block))

        val store2 = Store(dir)
        assertEquals(data.size, store2.transfers.begin(scope, digest, data.size, "plain", 65536))
        assertArrayEquals(data, store2.transfers.finish(scope, digest, 65536))
    }

    @Test
    fun legacyMailsAndMHeardFilesRemainReadableAndNewFieldsPersist() {
        val dir = tempFolder.newFolder("legacy_compat")
        java.io.File(dir, "mails.dat").writeText(
            "id-legacy\tDL1ABC\tDL4QB-2\tBetreff\tText\t1700000000000\tSENT\ttrue\n",
            Charsets.UTF_8,
        )
        java.io.File(dir, "mheard.dat").writeText(
            "DL2XYZ-1\tUKW\t1700000000000\t\tBake\t3\n",
            Charsets.UTF_8,
        )

        val store = Store(dir)
        val loadedMails = store.loadMails()
        assertEquals(1, loadedMails.size)
        assertEquals("", loadedMails[0].forwardedVia)

        val loadedMHeard = store.loadMHeard()
        assertEquals(1, loadedMHeard.size)
        assertEquals(false, loadedMHeard[0].isGnos)

        val updatedMail = loadedMails[0].copy(forwardedVia = "DL3XYZ-2")
        val updatedMHeard = loadedMHeard[0].copy(isGnos = true)
        store.saveMails(listOf(updatedMail))
        store.saveMHeard(listOf(updatedMHeard))

        assertEquals(listOf(updatedMail), store.loadMails())
        assertEquals(listOf(updatedMHeard), store.loadMHeard())
    }

    @Test
    fun broadcastsSyncedFieldAndLegacyFilePersist() {
        val dir = tempFolder.newFolder("broadcasts_sync")
        // Altformat ohne synced-Spalte bleibt lesbar
        File(dir, "broadcasts.dat").writeText(
            "DL2XYZ\ttrue\tHallo\t1700000000000\n",
            Charsets.UTF_8,
        )
        val store = Store(dir)
        val loaded = store.loadBroadcasts()
        assertEquals(1, loaded.size)
        assertEquals(false, loaded[0].synced)
        assertEquals("Hallo", loaded[0].text)

        val messages = listOf(
            BroadcastMessage("DL2XYZ", false, "Alt", 1_000L, synced = true),
            BroadcastMessage("DL3AAA", true, "[PRIO] Neu", 2_000L, synced = false),
        )
        store.saveBroadcasts(messages)
        assertEquals(messages, Store(dir).loadBroadcasts())
    }

    @Test
    fun roundtripConversLinesWithKindsAndEscaping() {
        val dir = tempFolder.newFolder("convers")
        val store = Store(dir)
        val lines = (1..520).map { idx ->
            ConversLine(
                channel = if (idx % 2 == 0) "#gnos" else "#test",
                nick = "DL1ABC-${idx % 16}",
                text = "Zeile $idx\tmit\\Sonderzeichen\näöüß",
                kind = ConversLineKind.entries[idx % ConversLineKind.entries.size],
                outgoing = idx % 3 == 0,
                timeMs = 1_000_000L + idx,
            )
        }
        store.saveConversLines(lines)
        val actual = store.loadConversLines()
        assertEquals(500, actual.size)
        assertEquals(lines.takeLast(500), actual)

        val fresh = Store(tempFolder.newFolder("convers_empty"))
        assertTrue(fresh.loadConversLines().isEmpty())
    }

    @Test
    fun legacySettingsWithoutUpdateCheckDefaultsToTrue() {
        val dir = tempFolder.newFolder("legacy_settings")
        File(dir, "settings.dat").writeText(
            "callsign=DL1ABC\ninterfaceType=HAMNET\n",
            Charsets.UTF_8,
        )

        val store = Store(dir)
        val loaded = store.loadSettings()
        assertTrue(loaded.updateCheck)
        assertEquals(100, loaded.rxLevelPercent)

        store.saveSettings(loaded.copy(updateCheck = false, rxLevelPercent = 165))
        val saved = store.loadSettings()
        assertEquals(false, saved.updateCheck)
        assertEquals(165, saved.rxLevelPercent)

        File(dir, "settings.dat").writeText(
            "callsign=DL1ABC\nrxLevelPercent=999\n",
            Charsets.UTF_8,
        )
        assertEquals(200, store.loadSettings().rxLevelPercent)
    }

    @Test
    fun mediaListPersistsWithoutDatabaseAndMigratesOldSingleImage() {
        val dir = tempFolder.newFolder("media")
        val store = Store(dir)
        val entries = listOf(
            MediaImage(
                MediaItemInfo("0123456789abcdef0123456789abcdef", "DL3BBB", 1_700_000_000_000L,
                    "Erstes äöü\tmit Tab", "image/webp", 5, false),
                byteArrayOf(1, 2, 3, 4, 5),
            ),
            MediaImage(
                MediaItemInfo("abcdef0123456789abcdef0123456789", "DL1ABC", 1_700_000_100_000L,
                    "Zweites", "image/webp", 3, true),
                byteArrayOf(9, 8, 7),
            ),
        )
        store.saveMedia(entries)
        val loaded = Store(dir).loadMedia()
        assertEquals(2, loaded.size)
        assertEquals(entries[0].info, loaded[0].info)
        assertArrayEquals(entries[0].data, loaded[0].data)
        assertEquals(entries[1].info, loaded[1].info)
        assertArrayEquals(entries[1].data, loaded[1].data)

        // Altformat (media_last.dat/.bin) wird beim ersten Laden uebernommen
        val oldDir = tempFolder.newFolder("media_old")
        File(oldDir, "media_last.bin").writeBytes(byteArrayOf(4, 5, 6))
        File(oldDir, "media_last.dat").writeText(
            "fedcba9876543210fedcba9876543210\tDL2XYZ\t1700000000000\tAlt\timage/webp\t3\tfalse\n",
            Charsets.UTF_8,
        )
        val old = Store(oldDir).loadMedia()
        assertEquals(1, old.size)
        assertEquals("DL2XYZ", old[0].info.sender)
        assertArrayEquals(byteArrayOf(4, 5, 6), old[0].data)
    }

    @Test
    fun mediaTombstonesPersistWithoutDatabase() {
        val dir = tempFolder.newFolder("media_tomb")
        val store = Store(dir)
        val nowSec = System.currentTimeMillis() / 1000L
        val entries = listOf(
            MediaTombstone("0123456789abcdef0123456789abcdef", nowSec - 10, "DL1ABC-7"),
        )
        store.saveMediaTombstones(entries)
        assertEquals(entries, Store(dir).loadMediaTombstones())
        assertTrue(File(dir, "media/deleted.dat").isFile)

        // Abgelaufene Loeschungen (aelter als 7 Tage) werden nicht mehr geladen
        store.saveMediaTombstones(
            listOf(MediaTombstone("abcdef0123456789abcdef0123456789", nowSec - 8L * 86400L, "DL1ABC-7")),
        )
        assertTrue(Store(dir).loadMediaTombstones().isEmpty())

        store.saveMediaTombstones(emptyList())
        assertTrue(!File(dir, "media/deleted.dat").exists())
    }

    @Test
    fun legacySettingsEinUndBenachrichtigungenStandardAn() {
        val dir = tempFolder.newFolder("legacy_defaults")
        File(dir, "settings.dat").writeText("callsign=DL1ABC\ninterfaceType=HAMNET\n", Charsets.UTF_8)
        val loaded = Store(dir).loadSettings()
        assertTrue(loaded.txAllowed)
        assertTrue(loaded.notifyBroadcasts)
        assertTrue(loaded.notifySounds)
    }

    @Test
    fun roundtripMeshComWithSpecialCharactersAndLimit() {
        val dir = tempFolder.newFolder("meshcom")
        val store = Store(dir)
        val entries = (1..520).map { idx ->
            MeshComEntry(
                tsMs = 1_700_000_000_000L + idx * 1000L,
                src = "DL${idx}ABC",
                dst = if (idx % 2 == 0) "262" else "*",
                text = "Mesh $idx: äöüß\tTab\nZeile\\Ende",
                msgnum = if (idx % 3 == 0) "m-$idx" else "",
                synced = idx % 2 == 0,
            )
        }
        store.saveMeshCom(entries)
        // Ungueltige Zeile anhaengen; darf beim Laden nicht stoeren
        File(dir, "meshcom_live.dat").appendText("kaputt\t123\n", Charsets.UTF_8)

        val loaded = Store(dir).loadMeshCom()
        assertEquals(Store.MAX_HISTORY, loaded.size)
        assertEquals(entries.takeLast(Store.MAX_HISTORY), loaded)
    }
}
