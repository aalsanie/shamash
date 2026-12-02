/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.engine

import com.fasterxml.jackson.databind.ObjectMapper
import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.artifacts.params.Params
import io.shamash.asm.core.config.ConfigValidation
import io.shamash.asm.core.config.ProjectLayout
import io.shamash.asm.core.config.SchemaValidator
import io.shamash.asm.core.config.ValidationError
import io.shamash.asm.core.config.ValidationSeverity
import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import io.shamash.asm.core.config.schema.v1.model.ExportArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportToggleArtifactConfig
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.schema.v1.model.UnknownRulePolicy
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleRegistry
import io.shamash.asm.core.facts.query.FactIndex
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmExecutionPlanTest {
    @Test
    fun rulePlanDistinguishesDisabledUnknownUnscopedExcludedAndExecutedInstances() =
        withProject { project ->
            val seen = mutableListOf<RuleDef>()
            val engine =
                engine { rule ->
                    seen += rule
                    listOf(Finding("fixture.check", "observed", "src/Owner.java", FindingSeverity.ERROR, "demo.Owner", "run"))
                }
            val base = config()
            val definition = definition()
            val excluded = RuleScope(null, listOf("excluded"), null, null, null, null)
            val explicit = excluded.copy(includeRoles = listOf("selected"))
            val cfg =
                base.copy(
                    project = base.project.copy(validation = base.project.validation.copy(unknownRule = UnknownRulePolicy.WARN)),
                    rules =
                        listOf(
                            definition.copy(enabled = false),
                            definition.copy(name = "unknown"),
                            definition.copy(roles = listOf(" ")),
                            definition.copy(roles = listOf(" excluded ", "first", "first"), scope = excluded),
                            definition.copy(roles = listOf("second")),
                            definition.copy(roles = listOf("selected"), scope = explicit),
                            definition,
                        ),
                )
            val result = engine.analyze(project, "fixture", cfg, FactIndex.empty())
            assertTrue(result.isSuccess, result.errors.toString())
            assertEquals(listOf(listOf("first"), listOf("second"), listOf("selected"), null), seen.map { it.roles })
            assertEquals(listOf("first"), seen[0].scope?.includeRoles)
            assertEquals(listOf("second"), seen[1].scope?.includeRoles)
            assertEquals(explicit, seen[2].scope)
            assertNull(seen[3].scope)
            val plan = assertNotNull(assertNotNull(result.export).rulePlanPath)
            val rows = ObjectMapper().readTree(plan.toFile()).get("rules")
            assertEquals(
                listOf("DISABLED", "NOT_FOUND", "NO_ROLES", "EXCLUDED", "EXECUTED", "EXECUTED", "EXECUTED", "EXECUTED"),
                rows.map { it.get("status").asText() },
            )
            assertEquals(4, result.findings.size)
            assertEquals(4, result.summary.ruleStats.executedRuleInstances)
        }

    @Test
    fun ruleFailuresWithRequestedPlanDoNotPublishPartialReports() =
        withProject { project ->
            val config = config()
            val baseline = config.baseline.copy(mode = BaselineMode.GENERATE)
            val cfg = config.copy(baseline = baseline, rules = listOf(definition()))
            val evaluators =
                listOf<(RuleDef) -> List<Finding>>(
                    { rule ->
                        Params.of(rule.params).requireString("missing")
                        emptyList()
                    },
                    { throw IllegalStateException("rule fixture failed") },
                )
            for (evaluate in evaluators) {
                val result = engine(evaluate).analyze(project, "fixture", cfg, FactIndex.empty())
                assertFalse(result.isSuccess)
                assertEquals(1, result.summary.ruleStats.failedRuleInstances)
                assertTrue(result.errors.any { it.code.name == "BASELINE_FAILED" })
                assertTrue(result.errors.any { it.code.name == "RULE_EXECUTION_FAILED" })
                assertNull(result.export)
                assertFalse(Files.exists(project.resolve("reports")))
                assertFalse(Files.exists(project.resolve(baseline.path)))
            }
        }

    @Test
    fun registryOutageSeverityTracksUnknownRulePolicy() {
        val starter = yaml()
        for ((policy, severity) in listOf("WARN" to ValidationSeverity.WARNING, "ERROR" to ValidationSeverity.ERROR)) {
            val result =
                ConfigValidation.loadAndValidateV1(
                    starter.replace("unknownRule: ERROR", "unknownRule: $policy").reader(),
                    engineRuleIdsProvider = { throw IllegalStateException() },
                )
            val issue = result.errors.single { it.path == "project.validation.unknownRule" }
            assertEquals(severity, issue.severity)
            assertTrue(issue.message.contains("IllegalStateException"))
            assertEquals(policy == "WARN", result.ok)
            assertNotNull(result.config)
        }
        val ignored =
            ConfigValidation.loadAndValidateV1(
                starter.replace("unknownRule: ERROR", "unknownRule: IGNORE").reader(),
                engineRuleIdsProvider = { error("Registry must not be queried") },
            )
        assertTrue(ignored.ok, ignored.errors.toString())
        assertTrue(ignored.errors.isEmpty())
    }

    @Test
    fun schemaValidatorFailureWithoutMessageRetainsExceptionType() {
        val validator =
            object : SchemaValidator {
                override fun validate(raw: Any?): List<ValidationError> = throw IllegalStateException()
            }
        val result = ConfigValidation.loadAndValidateV1(yaml().reader(), schemaValidator = validator)
        assertFalse(result.ok)
        assertNull(result.config)
        assertEquals("Failed to validate schema: IllegalStateException", result.errors.single().message)
    }

    private fun definition() = RuleDef("fixture", "check", null, true, FindingSeverity.ERROR, null, emptyMap())

    private fun engine(evaluate: (RuleDef) -> List<Finding>): ShamashAsmEngine {
        val rule =
            object : Rule {
                override val id = "fixture.check"

                override fun evaluate(
                    facts: FactIndex,
                    rule: RuleDef,
                    config: ShamashAsmConfigV1,
                ): List<Finding> = evaluate(rule)
            }
        val registry =
            object : RuleRegistry {
                override fun all(): List<Rule> = listOf(rule)

                override fun byId(ruleId: String): Rule? = rule.takeIf { it.id == ruleId }
            }
        return ShamashAsmEngine(registry)
    }

    private fun yaml(): String =
        requireNotNull(ProjectLayout::class.java.getResourceAsStream(ProjectLayout.STARTER_YML)).reader().use { it.readText() }

    private fun config(): ShamashAsmConfigV1 {
        val base = assertNotNull(ConfigValidation.loadAndValidateV1(yaml().reader()).config)
        return base.copy(
            baseline = base.baseline.copy(mode = BaselineMode.NONE),
            export =
                base.export.copy(
                    outputDir = "reports",
                    artifacts = ExportArtifactsConfig(rulePlan = ExportToggleArtifactConfig(true)),
                ),
        )
    }

    private fun withProject(action: (Path) -> Unit) {
        val project = Files.createTempDirectory("shamash-plan-coverage")
        try {
            action(project)
        } finally {
            project.toFile().deleteRecursively()
        }
    }
}
