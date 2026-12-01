/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.facts

import io.shamash.asm.core.facts.bytecode.BytecodeUnit
import io.shamash.asm.core.facts.model.DependencyKind
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Handle
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmFactBoundaryTest {
    @Test
    fun selfMetadataRemainsInFactsWithoutCreatingSelfDependencies() {
        val writer = ClassWriter(0)
        val name = "fixture/Owner"
        val self = "Lfixture/Owner;"
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", emptyArray())
        writer.visitAnnotation(self, false).visitEnd()
        writer.visitField(Opcodes.ACC_PRIVATE, "self", self, null, null).apply {
            visitAnnotation(self, false).visitEnd()
            visitEnd()
        }
        writer.visitMethod(Opcodes.ACC_PUBLIC, "copy", "($self)$self", null, arrayOf(name)).apply {
            visitAnnotation(self, false).visitEnd()
            visitCode()
            val begin = Label()
            val end = Label()
            val handler = Label()
            visitTryCatchBlock(begin, end, handler, null)
            visitTryCatchBlock(begin, end, handler, name)
            visitLabel(begin)
            visitTypeInsn(Opcodes.NEW, name)
            visitInsn(Opcodes.POP)
            visitFieldInsn(Opcodes.GETSTATIC, name, "self", self)
            visitInsn(Opcodes.POP)
            visitMethodInsn(Opcodes.INVOKESTATIC, name, "noop", "()V", false)
            visitLdcInsn(Type.getObjectType(name))
            visitInsn(Opcodes.POP)
            val handle = Handle(Opcodes.H_INVOKESTATIC, name, "bootstrap", "()V", false)
            visitLdcInsn(handle)
            visitInsn(Opcodes.POP)
            visitInvokeDynamicInsn("dynamic", "()V", handle, Type.getObjectType(name), handle, 123)
            visitLabel(end)
            visitInsn(Opcodes.ACONST_NULL)
            visitInsn(Opcodes.ARETURN)
            visitLabel(handler)
            visitInsn(Opcodes.ATHROW)
            visitMaxs(2, 2)
            visitEnd()
        }
        writer.visitEnd()
        val result = FactExtractor.extractResult(unit("Owner", writer))
        assertTrue(result.errors.isEmpty(), result.errors.toString())
        val facts = result.facts
        val owner = facts.classes.single()
        assertEquals(setOf(owner.fqName), owner.annotationsFqns)
        assertEquals(setOf(owner.fqName), facts.fields.single().annotationsFqns)
        assertEquals(setOf(owner.fqName), facts.methods.single().annotationsFqns)
        assertEquals(owner.type, facts.methods.single().returnType)
        assertEquals(listOf(owner.type), facts.methods.single().parameterTypes)
        assertEquals(listOf(owner.type), facts.methods.single().throwsTypes)
        assertTrue(facts.edges.none { it.from == it.to }, facts.edges.toString())
        assertEquals(setOf(DependencyKind.EXTENDS), facts.edges.map { it.kind }.toSet())
    }

    @Test
    fun absentSuperclassAndInnerClassMetadataDoNotInventAnOuterDependency() {
        val objectWriter = ClassWriter(0)
        objectWriter.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "java/lang/Object", null, null, null)
        objectWriter.visitEnd()
        val root = FactExtractor.extractResult(unit("Object", objectWriter))
        assertTrue(root.errors.isEmpty(), root.errors.toString())
        assertNull(
            root.facts.classes
                .single()
                .superType,
        )
        assertTrue(root.facts.edges.isEmpty())
        val nested = ClassWriter(0)
        nested.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/OuterNested", null, "java/lang/Object", null)
        nested.visitInnerClass("fixture/OuterNested", null, "OuterNested", Opcodes.ACC_PUBLIC)
        nested.visitInnerClass("fixture/Other", "fixture/Outer", "Other", Opcodes.ACC_PUBLIC)
        nested.visitOuterClass("fixture/Outer", "factory", "()V")
        nested.visitEnd()
        val result = FactExtractor.extractResult(unit("Nested", nested))
        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertTrue(
            result.facts.classes
                .single()
                .isNestedType,
        )
        assertFalse(result.facts.edges.any { it.to.fqName == "fixture.Outer" })
    }

    @Test
    fun malformedAndValidUnitsAreIndependentAndOrderStable() {
        val good = ClassWriter(0)
        good.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/Good", null, "java/lang/Object", null)
        good.visitEnd()
        val valid = unit("Good", good)
        val malformed =
            listOf(
                valid.copy(bytes = byteArrayOf(), originId = "empty"),
                valid.copy(bytes = byteArrayOf(0, 1, 2), originId = "truncated"),
            )
        val units = malformed + valid
        val forward = FactExtractor.extractAll(units.asSequence())
        val backward = FactExtractor.extractAll(units.asReversed().asSequence())
        assertEquals(forward, backward)
        assertEquals(listOf("fixture.Good"), forward.facts.classes.map { it.fqName })
        assertEquals(setOf("empty", "truncated"), forward.errors.map { it.originId }.toSet())
        assertTrue(forward.errors.all { it.phase == "ClassReader" && it.message.isNotBlank() })
    }

    private fun unit(
        name: String,
        writer: ClassWriter,
    ): BytecodeUnit = BytecodeUnit(writer.toByteArray(), SourceLocation(OriginKind.DIR_CLASS, "$name.class"), "$name.class")
}
