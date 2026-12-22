/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.asm.core.engine.EngineError
import io.shamash.asm.core.engine.EngineResult
import io.shamash.asm.core.engine.EngineRunSummary
import io.shamash.asm.core.scan.ScanOptions
import io.shamash.asm.core.scan.ScanResult
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CliGuidanceTest {
    @Test
    fun `commands preserve arguments without evaluating shell syntax`() {
        val args = listOf("scan", "--project", "a b's", "--config", "\$(touch bad)`x`&y")
        assertEquals("shamash scan --project 'a b''s' --config '\$(touch bad)`x`&y'", CliGuidance.command(args, windows = true))
        assertEquals("shamash scan --project 'a b'\"'\"'s' --config '\$(touch bad)`x`&y'", CliGuidance.command(args, windows = false))
        val command = CliGuidance.projectCommand("baseline create", Path.of("project"), Path.of("policy.yml"), "custom")
        assertEquals("shamash baseline create --project project --config policy.yml --registry custom", command)
        assertEquals("shamash init --project project", CliGuidance.projectCommand("init", Path.of("project")))
    }

    @Test
    fun `policy guidance uses the calling build tool`() {
        assertTrue(CliGuidance.policyHint(tool = "gradle").contains("shamashInit"))
        assertTrue(CliGuidance.policyHint("--config", "gradle").contains("shamash.configFile"))
        assertTrue(CliGuidance.policyHint(tool = "maven").contains("mvn shamash:init"))
        assertTrue(CliGuidance.policyHint("--config", "maven").contains("-Dshamash.configFile"))
        assertTrue(CliGuidance.policyHint(tool = null).contains("shamash init"))
        assertTrue(CliGuidance.policyHint("--path", null).contains("--path <path>"))
    }

    @Test
    fun `replacing a baseline is explained for the calling build tool`() {
        val project = Path.of("project")
        val start = "To accept the current findings in its place, run "
        assertEquals(
            start + "the shamashBaseline Gradle task with --replace.",
            CliGuidance.replaceBaseline(project, null, null, "gradle"),
        )
        assertEquals(
            start + "mvn compile shamash:baseline -Dshamash.replaceBaseline=true.",
            CliGuidance.replaceBaseline(project, Path.of("policy.yml"), "custom", "maven"),
        )
        assertEquals(
            start + "shamash baseline create --force --project project",
            CliGuidance.replaceBaseline(project, null, null, null),
        )
        assertEquals(
            start + "shamash baseline create --force --project project --config policy.yml --registry custom",
            CliGuidance.replaceBaseline(project, Path.of("policy.yml"), "custom", null),
        )
    }

    @Test
    fun `parser failures name the unexpected argument and keep other messages`() {
        assertEquals(
            "Unexpected argument: 'extra value'",
            CliGuidance.parserFailure("Too many arguments! Couldn't process argument extra value!\nUsage: shamash scan options_list"),
        )
        assertEquals("Unknown option --typo", CliGuidance.parserFailure("Unknown option --typo\nUsage: shamash scan options_list"))
    }

    @Test
    fun `no arguments gives a useful starting action`() {
        val result = CliTestProcess.run()
        assertEquals(0, result.exitCode)
        assertTrue(result.stdout.contains("shamash scan"))
        assertTrue(result.stdout.contains("report-only"))
        assertFalse(result.stdout.contains("baseline create"))
    }

    @Test
    fun `the chosen subcommand owns its arguments and cannot accidentally pass CI`(
        @TempDir root: Path,
    ) {
        val summary = root.resolve("summary.md")
        val environment = mapOf("GITHUB_ACTIONS" to "true", "GITHUB_STEP_SUMMARY" to summary.toString())
        val extra = CliTestProcess.runWithEnvironment(environment, "scan", "version")
        assertEquals(2, extra.exitCode, extra.stderr)
        assertTrue(extra.stderr.contains("Unexpected argument: 'version'"), extra.stderr)
        assertTrue(extra.stderr.contains("shamash scan --help"), extra.stderr)
        assertFalse(extra.stdout.contains("shamash-cli"))
        assertTrue(Files.readString(summary).contains("Check could not start"))

        assertEquals(0, CliTestProcess.runInDirectory(root, "init", "--path", "scan").exitCode)
        val namedConfig = CliTestProcess.runInDirectory(root, "validate", "--config", "scan")
        assertEquals(0, namedConfig.exitCode, namedConfig.stderr)
        assertTrue(namedConfig.stdout.contains(root.resolve("scan").toString()))
    }

    @Test
    fun `setup recommends review with the actual custom config`(
        @TempDir root: Path,
    ) {
        val result = CliTestProcess.run("init", "--project", root.toString(), "--path", "policies/team.yml")
        assertEquals(0, result.exitCode, result.stderr)
        assertTrue(result.stdout.contains(CliGuidance.projectCommand("validate", root, root.resolve("policies/team.yml"))))
        assertTrue(result.stdout.contains(CliGuidance.projectCommand("scan", root, root.resolve("policies/team.yml"))))
        assertFalse(result.stdout.contains("shamash baseline create"))
        val retry = CliTestProcess.run("scan", "--project", root.toString(), "--config", "policies/team.yml", "--fail-on", "WARNING")
        assertEquals(2, retry.exitCode, retry.stderr)
        assertTrue(
            retry.stderr.contains(
                CliGuidance.command(listOf("scan", "--project", root.toString(), "--config", "policies/team.yml", "--fail-on", "WARNING")),
            ),
        )
    }

    @Test
    fun `ambiguous config discovery stops before writes and explicit choice works`(
        @TempDir root: Path,
    ) {
        assertEquals(0, CliTestProcess.run("init", "--project", root.toString()).exitCode)
        val first = root.resolve("shamash/configs/asm.yml")
        val second = root.resolve("shamash/configs/asm.yaml")
        Files.copy(first, second)
        val original = Files.readString(first)
        for (command in listOf(listOf("scan"), listOf("validate"), listOf("baseline", "create"))) {
            val result = CliTestProcess.run(*(command + listOf("--project", root.toString())).toTypedArray())
            assertEquals(2, result.exitCode, result.stderr)
            assertTrue(result.stderr.contains("More than one Shamash config"))
            assertTrue(result.stderr.contains("--config <path>"))
            assertEquals(original, Files.readString(first))
            assertEquals(original, Files.readString(second))
        }
        assertFalse(Files.exists(root.resolve(".shamash")))
        assertEquals(0, CliTestProcess.run("validate", "--project", root.toString(), "--config", first.toString()).exitCode)
        assertTrue(CliTestProcess.run("init", "--project", root.toString()).stderr.contains("--path <path>"))
        Files.delete(first)
        val existing = CliTestProcess.run("init", "--project", root.toString())
        assertEquals(2, existing.exitCode, existing.stderr)
        assertTrue(existing.stderr.contains(second.toString()))
        assertFalse(Files.exists(first))
    }

    @Test
    fun `invalid report options and damaged reports use distinct exit codes`(
        @TempDir root: Path,
    ) {
        val invalid = CliTestProcess.run("analysis", "--dir", root.toString(), "--top", "-1")
        assertEquals(2, invalid.exitCode)
        assertTrue(invalid.stderr.contains("--top must be >= 0"))
        Files.writeString(root.resolve("analysis-graphs.json"), "{invalid")
        val damaged = CliTestProcess.run("analysis", "--dir", root.toString())
        assertEquals(3, damaged.exitCode, damaged.stderr)
        assertTrue(damaged.stderr.contains("Regenerate the reports"), damaged.stderr)
    }

    @Test
    fun `CI command failure keeps exit code and adds recovery summary`(
        @TempDir root: Path,
    ) {
        val summary = root.resolve("summary.md")
        val result =
            CliTestProcess.runWithEnvironment(
                mapOf("GITHUB_ACTIONS" to "true", "GITHUB_STEP_SUMMARY" to summary.toString()),
                "scan",
                "--project",
                root.toString(),
                "--fail-on",
                "mistyped",
            )
        assertEquals(2, result.exitCode)
        assertTrue(result.stderr.contains("expected: NONE|INFO|WARNING|ERROR"))
        assertTrue(Files.readString(summary).contains("Check could not start"))
        assertTrue(Files.readString(summary).contains("--fail-on mistyped"))
        assertTrue(result.stdout.contains("::error title=Shamash::"))
        assertTrue(Files.readString(summary).contains("expected: NONE|INFO|WARNING|ERROR"))
        val env = mapOf("GITHUB_ACTIONS" to "true", "GITHUB_STEP_SUMMARY" to summary.toString())
        for (args in listOf(listOf("scan", "--typo"), listOf("scan", "--max-classes", "many"), listOf("scan", "--config"))) {
            val bad = CliTestProcess.runWithEnvironment(env, *args.toTypedArray())
            assertEquals(2, bad.exitCode, bad.stderr)
            assertTrue(bad.stderr.contains("shamash scan --help"))
        }
        val beforeHelp = Files.readString(summary)
        val help = CliTestProcess.runWithEnvironment(env, "scan", "--help")
        assertEquals(0, help.exitCode, help.stderr)
        assertTrue(help.stdout.contains("--fail-on"))
        assertEquals(beforeHelp, Files.readString(summary))
        val unknown = CliTestProcess.run("mistyped-command", "--project", root.toString())
        assertEquals(2, unknown.exitCode)
        assertEquals(
            listOf(
                "Unknown command: 'mistyped-command'",
                "Commands: init, validate, scan, baseline, facts, analysis, registry, version, license",
                "List the available commands and options with shamash --help",
            ),
            unknown.stderr.lines().filter { it.isNotEmpty() },
        )
        val unknownOption = CliTestProcess.run("--mistyped")
        assertEquals(2, unknownOption.exitCode)
        assertTrue(unknownOption.stderr.contains("Unknown option --mistyped"), unknownOption.stderr)
        assertTrue(unknownOption.stderr.contains("shamash --help"), unknownOption.stderr)
        val missingProject = CliTestProcess.run("scan", "--project", root.resolve("missing-directory").toString())
        assertEquals(2, missingProject.exitCode)
        assertTrue(missingProject.stderr.contains("directory you built"))
    }

    @Test
    fun `CI feedback is optional appends summaries and cannot mask a scan failure`(
        @TempDir root: Path,
    ) {
        val summary = root.resolve("summary.md")
        val env = mapOf("GITHUB_ACTIONS" to "true", "GITHUB_STEP_SUMMARY" to summary.toString())
        val messages = mutableListOf<String>()
        for (environment in listOf(emptyMap(), env - "GITHUB_ACTIONS", env - "GITHUB_STEP_SUMMARY", env + ("GITHUB_STEP_SUMMARY" to ""))) {
            GitHubScanFeedback.publish(listOf("scan"), 3, null, null, null, environment, messages::add, messages::add)
        }
        assertFalse(Files.exists(summary))
        Files.writeString(summary, "Earlier job content\n")
        val scan = ScanResult(ScanOptions(root))
        for ((code, result) in listOf(
            0 to scan,
            0 to scan.copy(configPath = root.resolve("policy.yml")),
            2 to null,
            3 to scan,
            4 to scan,
            127 to null,
        )) {
            GitHubScanFeedback.publish(listOf("scan"), code, result, null, "WARNING", env, messages::add, messages::add)
        }
        val text = Files.readString(summary)
        assertTrue(text.startsWith("Earlier job content"))
        assertTrue(text.contains("Discovery complete"))
        assertTrue(text.contains("Check incomplete"))
        assertTrue(text.contains("Findings reached"))
        assertEquals(5, messages.size)
        GitHubScanFeedback.publish(
            listOf("scan"),
            4,
            null,
            "Config needs review",
            null,
            env + ("GITHUB_STEP_SUMMARY" to root.toString()),
            messages::add,
            messages::add,
        )
        assertTrue(messages.any { it.contains("Scan exit code remains 4") })
    }

    @Test
    fun cyclesShareGuidanceButKeepEachLocation(
        @TempDir root: Path,
    ) {
        fun edge(
            from: String,
            to: String,
        ) = Finding(
            "graph.noCycles",
            "Cycle from $from",
            "$from.class",
            FindingSeverity.ERROR,
            data = mapOf("from" to from, "to" to to),
        )
        val pair = listOf(edge("orders", "billing"), edge("billing", "orders"))
        val chain = listOf(edge("a", "b"), edge("c", "a"), edge("b", "c"))
        val other = edge("orders", "others").copy(ruleId = "graph.noCycles.other")
        val groups = FindingGuidance.groups(pair + chain + other)
        assertEquals(listOf(2, 3, 1), groups.map { it.size })
        assertTrue(FindingGuidance.describe(groups.first()).contains("1 dependency cycle"))
        assertTrue(FindingGuidance.describe(groups[1]).contains("3 related"))
        assertEquals(other.message, FindingGuidance.describe(groups.last()))
        assertTrue(FindingGuidance.describe(chain.take(2)).contains("related"))
        assertTrue(FindingGuidance.describe(listOf(chain[0], chain[2])).contains("related"))
        val engine = EngineResult(EngineRunSummary("project", root, "Shamash", "test", 0, 1), pair + chain, emptyList())
        val scan = ScanResult(ScanOptions(root), configPath = root.resolve("asm.yml"), engine = engine)
        val summary = GitHubScanFeedback.render(listOf("scan"), 4, scan, null, "ERROR")
        assertTrue(summary.contains("1 dependency cycle"))
        assertTrue(summary.contains("billing.class"))
        assertTrue(summary.contains("orders.class"))
        assertEquals(1, "Trace the return path".toRegex().findAll(summary).count())
    }

    @Test
    fun builtInAdviceRecognizesScopedRulesAndOptionalEvidence() {
        for (rule in listOf(
            "metrics.maxFanOut",
            "metrics.maxMethodsPerClass",
            "metrics.maxFieldsPerClass",
            "api.maxPublicTypes",
            "api.forbiddenAnnotationUsage",
            "arch.allowedRoleDependencies",
            "arch.forbiddenRoleDependencies",
        )) {
            val item = Finding("$rule.domain", "m", "f", FindingSeverity.ERROR)
            assertTrue(FindingGuidance.advice(item) != null)
            assertEquals(null, FindingGuidance.examples(item))
            val sample = item.copy(data = mapOf("examples" to "com.example"))
            val visible = rule == "metrics.maxFanOut" || rule == "api.maxPublicTypes"
            assertEquals(visible, FindingGuidance.examples(sample)?.contains("com.example") == true)
        }
    }

    @Test
    fun `CI summary bounds findings and escapes repository controlled content`(
        @TempDir root: Path,
    ) {
        val malicious = "<script>alert(1)</script>|`\n::error::injected & more"
        val engine =
            EngineResult(
                EngineRunSummary("project", root, "Shamash", "test", 0, 1),
                (1..12).map { Finding("rule$it", malicious, "bytecode.class", FindingSeverity.ERROR) },
                listOf(EngineError.internal("x".repeat(3000))),
            )
        val scan = ScanResult(ScanOptions(root), configPath = root.resolve("policy.yml"), classUnits = 2, truncated = true, engine = engine)
        val summary = GitHubScanFeedback.render(listOf("scan", "--config", "policy.yml"), 3, scan, malicious, "WARNING")
        assertFalse(summary.contains("<script>"))
        assertFalse(summary.contains("\n::error::"))
        assertTrue(summary.contains("&lt;script&gt;"))
        assertTrue(summary.contains("&amp;"))
        assertTrue(summary.contains("Showing 10 of 12"))
        assertTrue(summary.contains("2+ (limited)"))
        assertFalse(summary.contains("x".repeat(2001)))
        val empty = GitHubScanFeedback.render(listOf("scan"), 3, scan.copy(engine = null, truncated = false), null, "ERROR")
        assertFalse(empty.contains("Findings by severity"))
        assertFalse(summary.contains("Accepted by the baseline"))
        val baselined =
            engine.copy(
                summary = engine.summary.copy(findingStats = EngineRunSummary.FindingStats(acceptedByBaseline = 3)),
                findings = emptyList(),
            )
        val accepted = GitHubScanFeedback.render(listOf("scan"), 0, scan.copy(engine = baselined), null, "ERROR")
        assertTrue(accepted.contains("Findings by severity: **error: 0, warning: 0, info: 0**. Accepted by the baseline: **3**."), accepted)
    }
}
