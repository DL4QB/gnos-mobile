package de.gnos.mobile.core

import android.content.Context
import de.gnos.mobile.radio.AudioModemLink
import de.gnos.mobile.radio.CivDevice
import de.gnos.mobile.radio.HamnetLink
import de.gnos.mobile.radio.PttMode
import de.gnos.mobile.radio.Yaesu991aPtt
import de.gnos.mobile.radio.RadioLink
import de.gnos.mobile.radio.RadioService
import de.gnos.mobile.radio.RadioSettings

/**
 * Zentrale Bezugsquelle fuer die GnosCore-Instanz.
 */
object CoreProvider {
    @Volatile
    private var instance: GnosCore? = null

    @Volatile
    private var foreground: Boolean = false

    fun setForeground(active: Boolean) {
        foreground = active
    }

    fun get(context: Context): GnosCore {
        return instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }
    }

    private fun create(app: Context): GnosCore = RealCore(
        store = Store(app.filesDir),
        links = { settings -> createLink(app, settings) },
        keepAlive = object : KeepAlive {
            override fun start(microphone: Boolean, text: String) = RadioService.start(app, microphone, text)
            override fun update(text: String) = RadioService.update(app, text)
            override fun stop() = RadioService.stop(app)
        },
        notifier = { title, text -> RadioService.notifyPost(app, title, text) },
        tone = { kind -> MessageTonePlayer.play(app, kind) },
        isForeground = { foreground },
    )

    private fun createLink(app: Context, settings: AppSettings): RadioLink {
        if (settings.interfaceType == InterfaceType.HAMNET) {
            return HamnetLink(
                host = settings.hamnetHost.trim(),
                port = settings.hamnetPort,
                call = settings.callsign,
                secret = settings.hamnetKey.trim(),
            )
        }
        val mode = when {
            settings.interfaceType.usesYaesuCat() -> PttMode.YAESU_SERIAL
            settings.interfaceType.usesCiv() -> PttMode.CIV_SERIAL
            else -> PttMode.TONE_VOX
        }
        return AudioModemLink(
            app,
            RadioSettings(
                pttMode = mode,
                txDelayMs = settings.txDelayMs,
                rxLevelPercent = settings.rxLevelPercent,
                amplitude = settings.txLevelPercent,
                civAddress = settings.civAddress,
                civBaudRate = settings.civBaud,
                civDevice = settings.interfaceType.toCivDevice(),
            ),
        )
    }

    private fun InterfaceType.toCivDevice(): CivDevice = when (this) {
        InterfaceType.IC7100 -> CivDevice.IC7100
        InterfaceType.IC7300 -> CivDevice.IC7300
        InterfaceType.IC705 -> CivDevice.IC705
        InterfaceType.IC9700 -> CivDevice.IC9700
        else -> CivDevice.IC7100
    }
}
