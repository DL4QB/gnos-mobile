package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.FileResumeStore
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Schlanke Datei-Ablage fuer Einstellungen, Mails, Chatnachrichten und Rundrufe.
 * Reine Kotlin/JDK-Umsetzung ohne org.json, damit direkt auf der JVM testbar.
 */
class Store(private val dir: File) {

    private val settingsFile = File(dir, "settings.dat")
    private val mailsFile = File(dir, "mails.dat")
    private val chatsFile = File(dir, "chats.dat")
    private val broadcastsFile = File(dir, "broadcasts.dat")
    private val meshComFile = File(dir, "meshcom_live.dat")
    private val bcRevokedFile = File(dir, "bc_revoked.dat")
    private val conversFile = File(dir, "convers.dat")
    private val mediaDir = File(dir, "media")
    private val mediaMetaFile = File(dir, "media_last.dat")
    private val mediaDataFile = File(dir, "media_last.bin")
    private val mheardFile = File(dir, "mheard.dat")
    private val sharedFilesDir = File(dir, SHARED_FILES_DIR)

    /** Teilstaende abgebrochener Mail-Uebertragungen (Fortsetzung ueber Neustart). */
    val transfers: FileResumeStore = FileResumeStore(File(dir, "transfers.dat"))

    fun loadSettings(): AppSettings {
        val lines = readLinesSafe(settingsFile) ?: return AppSettings()
        val defaults = AppSettings()
        val map = mutableMapOf<String, String>()
        for (line in lines) {
            val idx = line.indexOf('=')
            if (idx <= 0) continue
            val key = line.substring(0, idx)
            val value = unescape(line.substring(idx + 1))
            map[key] = value
        }
        val iface = map["interfaceType"]?.let { name ->
            InterfaceType.entries.firstOrNull { it.name == name }
        } ?: defaults.interfaceType
        return AppSettings(
            callsign = map["callsign"] ?: defaults.callsign,
            forwarder = map["forwarder"] ?: defaults.forwarder,
            forwarderPath = map["forwarderPath"] ?: defaults.forwarderPath,
            interfaceType = iface,
            txAllowed = map["txAllowed"]?.toBooleanStrictOrNull() ?: defaults.txAllowed,
            notifyBroadcasts = map["notifyBroadcasts"]?.toBooleanStrictOrNull() ?: defaults.notifyBroadcasts,
            notifySounds = map["notifySounds"]?.toBooleanStrictOrNull() ?: defaults.notifySounds,
            beaconEnabled = map["beaconEnabled"]?.toBooleanStrictOrNull() ?: defaults.beaconEnabled,
            updateCheck = map["updateCheck"]?.toBooleanStrictOrNull() ?: defaults.updateCheck,
            chatRelay = map["chatRelay"]?.toBooleanStrictOrNull() ?: defaults.chatRelay,
            rxLevelPercent = (map["rxLevelPercent"]?.toIntOrNull() ?: defaults.rxLevelPercent).coerceIn(1, 200),
            txLevelPercent = (map["txLevelPercent"]?.toIntOrNull() ?: defaults.txLevelPercent).coerceIn(1, 100),
            txDelayMs = (map["txDelayMs"]?.toIntOrNull() ?: defaults.txDelayMs).coerceAtLeast(0),
            civBaud = (map["civBaud"]?.toIntOrNull() ?: defaults.civBaud).coerceAtLeast(300),
            civAddress = (map["civAddress"]?.toIntOrNull() ?: defaults.civAddress).coerceIn(0, 255),
            hamnetHost = map["hamnetHost"] ?: defaults.hamnetHost,
            hamnetPort = (map["hamnetPort"]?.toIntOrNull() ?: defaults.hamnetPort).coerceIn(1, 65535),
            hamnetKey = map["hamnetKey"] ?: defaults.hamnetKey,
            aprsPasscode = map["aprsPasscode"] ?: defaults.aprsPasscode,
            aprsAutoSend = map["aprsAutoSend"]?.toBooleanStrictOrNull() ?: defaults.aprsAutoSend,
        )
    }

