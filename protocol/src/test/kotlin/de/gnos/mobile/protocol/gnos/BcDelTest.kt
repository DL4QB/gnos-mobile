package de.gnos.mobile.protocol.gnos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BcDelTest {

    private val testPub = hex("03a107bff3ce10be1d70dd18e74bc09967e4d6309ba50d5f1ddc8664125531b8")
    private val testLine =
        "GNOS/1 BCDEL DL1ABC cca1a14147c19553 6jFy05e5AEW-urL1t<-?-E7L-\$apGler4)\$cJj#gjTpj5z7+itCs=k~puabP{e!9yQ(qajYHsl}5m7u1"

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun messageIdIgnoresSsidAndPrio() {
        assertEquals("cca1a14147c19553", BcDel.messageId("DL1ABC-7", "Hallo Testmeldung"))
        assertEquals("cca1a14147c19553", BcDel.messageId("dl1abc", "[PRIO] Hallo Testmeldung"))
        assertEquals("cca1a14147c19553", BcDel.messageId("DL1ABC-9", "  Hallo Testmeldung  "))
    }

    @Test
    fun validRevokeIsAccepted() {
        val parsed = BcDel.parseRevoke(testLine, testPub)
        assertEquals("DL1ABC" to "cca1a14147c19553", parsed)
    }

    @Test
    fun tamperedRevokeIsRejected() {
        assertNull(BcDel.parseRevoke(testLine.replace("DL1ABC", "DL1ABD"), testPub))
        val badSig = testLine.dropLast(1) + "u"
        assertNull(BcDel.parseRevoke(badSig, testPub))
    }

    @Test
    fun malformedAndForeignKeyRejected() {
        assertNull(BcDel.parseRevoke("GNOS/1 BCDEL DL1ABC cca1a14147c19553", testPub))
        val otherPub = hex("e813a683c2e5f9219550856bccac57d8f1f3c6cbe48e7719f76ae781ef2b8a54")
        assertNull(BcDel.parseRevoke(testLine, otherPub))
    }
}
