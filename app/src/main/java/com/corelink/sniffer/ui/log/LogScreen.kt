package com.corelink.sniffer.ui.log

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.corelink.sniffer.model.CaptureMode
import com.corelink.sniffer.model.ConnectionState
import com.corelink.sniffer.model.DecodedFrame
import com.corelink.sniffer.model.Direction
import com.corelink.sniffer.ui.FamilyFilter
import com.corelink.sniffer.ui.Filters
import com.corelink.sniffer.ui.Format
import com.corelink.sniffer.ui.SnifferViewModel
import com.corelink.sniffer.ui.theme.MonoFamily
import com.corelink.sniffer.ui.theme.StatusColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(vm: SnifferViewModel) {
    val frames by vm.frames.collectAsState()
    val state by vm.connectionState.collectAsState()
    val error by vm.error.collectAsState()
    val health by vm.health.collectAsState()
    val capture by vm.capture.collectAsState()
    val serial by vm.serial.collectAsState()
    val slave by vm.slaveAddress.collectAsState()
    val portStatus by vm.portStatus.collectAsState()
    val paused by vm.paused.collectAsState()
    val autoScroll by vm.autoScroll.collectAsState()
    val filters by vm.filters.collectAsState()

    var showFilters by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }

    val filtered = remember(frames, filters) { applyFilters(frames, filters) }
    val listState = rememberLazyListState()
    LaunchedEffect(filtered.size, autoScroll) {
        if (autoScroll && filtered.isNotEmpty()) listState.animateScrollToItem(filtered.size - 1)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "912 Cold Tap",
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${modeLabel(capture.mode)} · ${stateLabel(state)}" +
                                (error?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showFilters = !showFilters }) {
                        Icon(Icons.Filled.FilterList, "Filters")
                    }
                    IconButton(onClick = { vm.togglePause() }) {
                        Icon(if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            if (paused) "Resume" else "Pause")
                    }
                    IconButton(onClick = { vm.openSettings() }) { Icon(Icons.Filled.Settings, "Settings") }
                    Box {
                        IconButton(onClick = { showMenu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Quick Poll") },
                                leadingIcon = { Icon(Icons.Filled.Dashboard, null) },
                                onClick = { showMenu = false; vm.openQuickPoll() },
                            )
                            DropdownMenuItem(
                                text = { Text("Read a Point") },
                                leadingIcon = { Icon(Icons.Filled.Search, null) },
                                onClick = { showMenu = false; vm.openReadPoint() },
                            )
                            DropdownMenuItem(
                                text = { Text("Clear log") },
                                leadingIcon = { Icon(Icons.Filled.Clear, null) },
                                onClick = { showMenu = false; vm.clearLog() },
                            )
                            DropdownMenuItem(
                                text = { Text("Export CSV") },
                                leadingIcon = { Icon(Icons.Filled.Share, null) },
                                onClick = { showMenu = false; vm.exportCsv() },
                            )
                            DropdownMenuItem(
                                text = { Text("Export raw hex") },
                                leadingIcon = { Icon(Icons.Filled.Share, null) },
                                onClick = { showMenu = false; vm.exportHex() },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ControlBar(
                state = state,
                autoScroll = autoScroll,
                onConnect = { vm.connect() },
                onDisconnect = { vm.disconnect() },
                onToggleAutoScroll = { vm.toggleAutoScroll() },
                onQuickPoll = { vm.openQuickPoll() },
            )

            if (showFilters) FilterBar(filters, vm::setFilters)

            if (filtered.isEmpty()) {
                EmptyState(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    state = state,
                    hasHiddenRows = frames.isNotEmpty(),
                    activeLine = activeSettingsLine(portStatus, serial.label, capture.mode, slave),
                )
            } else {
                LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                    itemsIndexed(filtered, key = { _, f -> f.id }) { index, frame ->
                        FrameRow(frame, alternate = index % 2 == 1) { vm.openDetail(frame) }
                    }
                }
            }

            StatusStrip(
                framesPerSec = health.framesPerSec,
                crcFailPerMin = health.crcFailPerMin,
                rows = filtered.size,
                portStatus = portStatus,
            )
        }
    }
}

@Composable
private fun ControlBar(
    state: ConnectionState,
    autoScroll: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onToggleAutoScroll: () -> Unit,
    onQuickPoll: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val connected = state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING
        if (connected) {
            OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
        } else {
            Button(onClick = onConnect) { Text("Connect") }
        }
        OutlinedButton(onClick = onQuickPoll) { Text("Quick Poll") }
        FilterChip(selected = autoScroll, onClick = onToggleAutoScroll, label = { Text("Auto-scroll") })
    }
}

/** Friendly empty state for the log area (ColdTap E5). */
@Composable
private fun EmptyState(
    modifier: Modifier,
    state: ConnectionState,
    hasHiddenRows: Boolean,
    activeLine: String,
) {
    val message = when {
        hasHiddenRows -> "No rows match the current filters."
        state == ConnectionState.CONNECTED -> "Waiting for traffic..."
        state == ConnectionState.CONNECTING -> "Connecting..."
        else -> "Not connected. Tap Connect to start capturing."
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
            Text(
                activeLine,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFamily,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
            )
        }
    }
}

