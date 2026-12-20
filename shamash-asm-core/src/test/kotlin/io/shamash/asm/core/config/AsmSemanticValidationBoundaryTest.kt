/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.config

import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.asm.core.config.schema.v1.model.BaselineConfig
import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import io.shamash.asm.core.config.schema.v1.model.ExceptionDef
import io.shamash.asm.core.config.schema.v1.model.ExceptionMatch
import io.shamash.asm.core.config.schema.v1.model.ExportAnalysisArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportFormat
import io.shamash.asm.core.config.schema.v1.model.GlobSet
import io.shamash.asm.core.config.schema.v1.model.GodClassWeights
import io.shamash.asm.core.config.schema.v1.model.Matcher
import io.shamash.asm.core.config.schema.v1.model.OverallWeights
import io.shamash.asm.core.config.schema.v1.model.RoleDef
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ScanScope
import io.shamash.asm.core.config.schema.v1.model.ScoreThresholds
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.schema.v1.model.UnknownRulePolicy
import io.shamash.asm.core.config.validation.v1.ConfigSemanticValidatorV1
import io.shamash.asm.core.config.validation.v1.specs.ApiForbiddenAnnotationUsageSpec
import io.shamash.asm.core.config.validation.v1.specs.ArchAllowedRoleDependenciesSpec
import io.shamash.asm.core.config.validation.v1.specs.ArchForbiddenRoleDependenciesSpec
import io.shamash.asm.core.config.validation.v1.specs.OriginForbiddenJarDependenciesSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AsmSemanticValidationBoundaryTest {
    @Test
    fun `deprecated scan scope stays valid and is reported as a warning`() {
        val base = validConfig()
        assertTrue(ConfigSemanticValidatorV1.validateSemantic(base).isEmpty())
        for (scope in listOf(ScanScope.PROJECT_ONLY, ScanScope.ALL_SOURCES)) {
            val current = base.copy(project = base.project.copy(scan = base.project.scan.copy(scope = scope)))
            assertTrue(ConfigSemanticValidatorV1.validateSemantic(current).isEmpty(), scope.name)
        }

        @Suppress("DEPRECATION")
        val deprecated = base.project.scan.copy(scope = ScanScope.PROJECT_WITH_EXTERNAL_BUCKETS)
        val issue = ConfigSemanticValidatorV1.validateSemantic(base.copy(project = base.project.copy(scan = deprecated))).single()

        assertEquals(ValidationSeverity.WARNING, issue.severity)
        assertEquals("project.scan.scope", issue.path)
        assertTrue(issue.message.contains("deprecated and reads the same classes as PROJECT_ONLY"), issue.message)

        val yaml = discoveryYaml().replace("scope: PROJECT_ONLY", "scope: PROJECT_WITH_EXTERNAL_BUCKETS")
        val loaded = ConfigValidation.loadAndValidateV1(yaml.reader())
        assertTrue(loaded.ok, loaded.errors.toString())
        assertEquals(listOf("project.scan.scope"), loaded.errors.map { it.path })
    }

    @Test
    fun `typed configuration reports invalid project scope role and exception paths`() {
        val base = validConfig()
        val badMatcher =
            Matcher.AllOf(
                listOf(
                    Matcher.AnyOf(emptyList()),
                    Matcher.AllOf(emptyList()),
                    Matcher.Not(Matcher.PackageRegex("[")),
                    Matcher.PackageRegex(" "),
                    Matcher.PackageContainsSegment(" "),
                    Matcher.ClassNameEndsWith(" "),
                    Matcher.Annotation(" "),
                    Matcher.AnnotationPrefix(" "),
                ),
            )
        val config =
            base.copy(
                project =
                    base.project.copy(
                        bytecode =
                            base.project.bytecode.copy(
                                roots = listOf(" "),
                                outputsGlobs = GlobSet(listOf(" "), listOf(" ")),
                                jarGlobs = GlobSet(listOf(" "), listOf(" ")),
                            ),
                        scan = base.project.scan.copy(maxClasses = 0, maxJarBytes = -1, maxClassBytes = 0),
                    ),
                roles = mapOf(" " to RoleDef(0, null, Matcher.PackageRegex(".*")), "bad" to RoleDef(101, null, badMatcher)),
                rules =
                    listOf(
                        rule().copy(
                            scope =
                                RuleScope(
                                    listOf(" ", "missing"),
                                    listOf(" ", "missing"),
                                    listOf("["),
                                    listOf(" "),
                                    listOf(" "),
                                    listOf(" "),
                                ),
                        ),
                    ),
                exceptions =
                    listOf(
                        ExceptionDef(" ", true, ExceptionMatch(null, null, null, null, null, null, null, null, null), " "),
                        ExceptionDef(
                            "bad",
                            true,
                            ExceptionMatch(null, "graph", null, listOf(" ", "missing"), " ", "[", "[", "[", " "),
                            "reason",
                        ),
                    ),
                baseline = BaselineConfig(BaselineMode.VERIFY, " "),
            )
        val errors = ConfigSemanticValidatorV1.validateSemantic(config)
        val expected =
            setOf(
                "project.bytecode.roots[0]",
                "project.bytecode.outputsGlobs.include[0]",
                "project.bytecode.outputsGlobs.exclude[0]",
                "project.bytecode.jarGlobs.include[0]",
                "project.bytecode.jarGlobs.exclude[0]",
                "project.scan.maxClasses",
                "project.scan.maxJarBytes",
                "project.scan.maxClassBytes",
                "roles. ",
                "roles.bad.priority",
                "roles.bad.match.allOf[0].anyOf",
                "roles.bad.match.allOf[1].allOf",
                "roles.bad.match.allOf[2].not.packageRegex",
                "roles.bad.match.allOf[3].packageRegex",
                "roles.bad.match.allOf[4].packageContainsSegment",
                "roles.bad.match.allOf[5].classNameEndsWith",
                "roles.bad.match.allOf[6].annotation",
                "roles.bad.match.allOf[7].annotationPrefix",
                "rules[0].scope.includeRoles[0]",
                "rules[0].scope.includeRoles[1]",
                "rules[0].scope.excludeRoles[0]",
                "rules[0].scope.excludeRoles[1]",
                "rules[0].scope.includePackages[0]",
                "rules[0].scope.excludePackages[0]",
                "rules[0].scope.includeGlobs[0]",
                "rules[0].scope.excludeGlobs[0]",
                "exceptions[0].id",
                "exceptions[0].reason",
                "exceptions[0].match",
                "exceptions[1].match",
                "exceptions[1].match.roles[0]",
                "exceptions[1].match.roles[1]",
                "exceptions[1].match.classInternalName",
                "exceptions[1].match.classNameRegex",
                "exceptions[1].match.packageRegex",
                "exceptions[1].match.originPathRegex",
                "exceptions[1].match.glob",
                "baseline.path",
            )
        assertEquals(expected, errors.map { it.path }.toSet())
        assertTrue(errors.all { it.severity == ValidationSeverity.ERROR })
    }

    @Test
    fun `duplicate role rules and overlapping allow forbid policies are rejected`() {
        val base = validConfig()
        val role = RoleDef(1, null, Matcher.PackageRegex(".*"))
        val allow = rule("arch", "allowedPackages", null, mapOf("allowPackages" to listOf("fixture.*")))
        val forbid = rule("arch", "forbiddenPackages", listOf("service"), mapOf("forbidPackages" to listOf("fixture.*")))
        val errors =
            ConfigSemanticValidatorV1.validateSemantic(
                base.copy(
                    roles = mapOf("service" to role),
                    rules =
                        listOf(
                            allow,
                            allow,
                            forbid,
                            forbid,
                            rule().copy(roles = emptyList()),
                            rule().copy(roles = listOf(" ", "service", "service", "missing")),
                            rule().copy(type = " ", name = " "),
                        ),
                ),
            )
        assertTrue(errors.any { it.path == "rules[1]" && it.message.contains("Duplicate wildcard") })
        assertTrue(errors.any { it.path == "rules[3]" && it.message.contains("Duplicate specific") })
        assertTrue(errors.any { it.path == "rules[0]" && it.message.contains("Invalid rule combination") })
        for (path in listOf(
            "rules[4].roles",
            "rules[5].roles[0]",
            "rules[5].roles[2]",
            "rules[5].roles[3]",
            "rules[6].type",
            "rules[6].name",
        )) {
            assertTrue(errors.any { it.path == path }, path)
        }
        assertTrue(
            ConfigSemanticValidatorV1
                .validateSemantic(
                    base.copy(roles = mapOf("service" to role), rules = listOf(allow, forbid.copy(enabled = false))),
                ).isEmpty(),
        )
    }

    @Test
    fun `analysis and export validation rejects contradictory sidecars and invalid numerical values`() {
        val base = validConfig()
        val analysis =
            base.analysis.copy(
                graphs = base.analysis.graphs.copy(enabled = false),
                hotspots = base.analysis.hotspots.copy(enabled = false, topN = 0),
                scoring =
                    base.analysis.scoring.copy(
                        enabled = true,
                        godClass =
                            base.analysis.scoring.godClass.copy(
                                enabled = true,
                                weights = GodClassWeights(Double.NaN, -1.0, 0.0, 1.0, 1.0),
                                thresholds = ScoreThresholds(Double.NaN, 1.0),
                            ),
                        overall =
                            base.analysis.scoring.overall.copy(
                                enabled = true,
                                weights = OverallWeights(Double.POSITIVE_INFINITY, -1.0, 1.0, 0.0),
                                thresholds = ScoreThresholds(-1.0, -2.0),
                            ),
                    ),
            )
        val invalid =
            base.copy(
                analysis = analysis,
                export =
                    base.export.copy(
                        enabled = true,
                        outputDir = " ",
                        formats = listOf(ExportFormat.JSON, ExportFormat.JSON),
                        artifacts = ExportArtifactsConfig(analysis = ExportAnalysisArtifactsConfig(true, true, true, true)),
                    ),
            )
        val paths = ConfigSemanticValidatorV1.validateSemantic(invalid).map { it.path }.toSet()
        assertEquals(
            setOf(
                "analysis.hotspots.topN",
                "analysis.scoring.godClass.weights.methods",
                "analysis.scoring.godClass.weights.fields",
                "analysis.scoring.godClass.thresholds",
                "analysis.scoring.overall.weights.cycles",
                "analysis.scoring.overall.weights.dependencyDensity",
                "analysis.scoring.overall.thresholds",
                "export.outputDir",
                "export.formats",
                "export.artifacts.analysis.graphs",
                "export.artifacts.analysis.hotspots",
            ),
            paths,
        )
        val sidecars =
            listOf(
                ExportAnalysisArtifactsConfig(true, false, false, false) to setOf("export.enabled", "export.artifacts.analysis"),
                ExportAnalysisArtifactsConfig(false, true, false, false) to setOf("export.artifacts.analysis.enabled"),
                ExportAnalysisArtifactsConfig(false, false, true, false) to setOf("export.artifacts.analysis.enabled"),
                ExportAnalysisArtifactsConfig(false, false, false, true) to setOf("export.artifacts.analysis.enabled"),
            )
        for ((sidecar, expected) in sidecars) {
            val config = base.copy(export = base.export.copy(enabled = false, artifacts = ExportArtifactsConfig(analysis = sidecar)))
            assertEquals(expected, ConfigSemanticValidatorV1.validateSemantic(config).map { it.path }.toSet())
        }
        val huge = Double.MAX_VALUE
        val overflow =
            base.copy(
                analysis =
                    base.analysis.copy(
                        scoring =
                            base.analysis.scoring.copy(
                                enabled = true,
                                godClass =
                                    base.analysis.scoring.godClass
                                        .copy(enabled = true, weights = GodClassWeights(huge, huge, 0.0, 0.0, 0.0)),
                            ),
                    ),
            )
        assertTrue(ConfigSemanticValidatorV1.validateSemantic(overflow).any { it.message.contains("total weight must be finite") })
    }

    @Test
    fun `all unknown rule policy spellings control executable rule diagnostics`() {
        val yaml = discoveryYaml()
        for (policy in UnknownRulePolicy.entries) {
            val configured = yaml.replace("unknownRule: ERROR", "unknownRule: ${policy.name}")
            val result = ConfigValidation.loadAndValidateV1(configured.reader(), engineRuleIdsProvider = { emptySet() })
            assertNotNull(result.config)
            when (policy) {
                UnknownRulePolicy.ERROR, UnknownRulePolicy.error -> {
                    assertFalse(result.ok)
                    assertTrue(result.errors.all { it.severity == ValidationSeverity.ERROR })
                }

                UnknownRulePolicy.WARN, UnknownRulePolicy.warn -> {
                    assertTrue(result.ok)
                    assertTrue(result.errors.isNotEmpty())
                    assertTrue(result.errors.all { it.severity == ValidationSeverity.WARNING })
                }

                UnknownRulePolicy.IGNORE, UnknownRulePolicy.ignore -> {
                    assertTrue(result.errors.isEmpty())
                }
            }
        }
        val failure = ConfigValidation.loadAndValidateV1(yaml.reader(), engineRuleIdsProvider = { error("registry unavailable") })
        assertFalse(failure.ok)
        assertEquals("project.validation.unknownRule", failure.errors.single().path)
        assertTrue(
            failure.errors
                .single()
                .message
                .contains("registry unavailable"),
        )
        val malformed = ConfigValidation.loadAndValidateV1("version: [".reader())
        assertFalse(malformed.ok)
        assertNull(malformed.config)
        assertTrue(
            malformed.errors
                .single()
                .message
                .contains("Failed to parse YAML"),
        )
    }

    @Test
    fun architectureSpecReportsMalformedDirectionsAndForbiddenPairs() {
        val role = RoleDef(1, null, Matcher.PackageRegex(".*"))
        val cfg = validConfig().copy(roles = mapOf("app" to role, "data" to role))
        val spec = ArchForbiddenRoleDependenciesSpec()
        val base = rule("arch", "forbiddenRoleDependencies")
        val valid = mapOf("app" to listOf("data"))
        for (direction in listOf(null, "direct", " TRANSITIVE ")) {
            val params = mapOf("forbidden" to valid, "direction" to direction)
            assertTrue(spec.validate("rule", base.copy(params = params), cfg).isEmpty())
        }
        val cases =
            listOf(
                emptyMap<String, Any?>() to "forbidden",
                mapOf("forbidden" to emptyMap<String, Any?>()) to "forbidden",
                mapOf("forbidden" to valid, "direction" to "reverse") to "direction",
                mapOf("forbidden" to valid, "direction" to 1) to "direction",
                mapOf("forbidden" to mapOf(" " to listOf("data"))) to "forbidden.\"\"",
                mapOf("forbidden" to mapOf("missing" to listOf("data"))) to "forbidden.\"missing\"",
                mapOf("forbidden" to mapOf("app" to null)) to "forbidden.\"app\"",
                mapOf("forbidden" to mapOf("app" to 1)) to "forbidden.\"app\"",
                mapOf("forbidden" to mapOf("app" to emptyList<String>())) to "forbidden.\"app\"",
                mapOf("forbidden" to mapOf("app" to listOf(1))) to "forbidden.\"app\"[0]",
                mapOf("forbidden" to mapOf("app" to listOf(" "))) to "forbidden.\"app\"[0]",
                mapOf("forbidden" to mapOf("app" to listOf("missing"))) to "forbidden.\"app\"[0]",
                mapOf("forbidden" to mapOf("app" to listOf("app"))) to "forbidden.\"app\"[0]",
            )
        for ((params, path) in cases) {
            val errors = spec.validate("rule", base.copy(params = params), cfg)
            assertEquals("rule.params.$path", errors.single().path, params.toString())
        }
        val repeated = mapOf("forbidden" to mapOf("app" to listOf("data", "data"), " app " to listOf("data")))
        val errors = spec.validate("rule", base.copy(params = repeated), cfg)
        assertEquals(3, errors.size)
        assertTrue(errors.any { it.message.contains("duplicate role") })
        assertEquals(2, errors.count { it.message.contains("duplicate forbidden dependency") })
    }

    @Test
    fun jarDependencySpecValidatesNestedRegexesAndRequiredFields() {
        val cfg = validConfig()
        val spec = OriginForbiddenJarDependenciesSpec()
        val base = rule("origin", "forbiddenJarDependencies")
        val valid = mapOf("from" to "app.*", "to" to "lib.*")
        assertTrue(spec.validate("rule", base.copy(params = mapOf("forbid" to listOf(valid))), cfg).isEmpty())
        val cases =
            listOf(
                emptyMap<String, Any?>() to setOf("forbid"),
                mapOf("forbid" to "bad") to setOf("forbid"),
                mapOf("forbid" to emptyList<Any>()) to setOf("forbid"),
                mapOf("forbid" to listOf(1)) to setOf("forbid[0]"),
                mapOf("forbid" to listOf(mapOf(null to 1))) to setOf("forbid[0]"),
                mapOf("forbid" to listOf(valid - "from")) to setOf("forbid[0].from"),
                mapOf("forbid" to listOf(valid - "to")) to setOf("forbid[0].to"),
                mapOf("forbid" to listOf(valid + ("from" to " "))) to setOf("forbid[0].from"),
                mapOf("forbid" to listOf(valid + ("to" to " "))) to setOf("forbid[0].to"),
                mapOf("forbid" to listOf(mapOf("from" to "[", "to" to "["))) to setOf("forbid[0].from", "forbid[0].to"),
                mapOf("forbid" to listOf(valid + ("unknown" to 1)), "extra" to 1) to setOf("forbid[0].unknown", "extra"),
            )
        for ((params, paths) in cases) {
            val errors = spec.validate("rule", base.copy(params = params), cfg)
            assertEquals(paths.map { "rule.params.$it" }.toSet(), errors.map { it.path }.toSet(), params.toString())
        }
    }

    @Test
    fun schemaAndBindingFailuresPreserveDiagnostics() {
        val unavailable =
            object : SchemaValidator {
                override fun validate(raw: Any?): List<ValidationError> = error("schema unavailable")
            }
        val failure = ConfigValidation.loadAndValidateV1(discoveryYaml().reader(), schemaValidator = unavailable)
        assertFalse(failure.ok)
        assertNull(failure.config)
        assertTrue(
            failure.errors
                .single()
                .message
                .contains("schema unavailable"),
        )

        val permissive =
            object : SchemaValidator {
                override fun validate(raw: Any?): List<ValidationError> = emptyList()
            }
        val invalid = ConfigValidation.loadAndValidateV1("version: 'one'".reader(), schemaValidator = permissive)
        assertFalse(invalid.ok)
        assertNull(invalid.config)
        assertEquals("version", invalid.errors.single().path)
        assertTrue(
            invalid.errors
                .single()
                .message
                .contains("Failed to bind schema"),
        )

        val warnings = discoveryYaml().replace("unknownRule: ERROR", "unknownRule: WARN")
        val missing = ConfigValidation.loadAndValidateV1(warnings.reader(), engineRuleIdsProvider = { error("no registry") })
        assertTrue(missing.ok)
        assertEquals(ValidationSeverity.WARNING, missing.errors.single().severity)
    }

    @Test
    fun allowedRoleDependencySpecRejectsMalformedAndUnknownRoles() {
        val role = RoleDef(1, null, Matcher.PackageRegex(".*"))
        val cfg = validConfig().copy(roles = mapOf("app" to role, "data" to role))
        val spec = ArchAllowedRoleDependenciesSpec()
        val base = rule("arch", "allowedRoleDependencies")
        assertTrue(spec.validate("rule", base.copy(params = mapOf("allow" to listOf(" app -> data "))), cfg).isEmpty())
        val invalid =
            listOf(
                emptyMap<String, Any?>() to "allow",
                mapOf("allow" to emptyList<String>()) to "allow",
                mapOf("allow" to listOf(1)) to "allow[0]",
                mapOf("allow" to listOf(" ")) to "allow[0]",
                mapOf("allow" to listOf("app")) to "allow[0]",
                mapOf("allow" to listOf(" -> data")) to "allow[0]",
                mapOf("allow" to listOf("app -> ")) to "allow[0]",
                mapOf("allow" to listOf("missing -> data")) to "allow[0]",
                mapOf("allow" to listOf("app -> missing")) to "allow[0]",
                mapOf("allow" to listOf("app -> data"), "extra" to true) to "extra",
            )
        for ((params, expected) in invalid) {
            assertEquals("rule.params.$expected", spec.validate("rule", base.copy(params = params), cfg).single().path)
        }
    }

    @Test
    fun forbiddenAnnotationSpecRejectsInvalidListsAndRegexes() {
        val spec = ApiForbiddenAnnotationUsageSpec()
        val cfg = validConfig()
        val base = rule("api", "forbiddenAnnotationUsage")
        assertTrue(spec.validate("rule", base.copy(params = mapOf("forbid" to listOf(" app.* "))), cfg).isEmpty())
        val invalid =
            listOf(
                emptyMap<String, Any?>() to "forbid",
                mapOf("forbid" to "bad") to "forbid",
                mapOf("forbid" to emptyList<String>()) to "forbid",
                mapOf("forbid" to listOf(1)) to "forbid[0]",
                mapOf("forbid" to listOf(" ")) to "forbid[0]",
                mapOf("forbid" to listOf("[")) to "forbid[0]",
                mapOf("forbid" to listOf("app.*"), "extra" to true) to "extra",
            )
        for ((params, expected) in invalid) {
            assertEquals("rule.params.$expected", spec.validate("rule", base.copy(params = params), cfg).single().path)
        }
    }

    @Test
    fun unsupportedVersionAndEmptyProjectInputsHavePreciseErrors() {
        val base = validConfig().copy(rules = emptyList(), exceptions = emptyList())

        fun paths(config: ShamashAsmConfigV1) = ConfigSemanticValidatorV1.validateSemantic(config).map { it.path }.toSet()

        assertEquals(setOf("version"), paths(base.copy(version = 2)))
        val bytecode =
            base.project.bytecode.copy(
                roots = emptyList(),
                outputsGlobs = GlobSet(emptyList(), emptyList()),
                jarGlobs = GlobSet(emptyList(), emptyList()),
            )
        val invalid =
            base.copy(
                project = base.project.copy(bytecode = bytecode),
                roles = mapOf("tooHigh" to RoleDef(101, null, Matcher.PackageRegex(".*"))),
                export = base.export.copy(enabled = true, formats = emptyList(), artifacts = null),
            )
        assertEquals(
            setOf("project.bytecode.roots", "project.bytecode.outputsGlobs.include", "roles.tooHigh.priority", "export.formats"),
            paths(invalid),
        )
    }

    @Test
    fun eachExceptionMatcherCanIndependentlyIdentifyASuppression() {
        val base = validConfig().copy(rules = emptyList(), exceptions = emptyList())
        val empty = ExceptionMatch(null, null, null, null, null, null, null, null, null)
        val variants =
            listOf(
                empty.copy(ruleId = "metrics.maxMethodsPerClass"),
                empty.copy(ruleType = "metrics", ruleName = "maxMethodsPerClass"),
                empty.copy(roles = listOf("app")),
                empty.copy(classInternalName = "example/App"),
                empty.copy(classNameRegex = "example.*"),
                empty.copy(packageRegex = "example.*"),
                empty.copy(originPathRegex = "classes"),
                empty.copy(glob = "**/*.class"),
            )
        val role = RoleDef(100, null, Matcher.PackageRegex(".*"))
        val exceptions = variants.mapIndexed { i, match -> ExceptionDef("ex$i", true, match, "reason") }
        val valid = base.copy(roles = mapOf("app" to role), exceptions = exceptions)
        assertTrue(ConfigSemanticValidatorV1.validateSemantic(valid).isEmpty())
        val invalid = base.copy(exceptions = listOf(ExceptionDef("empty", true, empty.copy(roles = emptyList()), "reason")))
        assertEquals("exceptions[0].match", ConfigSemanticValidatorV1.validateSemantic(invalid).single().path)
    }

    @Test
    fun validScanLimitsNegativePriorityAndSingleInvalidThresholdAreIndependent() {
        val base = validConfig().copy(rules = emptyList())
        val project = base.project.copy(scan = base.project.scan.copy(maxClasses = 1, maxJarBytes = 1, maxClassBytes = 1))
        val role = RoleDef(-1, null, Matcher.PackageRegex(".*"))
        val configured = base.copy(project = project, roles = mapOf("bad" to role))
        assertEquals(setOf("roles.bad.priority"), ConfigSemanticValidatorV1.validateSemantic(configured).map { it.path }.toSet())
        val scoring =
            base.analysis.scoring.copy(
                enabled = true,
                godClass =
                    base.analysis.scoring.godClass
                        .copy(enabled = true, thresholds = ScoreThresholds(0.0, -1.0)),
            )
        val errors = ConfigSemanticValidatorV1.validateSemantic(base.copy(analysis = base.analysis.copy(scoring = scoring)))
        assertTrue(errors.any { it.path == "analysis.scoring.godClass.thresholds" && it.message.contains("thresholds must be >= 0") })
    }

    @Test
    fun providerFailureWithoutMessagePreservesExceptionTypeAndEmptyIdsAreIgnored() {
        val failure =
            ConfigValidation.loadAndValidateV1(
                discoveryYaml().reader(),
                engineRuleIdsProvider = { throw IllegalStateException() },
            )
        assertFalse(failure.ok)
        assertTrue(
            failure.errors
                .single()
                .message
                .contains("IllegalStateException"),
        )
        val valid = validConfig()
        val ids = valid.rules.map { it.type + "." + it.name + ".fixture" }.toSet() + setOf(" ", "unrelated.rule")
        val covered = ConfigValidation.loadAndValidateV1(discoveryYaml().reader(), engineRuleIdsProvider = { ids })
        assertTrue(covered.ok, covered.errors.toString())
    }

    private fun rule(
        type: String = "graph",
        name: String = "noCycles",
        roles: List<String>? = null,
        params: Map<String, Any?> = emptyMap(),
    ): RuleDef = RuleDef(type, name, roles, true, FindingSeverity.ERROR, null, params)

    private fun discoveryYaml(): String =
        checkNotNull(
            javaClass.getResourceAsStream("/shamash/asm/schema/v1/shamash-asm.discovery.yml"),
        ).bufferedReader().use { it.readText() }

    private fun validConfig(): ShamashAsmConfigV1 = assertNotNull(ConfigValidation.loadAndValidateV1(discoveryYaml().reader()).config)
}
