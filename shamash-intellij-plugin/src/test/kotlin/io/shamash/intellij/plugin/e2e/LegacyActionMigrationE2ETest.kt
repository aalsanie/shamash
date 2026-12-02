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

import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManager
import com.intellij.util.concurrency.AppExecutorUtil
import io.shamash.intellij.plugin.analysis.AnalysisCoverage
import io.shamash.intellij.plugin.analysis.AnalysisOutcome
import io.shamash.intellij.plugin.analysis.IdeAnalysisCoordinator
import io.shamash.intellij.plugin.asm.ui.actions.OpenAsmDashboardAction
import io.shamash.intellij.plugin.asm.ui.actions.RunAsmScanAction
import io.shamash.intellij.plugin.psi.ui.actions.OpenPsiDashboardAction
import io.shamash.intellij.plugin.psi.ui.actions.RunPsiScanAction
import io.shamash.intellij.plugin.settings.ShamashSourceMigrationState
import io.shamash.intellij.plugin.ui.source.AnalyzeProjectAction
import io.shamash.intellij.plugin.ui.source.LegacyActionBridge
import io.shamash.intellij.plugin.ui.source.ShamashSourcePanel
import io.shamash.intellij.plugin.ui.source.SourceAnalysisActions
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.JPanel
import kotlin.test.assertContentEquals

class LegacyActionMigrationE2ETest : ShamashPluginE2eTestBase() {
    fun testRetainedShortcutsAreSafeWithoutAnOpenProject() {
        val emptyContext = DataContext { null }
        val actions =
            listOf(
                OpenAsmDashboardAction(),
                OpenPsiDashboardAction(),
                RunAsmScanAction(),
                RunPsiScanAction(),
            )
        for (action in actions) {
            val event = AnActionEvent.createFromAnAction(action, null, ActionPlaces.UNKNOWN, emptyContext)
            action.actionPerformed(event)
        }
    }

    fun testSourceActionIsDisabledWithoutProjectAndWhileAnalysisIsActive() {
        val coordinator = IdeAnalysisCoordinator.getInstance(project)
        val action = AnalyzeProjectAction()
        val release = CountDownLatch(1)
        runInEdtAndWait {
            val empty = AnActionEvent.createFromAnAction(action, null, ActionPlaces.UNKNOWN, DataContext { null })
            action.update(empty)
            assertFalse(empty.presentation.isEnabled)
            action.actionPerformed(empty)
            val event =
                AnActionEvent.createFromAnAction(
                    action,
                    null,
                    ActionPlaces.UNKNOWN,
                    SimpleDataContext.getProjectContext(project),
                )
            action.update(event)
            assertTrue(event.presentation.isEnabled)
            try {
                kotlin.test.assertNotNull(
                    coordinator.analyze { _, _ ->
                        release.await(10, TimeUnit.SECONDS)
                        AnalysisOutcome.Complete(IdeAnalysisCoordinator.SourcePresentation(), AnalysisCoverage())
                    },
                )
                assertTrue(coordinator.state().active)
                val generation = coordinator.state().requestGeneration
                action.update(event)
                assertFalse(event.presentation.isEnabled)
                assertFalse(SourceAnalysisActions.analyze(project))
                action.actionPerformed(event)
                assertEquals(generation, coordinator.state().requestGeneration)
            } finally {
                coordinator.cancel()
                release.countDown()
            }
            action.update(event)
            assertTrue(event.presentation.isEnabled)
        }
    }

    fun testSourceAnalysisActionRejectsBackgroundInvocation() {
        val coordinator = IdeAnalysisCoordinator.getInstance(project)
        val before = coordinator.state().requestGeneration
        val result =
            AppExecutorUtil
                .getAppExecutorService()
                .submit<Boolean> { SourceAnalysisActions.analyze(project) }
                .get(10, TimeUnit.SECONDS)
        assertFalse(result)
        assertEquals(before, coordinator.state().requestGeneration)
    }

    fun testOldDashboardsOpenSourceWithoutStartingAnalysis() {
        val coordinator = IdeAnalysisCoordinator.getInstance(project)
        val before = coordinator.state().requestGeneration
        fire(OpenAsmDashboardAction())
        fire(OpenPsiDashboardAction())
        assertEquals(before, coordinator.state().requestGeneration)
    }

    fun testOldBuildScanShortcutRunsSourceAnalysisWithoutCompilingOrExporting() {
        val root = myFixture.tempDirFixture.findOrCreateDir("src/main/java")
        PsiTestUtil.addSourceRoot(myModule, root)
        val java = myFixture.addFileToProject("src/main/java/sample/Entry.java", "package sample; class Entry {}")
        val before = Files.readAllBytes(Path.of(java.virtualFile.path))
        val output = Path.of(project.basePath!!).resolve(".shamash")
        assertFalse(Files.exists(output))
        val coordinator = IdeAnalysisCoordinator.getInstance(project)
        try {
            fire(RunAsmScanAction())
            assertTrue(coordinator.state().requestGeneration > 0)
            assertContentEquals(before, Files.readAllBytes(Path.of(java.virtualFile.path)))
            assertFalse(Files.exists(output))
        } finally {
            coordinator.cancel()
        }
    }

    fun testLegacyBridgeActivatesWindowAndSelectsFindings() {
        runInEdtAndWait {
            val panel = ShamashSourcePanel(project)
            try {
                panel.tabs.selectedIndex = 1
                var activations = 0
                val content = ContentFactory.getInstance().createContent(panel, "", false)
                val window = stubToolWindow(arrayOf(content)) { activations++ }

                LegacyActionBridge.showFindings(window)

                assertEquals(1, activations)
                assertEquals(0, panel.tabs.selectedIndex)
            } finally {
                Disposer.dispose(panel)
            }
        }
    }

