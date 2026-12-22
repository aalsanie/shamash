/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.artifacts.contract.Finding
import io.shamash.asm.core.config.ValidationError
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleKey
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.validation.v1.RuleSpec
import io.shamash.asm.core.engine.rules.DefaultRuleRegistry
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleRegistry
import io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider
import io.shamash.asm.core.facts.query.FactIndex
import java.nio.file.Files
import java.nio.file.Path
import javax.tools.ToolProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CliBranchMatrixTest {
    @Test
    fun unexpectedProviderMetadataFailureHasARuntimeExitAndRecovery() =
        withProject { project ->
            val root = providerRoot(project, listOf(BrokenMetadataProvider::class.java.name))
            val result = CliTestProcess.runWithAdditionalClasspath(root, "registry", "list")
            assertEquals(3, result.exitCode, result.stderr)
            assertTrue(result.stderr.contains("UnsupportedOperationException"), result.stderr)
            assertTrue(result.stderr.contains("include the command and this message"), result.stderr)
        }

    @Test
    fun registryLoadFailuresAreNotSilentlyIgnored() =
        withProject { project ->
            val cases =
                listOf(
                    listOf("fixture.MissingProvider") to "Failed to load registry provider",
                    listOf(BlankIdMatrixProvider::class.java.name) to "empty id",
                    listOf(DuplicateMatrixProviderA::class.java.name, DuplicateMatrixProviderB::class.java.name) to
                        "Duplicate registry provider id",
                    listOf(ThrowingMatrixProvider::class.java.name) to "Failed to load registry provider",
                )
            for ((index, case) in cases.withIndex()) {
                val (providers, message) = case
                val root = providerRoot(project.resolve("provider-$index"), providers)
                val listed = CliTestProcess.runWithAdditionalClasspath(root, "registry", "list")
                assertEquals(3, listed.exitCode, listed.stderr)
                assertTrue(listed.stderr.contains(message), listed.stderr)
                val scan =
                    CliTestProcess.runWithAdditionalClasspath(root, "scan", "--project", project.toString(), "--registry", "missing")
                assertEquals(2, scan.exitCode, scan.stderr)
                assertTrue(scan.stderr.contains("Registry provider load error"), scan.stderr)
                assertFalse(Files.exists(project.resolve(".shamash")))
            }
        }

    @Test
    fun severityThresholdsAndLocationRenderingFollowFindingMetadata() =
        withProject { project ->
            val root = providerRoot(project.resolve("provider"), listOf(SeverityMatrixProvider::class.java.name))
            val listed = CliTestProcess.runWithAdditionalClasspath(root, "registry", "LIST")
            assertEquals(0, listed.exitCode, listed.stderr)
            assertTrue(listed.stdout.contains("matrix-severity"), listed.stdout)
            assertTrue(listed.stdout.contains("(no displayName)"), listed.stdout)
            val init = CliTestProcess.run("init", "--project", project.toString(), "--path", "matrix.yml")
            assertEquals(0, init.exitCode, init.stderr)
            val config = project.resolve("matrix.yml")
            val template = Files.readString(config).replace("type: graph, name: noCycles", "type: test, name: matrix")
            compileClass(project)
            for ((severity, rank) in listOf("INFO" to 1, "WARNING" to 2, "ERROR" to 3)) {
                Files.writeString(config, template.replace("severity: ERROR", "severity: $severity"))
                for ((threshold, minimum) in listOf("NONE" to 4, "INFO" to 1, "WARN" to 2, "ERR" to 3)) {
                    val scan =
                        CliTestProcess.runWithAdditionalClasspath(
                            root,
                            "scan",
                            "--project",
                            project.toString(),
                            "--config",
                            config.toString(),
                            "--registry",
                            "matrix-severity",
                            "--fail-on",
                            threshold,
                        )
                    assertEquals(if (rank >= minimum) 4 else 0, scan.exitCode, scan.stderr + scan.stdout)
                    assertTrue(scan.stdout.contains("App.class :: demo.App#work"), scan.stdout)
                    assertTrue(scan.stdout.contains("demo.Other#member"), scan.stdout)
                    assertTrue(scan.stdout.contains("Unknown location"), scan.stdout)
                    assertTrue(scan.stdout.contains("3 architecture issues"), scan.stdout)
                }
            }
        }

    @Test
    fun absoluteBaselineDirectoryAndSnapshotFailurePreserveExistingData() =
        withProject { project ->
            val init = CliTestProcess.run("init", "--project", project.toString(), "--path", "matrix.yml")
            assertEquals(0, init.exitCode, init.stderr)
            compileClass(project)
            val cfg = project.resolve("matrix.yml")
            val directory = project.resolve("accepted")
            val baseline = directory.resolve("baseline.json")
            val yaml =
                Files.readString(cfg).replace(
                    ".shamash/baseline/asm-baseline.json",
                    directory.toString().replace('\\', '/'),
                )
            Files.writeString(cfg, yaml)
            val created = CliTestProcess.run("baseline", "create", "--project", project.toString(), "--config", cfg.toString())
            assertEquals(0, created.exitCode, created.stderr)
            assertTrue(Files.isRegularFile(baseline))
            Files.delete(baseline)
            Files.createDirectory(baseline)
            Files.writeString(baseline.resolve("preserve.txt"), "keep")
            val failed = CliTestProcess.run("baseline", "create", "--project", project.toString(), "--config", cfg.toString(), "--force")
            assertEquals(3, failed.exitCode, failed.stderr)
            assertTrue(failed.stderr.contains("Cannot safely snapshot existing baseline"), failed.stderr)
            assertEquals("keep", Files.readString(baseline.resolve("preserve.txt")))
            assertEquals(yaml, Files.readString(cfg))
        }

    @Test
    fun emptyProviderClasspathAndDefaultAnalysisDirectoryAreReportedHonestly() =
        withProject { project ->
            val listed = CliTestProcess.runWithoutRegistryProviders("registry", "list")
            assertEquals(0, listed.exitCode, listed.stderr)
            assertTrue(listed.stdout.contains("No registry providers found"), listed.stdout)
            val missing = CliTestProcess.runWithoutRegistryProviders("scan", "--project", project.toString(), "--registry", "unknown")
            assertEquals(2, missing.exitCode, missing.stderr)
            assertTrue(missing.stderr.contains("Available registry ids: default"), missing.stderr)
            val analysis = CliTestProcess.runInDirectory(project, "analysis")
            assertEquals(3, analysis.exitCode, analysis.stderr)
            assertTrue(analysis.stderr.contains("No analysis artifacts found"), analysis.stderr)
        }

    private fun providerRoot(
        root: Path,
        providers: List<String>,
    ): Path {
        val service = root.resolve("META-INF/services/" + AsmRuleRegistryProvider::class.java.name)
        Files.createDirectories(service.parent)
        Files.writeString(service, providers.joinToString("\n", postfix = "\n"))
        return root
    }

    private fun compileClass(project: Path) {
        val source = Files.writeString(project.resolve("App.java"), "public class App {}")
        val output = Files.createDirectories(project.resolve("build/classes/java/main"))
        val compiler = requireNotNull(ToolProvider.getSystemJavaCompiler())
        assertEquals(0, compiler.run(null, null, null, "-d", output.toString(), source.toString()))
    }

    private fun withProject(action: (Path) -> Unit) {
        val project = Files.createTempDirectory("shamash-cli-branch-matrix")
        try {
            action(project)
        } finally {
            project.toFile().deleteRecursively()
        }
    }
}

