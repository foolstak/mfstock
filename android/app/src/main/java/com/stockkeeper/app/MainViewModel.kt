package com.stockkeeper.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stockkeeper.app.data.AppSettings
import com.stockkeeper.app.data.AppUser
import com.stockkeeper.app.data.Item
import com.stockkeeper.app.data.StockRecord
import com.stockkeeper.app.data.StockRepository
import com.stockkeeper.app.ui.common.friendlyError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

sealed interface SessionState {
    data object Loading : SessionState
    data class LoggedOut(val message: String? = null) : SessionState
    data class LoggedIn(val user: AppUser) : SessionState
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel : ViewModel() {
    val repo = StockRepository()

    private val logoutMessage = MutableStateFlow<String?>(null)

    val session: StateFlow<SessionState> = repo.authUid().flatMapLatest { uid ->
        if (uid == null) {
            logoutMessage.map { SessionState.LoggedOut(it) }
        } else {
            repo.userDoc(uid)
                // A first read from an empty offline cache says nothing; wait for the server.
                .filter { it.user != null || !it.fromCache }
                .map { snap ->
                    val user = snap.user
                    if (user != null && user.active) {
                        SessionState.LoggedIn(user)
                    } else {
                        val msg = if (user == null) "This login has no staff profile. Ask the admin."
                        else "This account has been disabled. Ask the admin."
                        logoutMessage.value = msg
                        repo.signOut()
                        SessionState.LoggedOut(msg)
                    }
                }
                .catch { emit(SessionState.LoggedOut(friendlyError(it))) }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionState.Loading)

    private val uid = session.map { (it as? SessionState.LoggedIn)?.user?.uid }.distinctUntilChanged()

    /** Live Firestore data, only while someone is logged in. */
    private fun <T> live(default: T, source: () -> Flow<T>): StateFlow<T> =
        uid.flatMapLatest { if (it == null) flowOf(default) else source().catch { emit(default) } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, default)

    val items: StateFlow<List<Item>> = live(emptyList()) {
        repo.items().map { list -> list.sortedBy { it.name.lowercase() } }
    }
    val stock: StateFlow<Map<String, StockRecord>> = live(emptyMap()) { repo.stock() }
    val users: StateFlow<List<AppUser>> = live(emptyList()) {
        repo.users().map { list -> list.sortedBy { it.name.lowercase() } }
    }
    val settings: StateFlow<AppSettings> = live(AppSettings()) { repo.settings() }

    /** Returns an error message, or null when logged in. */
    suspend fun login(username: String, pin: String): String? {
        logoutMessage.value = null
        return try {
            val uid = repo.signIn(username, pin)
            val user = repo.fetchUser(uid)
            if (user == null || !user.active) {
                repo.signOut()
                return if (user == null) "This login has no staff profile. Ask the admin."
                else "This account has been disabled. Ask the admin."
            }
            runCatching { repo.recordLogin(user) }
            null
        } catch (e: Exception) {
            friendlyError(e)
        }
    }

    fun logout() {
        logoutMessage.value = null
        repo.signOut()
    }
}
