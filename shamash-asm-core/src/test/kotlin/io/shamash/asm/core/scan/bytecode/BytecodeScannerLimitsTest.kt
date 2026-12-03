/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.scan.bytecode

import io.shamash.asm.core.config.schema.v1.model.BytecodeConfig
import io.shamash.asm.core.config.schema.v1.model.GlobSet
import io.shamash.asm.core.config.schema.v1.model.ScanConfig
import io.shamash.asm.core.config.schema.v1.model.ScanScope
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BytecodeScannerLimitsTest {
    @Test
    fun `exact class limit includes default package and ignores resources and empty jars`() {
        withProject { project ->
            write(project, "build/classes/App.class", byteArrayOf(1))
            write(project, "build/classes/readme.txt", byteArrayOf(2))
            jar(project, "lib/resources.jar", "readme.txt" to byteArrayOf(3))

            val result = BytecodeScanner().scan(project, bytecode(), limits(maxClasses = 1))

            assertEquals(listOf("build/classes/App.class"), result.units.map { it.originId })
            assertFalse(result.truncated)
            assertTrue(result.errors.isEmpty(), result.errors.toString())
        }
    }

    @Test
    fun `overlapping roots and nested output directories are scanned once`() {
        withProject { project ->
            write(project, "build/classes/main/com/example/App.class", byteArrayOf(1))
            val config = bytecode().copy(roots = listOf("build/classes/main/com", ".", "build/classes/main"))

            val result = BytecodeScanner().scan(project, config, limits(maxClasses = 1))

            assertEquals(1, result.units.size)
            assertEquals(listOf("build/classes"), result.origins.map { it.stablePath })
            assertFalse(result.truncated)
            assertTrue(result.errors.isEmpty(), result.errors.toString())
        }
    }

    @Test
    fun `jar resources after the final class do not imply truncation`() {
        withProject { project ->
            val path = jar(project, "lib/input.jar", "App.class" to byteArrayOf(1), "last.txt" to byteArrayOf(2))

            val result = BytecodeScanner().scan(project, bytecode(), limits(maxClasses = 1))

            assertEquals(1, result.units.size)
            assertFalse(result.truncated)
            assertTrue(result.errors.isEmpty(), result.errors.toString())
            Files.delete(path)
        }
    }

    @Test
    fun `another jar class marks truncation and closes the jar`() {
        withProject { project ->
            val path =
                jar(
                    project,
                    "lib/input.jar",
                    "App.class" to byteArrayOf(1),
                    "resource.txt" to byteArrayOf(2),
                    "Other.class" to byteArrayOf(3),
                )

            val result = BytecodeScanner().scan(project, bytecode(), limits(maxClasses = 1))

            assertEquals(1, result.units.size)
            assertTrue(result.truncated)
            assertTrue(result.errors.isEmpty(), result.errors.toString())
            Files.delete(path)
        }
    }

    @Test
    fun `excluded output subtrees stay excluded without hiding matching jars`() {
        withProject { project ->
            write(project, "build/classes/main/App.class", byteArrayOf(1))
            write(project, "build/classes/main/generated/deep/Skipped.class", byteArrayOf(2))
            jar(project, "build/classes/main/generated/library.jar", "Library.class" to byteArrayOf(3))
            for (exclude in listOf("**/generated", "**/generated/**")) {
                val config =
                    bytecode().copy(
                        outputsGlobs = GlobSet(include = listOf("build/classes/**"), exclude = listOf(exclude)),
                    )

                val result = BytecodeScanner().scan(project, config, limits(maxClasses = 2))

                assertEquals(
                    listOf("build/classes/main/App.class", "build/classes/main/generated/library.jar!/Library.class"),
                    result.units.map { it.originId },
                )
                assertFalse(result.truncated)
                assertTrue(result.errors.isEmpty(), result.errors.toString())

                val nested = config.copy(roots = listOf("build/classes/main/generated/deep"))
                assertTrue(BytecodeScanner().scan(project, nested, limits()).units.isEmpty())
            }
        }
    }

    @Test
    fun `excluded class files do not consume the class limit`() {
        withProject { project ->
            write(project, "build/classes/App.class", byteArrayOf(1))
            write(project, "build/classes/Generated.class", byteArrayOf(2))
            val config =
                bytecode().copy(
                    outputsGlobs = GlobSet(include = listOf("build/classes/**"), exclude = listOf("**/Generated.class")),
                )

            val result = BytecodeScanner().scan(project, config, limits(maxClasses = 1))

            assertEquals(listOf("build/classes/App.class"), result.units.map { it.originId })
            assertFalse(result.truncated)
            assertTrue(result.errors.isEmpty(), result.errors.toString())
        }
    }

    @Test
    fun `class byte limit accepts the boundary and rejects larger files`() {
        withProject { project ->
            val bytes = ByteArray(16) { it.toByte() }
            write(project, "build/classes/App.class", bytes)
            write(project, "build/classes/Large.class", ByteArray(17))

            val result = BytecodeScanner().scan(project, bytecode(), limits(maxClasses = 1, maxClassBytes = 16))

            assertEquals(listOf("build/classes/App.class"), result.units.map { it.originId })
            assertContentEquals(bytes, result.units.single().bytes)
            assertFalse(result.truncated)
            assertTrue(
                result.errors
                    .single()
                    .message
                    .contains("maxClassBytes=16"),
            )
            assertEquals("build/classes/Large.class", result.errors.single().path)
        }
    }

    @Test
    fun `jar entry limit uses uncompressed size and closes rejected input`() {
        withProject { project ->
            val path = jar(project, "lib/input.jar", "Large.class" to ByteArray(16384))
            val result =
                BytecodeScanner().scan(
                    project,
                    bytecode(),
                    limits(maxJarBytes = Files.size(path).toInt(), maxClassBytes = 16),
                )

            assertTrue(result.units.isEmpty())
            assertFalse(result.truncated)
            assertTrue(
                result.errors
                    .single()
                    .message
                    .contains("maxClassBytes=16"),
            )
            assertEquals("lib/input.jar!/Large.class", result.errors.single().path)
            Files.delete(path)
        }
    }

    @Test
    fun `jar byte limit accepts the boundary and rejects larger containers`() {
        withProject { project ->
            val path = jar(project, "lib/input.jar", "App.class" to byteArrayOf(1))
            val size = Files.size(path).toInt()
            val accepted = BytecodeScanner().scan(project, bytecode(), limits(maxJarBytes = size))
            assertEquals(1, accepted.units.size)
            assertTrue(accepted.errors.isEmpty(), accepted.errors.toString())

            val rejected = BytecodeScanner().scan(project, bytecode(), limits(maxJarBytes = size - 1))
            assertTrue(rejected.units.isEmpty())
            assertTrue(
                rejected.errors
                    .single()
                    .message
                    .contains("maxJarBytes="),
            )
            Files.delete(path)
        }
    }

    @Test
    fun `invalid jars report errors and release their file handles`() {
        withProject { project ->
            val path = write(project, "lib/broken.jar", byteArrayOf(1, 2, 3))
            val result = BytecodeScanner().scan(project, bytecode(), limits())

            assertTrue(result.units.isEmpty())
            assertTrue(
                result.errors
                    .single()
                    .message
                    .contains("Failed to read jar"),
            )
            Files.delete(path)
        }
    }

    @Test
    fun `programmatic scan limits reject nonpositive values`() {
        withProject { project ->
            for (value in listOf(0, -1)) {
                for (config in listOf(limits(maxClasses = value), limits(maxJarBytes = value), limits(maxClassBytes = value))) {
                    assertFailsWith<IllegalArgumentException> { BytecodeScanner().scan(project, bytecode(), config) }
                }
            }
        }
    }

    @Test
    fun `project classes take precedence over external origins at the limit`() {
        withProject { parent ->
            val project = Files.createDirectories(parent.resolve("project"))
            val external = Files.createDirectories(parent.resolve("external/build/classes"))
            write(project, "build/classes/Project.class", byteArrayOf(1))
            write(external, "External.class", byteArrayOf(2))
            val config = bytecode().copy(roots = listOf(external.toString(), "."))

            val result =
                BytecodeScanner().scan(
                    project,
                    config,
                    limits(maxClasses = 1).copy(scope = ScanScope.PROJECT_WITH_EXTERNAL_BUCKETS),
                )

            assertEquals(listOf("build/classes/Project.class"), result.units.map { it.originId })
            assertFalse(result.truncated)
            assertTrue(result.errors.isEmpty(), result.errors.toString())
        }
    }

    @Test
    fun `external output ancestors do not hide project classes or change their priority`() {
        withProject { parent ->
            val project = Files.createDirectories(parent.resolve("project"))
            write(project, "App.class", byteArrayOf(1))
            write(parent, "External.class", byteArrayOf(2))
            val config =
                bytecode().copy(
                    roots = listOf(parent.toString()),
                    outputsGlobs = GlobSet(include = listOf("**"), exclude = emptyList()),
                )

            val projectOnly = BytecodeScanner().scan(project, config, limits(maxClasses = 1))
            assertEquals(listOf("App.class"), projectOnly.units.map { it.originId })
            assertFalse(projectOnly.truncated)
            assertTrue(projectOnly.errors.isEmpty(), projectOnly.errors.toString())

            val withExternal =
                BytecodeScanner().scan(
                    project,
                    config,
                    limits(maxClasses = 1).copy(scope = ScanScope.PROJECT_WITH_EXTERNAL_BUCKETS),
                )
            assertEquals(listOf("App.class"), withExternal.units.map { it.originId })
            assertFalse(withExternal.truncated)
            assertTrue(withExternal.errors.isEmpty(), withExternal.errors.toString())
        }
    }

    @Test
    fun `external sources are analyzed only in all sources mode`() {
        withProject { parent ->
            val project = Files.createDirectories(parent.resolve("project"))
            val external = Files.createDirectories(parent.resolve("external/build/classes"))
            write(project, "build/classes/Project.class", byteArrayOf(1))
            write(external, "External.class", byteArrayOf(2))
            val config = bytecode().copy(roots = listOf(".", external.toString()))

            val projectOnly = BytecodeScanner().scan(project, config, limits())
            val bucketed =
                BytecodeScanner().scan(
                    project,
                    config,
                    limits().copy(scope = ScanScope.PROJECT_WITH_EXTERNAL_BUCKETS),
                )
            val allSources =
                BytecodeScanner().scan(
                    project,
                    config,
                    limits().copy(scope = ScanScope.ALL_SOURCES),
                )

            assertEquals(1, projectOnly.origins.size)
            assertEquals(1, projectOnly.units.size)
            assertEquals(2, bucketed.origins.size)
            assertTrue(bucketed.origins.any { it.bucket == BytecodeOrigin.Bucket.EXTERNAL })
            assertEquals(projectOnly.units.map { it.originId }, bucketed.units.map { it.originId })
            assertFalse(bucketed.truncated)
            assertEquals(2, allSources.origins.size)
            assertEquals(2, allSources.units.size)
            assertTrue(allSources.units.any { it.originId.endsWith("External.class") })
            assertTrue(projectOnly.errors.isEmpty(), projectOnly.errors.toString())
            assertTrue(bucketed.errors.isEmpty(), bucketed.errors.toString())
            assertTrue(allSources.errors.isEmpty(), allSources.errors.toString())
        }
    }

    @Test
    fun `external jars are recorded as buckets but not analyzed`() {
        withProject { parent ->
            val project = Files.createDirectories(parent.resolve("project"))
            val externalJar = jar(parent, "outside/library.jar", "External.class" to byteArrayOf(1))
            write(project, "build/classes/Project.class", byteArrayOf(2))
            val config = bytecode().copy(roots = listOf(".", externalJar.toString()))

            val buckets =
                BytecodeScanner().scan(
                    project,
                    config,
                    limits(maxClasses = 1).copy(scope = ScanScope.PROJECT_WITH_EXTERNAL_BUCKETS),
                )
            val allSources =
                BytecodeScanner().scan(
                    project,
                    config,
                    limits().copy(scope = ScanScope.ALL_SOURCES),
                )

            assertTrue(buckets.origins.any { it.bucket == BytecodeOrigin.Bucket.EXTERNAL })
            assertEquals(1, buckets.units.size)
            assertFalse(buckets.truncated)
            assertEquals(2, allSources.units.size)
            assertTrue(allSources.units.any { it.originId.contains("library.jar!/External.class") })
            assertTrue(buckets.errors.isEmpty(), buckets.errors.toString())
            assertTrue(allSources.errors.isEmpty(), allSources.errors.toString())
        }
    }

    @Test
    fun `external bucket jars do not trigger content size limits`() {
        withProject { parent ->
            val project = Files.createDirectories(parent.resolve("project"))
            val externalJar = jar(parent, "external/library.jar", "External.class" to ByteArray(32))
            write(project, "build/classes/Project.class", byteArrayOf(1))
            val config = bytecode().copy(roots = listOf(".", externalJar.toString()))

            val bucketed =
                BytecodeScanner().scan(
                    project,
                    config,
                    limits(maxJarBytes = 1).copy(scope = ScanScope.PROJECT_WITH_EXTERNAL_BUCKETS),
                )

            assertEquals(listOf("build/classes/Project.class"), bucketed.units.map { it.originId })
            assertTrue(bucketed.origins.any { it.bucket == BytecodeOrigin.Bucket.EXTERNAL })
            assertTrue(bucketed.errors.isEmpty(), bucketed.errors.toString())
            assertFalse(bucketed.truncated)
        }
    }

    @Test
    fun `module descriptors in separate outputs are not duplicate logical classes`() {
        withProject { project ->
            fun descriptor(name: String): ByteArray =
                org.objectweb.asm
                    .ClassWriter(0)
                    .apply {
                        visit(org.objectweb.asm.Opcodes.V17, org.objectweb.asm.Opcodes.ACC_MODULE, "module-info", null, null, null)
                        visitModule(name, 0, null).visitEnd()
                        visitEnd()
                    }.toByteArray()

            write(project, "build/classes/one/module-info.class", descriptor("one"))
            jar(project, "lib/two.jar", "module-info.class" to descriptor("two"))
            val result = BytecodeScanner().scan(project, bytecode(), limits())
            assertEquals(2, result.units.size)
            assertTrue(result.errors.isEmpty(), result.errors.toString())
            assertFalse(result.truncated)
        }
    }

    @Test
    fun `truncated directory prevents later jar origins from being read`() {
        withProject { project ->
            write(project, "build/classes/A.class", byteArrayOf(1))
            write(project, "build/classes/B.class", byteArrayOf(2))
            write(project, "lib/broken.jar", byteArrayOf(3))
            val result = BytecodeScanner().scan(project, bytecode(), limits(maxClasses = 1))
            assertEquals(1, result.units.size)
            assertTrue(result.truncated)
            assertTrue(result.errors.isEmpty(), result.errors.toString())
            assertEquals(2, result.origins.size)
        }
    }

    @Test
    fun `symlink traversal reports cycles only when explicitly enabled`() {
        withProject { project ->
            val path = write(project, "build/classes/App.class", byteArrayOf(1))
            val link = path.parent.resolve("cycle")
            try {
                Files.createSymbolicLink(link, path.parent)
            } catch (_: UnsupportedOperationException) {
                return@withProject
            } catch (_: java.nio.file.FileSystemException) {
                // Windows may require developer mode or additional privileges.
                return@withProject
            } catch (_: SecurityException) {
                return@withProject
            }
            try {
                val disabled = BytecodeScanner().scan(project, bytecode(), limits())
                assertEquals(listOf("build/classes/App.class"), disabled.units.map { it.originId })
                assertTrue(disabled.errors.isEmpty(), disabled.errors.toString())
                val enabled = BytecodeScanner().scan(project, bytecode(), limits().copy(followSymlinks = true))
                assertEquals(disabled.units.map { it.originId }, enabled.units.map { it.originId })
                assertTrue(enabled.errors.any { it.message.startsWith("Failed to access path:") })
                assertTrue(enabled.errors.any { it.message.startsWith("Failed to access class file:") })
                assertFalse(enabled.truncated)
            } finally {
                Files.deleteIfExists(link)
            }
        }
    }

    private fun bytecode(): BytecodeConfig =
        BytecodeConfig(
            roots = listOf("."),
            outputsGlobs = GlobSet(include = listOf("build/classes/**"), exclude = emptyList()),
            jarGlobs = GlobSet(include = listOf("**/*.jar"), exclude = emptyList()),
        )

    private fun limits(
        maxClasses: Int? = null,
        maxJarBytes: Int? = null,
        maxClassBytes: Int? = null,
    ): ScanConfig =
        ScanConfig(
            scope = ScanScope.PROJECT_ONLY,
            followSymlinks = false,
            maxClasses = maxClasses,
            maxJarBytes = maxJarBytes,
            maxClassBytes = maxClassBytes,
        )

    private fun write(
        project: Path,
        relativePath: String,
        bytes: ByteArray,
    ): Path {
        val path = project.resolve(relativePath)
        Files.createDirectories(path.parent)
        return Files.write(path, bytes)
    }

    private fun jar(
        project: Path,
        relativePath: String,
        vararg entries: Pair<String, ByteArray>,
    ): Path {
        val path = project.resolve(relativePath)
        Files.createDirectories(path.parent)
        JarOutputStream(Files.newOutputStream(path)).use { output ->
            for ((name, bytes) in entries) {
                output.putNextEntry(JarEntry(name))
                output.write(bytes)
                output.closeEntry()
            }
        }
        return path
    }

    private fun withProject(action: (Path) -> Unit) {
        val project = Files.createTempDirectory("shamash-scan-limits")
        try {
            action(project)
        } finally {
            project.toFile().deleteRecursively()
        }
    }
}
