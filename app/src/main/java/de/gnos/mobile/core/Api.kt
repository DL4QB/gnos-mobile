package de.gnos.mobile.core

import de.gnos.mobile.radio.CivDevice
import de.gnos.mobile.radio.LinkState
import kotlinx.coroutines.flow.StateFlow

/*
 * Vertrag zwischen Oberflaeche und Funkteil. Die Oberflaeche kennt nur diese
 * Datei; Modem, AX.25 und GNOS-Protokoll stecken hinter GnosCore.
 */

/** Gewaehlte Schnittstelle. */
enum class InterfaceType { DIGIRIG, IC7100, IC7300, IC705, IC9700, YAESU991A, HAMNET }

/** Funk-Schnittstelle (kein HAMNET): braucht Mikrofon und USB-Audio. */
fun InterfaceType.isRadio(): Boolean = this != InterfaceType.HAMNET

/** PTT laeuft ueber CI-V (Icom-Geraete). */
fun InterfaceType.usesCiv(): Boolean =
    this == InterfaceType.IC7100 || this == InterfaceType.IC7300 ||
        this == InterfaceType.IC705 || this == InterfaceType.IC9700

/** PTT ueber serielle CAT-Schnittstelle (Icom CI-V oder Yaesu CAT). */
fun InterfaceType.usesSerialPtt(): Boolean = usesCiv() || this == InterfaceType.YAESU991A

/** Yaesu FT-991A: CAT 4800 Bd, PTT ueber zweiten seriellen Anschluss (RTS/DTR). */
fun InterfaceType.usesYaesuCat(): Boolean = this == InterfaceType.YAESU991A

/** Vorgabe-CI-V-Adresse (hex) je Geraet. */
fun InterfaceType.defaultCivAddress(): Int = when (this) {
    InterfaceType.IC7100 -> 0x88
    InterfaceType.IC7300 -> 0x94
    InterfaceType.IC705 -> 0xA4
    InterfaceType.IC9700 -> 0xA2
    else -> 0x88
}

/** CI-V-Geraet zur gewaehlten Icom-Schnittstelle. */
fun InterfaceType.toCivDevice(): CivDevice = when (this) {
    InterfaceType.IC7100 -> CivDevice.IC7100
    InterfaceType.IC7300 -> CivDevice.IC7300
    InterfaceType.IC705 -> CivDevice.IC705
    InterfaceType.IC9700 -> CivDevice.IC9700
    else -> CivDevice.IC7100
}

/** Vorgabe-Baudrate der seriellen CAT-Schnittstelle. */
fun InterfaceType.defaultSerialBaud(): Int = when (this) {
    InterfaceType.YAESU991A -> 4800
    InterfaceType.IC7300 -> 19200
    InterfaceType.IC9700 -> 19200
    else -> 19200
}

/** Alle Einstellungen des Einstellungsdialogs. */
data class AppSettings(
    /** Eigenes Rufzeichen mit SSID; leer = noch nicht eingerichtet, dann nie senden. */
    val callsign: String = "",
    /** Mail-Forwarder. */
    val forwarder: String = "DL4QB-2",
    /** Optionaler Digipeater-Weg zum Forwarder (0..2 Rufzeichen, kommagetrennt). */
    val forwarderPath: String = "",
    val interfaceType: InterfaceType = InterfaceType.HAMNET,
    /** Senden ueber Funk (PTT) erlaubt. Aus = nur Empfang (Standard an). */
    val txAllowed: Boolean = true,
    /** Benachrichtigungen bei Post, 1:1-Chat, Rundruf und Convers (Standard an). */
    val notifyBroadcasts: Boolean = true,
    /** Dezente Hinweistoene bei neuen Nachrichten (Standard an). */
    val notifySounds: Boolean = true,
    /** Periodische Bake alle 15 Minuten senden (Standard an). */
    val beaconEnabled: Boolean = true,
    /** Beim Oeffnen automatisch nach neuen Versionen suchen (Standard an). */
    val updateCheck: Boolean = true,
    /**
     * 1:1-Chat ueber Knotenketten (Relay) bevorzugen; bei bekannter Mesh-Route wird zuerst
     * das Relay-Verfahren probiert, faellt es aus (alte Stationen), automatisch auf den
     * bisherigen Digipeater-Weg zurueck; Standard an (abschaltbar).
     */
    val chatRelay: Boolean = true,
    /** NF-Empfangspegel 1..200 % (100 % = unveraenderter USB-Pegel). */
    val rxLevelPercent: Int = 100,
    /** NF-Sendepegel 1..100. */
    val txLevelPercent: Int = 50,
    val txDelayMs: Int = 600,
    val civBaud: Int = 19200,
    val civAddress: Int = 0x88,
    val hamnetHost: String = "dl4qb.ikev2.hamnet.cloud",
    val hamnetPort: Int = 8093,
    val hamnetKey: String = "",
    /** APRS-Passcode fuer das eigene Rufzeichen (APRS-IS-Anmeldung). */
    val aprsPasscode: String = "",
    /** Alle 5 Minuten die eigene Position an APRS-Server senden (nur APRS-IS). */
    val aprsAutoSend: Boolean = false,
)

