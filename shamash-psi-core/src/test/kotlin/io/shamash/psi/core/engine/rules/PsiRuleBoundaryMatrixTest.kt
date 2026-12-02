/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core.engine.rules

import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightFixtureTestCase
import io.shamash.artifacts.params.ParamError
import io.shamash.psi.core.config.schema.v1.model.ProjectConfigV1
import io.shamash.psi.core.config.schema.v1.model.RuleDef
import io.shamash.psi.core.config.schema.v1.model.Severity
import io.shamash.psi.core.config.schema.v1.model.ShamashPsiConfigV1
import io.shamash.psi.core.config.schema.v1.model.SourceGlobsV1
import io.shamash.psi.core.config.schema.v1.model.UnknownRulePolicyV1
import io.shamash.psi.core.config.schema.v1.model.ValidationConfigV1
import io.shamash.psi.core.facts.model.v1.ClassFact
import io.shamash.psi.core.facts.model.v1.FactsIndex
import io.shamash.psi.core.facts.model.v1.MethodFact
import io.shamash.psi.core.facts.model.v1.Visibility
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PsiRuleBoundaryMatrixTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testNamingFiltersAndCaseSensitivityAreIndependent() {
        val file = myFixture.configureByText("Sample.java", "class Sample {}")
        val facts = facts()
        val evaluator = NamingBannedSuffixesRule()
        val base = rule("naming", "bannedSuffixes", mapOf("banned" to listOf(" ACTION ")))
        assertEquals(3, evaluator.evaluate(file, facts, base, config()).size)
        val sensitive = base.copy(params = base.params + ("caseSensitive" to true))
        assertTrue(evaluator.evaluate(file, facts, sensitive, config()).isEmpty())
        val selected = base.copy(params = base.params + ("applyToRoles" to listOf("api")))
        val findings = evaluator.evaluate(file, facts, selected, config())
        assertEquals(listOf("example.ApiAction"), findings.map { it.classFqn })
        assertEquals("api", findings.single().data["role"])
        val noRoles = base.copy(params = base.params + ("applyToRoles" to emptyList<String>()))
        assertEquals(3, evaluator.evaluate(file, facts, noRoles, config()).size)
    }

    fun testRolePlacementValidatesNestedMapsAndSkipsUnclassifiedOwners() {
        val file = myFixture.configureByText("Sample.java", "class Sample {}")
        val facts = facts()
        val evaluator = PackagesRolePlacementRule()
        val base = rule("packages", "rolePlacement", mapOf("expected" to mapOf("api" to mapOf("packageRegex" to "^api$"))))
        assertEquals(listOf("example.ApiAction"), evaluator.evaluate(file, facts, base, config()).map { it.classFqn })
        val accepted = base.copy(params = mapOf("expected" to mapOf("api" to mapOf("packageRegex" to "^example$"))))
        assertTrue(evaluator.evaluate(file, facts, accepted, config()).isEmpty())
        for (expected in listOf(emptyMap<String, Any>(), mapOf(" " to mapOf("packageRegex" to "^api$")))) {
            assertTrue(evaluator.evaluate(file, facts, base.copy(params = mapOf("expected" to expected)), config()).isEmpty())
        }
        for (expected in listOf(mapOf("api" to 1), mapOf("api" to mapOf(null to "ignored")))) {
            assertFailsWith<ParamError> {
                evaluator.evaluate(file, facts, base.copy(params = mapOf("expected" to expected)), config())
            }
        }
    }

    fun testMethodMetricsCountVisibilityAndIgnoreConstructorsAndDuplicates() {
        val file = myFixture.configureByText("Sample.java", "class Sample {}")
        val owner = "example.ApiAction"
        val public = method(owner, "open", Visibility.PUBLIC)
        val private = method(owner, "hidden", Visibility.PRIVATE)
        val protected = method(owner, "derived", Visibility.PROTECTED)
        val internal = method(owner, "local", Visibility.PACKAGE_PRIVATE)
        val constructor = method(owner, "ApiAction", Visibility.PUBLIC).copy(isConstructor = true)
        val members = listOf(public, public, private, protected, internal, constructor)
        val otherMembers =
            listOf(
                method("example.OtherAction", "open", Visibility.PUBLIC),
                method("example.FreeAction", "open", Visibility.PUBLIC),
                method("missing.Owner", "open", Visibility.PUBLIC),
            )
        val facts = facts().copy(methods = members + otherMembers)
        val evaluator = MetricsMaxMethodsByRoleRule()
        val base = rule("metrics", "maxMethodsByRole", mapOf("limits" to mapOf("api" to 0)))
        val cases =
            listOf(
                listOf("declaredMethods") to 4,
                listOf("publicMethods") to 1,
                listOf("privateMethods") to 1,
                listOf("publicMethods", "privateMethods") to 2,
            )
        for ((kinds, count) in cases) {
            val configured = base.copy(params = base.params + ("countKinds" to kinds))
            val finding = evaluator.evaluate(file, facts, configured, config()).single()
            assertEquals(owner, finding.classFqn)
            assertEquals(count.toString(), finding.data["actual"])
        }
        val ignored = base.copy(params = base.params + ("ignoreMethodNameRegex" to listOf("^open$", "^hidden$")))
        assertEquals("2", evaluator.evaluate(file, facts, ignored, config()).single().data["actual"])
        val invalid =
            listOf(
                mapOf("limits" to emptyMap<String, Int>()),
                mapOf("limits" to mapOf(" " to 0)),
                base.params + ("ignoreMethodNameRegex" to listOf("[")),
            )
        for (params in invalid) {
            assertFailsWith<ParamError> { evaluator.evaluate(file, facts, base.copy(params = params), config()) }
        }
    }

    fun testBlankSuffixesAndUnclassifiedRoleFilters() {
        val file = myFixture.configureByText("Sample.java", "class Sample {}")
        val evaluator = NamingBannedSuffixesRule()
        val empty = rule("naming", "bannedSuffixes", mapOf("banned" to listOf(" ")))
        assertTrue(evaluator.evaluate(file, facts(), empty, config()).isEmpty())
        val base = empty.copy(params = mapOf("banned" to listOf("Action"), "applyToRoles" to listOf(" ")))
        assertEquals(3, evaluator.evaluate(file, facts(), base, config()).size)
        val unmatched = base.copy(params = base.params + ("applyToRoles" to listOf("missing")))
        assertTrue(evaluator.evaluate(file, facts(), unmatched, config()).isEmpty())
    }

    fun testMethodCountAtLimitIsNotViolation() {
        val file = myFixture.configureByText("Sample.java", "class Sample {}")
        val facts = facts().copy(methods = listOf(method("example.ApiAction", "open", Visibility.PUBLIC)))
        val evaluator = MetricsMaxMethodsByRoleRule()
        val base = rule("metrics", "maxMethodsByRole", mapOf("limits" to mapOf("api" to 1)))
        assertTrue(evaluator.evaluate(file, facts, base, config()).isEmpty())
        val strict = base.copy(params = mapOf("limits" to mapOf(" api " to 0)))
        assertEquals("1", evaluator.evaluate(file, facts, strict, config()).single().data["actual"])
    }

    fun testRootPackageHeaderUsesFileNameFallbackAndCrLfOffsets() {
        val backing = myFixture.configureByText("Sample.java", "package outside; class Sample {}")
        val header = "/* header */\r\n// header\r\npackage outside;\r\nclass Sample {}"
        val file =
            object : com.intellij.psi.PsiFile by backing {
                override fun getVirtualFile(): com.intellij.openapi.vfs.VirtualFile? = null

                override fun getText(): String = header
            }
        val rule = rule("packages", "rootPackage", mapOf("mode" to "EXPLICIT", "value" to "example"))
        val finding = PackagesRootPackageRule().evaluate(file, facts(), rule, config()).single()
        assertEquals("Sample.java", finding.filePath)
        assertEquals(header.indexOf("package "), finding.startOffset)
        assertEquals(header.indexOf("package ") + "package".length, finding.endOffset)
        assertEquals("outside", finding.data["package"])
    }

    fun testRootPackageStopsAtEverySupportedDeclarationAndIgnoresLeadingAnnotations() {
        val backing = myFixture.configureByText("Sample.java", "class Sample {}")
        val evaluator = PackagesRootPackageRule()
        val selected = rule("packages", "rootPackage", mapOf("mode" to "EXPLICIT", "value" to "example"))
        for (header in listOf(
            "interface Item {}",
            "object Item",
            "enum Item {}",
            "fun item() {}",
            "private class Item {}",
            "protected class Item {}",
            "public class Item {}",
            "unrecognized",
        )) {
            val file =
                object : com.intellij.psi.PsiFile by backing {
                    override fun getText(): String = header + "\npackage outside;"
                }
            assertTrue(evaluator.evaluate(file, facts(), selected, config()).isEmpty(), header)
        }
        val annotated =
            object : com.intellij.psi.PsiFile by backing {
                override fun getText(): String = "@file:JvmName(\"Sample\")\npackage outside\nclass Sample"
            }
        assertEquals("outside", evaluator.evaluate(annotated, facts(), selected, config()).single().data["package"])
        val blank =
            object : com.intellij.psi.PsiFile by backing {
                override fun getText(): String = ""
            }
        assertTrue(evaluator.evaluate(blank, facts(), selected, config()).isEmpty())
    }

    private fun facts(): FactsIndex {
        val classes =
            listOf("ApiAction", "OtherAction", "FreeAction").map {
                ClassFact("example.$it", "example", it, emptySet(), null, emptySet(), false, "src/$it.java")
            }
        return FactsIndex(
            classes,
            emptyList(),
            emptyList(),
            emptyList(),
            mapOf("api" to setOf("example.ApiAction"), "other" to setOf("example.OtherAction")),
            mapOf("example.ApiAction" to "api", "example.OtherAction" to "other"),
        )
    }

    private fun method(
        owner: String,
        name: String,
        visibility: Visibility,
    ): MethodFact =
        MethodFact(
            owner,
            name,
            "$name():void",
            visibility,
            false,
            false,
            false,
            null,
            emptyList(),
            emptySet(),
            "src/Sample.java",
        )

    private fun rule(
        type: String,
        name: String,
        params: Map<String, Any?>,
    ): RuleDef = RuleDef(type, name, null, true, Severity.ERROR, null, params)

    private fun config(): ShamashPsiConfigV1 =
        ShamashPsiConfigV1(
            1,
            ProjectConfigV1(
                null,
                SourceGlobsV1(emptyList(), emptyList()),
                ValidationConfigV1(UnknownRulePolicyV1.IGNORE),
            ),
            emptyMap(),
            emptyList(),
            emptyList(),
        )
}
