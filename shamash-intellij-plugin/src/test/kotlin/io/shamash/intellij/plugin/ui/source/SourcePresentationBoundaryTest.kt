/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.shamash.intellij.plugin.ui.source

import io.shamash.intellij.plugin.analysis.AnalysisCoverage
import io.shamash.intellij.plugin.analysis.AnalysisLifecycle
import io.shamash.intellij.plugin.analysis.AnalysisOutcome
import io.shamash.intellij.plugin.analysis.AnalysisPhase
import io.shamash.psi.core.source.ProjectSourceSnapshot
import io.shamash.psi.core.source.SourceAnalysisProfile
import io.shamash.psi.core.source.SourceCoverage
import io.shamash.psi.core.source.SourceDependency
import io.shamash.psi.core.source.SourceDependencyKind
import io.shamash.psi.core.source.SourceEntity
import io.shamash.psi.core.source.SourceEntityId
import io.shamash.psi.core.source.SourceEntityKind
import io.shamash.psi.core.source.SourceGraphAnalyzer
import io.shamash.psi.core.source.SourcePackageId
import io.shamash.psi.core.source.SourceReference
import io.shamash.psi.core.source.SourceRelationship
import io.shamash.psi.core.source.SourceTarget
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourcePresentationBoundaryTest {
    private val a = entity("left", "shared", "Entry", "demo.Entry.work()")
    private val b = entity("right", "shared", "Target", "demo.Target.accept()")
    private val evidence = SourceReference(a.id.fileUrl, 15, 4, 1)
    private val occurrence = SourceDependency(a.id, SourceTarget.Internal(b.id), SourceDependencyKind.CALL, evidence)
    private val relation = SourceRelationship(a.id, b.id, setOf(SourceDependencyKind.CALL), 1, listOf(evidence))
    private val left = SourcePackageId("left", "shared")
    private val right = SourcePackageId("right", "shared")
    private val graph =
        SourceGraphAnalyzer().analyze(
            ProjectSourceSnapshot(
                SourceAnalysisProfile(),
                listOf(a, b),
                listOf(occurrence, occurrence.copy(target = SourceTarget.External("library.Target"))),
                listOf(relation),
                emptyList(),
                SourceCoverage(2, 2, 0, 2, 0, 0, false),
                true,
            ),
        )

    @Test
    fun signatureSearchAndExternalSamplesRespectModuleIdentity() {
        val model = SourceUiModel(graph)
        assertEquals(listOf(left), model.filteredPackages("left", "WORK()"))
        assertEquals(listOf(a), model.filteredEntities(left, "WORK()"))
        assertTrue(model.filteredEntities(right, "work()").isEmpty())
        assertTrue(model.filteredPackages("right", "work()").isEmpty())
        assertEquals(listOf(right), model.filteredPackages("right", "ACCEPT()"))
        val sample = model.external(SourceSelection.Package(left)).single()
        assertTrue(sample.sampled)
        assertEquals(1L, sample.occurrences)
        assertEquals(0, sample.distinctTargets)
        assertTrue(model.external(SourceSelection.Package(right)).isEmpty())
        assertEquals(sample, model.external(SourceSelection.Declaration(a.id)).single())
    }

    @Test
    fun unmatchedWitnessCannotBecomeNavigableEvidence() {
        val altered = graph.copy(entityEvidence = listOf(occurrence.copy(evidence = evidence.copy(documentStamp = 2))))
        val model = SourceUiModel(altered)
        val outgoing = model.uses(SourceSelection.Declaration(a.id)).single()
        val incoming = model.usedBy(SourceSelection.Declaration(b.id)).single()
        assertEquals(1L, outgoing.occurrences)
        assertEquals(1L, incoming.occurrences)
        assertTrue(outgoing.evidence.isEmpty())
        assertTrue(incoming.evidence.isEmpty())
        val exact = SourceUiModel(graph).uses(SourceSelection.Declaration(a.id)).single()
        assertEquals(evidence, exact.evidence.single().reference)
        assertEquals(SourceTarget.Internal(b.id), exact.evidence.single().target)
        assertEquals(SourceDependencyKind.CALL, exact.evidence.single().kind)
    }

    @Test
    fun failedFirstAttemptCannotExposeAStaleOrCompleteResult() {
        val lifecycle = AnalysisLifecycle<String>()
        val request = requireNotNull(lifecycle.begin())
        assertTrue(lifecycle.fail(request, "source extraction failed"))
        val failed = lifecycle.snapshot()
        assertEquals(AnalysisPhase.FAILED, failed.phase)
        assertEquals(listOf("source extraction failed"), failed.diagnostics)
        assertNull(failed.visibleResult)
        assertNull(failed.resultRelation)
        assertFalse(failed.currentComplete)
        assertFalse(lifecycle.publish(request, AnalysisOutcome.Complete("late", AnalysisCoverage(1, 1))))
        val retry = requireNotNull(lifecycle.begin())
        assertTrue(lifecycle.publish(retry, AnalysisOutcome.Complete("current", AnalysisCoverage(1, 1))))
        assertEquals("current", lifecycle.snapshot().visibleResult?.payload)
        assertTrue(lifecycle.snapshot().currentComplete)
    }

    private fun entity(
        module: String,
        pkg: String,
        name: String,
        signature: String,
    ): SourceEntity =
        SourceEntity(
            SourceEntityId(module, "file:///src/$module", "file:///src/$module/$name.kt", SourceEntityKind.METHOD, signature),
            pkg,
            name,
            0,
        )
}