/** Ein Rahmen in der Monitorleiste. */
data class MonitorEntry(
    val timeMs: Long,
    val tx: Boolean,
    val source: String,
    val destination: String,
    /** Rahmenart und lesbarer Inhalt in einer Zeile. */
    val text: String,
)

enum class PeerState { DISCONNECTED, CONNECTING, CONNECTED }

/** Eine 1:1-Unterhaltung in der Liste. */
data class Conversation(
    val peer: String,
    val state: PeerState,
    val lastText: String,
    val lastTimeMs: Long,
    /** Verbindung laeuft ueber eine Relay-Kette (kein direkter 1:1-Weg). */
    val relay: Boolean = false,
)

enum class FileTransferState { TRANSFERRING, DONE, FAILED }

/** Zustand einer Dateiuebertragung im 1:1-Chat. */
data class ChatFileInfo(
    val transferId: String,
    val name: String,
    val size: Int,
    val transferred: Int,
    val total: Int,
    val state: FileTransferState,
    val detail: String = "",
    /** Interner Dateiname im privaten Ablageverzeichnis (nie der Name der Gegenstelle). */
    val storedName: String = "",
)

data class ChatMessage(
    val peer: String,
    val outgoing: Boolean,
    val text: String,
    val timeMs: Long,
    val file: ChatFileInfo? = null,
)

data class BroadcastMessage(
    val from: String,
    val outgoing: Boolean,
    val text: String,
    val timeMs: Long,
    /** Beim Nachholen von der Server-Mailbox ergaenzt. */
    val synced: Boolean = false,
)

/** Ein Eintrag in MeshCom Live (nur lesend von der Server-Mailbox nachgeholt). */
data class MeshComEntry(
    val tsMs: Long,
    val src: String,
    val dst: String,
    val text: String,
    val msgnum: String = "",
    val synced: Boolean = false,
)

enum class ConversLineKind { MSG, ACTION, PRIV, INFO }

/** Eine Zeile im Convers-Modus (Kanal-Chat). */
data class ConversLine(
    val channel: String,
    val nick: String,
    val text: String,
    val kind: ConversLineKind,
    val outgoing: Boolean,
    val timeMs: Long,
)

/** Offene Convers-Einladung (eingehend oder wartend ausgehend). */
data class ConversInvite(
    val id: String,
    val peer: String,
    val channel: String,
    val nick: String,
    val outgoing: Boolean = false,
)

/** Zustand des Convers-Modus fuer die Oberflaeche. */
data class ConversUiState(
    val active: Boolean = false,
    val peer: String = "",
    val channel: String = "",
    val nick: String = "",
    val topic: String = "",
    val members: List<String> = emptyList(),
    val pendingInvite: ConversInvite? = null,
    val lines: List<ConversLine> = emptyList(),
    val status: String = "",
    val roomMode: Boolean = false,
    val connecting: Boolean = false,
)

/** Letztes Bild aus Media (nur eines wird lokal gehalten). */
data class MediaItemInfo(
    val id: String,
    val sender: String,
    val timeMs: Long,
    val text: String,
    val mime: String,
    val size: Int,
    val outgoing: Boolean = false,
    /** Dauer einer Sprachnachricht in Sekunden (0 bei Bildern). */
    val durationSec: Double = 0.0,
)

data class MediaImage(
    val info: MediaItemInfo,
    val data: ByteArray,
)

/** Ausstehende Loeschung eines eigenen Bildes (wird als Datei gespeichert, keine Datenbank). */
data class MediaTombstone(
    val id: String,
    val deletedAtSec: Long,
    val deletedBy: String,
)