    fun testLegacyBridgeIgnoresUnavailableToolWindow() {
        runInEdtAndWait {
            LegacyActionBridge.showFindings(null)
        }
    }

    fun testLegacyBridgeHandlesEmptyAndUnrelatedToolWindowContent() {
        runInEdtAndWait {
            var activations = 0
            val emptyWindow = stubToolWindow(emptyArray()) { activations++ }
            val unrelated = ContentFactory.getInstance().createContent(JPanel(), "", false)
            val unrelatedWindow = stubToolWindow(arrayOf(unrelated)) { activations++ }

            LegacyActionBridge.showFindings(emptyWindow)
            LegacyActionBridge.showFindings(unrelatedWindow)

            assertEquals(2, activations)
        }
    }

    fun testMigrationPreservesExistingConfigBaselinesReportsAndSource() {
        val base = Path.of(project.basePath!!)
        val files =
            mapOf(
                base.resolve("shamash/configs/psi.yml") to "version: 1\nproject: {}\n",
                base.resolve(".shamash/baseline.json") to "{\"version\":1,\"fingerprints\":[]}\n",
                base.resolve(".shamash/reports/old-report.json") to "{\"legacy\":true}\n",
                base.resolve("src/main/java/sample/Source.java") to "package sample; class Source {}\n",
            )
        files.forEach { (path, contents) -> writeFile(path, contents) }
        val before = files.keys.associateWith(Files::readAllBytes)
        val coordinator = IdeAnalysisCoordinator.getInstance(project)
        val initial = coordinator.state().requestGeneration

        runInEdtAndWait {
            val migration = ShamashSourceMigrationState.getInstance(project)
            migration.loadState(ShamashSourceMigrationState.State(acknowledgedVersion = 0))
            val panel = ShamashSourcePanel(project)
            assertEquals(ShamashSourceMigrationState.CURRENT_VERSION, migration.getState().acknowledgedVersion)
            assertFalse(migration.acknowledge())
            try {
                assertEquals(2, panel.tabs.tabCount)
                assertEquals("Findings", panel.tabs.getTitleAt(0))
                assertEquals("Explore", panel.tabs.getTitleAt(1))
            } finally {
                Disposer.dispose(panel)
            }
        }
        assertEquals(initial, coordinator.state().requestGeneration)
        before.forEach { (path, bytes) -> assertContentEquals(bytes, Files.readAllBytes(path)) }
    }

    fun testExplicitToolWindowActionDoesNotStartSourceAnalysis() {
        val action =
            io.shamash.intellij.plugin.ui.actions
                .OpenShamashToolWindowAction()
        val coordinator = IdeAnalysisCoordinator.getInstance(project)
        val before = coordinator.state().requestGeneration
        runInEdtAndWait {
            val empty = AnActionEvent.createFromAnAction(action, null, ActionPlaces.UNKNOWN, DataContext { null })
            action.actionPerformed(empty)
            val event =
                AnActionEvent.createFromAnAction(
                    action,
                    null,
                    ActionPlaces.UNKNOWN,
                    SimpleDataContext.getProjectContext(project),
                )
            action.actionPerformed(event)
            assertEquals(before, coordinator.state().requestGeneration)
        }
    }

    fun testDisposedProjectIsRejectedByToolWindowAndSourceActions() {
        val backing = project
        val disposed =
            object : com.intellij.openapi.project.Project by backing {
                override fun isDisposed(): Boolean = true
            }
        val context =
            DataContext { key ->
                if (key == com.intellij.openapi.actionSystem.CommonDataKeys.PROJECT.name) disposed else null
            }
        runInEdtAndWait {
            val open =
                io.shamash.intellij.plugin.ui.actions
                    .OpenShamashToolWindowAction()
            open.actionPerformed(AnActionEvent.createFromAnAction(open, null, ActionPlaces.UNKNOWN, context))
            val analyze = AnalyzeProjectAction()
            val event = AnActionEvent.createFromAnAction(analyze, null, ActionPlaces.UNKNOWN, context)
            analyze.update(event)
            assertFalse(event.presentation.isEnabled)
            analyze.actionPerformed(event)
            assertFalse(SourceAnalysisActions.analyze(disposed))
        }
    }

    fun testPluginVersionMatchesRuntimePackageMetadata() {
        val info = io.shamash.intellij.plugin.ShamashPluginInfo
        assertEquals(info.javaClass.`package`.implementationVersion ?: "dev", info.version)
        assertTrue(info.version.isNotBlank())
    }

    private fun stubToolWindow(
        contents: Array<Content>,
        onActivate: () -> Unit,
    ): ToolWindow {
        val contentManager =
            Proxy.newProxyInstance(
                ContentManager::class.java.classLoader,
                arrayOf(ContentManager::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "getContents" -> contents
                    else -> error("Unexpected content-manager call: ${method.name}")
                }
            } as ContentManager
        return Proxy.newProxyInstance(
            ToolWindow::class.java.classLoader,
            arrayOf(ToolWindow::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "activate" -> {
                    onActivate()
                    null
                }

                "getContentManager" -> {
                    contentManager
                }

                else -> {
                    error("Unexpected tool-window call: ${method.name}")
                }
            }
        } as ToolWindow
    }
}
