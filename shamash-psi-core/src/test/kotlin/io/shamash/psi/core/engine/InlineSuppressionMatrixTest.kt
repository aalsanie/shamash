/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.engine

import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import kotlin.test.assertEquals

class InlineSuppressionMatrixTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testNamedJavaTargetsAndMissingMemberFallbackRemainScoped() {
        val source =
            """
            // Ordinary header
            class Sample {


                // shamash:ignore all
                void ignored() {}


                void retained() {}
                void unrelated() {}
            }
            """.trimIndent()
        val file = myFixture.configureByText("Sample.java", source)
        val suppressed =
            listOf(
                finding(owner = null, member = "ignored", rule = "arch.other"),
                finding(owner = "Sample", member = "ignored"),
            )
        val retained =
            listOf(
                finding(owner = "Sample"),
                finding(owner = "Sample", member = "absent"),
                finding(owner = "Sample", member = "retained"),
                finding(owner = "Sample", member = "unrelated"),
                finding(owner = "missing", member = "absent"),
                finding(owner = "example.", member = null),
                finding(owner = " ", member = " "),
                finding(owner = null, member = null, offset = -1),
                finding(owner = null, member = null, offset = source.length + 1),
                finding(owner = "Sample", rule = "arch.other"),
            )
        assertEquals(retained, InlineSuppressor.apply(suppressed + retained, file))
    }

    fun testJavaClassAnnotationAppliesToMissingMemberButNotExistingMember() {
        val source =
            """
            @SuppressWarnings("shamash:arch.rule")
            class Sample {
                @SuppressWarnings("shamash:all") void ignored() {}
                void retained() {}
                @SuppressWarnings("unused") void unrelated() {}
            }
            """.trimIndent()
        val file = myFixture.configureByText("Sample.java", source)
        val suppressed =
            listOf(
                finding(owner = "Sample"),
                finding(owner = "Sample", member = "missing"),
                finding(member = "ignored", rule = "arch.other"),
            )
        val retained =
            listOf(
                finding(owner = "Sample", member = "retained"),
                finding(owner = "Sample", member = "unrelated"),
                finding(owner = "Sample", rule = "arch.other"),
            )
        assertEquals(retained, InlineSuppressor.apply(suppressed + retained, file))
    }

    fun testKotlinPropertyFunctionAndFileAnnotationDoNotLeak() {
        val source =
            """
            @file:Suppress("shamash:arch.file")
            @Suppress("shamash:arch.rule")
            @Suppress("shamash:arch.other")
            fun selected() {}
            @Suppress("shamash:all")
            val property = 1
            fun retained() {}
            """.trimIndent()
        val file = myFixture.configureByText("Sample.kt", source)
        val selected = source.indexOf("selected()")
        val property = source.indexOf("property =")
        val other = source.indexOf("retained()")
        val suppressed =
            listOf(
                finding(offset = selected),
                finding(offset = selected, rule = "arch.other"),
                finding(member = "selected", rule = "arch.other"),
                finding(offset = property, rule = "arch.unrelated"),
            )
        val retained =
            listOf(
                finding(offset = other),
                finding(offset = selected, rule = "arch.file"),
                finding(offset = other, rule = "arch.file"),
                finding(member = "retained"),
                finding(member = "missing"),
            )
        assertEquals(retained, InlineSuppressor.apply(suppressed + retained, file))
    }

    fun testTextualFallbackNeverTreatsPlainTextAsSuppression() {
        val declarations =
            listOf("class", "object", "interface", "enum class", "data class", "sealed class", "annotation class")
        for (keyword in declarations) {
            val file = myFixture.configureByText("Notes.txt", "// shamash:ignore all\n$keyword Sample")
            val findings = listOf(finding(owner = "example.Sample"), finding(owner = "example.Missing"))
            assertEquals(findings, InlineSuppressor.apply(findings, file))
        }
        for (keyword in listOf("fun", "val", "var")) {
            val file = myFixture.configureByText("Notes.txt", "// shamash:ignore all\n$keyword target")
            val findings = listOf(finding(member = " target "), finding(member = "missing"))
            assertEquals(findings, InlineSuppressor.apply(findings, file))
        }
        val file = myFixture.configureByText("Empty.txt", "")
        val findings = listOf(finding(), finding(owner = "Sample"), finding(member = "missing"))
        assertEquals(findings, InlineSuppressor.apply(findings, file))
    }

    fun testMultipleLocalCommentTokensAccumulateAndRespectBoundary() {
        val source =
            """
            class Sample {
                /* shamash:ignore arch.one */ /* shamash:ignore shamash:arch.two */
                // shamash:ignore
                void target() {}

                void outside() {}
            }
            """.trimIndent()
        val file = myFixture.configureByText("Sample.java", source)
        val target = source.indexOf("void target")
        val outside = source.indexOf("void outside")
        val suppressed = listOf(finding(offset = target, rule = "arch.one"), finding(offset = target, rule = "arch.two"))
        val retained = listOf(finding(offset = target), finding(offset = outside, rule = "arch.one"))
        assertEquals(retained, InlineSuppressor.apply(suppressed + retained, file))
    }

    fun testUnresolvedJavaAnnotationCannotActAsSuppression() {
        val source =
            """
            class Sample {
                @Missing("shamash:all")
                void retained() {}
                @SuppressWarnings("shamash:arch.rule")
                void selected() {}
            }
            """.trimIndent()
        val file = myFixture.configureByText("Sample.java", source)
        val retained = finding(owner = "Sample", member = "retained")
        val selected = finding(owner = "Sample", member = "selected")
        assertEquals(listOf(retained), InlineSuppressor.apply(listOf(retained, selected), file))
    }

    fun testKotlinSuppressionRequiresMatchingLiteralToken() {
        val source =
            """
            @Suppress()
            fun empty() {}
            @Suppress("shamash:" + "arch.rule")
            fun concatenated() {}
            @Suppress("unused", "shamash:arch.rule")
            fun selected() {}
            """.trimIndent()
        val file = myFixture.configureByText("Sample.kt", source)
        val empty = finding(member = "empty")
        val concatenated = finding(member = "concatenated")
        val selected = finding(member = "selected")
        assertEquals(listOf(empty, concatenated), InlineSuppressor.apply(listOf(empty, concatenated, selected), file))
    }

    private fun finding(
        owner: String? = null,
        member: String? = null,
        offset: Int? = null,
        rule: String = "arch.rule",
    ): Finding =
        Finding(
            ruleId = rule,
            message = "fixture",
            filePath = "Sample",
            severity = FindingSeverity.ERROR,
            classFqn = owner,
            memberName = member,
            startOffset = offset,
        )
}