    fun saveSettings(settings: AppSettings) {
        val content = buildString {
            appendLine("callsign=${escape(settings.callsign)}")
            appendLine("forwarder=${escape(settings.forwarder)}")
            appendLine("forwarderPath=${escape(settings.forwarderPath)}")
            appendLine("interfaceType=${escape(settings.interfaceType.name)}")
            appendLine("txAllowed=${settings.txAllowed}")
            appendLine("notifyBroadcasts=${settings.notifyBroadcasts}")
            appendLine("notifySounds=${settings.notifySounds}")
            appendLine("beaconEnabled=${settings.beaconEnabled}")
            appendLine("updateCheck=${settings.updateCheck}")
            appendLine("chatRelay=${settings.chatRelay}")
            appendLine("rxLevelPercent=${settings.rxLevelPercent}")
            appendLine("txLevelPercent=${settings.txLevelPercent}")
            appendLine("txDelayMs=${settings.txDelayMs}")
            appendLine("civBaud=${settings.civBaud}")
            appendLine("civAddress=${settings.civAddress}")
            appendLine("hamnetHost=${escape(settings.hamnetHost)}")
            appendLine("hamnetPort=${settings.hamnetPort}")
            appendLine("hamnetKey=${escape(settings.hamnetKey)}")
            appendLine("aprsPasscode=${escape(settings.aprsPasscode)}")
            appendLine("aprsAutoSend=${settings.aprsAutoSend}")
        }
        writeAtomic(settingsFile, content)
    }

