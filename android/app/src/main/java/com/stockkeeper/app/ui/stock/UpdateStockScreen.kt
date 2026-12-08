@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockkeeper.app.ui.stock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stockkeeper.app.MainViewModel
import com.stockkeeper.app.data.AppUser
import com.stockkeeper.app.data.Batch
import com.stockkeeper.app.data.Item
import com.stockkeeper.app.data.Source
import com.stockkeeper.app.data.StockConflictException
import com.stockkeeper.app.data.StockRecord
import com.stockkeeper.app.ui.common.ChoiceChips
import com.stockkeeper.app.ui.common.UseByDatePicker
import com.stockkeeper.app.ui.common.fmt
import com.stockkeeper.app.ui.common.friendlyError
import com.stockkeeper.app.ui.common.pretty
import kotlinx.coroutines.launch
import java.time.LocalDate

/** One editable line: a quantity, its use-by date and where it came from. */
private class BatchRow(qty: String, useBy: LocalDate?, source: Source) {
    var qty by mutableStateOf(qty)
    var useBy by mutableStateOf(useBy)
    var source by mutableStateOf(source)
}

private fun rowsFrom(item: Item, record: StockRecord?): List<BatchRow> {
    val batches = record?.batches.orEmpty()
    return if (batches.isEmpty()) listOf(BatchRow("", null, item.source))
    else batches.sortedBy { it.useBy ?: LocalDate.MAX }.map { BatchRow(it.qty.fmt(), it.useBy, it.source) }
}

@Composable
fun UpdateStockScreen(vm: MainViewModel, user: AppUser, itemId: String, onDone: () -> Unit) {
    val items by vm.items.collectAsStateWithLifecycle()
    val stock by vm.stock.collectAsStateWithLifecycle()
    val item = items.firstOrNull { it.id == itemId }
    if (item == null) {
        Text("Loading…", Modifier.padding(24.dp)); return
    }
    val latest = stock[itemId]

    // The version this screen started from; a save is refused if someone else saved since.
    var baseVersion by remember(itemId) { mutableStateOf(latest?.version ?: 0L) }
    val rows = remember(itemId) { mutableStateListOf<BatchRow>().apply { addAll(rowsFrom(item, latest)) } }
    var pickingDateFor by remember { mutableStateOf<BatchRow?>(null) }
    var conflict by remember { mutableStateOf<StockConflictException?>(null) }
    var saving by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun parse(): List<Batch>? {
        val parsed = rows.map { r ->
            val qty = if (r.qty.isBlank()) 0.0 else r.qty.replace(',', '.').toDoubleOrNull()
            if (qty == null || qty < 0) return null
            Batch(qty, r.useBy, r.source)
        }
        // Lines with the same date and source are added together; zero lines are dropped.
        return parsed.groupBy { it.useBy to it.source }
            .map { (k, v) -> Batch(v.sumOf { it.qty }, k.first, k.second) }
            .filter { it.qty > 0 }
    }

    fun save(version: Long) {
        val batches = parse()
        if (batches == null) {
            scope.launch { snackbar.showSnackbar("Check the quantities: use numbers only.") }
            return
        }
        saving = true
        scope.launch {
            try {
                vm.repo.saveStock(item, batches, version, user)
                onDone()
            } catch (e: StockConflictException) {
                conflict = e
            } catch (e: Exception) {
                snackbar.showSnackbar(friendlyError(e))
            }
            saving = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(item.name)
                        Text(
                            listOfNotNull(item.area.label, item.category?.label, "unit: ${item.unit}")
                                .joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onDone) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            LazyColumn(Modifier.weight(1f)) {
                item {
                    Text(
                        "Enter how many ${item.unit} you have for each use-by date. " +
                            "Add a line for every different date.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                itemsIndexed(rows) { index, row ->
                    BatchEditor(
                        row = row,
                        unit = item.unit,
                        number = index + 1,
                        onPickDate = { pickingDateFor = row },
                        onRemove = { rows.remove(row) },
                    )
                }
                item {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { rows.add(BatchRow("", null, item.source)) }) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Text("Add another date")
                        }
                        TextButton(onClick = {
                            rows.clear(); rows.add(BatchRow("0", null, item.source))
                        }) { Text("None in stock") }
                    }
                }
            }
            val preview = parse()
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Total: ${preview?.sumOf { it.qty }?.fmt() ?: "?"} ${item.unit}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { save(baseVersion) }, enabled = !saving) {
                    Text(if (saving) "Saving…" else "Save")
                }
            }
        }
    }

    pickingDateFor?.let { row ->
        UseByDatePicker(
            initial = row.useBy,
            onPicked = { row.useBy = it; pickingDateFor = null },
            onDismiss = { pickingDateFor = null },
        )
    }

    conflict?.let { c ->
        AlertDialog(
            onDismissRequest = { conflict = null },
            title = { Text("Someone else just saved this") },
            text = {
                Text(
                    "${c.otherName} saved ${item.name} while you were counting. " +
                        "Load their numbers to check them, or replace them with yours."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    conflict = null
                    rows.clear(); rows.addAll(rowsFrom(item, latest))
                    baseVersion = latest?.version ?: 0L
                }) { Text("Load their numbers") }
            },
            dismissButton = {
                TextButton(onClick = {
                    conflict = null
                    save(latest?.version ?: 0L)
                }) { Text("Save mine") }
            },
        )
    }
}

@Composable
private fun BatchEditor(
    row: BatchRow,
    unit: String,
    number: Int,
    onPickDate: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = row.qty,
                    onValueChange = { v -> row.qty = v.filter { it.isDigit() || it == '.' || it == ',' } },
                    label = { Text("Quantity ($unit)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.width(150.dp),
                )
                OutlinedButton(onClick = onPickDate, modifier = Modifier.padding(start = 8.dp).weight(1f)) {
                    Text(row.useBy?.let { "Use by ${it.pretty()}" } ?: "Set use-by date")
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Default.Delete, contentDescription = "Remove line $number")
                }
            }
            ChoiceChips(
                options = Source.entries,
                selected = row.source,
                label = { it.label },
                onSelect = { row.source = it },
            )
        }
    }
}
