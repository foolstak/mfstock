package com.stockkeeper.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.stockkeeper.app.MainViewModel
import com.stockkeeper.app.ui.common.friendlyError
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(vm: MainViewModel, message: String?) {
    var username by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var error by remember(message) { mutableStateOf(message) }
    var busy by remember { mutableStateOf(false) }
    var showSetup by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Stock Keeper", style = MaterialTheme.typography.headlineMedium)
        Text("Log in with your own name so updates are recorded against you.",
            style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = username, onValueChange = { username = it.trim() },
            label = { Text("Username") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = pin, onValueChange = { pin = it.filter(Char::isDigit) },
            label = { Text("PIN") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = {
                busy = true; error = null
                scope.launch {
                    error = vm.login(username, pin)
                    busy = false
                }
            },
            enabled = !busy && username.isNotBlank() && pin.length >= 6,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) CircularProgressIndicator(Modifier.height(20.dp)) else Text("Log in")
        }
        Spacer(Modifier.height(32.dp))
        TextButton(onClick = { showSetup = true }) { Text("First-time setup: create the admin") }
    }

    if (showSetup) FirstAdminDialog(vm, onDone = { u, msg ->
        showSetup = false
        if (u != null) username = u
        error = msg
    })
}

@Composable
private fun FirstAdminDialog(vm: MainViewModel, onDone: (String?, String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { onDone(null, null) },
        title = { Text("Create the first admin") },
        text = {
            Column {
                Text("This only works once, before anyone else has been set up.")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(name, { name = it }, label = { Text("Your name") }, singleLine = true)
                OutlinedTextField(username, { username = it.trim().lowercase() },
                    label = { Text("Username") }, singleLine = true)
                OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(12) },
                    label = { Text("PIN (6+ digits)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && name.isNotBlank() && username.isNotBlank() && pin.length >= 6,
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            vm.repo.bootstrapAdmin(name.trim(), username, pin)
                            onDone(username, "Admin created. Log in with your PIN.")
                        } catch (e: Exception) {
                            error = friendlyError(e)
                        }
                        busy = false
                    }
                },
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = { onDone(null, null) }) { Text("Cancel") } },
    )
}
