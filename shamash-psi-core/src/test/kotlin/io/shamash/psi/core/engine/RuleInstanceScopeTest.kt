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
import io.shamash.psi.core.config.ConfigValidation
import io.shamash.psi.core.config.SchemaResources
import io.shamash.psi.core.config.schema.v1.model.Matcher
import io.shamash.psi.core.config.schema.v1.model.Role
import io.shamash.psi.core.config.schema.v1.model.RuleDef
import io.shamash.psi.core.config.schema.v1.model.RuleScope
import io.shamash.psi.core.config.schema.v1.model.Severity
import io.shamash.psi.core.config.schema.v1.model.ShamashPsiConfigV1
import io.shamash.psi.core.config.schema.v1.model.UnknownRulePolicyV1
import java.io.StringReader
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RuleInstanceScopeTest : CodeInsightFixtureTestCase<EmptyModuleFixtureBuilder<*>>() {
    fun testAuthoredRoleInclusionIntersectsInstanceRole() {
        val file = myFixture.configureByText("Sample.java", "package example; class Sample {}")
        val config = config()
        val service = Role(null, 50, Matcher.ClassNameEndsWith("Sample"))
        val never = Role(null, 50, Matcher.ClassNameEndsWith("Missing"))
        val matching =
            RuleScope(
                includeRoles = listOf("service"),
                excludeRoles = null,
                includePackages = null,
                excludePackages = null,
                includeGlobs = null,
                excludeGlobs = null,
            )
        val definition =
            RuleDef(
                "naming",
                "bannedSuffixes",
                listOf("service"),
                true,
                Severity.ERROR,
                matching,
                mapOf("banned" to listOf("Sample")),
            )
        val withRoles = config.copy(roles = mapOf("service" to service, "never" to never))
        val engine = ShamashPsiEngine()
        val positive = engine.analyzeFileResult(file, withRoles.copy(rules = listOf(definition)))
        assertTrue(positive.errors.isEmpty(), positive.errors.toString())
        assertEquals(listOf("naming.bannedSuffixes.service"), positive.findings.map { it.ruleId })

        val mismatch = definition.copy(scope = matching.copy(includeRoles = listOf("never")))
        val negative = engine.analyzeFileResult(file, withRoles.copy(rules = listOf(mismatch)))
        assertTrue(negative.errors.isEmpty(), negative.errors.toString())
        assertTrue(negative.findings.isEmpty())

        val excluded = definition.copy(scope = matching.copy(excludeRoles = listOf("service")))
        assertTrue(engine.analyzeFileResult(file, withRoles.copy(rules = listOf(excluded))).findings.isEmpty())
    }

    fun testUnknownRequiredRuleProducesRuntimeError() {
        val file = myFixture.configureByText("Sample.java", "package example; class Sample {}")
        val definition = RuleDef("missing", "rule", null, true, Severity.ERROR, null, emptyMap())
        val config =
            config().copy(
                rules = listOf(definition),
                project =
                    config().project.copy(
                        validation = config().project.validation.copy(unknownRule = UnknownRulePolicyV1.ERROR),
                    ),
            )
        val result = ShamashPsiEngine().analyzeFileResult(file, config)
        assertTrue(result.errors.any { it.phase == "rule:unknown" && it.ruleId == "missing.rule" })
        assertTrue(result.findings.isEmpty())
        assertFailsWith<IllegalStateException> { ShamashPsiEngine().analyzeFile(file, config) }
    }

    fun testUnknownOptionalRulesAndInvalidParametersKeepDiagnosticsDistinct() {
        val file = myFixture.configureByText("BadAction.java", "package example; class BadAction {}")
        val unknown = RuleDef("missing", "rule", null, true, Severity.ERROR, null, emptyMap())
        val broken = RuleDef("naming", "bannedSuffixes", null, true, Severity.ERROR, null, emptyMap())
        val base = config().copy(roles = emptyMap(), shamashExceptions = emptyList())
        val engine = ShamashPsiEngine()

        for (policy in listOf(UnknownRulePolicyV1.WARN, UnknownRulePolicyV1.IGNORE)) {
            val project = base.project.copy(validation = base.project.validation.copy(unknownRule = policy))
            val configured = base.copy(project = project, rules = listOf(unknown))
            val outcome = engine.analyzeFileResult(file, configured)
            assertTrue(outcome.errors.isEmpty(), outcome.errors.toString())
            assertTrue(outcome.findings.isEmpty())
        }
        val invalid = base.copy(rules = listOf(broken, broken, unknown.copy(enabled = false)))
        val outcome = engine.analyzeFileResult(file, invalid)
        val error = outcome.errors.single()
        assertEquals("rule:params", error.phase)
        assertEquals("naming.bannedSuffixes", error.ruleId)
        assertTrue(error.message.contains("required"))
        assertTrue(outcome.findings.isEmpty())
        assertFailsWith<IllegalStateException> { engine.analyzeFile(file, invalid) }
    }

    fun testRoleExpansionDeduplicationAndSeverityOrdering() {
        val file = myFixture.configureByText("BadAction.java", "package example; class BadAction {}")
        val role = Role(null, 50, Matcher.ClassNameEndsWith("Action"))
        val base = config().copy(roles = mapOf("app" to role), shamashExceptions = emptyList())
        val rule =
            RuleDef(
                "naming",
                "bannedSuffixes",
                listOf(" app ", "app", " "),
                true,
                Severity.WARNING,
                null,
                mapOf("banned" to listOf("action")),
            )
        val engine = ShamashPsiEngine()
        val configured =
            base.copy(
                rules =
                    listOf(
                        rule.copy(severity = Severity.INFO),
                        rule.copy(severity = Severity.ERROR),
                        rule,
                        rule,
                        rule.copy(roles = emptyList()),
                    ),
            )
        val result = engine.analyzeFileResult(file, configured)
        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertEquals(listOf("ERROR", "WARNING", "INFO"), result.findings.map { it.severity.name })
        assertTrue(result.findings.all { it.ruleId == "naming.bannedSuffixes.app" })
        assertEquals(result.findings, engine.analyzeFile(file, configured))
        val sensitive = rule.copy(params = rule.params + ("caseSensitive" to true))
        assertTrue(engine.analyzeFile(file, base.copy(rules = listOf(sensitive))).isEmpty())
    }

    fun testMalformedDirectLibraryRoleMatcherDoesNotHideUnscopedFindings() {
        val file = myFixture.configureByText("BadAction.java", "package example; class BadAction {}")
        val definition =
            RuleDef(
                "naming",
                "bannedSuffixes",
                null,
                true,
                Severity.ERROR,
                null,
                mapOf("banned" to listOf("Action")),
            )
        val base =
            config().copy(
                roles = mapOf("broken" to Role(null, 1, Matcher.PackageRegex("["))),
                shamashExceptions = emptyList(),
                rules = listOf(definition),
            )
        val engine = ShamashPsiEngine()
        val result = engine.analyzeFileResult(file, base)
        assertEquals("roleIndex:getOrBuild", result.errors.single().phase)
        assertEquals(listOf("example.BadAction"), result.findings.map { it.classFqn })
        assertFailsWith<IllegalStateException> { engine.analyzeFile(file, base) }
        val repaired = engine.analyzeFileResult(file, base.copy(roles = emptyMap()))
        assertTrue(repaired.errors.isEmpty(), repaired.errors.toString())
        assertEquals(result.findings, repaired.findings)
    }

    fun testCrashingRuleInstancesAreDeduplicatedWithoutDiscardingSuccessfulRule() {
        val file = myFixture.configureByText("BadAction.java", "package example; class BadAction {}")
        val definition =
            RuleDef(
                "naming",
                "bannedSuffixes",
                null,
                true,
                Severity.ERROR,
                null,
                mapOf("banned" to listOf("Action")),
            )
        val invalidScope = RuleScope(null, null, listOf("["), null, null, null)
        val broken = definition.copy(scope = invalidScope)
        val cfg =
            config().copy(
                roles = emptyMap(),
                shamashExceptions = emptyList(),
                rules = listOf(broken, definition, broken),
            )
        val result = ShamashPsiEngine().analyzeFileResult(file, cfg)
        val error = result.errors.single()
        assertEquals("rule:crash", error.phase)
        assertEquals("naming.bannedSuffixes", error.ruleId)
        assertTrue(error.message.contains("crashed"))
        assertEquals(listOf("example.BadAction"), result.findings.map { it.classFqn })
    }

    fun testInvalidExceptionRegexCannotSilentlySuppressFindings() {
        val file = myFixture.configureByText("BadAction.java", "package example; class BadAction {}")
        val definition =
            RuleDef(
                "naming",
                "bannedSuffixes",
                null,
                true,
                Severity.ERROR,
                null,
                mapOf("banned" to listOf("Action")),
            )
        val match =
            io.shamash.psi.core.config.schema.v1.model
                .ExceptionMatch(null, "[", null, null, null, null, null, null)
        val exception =
            io.shamash.psi.core.config.schema.v1.model.ShamashException(
                "broken",
                "invalid direct library configuration",
                null,
                match,
                listOf("naming.bannedSuffixes"),
            )
        val cfg =
            config().copy(
                roles = emptyMap(),
                shamashExceptions = listOf(exception),
                rules = listOf(definition),
            )
        val result = ShamashPsiEngine().analyzeFileResult(file, cfg)
        assertEquals("suppress:exceptions", result.errors.single().phase)
        assertEquals(listOf("example.BadAction"), result.findings.map { it.classFqn })
    }

    fun testEngineCanonicalizesRuleOutputAndSortsNullAndPresentLocations() {
        val file = myFixture.configureByText("Sample.java", "package example; class Sample {}")
        val path =
            io.shamash.artifacts.util.glob.GlobMatcher
                .normalizePath(file.virtualFile.path)
        val severity = io.shamash.artifacts.contract.FindingSeverity.ERROR
        val finding =
            io.shamash.artifacts.contract
                .Finding("fixture.original", "no owner", "", severity)
        val same = finding.copy(ruleId = "fixture.test", filePath = path)
        val named = finding.copy(message = "named", classFqn = "example.Sample")
        val member = named.copy(message = "member", memberName = "work")
        val evaluator =
            object : EngineRule {
                override val id = "fixture.test"

                override fun evaluate(
                    file: com.intellij.psi.PsiFile,
                    facts: io.shamash.psi.core.facts.model.v1.FactsIndex,
                    rule: RuleDef,
                    config: ShamashPsiConfigV1,
                ): List<io.shamash.artifacts.contract.Finding> =
                    listOf(member, same, named, finding, finding.copy(ruleId = same.ruleId), member)
            }
        val engine = ShamashPsiEngine { id -> evaluator.takeIf { it.id == id } }
        val definition = RuleDef("fixture", "test", null, true, Severity.ERROR, null, emptyMap())
        val result =
            engine.analyzeFileResult(
                file,
                config().copy(roles = emptyMap(), rules = listOf(definition), shamashExceptions = emptyList()),
            )
        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertEquals(
            listOf(same, named.copy(ruleId = evaluator.id, filePath = path), member.copy(ruleId = evaluator.id, filePath = path)),
            result.findings,
        )
    }

    fun testEngineOrdersDistinctErrorsFromUnknownAndCrashingRules() {
        val file = myFixture.configureByText("Sample.java", "package example; class Sample {}")
        val definition = RuleDef("fixture", "test", null, true, Severity.ERROR, null, emptyMap())
        val evaluator =
            object : EngineRule {
                override val id = "fixture.test"

                override fun evaluate(
                    file: com.intellij.psi.PsiFile,
                    facts: io.shamash.psi.core.facts.model.v1.FactsIndex,
                    rule: RuleDef,
                    config: ShamashPsiConfigV1,
                ): List<io.shamash.artifacts.contract.Finding> = throw IllegalStateException()
            }
        val cfg =
            config().copy(
                roles = emptyMap(),
                shamashExceptions = emptyList(),
                project = config().project.copy(validation = config().project.validation.copy(unknownRule = UnknownRulePolicyV1.ERROR)),
                rules = listOf(definition.copy(name = "unknown"), definition, definition.copy(name = "another"), definition),
            )
        val result = ShamashPsiEngine { id -> evaluator.takeIf { it.id == id } }.analyzeFileResult(file, cfg)
        assertTrue(result.findings.isEmpty())
        assertEquals(listOf("rule:crash", "rule:unknown", "rule:unknown"), result.errors.map { it.phase })
        assertEquals(listOf("fixture.test", "fixture.another", "fixture.unknown"), result.errors.map { it.ruleId })
    }

    private fun config(): ShamashPsiConfigV1 =
        SchemaResources.openReferenceYaml().reader().use {
            checkNotNull(ConfigValidation.loadAndValidateV1(StringReader(it.readText())).config)
        }
}
