/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.analysis

import io.shamash.asm.core.config.schema.v1.model.AnalysisConfig
import io.shamash.asm.core.config.schema.v1.model.GodClassScoringConfig
import io.shamash.asm.core.config.schema.v1.model.Granularity
import io.shamash.asm.core.config.schema.v1.model.GraphsConfig
import io.shamash.asm.core.config.schema.v1.model.HotspotsConfig
import io.shamash.asm.core.config.schema.v1.model.OverallScoringConfig
import io.shamash.asm.core.config.schema.v1.model.ScoreModel
import io.shamash.asm.core.config.schema.v1.model.ScoringConfig
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.DependencyEdge
import io.shamash.asm.core.facts.model.DependencyKind
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.query.FactIndex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AsmSparseAnalysisTest {
    @Test
    fun emptyClassInventoryDoesNotInventScoresOrHotspots() {
        val empty = FactIndex.empty()
        val dangling = empty.copy(edges = listOf(edge("missing/A", "outside/B")))
        for (facts in listOf(empty, dangling)) {
            val result = AsmAnalysisPipeline.run(facts, config())
            assertEquals(0, assertNotNull(result.graphs).nodeCount)
            val hotspots = assertNotNull(result.hotspots)
            assertTrue(hotspots.classHotspots.isEmpty())
            assertTrue(hotspots.packageHotspots.isEmpty())
            val scores = assertNotNull(result.scoring)
            assertTrue(assertNotNull(scores.godClass).rows.isEmpty())
            assertTrue(assertNotNull(scores.overall).rows.isEmpty())
        }
    }

    @Test
    fun disabledAnalysisReturnsNoMeasuredComponents() {
        val base = config()
        val disabled =
            base.copy(
                graphs = base.graphs.copy(enabled = false),
                hotspots = base.hotspots.copy(enabled = false),
                scoring = base.scoring.copy(enabled = false),
            )
        assertFalse(AsmAnalysisPipeline.shouldRun(disabled))
        assertTrue(AsmAnalysisPipeline.run(FactIndex.empty(), disabled).isEmpty)
    }

    @Test
    fun packageCycleAndExternalCouplingRetainDifferentDenominators() {
        val facts =
            FactIndex.empty().copy(
                classes = listOf(cls("a/A"), cls("b/B"), cls("c/C")),
                edges = listOf(edge("a/A", "b/B"), edge("b/B", "a/A"), edge("a/A", "outside/Lib")),
            )
        val result = AsmAnalysisPipeline.run(facts, config())
        val graph = assertNotNull(result.graphs)
        assertEquals(listOf(listOf("a", "b")), graph.cyclicSccs)
        val rows = assertNotNull(assertNotNull(result.scoring).overall).rows.associateBy { it.packageName }
        assertEquals(1.0, rows.getValue("a").raw["cycles"])
        assertEquals(0.5, rows.getValue("a").raw["dependencyDensity"])
        assertEquals(0.5, rows.getValue("a").raw["externalCoupling"])
        assertEquals(0.0, rows.getValue("b").raw["externalCoupling"])
        assertEquals(0.0, rows.getValue("c").score)
        assertEquals(SeverityBand.OK, rows.getValue("c").band)
        val classes = assertNotNull(assertNotNull(result.scoring).godClass).rows.associateBy { it.classFqn }
        assertEquals(0, classes.getValue("c.C").raw["packageSpread"])
        assertEquals(1, classes.getValue("a.A").raw["packageSpread"])
    }

    @Test
    fun scoringRejectsInvalidEffectiveWeightsBeforeEvaluatingFacts() {
        val base = config()
        val good =
            io.shamash.asm.core.config.schema.v1.model
                .GodClassWeights(1.0, 0.0, 0.0, 0.0, 0.0)
        val invalid =
            listOf(
                good.copy(methods = Double.NaN),
                good.copy(fields = -1.0),
                good.copy(fanIn = Double.POSITIVE_INFINITY),
                good.copy(methods = 0.0),
                good.copy(methods = Double.MAX_VALUE, fields = Double.MAX_VALUE),
            )
        for (weights in invalid) {
            val scoring = base.scoring.copy(godClass = base.scoring.godClass.copy(weights = weights))
            val failure =
                kotlin.test.assertFailsWith<IllegalArgumentException> {
                    AsmAnalysisPipeline.run(FactIndex.empty(), base.copy(scoring = scoring))
                }
            assertTrue(failure.message.orEmpty().contains("analysis.scoring.godClass.weights"))
        }
        val overall =
            io.shamash.asm.core.config.schema.v1.model
                .OverallWeights(0.0, 0.0, 1.0, 0.0)
        val scoring =
            base.scoring.copy(
                godClass = base.scoring.godClass.copy(enabled = false),
                overall = base.scoring.overall.copy(weights = overall),
            )
        val failure =
            kotlin.test.assertFailsWith<IllegalArgumentException> {
                AsmAnalysisPipeline.run(FactIndex.empty(), base.copy(scoring = scoring))
            }
        assertTrue(failure.message.orEmpty().contains("positive, finite total weight"))
    }

    @Test
    fun independentScoringComponentsRespectExplicitWeightsAndThresholds() {
        val facts =
            FactIndex.empty().copy(
                classes = listOf(cls("a/A"), cls("b/B"), cls("c/C")),
                edges = listOf(edge("a/A", "b/B"), edge("a/A", "outside/Lib"), edge("b/B", "a/A")),
            )
        val base = config()
        val thresholds =
            io.shamash.asm.core.config.schema.v1.model
                .ScoreThresholds(0.4, 0.8)
        val overallWeights =
            io.shamash.asm.core.config.schema.v1.model
                .OverallWeights(0.0, 0.0, 99.0, 1.0)
        val scoring =
            base.scoring.copy(
                godClass = base.scoring.godClass.copy(enabled = false),
                overall = base.scoring.overall.copy(weights = overallWeights, thresholds = thresholds),
            )
        val result = assertNotNull(AsmAnalysisPipeline.run(facts, base.copy(scoring = scoring)).scoring)
        kotlin.test.assertNull(result.godClass)
        val packages = assertNotNull(result.overall)
        assertEquals(thresholds, packages.thresholds)
        val rows = packages.rows.associateBy { it.packageName }
        assertEquals(0.5, rows.getValue("a").score)
        assertEquals(SeverityBand.WARN, rows.getValue("a").band)
        assertEquals(0.0, rows.getValue("b").score)
        assertTrue(rows.values.none { "godClassPrevalence" in it.raw })
        val godWeights =
            io.shamash.asm.core.config.schema.v1.model
                .GodClassWeights(0.0, 0.0, 1.0, 0.0, 0.0)
        val godOnly =
            scoring.copy(
                godClass = base.scoring.godClass.copy(weights = godWeights, thresholds = thresholds),
                overall = scoring.overall.copy(enabled = false),
            )
        val godResult = assertNotNull(AsmAnalysisPipeline.run(facts, base.copy(scoring = godOnly)).scoring)
        kotlin.test.assertNull(godResult.overall)
        val classes = assertNotNull(godResult.godClass)
        assertEquals(thresholds, classes.thresholds)
        assertEquals(1.0, classes.rows.first().score)
        assertEquals(SeverityBand.ERROR, classes.rows.first().band)
        assertEquals(0.0, classes.rows.single { it.classFqn == "c.C" }.score)
    }

    @Test
    fun graphAndHotspotExternalScopeAreIndependentOfInternalScores() {
        val facts =
            FactIndex.empty().copy(
                classes = listOf(cls("a/A"), cls("a/B"), cls("b/C")),
                edges = listOf(edge("a/A", "a/B"), edge("a/A", "b/C"), edge("a/A", "outside/Lib")),
            )
        val base = config()
        val external =
            base.copy(
                graphs = base.graphs.copy(includeExternalBuckets = true),
                hotspots = base.hotspots.copy(includeExternal = true),
            )
        val internalResult = AsmAnalysisPipeline.run(facts, base)
        val externalResult = AsmAnalysisPipeline.run(facts, external)
        assertEquals(internalResult.scoring, externalResult.scoring)
        assertTrue(assertNotNull(externalResult.graphs).nodeCount > assertNotNull(internalResult.graphs).nodeCount)

        fun spread(result: AnalysisResult): Int =
            assertNotNull(result.hotspots)
                .classHotspots
                .single { it.id == "a.A" }
                .reasons
                .single { it.metric == HotspotMetric.PACKAGE_SPREAD }
                .value
        assertEquals(2, spread(internalResult))
        assertEquals(3, spread(externalResult))
    }

    @Test
    fun optionalAnalysisSidecarsPublishOnlyPresentComponents() {
        val base = config()
        val full = AsmAnalysisPipeline.run(FactIndex.empty().copy(classes = listOf(cls("a/A"))), base)
        val root =
            java.nio.file.Files
                .createTempDirectory("shamash-analysis-components")
        try {
            val cases =
                listOf(
                    AnalysisResult(),
                    AnalysisResult(graphs = full.graphs),
                    AnalysisResult(hotspots = full.hotspots),
                    AnalysisResult(scoring = full.scoring),
                    full,
                )
            for ((index, result) in cases.withIndex()) {
                val directory = root.resolve(index.toString())
                val paths =
                    io.shamash.asm.core.export.analysis.AnalysisExporter.export(
                        result,
                        directory,
                        "Shamash",
                        "test",
                        "fixture",
                        42L,
                    )
                for ((component, path) in listOf(
                    result.graphs to paths.graphsPath,
                    result.hotspots to paths.hotspotsPath,
                    result.scoring to paths.scoresPath,
                )) {
                    assertEquals(component != null, path != null)
                    if (path != null) {
                        val doc =
                            com.fasterxml.jackson.databind
                                .ObjectMapper()
                                .readTree(path.toFile())
                        assertEquals(42L, doc.get("generatedAtEpochMillis").asLong())
                        assertEquals("fixture", doc.get("projectName").asText())
                        assertEquals(1, doc.get("schemaVersion").asInt())
                    }
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun factIndexMergePreservesExistingRolesUnlessReplacementIsPopulated() {
        val a = cls("a/A")
        val b = cls("b/B")
        val first =
            FactIndex.empty().copy(
                classes = listOf(a),
                roles = mapOf("a" to setOf(a.fqName)),
                classToRole = mapOf(a.fqName to "a"),
            )
        val second = FactIndex.empty().copy(classes = listOf(b), edges = listOf(edge("b/B", "a/A")))
        val merged = first.merge(second)
        assertEquals(listOf(a, b), merged.classes)
        assertEquals(second.edges, merged.edges)
        assertEquals(first.roles, merged.roles)
        assertEquals(first.classToRole, merged.classToRole)
        val replacement = second.copy(roles = mapOf("b" to setOf(b.fqName)), classToRole = mapOf(b.fqName to "b"))
        assertEquals(replacement.roles, first.merge(replacement).roles)
        assertEquals(replacement.classToRole, first.merge(replacement).classToRole)
    }

    @Test
    fun independentCyclesAndDanglingOriginsRetainStableGraphAndRawCounts() {
        val facts =
            FactIndex.empty().copy(
                classes = listOf(cls("a/A"), cls("b/B"), cls("c/C"), cls("d/D"), cls("e/E")),
                edges =
                    listOf(
                        edge("a/A", "b/B").copy(detail = "second"),
                        edge("a/A", "b/B").copy(detail = "first"),
                        edge("b/B", "a/A"),
                        edge("c/C", "d/D"),
                        edge("d/D", "c/C"),
                        edge("outside/Unknown", "a/A"),
                    ),
            )
        val first = AsmAnalysisPipeline.run(facts, config())
        val second = AsmAnalysisPipeline.run(facts.copy(edges = facts.edges.reversed(), classes = facts.classes.reversed()), config())
        assertEquals(first, second)
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), assertNotNull(first.graphs).cyclicSccs)
        val rows = assertNotNull(assertNotNull(first.scoring).godClass).rows.associateBy { it.classFqn }
        assertEquals(1, rows.getValue("a.A").raw["fanOut"])
        assertEquals(0, rows.getValue("e.E").raw["fanOut"])
        assertTrue(rows.keys.none { it.startsWith("outside.") })
    }

    private fun config() =
        AnalysisConfig(
            graphs = GraphsConfig(true, Granularity.PACKAGE, false),
            hotspots = HotspotsConfig(true, 5, false),
            scoring =
                ScoringConfig(
                    true,
                    ScoreModel.V1,
                    GodClassScoringConfig(true, null, null),
                    OverallScoringConfig(true, null, null),
                ),
        )

    private fun cls(name: String) =
        ClassFact(
            type = TypeRef.fromInternalName(name),
            access = 1,
            superType = null,
            interfaces = emptySet(),
            annotationsFqns = emptySet(),
            hasMainMethod = false,
            location = location(name),
        )

    private fun edge(
        from: String,
        to: String,
    ) = DependencyEdge(
        TypeRef.fromInternalName(from),
        TypeRef.fromInternalName(to),
        DependencyKind.METHOD_CALL,
        location(from),
        null,
    )

    private fun location(name: String) = SourceLocation(OriginKind.DIR_CLASS, "$name.class")
}
