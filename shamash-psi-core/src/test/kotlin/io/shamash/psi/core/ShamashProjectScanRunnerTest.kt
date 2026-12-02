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
        val compiled = Files.createTempDirectory("shamash-binary-fixture")
        val bytes =
            try {
                val input = Files.writeString(compiled.resolve("BinaryAction.java"), "class BinaryAction {}")
                val compiler = requireNotNull(javax.tools.ToolProvider.getSystemJavaCompiler())
                assertEquals(0, compiler.run(null, null, null, "-d", compiled.toString(), input.toString()))
                Files.readAllBytes(compiled.resolve("BinaryAction.class"))
            } finally {
                compiled.toFile().deleteRecursively()
            }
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
}
