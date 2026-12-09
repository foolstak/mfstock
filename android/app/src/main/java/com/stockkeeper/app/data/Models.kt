package com.stockkeeper.app.data

import java.time.LocalDate
import java.util.Date

/** The four parts of the restaurant that stock is counted in. */
enum class Area(val label: String, val hasCategories: Boolean) {
    KITCHEN("Kitchen", true),
    STALL("Stall", true),
    FOH("FOH", false),
    TOILETS("Toilets", false),
}

/** Kitchen and Stall are split into raw ingredients and premade items. */
enum class Category(val label: String) {
    RAW("Raw ingredients"),
    PREMADE("Premade"),
}

enum class Source(val label: String, val short: String) {
    FRANCHISOR("From franchisor", "Franchisor"),
    ONSITE("Made onsite", "Onsite"),
}

enum class Role(val label: String) {
    STAFF("Staff"),
    MANAGER("Manager"),
    ADMIN("Admin"),
}

/** An item the admin has set up for stock counting. */
data class Item(
    val id: String = "",
    val name: String = "",
    val area: Area = Area.KITCHEN,
    /** Null for areas without categories (FOH, Toilets). */
    val category: Category? = Category.RAW,
    /** Where this item normally comes from; staff can override it per batch. */
    val source: Source = Source.ONSITE,
    val unit: String = "",
    /** Below this many usable units the item shows as running low. 0 = never flag. */
    val minQty: Double = 0.0,
    val active: Boolean = true,
)

/** One quantity of an item that shares a use-by date and source. */
data class Batch(
    val qty: Double,
    /** Last day the stock can be used. Null when it does not expire (e.g. toilet rolls). */
    val useBy: LocalDate?,
    val source: Source,
)

/** The latest count of one item: one or more batches with different use-by dates. */
data class StockRecord(
    val itemId: String,
    val batches: List<Batch>,
    val updatedBy: String,
    val updatedByName: String,
    val updatedAt: Date?,
    /** Increases on each save, so two people saving the same item at once is detected. */
    val version: Long,
) {
    val totalQty: Double get() = batches.sumOf { it.qty }

    /** Stock that has not passed its use-by date. */
    fun usableQty(today: LocalDate): Double =
        batches.filter { it.useBy == null || !it.useBy.isBefore(today) }.sumOf { it.qty }

    fun expiredQty(today: LocalDate): Double =
        batches.filter { it.useBy != null && it.useBy.isBefore(today) }.sumOf { it.qty }
}

data class AppUser(
    val uid: String,
    val name: String,
    val email: String,
    val role: Role,
    /** The sections this person works in; empty means none in particular. */
    val sections: List<Area>,
    val active: Boolean,
) {
    val isManager: Boolean get() = role == Role.MANAGER || role == Role.ADMIN
    val isAdmin: Boolean get() = role == Role.ADMIN
}

data class AppSettings(
    val restaurantName: String = "",
    val whatsappGroupId: String = "",
    val whatsappEnabled: Boolean = false,
)

class StockConflictException(val otherName: String) :
    Exception("$otherName saved this item while you were editing it.")
