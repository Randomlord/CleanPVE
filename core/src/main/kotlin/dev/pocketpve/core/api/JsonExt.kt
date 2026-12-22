package dev.pocketpve.core.api

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

fun JsonObject.opt(key: String): JsonPrimitive? {
    val element = this[key] ?: return null
    if (element is JsonNull) return null
    return element as? JsonPrimitive
}

fun JsonPrimitive.longOrNullFlex(): Long? =
    longOrNull ?: doubleOrNull?.toLong() ?: content.toLongOrNull()

fun JsonPrimitive.doubleOrNullFlex(): Double? =
    doubleOrNull ?: longOrNull?.toDouble() ?: content.toDoubleOrNull()

fun JsonPrimitive.intOrNullFlex(): Int? = longOrNullFlex()?.toInt()

fun JsonPrimitive.boolFlex(): Boolean = when (content.lowercase()) {
    "1", "true", "yes", "on" -> true
    else -> false
}

fun JsonPrimitive.textOrNull(): String? = contentOrNull?.takeUnless { it == "null" }
