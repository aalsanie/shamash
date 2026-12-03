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
import java.util.zip.GZIPOutputStream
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

    @Test
    fun factsCounterCapAndCombinedFiltersPreserveCounts(
        @TempDir tmp: Path,
    ) {
        val index = sampleFactsIndex()
        val a = index.classes[0].type
        val b = index.classes[1].type
        val loc = index.edges.single().location
        val c = TypeRef.fromInternalName("C")
        val extra = index.classes.first().copy(type = c)
        val edges =
            listOf(
                index.edges.single(),
                DependencyEdge(a, c, DependencyKind.TYPE_INSTRUCTION, loc, null),
                DependencyEdge(b, c, DependencyKind.TYPE_INSTRUCTION, loc, null),
            )
        val path = tmp.resolve("facts.json")
        FactsExporter.export(
            facts = index.copy(classes = index.classes + extra, edges = edges),
            outputPath = path,
            format = ExportFactsFormat.JSON,
            toolName = "shamash",
            toolVersion = "test",
            projectName = "bounded",
            generatedAtEpochMillis = 0,
        )
        val capped = CliTestProcess.run("facts", "--path", path.toString(), "--max-keys", "1", "--top", "0")
        assertEquals(0, capped.exitCode, capped.stderr)
        assertTrue(capped.stdout.contains("Classes     : 3"), capped.stdout)
        assertTrue(capped.stdout.contains("Edges       : 3"), capped.stdout)
        assertTrue(capped.stderr.contains("dropped increments due to --max-keys cap"), capped.stderr)

        val selected =
            CliTestProcess.run(
                "facts",
                "--path",
                path.toString(),
                "--edge-from",
                "com.example.A",
                "--edge-to",
                "C",
                "--package",
                "com.example",
            )
        assertEquals(0, selected.exitCode, selected.stderr)
        assertTrue(selected.stdout.contains("com.example.A -> C ["), selected.stdout)
        assertFalse(selected.stdout.contains("com.example.B -> C"), selected.stdout)
        assertFalse(selected.stdout.contains("com.example.A -> com.example.B"), selected.stdout)
    }

    @Test
    fun missingMetadataDefaultPackageAndTrimmedFiltersRemainTruthful(
        @TempDir tmp: Path,
    ) {
        val path = tmp.resolve("facts.jsonl.gz")
        val records =
            """
            {"recordType":"class","fqName":"A","packageName":"","visibility":"PUBLIC","originKind":"DIR_CLASS"}
            {"recordType":"class","fqName":"other.B","packageName":"other","visibility":"PUBLIC","originKind":"DIR_CLASS"}
            {"recordType":"class","fqName":"demo.C","packageName":"demo","role":"api","visibility":"PUBLIC","originKind":"DIR_CLASS"}
            {"recordType":"edge","from":"A","to":"demo.C","kind":"EXTENDS","originKind":"DIR_CLASS"}
            {"recordType":"edge","from":"other.B","to":"demo.C","kind":"EXTENDS","detail":"parent","originKind":"DIR_CLASS"}
            {"recordType":"edge","from":"other.B","to":"A","kind":"EXTENDS","originKind":"DIR_CLASS"}
            """.trimIndent()
        GZIPOutputStream(Files.newOutputStream(path)).bufferedWriter().use { it.write(records) }
        val root = CliTestProcess.run("facts", "--path", path.toString(), "--class", " A ")
        assertEquals(0, root.exitCode, root.stderr)
        assertTrue(root.stdout.contains("Project     : ?"), root.stdout)
        assertTrue(root.stdout.contains("A -> demo.C [EXTENDS]"), root.stdout)
        assertTrue(root.stdout.contains("other.B -> A [EXTENDS]"), root.stdout)
        assertFalse(root.stdout.contains("other.B -> demo.C"), root.stdout)
        assertTrue(root.stdout.contains("Fan-out     : 1"), root.stdout)
        assertTrue(root.stdout.contains("Fan-in      : 1"), root.stdout)

        val incoming =
            CliTestProcess.run("facts", "--path", path.toString(), "--class", "demo.C", "--package", "demo")
        assertEquals(0, incoming.exitCode, incoming.stderr)
        assertTrue(incoming.stdout.contains("Role        : api"), incoming.stdout)
        assertTrue(incoming.stdout.contains("Fan-out     : 0"), incoming.stdout)
        assertTrue(incoming.stdout.contains("other.B -> demo.C [EXTENDS:parent]"), incoming.stdout)
        assertFalse(incoming.stdout.contains("other.B -> A"), incoming.stdout)

        val blank =
            CliTestProcess.run(
                "facts",
                "--path",
                path.toString(),
                "--class",
                " ",
                "--package",
                " ",
                "--edge-from",
                " ",
                "--edge-to",
                " ",
            )
        assertEquals(0, blank.exitCode, blank.stderr)
        assertFalse(blank.stdout.contains(" -> "), blank.stdout)
        assertTrue(blank.stdout.contains("Classes     : 3"), blank.stdout)
        assertTrue(blank.stdout.contains("Edges       : 3"), blank.stdout)
        val invalid = CliTestProcess.run("facts", "--path", path.toString(), "--top", "-1")
        assertEquals(2, invalid.exitCode, invalid.stderr)
        assertTrue(invalid.stderr.contains("--top"), invalid.stderr)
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
