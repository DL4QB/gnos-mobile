package de.gnos.mobile.ui

import de.gnos.mobile.core.MonitorEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class MonitorColorTest {

    private fun entry(
        tx: Boolean = false,
        source: String = "DL4QB-2",
        destination: String = "DL4QB-1",
        text: String = "",
    ) = MonitorEntry(
        timeMs = 1_700_000_000_000L,
        tx = tx,
        source = source,
        destination = destination,
        text = text,
    )

    @Test
    fun txFrameUsesTxColor() {
        assertEquals(MonitorLineKind.TX, classifyMonitorEntry(entry(tx = true, text = "I N(S)=0 N(R)=0 PID=F0 : hallo")))
    }

    @Test
    fun rxControlFramesUseCtlColor() {
        for (ctl in listOf("SABM P", "SABME P", "DISC P", "UA F", "DM F", "FRMR F")) {
            assertEquals(ctl, MonitorLineKind.RX_CTL, classifyMonitorEntry(entry(tx = false, text = ctl)))
        }
    }

    @Test
    fun rxDataAndUiFramesUseRespectiveColors() {
        assertEquals(MonitorLineKind.RX_DATA, classifyMonitorEntry(entry(tx = false, text = "I N(S)=1 N(R)=2 PID=F0 : test")))
        assertEquals(MonitorLineKind.RX_UI, classifyMonitorEntry(entry(tx = false, text = "UI PID=F0 : info")))
        assertEquals(MonitorLineKind.RX_SYS, classifyMonitorEntry(entry(tx = false, text = "RR N(R)=2")))
    }

    @Test
    fun broadcastAndBeaconUseBroadcastAndBeaconColors() {
        assertEquals(MonitorLineKind.BROADCAST, classifyMonitorEntry(entry(tx = false, text = "BROADCAST : Hallo Welt")))
        assertEquals(MonitorLineKind.BROADCAST, classifyMonitorEntry(entry(tx = true, destination = "CQ", text = "UI PID=F0 : Rundruf")))
        assertEquals(MonitorLineKind.BEACON, classifyMonitorEntry(entry(tx = false, text = "BEACON : Bake")))
        assertEquals(MonitorLineKind.BEACON, classifyMonitorEntry(entry(tx = true, destination = "BEACON", text = "UI PID=F0 : Rundruf")))
    }

    @Test
    fun meshAndErrorsUseMeshAndErrColors() {
        assertEquals(MonitorLineKind.MESH, classifyMonitorEntry(entry(tx = false, destination = "MESH", text = "UI : Node info")))
        assertEquals(MonitorLineKind.MESH_ERR, classifyMonitorEntry(entry(tx = false, destination = "MESH", text = "timeout waiting for route")))
        assertEquals(MonitorLineKind.ERR, classifyMonitorEntry(entry(tx = true, text = "NICHT GESENDET (Senden gesperrt) SABM P")))
        assertEquals(MonitorLineKind.ERR, classifyMonitorEntry(entry(tx = false, text = "connection failed")))
    }
}
