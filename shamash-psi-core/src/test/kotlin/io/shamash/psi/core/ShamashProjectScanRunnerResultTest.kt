/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core

import io.shamash.psi.core.engine.EngineError
import io.shamash.psi.core.scan.ShamashProjectScanRunner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShamashProjectScanRunnerResultTest {
    @Test
    fun `engine errors make scan incomplete`() {
        val result =
            ShamashProjectScanRunner.ScanResult(
                findings = emptyList(),
                exportedReport = null,
                outputDir = null,
                baselineWritten = false,
                engineErrors =
                    listOf(
                        EngineError(
                            fileId = "src/main/java/com/example/Broken.java",
                            phase = "rule:crash",
                            message = "boom",
                            throwableClass = IllegalStateException::class.java.name,
                            ruleId = "arch.example",
                        ),
                    ),
            )

        assertFalse(result.isComplete)
    }

    @Test
    fun scanOptionsRejectInvalidMetadataAndRetainExplicitTimestamp() {
        val baseline = io.shamash.artifacts.baseline.BaselineConfig.OFF
        val options =
            io.shamash.psi.core.scan.ShamashScanOptions(
                exportReports = false,
                baseline = baseline,
                toolName = "Fixture",
                toolVersion = "1",
                generatedAtEpochMillis = 123L,
            )
        kotlin.test.assertEquals(123L, options.generatedAtEpochMillis)
        kotlin.test.assertEquals("Fixture", options.toolName)
        kotlin.test.assertEquals("1", options.toolVersion)
        assertFalse(options.exportReports)
        kotlin.test.assertFailsWith<IllegalArgumentException> { options.copy(toolName = " ") }
        kotlin.test.assertFailsWith<IllegalArgumentException> { options.copy(toolVersion = "") }
        for (timestamp in listOf(0L, -1L)) {
            kotlin.test.assertFailsWith<IllegalArgumentException> { options.copy(generatedAtEpochMillis = timestamp) }
        }
    }

    @Test
    fun warningsDoNotMakeAResultIncompleteButErrorsDo() {
        val warning =
            io.shamash.psi.core.config.ValidationError(
                "rules[0]",
                "unknown optional rule",
                io.shamash.psi.core.config.ValidationSeverity.WARNING,
            )
        val result =
            ShamashProjectScanRunner.ScanResult(
                findings = emptyList(),
                exportedReport = null,
                outputDir = null,
                baselineWritten = false,
                configErrors = listOf(warning),
            )
        assertTrue(result.isComplete)
        assertFalse(
            result
                .copy(
                    configErrors =
                        listOf(
                            warning.copy(
                                severity = io.shamash.psi.core.config.ValidationSeverity.ERROR,
                            ),
                        ),
                ).isComplete,
        )
    }

    @Test
    fun `scan without config or engine errors is complete`() {
        val result =
            ShamashProjectScanRunner.ScanResult(
                findings = emptyList(),
                exportedReport = null,
                outputDir = null,
                baselineWritten = false,
            )

        assertTrue(result.isComplete)
    }
}
