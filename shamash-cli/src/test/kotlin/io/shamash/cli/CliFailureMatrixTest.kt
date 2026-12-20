/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.asm.core.config.ProjectLayout
import io.shamash.asm.core.engine.rules.RuleRegistry
import io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider
import java.nio.file.Files
import java.nio.file.Path
import javax.tools.ToolProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CliFailureMatrixTest {
    @Test
    fun providerGetterAndFactoryFailuresHaveDistinctDiagnostics() =
        withProject { project ->
            val config = init(project)
            val getter = provider(project.resolve("getter"), BrokenIdProvider::class.java.name)
            val listed = CliTestProcess.runWithAdditionalClasspath(getter, "registry", "list")
            assertEquals(3, listed.exitCode, listed.stderr)
            assertTrue(listed.stderr.contains("ServiceLoader error: IllegalStateException"), listed.stderr)
            val factory = provider(project.resolve("factory"), BrokenFactoryProvider::class.java.name)
            for (command in listOf(listOf("validate"), listOf("scan"), listOf("baseline", "create"))) {
                val result =
                    CliTestProcess.runWithAdditionalClasspath(
                        factory,
                        *command.toTypedArray(),
                        "--project",
                        project.toString(),
                        "--registry",
                        "matrix-broken-factory",
                    )
                assertEquals(2, result.exitCode, result.stderr)
                assertTrue(result.stderr.contains("failed to initialize: IllegalStateException"), result.stderr)
            }
            assertTrue(Files.isRegularFile(config))
            assertFalse(Files.exists(project.resolve(".shamash/out")))
        }

    @Test
    fun warningOnlyConfigRemainsUsableForValidateScanAndBaseline() =
        withProject { project ->
            val cfg = init(project)
            val yaml =
                Files
                    .readString(cfg)
                    .replace("unknownRule: ERROR", "unknownRule: WARN")
                    .replace("type: graph, name: noCycles", "type: fixture, name: notImplemented")
            Files.writeString(cfg, yaml)
            compileClass(project)
            val validation = CliTestProcess.run("validate", "--project", project.toString())
            assertEquals(0, validation.exitCode, validation.stderr)
            assertTrue(validation.stderr.contains("WARNING"), validation.stderr)
            val scan = CliTestProcess.run("scan", "--project", project.toString(), "--fail-on", "NONE", "--registry", " ")
            assertEquals(0, scan.exitCode, scan.stderr + scan.stdout)
            assertTrue(scan.stderr.contains("WARNING"), scan.stderr)
            val baseline = CliTestProcess.run("baseline", "create", "--project", project.toString())
            assertEquals(0, baseline.exitCode, baseline.stderr + baseline.stdout)
            assertTrue(baseline.stderr.contains("WARNING"), baseline.stderr)
            assertTrue(Files.isRegularFile(project.resolve(".shamash/baseline/asm-baseline.json")))
            assertEquals(yaml, Files.readString(cfg))
        }

    @Test
    fun nullPathScanFailuresAreDifferentFromMissingConfig() =
        withProject { project ->
            val cfg = init(project)
            val yaml = Files.readString(cfg)
            Files.writeString(cfg, yaml.replace("roots: [\".\"]", "roots: [\"bad\\0path\"]"))
            val scan = CliTestProcess.run("scan", "--project", project.toString(), "--verbose")
            assertEquals(3, scan.exitCode, scan.stderr + scan.stdout)
            assertTrue(scan.stderr.contains("BYTECODE_SCAN"), scan.stderr)
            assertFalse(Files.exists(project.resolve(".shamash/out")))
            Files.writeString(cfg, yaml)
            val baseline = CliTestProcess.run("baseline", "create", "--project", project.toString())
            assertEquals(2, baseline.exitCode, baseline.stderr)
            assertTrue(baseline.stderr.contains("No compiled JVM classes"), baseline.stderr)
            Files.delete(cfg)
            Files.createDirectory(cfg)
            val invalid = CliTestProcess.run("validate", "--project", project.toString(), "--config", cfg.toString())
            assertEquals(2, invalid.exitCode, invalid.stderr)
            assertTrue(invalid.stderr.contains("ASM config not found"), invalid.stderr)
        }

    @Test
    fun baselineFailurePreservesConfigurationAndReportsSeverityCounts() =
        withProject { project ->
            val cfg = init(project)
            compileClass(project)
            val starter = Files.readString(cfg)
            val blocked = Files.writeString(project.resolve("blocked"), "unchanged")
            val invalid = starter.replace(".shamash/baseline/asm-baseline.json", "blocked/baseline.json")
            Files.writeString(cfg, invalid)
            val failed = CliTestProcess.run("baseline", "create", "--project", project.toString())
            assertEquals(3, failed.exitCode, failed.stderr)
            assertTrue(failed.stderr.contains("Baseline generation failed"), failed.stderr)
            assertEquals("unchanged", Files.readString(blocked))
            assertEquals(invalid, Files.readString(cfg))
            val provider = provider(project.resolve("provider"), SeverityMatrixProvider::class.java.name)
            val template = starter.replace("type: graph, name: noCycles", "type: test, name: matrix")
            for ((severity, count) in listOf("WARNING" to "warnings", "INFO" to "info")) {
                val yaml = template.replace("severity: ERROR", "severity: $severity")
                Files.writeString(cfg, yaml)
                val result =
                    CliTestProcess.runWithAdditionalClasspath(
                        provider,
                        "baseline",
                        "create",
                        "--project",
                        project.toString(),
                        "--registry",
                        "matrix-severity",
                        "--force",
                    )
                assertEquals(0, result.exitCode, result.stderr + result.stdout)
                assertTrue(result.stdout.contains("3 $count"), result.stdout)
                assertEquals(yaml, Files.readString(cfg))
            }
        }

    @Test
    fun initNeverTreatsFilesystemRootAsWritableConfigFile() =
        withProject { project ->
            val root = requireNotNull(project.toAbsolutePath().root)
            val result = CliTestProcess.run("init", "--project", project.toString(), "--path", root.toString())
            assertEquals(2, result.exitCode, result.stderr)
            assertTrue(result.stderr.contains("Config already exists"), result.stderr)
            assertTrue(Files.isDirectory(root))
        }

    @Test
    fun snapshotFailureDoesNotReplaceDirectoryOrConfig() =
        withProject { project ->
            val cfg = init(project)
            compileClass(project)
            val yaml = Files.readString(cfg)
            val baseline = Files.createDirectories(project.resolve(".shamash/baseline/asm-baseline.json"))
            val sentinel = Files.writeString(baseline.resolve("keep"), "unchanged")
            val result = CliTestProcess.run("baseline", "create", "--project", project.toString(), "--force")
            assertEquals(3, result.exitCode, result.stderr)
            assertTrue(result.stderr.contains("Cannot safely snapshot existing baseline"), result.stderr)
            assertTrue(Files.isDirectory(baseline))
            assertEquals("unchanged", Files.readString(sentinel))
            assertEquals(yaml, Files.readString(cfg))
        }

    @Test
    fun disabledAnalysisAndExportAreExplicitInVerboseOutput() =
        withProject { project ->
            val cfg = init(project)
            compileClass(project)
            val yaml =
                Files
                    .readString(cfg)
                    .replace("export: { enabled: true", "export: { enabled: false")
                    .replace("graphs: { enabled: true", "graphs: { enabled: false")
                    .replace("hotspots: { enabled: true", "hotspots: { enabled: false")
            Files.writeString(cfg, yaml)
            val result =
                CliTestProcess.run(
                    "scan",
                    "--project",
                    project.toString(),
                    "--config",
                    cfg.toString(),
                    "--scope",
                    " ",
                    "--follow-symlinks",
                    " ",
                    "--verbose",
                    "--print-analysis-summary",
                )
            assertEquals(0, result.exitCode, result.stderr)
            assertTrue(result.stdout.contains("Analysis: (none)"), result.stdout)
            assertTrue(result.stdout.contains("Export dir  : (disabled)"), result.stdout)
            assertFalse(result.stdout.contains("Overrides   :"), result.stdout)
            assertFalse(Files.exists(project.resolve(".shamash/out")))
        }

    @Test
    fun malformedBytecodeCannotPublishBaselineAndVerboseShowsExtractionDetails() =
        withProject { project ->
            val cfg = init(project)
            val original = Files.readString(cfg)
            compileClass(project)
            Files.write(project.resolve("build/classes/java/main/Broken.class"), byteArrayOf(1, 2, 3))
            val quiet = CliTestProcess.run("scan", "--project", project.toString())
            assertEquals(3, quiet.exitCode, quiet.stderr)
            assertTrue(quiet.stderr.contains("Inspect the affected bytecode: shamash scan"), quiet.stderr)
            assertTrue(quiet.stderr.contains("--verbose"), quiet.stderr)
            val verbose = CliTestProcess.run("scan", "--project", project.toString(), "--verbose")
            assertEquals(3, verbose.exitCode, verbose.stderr)
            assertTrue(verbose.stderr.contains("Broken.class :: ClassReader"), verbose.stderr)
            val baseline = CliTestProcess.run("baseline", "create", "--project", project.toString())
            assertEquals(3, baseline.exitCode, baseline.stderr)
            assertTrue(baseline.stderr.contains("Baseline generation skipped"), baseline.stderr)
            assertFalse(Files.exists(project.resolve(".shamash/baseline/asm-baseline.json")))
            assertFalse(Files.exists(project.resolve(".shamash/out")))
            assertEquals(original, Files.readString(cfg))
        }

    @Test
    fun explicitMissingConfigAndUneditableBaselineModeAreConfigurationErrors() =
        withProject { project ->
            val cfg = init(project)
            val original = Files.readString(cfg)
            val missing =
                CliTestProcess.run("scan", "--project", project.toString(), "--config", "missing.yml")
            assertEquals(2, missing.exitCode, missing.stderr)
            assertTrue(missing.stderr.contains("CONFIG_READ"), missing.stderr)
            val yaml = original.replace("baseline: { mode: VERIFY", "baseline: {\n  mode: GENERATE")
            assertTrue(yaml.contains("mode: GENERATE"))
            Files.writeString(cfg, yaml)
            val baseline = CliTestProcess.run("baseline", "create", "--project", project.toString())
            assertEquals(2, baseline.exitCode, baseline.stderr)
            assertTrue(baseline.stderr.contains("baseline.mode not found on the baseline line"), baseline.stderr)
            assertTrue(
                baseline.stderr.contains("Set baseline.mode to VERIFY in $cfg, then retry: shamash baseline create"),
                baseline.stderr,
            )
            assertEquals(yaml, Files.readString(cfg))
            assertFalse(Files.exists(project.resolve(".shamash/baseline/asm-baseline.json")))
        }

    @Test
    fun analysisCommandAcceptsEachIndependentlyExportedComponent() =
        withProject { project ->
            val cfg = init(project)
            compileClass(project)
            val yaml =
                Files
                    .readString(cfg)
                    .replace("\r\n", "\n")
                    .replace("\n    enabled: false\n", "\n    enabled: true\n")
                    .replace("godClass: { enabled: false", "godClass: { enabled: true")
                    .replace("overall: { enabled: false", "overall: { enabled: true")
                    .replace(
                        "overwrite: true }",
                        "overwrite: true, artifacts: {analysis: {enabled: true, graphs: true, hotspots: true, scoring: true}} }",
                    )
            Files.writeString(cfg, yaml)
            val scan = CliTestProcess.run("scan", "--project", project.toString(), "--fail-on", "NONE")
            assertEquals(0, scan.exitCode, scan.stderr)
            val out = project.resolve(".shamash/out/asm")
            val components =
                mapOf(
                    "analysis-graphs.json" to "Graphs",
                    "analysis-hotspots.json" to "Hotspots",
                    "analysis-scores.json" to "Scores",
                )
            for ((name, label) in components) {
                val dir = Files.createDirectories(project.resolve(label))
                Files.copy(out.resolve(name), dir.resolve(name))
                val result = CliTestProcess.run("analysis", "--dir", dir.toString())
                assertEquals(0, result.exitCode, result.stderr)
                assertTrue(result.stdout.contains(label), result.stdout)
                assertTrue(components.values.filterNot { it == label }.none { result.stdout.contains(it) }, result.stdout)
            }
        }

    private fun init(project: Path): Path {
        val result = CliTestProcess.run("init", "--project", project.toString())
        assertEquals(0, result.exitCode, result.stderr)
        return project.resolve(ProjectLayout.ASM_CONFIG_RELATIVE_YML)
    }

    private fun compileClass(project: Path) {
        val source = Files.writeString(project.resolve("App.java"), "public class App {}")
        val output = Files.createDirectories(project.resolve("build/classes/java/main"))
        val compiler = requireNotNull(ToolProvider.getSystemJavaCompiler())
        assertEquals(0, compiler.run(null, null, null, "-d", output.toString(), source.toString()))
    }

    private fun provider(
        root: Path,
        name: String,
    ): Path {
        val service = root.resolve("META-INF/services/" + AsmRuleRegistryProvider::class.java.name)
        Files.createDirectories(service.parent)
        Files.writeString(service, name + "\n")
        return root
    }

    private fun withProject(action: (Path) -> Unit) {
        val project = Files.createTempDirectory("shamash-cli-failure-matrix")
        try {
            action(project)
        } finally {
            project.toFile().deleteRecursively()
        }
    }
}

class BrokenIdProvider : AsmRuleRegistryProvider {
    override val id: String get() = throw IllegalStateException()
    override val displayName = "Broken identifier"

    override fun create(): RuleRegistry = error("Unexpected creation")
}

class BrokenFactoryProvider : AsmRuleRegistryProvider {
    override val id = "matrix-broken-factory"
    override val displayName = "Broken factory"

    override fun create(): RuleRegistry = throw IllegalStateException()
}
