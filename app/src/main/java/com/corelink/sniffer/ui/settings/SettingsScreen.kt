package com.corelink.sniffer.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.corelink.sniffer.model.CaptureMode
import com.corelink.sniffer.model.ConnectionState
import com.corelink.sniffer.model.Parity
import com.corelink.sniffer.model.PollItem
import com.corelink.sniffer.ui.SnifferViewModel
import com.corelink.sniffer.ui.components.NumField
import com.corelink.sniffer.ui.components.SmartRegisterField
import com.corelink.sniffer.ui.theme.MonoFamily
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SnifferViewModel) {
    val saved by vm.serial.collectAsState()
    val capture by vm.capture.collectAsState()
    val pollList by vm.pollList.collectAsState()
    val state by vm.connectionState.collectAsState()
    val portStatus by vm.portStatus.collectAsState()

    // Serial params are edited as a draft and only take effect on Save (A2).
    var draft by remember { mutableStateOf(saved) }
    val dirty = draft != saved
    var confirmLeave by remember { mutableStateOf(false) }

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun save() {
        val message = vm.saveSerial(draft)
        scope.launch { snackbar.showSnackbar(message) }
    }

    fun leave() {
        if (dirty) confirmLeave = true else vm.back()
    }

    BackHandler { leave() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Serial & capture") },
                navigationIcon = {
                    IconButton(onClick = { leave() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (dirty) {
                        TextButton(onClick = { save() }) { Text("Save") }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ActiveSummary(
                connected = state == ConnectionState.CONNECTED,
                portStatus = portStatus,
                savedLabel = saved.label,
                mode = capture.mode,
            )

            SettingsCard("Serial") {
                Text("Baud", style = MaterialTheme.typography.labelMedium)
                ChipRow(listOf(9600, 19200, 38400, 115200), draft.baud) {
                    draft = draft.copy(baud = it)
                }
                Text("Parity", style = MaterialTheme.typography.labelMedium)
                ChipRow(Parity.entries.toList(), draft.parity, { it.name.lowercase() }) {
                    draft = draft.copy(parity = it)
                }
                Text("Stop bits", style = MaterialTheme.typography.labelMedium)
                ChipRow(listOf(1, 2), draft.stopBits) { draft = draft.copy(stopBits = it) }
                Text(
                    "Data bits are 8 for Modbus RTU. Match baud, parity, and stop bits to the bus.",
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = { save() }, enabled = dirty) { Text("Save settings") }
                    if (dirty) {
                        Text(
                            "Unsaved changes: ${draft.label}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFamily,
                        )
                    }
                }
            }

            SettingsCard("Capture mode") {
                ChipRow(CaptureMode.entries.toList(), capture.mode,
                    { if (it == CaptureMode.ACTIVE) "Active poller" else "Passive sniffer" }) {
                    vm.setMode(it)
                }
                if (capture.mode == CaptureMode.PASSIVE) {
                    Text(
                        "Passive mode never transmits. It listens to an existing bus and decodes " +
                            "every frame it sees. No write control is available.",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Text("Adapter: ${vm.adapterInfo}", style = MaterialTheme.typography.labelSmall)
            }

            if (capture.mode == CaptureMode.ACTIVE) {
                SettingsCard("Poll list") {
                    pollList.forEach { item ->
                        key(item.id) {
                            PollRowCard(vm, item)
                        }
                    }
                    OutlinedButton(onClick = { vm.addPollItem(PollItem(id = PollItem.newId())) }) {
                        Icon(Icons.Filled.Add, null); Text(" Add poll row")
                    }
                }
            }

            SettingsCard("Framing tuning (advanced)") {
                NumField(
                    label = "Inter-frame gap floor (ms)",
                    value = capture.gapFloorMs,
                    range = 0..100,
                    modifier = Modifier.fillMaxWidth(),
                ) { vm.setCapture(capture.copy(gapFloorMs = it)) }
                ToggleRow("CRC-walk fallback", capture.crcWalkFallback) { vm.setCapture(capture.copy(crcWalkFallback = it)) }
                ToggleRow("Hide echoes", capture.hideEcho) { vm.setCapture(capture.copy(hideEcho = it)) }
                ToggleRow("Show malformed", capture.showMalformed) { vm.setCapture(capture.copy(showMalformed = it)) }
            }

            if (capture.mode == CaptureMode.ACTIVE) {
                WritesCard(vm, capture.writesEnabled)
            }

            SettingsCard("Decode profile") {
                Text(vm.profile.name.ifBlank { "(none loaded)" }, fontWeight = FontWeight.SemiBold)
                Text("Version ${vm.profile.version} · ${vm.profile.application}", style = MaterialTheme.typography.labelSmall)
                Text("${vm.profile.registers.size} named registers loaded", style = MaterialTheme.typography.labelSmall)
                Text(
                    "A controller running a different CoreLink application version may use different addresses.",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Save changes before leaving?") },
            text = { Text("Serial settings were changed but not saved: ${draft.label}.") },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; save(); vm.back() }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false; vm.back() }) { Text("Discard") }
            },
        )
    }
}

/** Always-visible line naming what is really in effect (ColdTap A2/B1). */
@Composable
private fun ActiveSummary(
    connected: Boolean,
    portStatus: String?,
    savedLabel: String,
    mode: CaptureMode,
) {
    val modeText = if (mode == CaptureMode.ACTIVE) "Active poller" else "Passive sniffer"
    val line = if (connected && portStatus != null) {
        "Active: $portStatus, $modeText"
    } else {
        "Not connected. Saved: $savedLabel, $modeText"
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(line, fontFamily = MonoFamily, style = MaterialTheme.typography.bodyMedium)
            if (connected && portStatus != null) {
                Text(
                    "Port opened: $portStatus (read from port config)",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFamily,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
        }
    }
}

/**
 * One poll row (ColdTap C1/E2): two lines so labels never wrap and values
 * never clip. Slave + register (with resolved name) on top, count + interval
 * + delete below.
 */
@Composable
private fun PollRowCard(vm: SnifferViewModel, item: PollItem) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                NumField(
                    label = "Slave",
                    value = item.slave,
                    range = 1..247,
                    modifier = Modifier.width(92.dp),
                ) { vm.updatePollItem(item.copy(slave = it)) }
                SmartRegisterField(
                    profile = vm.profile,
                    register = item.startRegister,
                    modifier = Modifier.weight(1f),
                ) { vm.updatePollItem(item.copy(startRegister = it)) }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NumField(
                    label = "Cnt",
                    value = item.count,
                    range = 1..125,
                    modifier = Modifier.weight(1f),
                ) { vm.updatePollItem(item.copy(count = it)) }
                NumField(
                    label = "ms",
                    value = item.intervalMs.toInt(),
                    range = 50..600_000,
                    modifier = Modifier.weight(1f),
                ) { vm.updatePollItem(item.copy(intervalMs = it.toLong())) }
                IconButton(onClick = { vm.removePollItem(item.id) }) {
                    Icon(Icons.Filled.Delete, "Remove poll row")
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

/** Selection is shown by fill plus a checkmark, never color alone (E6). */
@Composable
private fun <T> ChipRow(
    options: List<T>,
    selected: T,
    label: (T) -> String = { it.toString() },
    onSelect: (T) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { opt ->
            FilterChip(
                selected = opt == selected,
                onClick = { onSelect(opt) },
                label = { Text(label(opt)) },
                leadingIcon = if (opt == selected) {
                    { Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }
                } else null,
            )
        }
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label)
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
private fun WritesCard(vm: SnifferViewModel, writesEnabled: Boolean) {
    val capture by vm.capture.collectAsState()
    var showConfirm by remember { mutableStateOf(false) }
    var slave by remember { mutableStateOf("8") }
    var reg by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }

    SettingsCard("Writes") {
        Text(
            "Writes to a live controller can change setpoints or force outputs " +
                "(defrost, fans, valves). On a running rack an unintended write is dangerous.",
            style = MaterialTheme.typography.labelSmall,
        )
        ToggleRow("Enable writes", writesEnabled) { vm.setCapture(capture.copy(writesEnabled = it)) }
        if (writesEnabled) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(slave, { slave = it }, label = { Text("Slave") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(reg, { reg = it }, label = { Text("Register") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(value, { value = it }, label = { Text("Value") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            }
            OutlinedButton(onClick = { showConfirm = true }, enabled = reg.toIntOrNull() != null && value.toIntOrNull() != null) {
                Text("Write single register (FC6)")
            }
        }
    }

    if (showConfirm) {
        val s = slave.toIntOrNull() ?: 8
        val r = reg.toIntOrNull() ?: 0
        val v = value.toIntOrNull() ?: 0
        val def = vm.profile.lookup(r)
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("Confirm write") },
            text = {
                Text("This will write value $v to register $r" +
                    (def?.let { " (${it.name})" } ?: "") + " on slave $s. Continue?")
            },
            confirmButton = {
                TextButton(onClick = { showConfirm = false; vm.writeRegister(s, r, v) }) { Text("Write") }
            },
            dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("Cancel") } },
        )
    }
}
