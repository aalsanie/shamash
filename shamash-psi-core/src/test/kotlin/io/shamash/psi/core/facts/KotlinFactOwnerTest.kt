/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.facts

import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import io.shamash.psi.core.facts.model.v1.DependencyKind
import io.shamash.psi.core.withJavaPsiFallback
import kotlin.test.assertTrue

class KotlinFactOwnerTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testKotlinPropertiesMethodsAndNestedClassesRetainTheirOwners() {
        val file =
            myFixture.configureByText(
                "Sample.kt",
                """
                package example

                class Parent {
                    val label: String = "label"

                    fun echo(input: String): String = input

                    class Nested {
                        fun nested(input: String): String = input
                    }
                }
                """.trimIndent(),
            )

        val result = FactExtractor.extractResult(file)
        val facts = result.facts

        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertTrue(facts.classes.any { it.fqName == "example.Parent" })
        assertTrue(facts.classes.any { it.fqName == "example.Parent.Nested" })
        assertTrue(facts.fields.any { it.name == "label" && it.containingClassFqn == "example.Parent" })
        assertTrue(facts.methods.any { it.name == "echo" && it.containingClassFqn == "example.Parent" })
        assertTrue(facts.methods.any { it.name == "nested" && it.containingClassFqn == "example.Parent.Nested" })
        assertTrue(
            facts.dependencies.any {
                it.fromClassFqn == "example.Parent" && it.kind == DependencyKind.PARAMETER_TYPE
            },
        )
    }

    fun testAnonymousObjectMembersAreNotAttributedToOuterClass() {
        val file =
            myFixture.configureByText(
                "Anonymous.kt",
                """
                package example

                class Parent {
                    val task = object : Runnable {
                        override fun run() {}
                    }
                }
                """.trimIndent(),
            )

        val result = FactExtractor.extractResult(file)

        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertTrue(
            result.facts.methods.none { it.name == "run" && it.containingClassFqn == "example.Parent" },
        )
    }

    fun testJavaMembersKeepTheirOriginalContainingClass() {
        val file =
            myFixture.configureByText(
                "Sample.java",
                """
                package example;

                class Parent {
                    String label;
                    String echo(String input) { return input; }
                }
                """.trimIndent(),
            )

        val result = FactExtractor.extractResult(file)
        val facts = result.facts

        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertTrue(facts.fields.any { it.name == "label" && it.containingClassFqn == "example.Parent" })
        assertTrue(facts.methods.any { it.name == "echo" && it.containingClassFqn == "example.Parent" })
    }

    fun testJavaFactsCaptureVisibilityInheritanceAnnotationsAndCalls() {
        val file =
            myFixture.addFileToProject(
                "example/Owner.java",
                """
                package example;
                @interface Marker {}
                interface Contract { Peer convert(Peer input); }
                class Base {}
                class Peer {
                    Peer() {}
                    void work() {}
                }
                @Marker class Owner extends Base implements Contract {
                    @Marker private Peer field;
                    protected static final int COUNT = 1;
                    @Marker public Peer convert(Peer input) {
                        input.work();
                        Peer result = new Peer();
                        return result;
                    }
                    private void hidden() {}
                    protected void protectedMethod() {}
                    void packageMethod() {}
                    public static void main(String[] args) {}
                }
                """.trimIndent(),
            )
        val result = FactExtractor.extractResult(file)
        assertTrue(result.errors.isEmpty(), result.errors.toString())
        val facts = result.facts
        val owner = facts.classes.single { it.fqName == "example.Owner" }
        kotlin.test.assertEquals("example.Base", owner.superClassFqn)
        assertTrue("example.Contract" in owner.interfacesFqns)
        assertTrue("example.Marker" in owner.annotationsFqns)
        assertTrue(owner.hasMainMethod)
        val fields = facts.fields.filter { it.containingClassFqn == owner.fqName }.associateBy { it.name }
        assertTrue(fields.getValue("COUNT").isStatic)
        assertTrue(fields.getValue("COUNT").isFinal)
        kotlin.test.assertEquals("example.Peer", fields.getValue("field").typeFqn)
        kotlin.test.assertEquals("PRIVATE", fields.getValue("field").visibility.name)
        val methods = facts.methods.filter { it.containingClassFqn == owner.fqName }.associateBy { it.name }
        kotlin.test.assertEquals("PRIVATE", methods.getValue("hidden").visibility.name)
        kotlin.test.assertEquals("PROTECTED", methods.getValue("protectedMethod").visibility.name)
        kotlin.test.assertEquals("PUBLIC", methods.getValue("convert").visibility.name)
        assertTrue(methods.getValue("main").isStatic)
        val convert = methods.getValue("convert")
        kotlin.test.assertEquals(listOf("example.Peer"), convert.parameterTypeFqns)
        kotlin.test.assertEquals("example.Peer", convert.returnTypeFqn)
        assertTrue("example.Marker" in convert.annotationsFqns)
        val dependencies = facts.dependencies.filter { it.fromClassFqn == owner.fqName }
        for ((kind, target) in listOf(
            DependencyKind.EXTENDS to "example.Base",
            DependencyKind.IMPLEMENTS to "example.Contract",
            DependencyKind.ANNOTATION_TYPE to "example.Marker",
            DependencyKind.FIELD_TYPE to "example.Peer",
            DependencyKind.PARAMETER_TYPE to "example.Peer",
            DependencyKind.RETURN_TYPE to "example.Peer",
            DependencyKind.METHOD_CALL to "example.Peer",
        )) {
            assertTrue(dependencies.any { it.kind == kind && it.toTypeFqn == target }, "$kind -> $target: $dependencies")
        }
        assertTrue(dependencies.any { it.detail == "call:work" })
        assertTrue(
            facts.methods.any { it.containingClassFqn == "example.Peer" && it.isConstructor },
            "Expected an explicit Peer constructor in the extracted methods",
        )
        assertTrue(
            dependencies.any {
                it.kind == DependencyKind.METHOD_CALL && it.detail == "new" && it.toTypeFqn == "example.Peer"
            },
            "Expected a constructor dependency to example.Peer: $dependencies",
        )
        kotlin.test.assertSame(result, FactExtractor.extractResult(file))
    }

    fun testJavaPsiFallbackRetainsInheritanceVisibilityAnnotationsAndCalls() {
        withJavaPsiFallback {
            testJavaFactsCaptureVisibilityInheritanceAnnotationsAndCalls()
        }
    }

    fun testIncompleteJavaCallsAndMainCandidatesRetainOnlyResolvedFacts() {
        val file =
            myFixture.configureByText(
                "Variants.java",
                """
                package matrix;
                class Peer { Peer() {} void work() {} }
                class InstanceMain { public void main(String[] args) {} }
                class PrivateMain { private static void main(String[] args) {} }
                class EmptyMain { public static void main() {} }
                class Variants {
                    Peer[] peers;
                    int[] numbers;
                    java.util.List<Peer> list;
                    void work() {
                        missingMethod();
                        new Missing();
                        Peer[] local = new Peer[1];
                        class Local { int value; void hidden() {} }
                        Runnable anonymous = new Runnable() { public void run() {} };
                    }
                }
                """.trimIndent(),
            )
        val result = FactExtractor.extractResult(file)
        assertTrue(result.errors.isEmpty(), result.errors.toString())
        val facts = result.facts
        val candidates = facts.classes.filter { it.simpleName.endsWith("Main") }
        kotlin.test.assertEquals(3, candidates.size)
        assertTrue(candidates.none { it.hasMainMethod })
        val fields = facts.fields.filter { it.containingClassFqn == "matrix.Variants" }.associateBy { it.name }
        kotlin.test.assertEquals("matrix.Peer[]", fields.getValue("peers").typeFqn)
        kotlin.test.assertEquals("int[]", fields.getValue("numbers").typeFqn)
        val deps = facts.dependencies.filter { it.fromClassFqn == "matrix.Variants" }
        assertTrue(deps.any { it.kind == DependencyKind.FIELD_TYPE && it.toTypeFqn == "matrix.Peer" })
        assertTrue(deps.none { it.kind == DependencyKind.METHOD_CALL && it.toTypeFqn.endsWith(".Missing") })
        assertTrue(facts.dependencies.none { it.fromClassFqn == it.toTypeFqn })
    }

    fun testIncompleteJavaCallsAndMainCandidatesWithJavaFallback() {
        withJavaPsiFallback {
            testIncompleteJavaCallsAndMainCandidatesRetainOnlyResolvedFacts()
        }
    }

    fun testUnresolvedKotlinCallOwnerFallbackDoesNotInventClassNames() {
        val factory =
            org.jetbrains.kotlin.psi
                .KtPsiFactory(project)
        val resolver = io.shamash.psi.core.facts.kotlin.KotlinAnalysisCallOwnerResolver
        val expressions =
            listOf(
                "missing()",
                "unknown.missing()",
                "(unknown.missing())",
                "unknown?.missing()",
                "unknown",
                "42",
            )
        for (expression in expressions) {
            val psi = factory.createExpression(expression)
            assertTrue(resolver.resolveOwnerClassFqn(psi) == null, expression)
        }
    }

    fun testUnsupportedTextHasNoInventedFacts() {
        val file = myFixture.configureByText("Notes.txt", "class Pretend { void fake() {} }")
        val result = FactExtractor.extractResult(file)
        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertTrue(result.facts.classes.isEmpty())
        assertTrue(result.facts.methods.isEmpty())
        assertTrue(result.facts.fields.isEmpty())
        assertTrue(result.facts.dependencies.isEmpty())
    }
}
