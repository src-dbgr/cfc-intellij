package io.github.srcdbgr.cfc.client.json

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.github.srcdbgr.cfc.client.model.CfcProtocolException

/*
 * Strict accessors for the fields of the cfc JSON. A field the schema promises and that is missing
 * or of another type is a protocol failure with the name of the field; a field the schema does
 * not know is never looked at, which is how added fields are tolerated.
 */

internal fun JsonObject.present(name: String): JsonElement? = get(name)?.takeUnless { it.isJsonNull }

private fun JsonObject.required(name: String): JsonElement =
    present(name) ?: throw CfcProtocolException("The cfc output lacks the field '$name'")

private fun mistyped(name: String, expected: String): Nothing =
    throw CfcProtocolException("The field '$name' of the cfc output is not $expected")

private fun JsonElement.asStringField(name: String): String =
    if (isJsonPrimitive && asJsonPrimitive.isString) asString else mistyped(name, "a string")

private fun JsonElement.asLongField(name: String): Long =
    if (isJsonPrimitive && asJsonPrimitive.isNumber) {
        try {
            asBigDecimal.longValueExact()
        } catch (_: ArithmeticException) {
            mistyped(name, "a whole number")
        } catch (_: NumberFormatException) {
            // What a lenient reader lets through as a number without it being one: NaN, Infinity.
            mistyped(name, "a whole number")
        }
    } else {
        mistyped(name, "a number")
    }

internal fun JsonObject.string(name: String): String = required(name).asStringField(name)

internal fun JsonObject.stringOrNull(name: String): String? = present(name)?.asStringField(name)

internal fun JsonObject.long(name: String): Long = required(name).asLongField(name)

internal fun JsonObject.longOrNull(name: String): Long? = present(name)?.asLongField(name)

internal fun JsonObject.int(name: String): Int =
    long(name).let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else mistyped(name, "a 32-bit number") }

internal fun JsonObject.boolean(name: String): Boolean =
    required(name).let { if (it.isJsonPrimitive && it.asJsonPrimitive.isBoolean) it.asBoolean else mistyped(name, "a boolean") }

internal fun JsonObject.obj(name: String): JsonObject = objOrNull(name) ?: throw CfcProtocolException("The cfc output lacks the field '$name'")

internal fun JsonObject.objOrNull(name: String): JsonObject? =
    present(name)?.let { if (it.isJsonObject) it.asJsonObject else mistyped(name, "an object") }

internal fun JsonObject.array(name: String): JsonArray =
    required(name).let { if (it.isJsonArray) it.asJsonArray else mistyped(name, "an array") }

internal fun JsonObject.objects(name: String): List<JsonObject> =
    array(name).map { if (it.isJsonObject) it.asJsonObject else mistyped(name, "an array of objects") }

internal fun JsonObject.strings(name: String): List<String> = array(name).map { it.asStringField(name) }
