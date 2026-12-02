/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.asm.core.config.ProjectLayout
import java.nio.file.Files
import java.nio.file.Path
import javax.tools.ToolProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CliCoverageBoundaryTest {
    @Test
    fun wrapperHintsChooseTheCommandForEachOperatingSystem() =
        withProject { project ->
            val previous = System.getProperty("os.name")
            try {
                for ((os, gradle, maven) in listOf(
                    Triple("Windows 11", "gradlew.bat", "mvnw.cmd"),
                    Triple("Linux", "gradlew", "mvnw"),
                )) {
                    System.setProperty("os.name", os)
                    val gradleFile = Files.writeString(project.resolve(gradle), "wrapper")
                    val mavenFile = Files.writeString(project.resolve(maven), "wrapper")
                    val prefix = if (os.startsWith("Windows")) ".\\" else "./"
                    assertEquals(BuildHint("Gradle", prefix + gradle + " classes"), ProjectBuildDetector.detect(project))
                    Files.delete(gradleFile)
                    assertEquals(BuildHint("Maven", prefix + maven + " package"), ProjectBuildDetector.detect(project))
                    Files.delete(mavenFile)
                }
            } finally {
                if (previous == null) System.clearProperty("os.name") else System.setProperty("os.name", previous)
            }
        }

    @Test
    fun disabledExportsAndAnalysisRemainExplicitInVerboseOutput() =
        withProject { project ->
            val init = CliTestProcess.run("init", "--project", project.toString())
            assertEquals(0, init.exitCode, init.stderr)
            val config = project.resolve(ProjectLayout.ASM_CONFIG_RELATIVE_YML)
            val original = Files.readString(config)
            val yaml =
                original
                    .replace("graphs: { enabled: true", "graphs: { enabled: false")
                    .replace("hotspots: { enabled: true", "hotspots: { enabled: false")
                    .replace("export: { enabled: true", "export: { enabled: false")
            Files.writeString(config, yaml)
            val source = Files.writeString(project.resolve("App.java"), "public class App {}")
            val output = Files.createDirectories(project.resolve("build/classes/java/main"))
            val compiler = requireNotNull(ToolProvider.getSystemJavaCompiler())
            assertEquals(0, compiler.run(null, null, null, "-d", output.toString(), source.toString()))
            val scan =
                CliTestProcess.run(
                    "scan",
                    "--project",
                    project.toString(),
                    "--verbose",
                    "--print-analysis-summary",
                    "--fail-on",
                    "NONE",
                )
            assertEquals(0, scan.exitCode, scan.stderr + scan.stdout)
            assertTrue(scan.stdout.contains("Analysis: (none)"), scan.stdout)
            assertTrue(scan.stdout.contains("Export dir  : (disabled)"), scan.stdout)
            assertEquals(yaml, Files.readString(config))
            assertFalse(Files.exists(project.resolve(".shamash/out/asm")))
        }

    @Test
    fun missingConfigAndUnreadableBytecodeHaveDistinctExitCodes() =
        withProject { project ->
            val missing = CliTestProcess.run("validate", "--project", project.toString())
            assertEquals(2, missing.exitCode, missing.stderr)
            assertTrue(missing.stderr.contains("ASM config not found"), missing.stderr)
            val cfg = project.resolve("missing.yml")
            val scan = CliTestProcess.run("scan", "--project", project.toString(), "--config", cfg.toString())
            assertEquals(2, scan.exitCode, scan.stderr)
            val init = CliTestProcess.run("init", "--project", project.toString())
            assertEquals(0, init.exitCode, init.stderr)
            val config = project.resolve(ProjectLayout.ASM_CONFIG_RELATIVE_YML)
            val original = Files.readString(config).replace("include: []", "include: [\"**/*.jar\"]")
            Files.writeString(config, original)
            val jar = project.resolve("lib/broken.jar")
            Files.createDirectories(jar.parent)
            Files.write(jar, byteArrayOf(1, 2, 3))
            val baseline = CliTestProcess.run("baseline", "create", "--project", project.toString())
            assertEquals(3, baseline.exitCode, baseline.stderr + baseline.stdout)
            assertTrue(baseline.stderr.contains("Failed to read jar"), baseline.stderr)
            assertEquals(original, Files.readString(config))
            assertFalse(Files.exists(project.resolve(".shamash/baseline/asm-baseline.json")))
        }

    @Test
    fun explicitConfigAndBlankOverridesKeepDefaultScanSemantics() =
        withProject { project ->
            val init = CliTestProcess.run("init", "--project", project.toString(), "--path", "custom.yml")
            assertEquals(0, init.exitCode, init.stderr)
            val config = project.resolve("custom.yml")
            val original = Files.readString(config)
            val source = Files.writeString(project.resolve("App.java"), "public class App {}")
            val output = Files.createDirectories(project.resolve("build/classes/java/main"))
            val compiler = requireNotNull(ToolProvider.getSystemJavaCompiler())
            assertEquals(0, compiler.run(null, null, null, "-d", output.toString(), source.toString()))
            val validated = CliTestProcess.run("validate", "--project", project.toString(), "--config", "custom.yml", "--registry", " ")
            assertEquals(0, validated.exitCode, validated.stderr + validated.stdout)
            val scan =
                CliTestProcess.run(
                    "scan",
                    "--project",
                    project.toString(),
                    "--config",
                    "custom.yml",
                    "--scope",
                    " ",
                    "--follow-symlinks",
                    " ",
                    "--registry",
                    "default",
                    "--export-facts",
                    "--facts-format",
                    " ",
                    "--verbose",
                    "--fail-on",
                    "NONE",
                )
            assertEquals(0, scan.exitCode, scan.stderr + scan.stdout)
            assertFalse(scan.stdout.contains("Overrides   :"), scan.stdout)
            assertTrue(Files.isRegularFile(project.resolve(".shamash/out/asm/facts.jsonl.gz")))
            assertEquals(original, Files.readString(config))
            val explicit =
                CliTestProcess.run(
                    "scan",
                    "--project",
                    project.toString(),
                    "--config",
                    "custom.yml",
                    "--scope",
                    "PROJECT_ONLY",
                    "--follow-symlinks",
                    "false",
                    "--max-classes",
                    "100",
                    "--export-facts",
                    "--facts-format",
                    "JSONL.GZ",
                    "--verbose",
                    "--fail-on",
                    "NONE",
                )
            assertEquals(0, explicit.exitCode, explicit.stderr + explicit.stdout)
            assertTrue(explicit.stdout.contains("Overrides   :"), explicit.stdout)
            assertEquals(original, Files.readString(config))
        }

    @Test
    fun licenseSourcePointerRejectsEmptyAndUnrelatedValues() {
        val repository = "https://github.com/aalsanie/shamash"
        for (raw in listOf("", " ", repository + "/tree/", "https://example.com/tree/abc")) {
            assertEquals(repository, LicenseInfo.sourceUrl(raw.byteInputStream()))
        }
        assertEquals(repository, LicenseInfo.sourceUrl(null))
        val revision = repository + "/tree/abc123"
        assertEquals(revision, LicenseInfo.sourceUrl((" " + revision + " \nignored").byteInputStream()))
    }

    @Test
    fun directCommandExecutionDistinguishesBlankOverridesFromExplicitValues() =
        withProject { project ->
            fun execute(vararg args: String): Int = executeCli(arrayOf(*args))
            assertEquals(0, execute("init", "--project", project.toString(), "--path", "custom.yml"))
            val config = project.resolve("custom.yml")
            val original = Files.readString(config)
            val source = Files.writeString(project.resolve("App.java"), "public class App {}")
            val output = Files.createDirectories(project.resolve("build/classes/java/main"))
            assertEquals(
                0,
                requireNotNull(ToolProvider.getSystemJavaCompiler()).run(null, null, null, "-d", output.toString(), source.toString()),
            )
            assertEquals(0, execute("validate", "--project", project.toString(), "--config", "custom.yml", "--registry", " "))
            val scan = arrayOf("scan", "--project", project.toString(), "--config", "custom.yml", "--fail-on", "NONE")
            assertEquals(0, execute(*scan, "--scope", " ", "--follow-symlinks", " ", "--export-facts", "--facts-format", " ", "--verbose"))
            assertTrue(Files.isRegularFile(project.resolve(".shamash/out/asm/facts.jsonl.gz")))
            assertEquals(
                0,
                execute(
                    *scan,
                    "--scope",
                    "PROJECT_ONLY",
                    "--follow-symlinks",
                    "false",
                    "--export-facts",
                    "--facts-format",
                    "JSONL.GZ",
                    "--verbose",
                ),
            )
            assertEquals(
                0,
                execute(*scan, "--scope", "ALL_SOURCES", "--follow-symlinks", "true", "--export-facts", "--facts-format", "JSON"),
            )
            assertTrue(Files.isRegularFile(project.resolve(".shamash/out/asm/facts.json")))
            for ((option, value) in listOf(
                "--scope" to "bad",
                "--follow-symlinks" to "bad",
                "--max-classes" to "0",
                "--max-jar-bytes" to "0",
                "--max-class-bytes" to "0",
            )) {
                assertEquals(2, execute(*scan, option, value), option)
            }
            assertEquals(2, execute(*scan, "--export-facts", "--facts-format", "bad"))
            assertEquals(original, Files.readString(config))
        }

    @Test
    fun directFactsCommandKeepsMissingMetadataAndCombinedFiltersUsable() =
        withProject { project ->
            val file = project.resolve("facts.jsonl.gz")
            val records =
                """
                {"recordType":"class","fqName":"A","packageName":"","visibility":"PUBLIC","originKind":"DIR_CLASS"}
                {"recordType":"class","fqName":"demo.B","packageName":"demo","visibility":"PUBLIC","originKind":"DIR_CLASS"}
                {"recordType":"edge","from":"A","to":"demo.B","kind":"EXTENDS","originKind":"DIR_CLASS"}
                {"recordType":"edge","from":"demo.B","to":"A","kind":"EXTENDS","detail":"parent","originKind":"DIR_CLASS"}
                """.trimIndent()
            java.util.zip
                .GZIPOutputStream(Files.newOutputStream(file))
                .bufferedWriter()
                .use { it.write(records) }
            val command = arrayOf("facts", "--path", file.toString())
            assertEquals(0, executeCli(arrayOf(*command, "--class", " ", "--package", " ", "--edge-from", " ", "--edge-to", " ")))
            assertEquals(0, executeCli(arrayOf(*command, "--class", "A", "--package", "demo", "--edge-from", "demo.B", "--edge-to", "A")))
            assertEquals(0, executeCli(arrayOf(*command, "--class", "demo.B")))
            assertEquals(0, executeCli(arrayOf(*command, "--class", "missing", "--max-keys", "1")))
            assertEquals(
                records,
                java.util.zip
                    .GZIPInputStream(Files.newInputStream(file))
                    .bufferedReader()
                    .use { it.readText() },
            )
        }

    @Test
    fun licenseSourcePointerHandlesEndOfStream() {
        assertEquals("https://github.com/aalsanie/shamash", LicenseInfo.sourceUrl(byteArrayOf().inputStream()))
    }

    @Test
    fun baselineConfigurationWriteFailureRestoresExistingDebtOrRemovesNewDebt() =
        withProject { project ->
            assertEquals(0, executeCli(arrayOf("init", "--project", project.toString(), "--path", "custom.yml")))
            val config = project.resolve("custom.yml")
            val baseline = project.resolve(".shamash/baseline/asm-baseline.json")
            val original =
                Files.readString(config).replace(
                    """baseline: { mode: VERIFY, path: ".shamash/baseline/asm-baseline.json" }""",
                    "baseline:\n  mode: GENERATE\n  path: \".shamash/baseline/asm-baseline.json\"",
                )
            assertTrue(original.contains("mode: GENERATE"))
            Files.writeString(config, original)
            val source = Files.writeString(project.resolve("App.java"), "public class App {}")
            val output = Files.createDirectories(project.resolve("build/classes/java/main"))
            assertEquals(
                0,
                requireNotNull(ToolProvider.getSystemJavaCompiler()).run(null, null, null, "-d", output.toString(), source.toString()),
            )
            val command = arrayOf("baseline", "create", "--project", project.toString(), "--config", "custom.yml", "--force")
            for (existing in listOf(false, true)) {
                val previous = if (existing) "previous baseline".toByteArray() else null
                if (previous != null) {
                    Files.createDirectories(baseline.parent)
                    Files.write(baseline, previous)
                }
                var attempted: BaselineConfigEditPlan? = null
                var generated = false
                assertEquals(
                    3,
                    executeCli(
                        command,
                        applyBaselineConfig = { plan ->
                            attempted = plan
                            generated = Files.isRegularFile(baseline)
                            if (existing) throw java.io.IOException() else throw java.io.IOException("config write failed")
                        },
                    ),
                )
                assertEquals(config, attempted?.path)
                assertTrue(attempted?.updated.orEmpty().contains("mode: VERIFY"))
                assertTrue(generated)
                assertEquals(original, Files.readString(config))
                if (previous == null) {
                    assertFalse(Files.exists(baseline))
                } else {
                    assertEquals(previous.toList(), Files.readAllBytes(baseline).toList())
                    Files.delete(baseline)
                }
            }
            for (failure in listOf(java.io.IOException("rollback failed"), java.io.IOException())) {
                var attemptedRestore = false
                assertEquals(
                    3,
                    executeCli(
                        command,
                        applyBaselineConfig = { throw java.io.IOException("configuration unavailable") },
                        restoreBaselineFile = { path, previous ->
                            attemptedRestore = path == baseline && previous == null && Files.isRegularFile(path)
                            throw failure
                        },
                    ),
                )
                assertTrue(attemptedRestore)
                assertTrue(Files.isRegularFile(baseline))
                assertEquals(original, Files.readString(config))
                Files.delete(baseline)
            }
        }

    @Test
    fun invocationWithNoCommandAndUnexpectedPathFailureHaveDistinctExitCodes() {
        assertEquals(0, CliTestProcess.run().exitCode)
        assertEquals(2, executeCli(arrayOf("init", "--project", "\u0000")))
    }

    @Test
    fun missingEmbeddedResourceDoesNotReturnFabricatedBytes() {
        val method =
            Class
                .forName("io.shamash.cli.MainKt")
                .getDeclaredMethod("loadResourceBytes", String::class.java)
                .apply { isAccessible = true }
        assertEquals(null, method.invoke(null, "/not-a-shamash-resource.yml"))
        assertTrue((method.invoke(null, ProjectLayout.STARTER_YML) as ByteArray).isNotEmpty())
    }

    private fun withProject(action: (Path) -> Unit) {
        val project = Files.createTempDirectory("shamash-cli-coverage-boundary")
        try {
            action(project)
        } finally {
            project.toFile().deleteRecursively()
        }
    }
}
