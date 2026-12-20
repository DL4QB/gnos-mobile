package de.gnos.mobile.radio

import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * p-persistenter CSMA-Controller nach Direwolf-Vorbild.
 * Wartet bis der Kanal frei ist, dann dwaitMs, danach p-persistent mit slottimeMs.
 */
class CsmaController(
    private val dwaitMs: Long = 450L,
    private val slottimeMs: Long = 200L,
    private val persist: Int = 35,
    private val pollIntervalMs: Long = 20L,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val random0To255: () -> Int = { Random.nextInt(256) }
) {
    init {
        require(dwaitMs >= 0L) { "dwaitMs darf nicht negativ sein" }
        require(slottimeMs >= 0L) { "slottimeMs darf nicht negativ sein" }
        require(persist in 0..255) { "persist muss zwischen 0 und 255 liegen" }
        require(pollIntervalMs > 0L) { "pollIntervalMs muss groesser als 0 sein" }
    }

    /**
     * Blockiert koroutinenfreundlich, bis ein Sendeschlitz frei ist.
     */
    suspend fun waitForTransmitSlot(isChannelBusy: () -> Boolean) {
        while (true) {
            while (isChannelBusy()) {
                delayFn(pollIntervalMs)
            }

            if (dwaitMs > 0L) {
                delayFn(dwaitMs)
            }
            if (isChannelBusy()) {
                continue
            }

            while (true) {
                val draw = random0To255().coerceIn(0, 255)
                if (draw <= persist) {
                    return
                }
                if (slottimeMs > 0L) {
                    delayFn(slottimeMs)
                }
                if (isChannelBusy()) {
                    break
                }
            }
        }
    }
}
