/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core

import io.shamash.psi.core.config.ConfigValidation
import io.shamash.psi.core.config.SchemaResources
import io.shamash.psi.core.config.SchemaValidator
import io.shamash.psi.core.config.ValidationError
import io.shamash.psi.core.config.ValidationSeverity
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfigValidationTest {
    @Test
    fun `loadAndValidateV1 returns ok for reference yaml`() {
        val ref = SchemaResources.openReferenceYaml().use { it.reader(Charsets.UTF_8).readText() }

        val result = ConfigValidation.loadAndValidateV1(StringReader(ref))

        assertTrue(result.ok, "reference yaml should pass validation: ${'$'}{result.errors}")
        assertNotNull(result.config)
        assertTrue(result.errors.isEmpty(), "reference yaml should have no validation errors: ${'$'}{result.errors}")
    }

    @Test
    fun malformedYamlAndStructuralFailuresStopBeforeBinding() {
        val malformed = ConfigValidation.loadAndValidateV1("version: [".reader())
        assertFalse(malformed.ok)
        assertNull(malformed.config)
        assertTrue(
            malformed.errors
                .single()
                .message
                .contains("Failed to parse YAML"),
        )

        val error = ValidationError("version", "invalid version", ValidationSeverity.ERROR)
        val structural =
            object : SchemaValidator {
                override fun validate(raw: Any?): List<ValidationError> = listOf(error)
            }
        val rejected = ConfigValidation.loadAndValidateV1("version: 2".reader(), structural)
        assertFalse(rejected.ok)
        assertNull(rejected.config)
        assertEquals(listOf(error), rejected.errors)
    }

    @Test
    fun warningOnlyStructuralResultIsNotAnError() {
        val warning = ValidationError("version", "custom schema warning", ValidationSeverity.WARNING)
        val validator =
            object : SchemaValidator {
                override fun validate(raw: Any?): List<ValidationError> = listOf(warning)
            }
        val result = ConfigValidation.loadAndValidateV1("version: 1".reader(), validator)
        assertTrue(result.ok)
        assertNull(result.config)
        assertEquals(listOf(warning), result.errors)
    }

    @Test
    fun schemaValidatorExceptionsAreNotSwallowed() {
        val failure = IllegalStateException("schema unavailable")
        val validator =
            object : SchemaValidator {
                override fun validate(raw: Any?): List<ValidationError> = throw failure
            }
        val actual =
            kotlin.test.assertFailsWith<IllegalStateException> {
                ConfigValidation.loadAndValidateV1("version: 1".reader(), validator)
            }
        kotlin.test.assertSame(failure, actual)
    }

    @Test
    fun bindingFailurePreservesPrecisePathWhenStructuralValidationAllowsInput() {
        val permissive =
            object : SchemaValidator {
                override fun validate(raw: Any?): List<ValidationError> = emptyList()
            }
        val result = ConfigValidation.loadAndValidateV1("version: 'one'".reader(), permissive)
        assertFalse(result.ok)
        assertNull(result.config)
        assertEquals("version", result.errors.single().path)
        assertTrue(
            result.errors
                .single()
                .message
                .contains("Failed to bind schema"),
        )
    }

    @Test
    fun ruleRegistryKeyParsingRejectsMalformedIdentifiersWithoutDroppingValidKeys() {
        val method =
            ConfigValidation::class.java.getDeclaredMethod("parseRuleKeysOrNull", Set::class.java).apply {
                isAccessible = true
            }
        val keys =
            method.invoke(
                ConfigValidation,
                linkedSetOf(
                    " ",
                    "internal",
                    ".check",
                    "check.",
                    "type..role",
                    ".name.role",
                    "type.name.",
                    "type.name.role.extra",
                    " type.name ",
                    "type.name.role",
                ),
            )
        assertEquals(
            setOf(
                io.shamash.psi.core.config.schema.v1.model
                    .RuleKey("type", "name", null),
                io.shamash.psi.core.config.schema.v1.model
                    .RuleKey("type", "name", "role"),
            ),
            keys,
        )
        assertEquals(emptySet<Any>(), method.invoke(ConfigValidation, emptySet<String>()))
    }
}
