@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockkeeper.app.ui.manager

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stockkeeper.app.MainViewModel
import com.stockkeeper.app.data.Item
import com.stockkeeper.app.data.StockRecord
import com.stockkeeper.app.ui.common.friendlyError
import com.stockkeeper.app.ui.common.isToday
import com.stockkeeper.app.ui.stock.StockItemRow
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun ManagerScreen(vm: MainViewModel, onBack: () -> Unit, onOpenItem: (String) -> Unit) {
    val items by vm.items.collectAsStateWithLifecycle()
    val stock by vm.stock.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val active = items.filter { it.active }
    var sending by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val low = active.filter { it.minQty > 0 && (stock[it.id]?.usableQty(today) ?: 0.0) < it.minQty }
    val expired = active.filter { (stock[it.id]?.expiredQty(today) ?: 0.0) > 0 }
    val expiringSoon = active.filter { item ->
        stock[item.id]?.batches.orEmpty().any {
            it.qty > 0 && it.useBy != null && !it.useBy.isBefore(today) && !it.useBy.isAfter(today.plusDays(1))
        }
    }
    val notCounted = active.filter { stock[it.id]?.updatedAt?.isToday() != true }
    val byPerson = stock.values.filter { it.updatedAt?.isToday() == true }
        .groupingBy { it.updatedByName }.eachCount()
        .entries.sortedByDescending { it.value }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Today's stock check") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "${low.size} running low · ${expired.size} with expired stock · " +
                            "${notCounted.size} not counted today",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (byPerson.isNotEmpty()) {
                        Text(
                            "Counted today by: " + byPerson.joinToString { "${it.key} (${it.value})" },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Button(
                        onClick = {
                            sending = true
                            scope.launch {
                                val msg = try {
                                    vm.repo.sendReportNow(); "Report sent to the WhatsApp group."
                                } catch (e: Exception) {
                                    friendlyError(e)
                                }
                                sending = false
                                snackbar.showSnackbar(msg)
                            }
                        },
                        enabled = !sending,
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text(if (sending) "Sending…" else "Send report to WhatsApp now") }
                }
            }
            section("Running low", "Usable stock (not past its use-by date) is below the minimum.",
                low, stock, today, onOpenItem)
            section("Expired stock to remove", null, expired, stock, today, onOpenItem)
            section("Use by today or tomorrow", null, expiringSoon, stock, today, onOpenItem)
            section("Not counted today", null, notCounted, stock, today, onOpenItem)
        }
    }
}

private fun LazyListScope.section(
    title: String,
    note: String?,
    list: List<Item>,
    stock: Map<String, StockRecord>,
    today: LocalDate,
    onOpenItem: (String) -> Unit,
) {
    item(key = "h-$title") {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
            Text("$title (${list.size})", style = MaterialTheme.typography.titleLarge)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (list.isEmpty()) Text("Nothing here.", style = MaterialTheme.typography.bodyMedium)
        }
    }
    items(list, key = { "$title-${it.id}" }) { item ->
        StockItemRow(item, stock[item.id], today, showArea = true) { onOpenItem(item.id) }
    }
}
