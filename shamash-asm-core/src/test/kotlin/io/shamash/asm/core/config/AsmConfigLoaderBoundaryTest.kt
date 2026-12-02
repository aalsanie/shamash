/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.config

import io.shamash.asm.core.config.schema.v1.model.ExportFactsFormat
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AsmConfigLoaderBoundaryTest {
    @Test
    fun acceptsWholeNumbersButRejectsFractionalNonfiniteAndOutOfRangeIntegers() {
        val accepted = listOf<Number>(5, 5L, 5.toShort(), 5.toByte(), 5.0, 5.0f, BigDecimal("5.0"))
        for (value in accepted) {
            val raw = replace(base(), "project.scan.maxClasses", value)
            assertEquals(
                5,
                ConfigLoader
                    .bindV1(raw)
                    .project.scan.maxClasses,
                value.toString(),
            )
        }
        val rejected =
            listOf<Any>(
                "5",
                5.5,
                5.5f,
                Double.NaN,
                Double.POSITIVE_INFINITY,
                Long.MAX_VALUE,
                Long.MIN_VALUE,
                Int.MAX_VALUE.toDouble() + 1.0,
                BigDecimal("5.5"),
            )
        for (value in rejected) {
            val raw = replace(base(), "project.scan.maxClasses", value)
            assertEquals(
                "project.scan.maxClasses",
                assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(raw) }.path,
                value.toString(),
            )
        }
    }

    @Test
    fun malformedNestedValuesReportTheirExactBindingPaths() {
        val cases =
            listOf(
                "version" to null,
                "version" to "1",
                "project" to null,
                "project" to "invalid",
                "project.bytecode.roots" to null,
                "project.bytecode.roots" to "invalid",
                "project.bytecode.outputsGlobs.include" to null,
                "project.bytecode.outputsGlobs.exclude" to "invalid",
                "project.scan.scope" to "invalid",
                "project.scan.followSymlinks" to null,
                "project.scan.followSymlinks" to "false",
                "project.validation" to "invalid",
                "project.validation.unknownRule" to "invalid",
                "roles" to null,
                "analysis.graphs.granularity" to "invalid",
                "analysis.hotspots.topN" to 1.5,
                "analysis.scoring.model" to "invalid",
                "analysis.scoring.godClass.weights" to "invalid",
                "analysis.scoring.overall.thresholds" to "invalid",
                "rules" to "invalid",
                "exceptions" to "invalid",
                "baseline.mode" to "invalid",
                "baseline.path" to 1,
                "export.outputDir" to 1,
                "export.overwrite" to "false",
                "export.formats" to "invalid",
                "export.artifacts" to "invalid",
            )
        for ((path, value) in cases) {
            assertEquals(
                path,
                assertFailsWith<ConfigLoader.ConfigBindException> {
                    ConfigLoader.bindV1(
                        replace(
                            base(),
                            path,
                            value,
                        ),
                    )
                }.path,
            )
        }
        assertEquals("root", assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(null) }.path)
        assertEquals(
            "root",
            assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(mapOf(1 to "invalid")) }.path,
        )
        assertEquals(
            "export.formats[0]",
            assertFailsWith<ConfigLoader.ConfigBindException> {
                ConfigLoader.bindV1(
                    replace(
                        base(),
                        "export.formats",
                        listOf(1),
                    ),
                )
            }.path,
        )
        assertEquals(
            "project.bytecode.roots[0]",
            assertFailsWith<ConfigLoader.ConfigBindException> {
                ConfigLoader.bindV1(
                    replace(
                        base(),
                        "project.bytecode.roots",
                        listOf(1),
                    ),
                )
            }.path,
        )
        assertEquals(
            "project.bytecode.outputsGlobs.exclude[0]",
            assertFailsWith<ConfigLoader.ConfigBindException> {
                ConfigLoader.bindV1(
                    replace(
                        base(),
                        "project.bytecode.outputsGlobs.exclude",
                        listOf(1),
                    ),
                )
            }.path,
        )
    }

    @Test
    fun sidecarDefaultsAndInvalidOverridesAreBoundConsistently() {
        val raw =
            replace(
                base(),
                "export.artifacts",
                mapOf(
                    "facts" to mapOf("enabled" to true),
                    "roles" to mapOf("enabled" to true),
                    "rulePlan" to mapOf("enabled" to false),
                    "analysis" to mapOf("enabled" to true, "hotspots" to false),
                ),
            )
        val artifacts = assertNotNull(ConfigLoader.bindV1(raw).export.artifacts)
        assertEquals(ExportFactsFormat.JSONL_GZ, artifacts.facts?.format)
        assertEquals(true, artifacts.roles?.enabled)
        assertEquals(false, artifacts.rulePlan?.enabled)
        val sidecars = assertNotNull(artifacts.analysis)
        assertTrue(sidecars.graphs)
        assertFalse(sidecars.hotspots)
        assertTrue(sidecars.scoring)
        val disabled =
            assertNotNull(
                ConfigLoader
                    .bindV1(
                        replace(
                            raw,
                            "export.artifacts.analysis",
                            mapOf("enabled" to false),
                        ),
                    ).export.artifacts
                    ?.analysis,
            )
        assertFalse(disabled.graphs || disabled.hotspots || disabled.scoring)
        assertEquals(
            "export.artifacts.analysis.graphs",
            assertFailsWith<ConfigLoader.ConfigBindException> {
                ConfigLoader.bindV1(
                    replace(
                        raw,
                        "export.artifacts.analysis.graphs",
                        "invalid",
                    ),
                )
            }.path,
        )
        assertEquals(
            "export.artifacts.facts.format",
            assertFailsWith<ConfigLoader.ConfigBindException> {
                ConfigLoader.bindV1(
                    replace(
                        raw,
                        "export.artifacts.facts.format",
                        "invalid",
                    ),
                )
            }.path,
        )
    }

    @Test
    fun malformedRulesAndMatcherValuesCannotBeSilentlyBound() {
        val rule = mapOf("type" to "graph", "name" to "noCycles", "enabled" to true, "severity" to "ERROR")
        val invalidRules =
            listOf(
                null to "rules[0]",
                (rule + ("roles" to "bad")) to "rules[0].roles",
                (rule + ("roles" to listOf(1))) to "rules[0].roles[0]",
                (rule + ("params" to "bad")) to "rules[0].params",
                (rule + ("params" to mapOf(1 to true))) to "rules[0].params",
                (rule + ("scope" to mapOf("includeRoles" to listOf(1)))) to "rules[0].scope.includeRoles[0]",
                (rule + ("scope" to mapOf("includePackages" to listOf(1)))) to "rules[0].scope.includePackages[0]",
            )
        for ((value, path) in invalidRules) {
            assertEquals(
                path,
                assertFailsWith<ConfigLoader.ConfigBindException> {
                    ConfigLoader.bindV1(
                        replace(
                            base(),
                            "rules",
                            listOf(value),
                        ),
                    )
                }.path,
            )
        }
        val invalidMatchers =
            listOf(
                null to "roles.service.match",
                emptyMap<String, Any?>() to "roles.service.match",
                mapOf("annotation" to 1) to "roles.service.match.annotation",
                mapOf("anyOf" to "bad") to "roles.service.match.anyOf",
                mapOf("allOf" to listOf(null)) to "roles.service.match.allOf[0]",
            )
        for ((value, path) in invalidMatchers) {
            val roles = mapOf("service" to mapOf("priority" to 1, "match" to value))
            assertEquals(
                path,
                assertFailsWith<ConfigLoader.ConfigBindException> {
                    ConfigLoader.bindV1(
                        replace(
                            base(),
                            "roles",
                            roles,
                        ),
                    )
                }.path,
            )
        }
    }

    @Test
    fun weightsAndThresholdsRejectMissingWrongTypeAndNonfiniteNumbers() {
        val weights = mapOf("methods" to 1.0, "fields" to 2.0, "fanOut" to 3.0, "fanIn" to 4.0, "packageSpread" to 5.0)
        val configured =
            replace(
                replace(base(), "analysis.scoring.godClass.weights", weights),
                "analysis.scoring.godClass.thresholds",
                mapOf("warning" to 0.3, "error" to 0.8),
            )
        val result =
            ConfigLoader
                .bindV1(configured)
                .analysis.scoring.godClass
        assertEquals(1.0, result.weights?.methods)
        assertEquals(0.3, result.thresholds?.warning)
        assertEquals(0.8, result.thresholds?.error)
        for (bad in listOf(null, "1.0", Double.NaN, Double.NEGATIVE_INFINITY)) {
            val path = "analysis.scoring.godClass.weights.methods"
            assertEquals(
                path,
                assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(replace(configured, path, bad)) }.path,
            )
        }
        val overall = replace(base(), "analysis.scoring.overall.thresholds", mapOf("warning" to 0.25, "error" to 0.75))
        assertEquals(
            0.75,
            ConfigLoader
                .bindV1(overall)
                .analysis.scoring.overall.thresholds
                ?.error,
        )
    }

    @Test
    fun missingOptionalValidationAndMalformedRequiredNestedEntries() {
        val noValidation = replace(base(), "project.validation", null)
        assertEquals(
            io.shamash.asm.core.config.schema.v1.model.UnknownRulePolicy.ERROR,
            ConfigLoader
                .bindV1(noValidation)
                .project.validation.unknownRule,
        )
        val cases =
            listOf(
                Triple("roles", mapOf("broken" to null), "roles.broken"),
                Triple("exceptions", listOf(null), "exceptions[0]"),
                Triple(
                    "exceptions",
                    listOf(mapOf("enabled" to true, "reason" to "reason", "match" to emptyMap<String, Any>())),
                    "exceptions[0].id",
                ),
                Triple("roles", mapOf("broken" to mapOf("priority" to 1, "match" to mapOf("not" to null))), "roles.broken.match.not"),
            )
        for ((path, value, expected) in cases) {
            assertEquals(
                expected,
                assertFailsWith<ConfigLoader.ConfigBindException> { ConfigLoader.bindV1(replace(base(), path, value)) }.path,
            )
        }
        val rule = mapOf("type" to "graph", "name" to "noCycles", "enabled" to true, "severity" to "ERROR")
        assertEquals(
            "rules[0].type",
            assertFailsWith<ConfigLoader.ConfigBindException> {
                ConfigLoader.bindV1(replace(base(), "rules", listOf(rule - "type")))
            }.path,
        )
    }

    private fun base(): Map<String, Any?> =
        mapOf(
            "version" to 1,
            "project" to
                mapOf(
                    "bytecode" to
                        mapOf(
                            "roots" to listOf("."),
                            "outputsGlobs" to mapOf("include" to listOf("**")),
                            "jarGlobs" to mapOf("include" to emptyList<String>()),
                        ),
                    "scan" to mapOf("scope" to "PROJECT_ONLY", "followSymlinks" to false),
                    "validation" to mapOf("unknownRule" to "ERROR"),
                ),
            "roles" to emptyMap<String, Any?>(),
            "analysis" to
                mapOf(
                    "graphs" to mapOf("enabled" to false, "granularity" to "PACKAGE", "includeExternalBuckets" to false),
                    "hotspots" to mapOf("enabled" to false, "topN" to 5, "includeExternal" to false),
                    "scoring" to
                        mapOf(
                            "enabled" to false,
                            "model" to "V1",
                            "godClass" to mapOf("enabled" to false),
                            "overall" to mapOf("enabled" to false),
                        ),
                ),
            "rules" to emptyList<Any>(),
            "baseline" to mapOf("mode" to "NONE"),
            "export" to mapOf("enabled" to false, "overwrite" to false),
        )

    @Suppress("UNCHECKED_CAST")
    private fun replace(
        source: Map<String, Any?>,
        path: String,
        value: Any?,
    ): Map<String, Any?> {
        val key = path.substringBefore('.')
        return if (key == path) {
            source + (key to value)
        } else {
            source + (key to replace(source.getValue(key) as Map<String, Any?>, path.substringAfter('.'), value))
        }
    }
}
