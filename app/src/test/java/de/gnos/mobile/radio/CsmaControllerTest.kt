package de.gnos.mobile.radio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CsmaControllerTest {

    @Test
    fun freierKanalWartetDwaitUndSendetSofortBeiTreffer() = runBlocking {
        var nowMs = 0L
        val controller = CsmaController(
            dwaitMs = 450L,
            slottimeMs = 200L,
            persist = 35,
            delayFn = { nowMs += it },
            random0To255 = { 10 } // <= 35 -> sofort senden
        )

        controller.waitForTransmitSlot { false }

        assertEquals(450L, nowMs)
    }

    @Test
    fun belegterKanalWartetBisFreiDannDwait() = runBlocking {
        var nowMs = 0L
        val controller = CsmaController(
            dwaitMs = 450L,
            slottimeMs = 200L,
            persist = 35,
            pollIntervalMs = 20L,
            delayFn = { nowMs += it },
            random0To255 = { 0 }
        )

        // Kanal ist bis 100 ms belegt, danach frei
        controller.waitForTransmitSlot { nowMs < 100L }

        assertEquals(550L, nowMs)
    }

    @Test
    fun pPersistentWartetSlottimeBisZufallPasst() = runBlocking {
        var nowMs = 0L
        val draws = ArrayDeque(listOf(200, 100, 35)) // erst beim 3. Zug <= 35
        val controller = CsmaController(
            dwaitMs = 450L,
            slottimeMs = 200L,
            persist = 35,
            delayFn = { nowMs += it },
            random0To255 = { draws.removeFirst() }
        )

        controller.waitForTransmitSlot { false }

        // 450 ms dwait + 2 * 200 ms slottime = 850 ms
        assertEquals(850L, nowMs)
    }

    @Test
    fun belegtNachSlottimeStartetVonVornMitDwait() = runBlocking {
        var nowMs = 0L
        val draws = ArrayDeque(listOf(200, 10))
        val controller = CsmaController(
            dwaitMs = 450L,
            slottimeMs = 200L,
            persist = 35,
            pollIntervalMs = 20L,
            delayFn = { nowMs += it },
            random0To255 = { draws.removeFirst() }
        )

        // Nach dem ersten slottime (650 ms) ist der Kanal bis 750 ms belegt
        controller.waitForTransmitSlot { nowMs in 600L..749L }

        // 450 (dwait) + 200 (slottime, now=650 -> belegt!) + 100 (5*20 poll) + 450 (dwait) = 1200 ms
        assertEquals(1200L, nowMs)
    }
}
