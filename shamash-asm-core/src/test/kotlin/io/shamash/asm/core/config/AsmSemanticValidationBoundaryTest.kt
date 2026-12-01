/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.config

import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.asm.core.config.schema.v1.model.BaselineConfig
import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import io.shamash.asm.core.config.schema.v1.model.ExceptionDef
import io.shamash.asm.core.config.schema.v1.model.ExceptionMatch
import io.shamash.asm.core.config.schema.v1.model.ExportAnalysisArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportFormat
import io.shamash.asm.core.config.schema.v1.model.GlobSet
import io.shamash.asm.core.config.schema.v1.model.GodClassWeights
import io.shamash.asm.core.config.schema.v1.model.Matcher
import io.shamash.asm.core.config.schema.v1.model.OverallWeights
import io.shamash.asm.core.config.schema.v1.model.RoleDef
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ScoreThresholds
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.schema.v1.model.UnknownRulePolicy
import io.shamash.asm.core.config.validation.v1.ConfigSemanticValidatorV1
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmSemanticValidationBoundaryTest {
    @Test
    fun `typed configuration reports invalid project scope role and exception paths`() {
        val base = validConfig()
        val badMatcher =
            Matcher.AllOf(
                listOf(
                    Matcher.AnyOf(emptyList()),
                    Matcher.AllOf(emptyList()),
                    Matcher.Not(Matcher.PackageRegex("[")),
                    Matcher.PackageRegex(" "),
                    Matcher.PackageContainsSegment(" "),
                    Matcher.ClassNameEndsWith(" "),
                    Matcher.Annotation(" "),
                    Matcher.AnnotationPrefix(" "),
                ),
            )
        val config =
            base.copy(
                project =
                    base.project.copy(
                        bytecode =
                            base.project.bytecode.copy(
                                roots = listOf(" "),
                                outputsGlobs = GlobSet(listOf(" "), listOf(" ")),
                                jarGlobs = GlobSet(listOf(" "), listOf(" ")),
                            ),
                        scan = base.project.scan.copy(maxClasses = 0, maxJarBytes = -1, maxClassBytes = 0),
                    ),
                roles = mapOf(" " to RoleDef(0, null, Matcher.PackageRegex(".*")), "bad" to RoleDef(101, null, badMatcher)),
                rules =
                    listOf(
                        rule().copy(
                            scope =
                                RuleScope(
                                    listOf(" ", "missing"),
                                    listOf(" ", "missing"),
                                    listOf("["),
                                    listOf(" "),
                                    listOf(" "),
                                    listOf(" "),
                                ),
                        ),
                    ),
                exceptions =
                    listOf(
                        ExceptionDef(" ", true, ExceptionMatch(null, null, null, null, null, null, null, null, null), " "),
                        ExceptionDef(
                            "bad",
                            true,
                            ExceptionMatch(null, "graph", null, listOf(" ", "missing"), " ", "[", "[", "[", " "),
                            "reason",
                        ),
                    ),
                baseline = BaselineConfig(BaselineMode.VERIFY, " "),
            )
        val errors = ConfigSemanticValidatorV1.validateSemantic(config)
        val expected =
            setOf(
                "project.bytecode.roots[0]",
                "project.bytecode.outputsGlobs.include[0]",
                "project.bytecode.outputsGlobs.exclude[0]",
                "project.bytecode.jarGlobs.include[0]",
                "project.bytecode.jarGlobs.exclude[0]",
                "project.scan.maxClasses",
                "project.scan.maxJarBytes",
                "project.scan.maxClassBytes",
                "roles. ",
                "roles.bad.priority",
                "roles.bad.match.allOf[0].anyOf",
                "roles.bad.match.allOf[1].allOf",
                "roles.bad.match.allOf[2].not.packageRegex",
                "roles.bad.match.allOf[3].packageRegex",
                "roles.bad.match.allOf[4].packageContainsSegment",
                "roles.bad.match.allOf[5].classNameEndsWith",
                "roles.bad.match.allOf[6].annotation",
                "roles.bad.match.allOf[7].annotationPrefix",
                "rules[0].scope.includeRoles[0]",
                "rules[0].scope.includeRoles[1]",
                "rules[0].scope.excludeRoles[0]",
                "rules[0].scope.excludeRoles[1]",
                "rules[0].scope.includePackages[0]",
                "rules[0].scope.excludePackages[0]",
                "rules[0].scope.includeGlobs[0]",
                "rules[0].scope.excludeGlobs[0]",
                "exceptions[0].id",
                "exceptions[0].reason",
                "exceptions[0].match",
                "exceptions[1].match",
                "exceptions[1].match.roles[0]",
                "exceptions[1].match.roles[1]",
                "exceptions[1].match.classInternalName",
                "exceptions[1].match.classNameRegex",
                "exceptions[1].match.packageRegex",
                "exceptions[1].match.originPathRegex",
                "exceptions[1].match.glob",
                "baseline.path",
            )
        assertEquals(expected, errors.map { it.path }.toSet())
        assertTrue(errors.all { it.severity == ValidationSeverity.ERROR })
    }

    @Test
    fun `duplicate role rules and overlapping allow forbid policies are rejected`() {
        val base = validConfig()
        val role = RoleDef(1, null, Matcher.PackageRegex(".*"))
        val allow = rule("arch", "allowedPackages", null, mapOf("allowPackages" to listOf("fixture.*")))
        val forbid = rule("arch", "forbiddenPackages", listOf("service"), mapOf("forbidPackages" to listOf("fixture.*")))
        val errors =
            ConfigSemanticValidatorV1.validateSemantic(
                base.copy(
                    roles = mapOf("service" to role),
                    rules =
                        listOf(
                            allow,
                            allow,
                            forbid,
                            forbid,
                            rule().copy(roles = emptyList()),
                            rule().copy(roles = listOf(" ", "service", "service", "missing")),
                            rule().copy(type = " ", name = " "),
                        ),
                ),
            )
        assertTrue(errors.any { it.path == "rules[1]" && it.message.contains("Duplicate wildcard") })
        assertTrue(errors.any { it.path == "rules[3]" && it.message.contains("Duplicate specific") })
        assertTrue(errors.any { it.path == "rules[0]" && it.message.contains("Invalid rule combination") })
        for (path in listOf(
            "rules[4].roles",
            "rules[5].roles[0]",
            "rules[5].roles[2]",
            "rules[5].roles[3]",
            "rules[6].type",
            "rules[6].name",
        )) {
            assertTrue(errors.any { it.path == path }, path)
        }
        assertTrue(
            ConfigSemanticValidatorV1
                .validateSemantic(
                    base.copy(roles = mapOf("service" to role), rules = listOf(allow, forbid.copy(enabled = false))),
                ).isEmpty(),
        )
    }

    @Test
    fun `analysis and export validation rejects contradictory sidecars and invalid numerical values`() {
        val base = validConfig()
        val analysis =
            base.analysis.copy(
                graphs = base.analysis.graphs.copy(enabled = false),
                hotspots = base.analysis.hotspots.copy(enabled = false, topN = 0),
                scoring =
                    base.analysis.scoring.copy(
                        enabled = true,
                        godClass =
                            base.analysis.scoring.godClass.copy(
                                enabled = true,
                                weights = GodClassWeights(Double.NaN, -1.0, 0.0, 1.0, 1.0),
                                thresholds = ScoreThresholds(Double.NaN, 1.0),
                            ),
                        overall =
                            base.analysis.scoring.overall.copy(
                                enabled = true,
                                weights = OverallWeights(Double.POSITIVE_INFINITY, -1.0, 1.0, 0.0),
                                thresholds = ScoreThresholds(-1.0, -2.0),
                            ),
                    ),
            )
        val invalid =
            base.copy(
                analysis = analysis,
                export =
                    base.export.copy(
                        enabled = true,
                        outputDir = " ",
                        formats = listOf(ExportFormat.JSON, ExportFormat.JSON),
                        artifacts = ExportArtifactsConfig(analysis = ExportAnalysisArtifactsConfig(true, true, true, true)),
                    ),
            )
        val paths = ConfigSemanticValidatorV1.validateSemantic(invalid).map { it.path }.toSet()
        assertEquals(
            setOf(
                "analysis.hotspots.topN",
                "analysis.scoring.godClass.weights.methods",
                "analysis.scoring.godClass.weights.fields",
                "analysis.scoring.godClass.thresholds",
                "analysis.scoring.overall.weights.cycles",
                "analysis.scoring.overall.weights.dependencyDensity",
                "analysis.scoring.overall.thresholds",
                "export.outputDir",
                "export.formats",
                "export.artifacts.analysis.graphs",
                "export.artifacts.analysis.hotspots",
            ),
            paths,
        )
        val sidecars =
            listOf(
                ExportAnalysisArtifactsConfig(true, false, false, false) to setOf("export.enabled", "export.artifacts.analysis"),
                ExportAnalysisArtifactsConfig(false, true, false, false) to setOf("export.artifacts.analysis.enabled"),
                ExportAnalysisArtifactsConfig(false, false, true, false) to setOf("export.artifacts.analysis.enabled"),
                ExportAnalysisArtifactsConfig(false, false, false, true) to setOf("export.artifacts.analysis.enabled"),
            )
        for ((sidecar, expected) in sidecars) {
            val config = base.copy(export = base.export.copy(enabled = false, artifacts = ExportArtifactsConfig(analysis = sidecar)))
            assertEquals(expected, ConfigSemanticValidatorV1.validateSemantic(config).map { it.path }.toSet())
        }
        val huge = Double.MAX_VALUE
        val overflow =
            base.copy(
                analysis =
                    base.analysis.copy(
                        scoring =
                            base.analysis.scoring.copy(
                                enabled = true,
                                godClass =
                                    base.analysis.scoring.godClass
                                        .copy(enabled = true, weights = GodClassWeights(huge, huge, 0.0, 0.0, 0.0)),
                            ),
                    ),
            )
        assertTrue(ConfigSemanticValidatorV1.validateSemantic(overflow).any { it.message.contains("total weight must be finite") })
    }

    @Test
    fun `all unknown rule policy spellings control executable rule diagnostics`() {
        val yaml = discoveryYaml()
        for (policy in UnknownRulePolicy.entries) {
            val configured = yaml.replace("unknownRule: ERROR", "unknownRule: ${policy.name}")
            val result = ConfigValidation.loadAndValidateV1(configured.reader(), engineRuleIdsProvider = { emptySet() })
            assertNotNull(result.config)
            when (policy) {
                UnknownRulePolicy.ERROR, UnknownRulePolicy.error -> {
                    assertFalse(result.ok)
                    assertTrue(result.errors.all { it.severity == ValidationSeverity.ERROR })
                }

                UnknownRulePolicy.WARN, UnknownRulePolicy.warn -> {
                    assertTrue(result.ok)
                    assertTrue(result.errors.isNotEmpty())
                    assertTrue(result.errors.all { it.severity == ValidationSeverity.WARNING })
                }

                UnknownRulePolicy.IGNORE, UnknownRulePolicy.ignore -> {
                    assertTrue(result.errors.isEmpty())
                }
            }
        }
        val failure = ConfigValidation.loadAndValidateV1(yaml.reader(), engineRuleIdsProvider = { error("registry unavailable") })
        assertFalse(failure.ok)
        assertEquals("project.validation.unknownRule", failure.errors.single().path)
        assertTrue(
            failure.errors
                .single()
                .message
                .contains("registry unavailable"),
        )
        val malformed = ConfigValidation.loadAndValidateV1("version: [".reader())
        assertFalse(malformed.ok)
        assertNull(malformed.config)
        assertTrue(
            malformed.errors
                .single()
                .message
                .contains("Failed to parse YAML"),
        )
    }

    private fun rule(
        type: String = "graph",
        name: String = "noCycles",
        roles: List<String>? = null,
        params: Map<String, Any?> = emptyMap(),
    ): RuleDef = RuleDef(type, name, roles, true, FindingSeverity.ERROR, null, params)

    private fun discoveryYaml(): String =
        checkNotNull(
            javaClass.getResourceAsStream("/shamash/asm/schema/v1/shamash-asm.discovery.yml"),
        ).bufferedReader().use { it.readText() }

    private fun validConfig(): ShamashAsmConfigV1 = assertNotNull(ConfigValidation.loadAndValidateV1(discoveryYaml().reader()).config)
}
