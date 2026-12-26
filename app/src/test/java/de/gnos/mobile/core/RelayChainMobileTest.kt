package de.gnos.mobile.core

import de.gnos.mobile.protocol.gnos.MeshRoutes
import de.gnos.mobile.protocol.gnos.RelayEndpoint
import de.gnos.mobile.protocol.gnos.encodeClose
import de.gnos.mobile.protocol.gnos.encodeOpen
import de.gnos.mobile.protocol.gnos.parseRelayLine
import de.gnos.mobile.protocol.parseCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayChainMobileTest {

    @Test
    fun meshRoutesFourNodeChainProvidesThreeRelayHopsAndNoViaOverTwo() {
        var now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL2XYZ-1", "DL1AAA-5", ttl = 6, now = now)
        assertNotNull(req)
        val rid = req!!.split(' ')[4]

        val rrep = "GNOS/1 MESH P1 DL1AAA-5 DL1AAA-5 $rid - DL4QB-2,DL3QB-3,DL4QB-4,DL2XYZ-1"
        assertTrue(routes.onMeshText(rrep, "DL4QB-2", direct = true, ownCall = "DL1AAA-5", now = now))

        val expectedHops = listOf("DL4QB-2", "DL3QB-3", "DL4QB-4").map { parseCall(it) }
        val relay = routes.relayCandidates("DL2XYZ-1", now = now)
        assertEquals(listOf(expectedHops), relay)
        assertEquals(3, relay.first().size)
        assertFalse(routes.isDirect("DL2XYZ-1", now = now))

        // Via-Kandidaten duerfen maximal 2 Zwischenknoten enthalten
        assertTrue(routes.viaCandidates("DL2XYZ-1", now = now).isEmpty())
        assertTrue(routes.viaFor("DL2XYZ-1", now = now).isEmpty())

        // Snapshot zeigt 4-Hop-Route ohne Via
        val snap = routes.snapshot(now = now)
        assertEquals(1, snap.size)
        assertEquals(4, snap[0].hops)
        assertTrue(snap[0].via.isEmpty())

        // TTL-Pruefung (DSR_TTL_MS = 900_000L)
        now = 1_000L + MeshRoutes.DSR_TTL_MS
        assertEquals(listOf(expectedHops), routes.relayCandidates("DL2XYZ-1", now = now))
        now += 1L
        assertTrue(routes.relayCandidates("DL2XYZ-1", now = now).isEmpty())
    }

    @Test
    fun meshRoutesRemoveRouteAndViaLimitWithMixedRoutes() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        // 2-Hop-HELLO-Route (1 Zwischenknoten)
        assertTrue(routes.onHello("GNOS/1 MESH H1 1 m +DL2XYZ-1/5", "DL8SRV-3", true, "DL1AAA-5", now))
        // 4-Hop-DSR-Route (3 Zwischenknoten)
        val req = routes.startSearch("DL2XYZ-1", "DL1AAA-5", ttl = 6, now = now, force = true)!!
        val rid = req.split(' ')[4]
        assertTrue(
            routes.onMeshText(
                "GNOS/1 MESH P1 DL1AAA-5 DL1AAA-5 $rid - DL4QB-2,DL3QB-3,DL4QB-4,DL2XYZ-1",
                "DL4QB-2",
                direct = true,
                ownCall = "DL1AAA-5",
                now = now,
            ),
        )

        val viaList = routes.viaCandidates("DL2XYZ-1", now = now)
        assertEquals(listOf(listOf(parseCall("DL8SRV-3"))), viaList)
        assertTrue(viaList.all { it.size <= 2 })

        val chainHops = listOf("DL4QB-2", "DL3QB-3", "DL4QB-4").map { parseCall(it) }
        assertEquals(
            listOf(listOf(parseCall("DL8SRV-3")), chainHops),
            routes.relayCandidates("DL2XYZ-1", now = now),
        )

        assertEquals(1, routes.removeRoute("DL2XYZ-1", chainHops))
        assertEquals(listOf(listOf(parseCall("DL8SRV-3"))), routes.relayCandidates("DL2XYZ-1", now = now))
        assertEquals(listOf(listOf(parseCall("DL8SRV-3"))), routes.viaCandidates("DL2XYZ-1", now = now))
    }

    @Test
    fun relayEndpointFourNodeChainOpenOkDataAndClose() {
        val sid = "a1b2c3d4"
        val hops = listOf("DL4QB-2", "DL3QB-3", "DL4QB-4")
        val callerOut = mutableListOf<String>()
        val targetOut = mutableListOf<String>()

        val caller = RelayEndpoint.caller(
            localCall = "DL1AAA-5",
            host = "DL4QB-2",
            target = "DL2XYZ-1",
            hops = hops,
            send = { callerOut.add(it.toString(Charsets.UTF_8)) },
            sid = sid,
        )
        val target = RelayEndpoint.target(
            localCall = "DL2XYZ-1",
            host = "DL4QB-4",
            send = { targetOut.add(it.toString(Charsets.UTF_8)) },
        )

        var callerReady = false
        var targetReady = false
        var callerReceived = ""
        var targetReceived = ""
        var targetClosed = false

        caller.onReady = { callerReady = true }
        caller.onData = { callerReceived = it }
        target.onIncomingOpen = { msg -> msg.dst == "DL2XYZ-1" && msg.hops.isEmpty() }
        target.onReady = { targetReady = true }
        target.onData = { targetReceived = it }
        target.onClose = { targetClosed = true }

        caller.startCaller()
        assertEquals(1, callerOut.size)
        val openLine = callerOut[0].trimEnd('\n')
        val parsedOpen = parseRelayLine(openLine)
        assertNotNull(parsedOpen)
        assertEquals("OPEN", parsedOpen!!.kind)
        assertEquals(4, parsedOpen.ttl)
        assertEquals(hops, parsedOpen.hops)
        assertEquals("DL1AAA-5", parsedOpen.src)
        assertEquals("DL2XYZ-1", parsedOpen.dst)

        // Nach 3 Zwischenknoten kommt beim 4. Knoten OPEN mit leerer Hop-Liste an
        val forwardedOpen = encodeOpen(sid, "DL1AAA-5", "DL2XYZ-1", emptyList()) + "\n"
        target.onBytes(forwardedOpen.toByteArray(Charsets.UTF_8))
        assertTrue(targetReady)
        assertTrue(target.isReady)
        assertEquals(1, targetOut.size)

        // OK zurueck an Caller
        caller.onBytes(targetOut[0].toByteArray(Charsets.UTF_8))
        assertTrue(callerReady)
        assertTrue(caller.isReady)

        // DATA hin und zurueck
        assertTrue(caller.sendLine("GNOS/1 CHAT hallo vierter knoten"))
        target.onBytes(callerOut.last().toByteArray(Charsets.UTF_8))
        assertEquals("GNOS/1 CHAT hallo vierter knoten", targetReceived)

        assertTrue(target.sendLine("GNOS/1 CHAT antwort vom vierten knoten"))
        caller.onBytes(targetOut.last().toByteArray(Charsets.UTF_8))
        assertEquals("GNOS/1 CHAT antwort vom vierten knoten", callerReceived)

        // CLOSE beendet
        caller.close()
        assertTrue(caller.isClosed)
        assertEquals(encodeClose(sid) + "\n", callerOut.last())
        target.onBytes(callerOut.last().toByteArray(Charsets.UTF_8))
        assertTrue(targetClosed)
        assertTrue(target.isClosed)
    }
}
