package com.stockkeeper.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.stockkeeper.app.data.AppUser
import com.stockkeeper.app.data.Backend
import com.stockkeeper.app.ui.LoginScreen
import com.stockkeeper.app.ui.admin.AdminScreen
import com.stockkeeper.app.ui.manager.ManagerScreen
import com.stockkeeper.app.ui.stock.StockHomeScreen
import com.stockkeeper.app.ui.stock.UpdateStockScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            StockTheme {
                if (Backend.isConfigured) StockApp() else NotConfigured()
            }
        }
    }
}

@Composable
fun StockTheme(content: @Composable () -> Unit) {
    val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicLightColorScheme(LocalContext.current)
    } else {
        lightColorScheme(primary = Color(0xFF2E6B3F), secondary = Color(0xFF8A5A00))
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
private fun NotConfigured() {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            "This build has no Supabase project set. Add supabase.url and supabase.key to " +
                "android/local.properties and build again (see the README)."
        )
    }
}

@Composable
fun StockApp(vm: MainViewModel = viewModel()) {
    val session by vm.session.collectAsStateWithLifecycle()
    when (val s = session) {
        SessionState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        is SessionState.LoggedOut -> LoginScreen(vm, s.message)
        is SessionState.LoggedIn -> LoggedInApp(vm, s.user)
    }
}

@Composable
private fun LoggedInApp(vm: MainViewModel, user: AppUser) {
    // A new back stack for each person who logs in.
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = "home") {
        composable("home") {
            StockHomeScreen(
                vm = vm,
                user = user,
                onOpenItem = { nav.navigate("update/$it") },
                onManager = { nav.navigate("manager") },
                onAdmin = { nav.navigate("admin") },
            )
        }
        composable("update/{itemId}") { entry ->
            UpdateStockScreen(
                vm = vm,
                user = user,
                itemId = entry.arguments?.getString("itemId").orEmpty(),
                onDone = { nav.popBackStack() },
            )
        }
        composable("manager") {
            ManagerScreen(
                vm = vm,
                onBack = { nav.popBackStack() },
                onOpenItem = { nav.navigate("update/$it") },
            )
        }
        composable("admin") {
            AdminScreen(vm = vm, me = user, onBack = { nav.popBackStack() })
        }
    }
}
