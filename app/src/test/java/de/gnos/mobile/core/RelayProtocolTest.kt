package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.*
import de.gnos.mobile.protocol.parseCall
import org.junit.Assert.*
import org.junit.Test

class RelayProtocolTest {
    private val sid = "1234abcd"
    @Test fun codecRoundtripAndInvalid() {
        assertEquals("DL1ABC-15", relayAddress("dl1abc-3"))
        assertTrue(isRelayAddress(parseCall("DL1ABC-15"), "DL1ABC-2"))
        assertTrue(Regex("[a-f0-9]{8}").matches(newRelaySid()))
        val open = encodeOpen(sid, "dl1abc-0", "DL2ABC-3", listOf("DL3ABC"))
        assertEquals(RelayMessage("OPEN", sid, "DL1ABC", "DL2ABC-3", listOf("DL3ABC"), 2), parseRelayLine(open))
        assertEquals("GNOS/1 CHAT hallo", parseRelayLine(encodeData(sid, "GNOS/1 CHAT hallo"))?.data)
        assertNull(parseRelayLine("GNOS/1 RELAY OPEN $sid DL1ABC DL2ABC 1 DL3ABC"))
        assertNull(parseRelayLine("GNOS/1 RELAY OK $sid DL1ABC-16"))
        assertNull(parseRelayLine("GNOS/1 RELAY FAIL $sid Bad"))
        assertNull(parseRelayLine("GNOS/1 RELAY DATA $sid GNOS/1 FILE x"))
        assertNull(parseRelayLine("GNOS/1 RELAY CLOSE $sid\n"))
        assertFalse(validDataLine("GNOS/1 CHAT " + "x".repeat(320)))
    }
    @Test fun callerLifecycle() {
        val sent = mutableListOf<String>()
        val endpoint = RelayEndpoint.caller("DL1ABC", "DL3ABC", "DL2ABC", listOf("DL3ABC"), { sent.add(it.toString(Charsets.UTF_8)) }, sid)
        var ready = 0; var data = ""; var closed = 0
        endpoint.onReady = { ready++ }; endpoint.onData = { data = it }; endpoint.onClose = { closed++ }
        endpoint.startCaller(); endpoint.startCaller()
        assertEquals(listOf(encodeOpen(sid, "DL1ABC", "DL2ABC", listOf("DL3ABC")) + "\n"), sent)
        endpoint.onBytes((encodeOk("deadbeef", "DL2ABC") + "\n" + encodeOk(sid, "DL2ABC") + "\r\n").toByteArray())
        assertEquals(1, ready); assertTrue(endpoint.isReady)
        endpoint.onBytes((encodeData(sid, "GNOS/1 CHAT hi") + "\n").toByteArray())
        assertEquals("GNOS/1 CHAT hi", data)
        endpoint.onBytes((encodeClose(sid) + "\n").toByteArray())
        assertEquals(1, closed); assertTrue(endpoint.isClosed)
        val failed = RelayEndpoint.caller("DL1ABC", "DL3ABC", "DL2ABC", emptyList(), {}, sid)
        var reason = ""; failed.onFail = { reason = it }; failed.startCaller()
        failed.onBytes((encodeFail(sid, "busy") + "\n").toByteArray())
        assertEquals("busy", reason); assertTrue(failed.isClosed)
    }
    @Test fun targetAcceptRejectAndData() {
        val sent = mutableListOf<String>()
        val endpoint = RelayEndpoint.target("DL2ABC", "DL3ABC") { sent.add(it.toString(Charsets.UTF_8)) }
        var ready = false; var received = ""; var closed = false
        endpoint.onIncomingOpen = { true }; endpoint.onReady = { ready = true }
        endpoint.onData = { received = it }; endpoint.onClose = { closed = true }
        val open = (encodeOpen(sid, "DL1ABC", "DL2ABC", emptyList()) + "\n").toByteArray()
        endpoint.onBytes(open.copyOfRange(0, 7)); endpoint.onBytes(open.copyOfRange(7, open.size))
        assertTrue(ready); assertEquals("DL1ABC", endpoint.peer); assertEquals(encodeOk(sid, "DL2ABC") + "\n", sent[0])
        assertTrue(endpoint.sendLine("GNOS/1 TYPING on"))
        assertEquals(encodeData(sid, "GNOS/1 TYPING on") + "\n", sent[1])
        endpoint.onBytes((encodeData(sid, "GNOS/1 CHAT hi") + "\n" + encodeClose(sid) + "\n").toByteArray())
        assertEquals("GNOS/1 CHAT hi", received); assertTrue(closed)
        val rejected = RelayEndpoint.target("DL2ABC", "DL3ABC") { sent.add(it.toString(Charsets.UTF_8)) }
        var failure = ""; rejected.onIncomingOpen = { false }; rejected.onFail = { failure = it }
        rejected.onBytes(open)
        assertEquals("rejected", failure); assertTrue(rejected.isClosed)
        assertEquals(encodeFail(sid, "rejected") + "\n", sent.last())
    }
    @Test fun relayRoutesLongPathSortingAndRemoval() {
        val routes = MeshRoutes { 1000L }
        routes.onHello("GNOS/1 MESH H1 1 m +DL2ABC/3", "DL3ABC", true, "DL1ABC")
        routes.onHello("GNOS/1 MESH H1 2 m +DL2ABC/9", "DL4ABC", true, "DL1ABC")
        routes.onHello("GNOS/1 MESH H1 3 m +DL2ABC/9", "DL4ABC", true, "DL1ABC")
        val req = routes.startSearch("DL2ABC", "DL1ABC", force = true)!!
        val rid = req.split(' ')[4]
        routes.onMeshText("GNOS/1 MESH P1 DL1ABC DL1ABC $rid - DL5ABC,DL6ABC,DL7ABC,DL8ABC,DL2ABC", "DL5ABC", true, "DL1ABC")
        val long = listOf("DL5ABC", "DL6ABC", "DL7ABC", "DL8ABC").map { parseCall(it) }
        assertEquals(listOf(listOf(parseCall("DL4ABC")), listOf(parseCall("DL3ABC")), long), routes.relayCandidates("DL2ABC"))
        assertEquals(long, routes.relayCandidates("DL2ABC", "DL5ABC").first())
        assertEquals(2, routes.viaCandidates("DL2ABC").size)
        assertFalse(routes.isDirect("DL2ABC"))
        assertEquals(1, routes.removeRoute("DL2ABC", long))
        assertEquals(2, routes.relayCandidates("DL2ABC").size)
        routes.onHello("GNOS/1 MESH H1 4 m -", "DL2ABC", true, "DL1ABC")
        assertTrue(routes.isDirect("DL2ABC")); assertTrue(routes.relayCandidates("DL2ABC").isEmpty())
    }
}