data class MediaUiState(
    val items: List<MediaImage> = emptyList(),
    val busy: Boolean = false,
    val status: String = "",
)

enum class MailState { RECEIVED, SENDING, SENT, FAILED }

data class MailItem(
    val id: String,
    val from: String,
    val to: String,
    val subject: String,
    val body: String,
    val timeMs: Long,
    val state: MailState,
    val read: Boolean,
    /** Rufzeichen einer Ersatzstation, falls nicht direkt an den Forwarder uebergeben. */
    val forwardedVia: String = "",
)

/** Empfangsweg eines MHeard-Eintrags. */
enum class MHeardMedium { UKW, HAMNET }

/** Eine selbst gehoerte Station in der MHeard-Liste. */
data class MHeardEntry(
    val call: String,
    val medium: MHeardMedium,
    val timeMs: Long,
    val path: String = "",
    val beaconText: String = "",
    val count: Int = 1,
    /** Station hat mindestens einen "GNOS/1 "-Rahmen gesendet. */
    val isGnos: Boolean = false,
)

/** Bewertung des gemessenen Direwolf-Empfangspegels (wie PC gnos-ng audiolevel.py). */
enum class RxLevelStatus { NONE, LOW, OK, HIGH, CLIP }

/** Gemessener NF-Empfangspegel aus den letzten dekodierten Rahmen (~50 optimal). */
data class RxLevelInfo(
    val count: Int = 0,
    val last: Int = 0,
    val median: Int = 0,
    val max: Int = 0,
    val status: RxLevelStatus = RxLevelStatus.NONE,
    val updatedAtMs: Long = 0L,
)

private const val RX_LEVEL_LOW = 20
private const val RX_LEVEL_HIGH = 80
private const val RX_LEVEL_CLIP = 100
const val RX_LEVEL_RECENT_WINDOW = 10

/** Berechnet Median, Maximum und Bewertung aus den letzten [RX_LEVEL_RECENT_WINDOW] Pegeln. */
fun computeRxLevelInfo(
    recentLevels: List<Int>,
    totalCount: Int = recentLevels.size,
    updatedAtMs: Long = 0L,
): RxLevelInfo {
    if (recentLevels.isEmpty()) return RxLevelInfo()
    val window = recentLevels.takeLast(RX_LEVEL_RECENT_WINDOW)
    val sorted = window.sorted()
    val mid = sorted.size / 2
    val median = if (sorted.size % 2 == 1) {
        sorted[mid]
    } else {
        (sorted[mid - 1] + sorted[mid]) / 2
    }
    val maximum = sorted.last()
    val status = when {
        maximum > RX_LEVEL_CLIP || median > RX_LEVEL_CLIP -> RxLevelStatus.CLIP
        median < RX_LEVEL_LOW -> RxLevelStatus.LOW
        median < RX_LEVEL_HIGH -> RxLevelStatus.OK
        else -> RxLevelStatus.HIGH
    }
    return RxLevelInfo(
        count = maxOf(totalCount, window.size),
        last = window.last(),
        median = median,
        max = maximum,
        status = status,
        updatedAtMs = updatedAtMs,
    )
}

data class MeshRouteNeighbor(val call: String, val quality: Int, val bidir: Boolean = false, val ageSec: Int = 0)
data class MeshRoutePath(val dest: String, val path: List<String>, val hops: Int, val quality: Int, val blocked: Boolean = false)
data class MeshRouteDownLink(val a: String, val b: String)
data class MeshRouteGraph(val ownCall: String = "", val enabled: Boolean = false, val medium: String = "", val neighbors: List<MeshRouteNeighbor> = emptyList(), val routes: List<MeshRoutePath> = emptyList(), val downLinks: List<MeshRouteDownLink> = emptyList(), val updatedAtMs: Long = 0L)

interface GnosCore {
    val meshRouteGraph: StateFlow<MeshRouteGraph>
    val settings: StateFlow<AppSettings>
    val link: StateFlow<LinkState>

    /** Gemessener NF-Empfangspegel der aktiven Funk-Schnittstelle. */
    val rxLevel: StateFlow<RxLevelInfo>

    /** Die letzten 500 Rahmen, aelteste zuerst. */
    val monitor: StateFlow<List<MonitorEntry>>

