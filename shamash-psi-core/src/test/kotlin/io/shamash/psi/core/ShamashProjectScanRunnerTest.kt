/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import io.shamash.artifacts.baseline.BaselineConfig
import io.shamash.artifacts.baseline.BaselineMode
import io.shamash.psi.core.scan.ShamashProjectScanRunner
import io.shamash.psi.core.scan.ShamashScanOptions
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShamashProjectScanRunnerTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testConstructorDefaultsPreserveInvalidConfigurationHandling() {
        val runners =
            listOf(
                ShamashProjectScanRunner(
                    engine =
                        io.shamash.psi.core.engine
                            .ShamashPsiEngine(),
                ),
                ShamashProjectScanRunner(
                    exportService =
                        io.shamash.export.service
                            .ShamashReportExportService(),
                ),
            )
        for (runner in runners) {
            val result =
                runner.scanProject(
                    project,
                    "version: [".reader(),
                    ShamashScanOptions.ide("test"),
                    EmptyProgressIndicator(),
                )
            assertFalse(result.isComplete)
            assertTrue(result.configErrors.isNotEmpty())
            assertTrue(result.findings.isEmpty())
            assertNull(result.exportedReport)
        }
    }

    fun testInvalidConfigurationDoesNotScanOrPublish() {
        val result =
            ShamashProjectScanRunner().scanProject(
                project,
                "version: [".reader(),
                ShamashScanOptions.ide("test"),
                EmptyProgressIndicator(),
            )
        assertFalse(result.isComplete)
        assertTrue(result.configErrors.isNotEmpty())
        assertTrue(result.findings.isEmpty())
        assertNull(result.exportedReport)
        assertNull(result.outputDir)
        assertFalse(result.baselineWritten)
    }

    fun testBaselineGenerationAndVerificationPublishConsistentReports() {
        myFixture.addFileToProject("src/main/java/example/BadAction.java", "package example; class BadAction {}")
        myFixture.addFileToProject("src/main/java/example/GoodService.java", "package example; class GoodService {}")
        val yaml =
            """
            version: 1
            project:
              validation:
                unknownRule: ERROR
              sourceGlobs:
                include: ["**/*.java"]
                exclude: []
            roles: {}
            rules:
              - type: naming
                name: bannedSuffixes
                roles: null
                enabled: true
                severity: WARNING
                params: { banned: ["Action"] }
            exceptions: []
            """.trimIndent()
        val runner = ShamashProjectScanRunner()
        val generated =
            runner.scanProject(
                project,
                yaml.reader(),
                ShamashScanOptions.ide("test", baseline = BaselineConfig(BaselineMode.GENERATE)),
                EmptyProgressIndicator(),
            )
        assertTrue(generated.isComplete, (generated.configErrors + generated.engineErrors).toString())
        assertTrue(generated.baselineWritten)
        assertEquals(1, generated.findings.size)
        assertEquals(
            1,
            kotlin.test
                .assertNotNull(generated.exportedReport)
                .findings.size,
        )
        assertTrue(Files.isDirectory(kotlin.test.assertNotNull(generated.outputDir)))
        val verified =
            runner.scanProject(
                project,
                yaml.reader(),
                ShamashScanOptions.ide("test", baseline = BaselineConfig(BaselineMode.USE)),
                EmptyProgressIndicator(),
            )
        assertTrue(verified.isComplete, (verified.configErrors + verified.engineErrors).toString())
        assertFalse(verified.baselineWritten)
        assertEquals(1, verified.findings.size)
        assertTrue(
            kotlin.test
                .assertNotNull(verified.exportedReport)
                .findings
                .isEmpty(),
        )
        assertEquals(generated.outputDir, verified.outputDir)
    }

    fun testBinaryAndTextFilesNeverProduceJavaFindings() {
        val source = myFixture.addFileToProject("src/main/java/example/BadAction.java", "package example; class BadAction {}")
        myFixture.addFileToProject("src/main/java/example/Notes.txt", "package example; class NotesAction {}")
        val directory = requireNotNull(source.virtualFile.parent)
        // Java 17 bytecode for: package example; class BinaryAction {}
        val bytes =
            java.util.Base64.getDecoder().decode(
                "yv66vgAAAD0ACgoAAgADBwAEDAAFAAYBABBqYXZhL2xhbmcvT2JqZWN0AQAGPGluaXQ+AQADKClW" +
                    "BwAIAQAUZXhhbXBsZS9CaW5hcnlBY3Rpb24BAARDb2RlACAABwACAAAAAAABAAAABQAGAAEACQAAABEAAQABAAAABSq3AAGxAAAAAAAA",
            )
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            val binary = directory.createChildData(this, "BinaryAction.class")
            binary.setBinaryContent(bytes)
            assertTrue(binary.fileType.isBinary)
        }
        val yaml =
            """
            version: 1
            project:
              validation:
                unknownRule: ERROR
              sourceGlobs:
                include: ["**/*"]
                exclude: []
            roles: {}
            rules:
              - type: naming
                name: bannedSuffixes
                roles: null
                enabled: true
                severity: WARNING
                params: { banned: ["Action"] }
            exceptions: []
            """.trimIndent()
        val result =
            ShamashProjectScanRunner().scanProject(
                project,
                yaml.reader(),
                ShamashScanOptions.ide("test", exportReports = false),
                EmptyProgressIndicator(),
            )
        assertTrue(result.isComplete, (result.configErrors + result.engineErrors).toString())
        assertEquals(listOf("example.BadAction"), result.findings.map { it.classFqn })
        assertNull(result.outputDir)
    }

    fun testReportOnlyScanHonorsSourceGlobsAndReturnsFindings() {
        myFixture.addFileToProject("src/main/java/example/BadAction.java", "package example; class BadAction {}")
        myFixture.addFileToProject("src/main/java/example/GoodService.java", "package example; class GoodService {}")
        myFixture.addFileToProject("src/main/java/example/ExcludedAction.java", "package example; class ExcludedAction {}")
        myFixture.addFileToProject("src/main/resources/Notes.txt", "class NotesAction {}")
        val yaml =
            """
            version: 1
            project:
              validation:
                unknownRule: ERROR
              sourceGlobs:
                include: ["**/*.java"]
                exclude: ["**/ExcludedAction.java"]
            roles: {}
            rules:
              - type: naming
                name: bannedSuffixes
                roles: null
                enabled: true
                severity: WARNING
                params: { banned: ["Action"] }
            exceptions: []
            """.trimIndent()
        val result =
            ShamashProjectScanRunner().scanProject(
                project,
                yaml.reader(),
                ShamashScanOptions.ide("test", exportReports = false),
                EmptyProgressIndicator(),
            )
        assertTrue(result.isComplete, (result.configErrors + result.engineErrors).toString())
        assertEquals(listOf("example.BadAction"), result.findings.map { it.classFqn })
        assertNull(result.exportedReport)
        assertNull(result.outputDir)
        assertFalse(result.baselineWritten)
    }

    fun testPartialEngineResultsAreRetainedAndNeverPublishedAsCompleteReports() {
        myFixture.addFileToProject("src/main/java/example/ScanA.java", "package example; class ScanA {}")
        myFixture.addFileToProject("src/main/java/example/ScanB.java", "package example; class ScanB {}")
        val yaml =
            """
            version: 1
            project:
              validation:
                unknownRule: ERROR
              sourceGlobs:
                include: ["**/Scan*.java"]
                exclude: []
            roles: {}
            rules: []
            exceptions: []
            """.trimIndent()
        val first =
            io.shamash.psi.core.engine
                .EngineError("a", "facts", "missing source")
        val second =
            io.shamash.psi.core.engine
                .EngineError("b", "rule", "failed", "java.lang.IllegalStateException", "fixture.rule")
        val finding =
            io.shamash.artifacts.contract.Finding(
                "fixture.rule",
                "observed",
                "ScanA.java",
                io.shamash.artifacts.contract.FindingSeverity.WARNING,
            )
        val runner =
            ShamashProjectScanRunner(
                analyzeFile = { file, _ ->
                    if (file.name == "ScanA.java") {
                        io.shamash.psi.core.engine
                            .EngineResult(listOf(finding), listOf(second, first, first))
                    } else {
                        io.shamash.psi.core.engine
                            .EngineResult(emptyList(), listOf(second))
                    }
                },
                exportService =
                    io.shamash.export.service
                        .ShamashReportExportService(),
            )
        val result =
            runner.scanProject(
                project,
                yaml.reader(),
                ShamashScanOptions.ide("test"),
                EmptyProgressIndicator(),
            )
        assertFalse(result.isComplete)
        assertEquals(listOf(first, second), result.engineErrors)
        assertEquals(listOf(finding), result.findings)
        assertNull(result.exportedReport)
        assertNull(result.outputDir)
        assertFalse(result.baselineWritten)
    }

    fun testProjectBaseFallbackUsesProjectFileThenContentRoot() {
        val backing = project
        val marker = myFixture.addFileToProject("fallback/marker.txt", "fixture").virtualFile
        val method =
            ShamashProjectScanRunner::class.java
                .getDeclaredMethod(
                    "resolveProjectBasePath",
                    com.intellij.openapi.project.Project::class.java,
                ).apply { isAccessible = true }

        fun candidate(markerFile: com.intellij.openapi.vfs.VirtualFile?): com.intellij.openapi.project.Project =
            object : com.intellij.openapi.project.Project by backing {
                override fun getBasePath(): String? = null

                override fun getProjectFile(): com.intellij.openapi.vfs.VirtualFile? = markerFile
            }
        val runner = ShamashProjectScanRunner()
        assertEquals(marker.parent.toNioPath(), method.invoke(runner, candidate(marker)))
        val root =
            com.intellij.openapi.roots.ProjectRootManager
                .getInstance(project)
                .contentRoots
                .first()
        assertEquals(root.toNioPath(), method.invoke(runner, candidate(null)))
    }
}
