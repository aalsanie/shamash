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

class InlineSuppressorTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testJavaStringLiteralIsNotCommentSuppression() {
        assertKept(
            "Sample.java",
            """
            class Sample {
                String text = "// shamash:ignore all";
            }
            """.trimIndent(),
        )
    }

    fun testKotlinRawStringLiteralIsNotFileWideSuppression() {
        assertKept(
            "Sample.kt",
            "val text = \"\"\"shamash:ignore all\"\"\"\nclass Sample",
        )
    }

    fun testKotlinStringContainingAnnotationIsNotSuppression() {
        assertKept(
            "Sample.kt",
            "val text = \"@Suppress(\\\"shamash:all\\\")\"\nclass Sample",
        )
    }

    fun testCommentLookingTextInMultilineKotlinStringIsIgnored() {
        assertKept(
            "Sample.kt",
            listOf("val text = \"\"\"", "// shamash:ignore all", "\"\"\"", "class Sample").joinToString("\n"),
        )
    }

    fun testKotlinSuppressAnnotationSupportsMultipleArguments() {
        assertSuppressed(
            "Sample.kt",
            "@Suppress(\"unused\", \"shamash:arch.rule\")\nclass Sample",
        )
    }

    fun testKotlinSuppressAnnotationDoesNotAffectAdjacentDeclaration() {
        assertKept(
            "Sample.kt",
            "@Suppress(\"shamash:arch.rule\")\nclass First\nclass Sample",
        )
    }

    fun testActualLineCommentSuppressesFile() {
        assertSuppressed(
            "Sample.kt",
            "// shamash:ignore arch.rule\nclass Sample",
        )
    }

    fun testActualBlockCommentSuppressesFile() {
        assertSuppressed(
            "Sample.java",
            "/* shamash:ignore arch.rule */\nclass Sample {}",
        )
    }

    fun testInlineCommentSuppressesNearbyDeclaration() {
        assertSuppressed(
            "Sample.kt",
            "val ignored = 0 // shamash:ignore arch.rule\nclass Sample",
        )
    }

    fun testActualKotlinSuppressAnnotationStillWorks() {
        assertSuppressed(
            "Sample.kt",
            "@Suppress(\"shamash:arch.rule\")\nclass Sample",
        )
    }

    fun testOtherRulesAreNotSuppressedByActualComment() {
        assertKept(
            "Sample.kt",
            "// shamash:ignore arch.different\nclass Sample",
        )
    }

    fun testFileWideAndLocalCommentsApplyOnlyToSelectedFindings() {
        val source =
            """
            // shamash:ignore arch.one, shamash:arch.two
            class First {}
            class Second {
                // shamash:ignore all
                void near() {}


                void distant() {}
            }
            """.trimIndent()
        val file = myFixture.configureByText("Second.java", source)

        fun finding(
            rule: String,
            member: String,
            offset: Int?,
        ) = Finding(
            ruleId = rule,
            message = member,
            filePath = "Second.java",
            severity = FindingSeverity.ERROR,
            classFqn = "Second",
            memberName = member,
            startOffset = offset,
        )
        val findings =
            listOf(
                finding("arch.one", "distant", null),
                finding("arch.two", "distant", null),
                finding("arch.other", "near", null),
                finding("arch.other", "distant", null),
                finding("arch.other", "missing", source.indexOf("class First")),
            )
        assertEquals(listOf(findings[3], findings[4]), InlineSuppressor.apply(findings, file))
        assertEquals(emptyList<Finding>(), InlineSuppressor.apply(emptyList(), file))
    }

    fun testJavaAnnotationSuppressesOnlyMatchingNamedOwner() {
        val source =
            """
            class Example {
                @SuppressWarnings({"unused", "shamash:arch.rule"})
                void ignored() {}
                @SuppressWarnings("shamash:all")
                int ignoredField;
                @Deprecated
                void retained() {}
            }
            """.trimIndent()
        val file = myFixture.configureByText("Example.java", source)

        fun finding(
            rule: String,
            name: String,
        ) = Finding(
            ruleId = rule,
            message = name,
            filePath = "Example.java",
            severity = FindingSeverity.ERROR,
            classFqn = "Example",
            memberName = name,
        )
        val findings =
            listOf(
                finding("arch.rule", "ignored"),
                finding("arch.other", "ignored"),
                finding("arch.other", "ignoredField"),
                finding("arch.rule", "retained"),
            )
        assertEquals(listOf(findings[1], findings[3]), InlineSuppressor.apply(findings, file))
    }

    fun testKotlinAnnotationAndFileCommentAllDoNotLeakIntoOtherFiles() {
        assertSuppressed("Sample.kt", "// shamash:ignore all\nclass Sample")
        assertSuppressed("Sample.kt", "@Suppress(\"shamash:all\")\nclass Sample")
        assertKept("Sample.kt", "// shamash:ignore\nclass Sample")
        assertKept("Sample.kt", "@Deprecated(\"shamash:all\")\nclass Sample")
        assertKept("Sample.kt", "@Suppress(\"unused\")\nclass Sample")
        assertKept("Sample.kt", "class Sample")
    }

    fun testKotlinAnnotationFallbackUsesAnchorWhenFindingHasNoNamedOwner() {
        val source = "@Suppress(\"shamash:arch.rule\")\nclass Sample\nclass Other"
        val file = myFixture.configureByText("Sample.kt", source)
        val first =
            Finding(
                ruleId = "arch.rule",
                message = "first",
                filePath = "Sample.kt",
                severity = FindingSeverity.ERROR,
                startOffset = source.indexOf("Sample"),
            )
        val other = first.copy(message = "other", startOffset = source.indexOf("Other"))
        val unmatched = first.copy(ruleId = "arch.other")
        val unknown = first.copy(message = "unknown", startOffset = null)
        assertEquals(listOf(other, unmatched, unknown), InlineSuppressor.apply(listOf(first, other, unmatched, unknown), file))
    }

    fun testMultilineBlockDirectiveAppliesToNearbyButNotDistantDeclaration() {
        val source =
            """
            class Sample {
                /*
                 * shamash:ignore arch.rule
                 */
                void nearby() {}


                void distant() {}
            }
            """.trimIndent()
        val file = myFixture.configureByText("Sample.java", source)
        val near =
            Finding(
                ruleId = "arch.rule",
                message = "near",
                filePath = "Sample.java",
                severity = FindingSeverity.ERROR,
                classFqn = "Sample",
                memberName = "nearby",
                startOffset = source.indexOf("void nearby"),
            )
        val far = near.copy(message = "far", memberName = "distant", startOffset = source.indexOf("void distant"))
        val unrelated = near.copy(ruleId = "arch.other")
        val findings = listOf(near, far, unrelated)
        assertEquals(listOf(far, unrelated), InlineSuppressor.apply(findings, file))
    }

    fun testEmptyFileAndMissingAnchorsNeverSuppressFindings() {
        val file = myFixture.configureByText("Empty.java", "")
        val finding = Finding("arch.rule", "missing", "Empty.java", FindingSeverity.ERROR)
        val findings =
            listOf(
                finding,
                finding.copy(classFqn = "unknown.Owner"),
                finding.copy(memberName = "missing"),
                finding.copy(startOffset = -1),
            )
        assertEquals(findings, InlineSuppressor.apply(findings, file))
    }

    fun testLocalCommentsAndAnnotationsRequireMatchingRuleEvenWithoutClassIdentity() {
        val source =
            """
            class Sample {
                // shamash:ignore arch.other
                @SuppressWarnings("shamash:arch.rule")
                void work() {}
                void untouched() {}
            }
            """.trimIndent()
        val file = myFixture.configureByText("Sample.java", source)
        val finding = Finding("arch.rule", "member", "Sample.java", FindingSeverity.ERROR, memberName = "work")
        val other = finding.copy(ruleId = "arch.unrelated")
        val untouched = finding.copy(memberName = "untouched")
        assertEquals(listOf(other, untouched), InlineSuppressor.apply(listOf(finding, other, untouched), file))
    }

    fun testKotlinFileAnnotationAndUnknownDeclarationDoNotSuppressUnrelatedFindings() {
        val file =
            myFixture.configureByText(
                "Sample.kt",
                "@file:Suppress(\"shamash:arch.rule\")\nclass Sample",
            )
        val finding = Finding("arch.rule", "missing", "Sample.kt", FindingSeverity.ERROR)
        assertEquals(listOf(finding), InlineSuppressor.apply(listOf(finding), file))
    }

    fun testUnresolvedAnnotationAndOutOfRangeKotlinAnchorDoNotSuppress() {
        val java = myFixture.configureByText("Example.java", "@MissingAnnotation(\"shamash:all\") class Example {}")
        val finding = Finding("arch.rule", "example", "Example.java", FindingSeverity.ERROR, classFqn = "Example")
        assertEquals(listOf(finding), InlineSuppressor.apply(listOf(finding), java))
        val kotlin = myFixture.configureByText("Example.kt", "@Suppress(\"shamash:arch.rule\")\nclass Example")
        val unknown = finding.copy(classFqn = null, startOffset = kotlin.textLength + 1)
        assertEquals(listOf(unknown), InlineSuppressor.apply(listOf(unknown), kotlin))
        val unmatched = finding.copy(classFqn = ".")
        assertEquals(listOf(unmatched), InlineSuppressor.apply(listOf(unmatched), java))
    }

    private fun assertKept(
        name: String,
        source: String,
    ) = assertCount(name, source, 1)

    private fun assertSuppressed(
        name: String,
        source: String,
    ) = assertCount(name, source, 0)

    private fun assertCount(
        name: String,
        source: String,
        expected: Int,
    ) {
        val file = myFixture.configureByText(name, source)
        val finding =
            Finding(
                ruleId = "arch.rule",
                message = "test",
                filePath = name,
                severity = FindingSeverity.ERROR,
                classFqn = "Sample",
                startOffset = source.indexOf("class Sample"),
            )
        assertEquals(expected, InlineSuppressor.apply(listOf(finding), file).size)
    }
}
