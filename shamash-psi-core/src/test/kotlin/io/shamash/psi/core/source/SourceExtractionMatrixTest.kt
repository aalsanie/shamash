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

    fun testDeclarationNavigationMapsKotlinNameIdentifiersToTheirActualOwners() {
        val file =
            myFixture.configureByText(
                "Declarations.kt",
                """
                package matrix
                class Owner {
                    val value = 1
                    fun work(input: Int): Int = input
                }
                typealias Alias = Owner
                """.trimIndent(),
            )
        val extractor = SourceDependencyExtractor { location(file) }
        val declarations =
            com.intellij.psi.util.PsiTreeUtil
                .findChildrenOfType(
                    file,
                    org.jetbrains.kotlin.psi.KtNamedDeclaration::class.java,
                ).filter { it.name in setOf("Owner", "value", "work", "input", "Alias") }
        assertEquals(5, declarations.size)
        for (declaration in declarations) {
            val identifier = requireNotNull(declaration.nameIdentifier)
            assertEquals(declaration, extractor.declarationOf(identifier))
            assertEquals(declaration, extractor.declarationOf(declaration))
        }
        assertEquals(null, extractor.declarationOf(file))
    }

    fun testAnonymousJavaDeclarationsDoNotBecomeExternalArchitectureTargets() {
        val file =
            myFixture.configureByText(
                "Owner.java",
                """
                package matrix;
                class Peer {}
                class Owner {
                    void run() {
                        class Local { Peer peer; }
                        Local local = new Local();
                        local.peer = new Peer();
                    }
                }
                """.trimIndent(),
            )
        val result = SourceDependencyExtractor { null }.extract(file, location(file))
        assertTrue(result.entities.none { it.id.signature.contains("Local") })
        assertTrue(result.references.any { it.target == SourceTarget.External("matrix.Peer") })
        assertTrue(
            result.references.none {
                val target = it.target as? SourceTarget.External
                target?.name?.contains("Local") == true
            },
        )
    }

    fun testResolutionExceptionWithoutMessageRetainsIncompleteEvidence() {
        val file =
            myFixture.configureByText(
                "Owner.java",
                "package matrix; class Owner { void run() { helper(); } void helper() {} }",
            )
        val result = SourceDependencyExtractor { throw IllegalStateException() }.extract(file, location(file))
        assertTrue(
            result.diagnostics.any { it.phase == "resolve" && it.message.contains("IllegalStateException: resolution failed") },
            result.diagnostics.toString(),
        )
        assertTrue(
            result.references.any { it.target is SourceTarget.Unresolved && it.from.signature == "matrix.Owner#run()" },
            result.references.toString(),
        )
    }

    fun testCancellationDuringReferenceResolutionIsNotReportedAsUnresolved() {
        val file =
            myFixture.configureByText(
                "Owner.java",
                "package matrix; class Owner { void run() { helper(); } void helper() {} }",
            )
        kotlin.test.assertFailsWith<com.intellij.openapi.progress.ProcessCanceledException> {
            SourceDependencyExtractor { throw java.util.concurrent.CancellationException() }.extract(file, location(file))
        }
    }

    fun testInterruptedReferenceResolutionPreservesInterruptSignal() {
        val file =
            myFixture.configureByText(
                "Owner.java",
                "package matrix; class Owner { void run() { helper(); } void helper() {} }",
            )
        val extractor = SourceDependencyExtractor { throw InterruptedException("resolution interrupted") }
        try {
            kotlin.test.assertFailsWith<com.intellij.openapi.progress.ProcessCanceledException> {
                extractor.extract(file, location(file))
            }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    fun testWrappedPlatformCancellationIsNotReportedAsResolutionFailure() {
        val file =
            myFixture.configureByText(
                "Owner.java",
                "package matrix; class Owner { void run() { helper(); } void helper() {} }",
            )
        val cancellation =
            com.intellij.openapi.progress
                .ProcessCanceledException()
        val errors = listOf(cancellation, java.lang.reflect.InvocationTargetException(cancellation))
        for (failure in errors) {
            val extractor = SourceDependencyExtractor { throw failure }
            val actual =
                kotlin.test.assertFailsWith<com.intellij.openapi.progress.ProcessCanceledException> {
                    extractor.extract(file, location(file))
                }
            kotlin.test.assertSame(cancellation, actual)
        }
    }

    fun testResolutionFailureRetainsOriginalMessageAndEvidenceRange() {
        val source = "package matrix; class Owner { void run() { helper(); } void helper() {} }"
        val file = myFixture.configureByText("Owner.java", source)
        val result =
            SourceDependencyExtractor { throw IllegalArgumentException("fixture resolution failure") }
                .extract(file, location(file))
        assertTrue(result.diagnostics.any { it.message.contains("IllegalArgumentException: fixture resolution failure") })
        val evidence =
            result.references
                .first {
                    it.target is SourceTarget.Unresolved && it.from.signature == "matrix.Owner#run()"
                }.evidence
        assertTrue(evidence.offset >= 0 && evidence.length > 0)
        assertTrue(evidence.offset + evidence.length <= source.length)
    }

    fun testSelfTypesAndLocalMemberDeclarationsDoNotCreateSpuriousEntities() {
        val file =
            myFixture.configureByText(
                "Owner.java",
                """
                package matrix;
                class Peer {}
                class Owner {
                    { Owner instance = this; }
                    void work() {
                        class Local { Peer field; Peer method() { return field; } }
                        Local local = new Local();
                        local.method();
                        local.field = new Peer();
                    }
                }
                """.trimIndent(),
            )
        val result = extract(file)
        assertTrue(result.entities.none { it.id.signature.contains("Local") }, result.entities.toString())
        assertTrue(result.references.none { it.target == SourceTarget.Internal(it.from) }, result.references.toString())
        assertTrue(
            result.references.any {
                (it.target as? SourceTarget.Internal)?.entity?.signature == "matrix.Peer"
            },
            result.references.toString(),
        )
    }

    fun testPackageAndImportReferencesAreNotAttributedToDeclarations() {
        val file =
            myFixture.configureByText(
                "package-info.java",
                "@Deprecated package matrix; import java.lang.Deprecated;",
            )
        val result = extract(file)
        assertTrue(result.entities.isEmpty(), result.entities.toString())
        assertTrue(result.references.isEmpty(), result.references.toString())
    }

    fun testJavaInferredTypesAndKotlinImplicitInvocationsKeepRealTargets() {
        val java =
            myFixture.configureByText(
                "Owner.java",
                "package matrix; class Peer {} class Owner { void run() { var local = new Peer(); } }",
            )
        val javaResult = extract(java)
        assertTrue(javaResult.references.any { (it.target as? SourceTarget.Internal)?.entity?.signature == "matrix.Peer" })
        val kotlin =
            myFixture.configureByText(
                "Owner.kt",
                """
                package matrix
                class Invokable { operator fun invoke(): Int = 1 }
                class Owner {
                    fun run(target: Invokable): Int {
                        val first = target()
                        val second = target.invoke()
                        return first + second
                    }
                }
                """.trimIndent(),
            )
        val result = extract(kotlin)
        assertTrue(result.entities.any { it.id.signature == "matrix.Invokable.invoke()" })
        assertTrue(
            result.references.any {
                it.kind == SourceDependencyKind.CALL &&
                    (it.target as? SourceTarget.Internal)?.entity?.signature == "matrix.Invokable.invoke()"
            },
            result.references.toString(),
        )
    }

    fun testAnonymousAndIncompleteKotlinDeclarationsAreNotInvented() {
        val file =
            myFixture.configureByText(
                "Broken.kt",
                """
                package matrix
                typealias Broken =
                class Owner {
                    fun valid() { val anonymous = object { fun nested() {} } }
                }
                """.trimIndent(),
            )
        val result = extract(file)
        assertTrue(result.entities.any { it.id.signature == "matrix.Owner.valid()" })
        assertTrue(result.entities.none { it.id.signature.contains("nested") || it.id.signature.contains("anonymous") })
    }

    fun testDetachedDeclarationsDoNotInventOwnersOrSourceLocations() {
        val file =
            myFixture.configureByText(
                "Owner.java",
                "package matrix; class Owner { int value; void work() {} }",
            ) as com.intellij.psi.PsiJavaFile
        val owner = file.classes.single()
        val method = owner.methods.single()
        val field = owner.fields.single()
        val loc = location(file)
        val extractor = SourceDependencyExtractor { loc }
        val entityMethod =
            SourceDependencyExtractor::class.java
                .getDeclaredMethod(
                    "entity",
                    com.intellij.psi.PsiElement::class.java,
                    SourceDependencyExtractor.SourceLocation::class.java,
                ).apply { isAccessible = true }
        val targetMethod =
            SourceDependencyExtractor::class.java
                .getDeclaredMethod(
                    "resolveTargets",
                    com.intellij.psi.PsiElement::class.java,
                    Set::class.java,
                ).apply { isAccessible = true }
        val nameMethod =
            SourceDependencyExtractor::class.java
                .getDeclaredMethod(
                    "declarationName",
                    com.intellij.psi.PsiElement::class.java,
                ).apply { isAccessible = true }

        fun entity(element: com.intellij.psi.PsiElement): SourceEntity? = entityMethod.invoke(extractor, element, loc) as SourceEntity?

        fun targets(element: com.intellij.psi.PsiElement?): List<*> =
            targetMethod.invoke(extractor, element, HashSet<com.intellij.psi.PsiElement>()) as List<*>

        fun name(element: com.intellij.psi.PsiElement): String = nameMethod.invoke(extractor, element) as String
        val localOwner = psiProxy(com.intellij.psi.PsiClass::class.java, owner, mapOf("getQualifiedName" to null))
        val detachedOwner = psiProxy(com.intellij.psi.PsiClass::class.java, owner, mapOf("getContainingFile" to null))
        val anonymous = psiProxy(com.intellij.psi.PsiClass::class.java, owner, mapOf("getQualifiedName" to null, "getName" to null))
        assertEquals("Owner", name(localOwner))
        assertEquals("", name(anonymous))
        assertEquals(null, entity(localOwner))
        assertEquals(emptyList<SourceTarget>(), targets(detachedOwner))
        assertEquals(emptyList<SourceTarget>(), targets(file))
        for (clazz in listOf(null, localOwner)) {
            val orphanMethod = psiProxy(com.intellij.psi.PsiMethod::class.java, method, mapOf("getContainingClass" to clazz))
            val orphanField = psiProxy(com.intellij.psi.PsiField::class.java, field, mapOf("getContainingClass" to clazz))
            assertEquals(null, entity(orphanMethod))
            assertEquals(null, entity(orphanField))
            assertEquals("work", name(orphanMethod))
            assertEquals("value", name(orphanField))
            assertEquals(emptyList<SourceTarget>(), targets(orphanMethod))
            assertEquals(emptyList<SourceTarget>(), targets(orphanField))
        }
        val nonJava = myFixture.configureByText("Plain.txt", "unavailable package metadata")
        val noPackage = psiProxy(com.intellij.psi.PsiClass::class.java, owner, mapOf("getContainingFile" to nonJava))
        assertEquals("", requireNotNull(entity(noPackage)).packageName)
        val navigation = psiProxy(com.intellij.psi.PsiMethod::class.java, method, mapOf("getNavigationElement" to detachedOwner))
        assertEquals(navigation, extractor.declarationOf(navigation))
    }

    fun testKotlinInterfaceAndExtensionPropertyHaveStableDistinctIdentities() {
        val file =
            myFixture.configureByText(
                "Extensions.kt",
                """
                interface Contract
                val String.extension: Int get() = length
                class Owner {
                    fun work(input: Int): Int { return input + missing }
                }
                """.trimIndent(),
            )
        val result = extract(file)
        assertTrue(result.entities.any { it.id.signature == "Contract" && it.id.declarationKind == SourceEntityKind.INTERFACE })
        assertTrue(result.entities.any { it.id.signature == "String.extension" && it.id.declarationKind == SourceEntityKind.PROPERTY })
        val extractor = SourceDependencyExtractor { location(file) }
        val lexical =
            SourceDependencyExtractor::class.java
                .getDeclaredMethod(
                    "isLexicalLocalReference",
                    org.jetbrains.kotlin.psi.KtNameReferenceExpression::class.java,
                ).apply { isAccessible = true }
        val names =
            com.intellij.psi.util.PsiTreeUtil.findChildrenOfType(
                file,
                org.jetbrains.kotlin.psi.KtNameReferenceExpression::class.java,
            )
        assertEquals(true, lexical.invoke(extractor, names.single { it.text == "input" }))
        assertEquals(false, lexical.invoke(extractor, names.single { it.text == "missing" }))
    }

    fun testIncompleteAliasIsUnresolvedRatherThanInventingADeclarationTarget() {
        val file = myFixture.configureByText("Broken.kt", "package matrix\ntypealias Broken =") as org.jetbrains.kotlin.psi.KtFile
        val alias = file.declarations.filterIsInstance<org.jetbrains.kotlin.psi.KtTypeAlias>().single()
        val extractor = SourceDependencyExtractor { location(file) }
        val method =
            SourceDependencyExtractor::class.java
                .getDeclaredMethod(
                    "resolveTargets",
                    com.intellij.psi.PsiElement::class.java,
                    Set::class.java,
                ).apply { isAccessible = true }
        assertEquals(listOf(SourceTarget.Unresolved("Broken")), method.invoke(extractor, alias, HashSet<com.intellij.psi.PsiElement>()))
    }

    private fun <T : com.intellij.psi.PsiElement> psiProxy(
        type: Class<T>,
        delegate: T,
        overrides: Map<String, Any?>,
    ): T =
        type.cast(
            java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
                when {
                    method.name in overrides -> overrides[method.name]
                    method.name == "getNavigationElement" -> proxy
                    method.name == "hashCode" -> System.identityHashCode(proxy)
                    method.name == "equals" -> proxy === args?.firstOrNull()
                    else -> method.invoke(delegate, *(args ?: emptyArray()))
                }
            },
        )

    private fun location(file: PsiFile): SourceDependencyExtractor.SourceLocation =
        SourceDependencyExtractor.SourceLocation("fixture", "file:///src", requireNotNull(file.virtualFile).url)

    private fun extract(file: PsiFile): SourceDependencyExtractor.FileResult {
        val location = location(file)
        return SourceDependencyExtractor { candidate -> location.takeIf { candidate == file } }.extract(file, location)
    }
}
