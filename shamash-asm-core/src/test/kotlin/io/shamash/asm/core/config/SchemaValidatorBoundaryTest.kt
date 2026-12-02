/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.config

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SchemaValidatorBoundaryTest {
    @Test
    fun invalidRootTypesProduceStableErrorDiagnostics() {
        val roots = listOf(null, "text", true, 1, 1L, 1.5f, 2.5, BigDecimal("2.5"), listOf(1), emptyMap<String, Any>())
        for (root in roots) {
            val errors = SchemaValidatorNetworkNt.validate(root)
            assertTrue(errors.isNotEmpty(), "Expected schema errors for $root")
            assertTrue(errors.all { it.severity == ValidationSeverity.ERROR && it.message.isNotBlank() })
            assertEquals(errors.sortedWith(compareBy({ it.path }, { it.message })), errors)
        }
    }

    @Test
    fun conversionHandlesMixedValuesAndReportsUnconvertibleObjects() {
        val reference = SchemaResources.openReferenceYaml().reader().use { ConfigLoader.loadRaw(it) }
        val raw = reference as Map<*, *>
        val mixed = raw + (null to "ignored")
        assertEquals(SchemaValidatorNetworkNt.validate(raw), SchemaValidatorNetworkNt.validate(mixed))
        val failing =
            object {
                override fun toString(): String = error("cannot convert fixture")
            }
        val error = SchemaValidatorNetworkNt.validate(failing).single()
        assertEquals(ValidationSeverity.ERROR, error.severity)
        assertTrue(error.message.contains("cannot convert fixture"))
    }

    @Test
    fun mapKeysAndUnsupportedScalarObjectsAreConvertedConsistently() {
        val numericKeys = mapOf("version" to 1, 17 to true)
        val stringKeys = mapOf("version" to 1, "17" to true)
        assertEquals(SchemaValidatorNetworkNt.validate(stringKeys), SchemaValidatorNetworkNt.validate(numericKeys))
        val scalar =
            object {
                override fun toString(): String = "not a configuration"
            }
        assertEquals(SchemaValidatorNetworkNt.validate("not a configuration"), SchemaValidatorNetworkNt.validate(scalar))
        val failingKey =
            object {
                override fun toString(): String = throw IllegalStateException()
            }
        val error = SchemaValidatorNetworkNt.validate(mapOf(failingKey to "value")).single()
        assertEquals(ValidationSeverity.ERROR, error.severity)
        assertTrue(error.message.contains("IllegalStateException"), error.message)
    }

    @Test
    fun cancellationAfterConversionPreventsSchemaValidation() {
        val previous = SchemaValidatorNetworkNt.cancelCheck
        try {
            var calls = 0
            SchemaValidatorNetworkNt.cancelCheck = {
                if (++calls == 2) throw IllegalStateException("cancel before validation")
            }
            val failure =
                assertFailsWith<IllegalStateException> {
                    SchemaValidatorNetworkNt.validate(mapOf("version" to 1))
                }
            assertEquals("cancel before validation", failure.message)
            assertEquals(2, calls)
        } finally {
            SchemaValidatorNetworkNt.cancelCheck = previous
        }
    }

    @Test
    fun cancellationCallbackIsPropagatedAndRestored() {
        val previous = SchemaValidatorNetworkNt.cancelCheck
        try {
            var calls = 0
            SchemaValidatorNetworkNt.cancelCheck = { calls++ }
            assertTrue(SchemaValidatorNetworkNt.validate(null).isNotEmpty())
            assertTrue(calls >= 2)
            SchemaValidatorNetworkNt.cancelCheck = { error("cancel fixture") }
            val failure = assertFailsWith<IllegalStateException> { SchemaValidatorNetworkNt.validate(null) }
            assertEquals("cancel fixture", failure.message)
        } finally {
            SchemaValidatorNetworkNt.cancelCheck = previous
        }
    }
}
