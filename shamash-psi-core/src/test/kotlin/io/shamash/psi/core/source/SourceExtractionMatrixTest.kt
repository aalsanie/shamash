/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.source

import com.intellij.psi.PsiFile
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SourceExtractionMatrixTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testJavaReferencesDistinguishFieldsCallsConstructorsAndLocalBindings() {
        val source =
            """
            package example;
            @interface Marker {}
            interface Contract { void run(); }
            class Peer { int count; Peer() {} void work() {} }
            @Marker class Owner implements Contract {
                Peer peer;
                public void run() {
                    Peer local = new Peer();
                    local.work();
                    local.count++;
                    peer = local;
                    class Local { void hidden() {} }
                    Runnable task = new Runnable() { public void run() {} };
                }
            }
            """.trimIndent()
        val file = myFixture.configureByText("Owner.java", source)
        val result = extract(file)
        val entities = result.entities.map { it.id.signature }.toSet()
        assertTrue(setOf("example.Owner", "example.Owner#run()", "example.Owner#peer", "example.Peer").all { it in entities })
        assertTrue(entities.none { it.contains("Local") || it.contains("hidden") }, entities.toString())
        val references = result.references.filter { it.target is SourceTarget.Internal }

        fun target(
            kind: SourceDependencyKind,
            signature: String,
        ): Boolean =
            references.any {
                it.kind == kind && (it.target as SourceTarget.Internal).entity.signature == signature
            }
        assertTrue(target(SourceDependencyKind.INHERITANCE, "example.Contract"), references.toString())
        assertTrue(target(SourceDependencyKind.ANNOTATION, "example.Marker"), references.toString())
        assertTrue(target(SourceDependencyKind.CALL, "example.Peer#work()"), references.toString())
        assertTrue(references.any { (it.target as SourceTarget.Internal).entity.signature == "example.Peer#count" })
        assertTrue(references.any { it.kind == SourceDependencyKind.CONSTRUCTOR }, references.toString())
        assertTrue(references.none { it.from == (it.target as SourceTarget.Internal).entity })
        assertTrue(references.all { it.evidence.offset >= 0 && it.evidence.length > 0 })
    }

    fun testKotlinDeclarationsRetainReceiverIdentityAndExcludeLexicalLocals() {
        val source =
            """
            interface Contract
            object Registry { val value = 1 }
            class Owner {
                class Nested
                fun work(input: Int) {
                    val local = input
                    fun localFunction() = local
                    class LocalClass
                    val anonymous = object { fun hidden() {} }
                    val lambda = { fun lambdaLocal() {} }
                }
            }
            typealias Alias = Owner
            val Owner.extension: Int get() = 0
            fun Owner.extend(input: Int): Int = input
            """.trimIndent()
        val result = extract(myFixture.configureByText("Declarations.kt", source))
        val entities = result.entities.associate { it.id.signature to it.id.declarationKind }
        assertEquals(SourceEntityKind.INTERFACE, entities["Contract"])
        assertEquals(SourceEntityKind.OBJECT, entities["Registry"])
        assertEquals(SourceEntityKind.PROPERTY, entities["Registry.value"])
        assertEquals(SourceEntityKind.CLASS, entities["Owner.Nested"])
        assertEquals(SourceEntityKind.FUNCTION, entities["Owner.work(Int)"])
        assertEquals(SourceEntityKind.TYPE_ALIAS, entities["Alias"])
        assertEquals(SourceEntityKind.PROPERTY, entities["Owner.extension"])
        assertEquals(SourceEntityKind.FUNCTION, entities["Owner.extend(Int)"])
        assertTrue(result.entities.all { it.packageName.isEmpty() })
        assertTrue(
            entities.keys.none {
                it.contains("local", ignoreCase = true) || it.contains("hidden") || it.contains("anonymous")
            },
        )
    }

    fun testUnsupportedScopeKeepsResolvedTargetsExternalAndMissingTargetsUnresolved() {
        val source =
            """
            class Peer { void work() {} }
            class Owner {
                Peer peer;
                Missing unresolved;
                void run() { peer.work(); }
            }
            """.trimIndent()
        val file = myFixture.configureByText("Owner.java", source)
        val location = location(file)
        val result = SourceDependencyExtractor { null }.extract(file, location)
        assertTrue(result.entities.any { it.id.signature == "Owner" })
        assertTrue(result.references.none { it.target is SourceTarget.Internal })
        assertTrue(result.references.any { it.target == SourceTarget.External("Peer") }, result.references.toString())
        assertTrue(result.references.any { it.target == SourceTarget.External("Peer.work") }, result.references.toString())
        assertTrue(result.references.any { it.target is SourceTarget.Unresolved && it.target.name.contains("Missing") })
        assertTrue(result.diagnostics.any { it.phase == "resolve" })
    }

    private fun location(file: PsiFile): SourceDependencyExtractor.SourceLocation =
        SourceDependencyExtractor.SourceLocation("fixture", "file:///src", requireNotNull(file.virtualFile).url)

    private fun extract(file: PsiFile): SourceDependencyExtractor.FileResult {
        val location = location(file)
        return SourceDependencyExtractor { candidate -> location.takeIf { candidate == file } }.extract(file, location)
    }
}
