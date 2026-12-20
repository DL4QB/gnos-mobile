package de.gnos.mobile.protocol.gnos

import de.gnos.mobile.protocol.BcResult
import de.gnos.mobile.protocol.bcCheck
import de.gnos.mobile.protocol.bcSign

/**
 * Rundruf (GNOS/1 BROADCAST): UI-Zeile bauen und empfangene Zeilen auswerten.
 *
 * Das Format entspricht gnos_ng/app.py cmd_broadcast bzw. _handle_ui_text;
 * die Pruefziffer kommt aus gnos_ng/bccheck.py (siehe BcCheck.kt).
 */
object Broadcast {

    /** Ausgewerteter Rundruf. */
    data class Info(
        val call: String,
        val text: String,
        val prio: Boolean,
        val check: BcResult,
    )

    /**
     * Rundruf-Zeile bauen: "GNOS/1 BROADCAST <call> <text mit Pruefziffer>".
     * Ein "[prio] "-Praefix im Text oder [prio] schalten die Prioritaet ein.
     */
    fun info(call: String, text: String, prio: Boolean = false): String {
        var msg = text.trim()
        var p = prio
        if (msg.take(7).lowercase() == "[prio] ") {
            p = true
            msg = msg.substring(7).trimStart()
        }
        val wire = bcSign(call, if (p) "[PRIO] $msg" else msg)
        return "GNOS/1 BROADCAST $call $wire"
    }

    /**
     * Empfangene Rundruf-Zeile auswerten.
     *
     * Liefert null, wenn die Zeile kein Rundruf ist, eine falsche Pruefziffer
     * traegt (verwerfen) oder keinen Text enthaelt.  [fallbackCall] wird als
     * Absender verwendet, wenn die Zeile kein Rufzeichen nennt.
     */
    fun parse(line: String, fallbackCall: String = ""): Info? {
        val t = line.trim()
        if (!t.startsWith("GNOS/1 BROADCAST")) return null
        val rest = t.substring(16).trim()
        val sp = rest.indexOf(' ')
        var call = if (sp < 0) rest else rest.substring(0, sp)
        val rawMsg = if (sp < 0) "" else rest.substring(sp + 1)
        if (call.isEmpty()) call = fallbackCall
        call = call.uppercase()
        val (check, msg) = bcCheck(call, rawMsg)
        if (check == BcResult.BAD) return null
        val prio = msg.take(7).lowercase() == "[prio] "
        val clean = if (prio) msg.substring(7).trimStart() else msg
        if (clean.isEmpty()) return null
        return Info(call, clean, prio, check)
    }
}
