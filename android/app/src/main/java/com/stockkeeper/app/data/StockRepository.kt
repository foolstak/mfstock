package com.stockkeeper.app.data

import com.stockkeeper.app.BuildConfig
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.decodeRecord
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.util.UUID

/** A message from the server meant for the person using the app. */
class ServerMessageException(message: String) : Exception(message)

object Backend {
    val isConfigured: Boolean =
        BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_KEY.isNotBlank()

    val client by lazy {
        createSupabaseClient(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY) {
            install(Auth)
            install(Postgrest)
            install(Realtime)
            install(Functions)
        }
    }
}

class StockRepository {
    private val client get() = Backend.client

    // ---------- Auth ----------

    /** The logged-in user's id, or null. Waits while a stored login is being restored. */
    fun authUid(): Flow<String?> = client.auth.sessionStatus
        .filter { it is SessionStatus.Authenticated || it is SessionStatus.NotAuthenticated }
        .map { (it as? SessionStatus.Authenticated)?.session?.user?.id }
        .distinctUntilChanged()

    suspend fun signIn(email: String, password: String): String {
        val address = email.trim().lowercase()
        client.auth.signInWith(Email) {
            this.email = address
            this.password = password
        }
        return client.auth.currentUserOrNull()?.id ?: error("Login failed.")
    }

    suspend fun signOut() {
        runCatching { client.auth.signOut() }
            .onFailure { client.auth.clearSession() }
    }

    suspend fun fetchUser(uid: String): AppUser? =
        client.from("profiles").select { filter { eq("id", uid) } }
            .decodeSingleOrNull<ProfileRow>()?.toUser()

