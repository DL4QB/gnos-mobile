package de.gnos.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import android.widget.Toast
import de.gnos.mobile.BuildConfig
import de.gnos.mobile.core.AppLog
import de.gnos.mobile.core.AppSettings
import de.gnos.mobile.core.AprsFormat
import de.gnos.mobile.core.InterfaceType
import de.gnos.mobile.core.RxLevelInfo
import de.gnos.mobile.core.RxLevelStatus
import de.gnos.mobile.core.defaultCivAddress
import de.gnos.mobile.core.defaultSerialBaud
import de.gnos.mobile.core.isRadio
import de.gnos.mobile.core.usesCiv
import de.gnos.mobile.core.usesSerialPtt
import de.gnos.mobile.core.usesYaesuCat
import de.gnos.mobile.core.toCivDevice
import de.gnos.mobile.radio.IcomMenu
import de.gnos.mobile.radio.IcomMenuStatus
import de.gnos.mobile.radio.RadioService
import de.gnos.mobile.update.Updater
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    currentSettings: AppSettings,
    rxLevel: RxLevelInfo = RxLevelInfo(),
    onPreviewRxLevel: (Int) -> Unit = {},
    onSave: (AppSettings) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val hasSavedCallsign = currentSettings.callsign.isNotBlank()
    val handleCancel = {
        onPreviewRxLevel(currentSettings.rxLevelPercent)
        onClose()
    }

    if (hasSavedCallsign) {
        BackHandler(onBack = handleCancel)
    }

    var callsign by rememberSaveable { mutableStateOf(currentSettings.callsign) }
    var forwarder by rememberSaveable { mutableStateOf(currentSettings.forwarder) }
    var forwarderPath by rememberSaveable { mutableStateOf(currentSettings.forwarderPath) }
    var interfaceName by rememberSaveable { mutableStateOf(currentSettings.interfaceType.name) }
    var txAllowed by rememberSaveable { mutableStateOf(currentSettings.txAllowed) }
    var notifyBroadcasts by rememberSaveable { mutableStateOf(currentSettings.notifyBroadcasts) }
    var notifySounds by rememberSaveable { mutableStateOf(currentSettings.notifySounds) }
    var updateCheck by rememberSaveable { mutableStateOf(currentSettings.updateCheck) }
    var chatRelay by rememberSaveable { mutableStateOf(currentSettings.chatRelay) }
    val updateState by Updater.state.collectAsState()
    var rxLevelPercent by rememberSaveable { mutableIntStateOf(currentSettings.rxLevelPercent) }
    var txLevelPercent by rememberSaveable { mutableIntStateOf(currentSettings.txLevelPercent) }
    var txDelayText by rememberSaveable { mutableStateOf(currentSettings.txDelayMs.toString()) }
    var civBaudText by rememberSaveable { mutableStateOf(currentSettings.civBaud.toString()) }
    var civAddressText by rememberSaveable {
        mutableStateOf(currentSettings.civAddress.toString(16).uppercase().padStart(2, '0'))
    }
    var hamnetHost by rememberSaveable { mutableStateOf(currentSettings.hamnetHost) }
    var hamnetPortText by rememberSaveable { mutableStateOf(currentSettings.hamnetPort.toString()) }
    val hamnetKeyState = rememberTextFieldState(initialText = currentSettings.hamnetKey)
    var showHamnetKey by rememberSaveable { mutableStateOf(false) }
    var aprsPasscode by rememberSaveable { mutableStateOf(currentSettings.aprsPasscode) }
    var aprsAutoSend by rememberSaveable { mutableStateOf(currentSettings.aprsAutoSend) }
    val locationPermissionRequester = rememberLocationPermissionRequester()
    val scope = rememberCoroutineScope()
    var radioCheckBusy by rememberSaveable { mutableStateOf(false) }
    var radioCheckText by rememberSaveable { mutableStateOf("") }
    var radioCheckNeedsFix by rememberSaveable { mutableStateOf(false) }
    var radioCheckError by rememberSaveable { mutableStateOf(false) }
    var radioCheckKey by rememberSaveable { mutableStateOf("") }

    val rxSliderState = rememberSliderState(
        value = rxLevelPercent.toFloat(),
        trackRange = 1f..200f,
    )

    val sliderState = rememberSliderState(
        value = txLevelPercent.toFloat(),
        trackRange = 1f..100f,
    )

    val selectedInterface = InterfaceType.entries.firstOrNull { it.name == interfaceName }
        ?: InterfaceType.HAMNET

    val normCall = normalizeCallsign(callsign)
    // SSID -7 ist der Mail-Eingang und als eigenes Rufzeichen nicht waehlbar
    val ssidReserved = normCall.endsWith("-7")
    val callValid = normCall.isNotEmpty() && isValidCallsign(normCall) && !ssidReserved
    val normFwd = normalizeCallsign(forwarder)
    val fwdValid = normFwd.isEmpty() || isValidCallsign(normFwd)
    val parsedFwdPath = parseDigiPath(forwarderPath)
    val fwdPathValid = parsedFwdPath != null

    val txDelayVal = txDelayText.trim().toIntOrNull()
    val txDelayValid = !selectedInterface.isRadio() || (txDelayVal != null && txDelayVal in 0..5000)

    val civBaudVal = civBaudText.trim().toIntOrNull()
    val civBaudValid = !selectedInterface.usesSerialPtt() || (civBaudVal != null && civBaudVal in 300..115200)

    val civAddressVal = parseHexByte(civAddressText)
    val civAddrValid = !selectedInterface.usesCiv() || civAddressVal != null
    val radioKey = "${selectedInterface.name}|${civAddressText.trim()}|${civBaudText.trim()}"
    val runRadioCheck: (Boolean) -> Unit = { fix ->
        val addr = civAddressVal
        val baud = civBaudVal
        if (addr != null && baud != null && !radioCheckBusy) {
            radioCheckBusy = true
            radioCheckKey = radioKey
            radioCheckText = ""
            radioCheckNeedsFix = false
            radioCheckError = false
            scope.launch {
                AppLog.info(
                    "Icom",
                    "Menüprüfung gestartet: ${selectedInterface.name} Adresse=${"%02X".format(addr)} Baud=$baud fix=$fix",
                )
                try {
                    val device = selectedInterface.toCivDevice()
                    val status = if (fix) {
                        IcomMenu.fix(context.applicationContext, device, addr, baud)
                    } else {
                        IcomMenu.read(context.applicationContext, device, addr, baud)
                    }
                    radioCheckNeedsFix = status.needsFix
                    radioCheckError = false
                    radioCheckText = icomMenuText(status)
                    AppLog.info(
                        "Icom",
                        "Menüprüfung: ${status.spec.model} DATA MOD=${status.dataMod} USB SEND=${status.usbSend} " +
                            "DATA_OK=${status.dataModOk} SEND_OK=${status.usbSendOk}",
                    )
                } catch (e: Exception) {
                    radioCheckNeedsFix = false
                    radioCheckError = true
                    radioCheckText = "Funkgerät nicht erreichbar: ${e.message ?: e.javaClass.simpleName}"
                    AppLog.info("Icom", "Menüprüfung fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    radioCheckBusy = false
                }
            }
        }
    }

    val hamnetPortVal = hamnetPortText.trim().toIntOrNull()
    val hamnetValid = selectedInterface != InterfaceType.HAMNET ||
        (hamnetHost.trim().isNotEmpty() && hamnetPortVal != null && hamnetPortVal in 1..65535)

    val aprsPasscodeTrim = aprsPasscode.trim()
    val aprsPasscodeValid = aprsPasscodeTrim.isEmpty() || AprsFormat.isValidPasscode(aprsPasscodeTrim)
    val aprsAutoValid = !aprsAutoSend ||
        (callValid && AprsFormat.isValidPasscode(aprsPasscodeTrim))

    val allValid = callValid && fwdValid && fwdPathValid && txDelayValid && civBaudValid &&
        civAddrValid && hamnetValid && aprsPasscodeValid && aprsAutoValid

    Column(modifier = modifier.fillMaxSize()) {
        Text(
            text = "Einstellungen",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = HudAccent,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        if (!hasSavedCallsign) {
            Text(
                text = "Bitte zuerst ein eigenes Rufzeichen eintragen. Ohne Rufzeichen ist Verbinden gesperrt.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        OutlinedTextField(
            value = callsign,
            onValueChange = { callsign = it.uppercase() },
            label = { Text("Eigenes Rufzeichen (mit SSID)") },
            placeholder = { Text("z. B. DL1ABC oder DL1ABC-1") },
            isError = !callValid,
            supportingText = if (!callValid) {
                { Text(if (ssidReserved) "-7 ist für die Mail reserviert, bitte eine andere SSID" else "3–6 Zeichen (A–Z, 0–9), optional -0 bis -15") }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = forwarder,
            onValueChange = { forwarder = it.uppercase() },
            label = { Text("Mail-Forwarder") },
            isError = !fwdValid,
            supportingText = if (!fwdValid) {
                { Text("3–6 Zeichen (A–Z, 0–9), optional -0 bis -15") }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = forwarderPath,
            onValueChange = { forwarderPath = it.uppercase() },
            label = { Text("Weg zum Forwarder (optional, max. 2 Rufzeichen)") },
            placeholder = { Text("z. B. DB0AAA, DB0BBB-1") },
            isError = !fwdPathValid,
            supportingText = if (!fwdPathValid) {
                { Text("0 bis 2 gültige Rufzeichen, durch Komma getrennt") }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = "Schnittstelle",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            InterfaceType.entries.forEach { type ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = selectedInterface == type,
                            onClick = {
                                if (interfaceName != type.name) {
                                    interfaceName = type.name
                                    // Adressfeld auf die Vorgabe des Geraets setzen (danach frei aenderbar)
                                    civAddressText = type.defaultCivAddress()
                                        .toString(16).uppercase().padStart(2, '0')
                                    civBaudText = type.defaultSerialBaud().toString()
                                }
                            },
                            role = Role.RadioButton,
                        )
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = selectedInterface == type,
                        onClick = null,
                    )
                    Text(
                        text = interfaceLabel(type),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Senden über Funk erlauben",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "Aus = nur Empfang",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = txAllowed,
                onCheckedChange = { txAllowed = it },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Benachrichtigungen (Post, Chat, Rundruf, Convers)",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = notifyBroadcasts,
                onCheckedChange = { notifyBroadcasts = it },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Töne bei neuen Nachrichten",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "Dezent und je Nachrichtenart verschieden (Chat, Rundruf, Convers, Post)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = notifySounds && notifyBroadcasts,
                onCheckedChange = { notifySounds = it },
                enabled = notifyBroadcasts,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Relay (Knotenkette)",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "1:1-Chat über mehrere Knoten: erst Relay versuchen (Zwischenknoten unsichtbar), sonst automatisch bisheriger Digipeater-Weg. Standard an.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = chatRelay,
                onCheckedChange = { chatRelay = it },
            )
        }

        if (selectedInterface == InterfaceType.DIGIRIG) {
            Text(
                text = "Bitte \"Nicht stören\" einschalten: Systemtöne auf dem USB-Audio " +
                    "können den Sender tasten.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (selectedInterface == InterfaceType.IC7300) {
            Text(
                text = "nur KW/6 m/4 m, kein 2 m",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (selectedInterface == InterfaceType.IC7300 || selectedInterface == InterfaceType.IC705 ||
            selectedInterface == InterfaceType.IC9700
        ) {
            Text(
                text = "nicht am Gerät erprobt",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (selectedInterface == InterfaceType.IC9700) {
            Text(
                text = "IC-9700: 19200 Bd, CI-V-Adresse A2; DATA MOD und USB SEND lassen sich oben per CI-V prüfen und setzen (DATA MOD = USB, USB SEND = USB (B) DTR).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (selectedInterface == InterfaceType.YAESU991A) {
            Text(
                text = "FT-991A: CAT 4800 Bd (Enhanced-Port), PTT über Standard-Port (DTR/RTS), am Gerät Datenmodus z. B. DATA-USB wählen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (selectedInterface.isRadio()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "NF-Empfangspegel: $rxLevelPercent %",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    state = rxSliderState,
                    onValueChange = {
                        rxSliderState.value = it
                        val next = it.roundToInt().coerceIn(1, 200)
                        if (next != rxLevelPercent) {
                            rxLevelPercent = next
                            onPreviewRxLevel(next)
                        }
                    },
                )
                Text(
                    text = rxLevelSummaryText(rxLevel),
                    style = MaterialTheme.typography.bodySmall,
                    color = when (rxLevel.status) {
                        RxLevelStatus.CLIP, RxLevelStatus.LOW -> MaterialTheme.colorScheme.error
                        RxLevelStatus.HIGH -> MaterialTheme.colorScheme.tertiary
                        RxLevelStatus.OK -> MaterialTheme.colorScheme.primary
                        RxLevelStatus.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "NF-Sendepegel: $txLevelPercent %",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    state = sliderState,
                    onValueChange = {
                        sliderState.value = it
                        txLevelPercent = it.roundToInt().coerceIn(1, 100)
                    },
                )
            }

            OutlinedTextField(
                value = txDelayText,
                onValueChange = { txDelayText = it },
                label = { Text("TX-Delay (ms)") },
                isError = !txDelayValid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (selectedInterface.usesSerialPtt()) {
            OutlinedTextField(
                value = civBaudText,
                onValueChange = { civBaudText = it },
                label = { Text(if (selectedInterface.usesYaesuCat()) "CAT-Baudrate (FT-991A: 4800)" else "CI-V-Baudrate") },
                isError = !civBaudValid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (selectedInterface.usesCiv()) {
                OutlinedTextField(
                    value = civAddressText,
                    onValueChange = { civAddressText = it.uppercase() },
                    label = { Text("CI-V-Adresse (Hex, z. B. 88)") },
                    isError = !civAddrValid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (selectedInterface.usesCiv()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Funkgerät prüfen (CI-V)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedButton(
                    onClick = { runRadioCheck(false) },
                    enabled = !radioCheckBusy && civAddrValid && civBaudValid,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (radioCheckBusy) "Prüfe Funkgerät …" else "DATA MOD / USB SEND prüfen")
                }
                if (radioCheckKey == radioKey && radioCheckText.isNotEmpty()) {
                    Text(
                        text = radioCheckText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (radioCheckError || radioCheckNeedsFix) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }
                if (radioCheckKey == radioKey && radioCheckNeedsFix && !radioCheckBusy) {
                    Button(
                        onClick = { runRadioCheck(true) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Per CI-V auf USB stellen")
                    }
                }
                Text(
                    text = "Das Funkgerät muss per USB angeschlossen sein; bei offener Verbindung vorher trennen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (selectedInterface == InterfaceType.HAMNET) {
            OutlinedTextField(
                value = hamnetHost,
                onValueChange = { hamnetHost = it },
                label = { Text("HAMNET-Host") },
                isError = hamnetHost.trim().isEmpty(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = hamnetPortText,
                onValueChange = { hamnetPortText = it },
                label = { Text("HAMNET-Port") },
                isError = hamnetPortVal == null || hamnetPortVal !in 1..65535,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedSecureTextField(
                state = hamnetKeyState,
                label = { Text("HAMNET-Schlüssel") },
                textObfuscationMode = if (showHamnetKey) {
                    TextObfuscationMode.Visible
                } else {
                    TextObfuscationMode.Hidden
                },
                trailingIcon = {
                    TextButton(onClick = { showHamnetKey = !showHamnetKey }) {
                        Text(if (showHamnetKey) "Verbergen" else "Zeigen")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        HorizontalDivider()

        Text(
            text = "APRS",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        OutlinedTextField(
            value = aprsPasscode,
            onValueChange = { aprsPasscode = it.trim() },
            label = { Text("APRS-Passcode (für eigenes Rufzeichen)") },
            placeholder = { Text("z. B. 16885") },
            isError = !aprsPasscodeValid,
            supportingText = {
                Text(
                    if (!aprsPasscodeValid) {
                        "1–5 Ziffern, 0–32767"
                    } else {
                        "Wird für die Anmeldung an den APRS-Servern benötigt."
                    }
                )
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "GPS-Position alle 5 Minuten an APRS senden",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "Nur an die APRS-Server, kein Rundruf.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = aprsAutoSend,
                onCheckedChange = { wanted ->
                    if (!wanted) {
                        aprsAutoSend = false
                    } else if (!callValid) {
                        Toast.makeText(
                            context,
                            "Bitte zuerst ein gültiges Rufzeichen eintragen.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else if (!AprsFormat.isValidPasscode(aprsPasscodeTrim)) {
                        Toast.makeText(
                            context,
                            "Bitte zuerst den APRS-Passcode eintragen.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        locationPermissionRequester { granted ->
                            if (granted) {
                                aprsAutoSend = true
                            } else {
                                Toast.makeText(
                                    context,
                                    "Standortberechtigung wird für APRS benötigt.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                },
            )
        }
        if (!aprsAutoValid) {
            Text(
                text = "Für die automatische APRS-Position sind Rufzeichen und Passcode nötig.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        HorizontalDivider()

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                onClick = { RadioService.openBatteryOptimizationDialog(context) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Akku-Optimierung abschalten")
            }
            Text(
                text = "Empfohlen, damit Android den Funkdienst im Hintergrund nicht beendet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(4.dp))

        HorizontalDivider()

        Text(
            text = "Programm",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Version ${Updater.installedVersionName(context)}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!BuildConfig.PLAY_BUILD) {
            OutlinedButton(
                onClick = { Updater.checkNow(context) },
                enabled = !updateState.checking && !updateState.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Nach neuer Version suchen")
            }
            val checkStatusText = when {
                updateState.checking -> "Suche nach neuer Version …"
                else -> updateState.settingsResult
            }
            if (!checkStatusText.isNullOrBlank()) {
                Text(
                    text = checkStatusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Beim Öffnen nach neuen Versionen suchen",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                )
                Switch(
                    checked = updateCheck,
                    onCheckedChange = { updateCheck = it },
                )
            }
        }

        Spacer(Modifier.height(4.dp))
        HorizontalDivider()

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                onClick = {
                    AppLog.init(context)
                    AppLog.info("UI", "Debug-Protokoll teilen geklickt")
                    val text = AppLog.readText().ifBlank { "(Protokoll ist leer)\n" }
                    val version = Updater.installedVersionName(context)
                    val ok = shareBytes(
                        context,
                        "gnos-mobile-log-$version.txt",
                        data = text.toByteArray(Charsets.UTF_8),
                    )
                    if (!ok) {
                        Toast.makeText(
                            context,
                            "Protokoll konnte nicht geteilt werden.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Debug-Protokoll teilen")
            }
            Text(
                text = "Hilft bei der Fehlersuche, z. B. bei Update-Problemen. Das Protokoll bleibt auf dem Gerät und wird nur beim Teilen weitergegeben.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

            Spacer(Modifier.height(4.dp))
        }
        Surface(
            color = HudCard,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = HudBorder.copy(alpha = 0.7f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasSavedCallsign) {
                        OutlinedButton(
                            onClick = handleCancel,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text("Abbrechen", maxLines = 1, softWrap = false)
                        }
                    }
                    Button(
                        enabled = allValid,
                        onClick = {
                            onSave(
                                AppSettings(
                                    callsign = normCall,
                                    forwarder = normFwd.ifEmpty { currentSettings.forwarder },
                                    forwarderPath = parsedFwdPath?.joinToString(",") ?: "",
                                    interfaceType = selectedInterface,
                                    txAllowed = txAllowed,
                                    notifyBroadcasts = notifyBroadcasts,
                                    notifySounds = notifySounds,
                                    beaconEnabled = true,
                                    updateCheck = updateCheck,
                                    chatRelay = chatRelay,
                                    rxLevelPercent = rxLevelPercent.coerceIn(1, 200),
                                    txLevelPercent = txLevelPercent.coerceIn(1, 100),
                                    txDelayMs = txDelayVal ?: currentSettings.txDelayMs,
                                    civBaud = civBaudVal ?: currentSettings.civBaud,
                                    civAddress = civAddressVal ?: currentSettings.civAddress,
                                    hamnetHost = hamnetHost.trim(),
                                    hamnetPort = hamnetPortVal ?: currentSettings.hamnetPort,
                                    hamnetKey = hamnetKeyState.text.toString(),
                                    aprsPasscode = aprsPasscodeTrim,
                                    aprsAutoSend = aprsAutoSend,
                                )
                            )
                            onClose()
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("Speichern", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

internal fun rxLevelSummaryText(rxLevel: RxLevelInfo): String {
    val stats = "letztes ${rxLevel.last}, Median ${rxLevel.median}, Max ${rxLevel.max}"
    return when (rxLevel.status) {
        RxLevelStatus.NONE -> "Gemessen: noch keine Pakete empfangen (Ziel ~50)"
        RxLevelStatus.LOW -> "Gemessen: zu leise – Empfang höher stellen ($stats)"
        RxLevelStatus.OK -> "Gemessen: Pegel gut ($stats)"
        RxLevelStatus.HIGH -> "Gemessen: recht hoch – Empfang etwas senken ($stats)"
        RxLevelStatus.CLIP -> "Gemessen: übersteuert – Empfang senken ($stats)"
    }
}

private fun icomMenuText(status: IcomMenuStatus): String {
    val lines = mutableListOf<String>()
    lines += if (status.dataModOk) {
        "DATA MOD = USB (ok)"
    } else {
        "DATA MOD ist nicht USB (Wert ${status.dataMod})."
    }
    if (status.spec.usbSend != null) {
        val label = IcomMenu.usbSendLabel(status.spec, status.usbSend)
        lines += if (status.usbSendOk) {
            "USB SEND = $label (ok)"
        } else {
            "USB SEND = $label"
        }
    } else {
        lines += "USB SEND: bei diesem Gerät nicht vorhanden"
    }
    if (!status.dataModOk) {
        lines += "Am Gerät: ${status.spec.menuPath}"
    }
    return lines.joinToString("\n")
}

private fun parseHexByte(raw: String): Int? {
    val clean = raw.trim().removePrefix("0x").removePrefix("0X")
    if (clean.isEmpty() || clean.length > 2) return null
    val value = clean.toIntOrNull(16) ?: return null
    return value.takeIf { it in 0..255 }
}
