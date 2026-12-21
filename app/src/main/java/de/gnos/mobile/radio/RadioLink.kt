package de.gnos.mobile.radio

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Zustand einer Funk- oder Netzwerkschnittstelle.
 */
sealed interface LinkState {
    data object Closed : LinkState
    data object Opening : LinkState
    data object Ready : LinkState
    data class Error(val text: String) : LinkState
}

/**
 * Abstrakte Schnittstelle fuer den Austausch von AX.25-Rahmen (ohne FCS).
 */
interface RadioLink {
    /** Empfangene AX.25-Rahmen ohne FCS. */
    val received: Flow<ByteArray>

    /** Gemessene NF-Empfangspegel dekodierter Rahmen (Direwolf-Skala, ~50 optimal). */
    val rxLevels: Flow<Int> get() = emptyFlow()

    /** Kanal gerade belegt (nur Funk, DCD des Modems). */
    val channelBusy: Boolean get() = false

    /** Aktueller Verbindungszustand. */
    val state: StateFlow<LinkState>

    /** Oeffnet die Schnittstelle und startet den Empfang. */
    suspend fun open()

    /** Sendet alle uebergebenen Rahmen in einer gemeinsamen Aussendung. */
    suspend fun send(frames: List<ByteArray>): Boolean

    /** Aktualisiert NF-Empfangs- und Sendepegel im laufenden Betrieb (falls unterstuetzt). */
    fun updateAudioLevels(rxLevelPercent: Int, txLevelPercent: Int) {}

    /** Schliesst die Schnittstelle und gibt Ressourcen frei. */
    fun close()
}
