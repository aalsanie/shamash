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

    fun testMissingVirtualFileAndUnavailableTextRangeKeepStableFacts() {
        withJavaPsiFallback {
            val backing = source()
            val original = backing.classes.single()
            val declaration =
                object : PsiClass by original {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getTextRange(): com.intellij.openapi.util.TextRange = throw IllegalStateException()
                }
            val file =
                object : PsiFile by backing {
                    override fun getVirtualFile(): com.intellij.openapi.vfs.VirtualFile? = null

                    override fun accept(visitor: PsiElementVisitor) {
                        (visitor as JavaElementVisitor).visitClass(declaration)
                    }
                }
            val result = FactExtractor.extractResult(file)
            assertFalse(result.hasErrors, result.errors.toString())
            val fact = result.facts.classes.single()
            assertEquals("matrix.Owner", fact.fqName)
            assertEquals("Owner.java", fact.filePath)
            assertEquals(null, fact.textRange)
            assertSame(result, FactExtractor.extractResult(file))
        }
    }

    fun testBrokenMethodAndConstructorResolutionRetainsOtherMethodFacts() {
        withJavaPsiFallback {
            val backing =
                myFixture.configureByText(
                    "Owner.java",
                    "package matrix; class Peer {} class Owner { void run() { run(); new Peer(); } }",
                ) as PsiJavaFile
            val owner = backing.classes.single { it.name == "Owner" }
            val method = owner.methods.single()
            val body = requireNotNull(method.body)
            val call =
                com.intellij.psi.util.PsiTreeUtil.findChildOfType(
                    body,
                    com.intellij.psi.PsiMethodCallExpression::class.java,
                )!!
            val creation =
                com.intellij.psi.util.PsiTreeUtil.findChildOfType(
                    body,
                    com.intellij.psi.PsiNewExpression::class.java,
                )!!
            val brokenCall =
                object : com.intellij.psi.PsiMethodCallExpression by call {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun resolveMethod(): PsiMethod? = throw IllegalStateException("method unavailable")
                }
            val brokenCreation =
                object : com.intellij.psi.PsiNewExpression by creation {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getClassReference(): com.intellij.psi.PsiJavaCodeReferenceElement? = throw IllegalStateException()
                }
            val wrappedBody =
                object : com.intellij.psi.PsiCodeBlock by body {
                    override fun accept(visitor: PsiElementVisitor) {
                        val javaVisitor = visitor as JavaElementVisitor
                        javaVisitor.visitMethodCallExpression(brokenCall)
                        javaVisitor.visitNewExpression(brokenCreation)
                        body.accept(visitor)
                    }
                }
            val wrappedMethod =
                object : PsiMethod by method {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getBody(): com.intellij.psi.PsiCodeBlock = wrappedBody
                }
            val file =
                object : PsiFile by backing {
                    override fun accept(visitor: PsiElementVisitor) {
                        (visitor as JavaElementVisitor).visitMethod(wrappedMethod)
                    }
                }
            val result = FactExtractor.extractResult(file)
            val errors = result.errors.associateBy { it.phase }
            assertEquals(setOf("psi:visitMethodCallExpression", "psi:visitNewExpression"), errors.keys)
            assertEquals("method unavailable", errors.getValue("psi:visitMethodCallExpression").message)
            assertEquals("PSI extraction error", errors.getValue("psi:visitNewExpression").message)
            assertEquals(listOf("run"), result.facts.methods.map { it.name })
            assertTrue(result.facts.dependencies.any { it.toTypeFqn == "matrix.Peer" && it.detail == "new" })
        }
    }

    fun testEngineReportsExtractionFailureBeforeTraversalAndKeepsStructuredDiagnostics() {
        val backing = source()
        val config =
            io.shamash.psi.core.config.SchemaResources
                .openReferenceYaml()
                .reader()
                .use {
                    requireNotNull(
                        io.shamash.psi.core.config.ConfigValidation
                            .loadAndValidateV1(it)
                            .config,
                    )
                }.copy(rules = emptyList(), roles = emptyMap(), shamashExceptions = emptyList())
        val file =
            object : PsiFile by backing {
                override fun getModificationStamp(): Long = throw IllegalStateException()
            }
        val result =
            io.shamash.psi.core.engine
                .ShamashPsiEngine()
                .analyzeFileResult(file, config)
        assertTrue(result.hasErrors)
        assertTrue(result.findings.isEmpty())
        assertEquals("facts:extractResult", result.errors.single().phase)
        assertEquals("Engine error", result.errors.single().message)
    }

    fun testEngineKeepsFindingsWhenInlineSuppressionCannotReadSource() {
        withJavaPsiFallback {
            val backing = source()
            val base =
                io.shamash.psi.core.config.SchemaResources.openReferenceYaml().reader().use {
                    requireNotNull(
                        io.shamash.psi.core.config.ConfigValidation
                            .loadAndValidateV1(it)
                            .config,
                    )
                }
            val rule =
                io.shamash.psi.core.config.schema.v1.model.RuleDef(
                    "naming",
                    "bannedSuffixes",
                    null,
                    true,
                    io.shamash.psi.core.config.schema.v1.model.Severity.ERROR,
                    null,
                    mapOf("banned" to listOf("Owner")),
                )
            val config = base.copy(rules = listOf(rule), roles = emptyMap(), shamashExceptions = emptyList())
            val file =
                object : PsiFile by backing {
                    override fun getText(): String = throw IllegalStateException("source unavailable")
                }
            val result =
                io.shamash.psi.core.engine
                    .ShamashPsiEngine()
                    .analyzeFileResult(file, config)
            assertEquals(listOf("matrix.Owner"), result.findings.map { it.classFqn })
            assertEquals("suppress:inline", result.errors.single().phase)
            assertEquals("source unavailable", result.errors.single().message)
        }
    }

    fun testUnqualifiedDeclarationsAndOrphanMembersDoNotInventOwners() {
        withJavaPsiFallback {
            val backing = source()
            val owner = backing.classes.single()
            val unqualified =
                object : PsiClass by owner {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getQualifiedName(): String? = null
                }
            val field = owner.fields.single()
            val orphanField =
                object : PsiField by field {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getContainingClass(): PsiClass? = null
                }
            val method = owner.methods.single()
            val orphanMethod =
                object : PsiMethod by method {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getContainingClass(): PsiClass? = null
                }
            val localField =
                object : PsiField by field {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getContainingClass(): PsiClass = unqualified
                }
            val localMethod =
                object : PsiMethod by method {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getContainingClass(): PsiClass = unqualified
                }
            val file =
                object : PsiFile by backing {
                    override fun accept(visitor: PsiElementVisitor) {
                        val java = visitor as JavaElementVisitor
                        java.visitClass(unqualified)
                        java.visitField(orphanField)
                        java.visitMethod(orphanMethod)
                        java.visitField(localField)
                        java.visitMethod(localMethod)
                        backing.accept(visitor)
                    }
                }
            val result = FactExtractor.extractResult(file)
            assertFalse(result.hasErrors, result.errors.toString())
            assertEquals(listOf("matrix.Owner"), result.facts.classes.map { it.fqName })
            assertEquals(listOf("count"), result.facts.fields.map { it.name })
            assertEquals(listOf("run"), result.facts.methods.map { it.name })
        }
    }

    fun testUnavailableClassNameAndModifiersRetainQualifiedIdentity() {
        withJavaPsiFallback {
            val backing = source()
            val owner = backing.classes.single()
            val declaration =
                object : PsiClass by owner {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getName(): String? = null

                    override fun getModifierList(): com.intellij.psi.PsiModifierList? = null
                }
            val field = owner.fields.single()
            val wrappedField =
                object : PsiField by field {
                    override fun acceptChildren(visitor: PsiElementVisitor) = Unit

                    override fun getModifierList(): com.intellij.psi.PsiModifierList? = null
                }
            val file =
                object : PsiFile by backing {
                    override fun accept(visitor: PsiElementVisitor) {
                        val java = visitor as JavaElementVisitor
                        java.visitClass(declaration)
                        java.visitField(wrappedField)
                    }
                }
            val result = FactExtractor.extractResult(file)
            assertFalse(result.hasErrors, result.errors.toString())
            val clazz = result.facts.classes.single()
            assertEquals("matrix.Owner", clazz.fqName)
            assertEquals("Owner", clazz.simpleName)
            assertTrue(clazz.annotationsFqns.isEmpty())
            assertTrue(
                result.facts.fields
                    .single()
                    .annotationsFqns
                    .isEmpty(),
            )
        }
    }

    fun testVirtualFileLookupFailureDoesNotDiscardOtherwiseValidFacts() {
        withJavaPsiFallback {
            val backing = source()
            var first = true
            val file =
                object : PsiFile by backing {
                    override fun getVirtualFile(): com.intellij.openapi.vfs.VirtualFile? {
                        if (first) {
                            first = false
                            throw IllegalStateException("file identity unavailable")
                        }
                        return backing.virtualFile
                    }
                }
            val result = FactExtractor.extractResult(file)
            assertFalse(result.hasErrors, result.errors.toString())
            assertEquals(listOf("matrix.Owner"), result.facts.classes.map { it.fqName })
            assertSame(result, FactExtractor.extractResult(file))
        }
    }

    fun testEnginePropagatesCancellationAndPreservesPartialExtractionDiagnostics() {
        withJavaPsiFallback {
            val backing = source()
            val base =
                io.shamash.psi.core.config.SchemaResources
                    .openReferenceYaml()
                    .reader()
                    .use {
                        requireNotNull(
                            io.shamash.psi.core.config.ConfigValidation
                                .loadAndValidateV1(it)
                                .config,
                        )
                    }.copy(rules = emptyList(), roles = emptyMap(), shamashExceptions = emptyList())
            val engine =
                io.shamash.psi.core.engine
                    .ShamashPsiEngine()
            var cancel = false
            val file =
                object : PsiFile by backing {
                    override fun getModificationStamp(): Long = backing.modificationStamp + 1

                    override fun accept(visitor: PsiElementVisitor) {
                        if (cancel) throw ProcessCanceledException()
                        throw IllegalStateException("unavailable traversal")
                    }
                }
            val result = engine.analyzeFileResult(file, base)
            assertTrue(result.hasErrors)
            assertTrue(result.findings.isEmpty())
            assertEquals("facts:computeFacts", result.errors.single().phase)
            assertEquals("unavailable traversal", result.errors.single().message)
            assertFailsWith<IllegalStateException> { engine.analyzeFile(file, base) }
            cancel = true
            assertFailsWith<ProcessCanceledException> { engine.analyzeFileResult(file, base) }
        }
    }

    fun testInlineSuppressionCancellationPropagatesWithoutPublishingFindings() {
        withJavaPsiFallback {
            val backing = source()
            val base =
                io.shamash.psi.core.config.SchemaResources.openReferenceYaml().reader().use {
                    requireNotNull(
                        io.shamash.psi.core.config.ConfigValidation
                            .loadAndValidateV1(it)
                            .config,
                    )
                }
            val rule =
                io.shamash.psi.core.config.schema.v1.model.RuleDef(
                    "naming",
                    "bannedSuffixes",
                    null,
                    true,
                    io.shamash.psi.core.config.schema.v1.model.Severity.ERROR,
                    null,
                    mapOf("banned" to listOf("Owner")),
                )
            val config = base.copy(rules = listOf(rule), roles = emptyMap(), shamashExceptions = emptyList())
            val file =
                object : PsiFile by backing {
                    override fun getText(): String = throw ProcessCanceledException()
                }
            assertFailsWith<ProcessCanceledException> {
                io.shamash.psi.core.engine
                    .ShamashPsiEngine()
                    .analyzeFileResult(file, config)
            }
        }
    }

    fun testUastOwnershipFallsBackToActualJavaOrKotlinSourceWhenParentIsUnavailable() {
        val method =
            FactExtractor::class.java
                .getDeclaredMethod("containingClassFqnOfU", org.jetbrains.uast.UElement::class.java)
                .apply { isAccessible = true }
        val javaFile = source()
        val javaField =
            javaFile.classes
                .single()
                .fields
                .single()

        fun element(
            source: com.intellij.psi.PsiElement? = null,
            javaPsi: com.intellij.psi.PsiElement? = null,
            parent: org.jetbrains.uast.UElement? = null,
        ): org.jetbrains.uast.UElement =
            java.lang.reflect.Proxy.newProxyInstance(
                org.jetbrains.uast.UElement::class.java.classLoader,
                arrayOf(org.jetbrains.uast.UElement::class.java),
            ) { _, called, _ ->
                when (called.name) {
                    "getSourcePsi" -> source
                    "getJavaPsi" -> javaPsi
                    "getUastParent" -> parent
                    else -> null
                }
            } as org.jetbrains.uast.UElement

        fun owner(value: org.jetbrains.uast.UElement): String? = method.invoke(FactExtractor, value) as String?
        assertNullOwner(owner(element()))
        assertEquals("matrix.Owner", owner(element(javaPsi = javaField)))
        assertEquals("matrix.Owner", owner(element(source = javaField, parent = element())))
        val kotlin =
            myFixture.configureByText(
                "Owner.kt",
                """
                package matrix
                class Outer {
                    class Inner { val marker = 1 }
                    val anonymous = object { val hidden = 2 }
                }
                """.trimIndent(),
            )
        val properties =
            com.intellij.psi.util.PsiTreeUtil
                .findChildrenOfType(kotlin, org.jetbrains.kotlin.psi.KtProperty::class.java)
        val marker = properties.single { it.name == "marker" }
        val hidden = properties.single { it.name == "hidden" }
        assertEquals("matrix.Outer.Inner", owner(element(source = requireNotNull(marker.initializer))))
        assertNullOwner(owner(element(source = requireNotNull(hidden.initializer))))
        val defaultPackage = myFixture.configureByText("Default.kt", "class Default { val marker = 1 }")
        val property =
            com.intellij.psi.util.PsiTreeUtil
                .findChildOfType(defaultPackage, org.jetbrains.kotlin.psi.KtProperty::class.java)
        assertEquals("Default", owner(element(source = requireNotNull(requireNotNull(property).initializer))))
    }

    private fun assertNullOwner(value: String?) {
        assertEquals(null, value)
    }

    fun testMissingSignatureAndVisibilityMetadataUseDocumentedFallbacks() {
        val owner = source().classes.single()
        val method = owner.methods.single()
        val noReturn =
            object : PsiMethod by method {
                override fun getReturnType(): com.intellij.psi.PsiType? = null
            }
        val javaSignature =
            FactExtractor::class.java
                .getDeclaredMethod("buildSignature", PsiMethod::class.java)
                .apply { isAccessible = true }
        assertEquals("run():void", javaSignature.invoke(FactExtractor, noReturn))
        val visibility =
            FactExtractor::class.java
                .getDeclaredMethod("visibilityOf", com.intellij.psi.PsiElement::class.java)
                .apply { isAccessible = true }
        assertEquals(io.shamash.psi.core.facts.model.v1.Visibility.PACKAGE_PRIVATE, visibility.invoke(FactExtractor, null))
        assertEquals(io.shamash.psi.core.facts.model.v1.Visibility.PACKAGE_PRIVATE, visibility.invoke(FactExtractor, owner.nameIdentifier))
        val uastSignature =
            FactExtractor::class.java
                .getDeclaredMethod("buildSignature", org.jetbrains.uast.UMethod::class.java)
                .apply { isAccessible = true }
        for (constructor in listOf(false, true)) {
            val uast =
                java.lang.reflect.Proxy.newProxyInstance(
                    org.jetbrains.uast.UMethod::class.java.classLoader,
                    arrayOf(org.jetbrains.uast.UMethod::class.java),
                ) { _, called, _ ->
                    when (called.name) {
                        "getUastParameters" -> emptyList<Any>()
                        "getName" -> "fixture"
                        "getReturnType" -> null
                        "isConstructor" -> constructor
                        else -> null
                    }
                } as org.jetbrains.uast.UMethod
            assertEquals(if (constructor) "fixture()" else "fixture():void", uastSignature.invoke(FactExtractor, uast))
        }
    }

    fun testBlankAndSelfDependenciesAreIgnoredAndNullDetailsRemainStable() {
        val dependencyType = io.shamash.psi.core.facts.model.v1.DependencyKind::class.java
        val add =
            FactExtractor::class.java
                .getDeclaredMethod(
                    "addDep",
                    List::class.java,
                    String::class.java,
                    String::class.java,
                    dependencyType,
                    String::class.java,
                    com.intellij.openapi.util.TextRange::class.java,
                    String::class.java,
                ).apply { isAccessible = true }
        val out = mutableListOf<io.shamash.psi.core.facts.model.v1.DependencyFact>()
        val kind =
            io.shamash.psi.core.facts.model.v1.DependencyKind.entries
                .first()
        for (target in listOf("matrix.Owner", " ", "matrix.Peer")) {
            add.invoke(FactExtractor, out, "matrix.Owner", target, kind, "Owner.java", null, null)
        }
        assertEquals(listOf("matrix.Peer"), out.map { it.toTypeFqn })
        val key =
            FactExtractor::class.java
                .getDeclaredMethod("depKey", io.shamash.psi.core.facts.model.v1.DependencyFact::class.java)
                .apply { isAccessible = true }
        assertEquals("matrix.Owner|matrix.Peer|${kind.name}|Owner.java||", key.invoke(FactExtractor, out.single()))
    }

    private fun source(): PsiJavaFile =
        myFixture.configureByText(
            "Owner.java",
            "package matrix; class Owner { private int count; void run() { count++; } }",
        ) as PsiJavaFile
}
