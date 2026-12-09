package com.stockkeeper.app.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Date

// Rows as they come from Supabase, both from normal queries and from live-update messages.
// The live messages can carry numbers and JSON as text, so the serializers below accept both.

@Serializable
internal data class ProfileRow(
    val id: String,
    val name: String,
    val email: String,
    val role: String,
    @Serializable(TextListSerializer::class) val sections: List<String> = emptyList(),
    val active: Boolean = true,
)

@Serializable
internal data class ItemRow(
    val id: String,
    val name: String,
    val area: String,
    val category: String? = null,
    val source: String,
    val unit: String,
    @SerialName("min_qty") @Serializable(FlexibleDouble::class) val minQty: Double = 0.0,
    val active: Boolean = true,
)

@Serializable
internal data class BatchJson(
    @Serializable(FlexibleDouble::class) val qty: Double,
    @SerialName("use_by") val useBy: String? = null,
    val source: String,
)

@Serializable
internal data class StockRow(
    @SerialName("item_id") val itemId: String,
    @Serializable(BatchListSerializer::class) val batches: List<BatchJson> = emptyList(),
    @SerialName("updated_by") val updatedBy: String? = null,
    @SerialName("updated_by_name") val updatedByName: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @Serializable(FlexibleLong::class) val version: Long = 0,
)

@Serializable
internal data class SettingsRow(
    val id: Int = 1,
    @SerialName("restaurant_name") val restaurantName: String = "",
    @SerialName("whatsapp_group_id") val whatsappGroupId: String = "",
    @SerialName("whatsapp_enabled") val whatsappEnabled: Boolean = false,
)

/** Accepts a Postgres text[] as a JSON list or as text like {KITCHEN,STALL}. */
internal object TextListSerializer :
    JsonTransformingSerializer<List<String>>(ListSerializer(String.serializer())) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonPrimitive && element.isString) {
            JsonArray(
                element.content.trim('{', '}').split(',')
                    .map { it.trim().trim('"') }.filter { it.isNotEmpty() }.map { JsonPrimitive(it) }
            )
        } else element
}

/** Accepts 4, 4.5 or "4.5". */
internal object FlexibleDouble : KSerializer<Double> {
    override val descriptor = PrimitiveSerialDescriptor("FlexibleDouble", PrimitiveKind.DOUBLE)
    override fun serialize(encoder: Encoder, value: Double) = encoder.encodeDouble(value)
    override fun deserialize(decoder: Decoder): Double =
        if (decoder is JsonDecoder) decoder.decodeJsonElement().jsonPrimitive.let { p ->
            p.content.toDoubleOrNull() ?: p.double
        } else decoder.decodeDouble()
}

/** Accepts 7 or "7". */
internal object FlexibleLong : KSerializer<Long> {
    override val descriptor = PrimitiveSerialDescriptor("FlexibleLong", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeLong(value)
    override fun deserialize(decoder: Decoder): Long =
        if (decoder is JsonDecoder) decoder.decodeJsonElement().jsonPrimitive.content.toDouble().toLong()
        else decoder.decodeLong()
}

/** Accepts the batch list as JSON or as JSON inside a string. */
internal object BatchListSerializer :
    JsonTransformingSerializer<List<BatchJson>>(ListSerializer(BatchJson.serializer())) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonPrimitive && element.isString) Json.parseToJsonElement(element.content) else element
}

private val postgresTimestamp: DateTimeFormatter = DateTimeFormatterBuilder()
    .append(DateTimeFormatter.ISO_LOCAL_DATE)
    .optionalStart().appendLiteral('T').optionalEnd()
    .optionalStart().appendLiteral(' ').optionalEnd()
    .appendPattern("HH:mm:ss")
    .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
    .appendPattern("[XXX][XX][X]")
    .toFormatter()

/** Reads both "2026-12-08T17:17:00.123+00:00" and "2026-12-08 17:17:00.123+00". */
internal fun parseTimestamp(text: String?): Date? = text?.let {
    runCatching { Date.from(OffsetDateTime.parse(it, postgresTimestamp).toInstant()) }.getOrNull()
}
