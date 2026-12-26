package de.gnos.mobile.protocol.gnos

import de.gnos.mobile.protocol.Address
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID

const val RELAY_SSID = 15
private const val RELAY_PREFIX = "GNOS/1 RELAY "
private val sidPattern = Regex("[a-f0-9]{8,16}")
private val callPattern = Regex("[A-Z0-9]{1,6}(?:-(?:[0-9]|1[0-5]))?")
private val reasonPattern = Regex("[a-z][a-z0-9_]{0,23}")
private val commands = setOf("HELLO", "CHAT", "TYPING", "NOTICE")

private fun relayCall(call: String): String? {
    val upper = call.uppercase(java.util.Locale.ROOT)
    if (!callPattern.matches(upper)) return null
    val base = upper.substringBefore('-')
    val ssid = upper.substringAfter('-', "0").toInt()
    return if (ssid == 0) base else "$base-$ssid"
}

fun relayAddress(call: String): String = (requireNotNull(relayCall(call))).substringBefore('-') + "-15"
fun isRelayAddress(addr: Address, baseCall: String): Boolean =
    addr.ssid == RELAY_SSID && relayCall(baseCall)?.substringBefore('-') == addr.call
fun newRelaySid(): String = UUID.randomUUID().toString().take(8)

data class RelayMessage(
    val kind: String, val sid: String, val src: String = "", val dst: String = "",
    val hops: List<String> = emptyList(), val ttl: Int = 0, val host: String = "",
    val reason: String = "", val data: String = "",
)

private fun printable(text: String): Boolean = text.codePoints().allMatch {
    it == 32 || (Character.getType(it) != Character.CONTROL.toInt() &&
        Character.getType(it) != Character.FORMAT.toInt() &&
        Character.getType(it) != Character.SURROGATE.toInt() &&
        Character.getType(it) != Character.PRIVATE_USE.toInt() &&
        Character.getType(it) != Character.UNASSIGNED.toInt() &&
        Character.getType(it) != Character.SPACE_SEPARATOR.toInt() &&
        Character.getType(it) != Character.LINE_SEPARATOR.toInt() &&
        Character.getType(it) != Character.PARAGRAPH_SEPARATOR.toInt())
}
private fun charLength(text: String) = text.codePointCount(0, text.length)
fun validDataLine(line: String): Boolean {
    if (charLength(line) > 320 || !printable(line)) return false
    val parts = line.split(' ', limit = 3)
    return parts.size >= 2 && parts[0] == "GNOS/1" && parts[1] in commands
}

fun parseRelayLine(text: String): RelayMessage? {
    if (charLength(text) > 480 || !text.startsWith(RELAY_PREFIX) || !printable(text)) return null
    val p = text.removePrefix(RELAY_PREFIX).split(' ')
    if (p.size < 2 || !sidPattern.matches(p[1])) return null
    val (kind, sid) = p
    return when (kind) {
        "OPEN" -> {
            if (p.size != 6 || !p[4].matches(Regex("[0-9]+"))) return null
            val src = relayCall(p[2]) ?: return null
            val dst = relayCall(p[3]) ?: return null
            val ttl = p[4].toIntOrNull() ?: return null
            val hops = if (p[5] == "-") emptyList() else p[5].split(',').map { relayCall(it) ?: return null }
            if (hops.size > 16 || ttl !in 1..20 || ttl != hops.size + 1) return null
            RelayMessage(kind, sid, src, dst, hops, ttl)
        }
        "OK" -> if (p.size == 3) relayCall(p[2])?.let { RelayMessage(kind, sid, host = it) } else null
        "FAIL" -> if (p.size == 3 && reasonPattern.matches(p[2])) RelayMessage(kind, sid, reason = p[2]) else null
        "CLOSE" -> if (p.size == 2) RelayMessage(kind, sid) else null
        "DATA" -> if (p.size >= 3) p.drop(2).joinToString(" ").let {
            if (validDataLine(it)) RelayMessage(kind, sid, data = it) else null
        } else null
        else -> null
    }
}

