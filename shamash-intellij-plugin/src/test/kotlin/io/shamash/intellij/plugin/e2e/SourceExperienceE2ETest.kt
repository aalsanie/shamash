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
package io.shamash.intellij.plugin.e2e

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import io.shamash.intellij.plugin.analysis.AnalysisCoverage
import io.shamash.intellij.plugin.analysis.AnalysisPhase
import io.shamash.intellij.plugin.analysis.AnalysisRequest
import io.shamash.intellij.plugin.analysis.AnalysisSnapshot
import io.shamash.intellij.plugin.analysis.Completeness
import io.shamash.intellij.plugin.analysis.IdeAnalysisCoordinator
import io.shamash.intellij.plugin.analysis.IdeAnalysisState
import io.shamash.intellij.plugin.analysis.ResultRelation
import io.shamash.intellij.plugin.ui.source.PageControls
import io.shamash.intellij.plugin.ui.source.ShamashSourcePanel
import io.shamash.intellij.plugin.ui.source.SourceEvidence
import io.shamash.intellij.plugin.ui.source.SourceEvidencePanel
import io.shamash.intellij.plugin.ui.source.SourceUiModel
import io.shamash.psi.core.source.ProjectSourceSnapshot
import io.shamash.psi.core.source.SourceAnalysisProfile
import io.shamash.psi.core.source.SourceCoverage
import io.shamash.psi.core.source.SourceDependency
import io.shamash.psi.core.source.SourceDependencyKind
import io.shamash.psi.core.source.SourceEntity
import io.shamash.psi.core.source.SourceEntityId
import io.shamash.psi.core.source.SourceEntityKind
import io.shamash.psi.core.source.SourceExternalReference
import io.shamash.psi.core.source.SourceGraphAnalyzer
import io.shamash.psi.core.source.SourcePackageId
import io.shamash.psi.core.source.SourceReference
import io.shamash.psi.core.source.SourceRelationship
import io.shamash.psi.core.source.SourceTarget
import java.awt.Component
import java.awt.Container
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JMenuItem
import javax.swing.JViewport
import javax.swing.tree.TreePath

class SourceExperienceE2ETest : ShamashPluginE2eTestBase() {
    fun testFirstUseShowsExactlyTwoDestinationsWithoutStartingAnalysis() {
        runInEdtAndWait {
            val coordinator = IdeAnalysisCoordinator.getInstance(project)
            val before = coordinator.state().requestGeneration
            val view = ShamashSourcePanel(project)
            try {
                assertEquals("Shamash source analysis", view.accessibleContext.accessibleName)
                assertEquals("Findings", view.findings.accessibleContext.accessibleName)
                assertEquals("Explore", view.explore.accessibleContext.accessibleName)
                assertEquals(2, view.tabs.tabCount)
                assertEquals("Findings", view.tabs.getTitleAt(0))
                assertEquals("Explore", view.tabs.getTitleAt(1))
                assertEquals("Analyze project", view.analyze.text)
                assertEquals("Understand your project's dependencies", view.status.text)
                assertTrue(view.scope.text.contains("Project rules not evaluated"))
                assertEquals(before, coordinator.state().requestGeneration)
                assertFalse(view.cancel.isEnabled)
            } finally {
                Disposer.dispose(view)
            }
        }
    }

    fun testAnalyzeButtonPublishesActualProjectSourceGraphToBothTabs() {
        val root = myFixture.tempDirFixture.findOrCreateDir("src/main/java")
        PsiTestUtil.addSourceRoot(myModule, root)
        myFixture.addFileToProject(
            "src/main/java/left/Left.java",
            "package left; public class Left { right.Right dependency; }",
        )
        myFixture.addFileToProject(
            "src/main/java/right/Right.java",
            "package right; public class Right { left.Left dependency; }",
        )
        lateinit var panel: ShamashSourcePanel
        runInEdtAndWait {
            panel = ShamashSourcePanel(project)
            panel.analyze.doClick()
        }
        try {
            val coordinator = IdeAnalysisCoordinator.getInstance(project)
            var done = false
            var rendered = false
            for (attempt in 0 until 500) {
                PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
                done = !coordinator.state().active
                if (done) {
                    runInEdtAndWait {
                        rendered =
                            panel.findings.findingList.model.size == 1 &&
                            panel.explore.tree.model
                                .getChildCount(panel.explore.tree.model.root) > 0 &&
                            panel.analyze.text == "Analyze again"
                    }
                    if (rendered) break
                }
                Thread.sleep(20)
            }
            assertTrue("Source analysis did not terminate", done)
            assertTrue("Source analysis result was not rendered in both tabs", rendered)
            runInEdtAndWait {
                val current = kotlin.test.assertNotNull(coordinator.state().visibleResult?.payload)
                val graph = kotlin.test.assertNotNull(current.sourceGraph)
                assertEquals(1, graph.cycles.size)
                assertEquals(1, panel.findings.findingList.model.size)
                panel.setSize(900, 300)
                repeat(4) { layoutTree(panel) }
                assertViewport("Real Java cycle in bottom dock", panel.findings.findingList)
                panel.tabs.selectedIndex = 1
                assertTrue(
                    panel.explore.tree.model
                        .getChildCount(panel.explore.tree.model.root) > 0,
                )
                assertEquals("Analyze again", panel.analyze.text)
            }
        } finally {
            runInEdtAndWait { Disposer.dispose(panel) }
        }
    }

