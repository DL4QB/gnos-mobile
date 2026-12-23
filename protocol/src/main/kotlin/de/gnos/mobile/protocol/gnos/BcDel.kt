package de.gnos.mobile.protocol.gnos

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Widerruf von Rundrufen (GNOS/1 BCDEL) wie gnos_ng/bcadmin.py.
 *
 * Format: "GNOS/1 BCDEL <GRUNDRUFZEICHEN> <16-hex-mid> <80 Zeichen Base85>".
 * Die Kennung ist sha256("<GRUNDRUFZEICHEN>\n<Text ohne [PRIO]>")[:16],
 * die Signatur ist Ed25519 ueber "gnos-bcdel/1|<call>|<mid>". Geprueft wird
 * gegen den fest eingebauten oeffentlichen Schluessel der Zentrale.
 */
object BcDel {

    const val PREFIX = "GNOS/1 BCDEL "

    /** Oeffentlicher Ed25519-Schluessel (wie gnos_ng.bcadmin.PUBLIC_KEY). */
    private const val PUBLIC_KEY_HEX =
        "e813a683c2e5f9219550856bccac57d8f1f3c6cbe48e7719f76ae781ef2b8a54"

    private val LINE_RE = Regex("^GNOS/1 BCDEL ([A-Z0-9]{1,9}) ([0-9a-f]{16}) (\\S{80})\\s*$")

    // -- Ed25519 nach RFC 8032 (BigInteger, ohne externe Bibliothek) ----------
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val TWO: BigInteger = BigInteger.valueOf(2)
    private val I: BigInteger = TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
    private val MASK_Y: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.ONE)

    private val GY: BigInteger = BigInteger.valueOf(4)
        .multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
    private val GX: BigInteger = recoverX(GY, 0)!!
    private val G = arrayOf(GX, GY, BigInteger.ONE, GX.multiply(GY).mod(P))

    private fun recoverX(y: BigInteger, sign: Int): BigInteger? {
        if (y >= P) return null
        val y2 = y.multiply(y).mod(P)
        val x2 = y2.subtract(BigInteger.ONE)
            .multiply(D.multiply(y2).add(BigInteger.ONE).modInverse(P)).mod(P)
        if (x2.signum() == 0) return if (sign == 1) null else BigInteger.ZERO
        var x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) {
            x = x.multiply(I).mod(P)
        }
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) return null
        if ((x.testBit(0) && sign == 0) || (!x.testBit(0) && sign == 1)) {
            x = P.subtract(x)
        }
        return x
    }

    private fun add(a: Array<BigInteger>, b: Array<BigInteger>): Array<BigInteger> {
        val e = a[1].subtract(a[0]).multiply(b[1].subtract(b[0])).mod(P)
        val f = a[1].add(a[0]).multiply(b[1].add(b[0])).mod(P)
        val g = TWO.multiply(a[3]).multiply(b[3]).mod(P).multiply(D).mod(P)
        val h = TWO.multiply(a[2]).multiply(b[2]).mod(P)
        val x = f.subtract(e)
        val y = h.subtract(g)
        val z = h.add(g)
        val w = f.add(e)
        return arrayOf(x.multiply(y).mod(P), z.multiply(w).mod(P), y.multiply(z).mod(P), x.multiply(w).mod(P))
    }

    private fun mul(n0: BigInteger, pt0: Array<BigInteger>): Array<BigInteger> {
        var n = n0
        var pt = pt0
        var res = arrayOf(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        while (n.signum() != 0) {
            if (n.testBit(0)) res = add(res, pt)
            pt = add(pt, pt)
            n = n.shiftRight(1)
        }
        return res
    }

    private fun encode(pt: Array<BigInteger>): ByteArray {
        val zi = pt[2].modInverse(P)
        val x = pt[0].multiply(zi).mod(P)
        val y = pt[1].multiply(zi).mod(P)
        val v = y.or(if (x.testBit(0)) BigInteger.ONE.shiftLeft(255) else BigInteger.ZERO)
        return littleEndian(v, 32)
    }

    private fun decode(raw: ByteArray): Array<BigInteger>? {
        if (raw.size != 32) return null
        val n = fromLittleEndian(raw)
        val y = n.and(MASK_Y)
        val sign = if (n.testBit(255)) 1 else 0
        val x = recoverX(y, sign) ?: return null
        return arrayOf(x, y, BigInteger.ONE, x.multiply(y).mod(P))
    }

    private fun fromLittleEndian(raw: ByteArray): BigInteger = BigInteger(1, raw.reversedArray())

    private fun littleEndian(v: BigInteger, len: Int): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(len)
        val copyLen = minOf(raw.size, len)
        for (i in 0 until copyLen) {
            out[i] = raw[raw.size - 1 - i]
        }
        return out
    }

    private fun hint(vararg parts: ByteArray): BigInteger {
        val md = MessageDigest.getInstance("SHA-512")
        for (p in parts) md.update(p)
        return fromLittleEndian(md.digest()).mod(L)
    }

    fun edVerify(pub: ByteArray, msg: ByteArray, sig: ByteArray): Boolean {
        if (pub.size != 32 || sig.size != 64) return false
        val a = decode(pub) ?: return false
        val r = decode(sig.copyOfRange(0, 32)) ?: return false
        val s = fromLittleEndian(sig.copyOfRange(32, 64))
        if (s >= L) return false
        val k = hint(sig.copyOfRange(0, 32), pub, msg)
        val left = encode(mul(s, G))
        val right = encode(add(r, mul(k, a)))
        return left.contentEquals(right)
    }

    // -- Rundruf-Kennung und Widerruf ----------------------------------------

    private fun baseCall(call: String): String =
        call.trim().uppercase().substringBefore('-')

    private fun plainText(text: String): String {
        var t = text.trim()
        if (t.startsWith("[PRIO] ")) t = t.substring(7)
        return t.trim()
    }

    /** Kennung eines Rundrufs (Grundrufzeichen und Text ohne [PRIO]). */
    fun messageId(call: String, text: String): String {
        val raw = "${baseCall(call)}\n${plainText(text)}".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(raw)
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun signedPart(call: String, mid: String): ByteArray =
        "gnos-bcdel/1|$call|$mid".toByteArray(Charsets.US_ASCII)

    /**
     * Gueltig unterschriebenen Widerruf auswerten; liefert (Grundrufzeichen,
     * Kennung) oder null bei falschem Format/ungueltiger Signatur.
     */
    fun parseRevoke(line: String, publicKey: ByteArray? = null): Pair<String, String>? {
        val t = line.trim()
        val m = LINE_RE.matchEntire(t) ?: return null
        val call = m.groupValues[1]
        val mid = m.groupValues[2]
        val sig = b85decode(m.groupValues[3]) ?: return null
        if (sig.size != 64) return null
        val pub = publicKey ?: hexToBytes(PUBLIC_KEY_HEX) ?: return null
        return if (edVerify(pub, signedPart(call, mid), sig)) call to mid else null
    }

    private fun hexToBytes(hex: String): ByteArray? = runCatching {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        out
    }.getOrNull()
}
