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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.stockkeeper.app.MainViewModel
import com.stockkeeper.app.ui.common.friendlyError
import kotlinx.coroutines.launch

/** Loose check used to enable buttons; the server checks properly. */
fun looksLikeEmail(text: String) = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$").matches(text.trim())

@Composable
fun EmailField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.trim()) },
        label = { Text("E-mail address") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        isError = value.isNotEmpty() && !looksLikeEmail(value),
        modifier = modifier,
    )
}

@Composable
fun PasswordField(
    value: String,
    onChange: (String) -> Unit,
    label: String = "Password",
    modifier: Modifier = Modifier,
) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange,
        label = { Text(label) }, singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show") } },
        modifier = modifier,
    )
}

@Composable
fun LoginScreen(vm: MainViewModel, message: String?) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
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
        Text("Log in as yourself so updates are recorded against you.",
            style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        EmailField(email, { email = it }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        PasswordField(password, { password = it }, modifier = Modifier.fillMaxWidth())
        error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = {
                busy = true; error = null
                scope.launch {
                    error = vm.login(email, password)
                    busy = false
                }
            },
            enabled = !busy && looksLikeEmail(email) && password.length >= 6,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) CircularProgressIndicator(Modifier.height(20.dp)) else Text("Log in")
        }
        Text(
            "Forgot your password? Ask the admin to set a new one.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 12.dp),
        )
        Spacer(Modifier.height(32.dp))
        TextButton(onClick = { showSetup = true }) { Text("First-time setup: create the admin") }
    }

    if (showSetup) FirstAdminDialog(vm, onDone = { e, msg ->
        showSetup = false
        if (e != null) email = e
        error = msg
    })
}

@Composable
private fun FirstAdminDialog(vm: MainViewModel, onDone: (String?, String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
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
                EmailField(email, { email = it })
                PasswordField(password, { password = it }, label = "Password (6+ characters)")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && name.isNotBlank() && looksLikeEmail(email) && password.length >= 6,
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            vm.repo.bootstrapAdmin(name.trim(), email.lowercase(), password)
                            onDone(email, "Admin created. Log in with your password.")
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