    fun testCycleAndNoCycleStatesShareFindingsAndExploreSnapshot() {
        val cyclic = sampleGraph(2)
        val acyclic = sampleGraph(1)
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(cyclic))
                assertEquals("Source analysis complete", panel.status.text)
                assertEquals(2, panel.findings.findingList.model.size)
                assertEquals(2, panel.tabs.tabCount)
                panel.tabs.selectedIndex = 1
                assertTrue(
                    panel.explore.tree.model
                        .getChildCount(panel.explore.tree.model.root) > 0,
                )

                panel.render(presentation(acyclic))
                assertEquals("No package cycles found in the analyzed source", panel.status.text)
                assertEquals(0, panel.findings.findingList.model.size)
                assertTrue(
                    panel.explore.tree.model
                        .getChildCount(panel.explore.tree.model.root) > 0,
                )
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testSearchUsesWholeResultThenClearResetsAndPaginationIsBounded() {
        val graph = sampleGraph(101)
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(graph))
                assertEquals(50, panel.findings.findingList.model.size)
                val pager = descendants(panel.findings).filterIsInstance<PageControls>().first()
                assertTrue(pager.next.isEnabled)
                pager.next.doClick()
                assertEquals(50, panel.findings.findingList.model.size)
                pager.next.doClick()
                assertEquals(1, panel.findings.findingList.model.size)

                val search =
                    descendants(panel.findings).filterIsInstance<JBTextField>().first {
                        it.accessibleContext?.accessibleName == "Search all package cycle findings"
                    }
                search.text = "not a real package"
                assertEquals(0, panel.findings.findingList.model.size)
                assertTrue(
                    descendants(panel.findings).filterIsInstance<com.intellij.ui.components.JBTextArea>().any {
                        it.text == "No results match these filters"
                    },
                )
                descendants(panel.findings)
                    .filterIsInstance<JButton>()
                    .first {
                        it.text == "Clear filters"
                    }.doClick()
                assertEquals(50, panel.findings.findingList.model.size)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testUnavailablePartialFailureCancelledAndStaleNeverBecomeCleanSuccess() {
        val graph = sampleGraph(2)
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(graph))
                val previous = panel.findings.findingList.model.size
                panel.render(
                    presentation(graph).copy(
                        phase = AnalysisPhase.STALE,
                        resultRelation = ResultRelation.STALE,
                        sourceRevision = 5,
                    ),
                )
                assertEquals("Code changed since this analysis", panel.status.text)
                assertEquals(previous, panel.findings.findingList.model.size)

                panel.render(
                    presentation(graph).copy(
                        phase = AnalysisPhase.FAILED,
                        diagnostics = listOf("injected extraction failure"),
                        resultRelation = ResultRelation.PREVIOUS,
                    ),
                )
                assertEquals("Source analysis couldn't finish", panel.status.text)
                assertEquals(previous, panel.findings.findingList.model.size)

