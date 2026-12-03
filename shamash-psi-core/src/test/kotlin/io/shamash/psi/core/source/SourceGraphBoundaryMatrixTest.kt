/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.source

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SourceGraphBoundaryMatrixTest {
    private val analyzer = SourceGraphAnalyzer()
    private val a = entity("a", "One")
    private val b = entity("b", "Two")
    private val reference = SourceReference(a.id.fileUrl, 10, 3, 1)
    private val occurrence = SourceDependency(a.id, SourceTarget.Internal(b.id), SourceDependencyKind.CALL, reference)
    private val relationship = SourceRelationship(a.id, b.id, setOf(SourceDependencyKind.CALL), 1, listOf(reference))
    private val snapshot =
        ProjectSourceSnapshot(
            SourceAnalysisProfile(),
            listOf(a, b),
            listOf(occurrence),
            listOf(relationship),
            emptyList(),
            SourceCoverage(2, 2, 0, 1, 0, 0, false),
            true,
        )

    @Test
    fun eachCoverageDeficitIndependentlyPreventsCompleteConclusions() {
        val coverage = snapshot.coverage
        val deficits =
            listOf(
                coverage.copy(truncated = true),
                coverage.copy(failedFiles = 1),
                coverage.copy(unresolvedOccurrences = 1),
                coverage.copy(analyzedFiles = 1),
            )
        for (deficit in deficits) {
            val graph = analyzer.analyze(snapshot.copy(coverage = deficit))
            assertFalse(graph.complete, deficit.toString())
            assertFalse(graph.cycleAbsenceEstablished)
            assertEquals(1, graph.packageDependencies.size)
        }
        val diagnostic = SourceDiagnostic(a.id.fileUrl, "extract", "Incomplete resolution")
        val diagnosed = analyzer.analyze(snapshot.copy(diagnostics = listOf(diagnostic)))
        assertFalse(diagnosed.complete)
        assertEquals(listOf(diagnostic), diagnosed.diagnostics)
        val clean = analyzer.analyze(snapshot)
        assertTrue(clean.complete)
        assertTrue(clean.cycleAbsenceEstablished)
    }

    @Test
    fun invalidEvidenceFieldsCannotIndependentlyCertifyAnEdge() {
        val wrongKind = occurrence.copy(kind = SourceDependencyKind.TYPE)
        val wrongWitness = occurrence.copy(evidence = reference.copy(documentStamp = 2))
        val wrongFile = occurrence.copy(evidence = reference.copy(fileUrl = b.id.fileUrl))
        val emptyRange = occurrence.copy(evidence = reference.copy(length = 0))
        for ((candidate, relation) in listOf(
            wrongKind to relationship,
            wrongWitness to relationship,
            wrongFile to relationship.copy(witnesses = listOf(wrongFile.evidence)),
            emptyRange to relationship.copy(witnesses = listOf(emptyRange.evidence)),
        )) {
            val graph = analyzer.analyze(snapshot.copy(references = listOf(candidate), relationships = listOf(relation)))
            assertFalse(graph.complete)
            assertTrue(graph.entityRelationships.isEmpty())
            assertTrue(graph.packageDependencies.isEmpty())
            assertTrue(graph.diagnostics.any { it.message.contains("No verified source occurrence") })
        }
        val absentOwner = analyzer.analyze(snapshot.copy(entities = listOf(b)))
        assertFalse(absentOwner.complete)
        assertTrue(absentOwner.entityRelationships.isEmpty())
        assertTrue(absentOwner.diagnostics.any { it.message.contains("Missing declaration") })
    }

    @Test
    fun externalSamplesRequireKnownOwnersAndExactPositiveRanges() {
        val ext = occurrence.copy(target = SourceTarget.External("outside.Target"))
        val unknown = ext.copy(from = a.id.copy(signature = "missing"))
        val wrongFile = ext.copy(evidence = reference.copy(fileUrl = b.id.fileUrl))
        val emptyRange = ext.copy(evidence = reference.copy(length = 0))
        for (invalid in listOf(unknown, wrongFile, emptyRange)) {
            val graph = analyzer.analyze(snapshot.copy(references = snapshot.references + invalid))
            assertFalse(graph.complete)
            assertTrue(graph.externalEvidence.isEmpty())
            assertEquals(1, graph.packageDependencies.size)
            assertTrue(graph.diagnostics.any { it.message.contains("Invalid external reference evidence") })
        }
        val valid = analyzer.analyze(snapshot.copy(references = snapshot.references + listOf(ext, ext)))
        assertTrue(valid.complete)
        assertEquals(1, valid.externalEvidence.size)
        assertTrue(valid.externalEvidenceIsSampled)
    }

    @Test
    fun packageWitnessLimitsApplyAcrossDistinctEntityRelationships() {
        val c = entity("a", "Three")
        val d = entity("b", "Four")
        val extraReference = SourceReference(c.id.fileUrl, 20, 5, 1)
        val extra = SourceDependency(c.id, SourceTarget.Internal(d.id), SourceDependencyKind.TYPE, extraReference)
        val extraRelation = SourceRelationship(c.id, d.id, setOf(SourceDependencyKind.TYPE), 6, listOf(extraReference))
        val expanded =
            snapshot.copy(
                profile = snapshot.profile.copy(maxWitnesses = 1),
                entities = listOf(a, b, c, d, a),
                references = listOf(occurrence, extra),
                relationships = listOf(relationship, extraRelation),
                coverage = snapshot.coverage.copy(eligibleFiles = 4, analyzedFiles = 4, resolvedOccurrences = 7),
            )
        val graph = analyzer.analyze(expanded)
        assertTrue(graph.complete)
        assertEquals(4, graph.entities.size)
        val edge = graph.packageDependencies.single()
        assertEquals(2, edge.distinctEntityRelationships)
        assertEquals(7L, edge.occurrences)
        assertEquals(setOf(SourceDependencyKind.CALL, SourceDependencyKind.TYPE), edge.kinds)
        assertEquals(1, edge.witnesses.size)
        assertEquals(2, graph.entityRelationships.size)
        assertEquals(edge, analyzer.analyze(expanded.copy(relationships = expanded.relationships.reversed())).packageDependencies.single())
    }

    @Test
    fun nonPositiveWitnessLimitsAndOccurrenceOverflowAreRejected() {
        for (limit in listOf(0, -1)) {
            assertFailsWith<IllegalArgumentException> {
                analyzer.analyze(snapshot.copy(profile = snapshot.profile.copy(maxWitnesses = limit)))
            }
        }
        val c = entity("c", "Three")
        val second = occurrence.copy(target = SourceTarget.Internal(c.id))
        val overflowing =
            snapshot.copy(
                entities = listOf(a, b, c),
                references = listOf(occurrence, second),
                relationships = listOf(relationship.copy(occurrences = Long.MAX_VALUE), relationship.copy(target = c.id)),
            )
        assertFailsWith<ArithmeticException> { analyzer.analyze(overflowing) }
    }

    private fun entity(
        pkg: String,
        name: String,
    ): SourceEntity =
        SourceEntity(
            SourceEntityId("module", "file:///src", "file:///src/$pkg/$name.kt", SourceEntityKind.CLASS, "$pkg.$name"),
            pkg,
            name,
            0,
        )
}
