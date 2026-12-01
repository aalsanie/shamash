/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.engine

import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.artifacts.params.Params
import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.schema.v1.model.ExceptionDef
import io.shamash.asm.core.config.schema.v1.model.ExceptionMatch
import io.shamash.asm.core.config.schema.v1.model.Matcher
import io.shamash.asm.core.config.schema.v1.model.RoleDef
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.schema.v1.model.UnknownRulePolicy
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleRegistry
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.model.OriginKind
import io.shamash.asm.core.facts.model.SourceLocation
import io.shamash.asm.core.facts.model.TypeRef
import io.shamash.asm.core.facts.query.FactIndex
import org.objectweb.asm.Opcodes
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmEngineBoundaryTest {
    @Test
    fun `role classification composes matchers and resolves ties deterministically`() {
        val config =
            config().copy(
                roles =
                    mapOf(
                        "zService" to RoleDef(10, null, Matcher.ClassNameEndsWith("Service")),
                        "aService" to
                            RoleDef(
                                10,
                                null,
                                Matcher.AllOf(
                                    listOf(
                                        Matcher.PackageContainsSegment("service"),
                                        Matcher.ClassNameEndsWith("Service"),
                                        Matcher.Not(Matcher.Annotation("fixture.Ignore")),
                                    ),
                                ),
                            ),
                        "annotated" to
                            RoleDef(
                                20,
                                null,
                                Matcher.AnyOf(listOf(Matcher.Annotation("fixture.Api"), Matcher.AnnotationPrefix("fixture.special."))),
                            ),
                        "fallback" to RoleDef(0, null, Matcher.PackageRegex("^app\\.")),
                        "unmatched" to RoleDef(0, null, Matcher.PackageRegex("^never\\.")),
                    ),
            )
        val facts =
            FactIndex.empty().copy(
                classes =
                    listOf(
                        clazz("app/service/OrderService"),
                        clazz("app/service/OtherService", setOf("fixture.Ignore")),
                        clazz("app/service/ApiService", setOf("fixture.Api")),
                        clazz("app/infra/Special", setOf("fixture.special.Mark")),
                        clazz("app/infra/Store"),
                        clazz("outside/Type"),
                    ),
            )
        val result = ShamashAsmEngine().analyze(Path.of("."), "fixture", config, facts, includeFactsInResult = true)
        assertTrue(result.isSuccess, result.errors.toString())
        val classified = assertNotNull(result.facts)
        assertEquals(
            mapOf(
                "app.service.OrderService" to "aService",
                "app.service.OtherService" to "zService",
                "app.service.ApiService" to "annotated",
                "app.infra.Special" to "annotated",
                "app.infra.Store" to "fallback",
            ),
            classified.classToRole,
        )
        assertEquals(emptySet(), classified.roles["unmatched"])
        assertFalse(classified.classToRole.containsKey("outside.Type"))
        assertNull(result.analysis)
        assertNull(result.export)
        val invalid = config.copy(roles = mapOf("broken" to RoleDef(0, null, Matcher.PackageRegex("["))))
        val failed = ShamashAsmEngine().analyze(Path.of("."), "fixture", invalid, facts, includeFactsInResult = true)
        assertFalse(failed.isSuccess)
        assertTrue(failed.errors.any { it.message == "Role classification failed" })
        assertTrue(assertNotNull(failed.facts).classToRole.isEmpty())
    }

    @Test
    fun `suppression requires all matcher fields to agree and preserves other findings`() {
        val candidate =
            Finding(
                "raw",
                "candidate",
                "src\\app\\Service.java",
                FindingSeverity.ERROR,
                "app.Service",
                "run",
                mapOf("classInternalName" to "app/Service", "originPath" to "build/classes/app/Service.class"),
                1,
                2,
            )
        val other =
            candidate.copy(
                message = "other",
                classFqn = "app.Other",
                data =
                    mapOf(
                        "classInternalName" to "app/Other",
                        "originPath" to "build/classes/app/Other.class",
                    ),
            )
        val missing = candidate.copy(message = "missing", classFqn = null, data = emptyMap(), filePath = "")
        val seen = mutableListOf<RuleDef>()
        val rule =
            rule { definition ->
                seen += definition
                listOf(candidate, other, missing, candidate)
            }
        val engine = ShamashAsmEngine(registry(rule))
        val scope = RuleScope(null, listOf("excluded"), null, null, null, null)
        val definition = definition().copy(roles = listOf(" service ", "excluded", "service", " "), scope = scope)
        val base = config().copy(rules = listOf(definition))
        val matching =
            match().copy(
                ruleType = "fixture",
                ruleName = "check",
                roles = listOf("service"),
                classInternalName = "app/Service",
                classNameRegex = "^app\\.Service$",
                packageRegex = "^app$",
                originPathRegex = "Service\\.class$",
                glob = "**/Service.java",
            )
        val enabled = ExceptionDef("accepted", true, matching, "reviewed")
        val result = engine.analyze(Path.of("."), "fixture", base.copy(exceptions = listOf(enabled)), FactIndex.empty())
        assertTrue(result.isSuccess, result.errors.toString())
        assertEquals(setOf("other", "missing"), result.findings.map { it.message }.toSet())
        assertTrue(result.findings.all { it.ruleId == "fixture.check.service" })
        assertEquals("", result.findings.single { it.message == "missing" }.filePath)
        assertEquals("src/app/Service.java", result.findings.single { it.message == "other" }.filePath)
        assertEquals(listOf("service"), seen.single().roles)
        assertEquals(listOf("service"), seen.single().scope?.includeRoles)
        assertEquals(1, result.summary.ruleStats.executedRuleInstances)
        assertEquals(1, result.summary.ruleStats.skippedRuleInstances)
        val mismatches =
            listOf(
                matching.copy(ruleId = "wrong"),
                matching.copy(ruleType = "wrong"),
                matching.copy(roles = listOf("different")),
                matching.copy(classInternalName = "not/Service"),
                matching.copy(classNameRegex = "^other$"),
                matching.copy(packageRegex = "^outside$"),
                matching.copy(originPathRegex = "^outside$"),
                matching.copy(glob = "**/Missing.java"),
            )
        for (mismatch in mismatches) {
            val outcome =
                engine.analyze(
                    Path.of("."),
                    "fixture",
                    base.copy(exceptions = listOf(enabled.copy(match = mismatch))),
                    FactIndex.empty(),
                )
            assertTrue(outcome.isSuccess, outcome.errors.toString())
            assertEquals(3, outcome.findings.size, mismatch.toString())
        }
        val ignored =
            engine.analyze(
                Path.of("."),
                "fixture",
                base.copy(exceptions = listOf(enabled.copy(enabled = false))),
                FactIndex.empty(),
            )
        assertEquals(3, ignored.findings.size)
        val failed =
            engine.analyze(
                Path.of("."),
                "fixture",
                base.copy(exceptions = listOf(enabled.copy(match = matching.copy(classNameRegex = "[")))),
                FactIndex.empty(),
            )
        assertFalse(failed.isSuccess)
        assertEquals(3, failed.findings.size)
        assertTrue(failed.errors.any { it.message == "Failed to apply exceptions suppression" })
    }

    @Test
    fun `rule parameter failures and unknown rules never masquerade as successful executions`() {
        val broken =
            rule { definition ->
                Params.of(definition.params).requireString("required")
                emptyList()
            }
        val engine = ShamashAsmEngine(registry(broken))
        val failed = engine.analyze(Path.of("."), "fixture", config().copy(rules = listOf(definition())), FactIndex.empty())
        assertFalse(failed.isSuccess)
        assertEquals(1, failed.summary.ruleStats.failedRuleInstances)
        assertEquals("params.required", failed.errors.single().details["at"])
        assertTrue(
            failed.errors
                .single()
                .message
                .contains("Rule param error"),
        )
        for (policy in UnknownRulePolicy.entries) {
            val base = config()
            val unknown =
                base.copy(
                    project = base.project.copy(validation = base.project.validation.copy(unknownRule = policy)),
                    rules = listOf(definition().copy(name = "missing")),
                )
            val outcome = engine.analyze(Path.of("."), "fixture", unknown, FactIndex.empty())
            assertEquals(1, outcome.summary.ruleStats.notFoundRuleInstances)
            assertEquals(0, outcome.summary.ruleStats.executedRuleInstances)
            assertEquals(policy != UnknownRulePolicy.ERROR && policy != UnknownRulePolicy.error, outcome.isSuccess)
        }
    }

    @Test
    fun `exception matching distinguishes missing metadata and unscoped rules`() {
        val full =
            Finding(
                "raw",
                "full",
                "src/app/Service.java",
                FindingSeverity.ERROR,
                "app.Service",
                null,
                mapOf("classInternalName" to "app/Service", "originPath" to "build/Service.class"),
                1,
                2,
            )
        val noMetadata = full.copy(message = "no metadata", data = emptyMap())
        val noClass = noMetadata.copy(message = "no class", classFqn = null)
        val engine = ShamashAsmEngine(registry(rule { listOf(full, noMetadata, noClass) }))
        val base = config().copy(rules = listOf(definition()))
        val all = setOf("full", "no metadata", "no class")
        val cases =
            listOf(
                match().copy(ruleId = " fixture.check ") to emptySet(),
                match().copy(ruleId = "fixture.other") to all,
                match().copy(ruleType = " fixture ") to emptySet(),
                match().copy(ruleType = "other") to all,
                match().copy(roles = listOf("service")) to all,
                match().copy(roles = listOf(" ")) to all,
                match().copy(classInternalName = "app/Service") to setOf("no metadata", "no class"),
                match().copy(classNameRegex = "^app\\.Service$") to setOf("no class"),
                match().copy(packageRegex = "^app$") to setOf("no class"),
                match().copy(originPathRegex = "^src/") to setOf("full"),
                match().copy(originPathRegex = "^build/") to setOf("no metadata", "no class"),
                match().copy(glob = "**/Service.java") to emptySet(),
                match().copy(
                    ruleId = " ",
                    ruleType = " ",
                    ruleName = " ",
                    classInternalName = " ",
                    classNameRegex = " ",
                    packageRegex = " ",
                    originPathRegex = " ",
                    glob = " ",
                ) to emptySet(),
            )
        for ((matcher, expected) in cases) {
            val exception = ExceptionDef("reviewed", true, matcher, "reviewed")
            val config = base.copy(exceptions = listOf(exception))
            val result = engine.analyze(Path.of("."), "fixture", config, FactIndex.empty())
            assertTrue(result.isSuccess, result.errors.toString())
            assertEquals(expected, result.findings.map { it.message }.toSet(), matcher.toString())
        }
    }

    private fun config(): ShamashAsmConfigV1 {
        val yaml =
            checkNotNull(javaClass.getResourceAsStream("/shamash/asm/schema/v1/shamash-asm.discovery.yml")).bufferedReader().use {
                it.readText()
            }
        val base = assertNotNull(ConfigValidation.loadAndValidateV1(yaml.reader()).config)
        return base.copy(
            rules = emptyList(),
            analysis =
                base.analysis.copy(
                    graphs = base.analysis.graphs.copy(enabled = false),
                    hotspots = base.analysis.hotspots.copy(enabled = false),
                ),
        )
    }

    private fun clazz(
        name: String,
        annotations: Set<String> = emptySet(),
    ): ClassFact =
        ClassFact(
            TypeRef.fromInternalName(name),
            Opcodes.ACC_PUBLIC,
            null,
            emptySet(),
            annotations,
            false,
            SourceLocation(OriginKind.DIR_CLASS, "$name.class"),
        )

    private fun definition(): RuleDef = RuleDef("fixture", "check", null, true, FindingSeverity.ERROR, null, emptyMap())

    private fun match(): ExceptionMatch = ExceptionMatch(null, null, null, null, null, null, null, null, null)

    private fun rule(evaluate: (RuleDef) -> List<Finding>): Rule =
        object : Rule {
            override val id = "fixture.check"

            override fun evaluate(
                facts: FactIndex,
                rule: RuleDef,
                config: ShamashAsmConfigV1,
            ): List<Finding> = evaluate(rule)
        }

    private fun registry(rule: Rule): RuleRegistry =
        object : RuleRegistry {
            override fun all(): List<Rule> = listOf(rule)

            override fun byId(ruleId: String): Rule? = rule.takeIf { ruleId == it.id }
        }
}
