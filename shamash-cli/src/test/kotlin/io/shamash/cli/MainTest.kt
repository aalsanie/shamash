/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MainTest {
    @Test
    fun `license command exits successfully`() {
        val result = runCli("license")
        assertEquals(0, result.exitCode, diagnostics(result))
        assertTrue(result.stdout.contains("AGPL-3.0-only"))
        assertTrue(result.stdout.contains("Source: https://github.com/aalsanie/shamash"))
    }

    @Test
    fun `license command implementation is covered in process`() {
        val type = Class.forName("io.shamash.cli.LicenseCommand")
        val command = type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        type.getMethod("execute").apply { isAccessible = true }.invoke(command)
    }

    @Test
    fun `license information uses packaged source revision`() {
        val expected = "https://github.com/aalsanie/shamash/tree/${"a".repeat(40)}"
        assertEquals(
            listOf(
                "Shamash CLI: AGPL-3.0-only",
                "License: https://www.gnu.org/licenses/agpl-3.0.html",
                "Source: $expected",
            ),
            LicenseInfo.lines(expected),
        )
        assertEquals(
            expected,
            LicenseInfo.sourceUrl(java.io.ByteArrayInputStream("$expected\n".toByteArray(StandardCharsets.UTF_8))),
        )
    }

    @Test
    fun `license source falls back for missing or invalid metadata`() {
        val repository = "https://github.com/aalsanie/shamash"
        assertEquals(repository, LicenseInfo.sourceUrl(null))
        for (value in listOf("", "https://example.invalid/source", "$repository/tree/")) {
            assertEquals(
                repository,
                LicenseInfo.sourceUrl(java.io.ByteArrayInputStream(value.toByteArray(StandardCharsets.UTF_8))),
            )
        }
    }

    @Test
    fun `version prints version and exits zero`() {
        val r = runCli("version")
        assertEquals(0, r.exitCode, diagnostics(r))
        assertTrue(r.stdout.trim().startsWith("shamash-cli"))
    }

    @Test
    fun `init stdout defaults to small starter config`() {
        val r = runCli("init", "--stdout")
        assertEquals(0, r.exitCode, diagnostics(r))
        assertTrue(r.stdout.contains("graph, name: noCycles"))
        assertFalse(r.stdout.contains("forbiddenRoleDependencies"))
        assertTrue(r.stdout.lineSequence().count() < 40, "starter config should remain intentionally small")
    }

    @Test
    fun `spring preset is explicit and contains boundary rule`() {
        val r = runCli("init", "--stdout", "--preset", "spring")
        assertEquals(0, r.exitCode, diagnostics(r))
        assertTrue(r.stdout.contains("forbiddenRoleDependencies"))
        assertTrue(r.stdout.contains("org.springframework.stereotype.Service"))
    }

    @Test
    fun `reference preset preserves advanced reference config`() {
        val r = runCli("init", "--stdout", "--preset", "reference")
        assertEquals(0, r.exitCode, diagnostics(r))
        assertTrue(r.stdout.contains("artifacts:"))
        assertTrue(r.stdout.contains("scoring:"))
    }

    @Test
    fun `init writes config and validate succeeds`(
        @TempDir tmp: Path,
    ) {
        val init = runCli("init", "--project", tmp.toString())
        assertEquals(0, init.exitCode, diagnostics(init))
        val config = tmp.resolve("shamash/configs/asm.yml")
        assertTrue(config.exists())
        assertTrue(config.readText(StandardCharsets.UTF_8).contains("noCycles"))
        val validate = runCli("validate", "--project", tmp.toString())
        assertEquals(0, validate.exitCode, diagnostics(validate))
    }

    @Test
    fun `init does not overwrite without force`(
        @TempDir tmp: Path,
    ) {
        assertEquals(0, runCli("init", "--project", tmp.toString()).exitCode)
        val config = tmp.resolve("shamash/configs/asm.yml")
        Files.writeString(config, "version: 1\n# mutated\n", StandardCharsets.UTF_8)
        val second = runCli("init", "--project", tmp.toString())
        assertEquals(2, second.exitCode)
        assertTrue(config.readText().contains("# mutated"))
        val forced = runCli("init", "--project", tmp.toString(), "--force")
        assertEquals(0, forced.exitCode, diagnostics(forced))
        assertFalse(config.readText().contains("# mutated"))
    }

    @Test
    fun `configless scan runs in discovery report-only mode`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "com.example.App", "package com.example; public class App {}")
        val r = runCli("scan", "--project", tmp.toString())
        assertEquals(0, r.exitCode, diagnostics(r))
        assertTrue(r.stdout.contains("Shamash - discovery scan"))
        assertTrue(r.stdout.contains("No project files were changed"))
        assertFalse(tmp.resolve("shamash").exists(), "discovery scan must not materialize config in the project")
        assertFalse(tmp.resolve(".shamash").exists(), "discovery scan must not write reports or baselines")
    }

    @Test
    fun `discovery refuses export facts so report-only mode cannot mutate project`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "com.example.App", "package com.example; public class App {}")
        val r = runCli("scan", "--project", tmp.toString(), "--export-facts")
        assertEquals(2, r.exitCode, diagnostics(r))
        assertTrue(r.stderr.contains("requires a project config"))
        assertFalse(tmp.resolve(".shamash").exists())
    }

    @Test
    fun `configless scan explains build requirement when no bytecode exists`(
        @TempDir tmp: Path,
    ) {
        Files.writeString(tmp.resolve("build.gradle.kts"), "plugins { java }", StandardCharsets.UTF_8)
        val r = runCli("scan", "--project", tmp.toString())
        assertEquals(2, r.exitCode, diagnostics(r))
        assertTrue(r.stderr.contains("No compiled JVM classes found"))
        assertTrue(r.stderr.contains("gradle classes"))
    }

    @Test
    fun `graph threshold policy has truthful CLI exit codes`(
        @TempDir tmp: Path,
    ) {
        val output = tmp.resolve("build/classes/java/main")
        Files.createDirectories(output)
        val a = tmp.resolve("srcgen/a/A.java")
        val b = tmp.resolve("srcgen/b/B.java")
        Files.createDirectories(a.parent)
        Files.createDirectories(b.parent)
        Files.writeString(a, "package a; public class A { private b.B dependency; }")
        Files.writeString(b, "package b; public class B { private a.A dependency; }")
        val compiler = javax.tools.ToolProvider.getSystemJavaCompiler() ?: error("JDK compiler unavailable")
        assertEquals(0, compiler.run(null, null, null, "-d", output.toString(), a.toString(), b.toString()))

        val base = discoveryLikeConfig(maxMethods = 10)

        fun graphConfig(
            name: String,
            key: String,
            limit: String,
        ): String {
            val rule = "  - { type: graph, name: $name, enabled: true, severity: ERROR, params: { $key: $limit } }"
            return base.substringBefore("rules:\n") + "rules:\n" + rule + "\nexceptions:" +
                base.substringAfter("\nexceptions:")
        }

        for ((name, key) in listOf(
            "maxCycles" to "maxCycles",
            "maxEdgeCount" to "maxEdges",
            "maxDependencyDensity" to "maxDensity",
        )) {
            val max = if (name == "maxDependencyDensity") "0.0" else "0"
            writeConfig(tmp, graphConfig(name, key, max))
            val violating = runCli("scan", "--project", tmp.toString(), "--fail-on", "ERROR")
            assertEquals(4, violating.exitCode, diagnostics(violating))
            assertTrue(violating.stdout.contains(name), diagnostics(violating))
        }
        writeConfig(tmp, graphConfig("maxCycles", "maxCycles", "2"))
        val allowed = runCli("scan", "--project", tmp.toString(), "--fail-on", "ERROR")
        assertEquals(0, allowed.exitCode, diagnostics(allowed))

        writeConfig(tmp, graphConfig("maxCycles", "max", "0"))
        val invalid = runCli("scan", "--project", tmp.toString(), "--fail-on", "ERROR")
        assertEquals(2, invalid.exitCode, diagnostics(invalid))
        assertTrue(invalid.stderr.contains("max") || invalid.stdout.contains("max"), diagnostics(invalid))
    }

    @Test
    fun `configured scan prints findings without print-findings flag`(
        @TempDir tmp: Path,
    ) {
        compileJava(
            tmp,
            "com.example.TooLarge",
            "package com.example; public class TooLarge {" + (1..61).joinToString("") { " public void m$it(){}" } + " }",
        )
        writeConfig(tmp, discoveryLikeConfig(maxMethods = 10))
        val r = runCli("scan", "--project", tmp.toString(), "--fail-on", "NONE")
        assertEquals(0, r.exitCode, diagnostics(r))
        assertTrue(r.stdout.contains("maxMethodsPerClass"))
        assertTrue(r.stdout.contains("Shamash found"))
    }

    @Test
    fun `baseline create writes accepted debt and protects existing baseline`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "com.example.App", "package com.example; public class App {}")
        runCli("init", "--project", tmp.toString())
        val first = runCli("baseline", "create", "--project", tmp.toString())
        assertEquals(0, first.exitCode, diagnostics(first))
        val baseline = tmp.resolve(".shamash/baseline/asm-baseline.json")
        assertTrue(baseline.exists())
        val second = runCli("baseline", "create", "--project", tmp.toString())
        assertEquals(2, second.exitCode, diagnostics(second))
        assertTrue(second.stderr.contains("already exists"))
    }

    @Test
    fun `scan reports how many findings the baseline accepted`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "demo.First", "package demo; public class First { void a() {} void b() {} }")
        compileJava(tmp, "demo.Second", "package demo; public class Second { void a() {} void b() {} }")
        writeConfig(tmp, discoveryLikeConfig(maxMethods = 1))
        val line = "accepted by the baseline"

        val unbaselined = runCli("scan", "--project", tmp.toString(), "--fail-on", "NONE")
        assertEquals(0, unbaselined.exitCode, diagnostics(unbaselined))
        assertTrue(unbaselined.stdout.contains("Shamash found 2 architecture issues"), diagnostics(unbaselined))
        assertFalse(unbaselined.stdout.contains(line), diagnostics(unbaselined))

        val created = runCli("baseline", "create", "--project", tmp.toString())
        assertEquals(0, created.exitCode, diagnostics(created))
        val accepted = runCli("scan", "--project", tmp.toString(), "--fail-on", "WARNING")
        assertEquals(0, accepted.exitCode, diagnostics(accepted))
        assertTrue(accepted.stdout.contains("No new findings from the rules evaluated against the scanned classes."), diagnostics(accepted))
        assertTrue(accepted.stdout.contains("0 errors, 0 warnings, 0 info"), diagnostics(accepted))
        assertTrue(accepted.stdout.lines().contains("2 findings accepted by the baseline"), diagnostics(accepted))

        compileJava(tmp, "demo.Third", "package demo; public class Third { void a() {} void b() {} }")
        val added = runCli("scan", "--project", tmp.toString(), "--fail-on", "WARNING")
        assertEquals(4, added.exitCode, diagnostics(added))
        assertTrue(added.stdout.contains("Shamash found 1 architecture issue"), diagnostics(added))
        assertTrue(added.stdout.contains("demo.Third"), diagnostics(added))
        assertFalse(added.stdout.contains("demo.First"), diagnostics(added))
        assertTrue(added.stdout.lines().contains("2 findings accepted by the baseline"), diagnostics(added))

        Files.delete(tmp.resolve("build/classes/java/main/demo/Second.class"))
        Files.delete(tmp.resolve("build/classes/java/main/demo/Third.class"))
        val remaining = runCli("scan", "--project", tmp.toString(), "--fail-on", "WARNING")
        assertEquals(0, remaining.exitCode, diagnostics(remaining))
        assertTrue(remaining.stdout.lines().contains("1 finding accepted by the baseline"), diagnostics(remaining))
    }

    @Test
    fun `human output groups cycle edges and keeps the enforcement count`(
        @TempDir tmp: Path,
    ) {
        val output = Files.createDirectories(tmp.resolve("target/classes"))
        val a = Files.writeString(tmp.resolve("A.java"), "package orders; public class A { billing.B b; }")
        val b = Files.writeString(tmp.resolve("B.java"), "package billing; public class B { orders.A a; }")
        val compiler = requireNotNull(javax.tools.ToolProvider.getSystemJavaCompiler())
        assertEquals(0, compiler.run(null, null, null, "-d", output.toString(), a.toString(), b.toString()))
        val args = arrayOf("--project", tmp.toString())
        assertEquals(0, runCli("init", *args).exitCode)
        val scan = runCli("scan", *args)
        assertEquals(4, scan.exitCode, diagnostics(scan))
        for (line in listOf("1 dependency cycle (2 findings)", "2 errors", "orders.A", "billing.B", "Trace the return path")) {
            assertTrue(scan.stdout.contains(line), diagnostics(scan))
        }
    }

    @Test
    fun `annotation baselines distinguish member names descriptors and field names`(
        @TempDir tmp: Path,
    ) {
        val policy =
            discoveryLikeConfig(1)
                .replace("type: metrics, name: maxMethodsPerClass", "type: api, name: forbiddenAnnotationUsage")
                .replace("maxMethods: 1", "forbid: ['^java[.]lang[.]Deprecated$']")
        writeConfig(tmp, policy)

        fun compile(extra: String) =
            compileJava(
                tmp,
                "demo.Service",
                "package demo; public class Service { @Deprecated void oldApi() {} @Deprecated int one; $extra }",
            )
        compile("")
        val create = runCli("baseline", "create", "--project", tmp.toString())
        assertEquals(0, create.exitCode, diagnostics(create))
        compile("@Deprecated void newApi() {} @Deprecated void oldApi(int value) {} @Deprecated int two;")
        val scan = runCli("scan", "--project", tmp.toString(), "--fail-on", "WARNING")
        assertEquals(4, scan.exitCode, diagnostics(scan))
        assertTrue(scan.stdout.contains("3 warnings"), diagnostics(scan))
        assertTrue(scan.stdout.contains("2 findings accepted"), diagnostics(scan))
        for (member in listOf("newApi", "oldApi", "two")) assertTrue(scan.stdout.contains(member), diagnostics(scan))
    }

    @Test
    fun `invalid baseline transitions leave both files untouched`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "demo.Service", "package demo; public class Service {}")
        val policy = tmp.resolve("shamash/configs/asm.yml")
        val base = discoveryLikeConfig(1)
        for (block in listOf(
            "baseline: { mode: NONE }",
            "baseline: { path: debt.json, # old {mode: NONE}\n  mode: NONE }",
            "baseline: { mode: NONE, path: .shamash/out/asm/shamash-report.json }",
        )) {
            val yaml =
                base.substringBefore("baseline:") + block + "\nexport:" +
                    base.substringAfter("export:").replace("enabled: false", "enabled: true")
            writeConfig(tmp, yaml)
            assertEquals(0, runCli("validate", "--project", tmp.toString()).exitCode, yaml)
            val result = runCli("baseline", "create", "--project", tmp.toString())
            assertEquals(2, result.exitCode, diagnostics(result))
            assertEquals(yaml, policy.readText())
            assertFalse(tmp.resolve("baseline.json").exists())
            assertFalse(tmp.resolve("debt.json").exists())
            assertFalse(tmp.resolve(".shamash").exists())
        }
    }

    @Test
    fun `prune only removes resolved entries and refuses incomplete scans`(
        @TempDir tmp: Path,
    ) {
        val args = arrayOf("--project", tmp.toString())

        fun prune(vararg flags: String) = runCli("baseline", "prune", *args, *flags)

        fun compile(name: String) = compileJava(tmp, "demo.$name", "package demo; public class $name { void a() {} void b() {} }")
        writeConfig(tmp, discoveryLikeConfig(1))
        assertEquals(2, prune().exitCode)
        writeConfig(tmp, discoveryLikeConfig(1).replace("mode: NONE", "mode: VERIFY"))
        assertEquals(2, prune().exitCode)
        assertEquals(2, prune("--force").exitCode)
        compile("Old")
        compile("Kept")
        assertEquals(0, runCli("baseline", "create", *args).exitCode)
        val baseline = tmp.resolve(".shamash/baseline/asm-baseline.json")
        val before = baseline.readText()
        val classes = tmp.resolve("build/classes/java/main/demo")
        Files.delete(classes.resolve("Old.class"))
        compile("New")
        val broken = Files.write(classes.resolve("Broken.class"), byteArrayOf(1, 2))
        assertEquals(3, prune().exitCode)
        assertEquals(before, baseline.readText())
        Files.delete(broken)
        val result = prune()
        assertEquals(0, result.exitCode, diagnostics(result))
        assertTrue(result.stdout.contains("Resolved entries removed: 1"), diagnostics(result))
        assertTrue(result.stdout.contains("Findings outside the baseline: 1"), diagnostics(result))
        compile("Old")
        val scan = runCli("scan", *args, "--fail-on", "WARNING")
        assertEquals(4, scan.exitCode)
        assertTrue(scan.stdout.contains("demo.Old") && scan.stdout.contains("demo.New"), diagnostics(scan))
        assertTrue(scan.stdout.contains("1 finding accepted"), diagnostics(scan))
        Files.writeString(baseline, "malformed")
        val invalid = prune()
        assertEquals(3, invalid.exitCode)
        assertTrue(invalid.stderr.contains("Restore a valid baseline"), diagnostics(invalid))
        assertEquals("malformed", baseline.readText())
        Files.writeString(baseline, before)
        Files.delete(classes.resolve("Old.class"))
        Files.delete(classes.resolve("New.class"))
        Files.delete(classes.resolve("Kept.class"))
        val empty = prune()
        assertEquals(2, empty.exitCode, diagnostics(empty))
        assertTrue(empty.stderr.contains("Then retry: shamash baseline prune"), diagnostics(empty))
        assertEquals(before, baseline.readText())
    }

    @Test
    fun `baseline of an earlier version stops scan and prune and names the way to replace it`(
        @TempDir tmp: Path,
    ) {
        val args = arrayOf("--project", tmp.toString())
        compileJava(tmp, "demo.Service", "package demo; public class Service { void a() {} void b() {} }")
        writeConfig(tmp, discoveryLikeConfig(1))
        assertEquals(0, runCli("baseline", "create", *args).exitCode)
        val baseline = tmp.resolve(".shamash/baseline/asm-baseline.json")
        val earlier = "{\"version\":1,\"fingerprints\":[\"${"a".repeat(64)}\"]}"
        Files.writeString(baseline, earlier)
        val reason = "was written by an earlier Shamash version, so its entries no longer match. Review the current findings"
        val replace = "To accept the current findings in its place, run shamash baseline create --force --project"

        val scan = runCli("scan", *args, "--fail-on", "WARNING")
        assertEquals(3, scan.exitCode, diagnostics(scan))
        assertTrue(scan.stderr.contains("Engine error: Baseline handling failed: Baseline "), diagnostics(scan))
        assertTrue(scan.stderr.contains(reason), diagnostics(scan))
        assertTrue(scan.stderr.contains(replace), diagnostics(scan))
        assertTrue(scan.stdout.contains("demo.Service"), diagnostics(scan))
        assertFalse(scan.stdout.contains("accepted by the baseline"), diagnostics(scan))

        val prune = runCli("baseline", "prune", *args)
        assertEquals(3, prune.exitCode, diagnostics(prune))
        assertTrue(prune.stderr.contains("Cannot prune "), diagnostics(prune))
        assertTrue(prune.stderr.contains(reason), diagnostics(prune))
        assertTrue(prune.stderr.contains(replace), diagnostics(prune))
        assertFalse(prune.stderr.contains("Restore a valid baseline"), diagnostics(prune))
        assertEquals(earlier, baseline.readText())

        val refused = runCli("baseline", "create", *args)
        assertEquals(2, refused.exitCode, diagnostics(refused))
        assertEquals(earlier, baseline.readText())
        val replaced = runCli("baseline", "create", *args, "--force")
        assertEquals(0, replaced.exitCode, diagnostics(replaced))
        assertTrue(baseline.readText().contains("\"version\": 2"), baseline.readText())
        val accepted = runCli("scan", *args, "--fail-on", "WARNING")
        assertEquals(0, accepted.exitCode, diagnostics(accepted))
        assertTrue(accepted.stdout.lines().contains("1 finding accepted by the baseline"), diagnostics(accepted))
        assertFalse(accepted.stderr.contains("Baseline handling failed"), diagnostics(accepted))
    }

    @Test
    fun `accepted limit finding passes while it improves and fails when it grows`(
        @TempDir tmp: Path,
    ) {
        val args = arrayOf("--project", tmp.toString())

        fun compile(methods: Int) =
            compileJava(
                tmp,
                "demo.Service",
                "package demo; public class Service { " + (1..methods).joinToString(" ") { "void m$it() {}" } + " }",
            )

        fun scan() = runCli("scan", *args, "--fail-on", "WARNING")

        fun prune() = runCli("baseline", "prune", *args)
        writeConfig(tmp, discoveryLikeConfig(1))
        compile(4)
        assertEquals(0, runCli("baseline", "create", *args).exitCode)
        val baseline = tmp.resolve(".shamash/baseline/asm-baseline.json")

        fun acceptedValue() =
            Regex("\"[0-9a-f]{64}:(\\d+)\"")
                .findAll(baseline.readText())
                .single()
                .groupValues[1]
                .toInt()
        val accepted = acceptedValue()

        compile(3)
        val improved = scan()
        assertEquals(0, improved.exitCode, diagnostics(improved))
        assertTrue(improved.stdout.lines().contains("1 finding accepted by the baseline"), diagnostics(improved))
        assertEquals(accepted, acceptedValue())

        compile(5)
        val grown = scan()
        assertEquals(4, grown.exitCode, diagnostics(grown))
        assertTrue(grown.stdout.contains("demo.Service"), diagnostics(grown))
        assertFalse(grown.stdout.contains("accepted by the baseline"), diagnostics(grown))
        val whileWorse = prune()
        assertEquals(0, whileWorse.exitCode, diagnostics(whileWorse))
        for (line in listOf(
            "Resolved entries removed: 0",
            "Accepted values lowered: 0",
            "Remaining accepted entries: 1",
            "Findings outside the baseline: 1",
        )) {
            assertTrue(whileWorse.stdout.lines().contains(line), diagnostics(whileWorse))
        }
        assertEquals(accepted, acceptedValue())

        compile(3)
        val pruned = prune()
        assertEquals(0, pruned.exitCode, diagnostics(pruned))
        for (line in listOf(
            "Resolved entries removed: 0",
            "Accepted values lowered: 1",
            "Remaining accepted entries: 1",
            "Findings outside the baseline: 0",
        )) {
            assertTrue(pruned.stdout.lines().contains(line), diagnostics(pruned))
        }
        assertEquals(accepted - 1, acceptedValue())
        assertEquals(0, scan().exitCode)

        compile(4)
        val returned = scan()
        assertEquals(4, returned.exitCode, diagnostics(returned))
        assertTrue(returned.stdout.contains("demo.Service"), diagnostics(returned))
    }

    @Test
    fun `baseline create switches a block-style generate entry to verify`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "com.example.App", "package com.example; public class App {}")
        val init = runCli("init", "--project", tmp.toString(), "--preset", "reference")
        assertEquals(0, init.exitCode, diagnostics(init))

        val config = tmp.resolve("shamash/configs/asm.yml")
        val generating = config.readText().replace("  mode: VERIFY", "  mode: GENERATE")
        assertTrue(generating.contains("mode: GENERATE"))
        Files.writeString(config, generating, StandardCharsets.UTF_8)

        val baseline = runCli("baseline", "create", "--project", tmp.toString())
        assertEquals(0, baseline.exitCode, diagnostics(baseline))
        assertTrue(config.readText().contains("mode: VERIFY"))
        assertFalse(config.readText().contains("mode: GENERATE"))
    }

    @Test
    fun `scanning with a preset leaves the baseline to baseline create`(
        @TempDir tmp: Path,
    ) {
        for (preset in listOf("starter", "spring", "reference")) {
            val project = tmp.resolve(preset)
            compileJava(project, "com.example.App", "package com.example; public class App {}")
            val init = runCli("init", "--project", project.toString(), "--preset", preset)
            assertEquals(0, init.exitCode, diagnostics(init))

            val scan = runCli("scan", "--project", project.toString(), "--fail-on", "NONE")
            assertEquals(0, scan.exitCode, diagnostics(scan))
            val baseline = project.resolve(".shamash/baseline/asm-baseline.json")
            assertFalse(baseline.exists(), preset)

            val created = runCli("baseline", "create", "--project", project.toString())
            assertEquals(0, created.exitCode, diagnostics(created))
            assertTrue(baseline.exists(), preset)
        }
    }

    @Test
    fun `presets read production packages named test and skip the test source set`(
        @TempDir tmp: Path,
    ) {
        for (preset in listOf("starter", "spring", "reference")) {
            val project = tmp.resolve(preset)
            compileJava(project, "com.example.App", "package com.example; public class App {}")
            compileJava(project, "com.example.test.Probe", "package com.example.test; public class Probe {}")
            compileJava(project, "com.example.AppTest", "package com.example; public class AppTest {}")
            val testOutput = project.resolve("build/classes/java/test/com/example/AppTest.class")
            Files.createDirectories(testOutput.parent)
            Files.move(project.resolve("build/classes/java/main/com/example/AppTest.class"), testOutput)

            val discovery = runCli("scan", "--project", project.toString())
            assertEquals(0, discovery.exitCode, diagnostics(discovery))
            assertTrue(discovery.stdout.contains("2 classes scanned"), diagnostics(discovery))

            val init = runCli("init", "--project", project.toString(), "--preset", preset)
            assertEquals(0, init.exitCode, diagnostics(init))
            val scan = runCli("scan", "--project", project.toString(), "--fail-on", "NONE")
            assertEquals(0, scan.exitCode, diagnostics(scan))
            assertTrue(scan.stdout.contains("2 classes scanned"), diagnostics(scan))
        }
    }

    @Test
    fun `a baseline keeps accepting findings after the project moves to another directory`(
        @TempDir tmp: Path,
    ) {
        val first = tmp.resolve("first")
        compileJava(first, "com.example.App", "package com.example; public class App {}")
        writeConfig(
            first,
            discoveryLikeConfig(maxMethods = 100).replace(
                "rules:\n",
                "rules:\n  - { type: origin, name: allowOnlyRoot, roles: null, enabled: true, severity: ERROR,\n" +
                    "      params: { roots: [approved] } }\n",
            ),
        )
        val created = runCli("baseline", "create", "--project", first.toString())
        assertEquals(0, created.exitCode, diagnostics(created))
        assertTrue(created.stdout.contains("1 error"), diagnostics(created))
        val accepted = runCli("scan", "--project", first.toString())
        assertEquals(0, accepted.exitCode, diagnostics(accepted))

        val second = tmp.resolve("second")
        assertTrue(first.toFile().copyRecursively(second.toFile()))
        val moved = runCli("scan", "--project", second.toString())
        assertEquals(0, moved.exitCode, diagnostics(moved))
    }

    @Test
    fun `baseline create switches a one-line baseline entry to verify`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "com.example.App", "package com.example; public class App {}")
        val init = runCli("init", "--project", tmp.toString())
        assertEquals(0, init.exitCode, diagnostics(init))

        val config = tmp.resolve("shamash/configs/asm.yml")
        val starter = config.readText()
        val unbaselined = starter.replace("baseline: { mode: VERIFY", "baseline: { mode: NONE")
        assertTrue(unbaselined.contains("baseline: { mode: NONE"))
        Files.writeString(config, unbaselined, StandardCharsets.UTF_8)

        val baseline = runCli("baseline", "create", "--project", tmp.toString())
        assertEquals(0, baseline.exitCode, diagnostics(baseline))
        assertTrue(tmp.resolve(".shamash/baseline/asm-baseline.json").exists())
        assertEquals(starter, config.readText())
    }

    @Test
    fun `malformed baseline fails configured scan without suppression or overwrite`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "com.example.App", "package com.example; public class App {}")
        val init = runCli("init", "--project", tmp.toString(), "--preset", "reference")
        assertEquals(0, init.exitCode, diagnostics(init))
        val generated = runCli("baseline", "create", "--project", tmp.toString())
        assertEquals(0, generated.exitCode, diagnostics(generated))

        val baseline = tmp.resolve(".shamash/baseline/asm-baseline.json")
        assertTrue(Files.exists(baseline))
        val invalid = "{\"version\":2,\"fingerprints\":[\"bad\" \"also-bad\"]}"
        Files.writeString(baseline, invalid, StandardCharsets.UTF_8)

        val result = runCli("scan", "--project", tmp.toString(), "--fail-on", "NONE")
        assertEquals(3, result.exitCode, diagnostics(result))
        assertTrue(result.stderr.contains("Baseline handling failed"), diagnostics(result))
        assertEquals(invalid, Files.readString(baseline, StandardCharsets.UTF_8))
    }

    @Test
    fun `validate with no config exits two`(
        @TempDir tmp: Path,
    ) {
        val r = runCli("validate", "--project", tmp.toString())
        assertEquals(2, r.exitCode)
    }

    @Test
    fun `scan with missing explicit config exits two`(
        @TempDir tmp: Path,
    ) {
        val r = runCli("scan", "--project", tmp.toString(), "--config", "missing.yml")
        assertEquals(2, r.exitCode, diagnostics(r))
        assertTrue(r.stderr.contains("CONFIG_READ"))
    }

    @Test
    fun `unavailable-only scoring weights fail validation and scan commands`(
        @TempDir tmp: Path,
    ) {
        val init = runCli("init", "--project", tmp.toString(), "--preset", "reference")
        assertEquals(0, init.exitCode, diagnostics(init))
        val config = tmp.resolve("shamash/configs/asm.yml")
        val original = config.readText(StandardCharsets.UTF_8).replace("\r\n", "\n")
        val yaml =
            original
                .replace("    godClass:\n      enabled: true", "    godClass:\n      enabled: false")
                .replace(
                    "    overall:\n      enabled: true\n      weights: null",
                    "    overall:\n      enabled: true\n      weights:\n" +
                        "        cycles: 0.0\n" +
                        "        dependencyDensity: 0.0\n" +
                        "        godClassPrevalence: 1.0\n" +
                        "        externalCoupling: 0.0",
                )
        assertFalse(yaml == original)
        Files.writeString(config, yaml, StandardCharsets.UTF_8)

        for (command in listOf(arrayOf("validate"), arrayOf("scan"), arrayOf("baseline", "create"))) {
            val result = runCli(*command, "--project", tmp.toString())
            assertEquals(2, result.exitCode, diagnostics(result))
            assertTrue(result.stderr.contains("analysis.scoring.overall.weights"), diagnostics(result))
        }
        assertFalse(tmp.resolve(".shamash/baseline/asm-baseline.json").exists())
    }

    @Test
    fun `obsolete overall weight is rejected before scan and baseline creation`(
        @TempDir tmp: Path,
    ) {
        val init = runCli("init", "--project", tmp.toString(), "--preset", "reference")
        assertEquals(0, init.exitCode, diagnostics(init))

        val config = tmp.resolve("shamash/configs/asm.yml")
        val original = config.readText(StandardCharsets.UTF_8).replace("\r\n", "\n")
        val expected = "    overall:\n      enabled: true\n      weights: null"
        assertTrue(expected in original)
        val legacy =
            "    overall:\n      enabled: true\n      weights:\n" +
                "        cycles: 0.3\n" +
                "        dependencyDensity: 0.2\n" +
                "        layeringViolations: 0.0\n" +
                "        godClassPrevalence: 0.15\n" +
                "        externalCoupling: 0.1"
        Files.writeString(config, original.replace(expected, legacy), StandardCharsets.UTF_8)

        for (command in listOf(arrayOf("validate"), arrayOf("scan"), arrayOf("baseline", "create"))) {
            val result = runCli(*command, "--project", tmp.toString())
            assertEquals(2, result.exitCode, diagnostics(result))
            assertTrue(
                result.stderr.contains("analysis.scoring.overall.weights.layeringViolations"),
                diagnostics(result),
            )
        }
        assertFalse(tmp.resolve(".shamash/baseline/asm-baseline.json").exists())
    }

    @Test
    fun `malformed config is a configuration error`(
        @TempDir tmp: Path,
    ) {
        val config = tmp.resolve("bad.yml")
        Files.writeString(config, "version: [", StandardCharsets.UTF_8)

        val scan = runCli("scan", "--project", tmp.toString(), "--config", config.fileName.toString())
        assertEquals(2, scan.exitCode, diagnostics(scan))

        val validate = runCli("validate", "--project", tmp.toString(), "--config", config.fileName.toString())
        assertEquals(2, validate.exitCode, diagnostics(validate))
    }

    @Test
    fun `invalid scan options fail before project work`() {
        val badFail = runCli("scan", "--fail-on", "BAD")
        assertEquals(2, badFail.exitCode)
        assertTrue(badFail.stderr.contains("Unknown fail-on severity"))

        val badScope = runCli("scan", "--scope", "BAD")
        assertEquals(2, badScope.exitCode)
        assertTrue(badScope.stderr.contains("Unknown --scope: 'BAD' (expected: PROJECT_ONLY|ALL_SOURCES)"), diagnostics(badScope))

        val badLimit = runCli("scan", "--max-classes", "0")
        assertEquals(2, badLimit.exitCode)
        assertTrue(badLimit.stderr.contains("Invalid --max-classes"))
    }

    @Test
    fun `registry list keeps built in provider discoverable`() {
        val r = runCli("registry", "list")
        assertEquals(0, r.exitCode, diagnostics(r))
        assertTrue((r.stdout + r.stderr).contains("default", ignoreCase = true))
    }

    @Test
    fun `scan with unknown registry exits two with actionable guidance`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "com.example.App", "package com.example; public class App {}")
        assertEquals(0, runCli("init", "--project", tmp.toString()).exitCode)

        val r = runCli("scan", "--project", tmp.toString(), "--registry", "does-not-exist")
        assertEquals(2, r.exitCode, diagnostics(r))
        val text = r.stderr + "\n" + r.stdout
        assertTrue(text.contains("Unknown registry", ignoreCase = true))
        assertTrue(text.contains("default", ignoreCase = true))
        assertTrue(text.contains("registry list", ignoreCase = true))
    }

    @Test
    fun `verbose scan reports applied runtime overrides`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "com.example.App", "package com.example; public class App {}")
        assertEquals(0, runCli("init", "--project", tmp.toString()).exitCode)

        val r =
            runCli(
                "scan",
                "--project",
                tmp.toString(),
                "--scope",
                "ALL_SOURCES",
                "--max-classes",
                "1",
                "--verbose",
                "--fail-on",
                "NONE",
            )
        assertEquals(0, r.exitCode, diagnostics(r))
        assertTrue(r.stdout.contains("Overrides"))
        assertTrue(r.stdout.contains("ALL_SOURCES") || r.stdout.contains("maxClasses=1"))
    }

    @Test
    fun `build detector uses wrappers when present and system tools otherwise`(
        @TempDir tmp: Path,
    ) {
        val windows = System.getProperty("os.name").lowercase().contains("win")
        val gradleWrapper = if (windows) "gradlew.bat" else "gradlew"
        val mavenWrapper = if (windows) "mvnw.cmd" else "mvnw"

        Files.writeString(tmp.resolve("build.gradle.kts"), "", StandardCharsets.UTF_8)
        assertEquals(BuildHint("Gradle", "gradle classes"), ProjectBuildDetector.detect(tmp))
        Files.delete(tmp.resolve("build.gradle.kts"))
        Files.writeString(tmp.resolve("settings.gradle.kts"), "", StandardCharsets.UTF_8)
        assertEquals(BuildHint("Gradle", "gradle classes"), ProjectBuildDetector.detect(tmp))
        Files.delete(tmp.resolve("settings.gradle.kts"))
        Files.writeString(tmp.resolve("build.gradle.kts"), "", StandardCharsets.UTF_8)
        Files.writeString(tmp.resolve(gradleWrapper), "", StandardCharsets.UTF_8)
        assertEquals(
            BuildHint("Gradle", if (windows) ".\\gradlew.bat classes" else "./gradlew classes"),
            ProjectBuildDetector.detect(tmp),
        )

        Files.delete(tmp.resolve(gradleWrapper))
        Files.delete(tmp.resolve("build.gradle.kts"))
        Files.writeString(tmp.resolve("pom.xml"), "<project/>", StandardCharsets.UTF_8)
        assertEquals(BuildHint("Maven", "mvn package"), ProjectBuildDetector.detect(tmp))
        Files.writeString(tmp.resolve(mavenWrapper), "", StandardCharsets.UTF_8)
        assertEquals(
            BuildHint("Maven", if (windows) ".\\mvnw.cmd package" else "./mvnw package"),
            ProjectBuildDetector.detect(tmp),
        )
    }

    @Test
    fun `validate scan and baseline use the selected custom registry`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "App", "public class App {}")
        writeConfig(tmp, customRegistryConfig())
        val options = arrayOf("--project", tmp.toString(), "--registry", "test-custom")

        val validation = runCli("validate", *options)
        assertEquals(0, validation.exitCode, diagnostics(validation))
        val scan = runCli("scan", *options, "--fail-on", "NONE")
        assertEquals(0, scan.exitCode, diagnostics(scan))
        assertTrue(scan.stdout.contains("Custom registry executed"), diagnostics(scan))
        val baseline = runCli("baseline", "create", *options)
        assertEquals(0, baseline.exitCode, diagnostics(baseline))
        assertTrue(tmp.resolve(".shamash/baseline/asm-baseline.json").exists())
        val verified = runCli("scan", *options)
        assertEquals(0, verified.exitCode, diagnostics(verified))
        assertFalse(verified.stdout.contains("Custom registry executed"), diagnostics(verified))
    }

    @Test
    fun `custom parameter errors stop all commands before writing a baseline`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "App", "public class App {}")
        val yaml = customRegistryConfig().replace("token: accepted", "token: rejected")
        writeConfig(tmp, yaml)
        for (command in listOf(arrayOf("validate"), arrayOf("scan"), arrayOf("baseline", "create"))) {
            val result = runCli(*command, "--project", tmp.toString(), "--registry", "test-custom")
            assertEquals(2, result.exitCode, diagnostics(result))
            assertTrue(result.stderr.contains("params.token"), diagnostics(result))
        }
        assertFalse(tmp.resolve(".shamash/baseline/asm-baseline.json").exists())
        assertEquals(yaml, tmp.resolve("shamash/configs/asm.yml").readText())
    }

    @Test
    fun `unknown and broken registries fail consistently in every command`(
        @TempDir tmp: Path,
    ) {
        writeConfig(tmp, discoveryLikeConfig(1))
        for (registry in listOf("not-installed", "test-broken")) {
            for (command in listOf(arrayOf("validate"), arrayOf("scan"), arrayOf("baseline", "create"))) {
                val result = runCli(*command, "--project", tmp.toString(), "--registry", registry)
                assertEquals(2, result.exitCode, diagnostics(result))
                assertTrue(result.stderr.contains(registry), diagnostics(result))
            }
        }
        assertFalse(tmp.resolve(".shamash/baseline/asm-baseline.json").exists())
    }

    @Test
    fun `configuration warnings permit complete scans and baseline creation`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "App", "public class App {}")
        writeConfig(tmp, customRegistryConfig().replace("unknownRule: ERROR", "unknownRule: WARN"))
        for (command in listOf(arrayOf("validate"), arrayOf("scan"), arrayOf("baseline", "create"))) {
            val result = runCli(*command, "--project", tmp.toString())
            assertEquals(0, result.exitCode, diagnostics(result))
            assertTrue(result.stderr.contains("WARNING"), diagnostics(result))
        }
        assertTrue(tmp.resolve(".shamash/baseline/asm-baseline.json").exists())
    }

    @Test
    fun `truncated configured and discovery scans fail regardless of finding threshold`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "App", "public class App {}")
        compileJava(tmp, "Other", "public class Other {}")
        for (configured in listOf(false, true)) {
            if (configured) writeConfig(tmp, discoveryLikeConfig(10))
            val result = runCli("scan", "--project", tmp.toString(), "--max-classes", "1", "--fail-on", "NONE")
            assertEquals(3, result.exitCode, diagnostics(result))
            assertTrue(result.stderr.contains("Scan incomplete"), diagnostics(result))
            assertFalse(result.stdout.contains("No architecture issues found."), diagnostics(result))
        }
    }

    @Test
    fun `fact extraction failures cannot produce a successful CLI exit`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "App", "public class App {}")
        Files.write(tmp.resolve("build/classes/java/main/Broken.class"), byteArrayOf(1, 2, 3))
        writeConfig(tmp, discoveryLikeConfig(10))

        val result = runCli("scan", "--project", tmp.toString(), "--fail-on", "NONE")

        assertEquals(3, result.exitCode, diagnostics(result))
        assertTrue(result.stderr.contains("Facts errors"), diagnostics(result))
        assertFalse(result.stdout.contains("No architecture issues found."), diagnostics(result))
    }

    @Test
    fun `incomplete scans preserve reports while complete violations publish and exit four`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "App", "public class App { public void invoke() {} }")
        val config =
            discoveryLikeConfig(0).replace(
                "enabled: false, outputDir: \".shamash/out/asm\", formats: [JSON], overwrite: true",
                "enabled: true, outputDir: \".shamash/out/asm\", formats: [JSON, SARIF, HTML, XML], overwrite: true",
            )
        writeConfig(tmp, config)
        val output = tmp.resolve(".shamash/out/asm")
        Files.createDirectories(output)
        val json = output.resolve("shamash-report.json")
        Files.writeString(json, "existing report")
        Files.writeString(output.resolve("notes.txt"), "sentinel")
        val baseline = tmp.resolve(".shamash/baseline/asm-baseline.json")
        Files.createDirectories(baseline.parent)
        Files.writeString(baseline, "unchanged baseline")

        val malformed = tmp.resolve("build/classes/java/main/Corrupt.class")
        Files.write(malformed, byteArrayOf(1, 2, 3))
        val incomplete = runCli("scan", "--project", tmp.toString(), "--fail-on", "WARNING")
        assertEquals(3, incomplete.exitCode, diagnostics(incomplete))
        assertTrue(incomplete.stderr.contains("Facts errors"), diagnostics(incomplete))
        assertEquals("existing report", Files.readString(json))
        assertFalse(Files.exists(output.resolve("shamash-report.sarif.json")))
        assertEquals("unchanged baseline", Files.readString(baseline))

        Files.delete(malformed)
        val violating = runCli("scan", "--project", tmp.toString(), "--fail-on", "WARNING")
        assertEquals(4, violating.exitCode, diagnostics(violating))
        assertTrue(Files.readString(json).contains("invoke") || Files.readString(json).contains("maxMethodsPerClass"))
        for (file in listOf("shamash-report.sarif.json", "shamash-report.html", "shamash-report.xml")) {
            assertTrue(Files.isRegularFile(output.resolve(file)), file)
        }
        assertEquals("sentinel", Files.readString(output.resolve("notes.txt")))
        assertEquals("unchanged baseline", Files.readString(baseline))

        compileJava(tmp, "Other", "public class Other {}")
        val saved = Files.readAllBytes(json)
        val truncated =
            runCli("scan", "--project", tmp.toString(), "--max-classes", "1", "--fail-on", "NONE")
        assertEquals(3, truncated.exitCode, diagnostics(truncated))
        assertContentEquals(saved, Files.readAllBytes(json))
        assertEquals("unchanged baseline", Files.readString(baseline))
    }

    @Test
    fun `report publication failures return runtime error without changing user files`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "App", "public class App { public void invoke() {} }")
        val yaml =
            discoveryLikeConfig(0).replace(
                "enabled: false, outputDir: \".shamash/out/asm\", formats: [JSON], overwrite: true",
                "enabled: true, outputDir: \".shamash/out/asm\", formats: [JSON, SARIF], overwrite: true",
            )
        writeConfig(tmp, yaml)
        val blocked = tmp.resolve(".shamash/out/asm")
        Files.createDirectories(blocked.parent)
        Files.writeString(blocked, "unrelated file")
        val result = runCli("scan", "--project", tmp.toString(), "--fail-on", "NONE")
        assertEquals(3, result.exitCode, diagnostics(result))
        assertTrue(result.stderr.contains("Export failed"), diagnostics(result))
        assertEquals("unrelated file", Files.readString(blocked))
        assertFalse(Files.exists(tmp.resolve(".shamash/out/asm/shamash-report.json")))
    }

    @Test
    fun `incomplete baseline creation preserves existing baseline and config`(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "App", "public class App {}")
        compileJava(tmp, "Other", "public class Other {}")
        val yaml = discoveryLikeConfig(10).replace("maxClasses: 50000", "maxClasses: 1")
        writeConfig(tmp, yaml)
        val baseline = tmp.resolve(".shamash/baseline/asm-baseline.json")
        Files.createDirectories(baseline.parent)
        Files.writeString(baseline, "existing baseline")

        val result = runCli("baseline", "create", "--project", tmp.toString(), "--force")

        assertEquals(3, result.exitCode, diagnostics(result))
        assertEquals("existing baseline", baseline.readText())
        assertEquals(yaml, tmp.resolve("shamash/configs/asm.yml").readText())
    }

    @Test
    fun `shipped method-count example has matching CLI success violation and config exits`(
        @TempDir tmp: Path,
    ) {
        val root =
            generateSequence(Path.of("").toAbsolutePath().normalize()) { it.parent }
                .first { Files.isRegularFile(it.resolve("settings.gradle.kts")) }
        val config = Files.readString(root.resolve("docs/asm/schema/v1/examples/08_metrics_max_methods_per_class.yml"))
        writeConfig(tmp, config)

        val invalid = config.replace("maxMethods: 80", "max: 80")
        writeConfig(tmp, invalid)
        val rejected = runCli("validate", "--project", tmp.toString())
        assertEquals(2, rejected.exitCode, diagnostics(rejected))
        writeConfig(tmp, config)

        compileJava(tmp, "demo.Busy", "package demo; public class Busy { void ok() {} }")
        val clean = runCli("scan", "--project", tmp.toString(), "--fail-on", "WARNING")
        assertEquals(0, clean.exitCode, diagnostics(clean))

        val methods = (0..80).joinToString(" ") { "public void m$it() {}" }
        compileJava(tmp, "demo.Busy", "package demo; public class Busy { $methods }")
        val violating = runCli("scan", "--project", tmp.toString(), "--fail-on", "WARNING")
        assertEquals(4, violating.exitCode, diagnostics(violating))
        assertTrue(
            violating.stdout.contains("maxMethodsPerClass") || violating.stderr.contains("maxMethodsPerClass"),
            diagnostics(violating),
        )
    }

    @Test
    fun cliAcceptsExplicitConfigPathsAndReadsAnalysisSidecars(
        @TempDir tmp: Path,
    ) {
        val configPath = tmp.resolve("config/custom.yml")
        val init = runCli("init", "--project", tmp.toString(), "--path", "config/custom.yml", "--preset", "default")
        assertEquals(0, init.exitCode, diagnostics(init))
        val yaml =
            Files.readString(configPath).replace(
                "overwrite: true }",
                "overwrite: true, artifacts: {analysis: {enabled: true, graphs: true, hotspots: true, scoring: false}} }",
            )
        Files.writeString(configPath, yaml)
        val validate = runCli("validate", "--project", tmp.toString(), "--config", "config/custom.yml")
        assertEquals(0, validate.exitCode, diagnostics(validate))
        compileJava(tmp, "demo.Busy", "package demo; public class Busy { private int unused; public void work() {} }")
        val scan =
            runCli(
                "scan",
                "--project",
                tmp.toString(),
                "--config",
                configPath.toString(),
                "--print-analysis-summary",
                "--scope",
                "ALL_SOURCES",
                "--follow-symlinks",
                "true",
                "--fail-on",
                "none",
                "--verbose",
            )
        assertEquals(0, scan.exitCode, diagnostics(scan))
        assertTrue(scan.stdout.contains("Graphs"), diagnostics(scan))
        assertTrue(scan.stdout.contains("Hotspots     : packages"), diagnostics(scan))
        assertTrue(scan.stdout.contains("ALL_SOURCES"), diagnostics(scan))
        val analysis = runCli("analysis", "--dir", tmp.resolve(".shamash/out/asm").toString(), "--top", "1")
        assertEquals(0, analysis.exitCode, diagnostics(analysis))
        assertTrue(analysis.stdout.contains("demo.Busy"), diagnostics(analysis))
        assertTrue(analysis.stdout.contains("Graphs"), diagnostics(analysis))
        val absent = runCli("analysis", "--dir", tmp.resolve("missing").toString())
        assertEquals(3, absent.exitCode, diagnostics(absent))
        assertTrue(absent.stderr.contains("No analysis artifacts"), diagnostics(absent))
    }

    @Test
    fun findingThresholdRespectsSeverityAndAliases(
        @TempDir tmp: Path,
    ) {
        compileJava(
            tmp,
            "demo.Busy",
            "package demo; public class Busy { public void one() {} public void two() {} public void three() {} }",
        )
        val base = discoveryLikeConfig(1)
        for ((severity, threshold, expected) in listOf(
            Triple("WARNING", "ERROR", 0),
            Triple("WARNING", "warn", 4),
            Triple("WARNING", "INFO", 4),
            Triple("WARNING", "NONE", 0),
            Triple("INFO", "WARNING", 0),
            Triple("INFO", "INFO", 4),
            Triple("ERROR", "err", 4),
        )) {
            writeConfig(tmp, base.replace("severity: WARNING", "severity: " + severity))
            val result =
                runCli(
                    "scan",
                    "--project",
                    tmp.toString(),
                    "--fail-on",
                    threshold,
                    "--all-findings",
                    "--print-analysis-summary",
                )
            assertEquals(expected, result.exitCode, diagnostics(result))
            assertTrue(result.stdout.contains("metrics.maxMethodsPerClass"), diagnostics(result))
            assertTrue(result.stdout.contains("Analysis: (none)"), diagnostics(result))
        }
    }

    @Test
    fun invalidPresetAndBaselineActionNeverModifyProject(
        @TempDir tmp: Path,
    ) {
        val preset = runCli("init", "--project", tmp.toString(), "--preset", "unknown")
        assertEquals(2, preset.exitCode, diagnostics(preset))
        assertTrue(preset.stderr.contains("Unknown preset"), diagnostics(preset))
        val action = runCli("baseline", "verify", "--project", tmp.toString())
        assertEquals(2, action.exitCode, diagnostics(action))
        assertTrue(action.stderr.contains("Unknown baseline action"), diagnostics(action))
        val noConfig = runCli("baseline", "create", "--project", tmp.toString())
        assertEquals(2, noConfig.exitCode, diagnostics(noConfig))
        assertTrue(noConfig.stderr.contains("No Shamash config found"), diagnostics(noConfig))
        assertTrue(Files.list(tmp).use { it.findAny().isEmpty })
        val directory = Files.createDirectory(tmp.resolve("blocked"))
        val blocked = runCli("init", "--project", tmp.toString(), "--path", directory.toString(), "--force")
        assertEquals(3, blocked.exitCode, diagnostics(blocked))
        assertTrue(blocked.stderr.contains("Failed to write config"), diagnostics(blocked))
        assertTrue(Files.isDirectory(directory))
    }

    @Test
    fun scanRejectsInvalidOverridesAndAcceptsDocumentedFactsFormats(
        @TempDir tmp: Path,
    ) {
        val invalid =
            listOf(
                listOf("--follow-symlinks", "maybe") to "--follow-symlinks",
                listOf("--max-jar-bytes", "0") to "--max-jar-bytes",
                listOf("--max-class-bytes", "-1") to "--max-class-bytes",
                listOf("--export-facts", "--facts-format", "bad") to "--facts-format",
            )
        for ((args, expected) in invalid) {
            val result = runCli("scan", "--project", tmp.toString(), *args.toTypedArray())
            assertEquals(2, result.exitCode, diagnostics(result))
            assertTrue(result.stderr.contains(expected), diagnostics(result))
        }

        compileJava(tmp, "demo.App", "package demo; public class App {}")
        assertEquals(0, runCli("init", "--project", tmp.toString()).exitCode)
        val formats = listOf("JSON" to "facts.json", "JSONL" to "facts.jsonl.gz", "JSONL.GZ" to "facts.jsonl.gz")
        for ((format, name) in formats) {
            val result =
                runCli(
                    "scan",
                    "--project",
                    tmp.toString(),
                    "--scope",
                    "PROJECT_WITH_EXTERNAL_BUCKETS",
                    "--follow-symlinks",
                    "false",
                    "--export-facts",
                    "--facts-format",
                    format,
                    "--fail-on",
                    "NONE",
                )
            assertEquals(0, result.exitCode, diagnostics(result))
            assertTrue(Files.isRegularFile(tmp.resolve(".shamash/out/asm/$name")), diagnostics(result))
            assertTrue(
                result.stderr.contains("--scope PROJECT_WITH_EXTERNAL_BUCKETS is deprecated and reads the same classes as PROJECT_ONLY."),
                diagnostics(result),
            )
        }
        val current = runCli("scan", "--project", tmp.toString(), "--scope", "PROJECT_ONLY", "--fail-on", "NONE")
        assertEquals(0, current.exitCode, diagnostics(current))
        assertFalse(current.stderr.contains("deprecated"), diagnostics(current))
    }

    @Test
    fun configuredScanCapsDefaultFindingsButAllowsCompleteOutput(
        @TempDir tmp: Path,
    ) {
        for (i in 1..22) {
            compileJava(tmp, "demo.Busy$i", "package demo; public class Busy$i { void a() {} void b() {} }")
        }
        writeConfig(tmp, discoveryLikeConfig(1))
        val capped = runCli("scan", "--project", tmp.toString(), "--fail-on", "NONE")
        val full = runCli("scan", "--project", tmp.toString(), "--fail-on", "NONE", "--print-findings")
        assertEquals(0, capped.exitCode, diagnostics(capped))
        assertEquals(0, full.exitCode, diagnostics(full))
        assertTrue(capped.stdout.contains("22 architecture issues"), diagnostics(capped))
        assertEquals(20, capped.stdout.lineSequence().count { it.contains("metrics.maxMethodsPerClass") })
        assertEquals(22, full.stdout.lineSequence().count { it.contains("metrics.maxMethodsPerClass") })
    }

    @Test
    fun explicitConfigSupportsDiscoveryOverridesAndRejectsEmptyBaseline(
        @TempDir tmp: Path,
    ) {
        val config = tmp.resolve("custom.yml")
        assertEquals(0, runCli("init", "--project", tmp.toString(), "--path", config.toString()).exitCode)
        val before = Files.readString(config)
        val empty = runCli("baseline", "create", "--project", tmp.toString(), "--config", config.toString())
        assertEquals(2, empty.exitCode, diagnostics(empty))
        assertEquals(before, Files.readString(config))

        compileJava(tmp, "App", "public class App {}")
        val result =
            runCli(
                "scan",
                "--project",
                tmp.toString(),
                "--config",
                config.toString(),
                "--scope",
                "ALL_SOURCES",
                "--verbose",
                "--print-analysis-summary",
                "--export-facts",
                "--fail-on",
                "NONE",
            )
        assertEquals(0, result.exitCode, diagnostics(result))
        assertTrue(result.stdout.contains("scope=ALL_SOURCES"), diagnostics(result))
        assertTrue(result.stdout.contains("Graphs"), diagnostics(result))
        assertTrue(result.stdout.contains("Hotspots"), diagnostics(result))
        assertEquals(before, Files.readString(config))
    }

    @Test
    fun registryActionAndReferenceAliasHaveStableExitCodes() {
        val invalid = runCli("registry", "invalid")
        assertEquals(2, invalid.exitCode, diagnostics(invalid))
        val reference = runCli("init", "--stdout", "--preset", "reference")
        val full = runCli("init", "--stdout", "--preset", "full")
        assertEquals(0, reference.exitCode, diagnostics(reference))
        assertEquals(0, full.exitCode, diagnostics(full))
        assertEquals(reference.stdout, full.stdout)
    }

    @Test
    fun groovyBuildFilesProvideGradleHintsWithoutWrappers(
        @TempDir tmp: Path,
    ) {
        for (name in listOf("build.gradle", "settings.gradle")) {
            val file = Files.writeString(tmp.resolve(name), "")
            assertEquals(BuildHint("Gradle", "gradle classes"), ProjectBuildDetector.detect(tmp))
            Files.delete(file)
        }
        assertEquals(null, ProjectBuildDetector.detect(tmp))
    }

    @Test
    fun verboseIncompleteScanPrintsFactDiagnosticsAndDoesNotClaimSuccess(
        @TempDir tmp: Path,
    ) {
        compileJava(tmp, "demo.App", "package demo; public class App {}")
        writeConfig(tmp, discoveryLikeConfig(100))
        Files.write(tmp.resolve("build/classes/java/main/Broken.class"), byteArrayOf(1, 2, 3))
        val result = runCli("scan", "--project", tmp.toString(), "--verbose", "--fail-on", "NONE")
        assertEquals(3, result.exitCode, diagnostics(result))
        assertTrue(result.stderr.contains("Facts errors:"), diagnostics(result))
        assertTrue(result.stderr.contains("Broken.class"), diagnostics(result))
        assertTrue(result.stdout.contains("No findings in the incomplete analysis."), diagnostics(result))
        assertFalse(result.stdout.contains("No architecture issues found."), diagnostics(result))
    }

    @Test
    fun relativeConfigAliasesAndFailedWritesDoNotDamageProject(
        @TempDir tmp: Path,
    ) {
        val init = runCli("init", "--project", tmp.toString(), "--path", "custom.yml", "--preset", "default")
        assertEquals(0, init.exitCode, diagnostics(init))
        val config = tmp.resolve("custom.yml")
        val original = Files.readString(config)
        val valid = runCli("validate", "--project", tmp.toString(), "--config", "custom.yml", "--registry", " default ")
        assertEquals(0, valid.exitCode, diagnostics(valid))
        val blocked = Files.writeString(tmp.resolve("blocked"), "keep")
        val failed = runCli("init", "--project", tmp.toString(), "--path", "blocked/config.yml")
        assertEquals(3, failed.exitCode, diagnostics(failed))
        assertTrue(failed.stderr.contains("Failed to write config"), diagnostics(failed))
        assertEquals("keep", Files.readString(blocked))

        val missing = runCli("baseline", "create", "--project", tmp.toString(), "--config", "missing.yml")
        assertEquals(2, missing.exitCode, diagnostics(missing))
        assertTrue(missing.stderr.contains("No Shamash config found"), diagnostics(missing))
        Files.writeString(config, "version: [")
        val malformed = runCli("baseline", "create", "--project", tmp.toString(), "--config", "custom.yml")
        assertEquals(2, malformed.exitCode, diagnostics(malformed))
        assertTrue(malformed.stderr.contains("Failed to parse YAML"), diagnostics(malformed))
        assertEquals("version: [", Files.readString(config))
        Files.writeString(config, original)

        compileJava(tmp, "App", "public class App {}")
        val variants =
            listOf(
                listOf("--scope", " ", "--follow-symlinks", " ", "--registry", " ", "--facts-format", "INVALID"),
                listOf("--scope", " project_only ", "--follow-symlinks", " TRUE ", "--export-facts", "--facts-format", " "),
                listOf("--export-facts", "--facts-format", "JSONL_GZ"),
                listOf("--include-facts", "--print-analysis-summary", "--verbose"),
            )
        val factsPath = tmp.resolve(".shamash/out/asm/facts.jsonl.gz")
        for (args in variants) {
            val result = runCli("scan", "--project", tmp.toString(), "--config", "custom.yml", "--fail-on", "NONE", *args.toTypedArray())
            assertEquals(0, result.exitCode, diagnostics(result))
            assertTrue(result.stdout.contains("1 class scanned"), diagnostics(result))
            assertEquals(original, Files.readString(config))
            if ("--export-facts" in args) {
                assertTrue(Files.isRegularFile(factsPath), diagnostics(result))
                val facts = runCli("facts", "--path", factsPath.toString())
                assertEquals(0, facts.exitCode, diagnostics(facts))
                assertTrue(facts.stdout.contains("Classes     : 1"), diagnostics(facts))
            } else {
                assertFalse(Files.exists(factsPath), diagnostics(result))
            }
        }
    }

    private fun customRegistryConfig(): String =
        discoveryLikeConfig(1)
            .replace("type: metrics, name: maxMethodsPerClass", "type: test, name: requiredParam")
            .replace("maxMethods: 1", "token: accepted")

    @Test
    fun `CI distinguishes discovery from a configured threshold failure on the same classes`(
        @TempDir root: Path,
    ) {
        compileJava(root, "app.Many", "package app; public class Many { public void a() {} public void b() {} }")
        val report = root.resolve("summary.md")
        val env = mapOf("GITHUB_ACTIONS" to "true", "GITHUB_STEP_SUMMARY" to report.toString())
        val args = arrayOf("scan", "--project", root.toString(), "--fail-on", "WARNING")
        val noPolicy = CliTestProcess.runWithEnvironment(env, *args, "--require-config")
        assertEquals(2, noPolicy.exitCode, diagnostics(noPolicy))
        assertTrue(report.readText().contains("No Shamash policy found"))
        Files.writeString(report, "")
        val first = CliTestProcess.runWithEnvironment(env, *args)
        assertEquals(0, first.exitCode, diagnostics(first))
        assertTrue(Files.readString(report).contains("Discovery only"))
        assertFalse(Files.exists(root.resolve(".shamash")))
        Files.writeString(report, "")
        writeConfig(root, discoveryLikeConfig(1).replace("export: { enabled: false", "export: { enabled: true"))
        val enforced = CliTestProcess.runWithEnvironment(env, *args, "--require-config")
        assertEquals(4, enforced.exitCode, diagnostics(enforced))
        assertTrue(enforced.stderr.contains("--fail-on WARNING"))
        val summary = Files.readString(report)
        assertTrue(summary.contains("Failure threshold: **WARNING**"))
        assertTrue(summary.contains("app.Many"))
        assertTrue(summary.contains("maxMethodsPerClass"))
        assertTrue(summary.contains("Reports on the runner"))

        Files.writeString(report, "")
        Files.write(root.resolve("build/classes/java/main/Corrupt.class"), byteArrayOf(1, 2, 3))
        val partial = CliTestProcess.runWithEnvironment(env, *args)
        assertEquals(3, partial.exitCode, diagnostics(partial))
        assertTrue(Files.readString(report).contains("Check incomplete"))
        assertTrue(Files.readString(report).contains("Corrupt.class"))

        Files.writeString(report, "")
        writeConfig(root, "version: 999\n")
        val invalid = CliTestProcess.runWithEnvironment(env, *args)
        assertEquals(2, invalid.exitCode, diagnostics(invalid))
        assertTrue(Files.readString(report).contains("Diagnostics"))
        Files.writeString(report, "")
        val missing = CliTestProcess.runWithEnvironment(env, *args, "--config", "missing.yml")
        assertEquals(2, missing.exitCode, diagnostics(missing))
        assertTrue(Files.readString(report).contains("Failed to read/validate config"))
    }

    private fun diagnostics(r: CliTestProcess.Result) = "stderr:\n${r.stderr}\nstdout:\n${r.stdout}"

    private fun runCli(vararg args: String): CliTestProcess.Result = CliTestProcess.run(*args)

    private fun compileJava(
        tmp: Path,
        fqcn: String,
        source: String,
    ) {
        val compiler = javax.tools.ToolProvider.getSystemJavaCompiler() ?: error("JDK compiler unavailable")
        val output = tmp.resolve("build/classes/java/main")
        Files.createDirectories(output)
        val parts = fqcn.split('.')
        val file = tmp.resolve("srcgen/${parts.dropLast(1).joinToString("/")}/${parts.last()}.java")
        Files.createDirectories(file.parent)
        Files.writeString(file, source, StandardCharsets.UTF_8)
        assertEquals(0, compiler.run(null, null, null, "-d", output.toString(), file.toString()))
    }

    private fun writeConfig(
        tmp: Path,
        yaml: String,
    ) {
        val path = tmp.resolve("shamash/configs/asm.yml")
        Files.createDirectories(path.parent)
        Files.writeString(path, yaml, StandardCharsets.UTF_8)
    }

    private fun discoveryLikeConfig(maxMethods: Int): String =
        """
        version: 1
        project:
          bytecode:
            roots: ["."]
            outputsGlobs: { include: ["**/build/classes/**"], exclude: ["**/test/**"] }
            jarGlobs: { include: ["**/build/libs/*.jar"], exclude: [] }
          scan: { scope: PROJECT_ONLY, followSymlinks: false, maxClasses: 50000, maxJarBytes: null, maxClassBytes: null }
          validation: { unknownRule: ERROR }
        roles: {}
        analysis:
          graphs: { enabled: false, granularity: PACKAGE, includeExternalBuckets: false }
          hotspots: { enabled: false, topN: 10, includeExternal: false }
          scoring:
            enabled: false
            model: V1
            godClass: { enabled: false, weights: null, thresholds: null }
            overall: { enabled: false, weights: null, thresholds: null }
        rules:
          - { type: metrics, name: maxMethodsPerClass, roles: null, enabled: true, severity: WARNING,
              params: { maxMethods: $maxMethods } }
        exceptions: []
        baseline:
          mode: NONE
          path: ".shamash/baseline/asm-baseline.json"
        export: { enabled: false, outputDir: ".shamash/out/asm", formats: [JSON], overwrite: true }
        """.trimIndent()
}
