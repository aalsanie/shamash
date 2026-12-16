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
import io.shamash.intellij.plugin.analysis.AnalysisPhase
import io.shamash.intellij.plugin.analysis.AnalysisRequest
import io.shamash.intellij.plugin.analysis.AnalysisSnapshot
import io.shamash.intellij.plugin.analysis.Completeness
import io.shamash.intellij.plugin.analysis.IdeAnalysisCoordinator
import io.shamash.intellij.plugin.analysis.IdeAnalysisState
import io.shamash.intellij.plugin.analysis.ResultRelation
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SourceGuidanceTest {
    @Test
    fun recoveryStepsExplainWhatToDoWithoutExternalDocumentation() {
        val expected =
            mapOf(
                AnalysisPhase.WAITING_FOR_INDEX to "will start",
                AnalysisPhase.PARTIAL to "module dependencies",
                AnalysisPhase.FAILED to "diagnostics",
                AnalysisPhase.UNAVAILABLE to "when the project is ready",
                AnalysisPhase.CANCELLED to "Analyze again",
                AnalysisPhase.STALE to "Analyze again",
            )
        for (phase in AnalysisPhase.entries) {
            val recovery = SourceGuidance.nextStep(state(phase))
            expected[phase]?.let { assertTrue(recovery.contains(it), recovery) } ?: assertEquals("", recovery)
        }
        val unknown = state(AnalysisPhase.UNAVAILABLE).copy(attemptCoverage = AnalysisCoverage(reason = "UNKNOWN_PLATFORM"))
        assertTrue(SourceGuidance.nextStep(unknown).contains("Kotlin JVM target"))
        val changed = unknown.copy(attemptCoverage = AnalysisCoverage(reason = "REVISION_CHANGED"))
        assertTrue(SourceGuidance.detailStatus(changed).contains("edits are complete"))
        assertTrue(!SourceGuidance.detailStatus(changed).contains("REVISION_CHANGED"))
        assertTrue(SourceGuidance.detailStatus(state(AnalysisPhase.PARTIAL)).startsWith("Next step"))
    }

    private fun state(phase: AnalysisPhase) = IdeAnalysisState<IdeAnalysisCoordinator.SourcePresentation>(phase = phase)

    @Test
    fun allLifecyclePhasesHaveTruthfulProductCopy() {
        assertEquals("Understand your project's dependencies", SourceGuidance.status(state(AnalysisPhase.IDLE)))
        assertEquals(
            "Waiting for IntelliJ to finish indexing",
            SourceGuidance.status(state(AnalysisPhase.WAITING_FOR_INDEX)),
        )
        assertEquals("Analyzing source dependencies…", SourceGuidance.status(state(AnalysisPhase.EXTRACTING)))
        assertEquals("Analyzing source dependencies…", SourceGuidance.status(state(AnalysisPhase.BUILDING_GRAPH)))
        assertEquals("Source analysis complete", SourceGuidance.status(state(AnalysisPhase.COMPLETED)))
        assertEquals(
            "Some source dependencies could not be analyzed",
            SourceGuidance.status(state(AnalysisPhase.PARTIAL)),
        )
        assertEquals("Source analysis couldn't finish", SourceGuidance.status(state(AnalysisPhase.FAILED)))
        assertEquals("Analysis cancelled", SourceGuidance.status(state(AnalysisPhase.CANCELLED)))
        assertEquals("Code changed since this analysis", SourceGuidance.status(state(AnalysisPhase.STALE)))
        assertEquals(
            "Source analysis is unavailable for this project",
            SourceGuidance.status(state(AnalysisPhase.UNAVAILABLE)),
        )
    }

    @Test
    fun unavailableWithoutCoverageDoesNotInventAnExclusionReason() {
        val unavailable = state(AnalysisPhase.UNAVAILABLE)
        assertEquals("Source analysis is unavailable for this project", SourceGuidance.status(unavailable))
        assertTrue(SourceGuidance.detailStatus(unavailable).contains("when the project is ready"))
        assertTrue(!SourceGuidance.detailStatus(unavailable).contains("excluded"))
    }

    @Test
    fun unavailableNoSourceDoesNotClaimCleanArchitecture() {
        val s =
            state(AnalysisPhase.UNAVAILABLE).copy(
                attemptCoverage = AnalysisCoverage(eligibleFiles = 0, reason = "NO_SOURCE"),
                diagnostics = listOf("No supported production Java/Kotlin source files"),
            )
        assertEquals("No supported production source found", SourceGuidance.status(s))
        assertTrue(SourceGuidance.detailStatus(s).contains("Import a Java/Kotlin JVM module"))
        assertTrue(SourceGuidance.detailStatus(s).contains("No supported production"))
    }

    @Test
    fun staleStatusDistinguishesRootsFromSourceChanges() {
        val old =
            AnalysisSnapshot(
                AnalysisRequest(1, 0, 0),
                Completeness.COMPLETE,
                AnalysisCoverage(1, 1),
                IdeAnalysisCoordinator.SourcePresentation(),
                emptyList(),
            )
        val rootChange =
            state(AnalysisPhase.STALE).copy(
                rootRevision = 2,
                sourceRevision = 0,
                visibleResult = old,
                resultRelation = ResultRelation.STALE,
            )
        val edit = rootChange.copy(rootRevision = 0, sourceRevision = 1)
        assertEquals("Project structure changed; analyze again", SourceGuidance.status(rootChange))
        assertEquals("Code changed since this analysis", SourceGuidance.status(edit))
        assertTrue(SourceGuidance.detailStatus(rootChange).contains("Previous analysis evidence"))
    }

    @Test
    fun partialAndFailedStatesRetainDiagnosticsAndExplicitLimits() {
        val previous =
            AnalysisSnapshot(
                AnalysisRequest(1, 0, 0),
                Completeness.PARTIAL,
                AnalysisCoverage(4, 3, 1, 10, 2),
                IdeAnalysisCoordinator.SourcePresentation(),
                listOf("previous failure"),
            )
        val failed =
            state(AnalysisPhase.FAILED).copy(
                visibleResult = previous,
                resultRelation = ResultRelation.PREVIOUS,
                attemptCoverage = AnalysisCoverage(4, 3, 1, 10, 2, "Internal limit"),
                diagnostics = (1..12).map { "error " + it },
            )
        val message = SourceGuidance.detailStatus(failed)
        assertTrue(message.contains("3 of 4"))
        assertTrue(message.contains("2 unresolved"))
        assertTrue(message.contains("1 file could not"))
        assertTrue(message.contains("Showing 10 of 12 diagnostics"))
        assertTrue(message.contains("Previous analysis"))
        assertTrue(message.contains("missing cycles cannot be ruled out"))
    }

    @Test
    fun unknownKotlinPlatformIsUnavailableWithScopeExplanation() {
        val unavailable =
            state(AnalysisPhase.UNAVAILABLE).copy(
                attemptCoverage =
                    AnalysisCoverage(
                        eligibleFiles = 0,
                        reason = "UNKNOWN_PLATFORM",
                        excludedFiles = 3,
                        excludedReasons = mapOf("UNKNOWN_PLATFORM" to 1, "NON_JVM" to 2),
                    ),
            )
        assertEquals("Source analysis is unavailable for this project", SourceGuidance.status(unavailable))
        val details = SourceGuidance.detailStatus(unavailable)
        assertTrue(details.contains("configure its Kotlin JVM target"))
        assertTrue(details.contains("1 unknown platform source file"))
        assertTrue(details.contains("2 non-JVM source files"))
    }

    @Test
    fun completedJvmSubsetExplainsExplicitlyExcludedPlatforms() {
        val facts =
            io.shamash.psi.core.source.ProjectSourceSnapshot(
                io.shamash.psi.core.source
                    .SourceAnalysisProfile(),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
                io.shamash.psi.core.source.SourceCoverage(
                    1,
                    1,
                    0,
                    0,
                    0,
                    3,
                    false,
                    mapOf("NON_JVM" to 2, "TEST" to 1),
                ),
                true,
            )
        val current =
            AnalysisSnapshot(
                AnalysisRequest(1, 0, 0),
                Completeness.COMPLETE,
                AnalysisCoverage(1, 1),
                IdeAnalysisCoordinator.SourcePresentation(sourceFacts = facts),
                emptyList(),
            )
        val completed =
            state(AnalysisPhase.COMPLETED).copy(
                visibleResult = current,
                resultRelation = ResultRelation.CURRENT,
            )
        assertTrue(SourceGuidance.detailStatus(completed).contains("2 non-JVM source files"))
        assertTrue(SourceGuidance.detailStatus(completed).contains("1 test source file"))
    }

    @Test
    fun exclusionSummaryPrefersCurrentAttemptButFallsBackToStoredEvidence() {
        val facts =
            io.shamash.psi.core.source.ProjectSourceSnapshot(
                io.shamash.psi.core.source
                    .SourceAnalysisProfile(),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
                io.shamash.psi.core.source.SourceCoverage(
                    1,
                    1,
                    0,
                    0,
                    0,
                    1,
                    false,
                    mapOf("NON_JVM" to 1),
                ),
                true,
            )
        val result =
            AnalysisSnapshot(
                AnalysisRequest(1, 0, 0),
                Completeness.COMPLETE,
                AnalysisCoverage(1, 1),
                IdeAnalysisCoordinator.SourcePresentation(sourceFacts = facts),
                emptyList(),
            )
        val fallback =
            state(AnalysisPhase.COMPLETED).copy(
                visibleResult = result,
                resultRelation = ResultRelation.CURRENT,
                attemptCoverage = AnalysisCoverage(excludedReasons = emptyMap()),
            )
        assertTrue(SourceGuidance.detailStatus(fallback).contains("1 non-JVM source file"))

        val current =
            fallback.copy(
                attemptCoverage = AnalysisCoverage(excludedReasons = mapOf("GENERATED" to 2)),
            )
        val currentDetails = SourceGuidance.detailStatus(current)
        assertTrue(currentDetails.contains("2 generated source files"))
        assertTrue(!currentDetails.contains("1 non-JVM source file"))

        val missingFacts = fallback.copy(visibleResult = result.copy(payload = null))
        assertTrue(!SourceGuidance.detailStatus(missingFacts).contains("Outside this JVM scope"))
        assertTrue(!SourceGuidance.detailStatus(state(AnalysisPhase.COMPLETED)).contains("Outside this JVM scope"))
    }

    @Test
    fun absentProgressCountsAndZeroFailuresDoNotInventDiagnostics() {
        val partial =
            state(AnalysisPhase.PARTIAL).copy(
                attemptCoverage = AnalysisCoverage(eligibleFiles = 5, unresolvedOccurrences = 0, failedFiles = 0),
                diagnostics = listOf("One diagnostic"),
            )
        val detail = SourceGuidance.detailStatus(partial)
        assertTrue(detail.contains("Analyzed 0 of 5"))
        assertTrue(detail.contains("One diagnostic"))
        assertTrue(!detail.contains("unresolved source references"))
        assertTrue(!detail.contains("files could not be analyzed"))
        assertTrue(!detail.contains("Showing 10"))
        assertTrue(!detail.contains("Previous analysis evidence"))
    }

    @Test
    fun firstUseHelpIsOfflineAndExplainsLimitsAndAdvancedCapabilities() {
        val copy = SourceGuidance.detailStatus(state(AnalysisPhase.IDLE))
        assertTrue(copy.contains("Analyze project"))
        assertTrue(SourceGuidance.SCOPE_LINE.contains("Project rules not evaluated"))
        assertTrue(SourceGuidance.OFFLINE_HELP.contains("Java/Kotlin"))
        assertTrue(SourceGuidance.CYCLE_EXPLANATION.contains("may be intentional"))
        assertTrue(SourceGuidance.CYCLE_EXPLANATION.contains("removing a displayed edge"))
        assertTrue(SourceGuidance.REPOSITORY_URL.startsWith("https://github.com/aalsanie/shamash"))
        assertTrue(SourceGuidance.SOURCE_URL.startsWith(SourceGuidance.REPOSITORY_URL))
        assertTrue(SourceGuidance.LICENSE_URL.endsWith("/shamash-intellij-plugin/LICENSE"))
        assertTrue(SourceGuidance.CORE_LICENSE_URL.endsWith("/LICENSE"))
    }

    @Test
    fun completedWithoutGraphAndPartialAttemptDoNotInventSuccess() {
        val previous =
            AnalysisSnapshot(
                AnalysisRequest(1, 0, 0),
                Completeness.COMPLETE,
                AnalysisCoverage(1, 1),
                IdeAnalysisCoordinator.SourcePresentation(),
                emptyList(),
            )
        val complete = state(AnalysisPhase.COMPLETED).copy(visibleResult = previous, resultRelation = ResultRelation.CURRENT)
        assertEquals("Source analysis complete", SourceGuidance.status(complete))
        assertEquals("Source analysis complete", SourceGuidance.status(complete.copy(visibleResult = previous.copy(payload = null))))
        val partial = state(AnalysisPhase.PARTIAL).copy(attemptCoverage = AnalysisCoverage(unresolvedOccurrences = 0, failedFiles = 0))
        assertTrue(SourceGuidance.detailStatus(partial).contains("missing cycles"))
        assertTrue(!SourceGuidance.detailStatus(partial).contains("unresolved source references"))
        val noRelation = complete.copy(resultRelation = null)
        assertTrue(SourceGuidance.detailStatus(noRelation).contains("Previous analysis evidence"))
    }

    @Test
    fun installedSourceLinksArePinnedToTheirMatchingCommitAndCannotBeRedirected() {
        val commit = "0123456789abcdef0123456789abcdef01234567"
        val exact = SourceGuidance.sourceRoot(SourceGuidance.REPOSITORY_URL + "/tree/" + commit + "\n")
        assertEquals(SourceGuidance.REPOSITORY_URL + "/tree/" + commit, exact)
        assertEquals(
            SourceGuidance.REPOSITORY_URL + "/tree/v1.0.0",
            SourceGuidance.sourceRoot(SourceGuidance.REPOSITORY_URL + "/tree/v1.0.0"),
        )
        assertEquals(SourceGuidance.REPOSITORY_URL + "/tree/main", SourceGuidance.sourceRoot(null))
        assertEquals(
            SourceGuidance.REPOSITORY_URL + "/tree/main",
            SourceGuidance.sourceRoot("https://evil.invalid/tree/" + commit),
        )
        assertEquals(
            SourceGuidance.REPOSITORY_URL + "/tree/main",
            SourceGuidance.sourceRoot(SourceGuidance.REPOSITORY_URL + "/tree/" + commit + "/other"),
        )
    }
}
