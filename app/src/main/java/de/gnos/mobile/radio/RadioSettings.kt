package de.gnos.mobile.radio

/**
 * Betriebsart fuer die PTT-Tastung ueber USB.
 */
enum class PttMode {
    /** Digirig Lite: VOX-Ton auf dem rechten Audiokanal. */
    TONE_VOX,

    /** IC-7100/IC-7300/IC-705: CI-V-Befehl ueber USB-Seriell. */
    CIV_SERIAL,

    /** Yaesu FT-991A: CAT auf Enhanced-Port, PTT ueber Standard-Port (DTR/RTS). */
    YAESU_SERIAL
}

/**
 * CI-V-Geraet. Bestimmt USB-Auswahl und Vorgabeadresse fuer die PTT.
 */
enum class CivDevice { IC7100, IC7300, IC705, IC9700 }

/**
 * Einstellungen fuer UKW-Modem, CSMA und PTT.
 */
data class RadioSettings(
    val pttMode: PttMode = PttMode.TONE_VOX,
    val dwaitMs: Long = 450L,
    val slottimeMs: Long = 200L,
    val persist: Int = 35,
    val txDelayMs: Int = 600,
    val txTailMs: Int = 100,
    val fx25: Int = 16,
    val rxLevelPercent: Int = 100,
    val amplitude: Int = 50,
    val toneFreqHz: Int = 2000,
    val toneAmplitudePercent: Int = 80,
    val civAddress: Int = 0x88,
    val civBaudRate: Int = 19200,
    val civDevice: CivDevice = CivDevice.IC7100
)