private fun checked(text: String): String { require(parseRelayLine(text) != null); return text }
fun encodeOpen(sid: String, src: String, dst: String, hops: List<String>, ttl: Int? = null): String {
    val path = hops.map { requireNotNull(relayCall(it)) }
    return checked("${RELAY_PREFIX}OPEN $sid ${requireNotNull(relayCall(src))} ${requireNotNull(relayCall(dst))} ${ttl ?: path.size + 1} ${path.joinToString(",").ifEmpty { "-" }}")
}
fun encodeOk(sid: String, host: String) = checked("${RELAY_PREFIX}OK $sid ${requireNotNull(relayCall(host))}")
fun encodeFail(sid: String, reason: String) = checked("${RELAY_PREFIX}FAIL $sid $reason")
fun encodeData(sid: String, line: String) = checked("${RELAY_PREFIX}DATA $sid $line")
fun encodeClose(sid: String) = checked("${RELAY_PREFIX}CLOSE $sid")

class RelayEndpoint private constructor(
    val role: String, private val localCall: String, val host: String,
    private val send: (ByteArray) -> Unit, initialSid: String,
    initialSrc: String, initialDst: String, initialHops: List<String>,
) {
    var sid = initialSid; private set
    var src = initialSrc; private set
    var dst = initialDst; private set
    var hops = initialHops.toList(); private set
    var state = "opening"; private set
    val peer: String get() = if (role == "caller") dst else src
    val isReady: Boolean get() = state == "active"
    val isClosed: Boolean get() = state == "closed"
    var onReady: (() -> Unit)? = null
    var onData: ((String) -> Unit)? = null
    var onFail: ((String) -> Unit)? = null
    var onClose: (() -> Unit)? = null
    var onIncomingOpen: ((RelayMessage) -> Boolean)? = null
    private var started = false
    private val buffer = ByteArrayOutputStream()
    private var dropping = false
    private var skipLf = false

    companion object {
        fun caller(localCall: String, host: String, target: String, hops: List<String>, send: (ByteArray) -> Unit, sid: String = newRelaySid()) =
            RelayEndpoint("caller", localCall, host, send, sid, localCall, target, hops)
        fun target(localCall: String, host: String, send: (ByteArray) -> Unit) =
            RelayEndpoint("target", localCall, host, send, "", "", "", emptyList())
    }
    private fun emit(line: String) = send((line + "\n").toByteArray(Charsets.UTF_8))
    fun startCaller() {
        if (role != "caller" || started || isClosed) return
        val open = encodeOpen(sid, src, dst, hops)
        started = true
        emit(open)
    }
    fun onBytes(data: ByteArray) {
        for (byte in data) {
            val b = byte.toInt() and 255
            if (b == 10 && skipLf) { skipLf = false; continue }
            skipLf = b == 13
            if (b == 10 || b == 13) {
                if (!dropping) {
                    val line = try {
                        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(buffer.toByteArray())).toString()
                    } catch (_: java.nio.charset.CharacterCodingException) { null }
                    if (line != null) parseRelayLine(line)?.let { handle(it) }
                }
                buffer.reset(); dropping = false
            } else if (!dropping) {
                if (buffer.size() >= 1024) { buffer.reset(); dropping = true } else buffer.write(b)
            }
        }
    }
    private fun handle(m: RelayMessage) {
        if (isClosed) return
        if (role == "target" && state == "opening") {
            if (m.kind != "OPEN") return
            sid = m.sid
            if (onIncomingOpen?.invoke(m) != true) {
                if (!isClosed) reject("rejected")
                return
            }
            if (isClosed) return
            src = m.src; dst = m.dst; hops = m.hops
            state = "active"
            emit(encodeOk(sid, localCall))
            if (isReady) onReady?.invoke()
            return
        }
        if (m.sid != sid) return
        when (m.kind) {
            "OK" -> if (role == "caller" && state == "opening" && started) { state = "active"; onReady?.invoke() }
            "DATA" -> if (isReady) onData?.invoke(m.data)
            "FAIL" -> { state = "closed"; onFail?.invoke(m.reason) }
            "CLOSE" -> { state = "closed"; onClose?.invoke() }
        }
    }
    fun sendLine(line: String): Boolean {
        if (!isReady || !validDataLine(line)) return false
        emit(encodeData(sid, line)); return true
    }
    fun close() {
        if (isClosed) return
        val previousSid = sid
        state = "closed"
        if (previousSid.isNotEmpty()) emit(encodeClose(previousSid))
    }
    fun reject(reason: String) {
        if (role != "target" || state != "opening" || sid.isEmpty()) return
        val message = encodeFail(sid, reason)
        state = "closed"; emit(message); onFail?.invoke(reason)
    }
}
