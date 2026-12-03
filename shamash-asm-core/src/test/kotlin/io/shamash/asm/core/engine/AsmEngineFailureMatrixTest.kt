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
import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.ConfigValidator
import io.shamash.asm.core.config.ProjectLayout
import io.shamash.asm.core.config.ValidationError
import io.shamash.asm.core.config.ValidationSeverity
import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleKey
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.schema.v1.model.UnknownRulePolicy
import io.shamash.asm.core.config.validation.v1.RuleSpec
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleRegistry
import io.shamash.asm.core.facts.query.FactIndex
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmEngineFailureMatrixTest {
    @Test
    fun registrySpecResolutionFailuresRetainMessagesAndExceptionTypes() {
        val config = config()
        for (message in listOf(null, "registry unavailable")) {
            val registry = registry { _, _ -> throw IllegalStateException(message) }
            val errors = ConfigValidator.validateSemantic(config, registry)
            val failures = errors.filter { it.message.startsWith("Failed to resolve RuleSpec") }
            assertTrue(failures.isNotEmpty(), errors.toString())
            assertTrue(failures.all { it.message.endsWith(message ?: "IllegalStateException") })
        }
    }

    @Test
    fun registrySpecValidationFailuresRetainMessagesAndExceptionTypes() {
        val config = config()
        for (message in listOf(null, "validator unavailable")) {
            val registry =
                registry { type, name ->
                    object : RuleSpec {
                        override val key = RuleKey(type, name)

                        override fun validate(
                            rulePath: String,
                            rule: RuleDef,
                            config: ShamashAsmConfigV1,
                        ): List<ValidationError> = throw IllegalStateException(message)
                    }
                }
            val errors = ConfigValidator.validateSemantic(config, registry)
            val failures = errors.filter { it.message.startsWith("Failed to validate rule") }
            assertTrue(failures.isNotEmpty(), errors.toString())
            assertTrue(failures.all { it.message.endsWith(message ?: "IllegalStateException") })
        }
    }

    @Test
    fun engineUnknownRulePolicyAliasesPreserveSeverityAndCompletion() {
        val root = Files.createTempDirectory("shamash-unknown-policy")
        try {
            val base = config()
            val unknown = RuleDef("fixture", "missing", null, true, FindingSeverity.ERROR, null, emptyMap())
            for (policy in UnknownRulePolicy.entries) {
                val cfg =
                    base.copy(
                        project = base.project.copy(validation = base.project.validation.copy(unknownRule = policy)),
                        rules = listOf(unknown),
                        baseline = base.baseline.copy(mode = BaselineMode.NONE),
                        export = base.export.copy(enabled = false),
                    )
                val result = ShamashAsmEngine().analyze(root, "fixture", cfg, FactIndex.empty())
                assertEquals(policy.name.equals("error", true), !result.isSuccess, result.errors.toString())
                assertEquals(1, result.summary.ruleStats.notFoundRuleInstances)
                assertTrue(result.findings.isEmpty())
                assertNull(result.export)
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun providerIdsAreTrimmedAndRoleQualifiedIdsRemainCompatible() {
        val base = config()
        val enabled =
            base.rules
                .filter { it.enabled }
                .map { it.type.trim() + "." + it.name.trim() }
                .toSet()
        assertTrue(enabled.isNotEmpty())
        val qualified = enabled.map { " $it.fixture " }.toSet() + setOf(" ", "unrelated.rule")
        val accepted = ConfigValidation.loadAndValidateV1(yaml().reader(), engineRuleIdsProvider = { qualified })
        assertTrue(accepted.ok, accepted.errors.toString())
        val rejected = ConfigValidation.loadAndValidateV1(yaml().reader(), engineRuleIdsProvider = { setOf(" ") })
        assertFalse(rejected.ok)
        assertTrue(rejected.errors.any { it.severity == ValidationSeverity.ERROR && it.message.contains("not implemented") })
    }

    @Test
    fun emptyBaselineDoesNotSuppressFindingsAndGeneratedBaselineSuppressesOnlyMatchingIdentity() {
        val root = Files.createTempDirectory("shamash-baseline-matrix")
        try {
            val base = config()
            val definition = RuleDef("fixture", "check", null, true, FindingSeverity.ERROR, null, emptyMap())
            val cfg =
                base.copy(
                    rules = listOf(definition),
                    baseline = base.baseline.copy(mode = BaselineMode.GENERATE, path = "baseline.json"),
                    export = base.export.copy(enabled = false),
                )
            val findings = mutableListOf<Finding>()
            val rule =
                object : Rule {
                    override val id = "fixture.check"

                    override fun evaluate(
                        facts: FactIndex,
                        rule: RuleDef,
                        config: ShamashAsmConfigV1,
                    ) = findings.toList()
                }
            val engine =
                ShamashAsmEngine(
                    object : RuleRegistry {
                        override fun all(): List<Rule> = listOf(rule)

                        override fun byId(ruleId: String): Rule? = rule.takeIf { it.id == ruleId }
                    },
                )
            val empty = engine.analyze(root, "fixture", cfg, FactIndex.empty())
            assertTrue(empty.isSuccess, empty.errors.toString())
            val verify = cfg.copy(baseline = cfg.baseline.copy(mode = BaselineMode.VERIFY))
            val original = Finding("fixture.check", "old", "", FindingSeverity.ERROR, "demo.Owner", startOffset = 5, endOffset = 8)
            findings += original
            val unfiltered = engine.analyze(root, "fixture", verify, FactIndex.empty())
            assertTrue(unfiltered.isSuccess, unfiltered.errors.toString())
            assertEquals(listOf(original.copy(filePath = "demo.Owner")), unfiltered.findings)
            assertTrue(engine.analyze(root, "fixture", cfg, FactIndex.empty()).isSuccess)
            val added = original.copy(message = "new", classFqn = "demo.NewOwner")
            findings += added
            val filtered = engine.analyze(root, "fixture", verify, FactIndex.empty())
            assertTrue(filtered.isSuccess, filtered.errors.toString())
            assertEquals(listOf(added.copy(filePath = "demo.NewOwner")), filtered.findings)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun registry(spec: (String, String) -> RuleSpec?): RuleRegistry =
        object : RuleRegistry {
            override fun all(): List<Rule> = emptyList()

            override fun byId(ruleId: String): Rule? = null

            override fun findSpec(
                type: String,
                name: String,
            ): RuleSpec? = spec(type, name)
        }

    private fun yaml(): String =
        requireNotNull(ProjectLayout::class.java.getResourceAsStream(ProjectLayout.STARTER_YML))
            .reader()
            .use { it.readText() }

    private fun config() = assertNotNull(ConfigValidation.loadAndValidateV1(yaml().reader()).config)
}
