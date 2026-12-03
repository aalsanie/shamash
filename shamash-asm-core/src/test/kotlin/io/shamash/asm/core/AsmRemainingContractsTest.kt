/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core

import com.fasterxml.jackson.databind.ObjectMapper
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.asm.core.analysis.AsmAnalysisPipeline
import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.ProjectLayout
import io.shamash.asm.core.config.schema.v1.model.ExportAnalysisArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.GodClassWeights
import io.shamash.asm.core.config.schema.v1.model.Matcher
import io.shamash.asm.core.config.schema.v1.model.OverallWeights
import io.shamash.asm.core.config.schema.v1.model.RoleDef
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ScoreThresholds
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.validation.v1.ConfigSemanticValidatorV1
import io.shamash.asm.core.engine.roles.RoleClassifier
import io.shamash.asm.core.engine.rules.arch.AllowedPackagesRule
import io.shamash.asm.core.export.roles.RolesExporter
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.query.FactIndex
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AsmRemainingContractsTest {
    @Test
    fun analysisRejectsUnavailableOrNonfiniteEffectiveWeights() {
        val scoring = config().analysis.scoring.copy(enabled = true)
        val base = config().analysis
        val invalidGod =
            listOf(
                GodClassWeights(0.0, 0.0, 0.0, 0.0, 0.0),
                GodClassWeights(Double.MAX_VALUE, Double.MAX_VALUE, 0.0, 0.0, 0.0),
                GodClassWeights(Double.NaN, 1.0, 1.0, 1.0, 1.0),
                GodClassWeights(-1.0, 1.0, 1.0, 1.0, 1.0),
            )
        for (weights in invalidGod) {
            val analysis =
                base.copy(
                    scoring = scoring.copy(godClass = scoring.godClass.copy(enabled = true, weights = weights)),
                )
            val error =
                assertFailsWith<IllegalArgumentException> {
                    AsmAnalysisPipeline.run(FactIndex.empty(), analysis)
                }
            assertTrue(error.message.orEmpty().contains("analysis.scoring.godClass.weights"))
        }
        val invalidOverall = OverallWeights(0.0, 0.0, 1.0, 0.0)
        val disabledGod =
            scoring.copy(
                godClass = scoring.godClass.copy(enabled = false),
                overall = scoring.overall.copy(enabled = true, weights = invalidOverall),
            )
        val error =
            assertFailsWith<IllegalArgumentException> {
                AsmAnalysisPipeline.run(FactIndex.empty(), base.copy(scoring = disabledGod))
            }
        assertTrue(error.message.orEmpty().contains("analysis.scoring.overall.weights"))
        val empty =
            AsmAnalysisPipeline.run(
                FactIndex.empty(),
                base.copy(
                    scoring =
                        scoring.copy(
                            godClass = scoring.godClass.copy(enabled = false),
                            overall = scoring.overall.copy(enabled = false),
                        ),
                ),
            )
        assertTrue(requireNotNull(empty.scoring).isEmpty)
    }

    @Test
    fun semanticValidationRejectsEachInvalidThresholdAndScopeIndependently() {
        val cfg = config()
        val base = cfg.copy(rules = emptyList(), exceptions = emptyList())
        for (threshold in listOf(
            ScoreThresholds(0.5, Double.NaN),
            ScoreThresholds(-0.5, 0.5),
            ScoreThresholds(-1.0, -0.5),
            ScoreThresholds(0.8, 0.8),
        )) {
            val scoring =
                base.analysis.scoring.copy(
                    godClass =
                        base.analysis.scoring.godClass
                            .copy(thresholds = threshold),
                    overall =
                        base.analysis.scoring.overall
                            .copy(thresholds = threshold),
                )
            val errors =
                ConfigSemanticValidatorV1.validateSemantic(base.copy(analysis = base.analysis.copy(scoring = scoring)))
            assertTrue(errors.any { it.path == "analysis.scoring.godClass.thresholds" }, errors.toString())
            assertTrue(errors.any { it.path == "analysis.scoring.overall.thresholds" }, errors.toString())
        }
        val scope = RuleScope(listOf("missing"), listOf("missing"), null, null, null, listOf(" "))
        val scoped = cfg.rules.single().copy(scope = scope)
        val scan = base.project.scan.copy(maxJarBytes = 0, maxClassBytes = -1)
        val invalid = base.copy(rules = listOf(scoped), project = base.project.copy(scan = scan))
        val paths = ConfigSemanticValidatorV1.validateSemantic(invalid).map { it.path }.toSet()
        assertTrue(
            paths.containsAll(
                setOf(
                    "rules[0].scope.includeRoles[0]",
                    "rules[0].scope.excludeRoles[0]",
                    "rules[0].scope.excludeGlobs[0]",
                    "project.scan.maxJarBytes",
                    "project.scan.maxClassBytes",
                ),
            ),
            paths.toString(),
        )
    }

    @Test
    fun artifactFlagsMustAgreeWithAnalysisConfiguration() {
        val cfg = config().copy(rules = emptyList(), exceptions = emptyList())
        val analysis =
            cfg.analysis.copy(
                graphs = cfg.analysis.graphs.copy(enabled = false),
                hotspots = cfg.analysis.hotspots.copy(enabled = false),
                scoring = cfg.analysis.scoring.copy(enabled = false),
            )
        for ((artifact, expected) in listOf(
            ExportAnalysisArtifactsConfig(true, false, false, false) to setOf("export.artifacts.analysis"),
            ExportAnalysisArtifactsConfig(false, true, false, false) to setOf("export.artifacts.analysis.enabled"),
            ExportAnalysisArtifactsConfig(true, false, false, true) to setOf("export.artifacts.analysis.scoring"),
            ExportAnalysisArtifactsConfig(true, true, true, true) to
                setOf(
                    "export.artifacts.analysis.graphs",
                    "export.artifacts.analysis.hotspots",
                    "export.artifacts.analysis.scoring",
                ),
        )) {
            val export = cfg.export.copy(enabled = true, artifacts = ExportArtifactsConfig(analysis = artifact))
            val errors = ConfigSemanticValidatorV1.validateSemantic(cfg.copy(analysis = analysis, export = export))
            assertEquals(expected, errors.map { it.path }.toSet(), errors.toString())
        }
    }

    @Test
    fun roleMatchersDoNotMatchBlankCriteriaOrDefaultPackageSegments() {
        val classes = listOf(owner("App"), owner("demo/api/Endpoint", setOf("marker.Visible")))
        for (matcher in listOf(
            Matcher.PackageContainsSegment(" "),
            Matcher.ClassNameEndsWith(" "),
            Matcher.Annotation(" "),
            Matcher.AnnotationPrefix(" "),
        )) {
            val classifier = RoleClassifier(mapOf("bad" to RoleDef(1, null, matcher)))
            assertTrue(classifier.classify(classes).classToRole.isEmpty())
        }
        val classifier = RoleClassifier(mapOf("api" to RoleDef(1, null, Matcher.PackageContainsSegment(" api "))))
        assertEquals(mapOf("demo.api.Endpoint" to "api"), classifier.classify(classes).classToRole)
        assertFailsWith<IllegalArgumentException> {
            RoleClassifier(mapOf("bad" to RoleDef(1, null, Matcher.PackageRegex(" "))))
        }
    }

    @Test
    fun allowedPackagesAndRoleExportPreserveUnclassifiedAndUnmatchedClasses() {
        val cfg = config()
        val classes = listOf(owner("App"), owner("demo/api/Endpoint"), owner("demo/other/Other"))
        val facts =
            FactIndex(
                classes,
                emptyList(),
                emptyList(),
                emptyList(),
                mapOf("api" to setOf("demo.api.Endpoint")),
                mapOf("demo.api.Endpoint" to "api"),
            )
        val rule =
            RuleDef(
                "arch",
                "allowedPackages",
                null,
                true,
                FindingSeverity.ERROR,
                null,
                mapOf("allowPackages" to listOf("^demo\\.api$")),
            )
        val evaluator = AllowedPackagesRule()
        val findings = evaluator.evaluate(facts, rule, cfg)
        assertEquals(listOf("App", "demo.other.Other"), findings.map { it.classFqn })
        assertTrue(findings.first().message.contains("<default>"))
        assertEquals("", findings.first().data["roleId"])
        val invalid = listOf(emptyMap(), mapOf("allowPackages" to emptyList<String>()), mapOf("allowPackages" to "bad"))
        for (params in invalid) {
            assertTrue(evaluator.evaluate(facts, rule.copy(params = params), cfg).isEmpty())
        }
        val path = Files.createTempFile("shamash-role-contract", ".json")
        try {
            val definitions =
                mapOf(
                    "api" to RoleDef(1, " API ", Matcher.PackageContainsSegment("api")),
                    "blank" to RoleDef(2, " ", Matcher.PackageRegex("missing")),
                    "missing" to RoleDef(3, null, Matcher.PackageRegex("missing")),
                )
            RolesExporter.export(facts, definitions, path, "fixture", "1", "fixture", 0)
            val doc = ObjectMapper().readTree(path.toFile())
            assertEquals(2, doc.path("totals").path("classesUnmatched").asInt())
            val roles = doc.path("roles").associateBy { it.path("id").asText() }
            assertEquals("API", roles.getValue("api").path("description").asText())
            for (id in listOf("blank", "missing")) {
                val role = roles.getValue(id)
                assertEquals(0, role.path("count").asInt())
                assertTrue(role.path("classes").isEmpty)
                assertFalse(role.path("description").isTextual)
            }
        } finally {
            Files.deleteIfExists(path)
        }
    }

    private fun owner(
        name: String,
        annotations: Set<String> = emptySet(),
    ): ClassFact =
        ClassFact(
            TypeRef.fromInternalName(name),
            0,
            null,
            emptySet(),
            annotations,
            false,
            SourceLocation(OriginKind.DIR_CLASS, "$name.class"),
        )

    private fun config(): ShamashAsmConfigV1 =
        requireNotNull(ProjectLayout::class.java.getResourceAsStream(ProjectLayout.STARTER_YML)).reader().use {
            requireNotNull(ConfigValidation.loadAndValidateV1(it).config)
        }
}
