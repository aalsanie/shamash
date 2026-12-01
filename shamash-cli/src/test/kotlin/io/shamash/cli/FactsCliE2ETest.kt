/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.asm.core.config.schema.v1.model.ExportFactsFormat
import io.shamash.asm.core.export.facts.FactsExporter
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.DependencyEdge
import io.shamash.asm.core.facts.model.DependencyKind
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.query.FactIndex
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FactsCliE2ETest {
    @Test
    fun `facts subcommand reads jsonl gz and prints summaries`(
        @TempDir tmp: Path,
    ) {
        val factsPath = tmp.resolve("facts.jsonl.gz")

        FactsExporter.export(
            facts = sampleFactsIndex(),
            outputPath = factsPath,
            format = ExportFactsFormat.JSONL_GZ,
            toolName = "shamash",
            toolVersion = "test",
            projectName = "e2e",
            generatedAtEpochMillis = System.currentTimeMillis(),
        )

        val res = CliTestProcess.run("facts", "--path", factsPath.toString())
        assertEquals(0, res.exitCode, res.stderr)

        assertTrue(res.stdout.contains("Classes"), res.stdout)
        assertTrue(res.stdout.contains("Edges"), res.stdout)
        assertTrue(res.stdout.contains("Project     : e2e"), res.stdout)

        assertTrue(res.stdout.contains("Top packages"), res.stdout)
        assertTrue(res.stdout.contains("Top fan-out"), res.stdout)
        assertTrue(res.stdout.contains("Top fan-in"), res.stdout)
    }

    @Test
    fun `facts subcommand supports class filter`(
        @TempDir tmp: Path,
    ) {
        val factsPath = tmp.resolve("facts.jsonl.gz")

        FactsExporter.export(
            facts = sampleFactsIndex(),
            outputPath = factsPath,
            format = ExportFactsFormat.JSONL_GZ,
            toolName = "shamash",
            toolVersion = "test",
            projectName = "e2e",
            generatedAtEpochMillis = System.currentTimeMillis(),
        )

        val res = CliTestProcess.run("facts", "--path", factsPath.toString(), "--class", "com.example.A")
        assertEquals(0, res.exitCode, res.stderr)
        assertTrue(res.stdout.contains("com.example.A"), res.stdout)
        assertTrue(res.stdout.contains("->"), res.stdout)
    }

    @Test
    fun `facts filters select matching edges and report missing classes`(
        @TempDir tmp: Path,
    ) {
        val factsPath = tmp.resolve("facts.jsonl.gz")
        FactsExporter.export(
            facts = sampleFactsIndex(),
            outputPath = factsPath,
            format = ExportFactsFormat.JSONL_GZ,
            toolName = "shamash",
            toolVersion = "test",
            projectName = "e2e",
            generatedAtEpochMillis = 0,
        )
        val matching =
            CliTestProcess.run(
                "facts",
                "--path",
                factsPath.toString(),
                "--edge-from",
                "com.example.A",
                "--edge-to",
                "com.example.B",
            )
        assertEquals(0, matching.exitCode, matching.stderr)
        assertTrue(matching.stdout.contains("com.example.A -> com.example.B"), matching.stdout)
        val unmatched = CliTestProcess.run("facts", "--path", factsPath.toString(), "--package", "other")
        assertEquals(0, unmatched.exitCode, unmatched.stderr)
        assertFalse(unmatched.stdout.contains("com.example.A -> com.example.B"), unmatched.stdout)
        val missing = CliTestProcess.run("facts", "--path", factsPath.toString(), "--class", "com.example.Missing")
        assertEquals(0, missing.exitCode, missing.stderr)
        assertTrue(missing.stderr.contains("Class not found in facts: com.example.Missing"), missing.stderr)
    }

    @Test
    fun `facts validates arguments before reading and rejects corrupt input`(
        @TempDir tmp: Path,
    ) {
        val missing = CliTestProcess.run("facts")
        assertEquals(2, missing.exitCode, missing.stderr)
        assertTrue(missing.stderr.contains("Missing --path"), missing.stderr)
        val path = tmp.resolve("corrupt.jsonl.gz")
        val absent = CliTestProcess.run("facts", "--path", path.toString())
        assertEquals(2, absent.exitCode, absent.stderr)
        assertTrue(absent.stderr.contains("Facts file not found"), absent.stderr)
        Files.write(path, byteArrayOf(1, 2, 3))
        val limit = CliTestProcess.run("facts", "--path", path.toString(), "--max-keys", "0")
        assertEquals(2, limit.exitCode, limit.stderr)
        assertTrue(limit.stderr.contains("--max-keys"), limit.stderr)
        val corrupt = CliTestProcess.run("facts", "--path", path.toString())
        assertEquals(3, corrupt.exitCode, corrupt.stderr)
        assertTrue(corrupt.stderr.contains("Failed to read facts"), corrupt.stderr)
    }

    @Test
    fun `plain JSON and gzip exports expose equivalent CLI facts`(
        @TempDir tmp: Path,
    ) {
        val outputs =
            listOf(ExportFactsFormat.JSON to "facts.json", ExportFactsFormat.JSONL_GZ to "facts.jsonl.gz").map { (format, name) ->
                val path = tmp.resolve(name)
                FactsExporter.export(
                    facts = sampleFactsIndex(),
                    outputPath = path,
                    format = format,
                    toolName = "shamash",
                    toolVersion = "test",
                    projectName = "e2e",
                    generatedAtEpochMillis = 0,
                )
                val result = CliTestProcess.run("facts", "--path", path.toString(), "--package", "com.example")
                assertEquals(0, result.exitCode, result.stderr)
                assertTrue(result.stdout.contains("com.example.A -> com.example.B"), result.stdout)
                result.stdout
            }
        assertEquals(outputs[0], outputs[1])
    }

    private fun sampleFactsIndex(): FactIndex {
        val a = TypeRef.fromInternalName("com/example/A")
        val b = TypeRef.fromInternalName("com/example/B")
        val loc = SourceLocation(originKind = OriginKind.DIR_CLASS, originPath = "/tmp/A.class")

        val classes =
            listOf(
                ClassFact(
                    type = a,
                    access = ACC_PUBLIC,
                    superType = TypeRef.fromInternalName("java/lang/Object"),
                    interfaces = emptySet(),
                    annotationsFqns = emptySet(),
                    hasMainMethod = false,
                    location = loc,
                ),
                ClassFact(
                    type = b,
                    access = ACC_PUBLIC,
                    superType = TypeRef.fromInternalName("java/lang/Object"),
                    interfaces = emptySet(),
                    annotationsFqns = emptySet(),
                    hasMainMethod = false,
                    location = loc,
                ),
            )

        val methods =
            listOf(
                io.shamash.asm.core.facts.model.MethodRef(
                    owner = a,
                    name = "m1",
                    desc = "()V",
                    signature = null,
                    access = ACC_PUBLIC,
                    isConstructor = false,
                    returnType = null,
                    parameterTypes = emptyList(),
                    throwsTypes = emptyList(),
                    annotationsFqns = emptySet(),
                    location = loc,
                ),
                io.shamash.asm.core.facts.model.MethodRef(
                    owner = b,
                    name = "m",
                    desc = "()V",
                    signature = null,
                    access = ACC_PUBLIC,
                    isConstructor = false,
                    returnType = null,
                    parameterTypes = emptyList(),
                    throwsTypes = emptyList(),
                    annotationsFqns = emptySet(),
                    location = loc,
                ),
            )

        val fields =
            listOf(
                io.shamash.asm.core.facts.model.FieldRef(
                    owner = a,
                    name = "f",
                    desc = "Ljava/lang/String;",
                    signature = null,
                    access = ACC_PUBLIC,
                    fieldType = TypeRef.fromInternalName("java/lang/String"),
                    annotationsFqns = emptySet(),
                    location = loc,
                ),
            )

        val edges =
            listOf(
                DependencyEdge(
                    from = a,
                    to = b,
                    kind = DependencyKind.TYPE_INSTRUCTION,
                    location = loc,
                    detail = "e2e",
                ),
            )

        return FactIndex(
            classes = classes,
            methods = methods,
            fields = fields,
            edges = edges,
            roles = emptyMap(),
            classToRole = emptyMap(),
        )
    }

    private companion object {
        private const val ACC_PUBLIC: Int = 0x0001
    }
}
