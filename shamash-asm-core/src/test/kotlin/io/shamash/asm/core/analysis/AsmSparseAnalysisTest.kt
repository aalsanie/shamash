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
