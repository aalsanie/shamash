/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.source

import com.intellij.psi.PsiClass
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PsiTypeClassReferencesTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testNestedGenericsWildcardAndArrayPreserveInnerClass() {
        val file =
            myFixture.configureByText(
                "Types.java",
                """
                package demo;
                class Repository {}
                class Box<T> {}
                class Pair<K, V> {}
                class Uses {
                    Pair<Repository, Box<? extends Repository[]>> dependencies;
                }
                """.trimIndent(),
            )
        val cls =
            PsiTreeUtil
                .findChildrenOfType(file, PsiClass::class.java)
                .first { it.name == "Uses" }
        val type = cls.fields.single().type
        val result = PsiTypeClassReferences.collect(type)
        assertFalse(result.truncated)
        assertTrue(result.classes.any { it.qualifiedName == "demo.Repository" })
        assertTrue(result.classes.any { it.qualifiedName == "demo.Box" })
        assertTrue(result.classes.any { it.qualifiedName == "demo.Pair" })
    }

    fun testSelfReferentialTypeBoundsTerminate() {
        val file =
            myFixture.configureByText(
                "Bounded.java",
                """
                package demo;
                class Repository {}
                class Bounded<T extends Comparable<T> & java.util.List<Repository>> {
                    T field;
                }
                """.trimIndent(),
            )
        val cls =
            PsiTreeUtil
                .findChildrenOfType(file, PsiClass::class.java)
                .first { it.name == "Bounded" }
        val result = PsiTypeClassReferences.collect(cls.fields.single().type)
        assertFalse(result.truncated)
        assertTrue(result.classes.any { it.qualifiedName == "demo.Repository" })
    }

    fun testIntersectionDisjunctionAndCapturedWildcardTraverseEveryBound() {
        val file =
            myFixture.configureByText(
                "Bounds.java",
                "package demo; interface Left {} interface Right {} class Uses { Left left; Right right; }",
            )
        val owner = PsiTreeUtil.findChildrenOfType(file, PsiClass::class.java).single { it.name == "Uses" }
        val fields = owner.fields.associateBy { it.name }
        val left = fields.getValue("left").type
        val right = fields.getValue("right").type
        val manager = file.manager
        val intersection =
            com.intellij.psi.PsiIntersectionType
                .createIntersection(left, right)
        val disjunction = com.intellij.psi.PsiDisjunctionType(listOf(left, right), manager)
        for (type in listOf(intersection, disjunction)) {
            val result = PsiTypeClassReferences.collect(type)
            assertFalse(result.truncated)
            kotlin.test.assertEquals(setOf("demo.Left", "demo.Right"), result.classes.map { it.qualifiedName }.toSet())
        }
        val wildcard =
            com.intellij.psi.PsiWildcardType
                .createExtends(manager, left)
        val captured =
            com.intellij.psi.PsiCapturedWildcardType
                .create(wildcard, owner)
        val result = PsiTypeClassReferences.collect(captured)
        assertFalse(result.truncated)
        kotlin.test.assertEquals(listOf("demo.Left"), result.classes.map { it.qualifiedName })
        val unbounded =
            com.intellij.psi.PsiWildcardType
                .createUnbounded(manager)
        assertTrue(PsiTypeClassReferences.collect(unbounded).classes.isEmpty())
    }

    fun testPrimitiveUnresolvedAndUnboundedTypesDoNotInventClassReferences() {
        val file =
            myFixture.configureByText(
                "Unknown.java",
                "package demo; class Unknown<T> { int number; Missing missing; }",
            )
        val owner = PsiTreeUtil.findChildrenOfType(file, PsiClass::class.java).single { it.name == "Unknown" }
        for (field in owner.fields) {
            val result = PsiTypeClassReferences.collect(field.type)
            assertFalse(result.truncated)
            assertTrue(result.classes.isEmpty())
        }
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            PsiTypeClassReferences.collect(owner.fields.first().type, maxDepth = 0)
        }
    }

    fun testExceededRecursionDepthIsExplicitlyTruncated() {
        val file =
            myFixture.configureByText(
                "Deep.java",
                "package demo; class Deep { java.util.List<java.util.List<String>> nested; }",
            )
        val cls =
            PsiTreeUtil
                .findChildrenOfType(file, PsiClass::class.java)
                .first { it.name == "Deep" }
        val result = PsiTypeClassReferences.collect(cls.fields.single().type, maxDepth = 1)
        assertTrue(result.truncated)
    }
}
