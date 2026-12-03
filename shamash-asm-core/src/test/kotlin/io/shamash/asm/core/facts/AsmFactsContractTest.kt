/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.facts

import io.shamash.asm.core.config.schema.v1.model.ExportFactsFormat
import io.shamash.asm.core.export.facts.FactsClassRecord
import io.shamash.asm.core.export.facts.FactsEdgeRecord
import io.shamash.asm.core.export.facts.FactsExporter
import io.shamash.asm.core.export.facts.FactsMetaRecord
import io.shamash.asm.core.export.facts.FactsReader
import io.shamash.asm.core.facts.bytecode.BytecodeUnit
import io.shamash.asm.core.facts.model.DependencyKind
import io.shamash.asm.core.facts.model.MethodRef
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.model.Visibility
import io.shamash.asm.core.facts.query.FactIndex
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Handle
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPOutputStream
import javax.tools.ToolProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmFactsContractTest {
    @Test
    fun `compiled declarations preserve dependency kinds and source metadata`() =
        withFixture { facts, _ ->
            val owner = facts.classes.single { it.fqName == "fixture.Owner" }
            assertTrue(owner.hasMainMethod)
            assertEquals(Visibility.PUBLIC, owner.visibility)
            assertEquals("Owner.java", owner.location.sourceFile)
            assertEquals(setOf("fixture.Mark"), owner.annotationsFqns)
            assertTrue(facts.classes.single { it.fqName == "fixture.Contract" }.isInterface)
            assertTrue(facts.classes.single { it.fqName == "fixture.Contract" }.isAbstract)
            assertTrue(facts.classes.single { it.fqName == "fixture.Status" }.isEnum)
            val field = facts.fields.single { it.owner.fqName == "fixture.Owner" && it.name == "count" }
            assertEquals(Visibility.PROTECTED, field.visibility)
            assertTrue(field.isStatic)
            assertTrue(field.isFinal)
            assertNull(field.fieldType)
            val peer = facts.fields.single { it.owner.fqName == "fixture.Owner" && it.name == "peer" }
            assertEquals(Visibility.PRIVATE, peer.visibility)
            assertEquals(setOf("fixture.Mark"), peer.annotationsFqns)
            assertEquals("fixture.Peer", peer.fieldType?.fqName)
            val run = facts.methods.single { it.owner.fqName == "fixture.Owner" && it.name == "run" }
            assertEquals(setOf("fixture.Mark"), run.annotationsFqns)
            assertEquals("fixture.Peer", run.returnType?.fqName)
            assertEquals(listOf("java.lang.Object"), run.parameterTypes.map { it.fqName })
            assertEquals(listOf("java.io.IOException"), run.throwsTypes.map { it.fqName })
            val edges = facts.edges.filter { it.from.fqName == "fixture.Owner" }

            fun has(
                kind: DependencyKind,
                target: String,
            ): Boolean = edges.any { it.kind == kind && it.to.fqName == target }
            assertTrue(has(DependencyKind.IMPLEMENTS, "fixture.Contract"))
            assertTrue(has(DependencyKind.ANNOTATION_TYPE, "fixture.Mark"))
            assertTrue(has(DependencyKind.FIELD_TYPE, "fixture.Peer"))
            assertTrue(has(DependencyKind.METHOD_PARAM_TYPE, "java.lang.Object"))
            assertTrue(has(DependencyKind.METHOD_RETURN_TYPE, "fixture.Peer"))
            assertTrue(has(DependencyKind.THROWS_TYPE, "java.io.IOException"))
            assertTrue(has(DependencyKind.THROWS_TYPE, "java.lang.IllegalArgumentException"))
            assertTrue(has(DependencyKind.TYPE_INSTRUCTION, "fixture.Peer"))
            assertTrue(has(DependencyKind.FIELD_ACCESS, "fixture.Peer"))
            assertTrue(has(DependencyKind.METHOD_CALL, "fixture.Peer"))
            assertTrue(has(DependencyKind.CONST_TYPE, "fixture.Peer"))
            assertTrue(has(DependencyKind.CONST_TYPE, "java.lang.invoke.LambdaMetafactory"))
            assertTrue(has(DependencyKind.CONST_TYPE, "java.lang.String"))
            assertTrue(edges.any { it.kind == DependencyKind.FIELD_ACCESS && it.location.line != null })
            assertFalse(edges.any { it.from.internalName == it.to.internalName })
        }

    @Test
    fun `both facts formats round trip complete ordered transport records`() =
        withFixture { original, root ->
            val facts = original.copy(classToRole = mapOf("fixture.Owner" to "service"))
            val expectedClasses = facts.classes.map { it.fqName }.sorted()
            val expectedMethods = facts.methods.count { it.owner.fqName == "fixture.Owner" }
            val expectedFields = facts.fields.count { it.owner.fqName == "fixture.Owner" }
            val snapshots =
                ExportFactsFormat.entries.map { format ->
                    val file = root.resolve(if (format == ExportFactsFormat.JSON) "facts.json" else "facts.jsonl.gz")
                    FactsExporter.export(facts, file, format, "Shamash", "test", "fixture", 42L)
                    assertEquals(format, FactsReader.detectFormat(file))
                    val classes = mutableListOf<FactsClassRecord>()
                    val edges = mutableListOf<FactsEdgeRecord>()
                    val metadata = mutableListOf<FactsMetaRecord>()
                    val result = FactsReader.read(file, metadata::add, classes::add, edges::add)
                    assertEquals(
                        FactsMetaRecord(toolName = "Shamash", toolVersion = "test", projectName = "fixture", generatedAtEpochMillis = 42L),
                        result.meta,
                    )
                    assertEquals(listOf(result.meta), metadata)
                    assertEquals(expectedClasses, classes.map { it.fqName })
                    assertEquals(facts.classes.size, result.classCount)
                    assertEquals(facts.edges.size, result.edgeCount)
                    assertEquals(facts.edges.size, edges.size)
                    val owner = classes.single { it.fqName == "fixture.Owner" }
                    assertEquals("service", owner.role)
                    assertEquals(expectedMethods, owner.methodCount)
                    assertEquals(expectedFields, owner.fieldCount)
                    assertTrue(owner.hasMainMethod)
                    assertEquals("Owner.java", owner.sourceFile)
                    assertEquals("fixture.jar", owner.containerPath)
                    assertEquals("fixture/Owner.class", owner.entryPath)
                    assertTrue(classes.any { it.role == null })
                    assertTrue(edges.any { it.line != null })
                    assertTrue(edges.any { it.line == null })
                    classes.toSet() to edges.toSet()
                }
            assertEquals(snapshots.first(), snapshots.last())
        }

    @Test
    fun `streaming facts reader accepts missing optional fields and ignores unknown records`() {
        val root = Files.createTempDirectory("shamash-facts-reader-")
        try {
            val file = root.resolve("facts.JSONL.GZ")
            GZIPOutputStream(Files.newOutputStream(file)).bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(
                    """
                    {"recordType":"future","payload":42}

                    {"recordType":"meta"}
                    {"recordType":"class","fqName":"A","visibility":"PUBLIC","originKind":"DIR_CLASS","role":null,"line":null}
                    {"recordType":"edge","from":"A","to":"B","kind":"EXTENDS","originKind":"DIR_CLASS"}
                    """.trimIndent(),
                )
            }
            val classes = mutableListOf<FactsClassRecord>()
            val edges = mutableListOf<FactsEdgeRecord>()
            val result = FactsReader.read(file, onClass = classes::add, onEdge = edges::add)
            assertEquals(1, result.classCount)
            assertEquals(1, result.edgeCount)
            val meta = assertNotNull(result.meta)
            assertEquals(0L, meta.generatedAtEpochMillis)
            assertEquals("", meta.toolName)
            assertFalse(classes.single().isAbstract)
            assertEquals(0, classes.single().methodCount)
            assertNull(classes.single().role)
            assertNull(classes.single().sourceFile)
            assertNull(classes.single().line)
            assertNull(edges.single().detail)
            assertNull(edges.single().line)
            assertEquals("B", edges.single().to)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `JVM main recognition rejects wrong flags and descriptors`() {
        val flags = Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC
        assertTrue(MethodRef.isMain(flags, "main", "([Ljava/lang/String;)V"))
        assertFalse(MethodRef.isMain(flags, "other", "([Ljava/lang/String;)V"))
        assertFalse(MethodRef.isMain(Opcodes.ACC_PUBLIC, "main", "([Ljava/lang/String;)V"))
        assertFalse(MethodRef.isMain(Opcodes.ACC_STATIC, "main", "([Ljava/lang/String;)V"))
        for (descriptor in listOf("([Ljava/lang/String;)I", "()V", "(Ljava/lang/String;)V", "([I)V", "([Ljava/lang/Object;)V")) {
            assertFalse(MethodRef.isMain(flags, "main", descriptor), descriptor)
        }
        assertNull(TypeRef.fromDescriptor("V"))
        assertNull(TypeRef.fromAsmType(Type.getMethodType("()V")))
        assertNull(TypeRef.dependencyTargetFromType(Type.INT_TYPE))
        assertTrue(assertNotNull(TypeRef.fromDescriptor("[[I")).isPrimitive)
        assertTrue(assertNotNull(TypeRef.fromDescriptor("[[I")).isArray)
        val array = assertNotNull(TypeRef.fromDescriptor("[[Ljava/lang/String;"))
        assertTrue(array.isArray)
        assertFalse(array.isPrimitive)
        assertEquals("java.lang.String", array.fqName)
    }

    @Test
    fun constantPoolHandlesBootstrapArgumentsAndNestedGenericTypesAreExtracted() {
        val unit = constantsFixture()
        val result = FactExtractor.extractResult(unit)
        assertTrue(result.errors.isEmpty(), result.errors.toString())
        val edges = result.facts.edges
        val expectedConstants =
            setOf(
                "fixture/Bootstrap" to "invokedynamic:bsm:link",
                "fixture/Other" to "invokedynamic:arg:type",
                "fixture/Peer" to "invokedynamic:arg:handle:call",
                "fixture/Peer" to "ldc:handle:call",
                "fixture/Peer" to "ldc:type",
            )
        assertEquals(
            expectedConstants,
            edges.filter { it.kind == DependencyKind.CONST_TYPE }.map { it.to.internalName to it.detail }.toSet(),
        )
        assertEquals(
            setOf("fixture/Other", "fixture/Outer" + '$' + "Inner", "fixture/Outer", "fixture/Peer"),
            edges.filter { it.kind == DependencyKind.GENERIC_TYPE }.map { it.to.internalName }.toSet(),
        )
        assertTrue(edges.none { it.to.internalName == "fixture/Constants" })
        assertEquals(result.facts, FactExtractor.extract(unit))
    }

    @Test
    fun truncatedClassVisitorFailurePreservesOtherUnitsAndStableDiagnostics() {
        val unit = constantsFixture()
        val truncated = unit.copy(bytes = unit.bytes.copyOf(unit.bytes.size - 1), originId = "truncated.class")
        val result = FactExtractor.extractAll(sequenceOf(truncated, unit))
        assertEquals("ClassReader.accept", result.errors.single().phase)
        assertEquals("truncated.class", result.errors.single().originId)
        assertEquals(
            "fixture.Constants",
            result.facts.classes
                .single()
                .fqName,
        )
        assertEquals(FactExtractor.extractResult(unit).facts, result.facts)
        assertEquals(result, FactExtractor.extractAll(sequenceOf(unit, truncated)))
    }

    private fun constantsFixture(): BytecodeUnit {
        val writer = ClassWriter(0)
        val owner = "fixture/Constants"
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, owner, null, "java/lang/Object", null)
        writer.visitSource("Constants.java", null)
        writer
            .visitField(
                Opcodes.ACC_PRIVATE,
                "nested",
                "Ljava/util/List;",
                "Ljava/util/List<Lfixture/Outer<Lfixture/Peer;>.Inner<Lfixture/Other;>;>;",
                null,
            ).visitEnd()
        val method = writer.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "collect", "()V", null, null)
        val peer = Handle(Opcodes.H_INVOKESTATIC, "fixture/Peer", "call", "()V", false)
        val self = Handle(Opcodes.H_INVOKESTATIC, owner, "collect", "()V", false)
        val bootstrap = Handle(Opcodes.H_INVOKESTATIC, "fixture/Bootstrap", "link", "()Ljava/lang/invoke/CallSite;", false)
        method.visitCode()
        for (constant in listOf(
            peer,
            self,
            Type.getObjectType(owner),
            Type.getMethodType("()V"),
            Type.getObjectType("fixture/Peer"),
        )) {
            method.visitLdcInsn(constant)
            method.visitInsn(Opcodes.POP)
        }
        method.visitInvokeDynamicInsn(
            "call",
            "()V",
            bootstrap,
            Type.getObjectType("fixture/Other"),
            Type.getObjectType(owner),
            Type.getMethodType("()V"),
            peer,
            self,
        )
        method.visitInsn(Opcodes.RETURN)
        method.visitMaxs(1, 0)
        method.visitEnd()
        writer.visitEnd()
        return BytecodeUnit(writer.toByteArray(), SourceLocation(OriginKind.DIR_CLASS, "Constants.class"), "Constants.class")
    }

    private fun withFixture(block: (FactIndex, Path) -> Unit) {
        val root = Files.createTempDirectory("shamash-asm-contract-")
        try {
            val source = root.resolve("Owner.java")
            Files.writeString(
                source,
                """
                package fixture;
                import java.io.IOException;
                import java.lang.annotation.*;
                import java.util.function.Function;
                @Retention(RetentionPolicy.RUNTIME) @interface Mark {}
                interface Contract { Peer run(Object input) throws IOException; }
                enum Status { READY }
                class Peer { public int value; public void work() {} }
                @Mark public class Owner implements Contract {
                    protected static final int count = 1;
                    @Mark private Peer peer;
                    public static void main(String[] args) {}
                    @Mark public Peer run(Object input) throws IOException {
                        try {
                            Peer p = (Peer) input;
                            if (p.value == 0) p.work();
                            Class<?> type = Peer.class;
                            Function<String, String> trim = String::trim;
                            trim.apply(type.getName());
                            peer = p;
                            return peer;
                        } catch (IllegalArgumentException ex) {
                            throw new IOException(ex);
                        }
                    }
                }
                """.trimIndent(),
            )
            val compiler = checkNotNull(ToolProvider.getSystemJavaCompiler())
            assertEquals(0, compiler.run(null, null, null, "-g", "-d", root.toString(), source.toString()))
            val units =
                Files.list(root.resolve("fixture")).use { paths ->
                    paths
                        .filter { it.toString().endsWith(".class") }
                        .map { path ->
                            val entry = "fixture/${path.fileName}"
                            BytecodeUnit(
                                Files.readAllBytes(path),
                                SourceLocation(OriginKind.JAR_ENTRY, "fixture.jar", "fixture.jar", entry),
                                "fixture.jar!/$entry",
                            )
                        }.toList()
                }
            val extracted = FactExtractor.extractAll(units.asSequence())
            assertTrue(extracted.errors.isEmpty(), extracted.errors.toString())
            block(extracted.facts, root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
