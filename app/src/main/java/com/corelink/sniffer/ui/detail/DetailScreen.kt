package com.corelink.sniffer.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.corelink.sniffer.decode.CoreLinkProfile
import com.corelink.sniffer.model.DecodedFrame
import com.corelink.sniffer.ui.Format
import com.corelink.sniffer.ui.theme.MonoFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(frame: DecodedFrame, profile: CoreLinkProfile, onBack: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Frame detail") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("Header") {
                Field("Direction", directionText(frame))
                Field("Timestamp", Format.fullTime(frame.timestamp))
                Field("Validity", validityText(frame))
            }

            Section("Protocol") {
                Field("Slave address", frame.slaveAddress.toString())
                Field("Function", "${frame.functionName} (FC ${frame.functionCode})")
                Field("Family", if (frame.isWrite) "WRITE" else if (frame.isException) "EXCEPTION" else "READ")
                if (frame.isException) {
                    Field(
                        "Exception",
                        "${frame.exceptionName ?: "Unknown"} (0x%02X)".format(frame.exceptionCode ?: 0),
                    )
                }
                Field("Data direction", dataDirection(frame))
                frame.note?.let { Field("Note", it) }
            }

            if (frame.startAddress != null) {
                Section("Addressing") {
                    Field("Start register", frame.startAddress.toString())
                    frame.quantity?.let { Field("Quantity", "$it register(s)") }
                    Format.rangeText(frame)?.let { Field("Register range", it) }
                }
            }

            if (frame.points.isNotEmpty()) {
                Section("Decoded points") {
                    PointsTable(frame)
                }
            }

            Section("Raw frame") {
                Text(frame.rawHex, fontFamily = MonoFamily, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "CRC computed 0x%04X · received %s".format(
                        frame.computedCrc ?: 0,
                        frame.receivedCrc?.let { "0x%04X".format(it) } ?: "(none)",
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFamily,
                )
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    annotateBytes(frame).forEach { (bytes, label) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(bytes, fontFamily = MonoFamily, modifier = Modifier.fillMaxWidth(0.28f),
                                style = MaterialTheme.typography.bodySmall)
                            Text(label, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            Section("Explain this frame") {
                Text(explain(frame), style = MaterialTheme.typography.bodyMedium)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(frame.rawHex)) }) {
                    Text("Copy hex")
                }
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(explain(frame))) }) {
                    Text("Copy summary")
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, modifier = Modifier.fillMaxWidth(0.38f),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            style = MaterialTheme.typography.bodyMedium)
        Text(value, fontFamily = MonoFamily, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PointsTable(frame: DecodedFrame) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)) {
            HeaderCell("Reg", 0.20f); HeaderCell("Point", 0.34f)
            HeaderCell("Raw", 0.22f); HeaderCell("Value", 0.24f)
        }
        frame.points.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
                Cell(if (p.register >= 0) p.register.toString() else "-", 0.20f)
                Cell(p.name, 0.34f)
                Cell("${p.rawValue} (0x%04X)".format(p.rawValue and 0xFFFF), 0.22f)
                Cell(p.decoded + Format.unit(p.units), 0.24f)
            }
            if (p.description.isNotBlank()) {
                Text("   ${p.description}", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.HeaderCell(text: String, weight: Float) {
    Text(text, modifier = Modifier.fillMaxWidth(weight), fontWeight = FontWeight.SemiBold,
        style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Cell(text: String, weight: Float) {
    Text(text, modifier = Modifier.fillMaxWidth(weight), fontFamily = MonoFamily,
        style = MaterialTheme.typography.bodySmall)
}

private fun directionText(f: DecodedFrame): String = when (f.direction) {
    com.corelink.sniffer.model.Direction.TX -> "Transmit (TX)"
    com.corelink.sniffer.model.Direction.RX -> "Receive (RX)"
    com.corelink.sniffer.model.Direction.TX_ECHO -> "Echo (TX)"
    else -> "Unknown"
}

private fun validityText(f: DecodedFrame): String = when {
    f.malformed -> "MALFORMED (unparsed bytes)"
    f.isException -> "Exception response"
    f.crcOk -> "CRC OK"
    else -> "CRC FAILED"
}

private fun dataDirection(f: DecodedFrame): String = when {
    f.isException -> "Slave reported an error"
    f.isWrite -> "Master is setting values"
    f.isRequest -> "Master is requesting values"
    else -> "Slave is returning values"
}

private fun annotateBytes(f: DecodedFrame): List<Pair<String, String>> {
    val t = f.rawHex.split(" ").filter { it.isNotBlank() }
    if (f.malformed) return listOf(f.rawHex to "unparsed bytes (no valid frame)")
    if (t.size < 2) return t.map { it to "" }
    val out = ArrayList<Pair<String, String>>()
    val n = t.size
    out.add(t[0] to "slave ${f.slaveAddress}")
    out.add(t[1] to if (f.isException) "function (exception on FC${f.functionCode})"
        else "function = ${f.functionName}")
    val hasCrc = n >= 4
    val bodyEnd = if (hasCrc) n - 2 else n
    when {
        f.isException -> if (n > 2) out.add(t[2] to "exception ${f.exceptionName ?: ""}")
        f.isRequest && !f.isWrite && bodyEnd >= 6 -> {
            out.add("${t[2]} ${t[3]}" to "start register ${f.startAddress}")
            out.add("${t[4]} ${t[5]}" to "quantity ${f.quantity}")
        }
        !f.isRequest && f.functionCode in intArrayOf(3, 4, 23) && bodyEnd >= 3 -> {
            out.add(t[2] to "byte count")
            var idx = 3
            var pi = 0
            while (idx + 1 < bodyEnd) {
                val label = f.points.getOrNull(pi)?.let { "${it.name} = ${it.decoded}${Format.unit(it.units)}" }
                    ?: "register value"
                out.add("${t[idx]} ${t[idx + 1]}" to label)
                idx += 2; pi++
            }
        }
        f.functionCode in intArrayOf(5, 6) && bodyEnd >= 6 -> {
            out.add("${t[2]} ${t[3]}" to "register ${f.startAddress}")
            val p = f.points.firstOrNull()
            out.add("${t[4]} ${t[5]}" to (p?.let { "value ${it.decoded}${Format.unit(it.units)}" } ?: "value"))
        }
        else -> if (bodyEnd > 2) out.add(t.subList(2, bodyEnd).joinToString(" ") to "data")
    }
    if (hasCrc) out.add("${t[n - 2]} ${t[n - 1]}" to "CRC (low, high)")
    return out
}

private fun explain(f: DecodedFrame): String {
    val crc = if (f.crcOk) "CRC valid." else "CRC INVALID."
    if (f.malformed) {
        return "These bytes did not form a valid Modbus frame (noise, a partial frame, " +
            "or a fragment). Raw hex is shown; nothing was decoded."
    }
    return when {
        f.isException ->
            "Slave ${f.slaveAddress} reported ${f.exceptionName ?: "an exception"} " +
                "(0x%02X) on ${f.functionName}. $crc".format(f.exceptionCode ?: 0)
        f.isWrite -> {
            val p = f.points.firstOrNull()
            if (p != null)
                "Master ${if (f.isRequest) "is setting" else "set"} ${p.name} = ${p.decoded}${Format.unit(p.units)} " +
                    "on slave ${f.slaveAddress}. $crc"
            else "Master issued ${f.functionName} to slave ${f.slaveAddress}. $crc"
        }
        f.isRequest ->
            "Master requested ${f.quantity ?: "?"} register(s) starting at ${f.startAddress ?: "?"} " +
                "from slave ${f.slaveAddress}. $crc"
        else -> {
            val head = "Slave ${f.slaveAddress} returned ${f.quantity ?: f.points.size} holding register(s)" +
                (f.startAddress?.let { " starting at $it" } ?: "") + "."
            val first = f.points.firstOrNull()?.let { " ${it.name} = ${it.decoded}${Format.unit(it.units)}." } ?: ""
            "$head$first $crc"
        }
    }
}
