@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockkeeper.app.ui.stock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stockkeeper.app.MainViewModel
import com.stockkeeper.app.data.AppUser
import com.stockkeeper.app.data.Area
import com.stockkeeper.app.data.Category
import com.stockkeeper.app.data.Item
import com.stockkeeper.app.data.StockRecord
import com.stockkeeper.app.ui.common.ChoiceChips
import com.stockkeeper.app.ui.common.Tag
import com.stockkeeper.app.ui.common.fmt
import com.stockkeeper.app.ui.common.isToday
import com.stockkeeper.app.ui.common.pretty
import java.time.LocalDate

@Composable
fun StockHomeScreen(
    vm: MainViewModel,
    user: AppUser,
    onOpenItem: (String) -> Unit,
    onManager: () -> Unit,
    onAdmin: () -> Unit,
) {
    val items by vm.items.collectAsStateWithLifecycle()
    val stock by vm.stock.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    // Open on the person's own section; their sections come first in the tabs.
    val areas = remember(user.sections) { user.sections + Area.entries.filter { it !in user.sections } }
    var area by rememberSaveable(user.uid) { mutableStateOf(areas.first()) }
    var category by rememberSaveable { mutableStateOf(Category.RAW) }
    var search by rememberSaveable { mutableStateOf("") }
    val today = LocalDate.now()

    val shown = items.filter { item ->
        item.active && if (search.isNotBlank()) {
            item.name.contains(search.trim(), ignoreCase = true)
        } else {
            item.area == area && (!area.hasCategories || item.category == category)
        }
    }
    val active = items.filter { it.active }
    val countedToday = active.count { stock[it.id]?.updatedAt?.isToday() == true }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(settings.restaurantName.ifBlank { "Stock" })
                        Text(
                            "Logged in as ${user.name} · $countedToday/${active.size} counted today",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                actions = {
                    if (user.isManager) IconButton(onClick = onManager) {
                        Icon(Icons.Default.Warning, contentDescription = "Running low")
                    }
                    if (user.isAdmin) IconButton(onClick = onAdmin) {
                        Icon(Icons.Default.Settings, contentDescription = "Admin")
                    }
                    IconButton(onClick = vm::logout) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Log out")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search all items") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
            if (search.isBlank()) {
                PrimaryScrollableTabRow(selectedTabIndex = areas.indexOf(area).coerceAtLeast(0), edgePadding = 8.dp) {
                    areas.forEach { a ->
                        Tab(
                            selected = a == area, onClick = { area = a },
                            text = { Text(if (a in user.sections) "${a.label} ★" else a.label) },
                        )
                    }
                }
                if (area.hasCategories) {
                    ChoiceChips(
                        options = Category.entries,
                        selected = category,
                        label = { it.label },
                        onSelect = { category = it },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
            if (shown.isEmpty()) {
                Text(
                    if (items.isEmpty()) "No items yet. The admin adds items from the Admin screen."
                    else "No items here.",
                    modifier = Modifier.padding(24.dp),
                )
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.id }) { item ->
                    StockItemRow(item, stock[item.id], today, showArea = search.isNotBlank()) {
                        onOpenItem(item.id)
                    }
                }
            }
        }
    }
}

@Composable
fun StockItemRow(
    item: Item,
    record: StockRecord?,
    today: LocalDate,
    showArea: Boolean = false,
    onClick: () -> Unit,
) {
    val usable = record?.usableQty(today) ?: 0.0
    val low = item.minQty > 0 && usable < item.minQty
    val countedToday = record?.updatedAt?.isToday() == true
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        colors = if (low) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleMedium)
                    if (showArea) {
                        Text(
                            listOfNotNull(item.area.label, item.category?.label).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Text(
                    if (record == null) "Not counted" else "${usable.fmt()} ${item.unit}",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (countedToday) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Default.CheckCircle, contentDescription = "Counted today",
                        tint = MaterialTheme.colorScheme.primary)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tag(item.source.short)
                if (low) Tag("Low · min ${item.minQty.fmt()}", MaterialTheme.colorScheme.error.copy(alpha = 0.2f))
                if (record != null && record.expiredQty(today) > 0) {
                    Tag("${record.expiredQty(today).fmt()} expired", MaterialTheme.colorScheme.error.copy(alpha = 0.2f))
                }
            }
            record?.let { r ->
                val batches = r.batches.filter { it.qty > 0 }.sortedBy { it.useBy ?: LocalDate.MAX }
                if (batches.size > 1 || batches.any { it.useBy != null }) {
                    Text(
                        batches.joinToString("  ·  ") { b ->
                            "${b.qty.fmt()} till ${b.useBy?.pretty() ?: "no date"}" +
                                if (b.source != item.source) " (${b.source.short})" else ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "Updated by ${r.updatedByName}${r.updatedAt?.let { " · " + it.pretty() } ?: ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