                panel.render(
                    presentation(graph).copy(
                        phase = AnalysisPhase.PARTIAL,
                        resultRelation = ResultRelation.CURRENT,
                    ),
                )
                assertEquals("Some source dependencies could not be analyzed", panel.status.text)
                val incompleteGraph = sampleGraph(1).copy(complete = false)
                panel.render(
                    presentation(incompleteGraph).copy(
                        phase = AnalysisPhase.PARTIAL,
                        resultRelation = ResultRelation.CURRENT,
                    ),
                )
                assertEquals(0, panel.findings.findingList.model.size)
                assertTrue(
                    descendants(panel.findings).filterIsInstance<JBTextArea>().any {
                        it.text == "No cycles observed in the available evidence; analysis is incomplete."
                    },
                )
                panel.render(
                    presentation(graph).copy(
                        phase = AnalysisPhase.CANCELLED,
                        resultRelation = ResultRelation.PREVIOUS,
                    ),
                )
                assertFalse(panel.review.isVisible)
                assertEquals("Analysis cancelled", panel.status.text)
                panel.render(
                    IdeAnalysisState(
                        phase = AnalysisPhase.UNAVAILABLE,
                        attemptCoverage = AnalysisCoverage(eligibleFiles = 0, reason = "NO_SOURCE"),
                    ),
                )
                assertTrue(panel.review.isVisible)
                assertTrue(panel.detailsContent.text.contains("Project Structure"))
                assertEquals("No supported production source found", panel.status.text)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testContextualDetailsAndHelpOpenTheCurrentRecoveryAtTheTop() {
        runInEdtAndWait {
            var opened: javax.swing.JPopupMenu? = null
            var anchor: JButton? = null
            val panel =
                ShamashSourcePanel(project) { menu, button ->
                    opened = menu
                    anchor = button
                }
            try {
                panel.render(IdeAnalysisState(phase = AnalysisPhase.UNAVAILABLE, attemptCoverage = AnalysisCoverage(reason = "NO_SOURCE")))
                panel.detailsContent.caretPosition = panel.detailsContent.document.length
                panel.review.doClick()
                assertSame(panel.review, anchor)
                assertSame(panel.detailsPopup, opened)
                assertEquals(0, panel.detailsContent.caretPosition)
                assertTrue(panel.detailsContent.text.contains("Project Structure"))
                panel.help.doClick()
                assertSame(panel.helpMenu, opened)
                panel.helpMenu.components
                    .filterIsInstance<JMenuItem>()
                    .first { it.text == "Analysis scope and diagnostics" }
                    .doClick()
                assertSame(panel.help, anchor)
                assertSame(panel.detailsPopup, opened)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testExploreSearchesAllRelationshipsAndCanReturnFromEvidence() {
        val graph = sampleGraph(1)
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(graph))
                panel.tabs.selectedIndex = 1
                val tree = panel.explore.tree
                val model = tree.model
                val module = model.getChild(model.root, 0)
                val pkg = model.getChild(module, 0)
                tree.selectionPath = TreePath(arrayOf(model.root, module, pkg))
                assertEquals(1, panel.explore.relationList.model.size)

                val search =
                    descendants(panel.explore).filterIsInstance<JBTextField>().first {
                        it.accessibleContext?.accessibleName == "Search all relationships for selected source"
                    }
                search.text = "not present"
                assertEquals(0, panel.explore.relationList.model.size)
                assertTrue(
                    descendants(panel.explore).filterIsInstance<JBTextArea>().any {
                        it.text == "No results match these filters"
                    },
                )
                search.text = "module:p1"
                assertEquals(1, panel.explore.relationList.model.size)
                assertNotNull(
                    panel.explore.relationList.actionMap
                        .get("backToTree"),
                )
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testLargeCycleMembershipIsPagedWithoutTruncatingUnderlyingGroup() {
        val base = sampleGraph(2)
        val members = (0 until 125).map { SourcePackageId("module", "package" + it) }
        val cycle = base.cycles.first().copy(members = members)
        val graph = base.copy(cycles = listOf(cycle))
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(graph))
                val text =
                    descendants(panel.findings).filterIsInstance<JBTextArea>().first {
                        it.text.startsWith("Packages 1–50 of 125")
                    }
                assertFalse(text.text.contains("package99"))
                val membersPager =
                    descendants(panel.findings)
                        .filterIsInstance<PageControls>()
                        .first { it.next.isEnabled }
                membersPager.next.doClick()
                assertTrue(text.text.startsWith("Packages 51–100 of 125"))
                assertTrue(text.text.contains("package99"))
                membersPager.next.doClick()
                assertTrue(text.text.startsWith("Packages 101–125 of 125"))
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testExplorePreservesSelectionAndPagesLargeRelationshipResults() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                val graph = sampleGraph(30, fanOutFromFirst = true)
                panel.render(presentation(graph))
                panel.tabs.selectedIndex = 1
                val tree = panel.explore.tree
                val module = tree.model.getChild(tree.model.root, 0)
                val pkg = tree.model.getChild(module, 0)
                tree.selectionPath = TreePath(arrayOf(tree.model.root, module, pkg))
                assertTrue(
                    panel.explore.summaryContent.text
                        .isNotEmpty(),
                )
                val pager = descendants(panel.explore).filterIsInstance<PageControls>().single()
                assertTrue(pager.isVisible)
                assertTrue(pager.next.isEnabled)
                assertEquals(50, panel.explore.relationList.model.size)
                pager.next.doClick()
                assertTrue(panel.explore.relationList.model.size in 1..50)

                val sort = descendants(panel.explore).filterIsInstance<JButton>().single { it.text == "Sort: name" }
                sort.doClick()
                assertEquals("Sort: most", sort.text)
                sort.doClick()
                assertEquals("Sort: name", sort.text)

                val search =
                    descendants(panel.explore).filterIsInstance<JBTextField>().single {
                        it.accessibleContext?.accessibleName == "Search all production source declarations"
                    }
                search.text = "not a real declaration"
                assertEquals(0, tree.model.getChildCount(tree.model.root))
                search.text = ""
                assertTrue(tree.model.getChildCount(tree.model.root) > 0)
                assertTrue(
                    panel.explore.summaryContent.text
                        .isNotEmpty(),
                )

                panel.render(presentation(sampleGraph(1)))
                assertFalse(pager.isVisible)
                panel.render(
                    IdeAnalysisState(
                        phase = AnalysisPhase.UNAVAILABLE,
                        attemptCoverage = AnalysisCoverage(0, reason = "NO_SOURCE"),
                    ),
                )
                assertEquals(0, tree.model.getChildCount(tree.model.root))
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testCompactDocksKeepFindingsAndEvidenceUsable() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(sampleGraph(2)))
                for ((width, height) in listOf(900 to 300, 360 to 700)) {
                    panel.setSize(width, height)
                    panel.tabs.selectedIndex = 0
                    repeat(4) { layoutTree(panel) }
                    panel.findings.dispatchEvent(
                        java.awt.event.ComponentEvent(panel.findings, java.awt.event.ComponentEvent.COMPONENT_RESIZED),
                    )
                    repeat(4) { layoutTree(panel) }
                    assertTrue(panel.findings.findingList.model.size > 0)
                    assertViewport("Findings", panel.findings.findingList)
                    val findingsEvidence = descendants(panel.findings).filterIsInstance<SourceEvidencePanel>().single()
                    assertTrue(findingsEvidence.list.model.size > 0)

                    panel.tabs.selectedIndex = 1
                    repeat(4) { layoutTree(panel) }
                    panel.explore.dispatchEvent(
                        java.awt.event.ComponentEvent(panel.explore, java.awt.event.ComponentEvent.COMPONENT_RESIZED),
                    )
                    repeat(4) { layoutTree(panel) }
                    assertViewport("Explore tree", panel.explore.tree)
                    val relationshipSearch =
                        descendants(panel.explore).filterIsInstance<JBTextField>().single {
                            it.accessibleContext?.accessibleName == "Search all relationships for selected source"
                        }
                    assertTrue("Explore relationship search must remain usable", relationshipSearch.width >= 100)
                    val tree = panel.explore.tree
                    val module = tree.model.getChild(tree.model.root, 0)
                    val pkg = tree.model.getChild(module, 0)
                    tree.selectionPath = TreePath(arrayOf(tree.model.root, module, pkg))
                    assertTrue(
                        panel.explore.summaryContent.text
                            .isNotEmpty(),
                    )
                    assertEquals(1, panel.explore.summaryPopup.componentCount)
                    panel.explore.detailTabs.selectedIndex = 0
                    repeat(4) { layoutTree(panel) }
                    assertViewport("Relationships", panel.explore.relationList)
                    panel.explore.relationList.selectedIndex = 0
                    val evidence = descendants(panel.explore).filterIsInstance<SourceEvidencePanel>().single()
                    assertTrue(evidence.list.model.size > 0)
                    panel.explore.detailTabs.selectedIndex = 1
                    repeat(4) { layoutTree(panel) }
                    assertViewport("Source evidence", evidence.list)
                }
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testFirstRunAndErrorStatesKeepHelpActionsAndResultSpace() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                val labels =
                    panel.helpMenu.components
                        .filterIsInstance<JMenuItem>()
                        .map { it.text }
                assertTrue(labels.contains("Architecture enforcement and CLI — GitHub"))
                assertTrue(labels.contains("Analysis scope and diagnostics"))
                assertTrue(labels.contains("About these checks"))
                assertTrue(panel.detailsPopup.components.any { it is com.intellij.ui.components.JBScrollPane })
                val states =
                    listOf(
                        IdeAnalysisState<IdeAnalysisCoordinator.SourcePresentation>(),
                        IdeAnalysisState<IdeAnalysisCoordinator.SourcePresentation>(
                            requestGeneration = 1,
                            phase = AnalysisPhase.WAITING_FOR_INDEX,
                        ),
                        IdeAnalysisState<IdeAnalysisCoordinator.SourcePresentation>(
                            requestGeneration = 1,
                            phase = AnalysisPhase.EXTRACTING,
                        ),
                        IdeAnalysisState<IdeAnalysisCoordinator.SourcePresentation>(
                            requestGeneration = 1,
                            phase = AnalysisPhase.BUILDING_GRAPH,
                        ),
                        presentation(sampleGraph(1)),
                        presentation(sampleGraph(2)).copy(
                            phase = AnalysisPhase.STALE,
                            resultRelation = ResultRelation.STALE,
                        ),
                        presentation(sampleGraph(2)).copy(
                            phase = AnalysisPhase.PARTIAL,
                            resultRelation = ResultRelation.CURRENT,
                            diagnostics = listOf("Long source analysis diagnostic ".repeat(20)),
                        ),
                        presentation(sampleGraph(2)).copy(
                            phase = AnalysisPhase.FAILED,
                            resultRelation = ResultRelation.PREVIOUS,
                            diagnostics = listOf("Long failure explanation ".repeat(20)),
                        ),
                        IdeAnalysisState<IdeAnalysisCoordinator.SourcePresentation>(
                            phase = AnalysisPhase.UNAVAILABLE,
                            attemptCoverage = AnalysisCoverage(0, reason = "NO_SOURCE"),
                        ),
                        presentation(sampleGraph(2)).copy(
                            phase = AnalysisPhase.CANCELLED,
                            resultRelation = ResultRelation.PREVIOUS,
                        ),
                    )
                for (state in states) {
                    panel.render(state)
                    panel.setSize(360, 700)
                    repeat(4) { layoutTree(panel) }
                    assertTrue(panel.status.text.isNotEmpty())
                    assertEquals(panel.status.text, panel.status.toolTipText)
                    assertTrue(panel.detailsContent.text.contains(panel.scope.text))
                    assertTrue(panel.scope.text.contains("Project rules not evaluated"))
                    assertViewport("State " + state.phase, panel.findings.findingList)
                    panel.render(state)
                    assertEquals(panel.status.text, panel.status.toolTipText)
                    assertEquals(panel.status.text, panel.status.accessibleContext.accessibleDescription)
                }
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testLargeFontsAndLongExplanationsStayScrollable() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(sampleGraph(101)))
                panel.status.font = panel.status.font.deriveFont(panel.status.font.size2D * 2f)
                panel.status.text = "A very long localized source analysis status ".repeat(20)
                panel.status.toolTipText = panel.status.text
                panel.detailsContent.text = "An extended analysis explanation ".repeat(100)
                panel.setSize(360, 700)
                repeat(4) { layoutTree(panel) }
                assertViewport("Large-font findings", panel.findings.findingList)
                assertEquals(panel.status.text, panel.status.toolTipText)
                val toolbar =
                    descendants(panel).filterIsInstance<com.intellij.ui.components.JBScrollPane>().single {
                        it.accessibleContext?.accessibleName == "Source analysis actions"
                    }
                toolbar.horizontalScrollBar.value = toolbar.horizontalScrollBar.maximum
                assertTrue("Help must remain reachable through the toolbar", toolbar.viewport.viewRect.intersects(panel.help.bounds))
                assertTrue(panel.detailsContent.lineWrap)
                val scroll =
                    panel.detailsPopup.components
                        .filterIsInstance<com.intellij.ui.components.JBScrollPane>()
                        .single()
                assertTrue(scroll.preferredSize.height > 0)
                assertTrue(panel.findings.findingList.model.size > 0)
                val filterPopup = panel.findings.filterPopup
                assertEquals(1, filterPopup.componentCount)
                assertEquals(2, descendants(filterPopup).filterIsInstance<JComboBox<*>>().size)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testEvidenceCountCollapsesWhenTheSourceListNeedsSpace() {
        runInEdtAndWait {
            val evidence = SourceEvidencePanel(project)
            try {
                evidence.showEvidence(emptyList(), 0)
                val count =
                    (evidence.layout as java.awt.BorderLayout)
                        .getLayoutComponent(java.awt.BorderLayout.NORTH) as javax.swing.JScrollPane

                evidence.setSize(360, 70)
                repeat(3) { layoutTree(evidence) }
                assertFalse(count.isVisible)
                assertEquals("No retained source references", evidence.list.accessibleContext.accessibleDescription)
                assertEquals("No retained source references", evidence.list.toolTipText)
                assertViewport("Compact source evidence", evidence.list)

                evidence.setSize(360, 260)
                repeat(3) { layoutTree(evidence) }
                assertTrue(count.isVisible)
                assertViewport("Expanded source evidence", evidence.list)
            } finally {
                evidence.dispose()
            }
        }
    }

    fun testDetailScrollerRemainsUsableWithSmallViewports() {
        runInEdtAndWait {
            val details =
                io.shamash.intellij.plugin.ui.source
                    .ScrollableSourceDetailsPanel()
            val rect = java.awt.Rectangle(0, 0, 100, 100)
            assertTrue(details.getScrollableTracksViewportWidth())
            assertFalse(details.getScrollableTracksViewportHeight())
            assertTrue(details.getScrollableUnitIncrement(rect, 1, 1) > 0)
            assertTrue(details.getScrollableBlockIncrement(rect, 1, 1) > 0)
            assertTrue(details.getScrollableBlockIncrement(java.awt.Rectangle(0, 0, 1, 1), 1, 1) > 0)
            assertTrue(
                details.getScrollableBlockIncrement(java.awt.Rectangle(0, 0, 100, 250), 1, 1) >
                    details.getScrollableUnitIncrement(rect, 1, 1),
            )
            val pager = PageControls()
            pager.update(123)
            assertTrue(pager.previous.parent?.parent === pager)
            assertTrue(pager.next.parent?.parent === pager)
        }
    }

    fun testNarrowWindowUsesStackedNativeLayout() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                val findingsSplit =
                    panel.findings.components
                        .filterIsInstance<JBSplitter>()
                        .single()
                val exploreSplit =
                    panel.explore.components
                        .filterIsInstance<JBSplitter>()
                        .single()
                val views =
                    listOf(
                        Triple(panel.findings, findingsSplit, 0.48f to 0.42f),
                        Triple(panel.explore, exploreSplit, 0.45f to 0.38f),
                    )
                for ((view, split, proportions) in views) {
                    assertNotNull(split.firstComponent)
                    assertNotNull(split.secondComponent)
                    view.setSize(350, 700)
                    view.dispatchEvent(
                        java.awt.event.ComponentEvent(view, java.awt.event.ComponentEvent.COMPONENT_RESIZED),
                    )
                    assertTrue(split.orientation)
                    assertEquals(proportions.first, split.proportion)
                    view.setSize(900, 320)
                    view.dispatchEvent(
                        java.awt.event.ComponentEvent(view, java.awt.event.ComponentEvent.COMPONENT_RESIZED),
                    )
                    assertFalse(split.orientation)
                    assertEquals(proportions.second, split.proportion)
                    split.proportion = 0.6f
                    view.setSize(920, 360)
                    view.dispatchEvent(
                        java.awt.event.ComponentEvent(view, java.awt.event.ComponentEvent.COMPONENT_RESIZED),
                    )
                    assertEquals(0.6f, split.proportion)
                    val backLabel = if (view === panel.findings) "Back to findings" else "Back to source tree"
                    val back = descendants(view).filterIsInstance<JButton>().single { it.text == backLabel }
                    back.doClick()
                    assertEquals(0.6f, split.proportion)
                    view.setSize(350, 700)
                    view.dispatchEvent(
                        java.awt.event.ComponentEvent(view, java.awt.event.ComponentEvent.COMPONENT_RESIZED),
                    )
                    split.proportion = 0.4f
                    back.doClick()
                    assertEquals(0.65f, split.proportion)
                }
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testEvidencePanelNeverOpensMissingOrStaleLocations() {
        lateinit var panel: SourceEvidencePanel
        runInEdtAndWait {
            panel = SourceEvidencePanel(project)
            assertEquals("Source evidence", panel.accessibleContext.accessibleName)
            val id =
                SourceEntityId(
                    "missing-module",
                    "file:///missing",
                    "file:///missing.kt",
                    SourceEntityKind.CLASS,
                    "Missing",
                )
            val witness =
                SourceEvidence(
                    SourceReference(id.fileUrl, 10, 2, 1),
                    id,
                    "Missing evidence",
                )
            panel.showEvidence(listOf(witness), 35L)
            val count =
                descendants(panel).filterIsInstance<JBTextArea>().first {
                    it.text.startsWith("Showing ")
                }
            assertEquals("Showing 1 of 35 reference occurrences (up to 20 locations)", count.text)
            val open = descendants(panel).filterIsInstance<JButton>().single { it.text == "Open source" }
            assertFalse(open.isEnabled)
            panel.list.selectedIndex = 0
            assertTrue(open.isEnabled)
            open.doClick()
            assertFalse(open.isEnabled)
            assertTrue(descendants(panel).filterIsInstance<JBTextArea>().any { it.text.contains("Checking source reference") })
        }
        repeat(500) {
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
            if (descendants(panel).filterIsInstance<JBTextArea>().any { it.text.contains("Analyze again") }) {
                runInEdtAndWait {
                    val open = descendants(panel).filterIsInstance<JButton>().single { it.text == "Open source" }
                    assertTrue(open.isEnabled)
                    panel.showEvidence(emptyList(), 0L)
                    assertFalse(open.isEnabled)
                    assertEquals(0, panel.list.model.size)
                    panel.dispose()
                }
                return
            }
            Thread.sleep(20)
        }
        fail("Background navigation did not reject the missing source reference")
    }

    fun testEvidenceNavigationRejectsOldCallbacksAndNonActivationClicks() {
        runInEdtAndWait {
            var requests = 0
            var expired: (() -> Boolean)? = null
            var completed: ((Boolean) -> Unit)? = null
            val panel =
                SourceEvidencePanel(
                    project,
                    io.shamash.intellij.plugin.ui.source.SourceEvidenceNavigator { _, isExpired, onCompleted ->
                        requests++
                        expired = isExpired
                        completed = onCompleted
                    },
                )
            try {
                val id = SourceEntityId("module", "file:///src", "file:///src/A.kt", SourceEntityKind.CLASS, "A")
                val witness = SourceEvidence(SourceReference(id.fileUrl, 0, 1, 1), id, "<A>")
                val open = descendants(panel).filterIsInstance<JButton>().single { it.text == "Open source" }
                panel.showEvidence(listOf(witness), 1L)
                val emptyLabel =
                    panel.list.cellRenderer.getListCellRendererComponent(
                        panel.list,
                        null,
                        0,
                        false,
                        false,
                    ) as javax.swing.JLabel
                assertEquals("<html></html>", emptyLabel.text)
                val label = panel.list.cellRenderer.getListCellRendererComponent(panel.list, witness, 0, false, false) as javax.swing.JLabel
                assertTrue(label.text.contains("&lt;A&gt;"))
                panel.list.selectedIndex = 0

                fun click(
                    count: Int,
                    button: Int,
                ) {
                    val event =
                        java.awt.event.MouseEvent(
                            panel.list,
                            java.awt.event.MouseEvent.MOUSE_CLICKED,
                            0L,
                            0,
                            1,
                            1,
                            count,
                            false,
                            button,
                        )
                    panel.list.mouseListeners.forEach { it.mouseClicked(event) }
                }
                click(1, java.awt.event.MouseEvent.BUTTON1)
                click(2, java.awt.event.MouseEvent.BUTTON3)
                assertEquals(0, requests)
                click(2, java.awt.event.MouseEvent.BUTTON1)
                assertEquals(1, requests)
                assertFalse(requireNotNull(expired).invoke())
                assertFalse(open.isEnabled)
                requireNotNull(completed).invoke(true)
                assertTrue(open.isEnabled)

                open.doClick()
                val oldExpired = requireNotNull(expired)
                val oldCompleted = requireNotNull(completed)
                panel.showEvidence(emptyList(), 0L)
                assertTrue(oldExpired())
                oldCompleted(false)
                assertFalse(open.isEnabled)
                assertTrue(descendants(panel).filterIsInstance<JBTextArea>().none { it.text.contains("Analyze again") })

                panel.showEvidence(listOf(witness), 1L)
                panel.list.selectedIndex = 0
                open.doClick()
                val lastExpired = requireNotNull(expired)
                val lastCompleted = requireNotNull(completed)
                panel.dispose()
                assertTrue(lastExpired())
                lastCompleted(true)
                assertFalse(open.isEnabled)
            } finally {
                panel.dispose()
            }
        }
    }

    fun testPageControlsPreventOverflowAndDisableAtBoundaries() {
        runInEdtAndWait {
            val controls = PageControls()
            assertEquals("Result pages", controls.accessibleContext.accessibleName)
            controls.update(0)
            assertFalse(controls.previous.isEnabled)
            assertFalse(controls.next.isEnabled)
            assertEquals(0, controls.page)

            controls.selectPage(105, 111)
            assertEquals(2, controls.page)
            assertTrue(controls.previous.isEnabled)
            assertFalse(controls.next.isEnabled)
            controls.change(-1, 111)
            assertEquals(1, controls.page)
            assertTrue(controls.next.isEnabled)
            controls.change(-99, 111)
            assertEquals(0, controls.page)
            assertFalse(controls.previous.isEnabled)
            controls.reset()
            assertEquals(0, controls.page)
        }
    }

    fun testExploreUsedByIsDirectionalAndSelectsObservedEvidenceOnly() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(sampleGraph(1)))
                panel.tabs.selectedIndex = 1
                val sourceTree = panel.explore.tree
                val tree = sourceTree.model
                val module = tree.getChild(tree.root, 0)
                val packageB = tree.getChild(module, 1)
                sourceTree.selectionPath = TreePath(arrayOf(tree.root, module, packageB))
                assertEquals(0, panel.explore.relationList.model.size)
                val direction =
                    descendants(panel.explore)
                        .filterIsInstance<JComboBox<*>>()
                        .single { it.accessibleContext?.accessibleName == "Dependency direction" }
                direction.selectedIndex = 1
                assertEquals(1, panel.explore.relationList.model.size)
                panel.explore.relationList.selectedIndex = 0
                val evidence = descendants(panel.explore).filterIsInstance<SourceEvidencePanel>().single()
                assertEquals(1, evidence.list.model.size)
                direction.selectedIndex = 2
                assertEquals(0, panel.explore.relationList.model.size)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testExploreExternalSamplesRemainSeparateFromInternalRelationships() {
        val base = sampleGraph(1)
        val node = base.entities.first().id
        val external =
            SourceExternalReference(
                node,
                "external.Service",
                SourceDependencyKind.TYPE,
                SourceReference(node.fileUrl, 10, 2, 1),
            )
        val graph = base.copy(externalEvidence = listOf(external))
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(graph))
                panel.tabs.selectedIndex = 1
                val tree = panel.explore.tree
                val model = tree.model
                val module = model.getChild(model.root, 0)
                val pkg = model.getChild(module, 0)
                tree.selectionPath = TreePath(arrayOf(model.root, module, pkg))
                assertEquals(1, panel.explore.relationList.model.size)
                val direction =
                    descendants(panel.explore)
                        .filterIsInstance<JComboBox<*>>()
                        .single { it.accessibleContext?.accessibleName == "Dependency direction" }
                direction.selectedIndex = 2
                val sample =
                    panel.explore.relationList.model
                        .getElementAt(0)
                assertTrue(sample.sampled)
                assertEquals("external.Service (external sample)", sample.label)
                panel.explore.relationList.selectedIndex = 0
                val evidence = descendants(panel.explore).filterIsInstance<SourceEvidencePanel>().single()
                assertEquals(1, evidence.list.model.size)
                direction.selectedIndex = 1
                assertEquals(0, panel.explore.relationList.model.size)
                assertEquals(0, evidence.list.model.size)
                direction.selectedIndex = 0
                assertEquals(1, panel.explore.relationList.model.size)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testPackageFilterAndGraphReplacementNeverRetainInvalidEvidence() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(sampleGraph(3)))
                val filters = descendants(panel.findings.filterPopup).filterIsInstance<JComboBox<*>>()
                val modules = filters.single { it.accessibleContext?.accessibleName == "Filter cycle findings by IDE module" }
                val packages = filters.single { it.accessibleContext?.accessibleName == "Filter cycle findings by package" }
                modules.selectedIndex = 1
                packages.selectedIndex = 1
                assertEquals(1, panel.findings.findingList.model.size)
                val selected =
                    panel.findings.findingList.model
                        .getElementAt(0)
                panel.render(presentation(sampleGraph(3)))
                assertEquals(1, panel.findings.findingList.model.size)
                assertEquals(
                    selected.id,
                    panel.findings.findingList.model
                        .getElementAt(0)
                        .id,
                )
                panel.render(presentation(sampleGraph(1)))
                assertEquals(0, panel.findings.findingList.model.size)
                assertEquals(0, panel.findings.edgeList.model.size)
                val evidence = descendants(panel.findings).filterIsInstance<SourceEvidencePanel>().single()
                assertEquals(0, evidence.list.model.size)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testIncompleteEmptyGraphUsesHonestFindingsAndExploreEmptyStates() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                val graph = sampleGraph(1).copy(complete = false)
                panel.findings.setGraph(SourceUiModel(graph))
                val findingsText = descendants(panel.findings).filterIsInstance<JBTextArea>().map { it.text }
                assertTrue(findingsText.any { it.contains("analysis is incomplete") })
                assertEquals(0, panel.findings.findingList.model.size)
                val empty = sampleGraph(0)
                panel.explore.setGraph(SourceUiModel(empty))
                assertTrue(
                    descendants(panel.explore).filterIsInstance<JBTextArea>().any {
                        it.text == "No supported declarations in this result"
                    },
                )
                panel.findings.setGraph(null)
                panel.explore.setGraph(null)
                assertEquals(0, panel.findings.edgeList.model.size)
                assertEquals(0, panel.explore.relationList.model.size)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testExploreLosingSelectedDeclarationClearsRelationshipEvidence() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.explore.setGraph(SourceUiModel(sampleGraph(2)))
                val tree = panel.explore.tree
                val model = tree.model
                val module = model.getChild(model.root, 0)
                val pkg = model.getChild(module, 0)
                val declaration = model.getChild(pkg, 0)
                tree.selectionPath = TreePath(arrayOf(model.root, module, pkg, declaration))
                assertTrue(panel.explore.relationList.model.size > 0)
                panel.explore.relationList.selectedIndex = 0
                val evidence = descendants(panel.explore).filterIsInstance<SourceEvidencePanel>().single()
                assertTrue(evidence.list.model.size > 0)
                panel.explore.setGraph(SourceUiModel(sampleGraph(0)))
                assertNull(tree.selectionPath)
                assertEquals(0, panel.explore.relationList.model.size)
                assertEquals(0, evidence.list.model.size)
                val summary =
                    descendants(panel.explore).filterIsInstance<JButton>().single { it.text == "About selection" }
                assertFalse(summary.isEnabled)
                panel.explore.relationList.actionMap
                    .get("backToTree")
                    .actionPerformed(null)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testExploreModuleSummaryBoundsCycleSamplesWithoutLosingFindings() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                val graph = sampleGraph(5)
                val large =
                    graph.cycles.first().copy(
                        members = graph.entities.take(6).map { SourcePackageId(it.id.moduleId, it.packageName) },
                    )
                val expanded = graph.copy(cycles = listOf(large) + graph.cycles.drop(1))
                panel.render(presentation(expanded))
                panel.tabs.selectedIndex = 1
                val tree = panel.explore.tree
                val root = tree.model.root
                val module = tree.model.getChild(root, 0)
                tree.selectionPath = TreePath(arrayOf(root, module))
                val summary = panel.explore.summaryContent.text
                assertTrue(summary.contains("Showing 3 of 5"))
                assertTrue(summary.contains("+1"))
                assertEquals(5, panel.findings.findingList.model.size)
                panel.explore.setGraph(null)
                assertEquals(0, panel.explore.relationList.model.size)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testReplacingModuleAndPackageFiltersRestoresAllResultsAndClearsOldSelection() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.render(presentation(sampleGraph(3)))
                val filters = descendants(panel.findings.filterPopup).filterIsInstance<JComboBox<*>>()
                val modules = filters.single { it.accessibleContext?.accessibleName == "Filter cycle findings by IDE module" }
                val packages = filters.single { it.accessibleContext?.accessibleName == "Filter cycle findings by package" }
                modules.selectedIndex = 1
                packages.selectedIndex = 1
                assertEquals(1, panel.findings.findingList.model.size)
                panel.render(presentation(sampleGraph(3, moduleId = "replacement")))
                assertEquals(0, modules.selectedIndex)
                assertEquals(0, packages.selectedIndex)
                assertEquals(3, panel.findings.findingList.model.size)
                assertTrue(
                    panel.findings.findingList.selectedValue.cycle.members
                        .all { it.moduleId == "replacement" },
                )
                val list = panel.findings.findingList
                list.valueIsAdjusting = true
                list.selectedIndex = 1
                list.valueIsAdjusting = false
                val edges = panel.findings.edgeList
                edges.valueIsAdjusting = true
                edges.clearSelection()
                edges.valueIsAdjusting = false
                val evidence = descendants(panel.findings).filterIsInstance<SourceEvidencePanel>().single()
                assertEquals(0, evidence.list.model.size)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testAbsentPayloadAndDisposedPanelCannotShowOldGraphAsCurrent() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            val original = presentation(sampleGraph(2))
            try {
                panel.render(original)
                assertEquals(2, panel.findings.findingList.model.size)
                val withoutPayload =
                    original.copy(
                        visibleResult = requireNotNull(original.visibleResult).copy(payload = null),
                        resultRelation = null,
                    )
                panel.render(withoutPayload)
                assertEquals(0, panel.findings.findingList.model.size)
                assertEquals(0, panel.explore.relationList.model.size)
                assertTrue(panel.detailsContent.text.contains("Previous analysis evidence"))
            } finally {
                Disposer.dispose(panel)
            }
            val retained = panel.status.text
            panel.render(original.copy(phase = AnalysisPhase.FAILED))
            assertEquals(retained, panel.status.text)
        }
    }

    private fun presentation(
        graph: io.shamash.psi.core.source.SourceGraphSnapshot,
    ): IdeAnalysisState<IdeAnalysisCoordinator.SourcePresentation> {
        val result =
            AnalysisSnapshot(
                AnalysisRequest(1, 0, 0),
                Completeness.COMPLETE,
                AnalysisCoverage(graph.coverage.eligibleFiles, graph.coverage.analyzedFiles),
                IdeAnalysisCoordinator.SourcePresentation(sourceGraph = graph, uiModel = SourceUiModel(graph)),
                emptyList(),
            )
        return IdeAnalysisState(
            requestGeneration = 1,
            phase = AnalysisPhase.COMPLETED,
            visibleResult = result,
            resultRelation = ResultRelation.CURRENT,
        )
    }

    private fun sampleGraph(
        cyclePairs: Int,
        fanOutFromFirst: Boolean = false,
        moduleId: String = "module",
    ): io.shamash.psi.core.source.SourceGraphSnapshot {
        val nodes =
            (0 until cyclePairs * 2).map { index ->
                val id =
                    SourceEntityId(
                        moduleId,
                        "file:///src",
                        "file:///src/T" + index + ".kt",
                        SourceEntityKind.CLASS,
                        "T" + index,
                    )
                SourceEntity(id, "p" + index, "T" + index, 0)
            }
        val edges =
            (0 until cyclePairs).flatMap { i ->
                val a = nodes[i * 2].id
                val b = nodes[i * 2 + 1].id
                if (cyclePairs == 1) {
                    listOf(a to b)
                } else {
                    listOf(a to b, b to a)
                }
            } +
                if (fanOutFromFirst) {
                    nodes.drop(2).map { nodes.first().id to it.id }
                } else {
                    emptyList()
                }
        val relationships =
            edges.map { (from, to) ->
                SourceRelationship(
                    from,
                    to,
                    setOf(SourceDependencyKind.CALL),
                    1,
                    listOf(SourceReference(from.fileUrl, 10, 2, 1)),
                )
            }
        val references =
            edges.map { (from, to) ->
                SourceDependency(
                    from,
                    SourceTarget.Internal(to),
                    SourceDependencyKind.CALL,
                    SourceReference(from.fileUrl, 10, 2, 1),
                )
            }
        val snapshot =
            ProjectSourceSnapshot(
                SourceAnalysisProfile(),
                nodes,
                references,
                relationships,
                emptyList(),
                SourceCoverage(nodes.size, nodes.size, 0, edges.size.toLong(), 0, 0, false),
                true,
            )
        return SourceGraphAnalyzer().analyze(snapshot)
    }

    private fun layoutTree(parent: Container) {
        parent.doLayout()
        parent.components.filterIsInstance<Container>().forEach(::layoutTree)
    }

    private fun assertViewport(
        label: String,
        component: Component,
    ) {
        val viewport = component.parent as? JViewport ?: throw AssertionError(label + " must have a scrollable viewport")
        val ancestry =
            generateSequence<Component>(viewport) { it.parent }
                .take(7)
                .joinToString(" <- ") { it.javaClass.simpleName + it.bounds }
        assertTrue(label + " must show a readable row; height=" + viewport.height + "; " + ancestry, viewport.height >= 24)
    }

    private fun descendants(container: Container): List<Component> =
        container.components.flatMap { child ->
            listOf(child) + if (child is Container) descendants(child) else emptyList()
        }
}
