/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.psi.core

import io.shamash.psi.core.config.ValidationSeverity
import io.shamash.psi.core.config.schema.v1.model.ExceptionMatch
import io.shamash.psi.core.config.schema.v1.model.Matcher
import io.shamash.psi.core.config.schema.v1.model.ProjectConfigV1
import io.shamash.psi.core.config.schema.v1.model.Role
import io.shamash.psi.core.config.schema.v1.model.RuleDef
import io.shamash.psi.core.config.schema.v1.model.RuleKey
import io.shamash.psi.core.config.schema.v1.model.RuleScope
import io.shamash.psi.core.config.schema.v1.model.Severity
import io.shamash.psi.core.config.schema.v1.model.ShamashException
import io.shamash.psi.core.config.schema.v1.model.ShamashPsiConfigV1
import io.shamash.psi.core.config.schema.v1.model.SourceGlobsV1
import io.shamash.psi.core.config.schema.v1.model.UnknownRulePolicyV1
import io.shamash.psi.core.config.schema.v1.model.ValidationConfigV1
import io.shamash.psi.core.config.validation.v1.ConfigSemanticValidatorV1
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConfigSemanticValidatorV1Test {
    @Test
    fun `unknownRule WARN emits WARNING for unknown rule spec`() {
        val config =
            minimalConfig(
                unknownRule = UnknownRulePolicyV1.WARN,
                rules =
                    listOf(
                        RuleDef(
                            type = "zz_unknown_type_1",
                            name = "zz_unknown_name_1",
                            roles = null,
                            enabled = true,
                            severity = Severity.ERROR,
                            scope = null,
                            params = emptyMap(),
                        ),
                    ),
            )

        val errors = ConfigSemanticValidatorV1.validateSemantic(config, executableRuleKeys = null)

        assertTrue(
            errors.any {
                it.severity == ValidationSeverity.WARNING &&
                    it.message.contains("zz_unknown_type_1.zz_unknown_name_1")
            },
            "expected WARNING mentioning 'zz_unknown_type_1.zz_unknown_name_1'; got: ${'$'}errors",
        )
    }

    @Test
    fun `unknownRule IGNORE suppresses unknown rule spec warnings`() {
        val config =
            minimalConfig(
                unknownRule = UnknownRulePolicyV1.IGNORE,
                rules =
                    listOf(
                        RuleDef(
                            type = "zz_unknown_type_1",
                            name = "zz_unknown_name_1",
                            roles = null,
                            enabled = true,
                            severity = Severity.ERROR,
                            scope = null,
                            params = emptyMap(),
                        ),
                    ),
            )

        val errors = ConfigSemanticValidatorV1.validateSemantic(config, executableRuleKeys = null)

        assertTrue(errors.isEmpty(), "expected no errors; got: ${'$'}errors")
    }

    @Test
    fun `unknownRule WARN emits WARNING when RuleSpec exists but engine executability set does not include it`() {
        val config =
            minimalConfig(
                unknownRule = UnknownRulePolicyV1.WARN,
                rules =
                    listOf(
                        RuleDef(
                            type = "naming",
                            name = "bannedSuffixes",
                            roles = null,
                            enabled = true,
                            severity = Severity.WARNING,
                            scope = null,
                            params = mapOf("banned" to listOf("Controller")),
                        ),
                    ),
            )

        val errors = ConfigSemanticValidatorV1.validateSemantic(config, executableRuleKeys = emptySet())

        assertTrue(
            errors.any {
                it.severity == ValidationSeverity.WARNING &&
                    it.message.contains("registered but not implemented") &&
                    it.message.contains("naming.bannedSuffixes")
            },
            "expected WARNING about executability for naming.bannedSuffixes; got: ${'$'}errors",
        )
    }

    @Test
    fun `duplicate wildcard rule definitions are rejected`() {
        val rules =
            listOf(
                RuleDef(
                    type = "naming",
                    name = "bannedSuffixes",
                    roles = null,
                    enabled = false,
                    severity = Severity.WARNING,
                    scope = null,
                    params = mapOf("banned" to listOf("X")),
                ),
                RuleDef(
                    type = "naming",
                    name = "bannedSuffixes",
                    roles = null,
                    enabled = false,
                    severity = Severity.WARNING,
                    scope = null,
                    params = mapOf("banned" to listOf("Y")),
                ),
            )

        val config = minimalConfig(unknownRule = UnknownRulePolicyV1.IGNORE, rules = rules)
        val errors = ConfigSemanticValidatorV1.validateSemantic(config, executableRuleKeys = null)

        assertTrue(
            errors.any { it.severity == ValidationSeverity.ERROR && it.message.contains("Duplicate wildcard") },
            "expected ERROR about duplicate wildcard rule; got: ${'$'}errors",
        )
    }

    @Test
    fun registeredRulesRequireExecutableBaseOrMatchingRoleKeys() {
        val role = Role(null, 1, Matcher.PackageRegex(".*"))
        val base = RuleDef("naming", "bannedSuffixes", null, true, Severity.WARNING, null, mapOf("banned" to listOf("X")))
        val config = minimalConfig(UnknownRulePolicyV1.ERROR, listOf(base)).copy(roles = mapOf("service" to role))
        val wildcard = RuleKey("naming", "bannedSuffixes", null)
        val specific = wildcard.copy(role = "service")
        val other = wildcard.copy(role = "other")
        for (keys in listOf(setOf(wildcard), setOf(specific))) {
            assertTrue(ConfigSemanticValidatorV1.validateSemantic(config, keys).isEmpty())
            val scopedConfig = config.copy(rules = listOf(base.copy(roles = listOf("service"))))
            assertTrue(ConfigSemanticValidatorV1.validateSemantic(scopedConfig, keys).isEmpty())
        }
        val scoped = config.copy(rules = listOf(base.copy(roles = listOf("service"))))
        for (policy in UnknownRulePolicyV1.entries) {
            val selected = scoped.copy(project = scoped.project.copy(validation = ValidationConfigV1(policy)))
            val errors = ConfigSemanticValidatorV1.validateSemantic(selected, setOf(other))
            when (policy) {
                UnknownRulePolicyV1.ERROR -> assertEquals(ValidationSeverity.ERROR, errors.single().severity)
                UnknownRulePolicyV1.WARN -> assertEquals(ValidationSeverity.WARNING, errors.single().severity)
                UnknownRulePolicyV1.IGNORE -> assertTrue(errors.isEmpty())
            }
        }
        val unknown = base.copy(type = "unknown")
        val unknownErrors = ConfigSemanticValidatorV1.validateSemantic(config.copy(rules = listOf(unknown)))
        assertTrue(unknownErrors.any { it.severity == ValidationSeverity.ERROR })
        assertTrue(ConfigSemanticValidatorV1.validateSemantic(config.copy(rules = listOf(unknown.copy(enabled = false)))).isEmpty())
    }

    @Test
    fun invalidScopesAndExceptionsReportTheirOwnPaths() {
        val badScope =
            RuleScope(
                listOf("missing"),
                listOf("missing"),
                listOf("["),
                listOf("["),
                listOf(" "),
                listOf(" "),
            )
        val rule = RuleDef(" ", " ", listOf(" ", "unknown", "unknown"), false, Severity.WARNING, badScope, emptyMap())
        val empty = ExceptionMatch(null, null, null, null, null, null, null, null)
        val invalid =
            empty.copy(
                fileGlob = " ",
                packageRegex = "[",
                classNameRegex = "[",
                methodNameRegex = "[",
                fieldNameRegex = "[",
                role = "missing",
            )
        val config =
            minimalConfig(UnknownRulePolicyV1.ERROR, listOf(rule)).copy(
                shamashExceptions =
                    listOf(
                        ShamashException(" ", " ", null, empty, emptyList()),
                        ShamashException("bad", "reason", null, invalid, listOf(" ", "*", "ALL")),
                    ),
            )
        val errors = ConfigSemanticValidatorV1.validateSemantic(config)
        val expected =
            setOf(
                "rules[0].type",
                "rules[0].name",
                "rules[0].roles[0]",
                "rules[0].roles[1]",
                "rules[0].roles[2]",
                "rules[0]",
                "rules[0].scope.includeRoles[0]",
                "rules[0].scope.excludeRoles[0]",
                "rules[0].scope.includePackages[0]",
                "rules[0].scope.excludePackages[0]",
                "rules[0].scope.includeGlobs[0]",
                "rules[0].scope.excludeGlobs[0]",
                "exceptions[0].id",
                "exceptions[0].reason",
                "exceptions[0].suppress",
                "exceptions[0].match",
                "exceptions[1].suppress",
                "exceptions[1].suppress[1]",
                "exceptions[1].suppress[2]",
                "exceptions[1].match.fileGlob",
                "exceptions[1].match.packageRegex",
                "exceptions[1].match.classNameRegex",
                "exceptions[1].match.methodNameRegex",
                "exceptions[1].match.fieldNameRegex",
                "exceptions[1].match.role",
            )
        assertEquals(expected, errors.map { it.path }.toSet())
        assertTrue(errors.all { it.severity == ValidationSeverity.ERROR })
        assertEquals("version", ConfigSemanticValidatorV1.validateSemantic(config.copy(version = 2)).single().path)
    }

    private fun minimalConfig(
        unknownRule: UnknownRulePolicyV1,
        rules: List<RuleDef>,
    ): ShamashPsiConfigV1 =
        ShamashPsiConfigV1(
            version = 1,
            project =
                ProjectConfigV1(
                    rootPackage = null,
                    sourceGlobs = SourceGlobsV1(include = listOf("**/*.kt"), exclude = emptyList()),
                    validation = ValidationConfigV1(unknownRule = unknownRule),
                ),
            roles = emptyMap(),
            rules = rules,
            shamashExceptions = emptyList<ShamashException>(),
        )
}
