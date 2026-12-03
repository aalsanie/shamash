/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core

import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.ProjectLayout
import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import io.shamash.asm.core.config.schema.v1.model.BytecodeConfig
import io.shamash.asm.core.config.schema.v1.model.ExportAnalysisArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportFactsArtifactConfig
import io.shamash.asm.core.config.schema.v1.model.ExportFactsFormat
import io.shamash.asm.core.config.schema.v1.model.ExportFormat
import io.shamash.asm.core.config.schema.v1.model.ExportToggleArtifactConfig
import io.shamash.asm.core.config.schema.v1.model.GlobSet
import io.shamash.asm.core.engine.ShamashAsmEngine
import io.shamash.asm.core.facts.query.FactIndex
import io.shamash.asm.core.scan.RunOverrides
import io.shamash.asm.core.scan.RunnerOverrides
import io.shamash.asm.core.scan.ScanOptions
import io.shamash.asm.core.scan.ScanOverrides
import io.shamash.asm.core.scan.ShamashAsmScanRunner
import io.shamash.asm.core.scan.bytecode.BytecodeScanner
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmExecutionMatrixTest {
    @Test
    fun identicalOverridesAreNotReportedAsChanges() =
        withProject { project ->
            val config = writeConfig(project)
            writeClass(project, "App")
            val base = config().project.scan
            val options = ScanOptions(project, configPath = config)
            val runner = ShamashAsmScanRunner()
            val overrides =
                RunOverrides(
                    scan = ScanOverrides(base.scope, base.followSymlinks, base.maxClasses, base.maxJarBytes, base.maxClassBytes),
                    runner = RunnerOverrides(BaselineMode.VERIFY, true),
                )
            for (value in listOf(RunOverrides(), RunOverrides(scan = ScanOverrides()), overrides)) {
                val result = runner.run(options, value)
                assertTrue(result.isSuccess, result.toString())
                assertNull(result.appliedOverrides)
                assertEquals(1, result.classUnits)
            }
            val mixed =
                RunOverrides(
                    scan = ScanOverrides(base.scope, base.followSymlinks, 1, 4096, 1024),
                    runner = RunnerOverrides(BaselineMode.VERIFY, false),
                )
            val changed = runner.run(options, mixed)
            assertTrue(changed.isSuccess, changed.toString())
            assertEquals(
                RunOverrides(
                    ScanOverrides(maxClasses = 1, maxJarBytes = 4096, maxClassBytes = 1024),
                    RunnerOverrides(exportEnabled = false),
                ),
                changed.appliedOverrides,
            )
            assertEquals(yaml(), Files.readString(config))
            val invalidOverrides =
                listOf(
                    ScanOverrides(maxClasses = 0),
                    ScanOverrides(maxJarBytes = -1),
                    ScanOverrides(maxClassBytes = 0),
                )
            for (invalid in invalidOverrides) {
                val result = runner.run(options, RunOverrides(scan = invalid))
                assertFalse(result.isSuccess)
                assertNull(result.engine)
                assertTrue(
                    result.scanErrors
                        .single()
                        .message
                        .contains("must be > 0"),
                )
            }
        }

    @Test
    fun malformedPathsAndUnavailableConfigurationNeverPublish() =
        withProject { project ->
            val runner = ShamashAsmScanRunner()
            val missing = project.resolve("missing.yml")
            val absent = runner.run(ScanOptions(project, configPath = missing))
            assertFalse(absent.isSuccess)
            assertEquals(
                "CONFIG_READ",
                absent.scanErrors
                    .single()
                    .phase.name,
            )
            val config = writeConfig(project)
            val empty = runner.run(ScanOptions(project, configPath = config))
            assertFalse(empty.isSuccess)
            assertEquals(0, empty.classUnits)
            assertNull(empty.engine)
            assertFalse(Files.exists(project.resolve(".shamash")))
            val invalid = yaml().replace("roots: [\".\"]", "roots: [\"bad\\0path\"]")
            Files.writeString(config, invalid)
            val bad = runner.run(ScanOptions(project, configPath = config))
            assertFalse(bad.isSuccess)
            assertNull(bad.engine)
            assertTrue(bad.scanErrors.isNotEmpty() || bad.configErrors.isNotEmpty())
        }

    @Test
    fun jarEntriesAndDirectoryExclusionsRespectOriginAndLimits() =
        withProject { project ->
            val bytes = classBytes("sample/Entry")
            val jars = Files.createDirectories(project.resolve("lib"))
            val first = jars.resolve("accepted.jar")
            JarOutputStream(Files.newOutputStream(first)).use { out ->
                for ((name, data) in listOf(
                    "sample/" to byteArrayOf(),
                    "readme.txt" to byteArrayOf(1),
                    "sample/Entry.class" to bytes,
                    "META-INF/versions/17/sample/Entry.class" to bytes,
                    "sample/Next.class" to classBytes("sample/Next"),
                )) {
                    out.putNextEntry(JarEntry(name))
                    out.write(data)
                    out.closeEntry()
                }
            }
            Files.write(jars.resolve("ignored.jar"), byteArrayOf(1))
            writeClass(project, "Ignored", "build/classes/excluded")
            writeClass(project, "Retained", "build/classes/main")
            Files.writeString(project.resolve("build/classes/main/readme.txt"), "not bytecode")
            val layout =
                BytecodeConfig(
                    roots = listOf(" ", ".", "lib", "missing", project.toString()),
                    outputsGlobs = GlobSet(listOf("build/classes/**"), listOf("**/excluded/**")),
                    jarGlobs = GlobSet(listOf("**/*.jar"), listOf("**/ignored.jar")),
                )
            val scan = config().project.scan
            val result = BytecodeScanner().scan(project, layout, scan)
            assertTrue(result.errors.isEmpty(), result.errors.toString())
            assertEquals(3, result.units.size)
            assertEquals(2, result.origins.size)
            assertTrue(result.units.none { it.originId.contains("excluded") || it.originId.contains("versions") })
            val bounded = BytecodeScanner().scan(project, layout, scan.copy(maxClasses = 2, followSymlinks = true))
            assertTrue(bounded.truncated)
            assertEquals(2, bounded.units.size)
            val tooSmall = BytecodeScanner().scan(project, layout, scan.copy(maxClassBytes = 1))
            assertEquals(3, tooSmall.errors.size)
            assertTrue(tooSmall.units.isEmpty())
            assertFalse(tooSmall.truncated)
            val jarOnly = layout.copy(outputsGlobs = GlobSet(emptyList(), emptyList()))
            val size = BytecodeScanner().scan(project, jarOnly, scan.copy(maxJarBytes = 1))
            assertTrue(size.units.isEmpty())
            assertTrue(
                size.errors
                    .single()
                    .message
                    .contains("maxJarBytes"),
            )
            val withLimit = BytecodeScanner().scan(project, jarOnly, scan.copy(maxClassBytes = 1024))
            assertEquals(2, withLimit.units.size)
            assertTrue(withLimit.errors.isEmpty())
        }

    @Test
    fun individualSidecarFlagsControlOnlyTheirOwnPublication() =
        withProject { project ->
            val base = config()
            val analysis =
                base.analysis.copy(
                    scoring =
                        base.analysis.scoring.copy(
                            enabled = true,
                            godClass =
                                base.analysis.scoring.godClass
                                    .copy(enabled = true),
                            overall =
                                base.analysis.scoring.overall
                                    .copy(enabled = true),
                        ),
                )
            val engine = ShamashAsmEngine()
            val cases =
                listOf(
                    ExportArtifactsConfig(),
                    ExportArtifactsConfig(facts = ExportFactsArtifactConfig(false, ExportFactsFormat.JSON)),
                    ExportArtifactsConfig(roles = ExportToggleArtifactConfig(false)),
                    ExportArtifactsConfig(rulePlan = ExportToggleArtifactConfig(false)),
                    ExportArtifactsConfig(analysis = ExportAnalysisArtifactsConfig(false, true, true, true)),
                    ExportArtifactsConfig(analysis = ExportAnalysisArtifactsConfig(true, false, false, false)),
                    ExportArtifactsConfig(analysis = ExportAnalysisArtifactsConfig(true, true, false, false)),
                    ExportArtifactsConfig(analysis = ExportAnalysisArtifactsConfig(true, false, true, false)),
                    ExportArtifactsConfig(analysis = ExportAnalysisArtifactsConfig(true, false, false, true)),
                )
            for (artifacts in cases) {
                val cfg =
                    base.copy(
                        analysis = analysis,
                        export = base.export.copy(artifacts = artifacts, formats = listOf(ExportFormat.JSON)),
                    )
                val result = engine.analyze(project, "fixture", cfg, FactIndex.empty())
                assertTrue(result.isSuccess, result.errors.toString())
                val export = assertNotNull(result.export)
                val sidecars = artifacts.analysis
                assertNull(export.factsPath)
                assertNull(export.rolesPath)
                assertNull(export.rulePlanPath)
                assertEquals(sidecars?.let { it.enabled && it.graphs } == true, export.analysisGraphsPath != null)
                assertEquals(sidecars?.let { it.enabled && it.hotspots } == true, export.analysisHotspotsPath != null)
                assertEquals(sidecars?.let { it.enabled && it.scoring } == true, export.analysisScoresPath != null)
                for (path in listOfNotNull(export.analysisGraphsPath, export.analysisHotspotsPath, export.analysisScoresPath)) {
                    assertTrue(Files.isRegularFile(path), path.toString())
                }
            }
        }

    @Test
    fun baselinePublicationFailureDoesNotReplaceExistingReport() =
        withProject { project ->
            val cfg = config().copy(rules = emptyList())
            val engine = ShamashAsmEngine()
            val original = engine.analyze(project, "original", cfg, FactIndex.empty(), 1)
            val export = assertNotNull(original.export)
            assertTrue(original.isSuccess, original.errors.toString())
            val originalFiles =
                Files.list(export.outputDir).use { stream ->
                    stream.filter { Files.isRegularFile(it) }.toList().associateWith { Files.readAllBytes(it).toList() }
                }
            assertTrue(originalFiles.isNotEmpty())
            val blocker = Files.writeString(project.resolve("blocked"), "preserve")
            val failing =
                cfg.copy(
                    baseline = cfg.baseline.copy(mode = BaselineMode.GENERATE, path = blocker.resolve("baseline.json").toString()),
                )
            val result = engine.analyze(project, "replacement", failing, FactIndex.empty(), 2)
            assertFalse(result.isSuccess)
            assertTrue(result.errors.any { it.code.name == "BASELINE_FAILED" })
            assertEquals("preserve", Files.readString(blocker))
            for ((path, expected) in originalFiles) assertEquals(expected, Files.readAllBytes(path).toList(), path.toString())
            val disabled = failing.copy(export = failing.export.copy(enabled = false))
            val noExport = engine.analyze(project, "replacement", disabled, FactIndex.empty())
            assertFalse(noExport.isSuccess)
            assertTrue(noExport.errors.any { it.code.name == "BASELINE_FAILED" })
            assertNull(noExport.export)
        }

    private fun writeClass(
        project: Path,
        name: String,
        directory: String = "build/classes/java/main",
    ) {
        val file = project.resolve(directory).resolve("$name.class")
        Files.createDirectories(file.parent)
        Files.write(file, classBytes(name))
    }

    private fun classBytes(name: String): ByteArray =
        ClassWriter(0)
            .apply {
                visit(Opcodes.V17, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null)
                visitEnd()
            }.toByteArray()

    private fun writeConfig(project: Path): Path = Files.writeString(project.resolve("matrix.yml"), yaml())

    private fun yaml(): String =
        requireNotNull(ProjectLayout::class.java.getResourceAsStream(ProjectLayout.STARTER_YML)).reader().use { it.readText() }

    private fun config() = requireNotNull(ConfigValidation.loadAndValidateV1(yaml().reader()).config)

    private fun withProject(action: (Path) -> Unit) {
        val project = Files.createTempDirectory("shamash-execution-matrix")
        try {
            action(project)
        } finally {
            project.toFile().deleteRecursively()
        }
    }
}
