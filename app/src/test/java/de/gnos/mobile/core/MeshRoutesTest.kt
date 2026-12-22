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
}
