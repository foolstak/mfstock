@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockkeeper.app.ui.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stockkeeper.app.MainViewModel
import com.stockkeeper.app.data.AppUser
import com.stockkeeper.app.data.Area
import com.stockkeeper.app.data.Category
import com.stockkeeper.app.data.Item
import com.stockkeeper.app.data.Role
import com.stockkeeper.app.data.Source
import com.stockkeeper.app.ui.EmailField
import com.stockkeeper.app.ui.PasswordField
import com.stockkeeper.app.ui.common.ChoiceChips
import com.stockkeeper.app.ui.common.MultiChoiceChips
import com.stockkeeper.app.ui.looksLikeEmail
import com.stockkeeper.app.ui.common.fmt
import com.stockkeeper.app.ui.common.friendlyError
import kotlinx.coroutines.launch

private val UNIT_SUGGESTIONS = listOf("kg", "g", "litre", "ml", "pcs", "packet", "box", "tray", "tub", "bottle", "roll")

@Composable
fun AdminScreen(vm: MainViewModel, me: AppUser, onBack: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var editingItem by remember { mutableStateOf<Item?>(null) }
    var editingUser by remember { mutableStateOf<AppUser?>(null) }
    var addingUser by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    /** Runs a server call and shows its outcome at the bottom of the screen. */
    fun run(success: String?, block: suspend () -> Unit) = scope.launch {
        try {
            block(); success?.let { snackbar.showSnackbar(it) }
        } catch (e: Exception) {
            snackbar.showSnackbar(friendlyError(e))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Admin") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        floatingActionButton = {
            when (tab) {
                0 -> ExtendedFloatingActionButton(
                    onClick = { editingItem = Item() },
                    icon = { Icon(Icons.Default.Add, null) }, text = { Text("Add item") },
                )
                1 -> ExtendedFloatingActionButton(
                    onClick = { addingUser = true },
                    icon = { Icon(Icons.Default.Add, null) }, text = { Text("Add person") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = tab) {
                listOf("Items", "People", "WhatsApp").forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                }
            }
            when (tab) {
                0 -> ItemsTab(vm, onEdit = { editingItem = it })
                1 -> UsersTab(vm, me, onEdit = { editingUser = it })
                2 -> SettingsTab(vm, ::run)
            }
        }
    }

    editingItem?.let { item ->
        ItemDialog(
            initial = item,
            onDismiss = { editingItem = null },
            onSave = { updated ->
                editingItem = null
                run("Saved ${updated.name}") { vm.repo.saveItem(updated) }
            },
        )
    }
    if (addingUser || editingUser != null) {
        PersonDialog(
            existing = editingUser,
            me = me,
            onDismiss = { addingUser = false; editingUser = null },
            onCreate = { name, email, password, role, sections ->
                addingUser = false
                run("Added $name") { vm.repo.createUser(name, email, password, role, sections) }
            },
            onUpdate = { u, name, email, role, sections, active, password ->
                editingUser = null
                run("Saved ${name}") {
                    vm.repo.updateUser(
                        uid = u.uid,
                        name = name.takeIf { it != u.name },
                        email = email.takeIf { it != u.email },
                        role = role.takeIf { it != u.role },
                        sections = sections.takeIf { it != u.sections },
                        active = active.takeIf { it != u.active },
                        password = password.ifEmpty { null },
                    )
                }
            },
            onDelete = { u ->
                editingUser = null
                run("Deleted ${u.name}") { vm.repo.deleteUser(u.uid) }
            },
        )
    }
}

// ---------------- Items ----------------

@Composable
private fun ItemsTab(vm: MainViewModel, onEdit: (Item) -> Unit) {
    val items by vm.items.collectAsStateWithLifecycle()
    val groups = items.groupBy { it.area to it.category }
        .toSortedMap(compareBy({ it.first.ordinal }, { it.second?.ordinal ?: -1 }))
    LazyColumn(Modifier.fillMaxSize()) {
        if (items.isEmpty()) item {
            Text("No items yet. Tap \"Add item\" to set up what staff will count.", Modifier.padding(16.dp))
        }
        groups.forEach { (key, list) ->
            item(key = "${key.first}-${key.second}") {
                Text(
                    listOfNotNull(key.first.label, key.second?.label).joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                )
            }
            items(list, key = { it.id }) { item ->
                ListItem(
                    headlineContent = { Text(item.name + if (!item.active) " (hidden)" else "") },
                    supportingContent = {
                        Text(
                            "${item.source.label} · unit: ${item.unit}" +
                                if (item.minQty > 0) " · low below ${item.minQty.fmt()}" else ""
                        )
                    },
                    modifier = Modifier.clickable { onEdit(item) },
                )
                HorizontalDivider()
            }
        }
        item { Spacer(Modifier.height(96.dp)) }
    }
}

@Composable
private fun ItemDialog(initial: Item, onDismiss: () -> Unit, onSave: (Item) -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var area by remember { mutableStateOf(initial.area) }
    var category by remember { mutableStateOf(initial.category ?: Category.RAW) }
    var source by remember { mutableStateOf(initial.source) }
    var unit by remember { mutableStateOf(initial.unit) }
    var minQty by remember { mutableStateOf(if (initial.minQty > 0) initial.minQty.fmt() else "") }
    var active by remember { mutableStateOf(initial.active) }
    val minValue = if (minQty.isBlank()) 0.0 else minQty.toDoubleOrNull()
    val valid = name.isNotBlank() && unit.isNotBlank() && minValue != null && minValue >= 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isEmpty()) "Add item" else "Edit item") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Item name") }, singleLine = true)
                Label("Section")
                ChoiceChips(Area.entries, area, { it.label }, { area = it })
                if (area.hasCategories) {
                    Label("Type")
                    ChoiceChips(Category.entries, category, { it.label }, { category = it })
                }
                Label("Comes from")
                ChoiceChips(Source.entries, source, { it.label }, { source = it })
                Label("Unit staff count in")
                OutlinedTextField(unit, { unit = it }, label = { Text("Unit, e.g. kg, tub, packet") },
                    singleLine = true)
                ChoiceChips(UNIT_SUGGESTIONS, unit, { it }, { unit = it })
                Label("Running low below")
                OutlinedTextField(
                    minQty, { v -> minQty = v.filter { it.isDigit() || it == '.' } },
                    label = { Text("Minimum ${unit.ifBlank { "units" }} (blank = don't flag)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                if (initial.id.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Show to staff", Modifier.weight(1f))
                        Switch(checked = active, onCheckedChange = { active = it })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(
                    initial.copy(
                        name = name.trim(), area = area,
                        category = if (area.hasCategories) category else null,
                        source = source, unit = unit.trim(), minQty = minValue ?: 0.0, active = active,
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
}

// ---------------- People ----------------

@Composable
private fun UsersTab(vm: MainViewModel, me: AppUser, onEdit: (AppUser) -> Unit) {
    val users by vm.users.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text(
                "Tap a person to change their details, sections or password, or to delete them.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp),
            )
        }
        items(users, key = { it.uid }) { u ->
            ListItem(
                headlineContent = {
                    Text(u.name + (if (u.uid == me.uid) " (you)" else "") + if (!u.active) " · switched off" else "")
                },
                supportingContent = {
                    Column {
                        Text(u.email)
                        Text(
                            u.role.label + " · " +
                                (u.sections.joinToString { it.label }.ifEmpty { "No section" })
                        )
                    }
                },
                modifier = Modifier.clickable { onEdit(u) },
            )
            HorizontalDivider()
        }
        item { Spacer(Modifier.height(96.dp)) }
    }
}

/** Adds a person ([existing] = null) or changes one. */
@Composable
private fun PersonDialog(
    existing: AppUser?,
    me: AppUser,
    onDismiss: () -> Unit,
    onCreate: (String, String, String, Role, List<Area>) -> Unit,
    onUpdate: (AppUser, String, String, Role, List<Area>, Boolean, String) -> Unit,
    onDelete: (AppUser) -> Unit,
) {
    val isMe = existing?.uid == me.uid
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var email by remember { mutableStateOf(existing?.email ?: "") }
    var password by remember { mutableStateOf("") }
    var role by remember { mutableStateOf(existing?.role ?: Role.STAFF) }
    var sections by remember { mutableStateOf(existing?.sections?.toSet() ?: emptySet()) }
    var active by remember { mutableStateOf(existing?.active ?: true) }
    var confirmDelete by remember { mutableStateOf(false) }

    val passwordOk = if (existing == null) password.length >= 6 else password.isEmpty() || password.length >= 6
    val valid = name.isNotBlank() && looksLikeEmail(email) && passwordOk

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add person" else "Edit ${existing.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                EmailField(email, { email = it })
                PasswordField(
                    password, { password = it },
                    label = if (existing == null) "Password (6+ characters)" else "New password (leave blank to keep)",
                )
                Label("Sections")
                MultiChoiceChips(Area.entries, sections, { it.label }, { sections = it })
                Label("Role")
                if (isMe) Text("${role.label} (you can't change your own role)")
                else ChoiceChips(Role.entries, role, { it.label }, { role = it })
                if (existing != null && !isMe) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Text("Can log in", Modifier.weight(1f))
                        Switch(checked = active, onCheckedChange = { active = it })
                    }
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("Delete this person", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val chosen = sections.sortedBy { it.ordinal }
                val address = email.trim().lowercase()
                if (existing == null) onCreate(name.trim(), address, password, role, chosen)
                else onUpdate(existing, name.trim(), address, role, chosen, active, password)
            }) { Text(if (existing == null) "Add" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${existing.name}?") },
            text = {
                Text(
                    "${existing.name} will no longer be able to log in. Stock they counted stays, " +
                        "still showing their name. To stop them for now but keep the login, " +
                        "switch off \"Can log in\" instead."
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete(existing) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

// ---------------- WhatsApp ----------------

@Composable
private fun SettingsTab(vm: MainViewModel, run: (String?, suspend () -> Unit) -> Any) {
    val saved by vm.settings.collectAsStateWithLifecycle()
    var form by remember { mutableStateOf(saved) }
    LaunchedEffect(saved) { form = saved }
    Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
        OutlinedTextField(
            form.restaurantName, { form = form.copy(restaurantName = it) },
            label = { Text("Restaurant name (shown in the report)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            form.whatsappGroupId, { form = form.copy(whatsappGroupId = it.trim()) },
            label = { Text("WhatsApp group ID") },
            placeholder = { Text("e.g. 120363012345678901@g.us") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "The group ID comes from your WhatsApp gateway's dashboard (see the README).",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            Text("Send the stock report every night at 10:30 pm", Modifier.weight(1f))
            Switch(checked = form.whatsappEnabled, onCheckedChange = { form = form.copy(whatsappEnabled = it) })
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { run("Settings saved") { vm.repo.saveSettings(form) } },
            enabled = form != saved,
        ) { Text("Save") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { run("Report sent to the WhatsApp group") { vm.repo.sendReportNow() } }) {
            Text("Send a test report now")
        }
    }
}