private fun activeSettingsLine(
    portStatus: String?,
    savedLabel: String,
    mode: CaptureMode,
    slave: Int,
): String {
    val modeText = if (mode == CaptureMode.ACTIVE) "Active poller" else "Passive sniffer"
    return if (portStatus != null) "$modeText, $portStatus, slave $slave"
    else "$modeText, $savedLabel saved, slave $slave"
}

/** Compact capture-health strip pinned under the log (ColdTap E5). */
@Composable
private fun StatusStrip(framesPerSec: Int, crcFailPerMin: Int, rows: Int, portStatus: String?) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$framesPerSec f/s · $crcFailPerMin crc-fail/min · $rows rows",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFamily,
            )
            Spacer(Modifier.weight(1f))
            Text(
                portStatus?.let { "Port: $it" } ?: "Port closed",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFamily,
            )
        }
    }
}

@Composable
private fun FilterBar(filters: Filters, onChange: (Filters) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FamilyFilter.entries.forEach { fam ->
                FilterChip(
                    selected = filters.family == fam,
                    onClick = { onChange(filters.copy(family = fam)) },
                    label = { Text(fam.name.lowercase().replaceFirstChar { it.uppercase() }) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = filters.text,
                onValueChange = { onChange(filters.copy(text = it)) },
                label = { Text("Filter point/hex") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(0.6f),
            )
            FilterChip(
                selected = filters.hideCrcFail,
                onClick = { onChange(filters.copy(hideCrcFail = !filters.hideCrcFail)) },
                label = { Text("Hide CRC-fail") },
            )
        }
    }
}

/**
 * Log row (ColdTap E4): direction/type chip, slave, function family, decoded
 * summary, validity, timestamp. Two lines with fixed-width mono columns so the
 * list scans like a real protocol analyzer. Malformed buffers show a labeled
 * MALFORMED chip and raw hex only.
 */
@Composable
private fun FrameRow(frame: DecodedFrame, alternate: Boolean, onClick: () -> Unit) {
    val background = if (alternate) {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    } else Color.Transparent
    Column(
        Modifier
            .fillMaxWidth()
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (frame.malformed) {
                Tag("MALFORMED", color = StatusColors.Attention, icon = true)
                frame.note?.takeIf { it != "malformed" }?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                }
            } else {
                DirectionChip(frame.direction)
                Text(
                    "S${frame.slaveAddress}",
                    fontFamily = MonoFamily,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.width(34.dp),
                )
                Tag(Format.familyTag(frame), color = StatusColors.Neutral)
            }
            Spacer(Modifier.weight(1f))
            if (!frame.malformed) ValidityChip(frame)
            Text(
                Format.time(frame.timestamp),
                fontFamily = MonoFamily,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
        }
        Text(
            Format.summary(frame),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontFamily = MonoFamily,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

/** Fixed-width direction chip so the column lines up down the list. */
@Composable
private fun DirectionChip(direction: Direction) {
    val color = when (direction) {
        Direction.TX, Direction.TX_ECHO -> StatusColors.Tx
        Direction.RX -> StatusColors.Rx
        Direction.UNKNOWN -> StatusColors.Neutral
    }
    Box(
        Modifier
            .width(52.dp)
            .background(color.copy(alpha = 0.18f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        Text(
            Format.directionLabel(direction),
            color = color,
            fontFamily = MonoFamily,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** OK / CRC FAIL / EXC as text plus icon, color-vision safe (E4). */
@Composable
private fun ValidityChip(frame: DecodedFrame) {
    val ok = frame.crcOk && !frame.isException
    Tag(
        Format.validityTag(frame),
        color = if (ok) StatusColors.Good else StatusColors.Attention,
        icon = !ok,
    )
}

@Composable
private fun Tag(text: String, color: Color, icon: Boolean = false) {
    Row(
        Modifier
            .background(color.copy(alpha = 0.18f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (icon) Icon(Icons.Filled.Warning, null, Modifier.size(11.dp), tint = color)
        Text(text, color = color, fontFamily = MonoFamily, style = MaterialTheme.typography.labelSmall)
    }
}

private fun modeLabel(mode: CaptureMode): String =
    if (mode == CaptureMode.ACTIVE) "ACTIVE" else "PASSIVE"

private fun stateLabel(state: ConnectionState): String = when (state) {
    ConnectionState.DISCONNECTED -> "Disconnected"
    ConnectionState.CONNECTING -> "Connecting"
    ConnectionState.CONNECTED -> "Connected"
    ConnectionState.ERROR -> "Error"
}

private fun applyFilters(frames: List<DecodedFrame>, f: Filters): List<DecodedFrame> =
    frames.filter { frame ->
        (f.slave == null || frame.slaveAddress == f.slave) &&
            familyMatches(f.family, frame) &&
            (!f.hideCrcFail || frame.crcOk || frame.isException) &&
            (f.text.isBlank() || matchesText(frame, f.text))
    }

private fun familyMatches(family: FamilyFilter, f: DecodedFrame): Boolean = when (family) {
    FamilyFilter.ALL -> true
    FamilyFilter.READS -> !f.isException && !f.isWrite && !f.malformed
    FamilyFilter.WRITES -> f.isWrite && !f.malformed
    FamilyFilter.EXCEPTIONS -> f.isException
}

private fun matchesText(f: DecodedFrame, text: String): Boolean =
    f.points.any { it.name.contains(text, true) } ||
        f.rawHex.contains(text, true) ||
        f.functionName.contains(text, true)
