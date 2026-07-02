package com.corelink.sniffer.ui.readpoint

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import com.corelink.sniffer.model.RegisterDef
import com.corelink.sniffer.ui.Format
import com.corelink.sniffer.ui.SnifferViewModel
import com.corelink.sniffer.ui.components.NumField
import com.corelink.sniffer.ui.theme.MonoFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadPointScreen(vm: SnifferViewModel) {
    val readings by vm.readings.collectAsState()
    val slave by vm.slaveAddress.collectAsState()

    var search by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(ALL) }
    var multiSelect by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Int>()) }

    val groups = remember(vm.profile) {
        listOf(ALL) + vm.profile.registers.map { it.group }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val filtered = remember(search, group, vm.profile) {
        vm.profile.registers.filter { r ->
            (group == ALL || r.group == group) &&
                (search.isBlank() || r.name.contains(search, true) || r.description.contains(search, true))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Read a Point") },
                navigationIcon = {
                    IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    TextButton(onClick = {
                        multiSelect = !multiSelect
                        if (!multiSelect) selected = emptySet()
                    }) { Text(if (multiSelect) "Done" else "Select") }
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

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Search name or description") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )

            LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(groups) { g ->
                    FilterChip(selected = g == group, onClick = { group = g }, label = { Text(g) })
                }
            }

            HorizontalDivider()

            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(filtered, key = { it.register }) { def ->
                    PointRow(
                        def = def,
                        valueText = readings[def.register]?.let { Format.faceValue(it, def.register) },
                        multiSelect = multiSelect,
                        checked = def.register in selected,
                        onClick = {
                            if (multiSelect) {
                                selected =
                                    if (def.register in selected) selected - def.register else selected + def.register
                            } else {
                                vm.readPoint(def.register)
                            }
                        },
                    )
                    HorizontalDivider()
                }
            }

            if (multiSelect) {
                Button(
                    onClick = { vm.readPoints(selected.toList()) },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                ) { Text("Read selected (${selected.size})") }
            }
        }
    }
}

@Composable
private fun PointRow(
    def: RegisterDef,
    valueText: String?,
    multiSelect: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (multiSelect) Checkbox(checked = checked, onCheckedChange = { onClick() })
        Column(Modifier.weight(1f)) {
            Text(def.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${def.register}   ${def.group}",
                fontFamily = MonoFamily,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            )
        }
        if (valueText != null) {
            Text("= $valueText", fontFamily = MonoFamily, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private const val ALL = "All"
