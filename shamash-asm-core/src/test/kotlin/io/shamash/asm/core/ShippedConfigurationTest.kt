/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core

import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.engine.rules.DefaultRuleRegistry
import io.shamash.asm.core.scan.bytecode.BytecodeScanner
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.io.path.isRegularFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShippedConfigurationTest {
    @Test
    fun `all complete ASM examples validate through schema binding semantics and registry`() {
        val files = exampleFiles(repositoryRoot())
        assertEquals(
            (1..18).toList(),
            files.map {
                it.fileName
                    .toString()
                    .substringBefore('_')
                    .toInt()
            },
        )
        val registry = DefaultRuleRegistry.create()
        val invalidExamples = mutableListOf<String>()
        for (file in files) {
            val result = Files.newBufferedReader(file).use { ConfigValidation.loadAndValidateV1(it, registry) }
            if (!result.ok) {
                invalidExamples += "$file: ${result.errors}"
                continue
            }
            val config = assertNotNull(result.config, file.toString())
            assertTrue(config.rules.isNotEmpty(), "$file contains no rule")
            assertTrue(config.rules.any { it.enabled }, "$file contains no enabled rule")
            config.rules.filter { it.enabled }.forEach { rule ->
                assertNotNull(registry.byId("${rule.type}.${rule.name}"), "$file: unimplemented rule ${rule.type}.${rule.name}")
            }
        }
        assertTrue(invalidExamples.isEmpty(), invalidExamples.joinToString("\n"))
    }

    @Test
    fun `shipped ASM presets and application example validate`() {
        val root = repositoryRoot()
        val files = presetFiles(root).plusElement(root.resolve("docs/asm/pit-violation/src/main/resources/shamash/configs/asm.yml"))
        val registry = DefaultRuleRegistry.create()
        for (file in files) {
            assertTrue(file.isRegularFile(), "Missing shipped configuration: $file")
            val result = Files.newBufferedReader(file).use { ConfigValidation.loadAndValidateV1(it, registry) }
            assertTrue(result.ok, "$file: ${result.errors}")
            assertNotNull(result.config, file.toString())
        }
    }

    @Test
    fun `every ASM example and preset reads each class of a built project exactly once`() {
        val root = repositoryRoot()
        val project = Files.createTempDirectory("shamash-shipped-configuration")
        try {
            val built = classBytes("demo/Built")
            val packaged = classBytes("demo/Packaged")
            writeFile(project.resolve("build/classes/java/main/demo/Built.class"), built)
            writeFile(project.resolve("build/classes/java/main/demo/generated/Order.class"), classBytes("demo/generated/Order"))
            writeFile(project.resolve("build/classes/java/main/demo/test/Support.class"), classBytes("demo/test/Support"))
            writeFile(project.resolve("build/classes/java/test/demo/BuiltTest.class"), classBytes("demo/BuiltTest"))
            writeFile(project.resolve("build/classes/kotlin/test/demo/BuiltKtTest.class"), classBytes("demo/BuiltKtTest"))
            writeJar(project.resolve("build/libs/demo.jar"), "demo/Built.class", built)
            writeJar(project.resolve("gradle/wrapper/gradle-wrapper.jar"), "wrapper/Launcher.class", classBytes("wrapper/Launcher"))
            writeFile(project.resolve("target/classes/demo/Packaged.class"), packaged)
            writeFile(project.resolve("target/classes/demo/test/Fixture.class"), classBytes("demo/test/Fixture"))
            writeFile(project.resolve("target/test-classes/demo/PackagedTest.class"), classBytes("demo/PackagedTest"))
            writeJar(project.resolve("target/demo.jar"), "demo/Packaged.class", packaged)
            val registry = DefaultRuleRegistry.create()
            for (file in exampleFiles(root) + presetFiles(root)) {
                val validation = Files.newBufferedReader(file).use { ConfigValidation.loadAndValidateV1(it, registry) }
                val config = assertNotNull(validation.config, "$file: ${validation.errors}")
                val result = BytecodeScanner().scan(project, config.project.bytecode, config.project.scan)
                assertTrue(result.errors.isEmpty(), "$file: ${result.errors}")
                val readsClassDirectories =
                    config.project.bytecode.outputsGlobs.include
                        .isNotEmpty()
                assertEquals(
                    if (readsClassDirectories) {
                        listOf("demo/Built", "demo/Packaged", "demo/generated/Order", "demo/test/Fixture", "demo/test/Support")
                    } else {
                        listOf("demo/Built", "demo/Packaged")
                    },
                    result.units.map { ClassReader(it.bytes).className }.sorted(),
                    file.toString(),
                )
            }
        } finally {
            project.toFile().deleteRecursively()
        }
    }

    @Test
    fun `schema reports the keys that loading requires`() {
        val starter = Files.readString(presetFiles(repositoryRoot()).last())
        val registry = DefaultRuleRegistry.create()
        assertTrue(ConfigValidation.loadAndValidateV1(StringReader(starter), registry).ok)
        val cases =
            listOf(
                Triple("followSymlinks: false, ", "project.scan", "followSymlinks"),
                Triple(", includeExternal: false }", "analysis.hotspots", "includeExternal"),
            )
        for ((fragment, path, key) in cases) {
            val incomplete = starter.replace(fragment, if (fragment.endsWith("}")) " }" else "")
            assertTrue(incomplete != starter, fragment)
            val result = ConfigValidation.loadAndValidateV1(StringReader(incomplete), registry)
            assertTrue(!result.ok, "A policy without $key unexpectedly passed")
            val error = result.errors.single()
            assertEquals(path, error.path)
            assertTrue(error.message.endsWith("required property '$key' not found"), error.message)
        }
        for (optional in listOf("maxClasses: 50000, ", "maxJarBytes: null, ", ", maxClassBytes: null")) {
            val shorter = starter.replace(optional, "")
            assertTrue(shorter != starter, optional)
            assertTrue(ConfigValidation.loadAndValidateV1(StringReader(shorter), registry).ok, optional)
        }
    }

    @Test
    fun `broken schema and outdated graph parameter names remain invalid`() {
        val root = repositoryRoot()
        val file = root.resolve("docs/asm/schema/v1/examples/18_graph_max_cycles.yml")
        val yaml = Files.readString(file)
        val invalidScope = yaml.replace("    severity: WARNING", "    severity: WARNING\n    scope: null")
        val invalidKey = yaml.replace("maxCycles: 0", "max: 0")
        assertTrue(invalidScope != yaml && invalidKey != yaml)
        for (invalid in listOf(invalidScope, invalidKey)) {
            val result = ConfigValidation.loadAndValidateV1(StringReader(invalid), DefaultRuleRegistry.create())
            assertTrue(!result.ok, "Invalid example unexpectedly passed: $invalid")
        }
    }

    @Test
    fun `disabled baseline and export permit omitted optional fields`() {
        val file = repositoryRoot().resolve("docs/asm/schema/v1/examples/08_metrics_max_methods_per_class.yml")
        val yaml = Files.readString(file).replace("\r\n", "\n")
        val withoutFormats = yaml.replace("  formats: [JSON]\n", "")
        assertTrue(withoutFormats != yaml)
        val result = ConfigValidation.loadAndValidateV1(StringReader(withoutFormats), DefaultRuleRegistry.create())
        assertTrue(result.ok, "Disabled features should not require paths or export formats")
        val config = assertNotNull(result.config)
        assertEquals("", config.baseline.path)
        assertEquals("", config.export.outputDir)
        assertTrue(config.export.formats.isEmpty())
    }

    @Test
    fun `enabled baseline and export still require their configuration`() {
        val file = repositoryRoot().resolve("docs/asm/schema/v1/examples/08_metrics_max_methods_per_class.yml")
        val yaml = Files.readString(file)
        val invalid =
            listOf(
                yaml.replace("mode: NONE", "mode: GENERATE"),
                yaml.replace("enabled: false", "enabled: true"),
            )
        assertTrue(invalid.all { it != yaml })
        for (candidate in invalid) {
            val result = ConfigValidation.loadAndValidateV1(StringReader(candidate), DefaultRuleRegistry.create())
            assertTrue(!result.ok, "Enabled feature accepted an incomplete configuration")
        }
    }

    @Test
    fun `jar-only scans are valid but scans without any input patterns are rejected`() {
        val file = repositoryRoot().resolve("docs/asm/pit-violation/src/main/resources/shamash/configs/asm.yml")
        val yaml = Files.readString(file).replace("\r\n", "\n")
        val registry = DefaultRuleRegistry.create()
        val jarOnly = ConfigValidation.loadAndValidateV1(StringReader(yaml), registry)
        assertTrue(jarOnly.ok, "JAR-only scans must be accepted")
        val withoutJar =
            yaml.replace(
                "      include:\n        - \"**/build/libs/*.jar\"",
                "      include: []",
            )
        assertTrue(withoutJar != yaml)
        val empty = ConfigValidation.loadAndValidateV1(StringReader(withoutJar), registry)
        assertTrue(!empty.ok, "Scans with no input patterns must be rejected")
        assertTrue(empty.errors.any { it.path == "project.bytecode.outputsGlobs.include" })
    }

    private fun exampleFiles(root: Path): List<Path> =
        Files.list(root.resolve("docs/asm/schema/v1/examples")).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".yml") }.sorted().toList()
        }

    private fun presetFiles(root: Path): List<Path> =
        listOf("discovery", "reference", "spring", "starter").map {
            root.resolve("shamash-asm-core/src/main/resources/shamash/asm/schema/v1/shamash-asm.$it.yml")
        }

    private fun classBytes(internalName: String): ByteArray =
        ClassWriter(0)
            .apply {
                visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null)
                visitEnd()
            }.toByteArray()

    private fun writeFile(
        path: Path,
        bytes: ByteArray,
    ) {
        Files.createDirectories(path.parent)
        Files.write(path, bytes)
    }

    private fun writeJar(
        path: Path,
        entry: String,
        bytes: ByteArray,
    ) {
        Files.createDirectories(path.parent)
        JarOutputStream(Files.newOutputStream(path)).use { jar ->
            jar.putNextEntry(JarEntry(entry))
            jar.write(bytes)
            jar.closeEntry()
        }
    }

    private fun repositoryRoot(): Path =
        generateSequence(Path.of("").toAbsolutePath().normalize()) { it.parent }
            .firstOrNull { Files.isRegularFile(it.resolve("settings.gradle.kts")) }
            ?: error("Cannot locate project root for shipped configuration tests")
}
