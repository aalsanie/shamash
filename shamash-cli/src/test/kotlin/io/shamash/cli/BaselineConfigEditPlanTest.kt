/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BaselineConfigEditPlanTest {
    @Test
    fun `config update is atomic and preserves unrelated temp files`() {
        val dir = Files.createTempDirectory("shamash-config-plan")
        try {
            val path = dir.resolve("asm.yml")
            Files.writeString(path, "version: 1\nbaseline:\n  mode: GENERATE\n  path: baseline.json\n")
            val sentinel = dir.resolve("asm.yml.tmp")
            Files.writeString(sentinel, "unrelated")
            BaselineConfigEditPlan.prepare(path, BaselineMode.GENERATE).apply()
            assertEquals("version: 1\nbaseline:\n  mode: VERIFY\n  path: baseline.json\n", Files.readString(path))
            assertEquals("unrelated", Files.readString(sentinel))
            Files.list(dir).use { files -> assertEquals(2, files.count()) }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `restoration replaces a generated baseline and can remove a new one`() {
        val dir = Files.createTempDirectory("shamash-baseline-restore")
        try {
            val path = dir.resolve("baseline.json")
            val previous = "previous".toByteArray()
            Files.writeString(path, "generated")
            Files.writeString(dir.resolve("baseline.json.tmp"), "unrelated")
            restoreBaseline(path, previous)
            assertEquals("previous", Files.readString(path))
            assertEquals("unrelated", Files.readString(dir.resolve("baseline.json.tmp")))

            restoreBaseline(path, null)
            assertEquals(false, Files.exists(path))
            assertEquals("unrelated", Files.readString(dir.resolve("baseline.json.tmp")))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `invalid input does not replace existing config`() {
        val dir = Files.createTempDirectory("shamash-config-plan-invalid")
        try {
            val path = dir.resolve("asm.yml")
            Files.writeString(path, "version: 1\n\"baseline\": { mode: GENERATE, path: baseline.json }\n")
            val previous = Files.readAllBytes(path)
            val error =
                assertFailsWith<IllegalArgumentException> {
                    BaselineConfigEditPlan.prepare(path, BaselineMode.GENERATE)
                }
            assertEquals(true, error.message.orEmpty().contains("top-level baseline block not found"))
            assertEquals(previous.toList(), Files.readAllBytes(path).toList())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun concurrentPolicyEditIsPreserved() {
        val path = Files.createTempFile("asm-edit", ".yml")
        try {
            Files.writeString(path, "baseline: { mode: NONE, path: baseline.json }")
            val plan = BaselineConfigEditPlan.prepare(path, BaselineMode.NONE)
            Files.writeString(path, "edited by the user")
            assertFailsWith<IllegalStateException> { plan.apply() }
            assertEquals("edited by the user", Files.readString(path))
        } finally {
            Files.delete(path)
        }
    }

    @Test
    fun verifyModeDoesNotReadOrRewriteTheConfig() {
        val dir = Files.createTempDirectory("shamash-baseline-verify")
        try {
            val missing = dir.resolve("missing.yml")
            BaselineConfigEditPlan.prepare(missing, BaselineMode.VERIFY).apply()
            assertEquals(false, Files.exists(missing))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun commentsAndMissingFinalNewlineSurviveModeUpdate() {
        val dir = Files.createTempDirectory("shamash-baseline-comment")
        try {
            val path = dir.resolve("asm.yml")
            val original = "version: 1\nbaseline:\n  # accepted debt\n  mode: NONE # preserve\n  path: baseline.json"
            Files.writeString(path, original)
            BaselineConfigEditPlan.prepare(path, BaselineMode.NONE).apply()
            assertEquals(original.replace("mode: NONE", "mode: VERIFY"), Files.readString(path))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun modeInAnotherTopLevelBlockIsNotModified() {
        val dir = Files.createTempDirectory("shamash-baseline-mode")
        try {
            val path = dir.resolve("asm.yml")
            val original = "baseline:\n  path: baseline.json\nother:\n  mode: GENERATE\n"
            Files.writeString(path, original)
            val error =
                assertFailsWith<IllegalArgumentException> {
                    BaselineConfigEditPlan.prepare(path, BaselineMode.GENERATE)
                }
            assertEquals(true, error.message.orEmpty().contains("baseline.mode not found"))
            assertEquals(original, Files.readString(path))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun oneLineBaselineModeIsSwitchedInPlace() {
        val dir = Files.createTempDirectory("shamash-baseline-inline")
        try {
            val path = dir.resolve("asm.yml")
            val cases =
                mapOf(
                    "baseline: { mode: NONE, path: \"baseline.json\" }\n" to
                        "baseline: { mode: VERIFY, path: \"baseline.json\" }\n",
                    "version: 1\nbaseline: {path: baseline.json, mode: GENERATE} # accepted debt\nexport: { enabled: false }\n" to
                        "version: 1\nbaseline: {path: baseline.json, mode: VERIFY} # accepted debt\nexport: { enabled: false }\n",
                    "baseline: { \"mode\": \"NONE\", \"path\": \"baseline.json\" }\r\nversion: 1\r\n" to
                        "baseline: { \"mode\": VERIFY, \"path\": \"baseline.json\" }\r\nversion: 1\r\n",
                    "baseline : { 'mode': 'GENERATE', path: baseline.json }" to
                        "baseline : { 'mode': VERIFY, path: baseline.json }",
                )
            for ((original, expected) in cases) {
                Files.writeString(path, original)
                BaselineConfigEditPlan.prepare(path, BaselineMode.GENERATE).apply()
                assertEquals(expected, Files.readString(path))
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun oneLineBaselineWithoutExactlyOneModeIsNotModified() {
        val dir = Files.createTempDirectory("shamash-baseline-inline-refused")
        try {
            val path = dir.resolve("asm.yml")
            val refused =
                listOf(
                    "baseline: {\n  mode: GENERATE,\n  path: baseline.json\n}\n",
                    "baseline: { mode: NONE, path: \"debt, mode: old\" }\n",
                    "baseline: *shared\n",
                )
            for (original in refused) {
                Files.writeString(path, original)
                val error =
                    assertFailsWith<IllegalArgumentException> {
                        BaselineConfigEditPlan.prepare(path, BaselineMode.NONE)
                    }
                assertEquals(true, error.message.orEmpty().contains("baseline.mode not found on the baseline line"))
                assertEquals(original, Files.readString(path))
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun commentAfterBaselineKeyKeepsBlockStyleUpdate() {
        val dir = Files.createTempDirectory("shamash-baseline-key-comment")
        try {
            val path = dir.resolve("asm.yml")
            val original = "baseline: # accepted debt\n  mode: NONE\n  path: baseline.json\n"
            Files.writeString(path, original)
            BaselineConfigEditPlan.prepare(path, BaselineMode.NONE).apply()
            assertEquals(original.replace("mode: NONE", "mode: VERIFY"), Files.readString(path))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun blankLinesAndUnindentedCommentsDoNotTerminateBaselineBlock() {
        val dir = Files.createTempDirectory("shamash-baseline-blank")
        try {
            val path = dir.resolve("asm.yml")
            val original = "baseline:\n\n# retained comment\n  path: baseline.json\n  mode: NONE\n"
            Files.writeString(path, original)
            BaselineConfigEditPlan.prepare(path, BaselineMode.NONE).apply()
            assertEquals(original.replace("mode: NONE", "mode: VERIFY"), Files.readString(path))
            val malformed = "baseline:\n  mode: NONE\rtrailing\n"
            Files.writeString(path, malformed)
            assertFailsWith<IllegalStateException> {
                BaselineConfigEditPlan.prepare(path, BaselineMode.NONE)
            }
            assertEquals(malformed, Files.readString(path))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