    /** Keeps a record of who logged in and when. */
    suspend fun recordLogin(user: AppUser) {
        client.from("logins").insert(buildJsonObject {
            put("name", user.name)
            put("device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        })
    }

    // ---------- Live data ----------

    fun items(): Flow<List<Item>> =
        liveTable<ItemRow>("items", "id") { it.id }.map { rows -> rows.mapNotNull { it.toItem() } }

    fun stock(): Flow<Map<String, StockRecord>> =
        liveTable<StockRow>("stock", "item_id") { it.itemId }
            .map { rows -> rows.map { it.toStock() }.filter { it.version > 0 }.associateBy { it.itemId } }

    fun users(): Flow<List<AppUser>> =
        liveTable<ProfileRow>("profiles", "id") { it.id }.map { rows -> rows.map { it.toUser() } }

    fun settings(): Flow<AppSettings> =
        liveTable<SettingsRow>("settings", "id") { it.id.toString() }
            .map { rows -> rows.firstOrNull()?.toSettings() ?: AppSettings() }

    /**
     * A table kept up to date on this phone: loaded once, then changed row by row as Supabase
     * reports inserts, updates and deletes. Only changed rows travel, which keeps the project
     * well inside the free plan's data allowance. If the live connection drops and comes back,
     * the whole table is loaded again so nothing is missed.
     */
    private inline fun <reified T : Any> liveTable(
        table: String,
        keyColumn: String,
        crossinline keyOf: (T) -> String,
    ): Flow<List<T>> = channelFlow {
        val channel = client.channel("$table-${UUID.randomUUID()}")
        val events = Channel<PostgresAction?>(Channel.UNLIMITED) // null = load everything again
        val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") { this.table = table }
        launch(start = CoroutineStart.UNDISPATCHED) { changes.collect { events.send(it) } }
        try {
            channel.subscribe()
            val subscribedInTime = withTimeoutOrNull(5_000) {
                channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED }
            } != null
            events.send(null)
            launch {
                var skipNext = subscribedInTime
                channel.status.collect {
                    if (it == RealtimeChannel.Status.SUBSCRIBED) {
                        if (skipNext) skipNext = false else events.send(null)
                    }
                }
            }

            val rows = LinkedHashMap<String, T>()
            for (event in events) {
                when (event) {
                    null -> {
                        val all = client.from(table).select().decodeList<T>()
                        rows.clear()
                        all.forEach { rows[keyOf(it)] = it }
                    }
                    is PostgresAction.Insert -> event.decodeRecord<T>().let { rows[keyOf(it)] = it }
                    is PostgresAction.Update -> event.decodeRecord<T>().let { rows[keyOf(it)] = it }
                    is PostgresAction.Delete ->
                        event.oldRecord[keyColumn]?.jsonPrimitive?.contentOrNull?.let { rows.remove(it) }
                    else -> continue
                }
                send(rows.values.toList())
            }
        } finally {
            withContext(NonCancellable) { runCatching { client.realtime.removeChannel(channel) } }
        }
    }.retryWhen { _, attempt ->
        delay((1_000L shl attempt.coerceAtMost(5).toInt())) // 1 s, 2 s, 4 s … up to 32 s
        true
    }

    // ---------- Writes ----------

    /**
     * Replaces the stock count for [item]. Fails with [StockConflictException] if someone else
     * saved the same item after this screen loaded it ([expectedVersion]).
     */
    suspend fun saveStock(item: Item, batches: List<Batch>, expectedVersion: Long, @Suppress("UNUSED_PARAMETER") user: AppUser) {
        try {
            client.postgrest.rpc("save_stock", buildJsonObject {
                put("p_item_id", item.id)
                put("p_batches", buildJsonArray {
                    batches.forEach { b ->
                        add(buildJsonObject {
                            put("qty", b.qty)
                            put("use_by", b.useBy?.toString())
                            put("source", b.source.name)
                        })
                    }
                })
                put("p_expected_version", expectedVersion)
            })
        } catch (e: PostgrestRestException) {
            val conflict = Regex("CONFLICT:([^\\n]*)").find(e.error + "\n" + e.message)
            if (conflict != null) throw StockConflictException(conflict.groupValues[1].trim().ifEmpty { "Someone" })
            throw ServerMessageException(e.error)
        }
    }

    suspend fun saveItem(item: Item) {
        val data = buildJsonObject {
            put("name", item.name.trim())
            put("area", item.area.name)
            put("category", if (item.area.hasCategories) item.category?.name else null)
            put("source", item.source.name)
            put("unit", item.unit.trim())
            put("min_qty", item.minQty)
            put("active", item.active)
            put("updated_at", java.time.Instant.now().toString())
        }
        if (item.id.isEmpty()) client.from("items").insert(data)
        else client.from("items").update(data) { filter { eq("id", item.id) } }
    }

    suspend fun saveSettings(settings: AppSettings) {
        client.from("settings").update(buildJsonObject {
            put("restaurant_name", settings.restaurantName.trim())
            put("whatsapp_group_id", settings.whatsappGroupId.trim())
            put("whatsapp_enabled", settings.whatsappEnabled)
        }) { filter { eq("id", 1) } }
    }

    // ---------- Server functions (they need the service key) ----------

    suspend fun createUser(name: String, email: String, password: String, role: Role, sections: List<Area>) {
        callFunction("admin-users", buildJsonObject {
            put("action", "create"); put("name", name); put("email", email)
            put("password", password); put("role", role.name)
            put("sections", buildJsonArray { sections.forEach { add(JsonPrimitive(it.name)) } })
        })
    }

    /** Changes only the details given; a null leaves that detail as it is. */
    suspend fun updateUser(
        uid: String,
        name: String? = null,
        email: String? = null,
        role: Role? = null,
        sections: List<Area>? = null,
        active: Boolean? = null,
        password: String? = null,
    ) {
        callFunction("admin-users", buildJsonObject {
            put("action", "update"); put("uid", uid)
            name?.let { put("name", it) }
            email?.let { put("email", it) }
            role?.let { put("role", it.name) }
            sections?.let { list -> put("sections", buildJsonArray { list.forEach { add(JsonPrimitive(it.name)) } }) }
            active?.let { put("active", it) }
            password?.let { put("password", it) }
        })
    }

    /** Deletes the person's login. Their past counts stay, still showing their name. */
    suspend fun deleteUser(uid: String) {
        callFunction("admin-users", buildJsonObject { put("action", "delete"); put("uid", uid) })
    }

    suspend fun bootstrapAdmin(name: String, email: String, password: String) {
        callFunction("admin-users", buildJsonObject {
            put("action", "bootstrap"); put("name", name); put("email", email); put("password", password)
        })
    }

    /** Builds tonight's report now and sends it to the WhatsApp group. Returns the text. */
    suspend fun sendReportNow(): String =
        callFunction("send-report", JsonObject(emptyMap()))["text"]?.jsonPrimitive?.contentOrNull ?: ""

    private suspend fun callFunction(name: String, body: JsonObject): JsonObject {
        val response = client.functions.invoke(name, body)
        val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        if (json["ok"]?.jsonPrimitive?.booleanOrNull != true) {
            throw ServerMessageException(json["error"]?.jsonPrimitive?.contentOrNull ?: "The server refused the request.")
        }
        return json
    }

    // ---------- Mapping ----------

    private fun ProfileRow.toUser() = AppUser(
        uid = id,
        name = name,
        email = email,
        role = enumOrNull<Role>(role) ?: Role.STAFF,
        sections = sections.mapNotNull { enumOrNull<Area>(it) }.sortedBy { it.ordinal },
        active = active,
    )

    private fun ItemRow.toItem(): Item? {
        val area = enumOrNull<Area>(area) ?: return null
        return Item(
            id = id,
            name = name,
            area = area,
            category = enumOrNull<Category>(category),
            source = enumOrNull<Source>(source) ?: Source.ONSITE,
            unit = unit,
            minQty = minQty,
            active = active,
        )
    }

    private fun StockRow.toStock() = StockRecord(
        itemId = itemId,
        batches = batches.map { b ->
            Batch(
                qty = b.qty,
                useBy = b.useBy?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                source = enumOrNull<Source>(b.source) ?: Source.ONSITE,
            )
        },
        updatedBy = updatedBy.orEmpty(),
        updatedByName = updatedByName.orEmpty(),
        updatedAt = parseTimestamp(updatedAt),
        version = version,
    )

    private fun SettingsRow.toSettings() = AppSettings(
        restaurantName = restaurantName,
        whatsappGroupId = whatsappGroupId,
        whatsappEnabled = whatsappEnabled,
    )

    private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } }
}