    /** Neueste Unterhaltung zuerst. */
    val conversations: StateFlow<List<Conversation>>

    /** Alle Chatnachrichten aller Gegenstellen, aelteste zuerst. */
    val messages: StateFlow<List<ChatMessage>>

    /** Gegenstellen, die gerade im 1:1-Chat tippen (kurzlebiger Indikator). */
    val typingPeers: StateFlow<Set<String>>

    val broadcasts: StateFlow<List<BroadcastMessage>>

    /** Kurzer Statustext zum Rundruf-Nachholen, leer = nichts. */
    val broadcastStatus: StateFlow<String>

    /** Nachgeholte MeshCom-Live-Eintraege, aelteste zuerst. */
    val meshComEntries: StateFlow<List<MeshComEntry>>

    /** Kurzer Statustext zum MeshCom-Abgleich, leer = nichts. */
    val meshComStatus: StateFlow<String>

    /** Zustand und Verlauf des Convers-Modus. */
    val convers: StateFlow<ConversUiState>

    /** Letztes Bild aus Media (Bilder-Pinnwand). */
    val media: StateFlow<MediaUiState>

    /** Neueste Mail zuerst (ein- und ausgehende). */
    val mails: StateFlow<List<MailItem>>

    /** Kurzer Statustext zum laufenden Senden/Abholen, leer = nichts. */
    val mailStatus: StateFlow<String>

    /** Selbst gehoerte Stationen, neueste zuerst (max. 200). */
    val mheard: StateFlow<List<MHeardEntry>>

    fun saveSettings(settings: AppSettings)

    /** Setzt den NF-Empfangspegel sofort auf der offenen Funkstrecke (Vorschau im Regler). */
    fun previewRxLevel(rxLevelPercent: Int)

    /** Schnittstelle oeffnen bzw. schliessen. */
    fun connectLink()
    fun disconnectLink()

    /** Trennt die Funkverbindung sauber und beendet den Hintergrunddienst. */
    suspend fun shutdown()

    fun openChat(peer: String, via: String = "")
    fun closeChat(peer: String)

    /** Baut bei Bedarf zuerst die Verbindung auf. */
    fun sendChat(peer: String, text: String)
    fun notifyChatTyping(peer: String)
    fun sendChatFile(peer: String, filename: String, data: ByteArray)
    fun cancelChatFile(transferId: String)
    fun readSharedFile(storedName: String): ByteArray?
    fun sendBroadcast(text: String)

    /** Rundrufe der letzten 24 h von der Server-Mailbox nachholen. */
    fun syncBroadcasts()

    /** MeshCom-Live-Eintraege der letzten 3 h von der Server-Mailbox nachholen. */
    fun syncMeshCom()

    /** Convers-Modus auf einer offenen 1:1-Verbindung starten. */
    fun startConvers(peer: String, channel: String = "#gnos")
    fun acceptConversInvite()
    fun declineConversInvite()
    fun cancelConversRequest()
    fun sendConvers(text: String)
    fun leaveConvers()

    /** Direkt mit dem Convers-Raum (Kanal 262) ueber DL4QB-2 verbinden. */
    fun startConversRoom()

    /** Letztes Bild aus Media von der Server-Mailbox abholen. */
    fun fetchLastMedia()

    /** Medium in Media uebertragen (Bild max. 6 KB oder Sprachnachricht max. 10 KB). */
    fun uploadMedia(
        imageBytes: ByteArray,
        mime: String,
        text: String = "",
        thumbBytes: ByteArray = ByteArray(0),
        thumbMime: String = "",
        durationSec: Double = 0.0,
    )

    /** Eigenes Bild lokal und in Media loeschen; die Loeschung wird synchronisiert. */
    fun deleteMedia(id: String)

    /** Letzte APRS-Meldung bzw. aktueller APRS-Zustand fuer die Anzeige. */
    val aprsStatus: StateFlow<String>

    /** Eigene GPS-Position sofort an APRS senden; optional als Link-Rundruf an DB0SEP. */
    fun sendAprsPosition(alsoBroadcast: Boolean, position: AprsPosition? = null)

    fun sendMail(to: String, subject: String, body: String)
    fun resendMail(id: String)
    fun fetchMail()
    fun markMailRead(id: String)
    fun deleteMail(id: String)
    fun clearMHeard()
}