class BrokenMetadataProvider : AsmRuleRegistryProvider {
    override val id = "broken-metadata"
    override val displayName: String get() = throw UnsupportedOperationException()

    override fun create(): RuleRegistry = DefaultRuleRegistry.create()
}

class BlankIdMatrixProvider : AsmRuleRegistryProvider {
    override val id = " "
    override val displayName = "Blank identifier"

    override fun create(): RuleRegistry = error("Invalid provider must not run")
}

class DuplicateMatrixProviderA : AsmRuleRegistryProvider {
    override val id = "matrix-duplicate"
    override val displayName = "First duplicate"

    override fun create(): RuleRegistry = error("Duplicate provider must not run")
}

class DuplicateMatrixProviderB : AsmRuleRegistryProvider {
    override val id = "matrix-duplicate"
    override val displayName = "Second duplicate"

    override fun create(): RuleRegistry = error("Duplicate provider must not run")
}

class ThrowingMatrixProvider : AsmRuleRegistryProvider {
    init {
        error("Provider constructor failed")
    }

    override val id = "matrix-throwing"
    override val displayName = "Throwing provider"

    override fun create(): RuleRegistry = error("Broken provider must not run")
}

class SeverityMatrixProvider : AsmRuleRegistryProvider {
    override val id = "matrix-severity"
    override val displayName = ""

    override fun create(): RuleRegistry {
        val evaluator =
            object : Rule {
                override val id = "test.matrix"

                override fun evaluate(
                    facts: FactIndex,
                    rule: RuleDef,
                    config: ShamashAsmConfigV1,
                ): List<Finding> =
                    listOf(
                        Finding(id, "Located finding", "App.class", rule.severity, classFqn = "demo.App", memberName = "work"),
                        Finding(id, "Named finding", "", rule.severity, classFqn = "demo.Other", memberName = "member"),
                        Finding(id, "Unknown location", "", rule.severity),
                    )
            }
        val spec =
            object : RuleSpec {
                override val key = RuleKey("test", "matrix")

                override fun validate(
                    rulePath: String,
                    rule: RuleDef,
                    config: ShamashAsmConfigV1,
                ): List<ValidationError> = emptyList()
            }
        return DefaultRuleRegistry.create(listOf(evaluator), listOf(spec))
    }
}

object RegistryFreeCli {
    @JvmStatic
    fun main(args: Array<String>) {
        val thread = Thread.currentThread()
        val service = "META-INF/services/" + AsmRuleRegistryProvider::class.java.name
        thread.contextClassLoader =
            object : ClassLoader(thread.contextClassLoader) {
                override fun getResources(name: String): java.util.Enumeration<java.net.URL> =
                    if (name == service) java.util.Collections.emptyEnumeration() else super.getResources(name)
            }
        kotlin.system.exitProcess(executeCli(args))
    }
}
