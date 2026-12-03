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
import io.shamash.psi.core.config.validation.v1.specs.ArchForbiddenRoleDependenciesSpec
import io.shamash.psi.core.config.validation.v1.specs.DeadcodeUnusedPrivateMembersSpec
import io.shamash.psi.core.config.validation.v1.specs.PackagesRolePlacementSpec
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

    @Test
    fun namingSpecReportsInvalidOptionalParametersIndependently() {
        val cfg = minimalConfig(UnknownRulePolicyV1.ERROR, emptyList())
        val spec =
            io.shamash.psi.core.config.validation.v1.specs
                .NamingBannedSuffixesSpec()
        val rule = RuleDef("naming", "bannedSuffixes", null, true, Severity.ERROR, null, emptyMap())
        val cases =
            listOf(
                mapOf("extra" to true) to setOf("rule.params", "rule.params.banned"),
                mapOf("banned" to listOf(" "), "applyToRoles" to 1) to
                    setOf("rule.params.banned[0]", "rule.params.applyToRoles"),
                mapOf("banned" to listOf("Action"), "applyToRoles" to listOf(" ", "missing"), "caseSensitive" to 1) to
                    setOf("rule.params.applyToRoles[0]", "rule.params.applyToRoles[1]", "rule.params.caseSensitive"),
            )
        for ((params, expected) in cases) {
            assertEquals(expected, spec.validate("rule", rule.copy(params = params), cfg).map { it.path }.toSet())
        }
    }

    @Test
    fun metricSpecRejectsUnknownRolesInvalidLimitsAndRegexes() {
        val cfg = minimalConfig(UnknownRulePolicyV1.ERROR, emptyList())
        val spec =
            io.shamash.psi.core.config.validation.v1.specs
                .MetricsMaxMethodsByRoleSpec()
        val rule = RuleDef("metrics", "maxMethodsByRole", null, true, Severity.ERROR, null, emptyMap())
        for (params in listOf(emptyMap(), mapOf("limits" to emptyMap<String, Int>()))) {
            assertEquals("rule.params.limits", spec.validate("rule", rule.copy(params = params), cfg).single().path)
        }
        val params =
            mapOf(
                "extra" to true,
                "limits" to mapOf(" " to 1, "missing" to -1),
                "ignoreMethodNameRegex" to listOf(" ", "["),
            )
        val errors = spec.validate("rule", rule.copy(params = params), cfg)
        assertEquals(
            setOf(
                "rule.params",
                "rule.params.limits",
                "rule.params.limits.missing",
                "rule.params.limits.missing.v",
                "rule.params.ignoreMethodNameRegex[0]",
                "rule.params.ignoreMethodNameRegex[1]",
            ),
            errors.map { it.path }.toSet(),
        )
    }

    @Test
    fun rootPackageSpecDistinguishesMissingMalformedAndUnexpectedValues() {
        val cfg = minimalConfig(UnknownRulePolicyV1.ERROR, emptyList())
        val spec =
            io.shamash.psi.core.config.validation.v1.specs
                .PackagesRootPackageSpec()
        val rule = RuleDef("packages", "rootPackage", null, true, Severity.ERROR, null, emptyMap())
        val cases =
            listOf(
                mapOf("mode" to "bad") to setOf("rule.params.mode"),
                mapOf("mode" to "EXPLICIT", "value" to 1) to setOf("rule.params.value"),
                mapOf("mode" to "EXPLICIT") to setOf("rule.params.value"),
                mapOf("mode" to "EXPLICIT", "value" to " ") to setOf("rule.params.value"),
                mapOf("mode" to "EXPLICIT", "value" to "bad..name") to setOf("rule.params.value"),
                mapOf("mode" to "AUTO", "value" to "demo") to setOf("rule.params.mode", "rule.params.value"),
                mapOf("mode" to "EXPLICIT", "value" to "demo.service") to emptySet(),
            )
        for ((params, expected) in cases) {
            assertEquals(expected, spec.validate("rule", rule.copy(params = params), cfg).map { it.path }.toSet())
        }
    }

    @Test
    fun architectureSpecRejectsInvalidEntriesAndAcceptsEverySupportedKind() {
        val role = Role(null, 1, Matcher.PackageRegex(".*"))
        val cfg = minimalConfig(UnknownRulePolicyV1.ERROR, emptyList()).copy(roles = mapOf("app" to role))
        val spec = ArchForbiddenRoleDependenciesSpec()
        val rule = RuleDef("arch", "forbiddenRoleDependencies", null, true, Severity.ERROR, null, emptyMap())
        val valid = mapOf("from" to " app ", "to" to listOf("app"), "message" to "Review")
        val kinds = listOf("methodCall", "fieldType", "parameterType", "returnType", "extends", "implements", "annotationType")
        val validParams = mapOf("forbidden" to listOf(valid), "kinds" to kinds)
        assertTrue(spec.validate("rule", rule.copy(params = validParams), cfg).isEmpty())

        val cases =
            listOf(
                emptyMap<String, Any?>() to setOf("forbidden"),
                mapOf("forbidden" to "bad") to setOf("forbidden"),
                mapOf("forbidden" to emptyList<Any>()) to setOf("forbidden"),
                mapOf("forbidden" to listOf(1)) to setOf("forbidden[0]"),
                mapOf("forbidden" to listOf(emptyMap<String, Any>())) to setOf("forbidden[0].from", "forbidden[0].to"),
                mapOf("forbidden" to listOf(valid + ("from" to " "))) to setOf("forbidden[0].from"),
                mapOf("forbidden" to listOf(valid + ("from" to "missing"))) to setOf("forbidden[0].from"),
                mapOf("forbidden" to listOf(valid + ("to" to listOf(" ", "missing")))) to
                    setOf("forbidden[0].to[0]", "forbidden[0].to[1]"),
                mapOf("forbidden" to listOf(valid + ("message" to 1))) to setOf("forbidden[0].message"),
                mapOf("forbidden" to listOf(valid + ("message" to " "))) to setOf("forbidden[0].message"),
                mapOf("forbidden" to listOf(valid + ("extra" to true))) to setOf("forbidden[0]"),
                mapOf("forbidden" to listOf(valid), "kinds" to 1) to setOf("kinds"),
                mapOf("forbidden" to listOf(valid), "kinds" to listOf(" ", "unknown")) to setOf("kinds[0]", "kinds[1]"),
            )
        for ((params, paths) in cases) {
            val errors = spec.validate("rule", rule.copy(params = params), cfg)
            assertEquals(paths.map { "rule.params.$it" }.toSet(), errors.map { it.path }.toSet(), params.toString())
        }
    }

    @Test
    fun deadcodeSpecValidatesCheckFlagsAnnotationListsAndRegexes() {
        val role = Role(null, 1, Matcher.PackageRegex(".*"))
        val cfg = minimalConfig(UnknownRulePolicyV1.ERROR, emptyList()).copy(roles = mapOf("app" to role))
        val spec = DeadcodeUnusedPrivateMembersSpec()
        val rule = RuleDef("deadcode", "unusedPrivateMembers", null, true, Severity.ERROR, null, emptyMap())
        val valid =
            mapOf(
                "check" to mapOf("fields" to true, "methods" to false, "classes" to true),
                "ignoreRoles" to listOf(" app "),
                "ignoreNameRegex" to listOf("^unused"),
                "ignoreIfAnnotatedWithExact" to listOf("app.Keep"),
                "ignoreIfAnnotatedWithPrefix" to listOf("app."),
                "ignoreIfContainingClassAnnotatedWithExact" to listOf("app.Keep"),
                "ignoreIfContainingClassAnnotatedWithPrefix" to listOf("app."),
            )
        assertTrue(spec.validate("rule", rule, cfg).isEmpty())
        assertTrue(spec.validate("rule", rule.copy(params = valid), cfg).isEmpty())
        val cases =
            listOf(
                mapOf("check" to "bad") to setOf("check"),
                mapOf("check" to mapOf(null to true, "unknown" to false)) to setOf("check"),
                mapOf("check" to mapOf("fields" to 1)) to setOf("check.fields"),
                mapOf("check" to mapOf("methods" to 1)) to setOf("check.methods"),
                mapOf("check" to mapOf("classes" to 1)) to setOf("check.classes"),
                mapOf("ignoreRoles" to listOf(" ", "missing")) to setOf("ignoreRoles[0]", "ignoreRoles[1]"),
                mapOf("ignoreNameRegex" to listOf(" ", "[")) to setOf("ignoreNameRegex[0]", "ignoreNameRegex[1]"),
                mapOf("ignoreIfAnnotatedWithExact" to 1) to setOf("ignoreIfAnnotatedWithExact"),
                mapOf("ignoreIfAnnotatedWithPrefix" to listOf(" ")) to setOf("ignoreIfAnnotatedWithPrefix[0]"),
            )
        for ((params, paths) in cases) {
            val errors = spec.validate("rule", rule.copy(params = params), cfg)
            assertEquals(paths.map { "rule.params.$it" }.toSet(), errors.map { it.path }.toSet(), params.toString())
        }
    }

    @Test
    fun rolePlacementSpecRejectsInvalidRoleMapsAndRegexes() {
        val role = Role(null, 1, Matcher.PackageRegex(".*"))
        val cfg = minimalConfig(UnknownRulePolicyV1.ERROR, emptyList()).copy(roles = mapOf("app" to role))
        val spec = PackagesRolePlacementSpec()
        val rule = RuleDef("packages", "rolePlacement", null, true, Severity.ERROR, null, emptyMap())
        val entry = mapOf("packageRegex" to "^app")
        val valid = mapOf("expected" to mapOf(" app " to entry))
        assertTrue(spec.validate("rule", rule.copy(params = valid), cfg).isEmpty())
        val cases =
            listOf(
                emptyMap<String, Any?>() to setOf("expected"),
                mapOf("expected" to emptyMap<String, Any>()) to setOf("expected"),
                mapOf("expected" to mapOf(" " to entry)) to setOf("expected"),
                mapOf("expected" to mapOf("missing" to entry)) to setOf("expected.missing"),
                mapOf("expected" to mapOf("app" to "bad")) to setOf("expected.app"),
                mapOf("expected" to mapOf("app" to mapOf(null to 1))) to
                    setOf("expected.app", "expected.app.packageRegex"),
                mapOf("expected" to mapOf("app" to (entry + ("unknown" to true)))) to setOf("expected.app"),
                mapOf("expected" to mapOf("app" to mapOf("packageRegex" to " "))) to setOf("expected.app.packageRegex"),
                mapOf("expected" to mapOf("app" to mapOf("packageRegex" to "["))) to setOf("expected.app.packageRegex"),
            )
        for ((params, paths) in cases) {
            val errors = spec.validate("rule", rule.copy(params = params), cfg)
            assertEquals(paths.map { "rule.params.$it" }.toSet(), errors.map { it.path }.toSet(), params.toString())
        }
    }

    @Test
    fun distinctInvalidIdentifiersAndUnrelatedExecutableKeysRemainDiagnosable() {
        val rule = RuleDef("naming", "bannedSuffixes", null, true, Severity.WARNING, null, mapOf("banned" to listOf("X")))
        val role = Role(null, 1, Matcher.PackageRegex(".*"))
        val base = minimalConfig(UnknownRulePolicyV1.ERROR, listOf(rule)).copy(roles = mapOf("service" to role))
        val unrelated = setOf(RuleKey("other", "bannedSuffixes", null), RuleKey("naming", "other", "service"))
        val errors = ConfigSemanticValidatorV1.validateSemantic(base, unrelated)
        assertTrue(errors.single().message.contains("not implemented"))
        val invalid =
            base.copy(
                roles = mapOf("service" to role.copy(priority = -1)),
                rules = listOf(rule.copy(type = " "), rule.copy(name = " "), rule.copy(roles = listOf(" "))),
            )
        val paths = ConfigSemanticValidatorV1.validateSemantic(invalid, unrelated).map { it.path }.toSet()
        assertTrue(
            setOf("roles.service.priority", "rules[0].type", "rules[1].name", "rules[2].roles[0]").all { it in paths },
            paths.toString(),
        )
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
