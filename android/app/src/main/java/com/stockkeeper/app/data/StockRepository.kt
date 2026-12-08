package com.stockkeeper.app.data

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.time.LocalDate

/** Must match REGION in firebase/functions/src/index.ts. */
const val FUNCTIONS_REGION = "asia-south1"

/** Staff log in with a username and PIN; Firebase Auth stores them as this e-mail. */
fun usernameToEmail(username: String) = "${username.trim().lowercase()}@stock-app.local"

class StockRepository {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseFirestore.getInstance()
    private val functions = FirebaseFunctions.getInstance(FUNCTIONS_REGION)

    // ---------- Auth ----------

    fun authUid(): Flow<String?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.uid) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    suspend fun signIn(username: String, pin: String): String {
        val result = auth.signInWithEmailAndPassword(usernameToEmail(username), pin).await()
        return result.user!!.uid
    }

    fun signOut() = auth.signOut()

    suspend fun fetchUser(uid: String): AppUser? =
        db.collection("users").document(uid).get().await().toUser()

    fun userDoc(uid: String): Flow<UserSnapshot> = callbackFlow {
        val reg = db.collection("users").document(uid).addSnapshotListener { snap, err ->
            if (err != null) {
                close(err); return@addSnapshotListener
            }
            if (snap != null) trySend(UserSnapshot(snap.toUser(), snap.metadata.isFromCache))
        }
        awaitClose { reg.remove() }
    }

    data class UserSnapshot(val user: AppUser?, val fromCache: Boolean)

    /** Keeps a record of who logged in and when. */
    suspend fun recordLogin(user: AppUser) {
        db.collection("logins").add(
            mapOf(
                "uid" to user.uid,
                "name" to user.name,
                "at" to FieldValue.serverTimestamp(),
                "device" to "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            )
        ).await()
    }

    // ---------- Live data ----------

    fun items(): Flow<List<Item>> =
        db.collection("items").listen { snap -> snap.documents.mapNotNull { it.toItem() } }

    fun stock(): Flow<Map<String, StockRecord>> =
        db.collection("stock").listen { snap ->
            snap.documents.mapNotNull { it.toStock() }.associateBy { it.itemId }
        }

    fun users(): Flow<List<AppUser>> =
        db.collection("users").listen { snap -> snap.documents.mapNotNull { it.toUser() } }

    fun settings(): Flow<AppSettings> = callbackFlow {
        val reg = db.collection("settings").document("app").addSnapshotListener { snap, err ->
            if (err != null) {
                close(err); return@addSnapshotListener
            }
            trySend(
                AppSettings(
                    restaurantName = snap?.getString("restaurantName") ?: "",
                    whatsappGroupId = snap?.getString("whatsappGroupId") ?: "",
                    whatsappEnabled = snap?.getBoolean("whatsappEnabled") ?: false,
                )
            )
        }
        awaitClose { reg.remove() }
    }

    // ---------- Writes ----------

    /**
     * Replaces the stock count for [item]. Fails with [StockConflictException] if someone else
     * saved the same item after this screen loaded it ([expectedVersion]).
     */
    suspend fun saveStock(item: Item, batches: List<Batch>, expectedVersion: Long, user: AppUser) {
        val ref = db.collection("stock").document(item.id)
        val historyRef = db.collection("stockHistory").document()
        try {
            db.runTransaction { tx ->
                val current = tx.get(ref)
                val currentVersion = current.getLong("version") ?: 0L
                if (currentVersion != expectedVersion) {
                    throw StockConflictException(current.getString("updatedByName") ?: "Someone")
                }
                val batchMaps = batches.map {
                    mapOf(
                        "qty" to it.qty,
                        "useBy" to it.useBy?.toString(),
                        "source" to it.source.name,
                    )
                }
                val data = mapOf(
                    "itemId" to item.id,
                    "batches" to batchMaps,
                    "totalQty" to batches.sumOf { it.qty },
                    "updatedBy" to user.uid,
                    "updatedByName" to user.name,
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "version" to currentVersion + 1,
                )
                tx.set(ref, data)
                // Every count is kept, so order quantities can be predicted later.
                tx.set(
                    historyRef,
                    data + mapOf(
                        "itemName" to item.name,
                        "unit" to item.unit,
                        "area" to item.area.name,
                        "category" to item.category?.name,
                    )
                )
                null
            }.await()
        } catch (e: Exception) {
            val conflict = generateSequence(e as Throwable) { it.cause }
                .filterIsInstance<StockConflictException>().firstOrNull()
            throw conflict ?: e
        }
    }

    suspend fun saveItem(item: Item) {
        val data = mapOf(
            "name" to item.name.trim(),
            "area" to item.area.name,
            "category" to (if (item.area.hasCategories) item.category?.name else null),
            "source" to item.source.name,
            "unit" to item.unit.trim(),
            "minQty" to item.minQty,
            "active" to item.active,
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        if (item.id.isEmpty()) db.collection("items").add(data).await()
        else db.collection("items").document(item.id).set(data, SetOptions.merge()).await()
    }

    suspend fun saveSettings(settings: AppSettings) {
        db.collection("settings").document("app").set(
            mapOf(
                "restaurantName" to settings.restaurantName.trim(),
                "whatsappGroupId" to settings.whatsappGroupId.trim(),
                "whatsappEnabled" to settings.whatsappEnabled,
            ),
            SetOptions.merge(),
        ).await()
    }

    // ---------- Cloud Functions (need the Admin SDK) ----------

    suspend fun createUser(name: String, username: String, pin: String, role: Role) {
        call(
            "createUser",
            mapOf("name" to name, "username" to username, "pin" to pin, "role" to role.name)
        )
    }

    suspend fun updateUser(uid: String, role: Role? = null, active: Boolean? = null, pin: String? = null) {
        val data = mutableMapOf<String, Any>("uid" to uid)
        role?.let { data["role"] = it.name }
        active?.let { data["active"] = it }
        pin?.let { data["pin"] = it }
        call("updateUser", data)
    }

    suspend fun bootstrapAdmin(name: String, username: String, pin: String) {
        call("bootstrapAdmin", mapOf("name" to name, "username" to username, "pin" to pin))
    }

    /** Builds tonight's report now and sends it to the WhatsApp group. Returns the text. */
    suspend fun sendReportNow(): String {
        val result = call("sendReportNow", emptyMap<String, Any>())
        @Suppress("UNCHECKED_CAST")
        return ((result as? Map<String, Any?>)?.get("text") as? String) ?: ""
    }

    private suspend fun call(name: String, data: Map<String, Any?>): Any? =
        functions.getHttpsCallable(name).call(data).await().getData()

    // ---------- Mapping ----------

    private fun <T> Query.listen(map: (com.google.firebase.firestore.QuerySnapshot) -> T): Flow<T> =
        callbackFlow {
            val reg = addSnapshotListener { snap, err ->
                if (err != null) {
                    close(err); return@addSnapshotListener
                }
                if (snap != null) trySend(map(snap))
            }
            awaitClose { reg.remove() }
        }

    private fun DocumentSnapshot.toUser(): AppUser? {
        if (!exists()) return null
        return AppUser(
            uid = id,
            name = getString("name") ?: "",
            username = getString("username") ?: "",
            role = enumOrNull<Role>(getString("role")) ?: Role.STAFF,
            active = getBoolean("active") ?: false,
        )
    }

    private fun DocumentSnapshot.toItem(): Item? {
        val area = enumOrNull<Area>(getString("area")) ?: return null
        return Item(
            id = id,
            name = getString("name") ?: "",
            area = area,
            category = enumOrNull<Category>(getString("category")),
            source = enumOrNull<Source>(getString("source")) ?: Source.ONSITE,
            unit = getString("unit") ?: "",
            minQty = getDouble("minQty") ?: 0.0,
            active = getBoolean("active") ?: true,
        )
    }

    private fun DocumentSnapshot.toStock(): StockRecord? {
        @Suppress("UNCHECKED_CAST")
        val raw = get("batches") as? List<Map<String, Any?>> ?: emptyList()
        val batches = raw.map { m ->
            Batch(
                qty = (m["qty"] as? Number)?.toDouble() ?: 0.0,
                useBy = (m["useBy"] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                source = enumOrNull<Source>(m["source"] as? String) ?: Source.ONSITE,
            )
        }
        return StockRecord(
            itemId = id,
            batches = batches,
            updatedBy = getString("updatedBy") ?: "",
            updatedByName = getString("updatedByName") ?: "",
            updatedAt = getTimestamp("updatedAt")?.toDate(),
            version = getLong("version") ?: 0L,
        )
    }

    private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } }
}
