package de.gnos.mobile.core

import de.gnos.mobile.protocol.Address
import de.gnos.mobile.protocol.gnos.MeshNeighbor
import de.gnos.mobile.protocol.gnos.MeshRoutes
import de.gnos.mobile.protocol.parseCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshRoutesTest {

    private fun hello(src: String, items: String, flags: String = "m", seq: Int = 1): String =
        "GNOS/1 MESH H1 $seq $flags $items"

    @Test
    fun twoHopRouteAndBaseFallback() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        assertTrue(routes.onHello(hello("DF4QB-4", "+DL4QB-5/9,+DL1ABC/9"), "DF4QB-4", true, "DL1ABC-2"))
        assertEquals(listOf(parseCall("DF4QB-4")), routes.viaFor("DL4QB-5"))
        assertEquals(listOf(parseCall("DF4QB-4")), routes.viaFor("DL4QB"))
        assertEquals(listOf(parseCall("DF4QB-4")), routes.viaFor("DL4QB-0"))
        // Direkter Nachbar braucht keinen Digipeater
        assertEquals(emptyList<Address>(), routes.viaFor("DF4QB-4"))
        assertTrue(routes.isDirect("DF4QB-4"))
        assertTrue(!routes.isDirect("DL4QB-5"))
        // Fremde nicht-bidirektionale Eintraege werden nicht als Weg genutzt
        assertEquals(emptyList<Address>(), routes.viaFor("DL1ABC"))
    }

    @Test
    fun directRouteSuppressesAutomaticVia() {
        val routes = MeshRoutes { 1_000L }
        routes.onHello(hello("DF4QB-4", "+DL4QB-5/9"), "DF4QB-4", true, "DF4QB-6")
        assertEquals(listOf(parseCall("DF4QB-4")), routes.viaFor("DL4QB"))
        routes.onHello(hello("DL4QB-5", "-"), "DL4QB-5", true, "DF4QB-6")
        assertEquals(emptyList<Address>(), routes.viaFor("DL4QB"))
        assertTrue(routes.isDirect("DL4QB"))
    }

    @Test
    fun nonDirectAndOwnEntriesIgnored() {
        val routes = MeshRoutes { 1_000L }
        routes.onHello(hello("DF4QB-4", "+DL4QB-5/9"), "DF4QB-4", false, "DF4QB-6")
        assertEquals(emptyList<Address>(), routes.viaFor("DL4QB"))
        routes.onHello(hello("DF4QB-4", "+DF4QB-6/9,+DL4QB-5/9"), "DF4QB-4", true, "DF4QB-6")
        assertEquals(emptyList<Address>(), routes.viaFor("DF4QB"))
    }

    @Test
    fun alternativeRoutesSortedByQualityAndExpire() {
        var now = 1_000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL8SRV-3", "+DL4QB-5/3"), "DL8SRV-3", true, "DL1ABC")
        now = 2_000L
        routes.onHello(hello("DF4QB-4", "+DL4QB-5/9"), "DF4QB-4", true, "DL1ABC")
        assertEquals(
            listOf(listOf(parseCall("DF4QB-4")), listOf(parseCall("DL8SRV-3"))),
            routes.viaCandidates("DL4QB-5"),
        )
        // Nach Ablauf der Gültigkeit ist die ältere Route weg (700 s)
        now = 2_000L + 701_000L
        assertEquals(emptyList<List<Address>>(), routes.viaCandidates("DL4QB-5"))
    }

    @Test
    fun flagsIntervalExtendsValidity() {
        var now = 1_000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DF4QB-4", "+DL4QB-5/9", flags = "mvz"), "DF4QB-4", true, "DL1ABC")
        now += 1_000_000L
        assertEquals(listOf(parseCall("DF4QB-4")), routes.viaFor("DL4QB-5"))
    }

    @Test
    fun directNeighborsForOwnHelloOnlyDirectAndUnexpired() {
        var now = 1_000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL4QB-2", "+DL1ABC/9"), "DL4QB-2", true, "DF4QB-5")
        routes.onHello(hello("DF4QB-4", "+DL4QB-5/9"), "DF4QB-4", false, "DF4QB-5")
        assertEquals(listOf(MeshNeighbor("DL4QB-2", 9)), routes.directNeighbors())
        now += 701_000L
        assertTrue(routes.directNeighbors().isEmpty())
    }

    @Test
    fun dsrSearchBuildsRreqAndRrepAddsRouteViaForwarder() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL3QB-3", "DF4QB-5", ttl = 3, now = now)
        assertTrue(req != null)
        val match = Regex("^GNOS/1 MESH Q1 DF4QB-5 (\\d+) DL3QB-3 3 -$").find(req!!)
        assertTrue(match != null)
        val rid = match!!.groupValues[1]
        assertTrue(
            routes.onMeshText(
                "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid - DL4QB-2,DL3QB-3",
                "DL4QB-2",
                direct = true,
                ownCall = "DF4QB-5",
                now = now,
            ),
        )
        assertEquals(listOf(parseCall("DL4QB-2")), routes.viaFor("DL3QB-3", "DL4QB-2"))
        assertTrue(!routes.isDirect("DL3QB-3"))
        // Doppelte Suche direkt nacheinander wird vermieden
        assertTrue(routes.startSearch("DL3QB-3", "DF4QB-5", now = now) == null)
    }

    @Test
    fun dsrDirectRrepMarksTargetDirect() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL1ABC-7", "DF4QB-5", now = now)
        assertTrue(req != null)
        val rid = Regex("\\s(\\d+)\\s").find(req!!)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1ABC-7",
            "DL1ABC-7",
            direct = true,
            ownCall = "DF4QB-5",
            now = now,
        )
        assertTrue(routes.isDirect("DL1ABC-7"))
        assertEquals(emptyList<Address>(), routes.viaFor("DL1ABC-7"))
    }

    @Test
    fun multipleRrepsPreferForwarderAndDropDetour() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        // Kein direktes HELLO vom Forwarder (frischer App-Start): erst der RREP
        // ueber DL4QB-2 macht ihn als ersten Hop verfuegbar.
        val req = routes.startSearch("DL3QB", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        // DL1UDO-2 antwortet zuerst mit einem Umweg ueber DL4QB-2
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-2,DL3QB",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        // Danach kommt die kuerzere Antwort direkt vom Forwarder
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL4QB-2,DL3QB",
            "DL4QB-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2"))),
            routes.relayCandidates("DL3QB", preferVia = "DL4QB-2"),
        )
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2"))),
            routes.viaCandidates("DL3QB", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun onlyDetourRouteUsesDirectForwarderInsteadOfDetour() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL4QB-2", "-"), "DL4QB-2", true, "DF4QB-5")
        val req = routes.startSearch("DL3QB", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-2,DL3QB",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2"))),
            routes.relayCandidates("DL3QB", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun rrepsInReverseOrderPreferForwarder() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL3QB", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL4QB-2,DL3QB",
            "DL4QB-2", true, "DF4QB-5", now,
        )
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-2,DL3QB",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2"))),
            routes.relayCandidates("DL3QB", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun detourKeepsSuffixAfterDirectForwarder() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL4QB-2", "-"), "DL4QB-2", true, "DF4QB-5")
        val req = routes.startSearch("DL9XYZ", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-2,DL3QB-3,DL9XYZ",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2"), parseCall("DL3QB-3"))),
            routes.relayCandidates("DL9XYZ", preferVia = "DL4QB-2"),
        )
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2"), parseCall("DL3QB-3"))),
            routes.viaCandidates("DL9XYZ", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun targetForwarderWithoutDirectContactIsNotRelayedViaSelf() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL4QB-2", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-2",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL1UDO-2"))),
            routes.relayCandidates("DL4QB-2", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun expiredDirectForwarderMakesDetourUsableAgain() {
        var now = 1_000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL4QB-2", "-"), "DL4QB-2", true, "DF4QB-5")
        val req = routes.startSearch("DL3QB", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-2,DL3QB",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2"))),
            routes.relayCandidates("DL3QB", preferVia = "DL4QB-2"),
        )
        now += MeshRoutes.DEFAULT_TTL_MS + 1
        assertEquals(
            listOf(listOf(parseCall("DL1UDO-2"), parseCall("DL4QB-2"))),
            routes.relayCandidates("DL3QB", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun viaCandidatesIgnoresTooLongForwarderRouteForShortening() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL9XYZ", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        // Forwarder-Route mit drei Zwischenknoten: fuer Via (max. 2) zu lang.
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL4QB-2,DL2ABC,DL3ABC,DL9XYZ",
            "DL4QB-2", true, "DF4QB-5", now,
        )
        // Zulaessiger Umweg ueber den Forwarder (2 Zwischenknoten).
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-2,DL9XYZ",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL1UDO-2"), parseCall("DL4QB-2"))),
            routes.viaCandidates("DL9XYZ", preferVia = "DL4QB-2"),
        )
        // Relay (Limit 16) darf den Umweg auf [DL4QB-2] kuerzen.
        assertEquals(
            listOf(parseCall("DL4QB-2")),
            routes.relayCandidates("DL9XYZ", preferVia = "DL4QB-2").first(),
        )
    }

    @Test
    fun withoutForwarderRoutesRemainUnfiltered() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL3QB", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-2,DL3QB",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL4QB-2,DL3QB",
            "DL4QB-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2")), listOf(parseCall("DL1UDO-2"), parseCall("DL4QB-2"))),
            routes.relayCandidates("DL3QB"),
        )
    }

    @Test
    fun rrepWithLoopOrAfterSearchExpiryIsIgnored() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL3QB", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL4QB-2,DL4QB-2,DL3QB",
            "DL4QB-2", true, "DF4QB-5", now,
        )
        assertTrue(routes.relayCandidates("DL3QB", preferVia = "DL4QB-2").isEmpty())
        routes.prune(now + MeshRoutes.DSR_SEARCH_TTL_MS + 1)
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL4QB-2,DL3QB",
            "DL4QB-2", true, "DF4QB-5", now,
        )
        assertTrue(routes.relayCandidates("DL3QB", preferVia = "DL4QB-2").isEmpty())
    }

    @Test
    fun otherSsidOfSameBaseIsNotFilteredAsForwarderDetour() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL4QB-2", "-"), "DL4QB-2", true, "DF4QB-5")
        val req = routes.startSearch("DL3QB", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-4,DL3QB",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL1UDO-2"), parseCall("DL4QB-4"))),
            routes.relayCandidates("DL3QB", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun chatToForwarderItselfUsesDirectRouteNotRelayViaSelf() {
        val routes = MeshRoutes { 1_000L }
        routes.onHello(hello("DL4QB-2", "+DL3QB/9"), "DL4QB-2", true, "DF4QB-5")
        assertTrue(routes.isDirect("DL4QB-2"))
        assertTrue(routes.relayCandidates("DL4QB-2", preferVia = "DL4QB-2").isEmpty())
        assertTrue(routes.viaCandidates("DL4QB-2", preferVia = "DL4QB-2").isEmpty())
    }

    @Test
    fun detourRouteKeptWhenForwarderNotDirectlyHeard() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL3QB", "DF4QB-5", ttl = 6, now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid c DL1UDO-2,DL4QB-2,DL3QB",
            "DL1UDO-2", true, "DF4QB-5", now,
        )
        assertEquals(
            listOf(listOf(parseCall("DL1UDO-2"), parseCall("DL4QB-2"))),
            routes.relayCandidates("DL3QB", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun forwarderRoutePreferredWithoutTargetRouteOnlyWhenKnown() {
        // Direkter Forwarder allein erfindet keine Route zum Ziel;
        // sobald eine Route vorliegt, wird sie bei Forwarder-Hop bevorzugt.
        val routes = MeshRoutes { 1_000L }
        routes.onHello(hello("DL4QB-2", "-"), "DL4QB-2", true, "DF4QB-5")
        assertTrue(routes.relayCandidates("DL3QB", preferVia = "DL4QB-2").isEmpty())
        routes.onHello(hello("DL8SRV-3", "+DL3QB/9"), "DL8SRV-3", true, "DF4QB-5")
        routes.onHello(hello("DL4QB-2", "+DL3QB/9"), "DL4QB-2", true, "DF4QB-5")
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2")), listOf(parseCall("DL8SRV-3"))),
            routes.relayCandidates("DL3QB", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun dsrIgnoresRrepForOtherStation() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        val req = routes.startSearch("DL3QB-3", "DF4QB-5", now = now)!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText(
            "GNOS/1 MESH P1 DL1XYZ DF4QB-5 $rid - DL4QB-2,DL3QB-3",
            "DL4QB-2",
            direct = true,
            ownCall = "DF4QB-5",
            now = now,
        )
        assertEquals(emptyList<Address>(), routes.viaFor("DL3QB-3"))
    }

    @Test
    fun forwarderIsPreferredOverOtherGateways() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL8SRV-3", "+DL4QB-5/9"), "DL8SRV-3", true, "DF4QB-5")
        routes.onHello(hello("DL4QB-2", "+DL4QB-5/3"), "DL4QB-2", true, "DF4QB-5")
        assertEquals(
            listOf(listOf(parseCall("DL8SRV-3")), listOf(parseCall("DL4QB-2"))),
            routes.viaCandidates("DL4QB-5"),
        )
        assertEquals(
            listOf(listOf(parseCall("DL4QB-2")), listOf(parseCall("DL8SRV-3"))),
            routes.viaCandidates("DL4QB-5", preferVia = "DL4QB-2"),
        )
    }

    @Test
    fun removeRouteAndForcedSearch() {
        val now = 1_000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL4QB-2", "+DL4QB-5/9"), "DL4QB-2", true, "DF4QB-6")
        assertEquals(listOf(parseCall("DL4QB-2")), routes.viaFor("DL4QB-5", "DL4QB-2"))
        // Ohne force keine Suche, solange eine Route bekannt ist
        assertTrue(routes.startSearch("DL4QB-5", "DF4QB-6", now = now) == null)
        assertEquals(1, routes.removeRoute("DL4QB-5", listOf(parseCall("DL4QB-2"))))
        assertTrue(routes.viaCandidates("DL4QB-5").isEmpty())
        val forced = routes.startSearch(
            "DL4QB-5", "DF4QB-6", ttl = 6, now = now, force = true,
        )
        assertTrue(forced != null)
        assertTrue(Regex("^GNOS/1 MESH Q1 DF4QB-6 \\d+ DL4QB-5 6 -$").matches(forced!!))
    }
    @Test
    fun topologyContainsNeighborsAndFullPathsAndExpires() {
        var now = 1000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL4QB-2", "+DF4QB-5/7,+DL3QB-3/8"), "DL4QB-2", true, "DF4QB-5")
        val first = routes.topologySnapshot()
        assertEquals(1, first.neighbors.size)
        assertTrue(first.neighbors.single().bidir)
        assertEquals(7, first.neighbors.single().quality)
        assertEquals(listOf("DL4QB-2", "DL3QB-3"), first.routes.first { it.dest == "DL3QB-3" }.path)
        val req = routes.startSearch("DL9XYZ", "DF4QB-5")!!
        val rid = Regex("\\s(\\d+)\\s").find(req)!!.groupValues[1]
        routes.onMeshText("GNOS/1 MESH P1 DF4QB-5 DF4QB-5 $rid - DL4QB-2,DL2ABC,DL3ABC,DL9XYZ", "DL4QB-2", true, "DF4QB-5")
        assertEquals(listOf("DL4QB-2", "DL2ABC", "DL3ABC", "DL9XYZ"), routes.topologySnapshot().routes.first { it.dest == "DL9XYZ" }.path)
        now += MeshRoutes.DSR_TTL_MS + 1
        assertTrue(routes.topologySnapshot().neighbors.isEmpty())
        assertTrue(routes.topologySnapshot().routes.isEmpty())
    }

    @Test
    fun removedPathRecordsOnlyDirectDownLinksAndExpires() {
        var now = 1000L
        val routes = MeshRoutes { now }
        routes.onHello(hello("DL4QB-2", "+DL3QB-3/8"), "DL4QB-2", true, "DF4QB-5")
        // Ein mehrstuftiger Ausfall belegt keine einzelne gesperrte Kante.
        assertEquals(1, routes.removeRoute("DL3QB-3", listOf(parseCall("DL4QB-2")), "DF4QB-5"))
        var view = routes.topologySnapshot()
        assertTrue(view.routes.none { it.dest == "DL3QB-3" })
        assertTrue(view.downLinks.isEmpty())
        // Ein direkter Link ist dagegen eindeutig als ausgefallen bekannt.
        assertEquals(1, routes.removeRoute("DL4QB-2", emptyList(), "DF4QB-5"))
        view = routes.topologySnapshot()
        assertEquals(setOf("DF4QB-5", "DL4QB-2"), view.downLinks.single().let { setOf(it.a, it.b) })
        now += MeshRoutes.DOWN_LINK_TTL_MS
        routes.prune()
        assertTrue(routes.topologySnapshot().downLinks.isEmpty())
    }

}