    fun loadMails(): List<MailItem> {
        val lines = readLinesSafe(mailsFile) ?: return emptyList()
        val result = ArrayList<MailItem>(lines.size)
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size != 8 && parts.size != 9) continue
            val timeMs = parts[5].toLongOrNull() ?: continue
            val state = MailState.entries.firstOrNull { it.name == parts[6] } ?: continue
            val read = parts[7].toBooleanStrictOrNull() ?: continue
            val forwardedVia = if (parts.size == 9) unescape(parts[8]) else ""
            result.add(
                MailItem(
                    id = unescape(parts[0]),
                    from = unescape(parts[1]),
                    to = unescape(parts[2]),
                    subject = unescape(parts[3]),
                    body = unescape(parts[4]),
                    timeMs = timeMs,
                    state = state,
                    read = read,
                    forwardedVia = forwardedVia,
                )
            )
        }
        return result
    }

    fun saveMails(mails: List<MailItem>) {
        val content = buildString {
            for (m in mails) {
                append(escape(m.id)).append('\t')
                append(escape(m.from)).append('\t')
                append(escape(m.to)).append('\t')
                append(escape(m.subject)).append('\t')
                append(escape(m.body)).append('\t')
                append(m.timeMs).append('\t')
                append(m.state.name).append('\t')
                append(m.read).append('\t')
                append(escape(m.forwardedVia)).append('\n')
            }
        }
        writeAtomic(mailsFile, content)
    }

    fun loadChats(): List<ChatMessage> {
        val lines = readLinesSafe(chatsFile) ?: return emptyList()
        val result = ArrayList<ChatMessage>(lines.size)
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size != 4 && parts.size != 12) continue
            val outgoing = parts[1].toBooleanStrictOrNull() ?: continue
            val timeMs = parts[3].toLongOrNull() ?: continue
            val file = if (parts.size == 12) {
                val size = parts[6].toIntOrNull() ?: continue
                val transferred = parts[7].toIntOrNull() ?: continue
                val total = parts[8].toIntOrNull() ?: continue
                val rawState = FileTransferState.entries.firstOrNull { it.name == parts[9] } ?: continue
                val state = if (rawState == FileTransferState.TRANSFERRING) FileTransferState.FAILED else rawState
                val detail = if (rawState == FileTransferState.TRANSFERRING) "Abgebrochen" else unescape(parts[10])
                ChatFileInfo(
                    transferId = unescape(parts[4]),
                    name = unescape(parts[5]),
                    size = size,
                    transferred = transferred,
                    total = total,
                    state = state,
                    detail = detail,
                    storedName = unescape(parts[11]),
                )
            } else {
                null
            }
            result.add(
                ChatMessage(
                    peer = unescape(parts[0]),
                    outgoing = outgoing,
                    text = unescape(parts[2]),
                    timeMs = timeMs,
                    file = file,
                )
            )
        }
        return result.takeLast(MAX_HISTORY)
    }

    fun saveChats(messages: List<ChatMessage>) {
        val bounded = messages.takeLast(MAX_HISTORY)
        val content = buildString {
            for (m in bounded) {
                append(escape(m.peer)).append('\t')
                append(m.outgoing).append('\t')
                append(escape(m.text)).append('\t')
                append(m.timeMs)
                val f = m.file
                if (f != null) {
                    append('\t').append(escape(f.transferId))
                    append('\t').append(escape(f.name))
                    append('\t').append(f.size)
                    append('\t').append(f.transferred)
                    append('\t').append(f.total)
                    append('\t').append(f.state.name)
                    append('\t').append(escape(f.detail))
                    append('\t').append(escape(f.storedName))
                }
                append('\n')
            }
        }
        writeAtomic(chatsFile, content)
    }

    /** Empfaengt Dateidaten unter einem internen Zufallsnamen (nie Gegenstellen-Dateiname). */
    fun saveSharedFile(data: ByteArray): String {
        if (!sharedFilesDir.exists()) {
            sharedFilesDir.mkdirs()
        }
        val storedName = "chat_${UUID.randomUUID()}.bin"
        val target = File(sharedFilesDir, storedName)
        target.writeBytes(data)
        return storedName
    }

    /** Liest eine abgelegte Datei aus dem privaten Ablageverzeichnis. */
    fun readSharedFile(storedName: String): ByteArray? {
        if (storedName.isBlank() || '/' in storedName || '\\' in storedName || ".." in storedName) {
            return null
        }
        val file = File(sharedFilesDir, storedName)
        if (!file.isFile) return null
        return try {
            file.readBytes()
        } catch (_: Exception) {
            null
        }
    }

    fun loadBroadcasts(): List<BroadcastMessage> {
        val lines = readLinesSafe(broadcastsFile) ?: return emptyList()
        val result = ArrayList<BroadcastMessage>(lines.size)
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size != 4 && parts.size != 5) continue
            val outgoing = parts[1].toBooleanStrictOrNull() ?: continue
            val timeMs = parts[3].toLongOrNull() ?: continue
            val synced = if (parts.size == 5) {
                parts[4].toBooleanStrictOrNull() ?: continue
            } else {
                false
            }
            result.add(
                BroadcastMessage(
                    from = unescape(parts[0]),
                    outgoing = outgoing,
                    text = unescape(parts[2]),
                    timeMs = timeMs,
                    synced = synced,
                )
            )
        }
        return result.takeLast(MAX_HISTORY)
    }

    fun saveBroadcasts(broadcasts: List<BroadcastMessage>) {
        val bounded = broadcasts.takeLast(MAX_HISTORY)
        val content = buildString {
            for (b in bounded) {
                append(escape(b.from)).append('\t')
                append(b.outgoing).append('\t')
                append(escape(b.text)).append('\t')
                append(b.timeMs).append('\t')
                append(b.synced).append('\n')
            }
        }
        writeAtomic(broadcastsFile, content)
    }

    fun loadMeshCom(): List<MeshComEntry> {
        val lines = readLinesSafe(meshComFile) ?: return emptyList()
        val result = ArrayList<MeshComEntry>(lines.size)
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size != 6) continue
            val tsMs = parts[0].toLongOrNull() ?: continue
            val src = unescape(parts[1])
            val dst = unescape(parts[2])
            val text = unescape(parts[3])
            val msgnum = unescape(parts[4])
            val synced = parts[5].toBooleanStrictOrNull() ?: continue
            if (src.isEmpty() || dst.isEmpty() || text.isEmpty()) continue
            result.add(
                MeshComEntry(
                    tsMs = tsMs,
                    src = src,
                    dst = dst,
                    text = text,
                    msgnum = msgnum,
                    synced = synced,
                )
            )
        }
        return result.sortedBy { it.tsMs }.takeLast(MAX_HISTORY)
    }

    fun saveMeshCom(entries: List<MeshComEntry>) {
        val bounded = entries.sortedBy { it.tsMs }.takeLast(MAX_HISTORY)
        val content = buildString {
            for (e in bounded) {
                append(e.tsMs).append('\t')
                append(escape(e.src)).append('\t')
                append(escape(e.dst)).append('\t')
                append(escape(e.text)).append('\t')
                append(escape(e.msgnum)).append('\t')
                append(e.synced).append('\n')
            }
        }
        writeAtomic(meshComFile, content)
    }

    /** Widerrufene Rundruf-Kennungen (mid -> Ablauf in ms), abgelaufene werden verworfen. */
    fun loadRevokedBroadcasts(nowMs: Long = System.currentTimeMillis()): Map<String, Long> {
        val lines = readLinesSafe(bcRevokedFile) ?: return emptyMap()
        val result = LinkedHashMap<String, Long>()
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size != 2) continue
            val mid = parts[0]
            val expiry = parts[1].toLongOrNull() ?: continue
            if (mid.length == 16 && expiry > nowMs) result[mid] = expiry
        }
        return result
    }

    fun saveRevokedBroadcasts(revoked: Map<String, Long>) {
        val bounded = revoked.entries.sortedBy { it.value }.takeLast(MAX_REVOKED)
        val content = buildString {
            for ((mid, expiry) in bounded) {
                append(mid).append('\t').append(expiry).append('\n')
            }
        }
        writeAtomic(bcRevokedFile, content)
    }

    fun loadConversLines(): List<ConversLine> {
        val lines = readLinesSafe(conversFile) ?: return emptyList()
        val result = ArrayList<ConversLine>(lines.size)
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size != 6) continue
            val kind = ConversLineKind.entries.firstOrNull { it.name == parts[2] } ?: continue
            val outgoing = parts[3].toBooleanStrictOrNull() ?: continue
            val timeMs = parts[4].toLongOrNull() ?: continue
            result.add(
                ConversLine(
                    channel = unescape(parts[0]),
                    nick = unescape(parts[1]),
                    text = unescape(parts[5]),
                    kind = kind,
                    outgoing = outgoing,
                    timeMs = timeMs,
                )
            )
        }
        return result.takeLast(MAX_HISTORY)
    }

    fun saveConversLines(lines: List<ConversLine>) {
        val bounded = lines.takeLast(MAX_HISTORY)
        val content = buildString {
            for (l in bounded) {
                append(escape(l.channel)).append('\t')
                append(escape(l.nick)).append('\t')
                append(l.kind.name).append('\t')
                append(l.outgoing).append('\t')
                append(l.timeMs).append('\t')
                append(escape(l.text)).append('\n')
            }
        }
        writeAtomic(conversFile, content)
    }


    /** Gespeicherte Media-Bilder (Dateiablage, keine Datenbank). */
    fun loadMedia(): List<MediaImage> {
        val indexFile = File(mediaDir, "index.dat")
        val lines = readLinesSafe(indexFile)
        if (lines != null) {
            val result = ArrayList<MediaImage>(lines.size)
            for (line in lines) {
                if (line.isEmpty()) continue
                val parts = line.split('\t')
                if (parts.size != 7 && parts.size != 8) continue
                val id = unescape(parts[0])
                if (!Regex("^[0-9a-f]{16,64}$").matches(id)) continue
                val timeMs = parts[2].toLongOrNull() ?: continue
                val size = parts[5].toIntOrNull() ?: continue
                val outgoing = parts[6].toBooleanStrictOrNull() ?: continue
                val durationSec = if (parts.size == 8) parts[7].toDoubleOrNull() ?: 0.0 else 0.0
                val data = try {
                    File(mediaDir, "$id.bin").takeIf { it.isFile }?.readBytes()
                } catch (_: Exception) {
                    null
                } ?: continue
                result.add(
                    MediaImage(
                        info = MediaItemInfo(
                            id = id,
                            sender = unescape(parts[1]),
                            timeMs = timeMs,
                            text = unescape(parts[3]),
                            mime = unescape(parts[4]),
                            size = size,
                            outgoing = outgoing,
                            durationSec = durationSec,
                        ),
                        data = data,
                    )
                )
            }
            return result.take(MAX_MEDIA)
        }
        // Altformat (genau ein Bild) uebernehmen
        val old = readLinesSafe(mediaMetaFile)?.firstOrNull { it.isNotEmpty() } ?: return emptyList()
        val parts = old.split('\t')
        if (parts.size != 7) return emptyList()
        val id = unescape(parts[0])
        val timeMs = parts[2].toLongOrNull() ?: return emptyList()
        val size = parts[5].toIntOrNull() ?: return emptyList()
        val outgoing = parts[6].toBooleanStrictOrNull() ?: return emptyList()
        val data = try {
            if (mediaDataFile.isFile) mediaDataFile.readBytes() else null
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        return listOf(
            MediaImage(
                info = MediaItemInfo(id, unescape(parts[1]), timeMs, unescape(parts[3]), unescape(parts[4]), size, outgoing),
                data = data,
            )
        )
    }

    fun saveMedia(items: List<MediaImage>) {
        val bounded = items.take(MAX_MEDIA)
        if (!mediaDir.exists()) mediaDir.mkdirs()
        val ids = bounded.map { it.info.id }.toSet()
        mediaDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".bin") && f.name.removeSuffix(".bin") !in ids) {
                try { f.delete() } catch (_: Exception) {}
            }
        }
        val content = buildString {
            for (m in bounded) {
                val info = m.info
                writeAtomic(File(mediaDir, "${info.id}.bin"), m.data)
                append(escape(info.id)).append('\t')
                append(escape(info.sender)).append('\t')
                append(info.timeMs).append('\t')
                append(escape(info.text)).append('\t')
                append(escape(info.mime)).append('\t')
                append(info.size).append('\t')
                append(info.outgoing).append('\t')
                append(info.durationSec).append('\n')
            }
        }
        writeAtomic(File(mediaDir, "index.dat"), content)
        // Alte Einzelbild-Dateien werden nicht mehr gebraucht
        mediaMetaFile.delete()
        mediaDataFile.delete()
    }

    /** Ausstehende Media-Loeschungen (Datei deleted.dat, keine Datenbank). */
    fun loadMediaTombstones(): List<MediaTombstone> {
        val file = File(mediaDir, "deleted.dat")
        val lines = readLinesSafe(file) ?: return emptyList()
        val nowSec = System.currentTimeMillis() / 1000L
        val result = ArrayList<MediaTombstone>(lines.size)
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size != 3) continue
            val id = unescape(parts[0]).lowercase()
            if (!Regex("^[0-9a-f]{16,64}$").matches(id)) continue
            val deletedAt = parts[1].toLongOrNull() ?: continue
            // Der Server nimmt nur Loeschungen der letzten 7 Tage an
            if (deletedAt < nowSec - 7L * 86400L) continue
            val by = unescape(parts[2]).uppercase()
            result.add(MediaTombstone(id, deletedAt, by))
        }
        return result
    }

    fun saveMediaTombstones(tombstones: List<MediaTombstone>) {
        val file = File(mediaDir, "deleted.dat")
        if (tombstones.isEmpty()) {
            try { file.delete() } catch (_: Exception) {}
            return
        }
        if (!mediaDir.exists()) mediaDir.mkdirs()
        val content = buildString {
            for (t in tombstones) {
                append(t.id.lowercase()).append('\t')
                append(t.deletedAtSec).append('\t')
                append(escape(t.deletedBy.uppercase())).append('\n')
            }
        }
        writeAtomic(file, content)
    }

    fun loadMHeard(): List<MHeardEntry> {
        val lines = readLinesSafe(mheardFile) ?: return emptyList()
        val result = ArrayList<MHeardEntry>(lines.size)
        for (line in lines) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size != 6 && parts.size != 7) continue
            val medium = MHeardMedium.entries.firstOrNull { it.name == parts[1] } ?: continue
            val timeMs = parts[2].toLongOrNull() ?: continue
            val count = parts[5].toIntOrNull()?.coerceAtLeast(1) ?: continue
            val isGnos = if (parts.size == 7) {
                parts[6].toBooleanStrictOrNull() ?: continue
            } else {
                false
            }
            result.add(
                MHeardEntry(
                    call = unescape(parts[0]),
                    medium = medium,
                    timeMs = timeMs,
                    path = unescape(parts[3]),
                    beaconText = unescape(parts[4]),
                    count = count,
                    isGnos = isGnos,
                ),
            )
        }
        return result.sortedByDescending { it.timeMs }.take(MAX_MHEARD)
    }

    fun saveMHeard(entries: List<MHeardEntry>) {
        val bounded = entries.sortedByDescending { it.timeMs }.take(MAX_MHEARD)
        val content = buildString {
            for (e in bounded) {
                append(escape(e.call)).append('\t')
                append(e.medium.name).append('\t')
                append(e.timeMs).append('\t')
                append(escape(e.path)).append('\t')
                append(escape(e.beaconText)).append('\t')
                append(e.count).append('\t')
                append(e.isGnos).append('\n')
            }
        }
        writeAtomic(mheardFile, content)
    }

    private fun readLinesSafe(file: File): List<String>? {
        return try {
            if (!file.isFile) return null
            file.readLines(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun writeAtomic(target: File, content: String) {
        writeAtomic(target, content.toByteArray(Charsets.UTF_8))
    }

    private fun writeAtomic(target: File, content: ByteArray) {
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val tmp = File(dir, "${target.name}.tmp")
        tmp.writeBytes(content)
        try {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    companion object {
        const val MAX_HISTORY = 500
        const val MAX_MHEARD = 200
        const val MAX_MEDIA = 500
        const val MAX_REVOKED = 500
        const val SHARED_FILES_DIR = "shared_files"

        internal fun escape(value: String): String {
            val sb = StringBuilder(value.length)
            for (ch in value) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        internal fun unescape(value: String): String {
            val sb = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '\\' && i + 1 < value.length) {
                    when (value[i + 1]) {
                        '\\' -> {
                            sb.append('\\')
                            i += 2
                        }
                        'n' -> {
                            sb.append('\n')
                            i += 2
                        }
                        'r' -> {
                            sb.append('\r')
                            i += 2
                        }
                        't' -> {
                            sb.append('\t')
                            i += 2
                        }
                        else -> {
                            sb.append(ch)
                            i++
                        }
                    }
                } else {
                    sb.append(ch)
                    i++
                }
            }
            return sb.toString()
        }
    }
}
