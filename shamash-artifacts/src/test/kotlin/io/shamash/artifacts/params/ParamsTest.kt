/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.artifacts.params

import java.math.BigDecimal
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParamsTest {
    private enum class Mode { FIRST, SECOND }

    private fun value(raw: Any?): Params = Params.of(mapOf("value" to raw), "rule.params")

    private fun rejects(
        message: String,
        path: String = "rule.params.value",
        operation: () -> Unit,
    ) {
        val error = assertFailsWith<ParamError>(block = operation)
        assertEquals(path, error.at)
        assertTrue(error.message.contains(message), error.message)
    }

    @Test
    fun pathsAndKeysAreStable() {
        val params = Params.of(linkedMapOf("a" to 1, "b" to null))
        assertEquals("params", params.currentPath)
        assertEquals("other", params.at("other").currentPath)
        assertEquals("params.child", params.child("child").currentPath)
        assertEquals(setOf("a", "b"), params.keys())
        assertEquals(setOf("b"), params.unknownKeys(setOf("a")))
        assertTrue(params.has("b"))
        assertFalse(params.has("missing"))
        assertEquals(1, params.child("child").requireInt("a"))
        assertNull(params.optionalInt("missing"))
        rejects("is required", "params.child.missing") { params.child("child").requireString("missing") }
    }

    @Test
    fun requiredAndOptionalStringsAndBooleans() {
        assertEquals("raw", value("raw").requireString("value"))
        assertEquals("raw", value("raw").optionalString("value"))
        assertNull(value(null).optionalString("value"))
        rejects("is required") { value(null).requireString("value") }
        rejects("must be a string") { value(1).requireString("value") }
        rejects("must be a string") { value(1).optionalString("value") }

        for ((raw, expected) in listOf(true to true, false to false, " TRUE " to true, "false" to false)) {
            assertEquals(expected, value(raw).requireBoolean("value"))
            assertEquals(expected, value(raw).optionalBoolean("value"))
        }
        assertNull(value(null).optionalBoolean("value"))
        rejects("is required") { value(null).requireBoolean("value") }
        for (raw in listOf("yes", 1)) {
            rejects("must be a boolean") { value(raw).requireBoolean("value") }
            rejects("must be a boolean") { value(raw).optionalBoolean("value") }
        }
    }

    @Test
    fun integerCoercionsAndInclusiveBounds() {
        val inputs: List<Any> = listOf(7, 7L, 7.toShort(), 7.toByte(), 7.0, 7.0f, " 7 ", BigInteger("7"))
        for (raw in inputs) {
            val params = value(raw)
            assertEquals(7, params.requireInt("value"))
            assertEquals(7, params.requireInt("value", min = 7, max = 7))
            assertEquals(7, params.optionalInt("value"))
            assertEquals(7, params.optionalInt("value", min = 7, max = 7))
        }
        assertNull(value(null).optionalInt("value"))
        rejects("is required") { value(null).requireInt("value") }
        rejects("must be >= 8") { value(7).requireInt("value", min = 8) }
        rejects("must be <= 6") { value(7).requireInt("value", max = 6) }
        rejects("must be >= 8") { value(7).optionalInt("value", min = 8) }
        rejects("must be <= 6") { value(7).optionalInt("value", max = 6) }
    }

    @Test
    fun integerCoercionsRejectInvalidTypesAndOverflow() {
        for (raw in listOf(Double.NaN, Double.POSITIVE_INFINITY, Float.NaN, Float.NEGATIVE_INFINITY)) {
            rejects("finite number") { value(raw).requireInt("value") }
        }
        for (raw in listOf(1.25, -1.25f, "", "not-an-integer", true)) {
            rejects("must be an integer") { value(raw).requireInt("value") }
        }
        val tooLarge = Int.MAX_VALUE.toLong() + 1
        val tooSmall = Int.MIN_VALUE.toLong() - 1
        for (raw in listOf(
            tooLarge,
            tooSmall,
            tooLarge.toDouble(),
            tooSmall.toDouble(),
            1e20f,
            -1e20f,
            tooLarge.toString(),
            tooSmall.toString(),
            BigInteger(tooLarge.toString()),
            BigInteger(tooSmall.toString()),
        )) {
            rejects("32-bit signed integer range") { value(raw).requireInt("value") }
        }
        assertEquals(Int.MIN_VALUE, value(Int.MIN_VALUE.toLong()).requireInt("value"))
        assertEquals(Int.MAX_VALUE, value(Int.MAX_VALUE.toLong()).requireInt("value"))
    }

    @Test
    fun longCoercionsAndInclusiveBounds() {
        val inputs: List<Any> = listOf(7, 7L, 7.toShort(), 7.toByte(), 7.0, 7.0f, " 7 ", BigInteger("7"))
        for (raw in inputs) {
            val params = value(raw)
            assertEquals(7L, params.requireLong("value"))
            assertEquals(7L, params.requireLong("value", min = 7, max = 7))
            assertEquals(7L, params.optionalLong("value"))
            assertEquals(7L, params.optionalLong("value", min = 7, max = 7))
        }
        assertNull(value(null).optionalLong("value"))
        rejects("is required") { value(null).requireLong("value") }
        rejects("must be >= 8") { value(7).requireLong("value", min = 8) }
        rejects("must be <= 6") { value(7).requireLong("value", max = 6) }
        rejects("must be >= 8") { value(7).optionalLong("value", min = 8) }
        rejects("must be <= 6") { value(7).optionalLong("value", max = 6) }
        assertEquals(Long.MAX_VALUE, value(Long.MAX_VALUE.toString()).requireLong("value"))
        assertEquals(Long.MIN_VALUE, value(Long.MIN_VALUE.toString()).requireLong("value"))
    }

    @Test
    fun longCoercionsRejectInvalidTypesAndOverflow() {
        for (raw in listOf(Double.NaN, Double.NEGATIVE_INFINITY, Float.NaN, Float.POSITIVE_INFINITY)) {
            rejects("finite number") { value(raw).requireLong("value") }
        }
        for (raw in listOf(1.5, 1.5f, "", "9223372036854775808", "-9223372036854775809", true)) {
            rejects("must be an integer") { value(raw).requireLong("value") }
        }
        for (raw in listOf(1e30, -1e30, 1e30f, -1e30f)) {
            rejects("64-bit signed integer range") { value(raw).requireLong("value") }
        }
    }

    @Test
    fun doubleCoercionsAndInclusiveBounds() {
        val inputs: List<Any> = listOf(7, 7L, 7.toShort(), 7.toByte(), 7.0, 7.0f, " 7 ", BigDecimal("7.0"))
        for (raw in inputs) {
            val params = value(raw)
            assertEquals(7.0, params.requireDouble("value"))
            assertEquals(7.0, params.requireDouble("value", min = 7.0, max = 7.0))
            assertEquals(7.0, params.optionalDouble("value"))
            assertEquals(7.0, params.optionalDouble("value", min = 7.0, max = 7.0))
        }
        assertNull(value(null).optionalDouble("value"))
        rejects("is required") { value(null).requireDouble("value") }
        rejects("must be >= 8.0") { value(7).requireDouble("value", min = 8.0) }
        rejects("must be <= 6.0") { value(7).requireDouble("value", max = 6.0) }
        rejects("must be >= 8.0") { value(7).optionalDouble("value", min = 8.0) }
        rejects("must be <= 6.0") { value(7).optionalDouble("value", max = 6.0) }
    }

    @Test
    fun doubleCoercionsRejectInvalidAndNonFiniteValues() {
        for (raw in listOf(Double.NaN, Float.POSITIVE_INFINITY, "NaN", "Infinity", BigDecimal("1e10000"))) {
            rejects("finite number") { value(raw).requireDouble("value") }
        }
        for (raw in listOf("", "invalid", true)) {
            rejects("must be a number") { value(raw).requireDouble("value") }
        }
    }

    @Test
    fun enumsHonorExplicitCasePolicy() {
        assertEquals(Mode.FIRST, value(" first ").requireEnum<Mode>("value"))
        assertEquals(Mode.SECOND, value("SECOND").requireEnum<Mode>("value", ignoreCase = false))
        assertEquals(Mode.SECOND, value(" second ").optionalEnum<Mode>("value"))
        assertEquals(Mode.FIRST, value("FIRST").optionalEnum<Mode>("value", ignoreCase = false))
        assertNull(value(null).optionalEnum<Mode>("value"))
        rejects("is required") { value(null).requireEnum<Mode>("value") }
        for (raw in listOf("first", " FIRST ", "invalid")) {
            rejects("must be one of: FIRST, SECOND") { value(raw).requireEnum<Mode>("value", ignoreCase = false) }
            rejects("must be one of: FIRST, SECOND") { value(raw).optionalEnum<Mode>("value", ignoreCase = false) }
        }
        rejects("must be one of") { value("invalid").requireEnum<Mode>("value") }
        rejects("must be one of") { value("invalid").optionalEnum<Mode>("value") }
    }

    @Test
    fun listsAndSetsPreserveOrderValidateElementsAndHonorEmptiness() {
        val input = listOf("second", "first", "second")
        val params = value(input)
        assertEquals(input, params.requireStringList("value"))
        assertEquals(input, params.requireStringList("value", nonEmpty = true))
        assertEquals(input, params.optionalStringList("value"))
        assertEquals(input, params.optionalStringList("value", nonEmpty = true))
        assertEquals(listOf("second", "first"), params.requireStringSet("value", nonEmpty = true).toList())
        assertEquals(listOf("second", "first"), params.optionalStringSet("value", nonEmpty = true)?.toList())
        assertEquals(emptySet(), value(emptyList<String>()).requireStringSet("value"))
        assertEquals(emptySet(), value(emptyList<String>()).optionalStringSet("value"))
        assertNull(value(null).optionalStringList("value"))
        assertNull(value(null).optionalStringSet("value"))
        rejects("is required") { value(null).requireStringList("value") }
        rejects("must be a list") { value("not a list").requireStringList("value") }
        rejects("must be a list") { value("not a list").optionalStringList("value") }
        rejects("must be non-empty") { value(emptyList<String>()).requireStringList("value", nonEmpty = true) }
        rejects("must be non-empty") { value(emptyList<String>()).optionalStringList("value", nonEmpty = true) }
        rejects("must be a string", "rule.params.value[1]") { value(listOf("a", 1)).requireStringList("value") }
        rejects("must be a string", "rule.params.value[1]") { value(listOf("a", null)).optionalStringList("value") }
    }

    @Test
    fun mapsPreserveValuesAndRejectNullKeys() {
        val map = linkedMapOf<Any, Any?>("a" to 1, 2 to null)
        val expected = linkedMapOf("a" to 1, "2" to null)
        assertEquals(expected, value(map).requireMap("value"))
        assertEquals(expected, value(map).optionalMap("value"))
        assertEquals(emptyMap(), value(emptyMap<String, Any?>()).requireMap("value"))
        assertEquals(emptyMap(), value(emptyMap<String, Any?>()).optionalMap("value"))
        assertNull(value(null).optionalMap("value"))
        rejects("is required") { value(null).requireMap("value") }
        rejects("must be an object/map") { value(1).requireMap("value") }
        rejects("must be an object/map") { value(1).optionalMap("value") }
        rejects("map key must not be null") { value(mapOf(null to 1)).requireMap("value") }
        rejects("map key must not be null") { value(mapOf(null to 1)).optionalMap("value") }
    }
}
