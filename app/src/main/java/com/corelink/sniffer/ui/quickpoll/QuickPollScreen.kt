package com.corelink.sniffer.ui.quickpoll

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.corelink.sniffer.model.PollShortcut
import com.corelink.sniffer.ui.Format
import com.corelink.sniffer.ui.SnifferViewModel
import com.corelink.sniffer.ui.components.NumField
import com.corelink.sniffer.ui.components.SmartRegisterField
import com.corelink.sniffer.ui.theme.MonoFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickPollScreen(vm: SnifferViewModel) {
    val shortcuts by vm.shortcuts.collectAsState()
    val readings by vm.readings.collectAsState()
    val slave by vm.slaveAddress.collectAsState()
    val repeating by vm.repeating.collectAsState()

    var editMode by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Quick Poll") },
                navigationIcon = {
                    IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    TextButton(onClick = { editMode = !editMode }) { Text(if (editMode) "Done" else "Edit") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NumField(
                    label = "Slave",
                    value = slave,
                    range = 1..247,
                    modifier = Modifier.width(96.dp),
                ) { vm.setSlaveAddress(it) }
                if (!vm.canRead) {
                    Text("Connect in Active mode to read.", style = MaterialTheme.typography.labelSmall)
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = { vm.pollAll() }) { Text("Poll All") }
                FilterChip(
                    selected = repeating,
                    onClick = { vm.toggleRepeat(5) },
                    label = { Text(if (repeating) "Repeating every 5s. Tap to stop." else "Auto-repeat") },
                    leadingIcon = if (repeating) {
                        { Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }
                    } else null,
                )
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shortcuts, key = { it.id }) { sc ->
                    ShortcutFace(
                        sc = sc,
                        valueText = Format.faceValue(readings[sc.register], sc.register),
                        editMode = editMode,
                        onTap = { vm.readPoint(sc.register, sc.slaveAddress) },
                        onUp = { vm.moveShortcut(sc.id, up = true) },
                        onDown = { vm.moveShortcut(sc.id, up = false) },
                        onDelete = { vm.deleteShortcut(sc.id) },
                    )
                }
            }

            OutlinedButton(
                onClick = { showAdd = true },
                modifier = Modifier.fillMaxWidth().padding(12.dp),
            ) {
                Icon(Icons.Filled.Add, null); Text(" Add shortcut")
            }
        }
    }

    if (showAdd) {
        AddShortcutDialog(
            vm = vm,
            defaultSlave = slave,
            onDismiss = { showAdd = false },
            onSave = { label, sl, register ->
                showAdd = false
                vm.addShortcut(label, sl, register)
            },
        )
    }
}

/**
 * Quick Poll card (ColdTap E3): single-line ellipsized title, a proper slave
 * chip that never collides with it, a large value line whose status is carried
 * by text, and the register in small mono. Uniform across all cards.
 */
@Composable
private fun ShortcutFace(
    sc: PollShortcut,
    valueText: String,
    editMode: Boolean,
    onTap: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().heightIn(min = 104.dp).clickable(enabled = !editMode, onClick = onTap)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    sc.label,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                SlaveChip(sc.slaveAddress)
            }
            Text(
                valueText,
                fontFamily = MonoFamily,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "reg ${sc.register}",
                fontFamily = MonoFamily,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
            if (editMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onUp) { Icon(Icons.Filled.KeyboardArrowUp, "Move up") }
                    IconButton(onClick = onDown) { Icon(Icons.Filled.KeyboardArrowDown, "Move down") }
                    IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete") }
                }
            }
        }
    }
}

@Composable
private fun SlaveChip(slave: Int) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            "S$slave",
            fontFamily = MonoFamily,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/**
 * Add-shortcut flow backed by the smart register input (ColdTap C3): type a
 * register number or a point name with autocomplete; the label prefills from
 * the resolved point.
 */
@Composable
private fun AddShortcutDialog(
    vm: SnifferViewModel,
    defaultSlave: Int,
    onDismiss: () -> Unit,
    onSave: (label: String, slave: Int, register: Int) -> Unit,
) {
    var register by remember { mutableStateOf<Int?>(null) }
    var label by remember { mutableStateOf("") }
    var labelEdited by remember { mutableStateOf(false) }
    var slave by remember { mutableStateOf(defaultSlave) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add shortcut") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SmartRegisterField(
                    profile = vm.profile,
                    register = register,
                    label = "Point (number or name)",
                ) { reg ->
                    register = reg
                    if (!labelEdited) {
                        label = vm.profile.lookup(reg)?.name ?: "R$reg"
                    }
                }
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it; labelEdited = true },
                    label = { Text("Button label") },
                    singleLine = true,
                )
                NumField(
                    label = "Slave",
                    value = slave,
                    range = 1..247,
                    modifier = Modifier.width(120.dp),
                ) { slave = it }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { register?.let { onSave(label, slave, it) } },
                enabled = register != null,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
