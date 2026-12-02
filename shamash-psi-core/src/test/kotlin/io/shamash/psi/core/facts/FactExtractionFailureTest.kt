/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.facts

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.psi.JavaElementVisitor
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiField
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethod
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import io.shamash.psi.core.withJavaPsiFallback
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FactExtractionFailureTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testFailedTraversalIsNotCachedAndRetryExtractsRealDeclarations() {
        withJavaPsiFallback {
            val backing = source()
            var failure: RuntimeException? = IllegalStateException()
            var attempts = 0
            val file =
                object : PsiFile by backing {
                    override fun accept(visitor: PsiElementVisitor) {
                        attempts++
                        failure?.let { throw it }
                        backing.accept(visitor)
                    }
                }
            val first = FactExtractor.extractResult(file)
            assertTrue(first.hasErrors)
            assertTrue(first.facts.classes.isEmpty())
            assertEquals("computeFacts", first.errors.single().phase)
            assertEquals("Facts extraction failed", first.errors.single().message)
            failure = IllegalStateException("transient traversal failure")
            val second = FactExtractor.extractResult(file)
            assertEquals("transient traversal failure", second.errors.single().message)
            assertEquals(2, attempts)
            failure = null
            val recovered = FactExtractor.extractResult(file)
            assertFalse(recovered.hasErrors)
            assertEquals(listOf("matrix.Owner"), recovered.facts.classes.map { it.fqName })
            assertSame(recovered, FactExtractor.extractResult(file))
            assertEquals(3, attempts)
        }
    }

    fun testRevisionChangeDuringTraversalDiscardsOtherwiseValidFacts() {
        withJavaPsiFallback {
            val backing = source()
            var revision = backing.modificationStamp
            var changeDuringTraversal = true
            val file =
                object : PsiFile by backing {
                    override fun getModificationStamp(): Long = revision

                    override fun accept(visitor: PsiElementVisitor) {
                        backing.accept(visitor)
                        if (changeDuringTraversal) revision++
                    }
                }
            val discarded = FactExtractor.extractResult(file)
            assertTrue(discarded.hasErrors)
            assertEquals("cacheConsistency", discarded.errors.single().phase)
            assertTrue(discarded.facts.classes.isEmpty())
            assertTrue(discarded.facts.fields.isEmpty())
            assertTrue(discarded.facts.methods.isEmpty())
            assertTrue(discarded.facts.dependencies.isEmpty())
            changeDuringTraversal = false
            val recovered = FactExtractor.extractResult(file)
            assertFalse(recovered.hasErrors)
            assertEquals(listOf("matrix.Owner"), recovered.facts.classes.map { it.fqName })
            assertSame(recovered, FactExtractor.extractResult(file))
        }
    }

    fun testCancellationDuringTraversalPropagatesAndDoesNotCacheFailure() {
        withJavaPsiFallback {
            val backing = source()
            var cancel = true
            val file =
                object : PsiFile by backing {
                    override fun accept(visitor: PsiElementVisitor) {
                        if (cancel) throw ProcessCanceledException()
                        backing.accept(visitor)
                    }
                }
            assertFailsWith<ProcessCanceledException> { FactExtractor.extractResult(file) }
            cancel = false
            val result = FactExtractor.extractResult(file)
            assertFalse(result.hasErrors)
            assertEquals(listOf("matrix.Owner"), result.facts.classes.map { it.fqName })
        }
    }

    fun testIndividualBrokenDeclarationsPreserveOtherFactsAndStructuredErrors() {
        withJavaPsiFallback {
            val backing = source()
            val owner = backing.classes.single()
            val field = owner.fields.single()
            val method = owner.methods.single()
            val brokenClass =
                object : PsiClass by owner {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getQualifiedName(): String? = throw IllegalStateException()
                }
            val brokenField =
                object : PsiField by field {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getContainingClass(): PsiClass? = throw IllegalArgumentException("field unavailable")
                }
            val brokenMethod =
                object : PsiMethod by method {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getContainingClass(): PsiClass? = throw IllegalStateException()
                }
            val file =
                object : PsiFile by backing {
                    override fun accept(visitor: PsiElementVisitor) {
                        val javaVisitor = visitor as JavaElementVisitor
                        javaVisitor.visitClass(brokenClass)
                        javaVisitor.visitField(brokenField)
                        javaVisitor.visitMethod(brokenMethod)
                        backing.accept(visitor)
                    }
                }
            val result = FactExtractor.extractResult(file)
            assertTrue(result.hasErrors)
            val errors = result.errors.associateBy { it.phase }
            assertEquals(setOf("psi:visitClass", "psi:visitField", "psi:visitMethod"), errors.keys)
            assertEquals("PSI extraction error", errors.getValue("psi:visitClass").message)
            assertEquals("field unavailable", errors.getValue("psi:visitField").message)
            assertEquals("PSI extraction error", errors.getValue("psi:visitMethod").message)
            assertEquals(listOf("matrix.Owner"), result.facts.classes.map { it.fqName })
            assertEquals(listOf("count"), result.facts.fields.map { it.name })
            assertEquals(listOf("run"), result.facts.methods.map { it.name })
        }
    }

    fun testCancellationInsideDeclarationVisitorIsNotConvertedToDiagnostic() {
        withJavaPsiFallback {
            val backing = source()
            val owner = backing.classes.single()
            val broken =
                object : PsiClass by owner {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getQualifiedName(): String? = throw ProcessCanceledException()
                }
            val file =
                object : PsiFile by backing {
                    override fun accept(visitor: PsiElementVisitor) {
                        (visitor as JavaElementVisitor).visitClass(broken)
                    }
                }
            assertFailsWith<ProcessCanceledException> { FactExtractor.extractResult(file) }
        }
    }

    private fun source(): PsiJavaFile =
        myFixture.configureByText(
            "Owner.java",
            "package matrix; class Owner { private int count; void run() { count++; } }",
        ) as PsiJavaFile
}
