/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.config.validation.v1

import io.shamash.asm.core.config.ValidationError
import io.shamash.asm.core.config.ValidationSeverity
import io.shamash.asm.core.config.schema.v1.model.AnalysisConfig
import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import io.shamash.asm.core.config.schema.v1.model.ExceptionMatch
import io.shamash.asm.core.config.schema.v1.model.ExportArtifactsConfig
import io.shamash.asm.core.config.schema.v1.model.ExportConfig
import io.shamash.asm.core.config.schema.v1.model.GlobSet
import io.shamash.asm.core.config.schema.v1.model.Granularity
import io.shamash.asm.core.config.schema.v1.model.Matcher
import io.shamash.asm.core.config.schema.v1.model.ProjectConfig
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.RuleKey
import io.shamash.asm.core.config.schema.v1.model.RuleScope
import io.shamash.asm.core.config.schema.v1.model.ScanScope
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.config.schema.v1.model.UnknownRulePolicy
import io.shamash.asm.core.config.validation.v1.registry.RuleSpecRegistryV1
import io.shamash.asm.core.engine.rules.RuleRegistry
import java.util.LinkedHashSet
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

object ConfigSemanticValidatorV1 {
    fun validateSemantic(config: ShamashAsmConfigV1): List<ValidationError> = validateSemantic(config, RuleSpecRegistryV1::find)

    fun validateSemantic(
        config: ShamashAsmConfigV1,
        registry: RuleRegistry,
    ): List<ValidationError> = validateSemantic(config, registry::findSpec)

    private fun validateSemantic(
        config: ShamashAsmConfigV1,
        findSpec: (String, String) -> RuleSpec?,
    ): List<ValidationError> {
        val errors = mutableListOf<ValidationError>()

        if (config.version != 1) {
            errors += err("version", "Unsupported schema version: ${config.version}")
            return errors
        }

        validateProject(config.project, errors)

        config.roles.forEach { (roleId, role) ->
            val base = "roles.$roleId"
            if (roleId.isBlank()) {
                errors += err(base, "role id must be non-empty")
                return@forEach
            }

            if (role.priority < 0 || role.priority > 100) {
                errors += err("$base.priority", "priority must be between 0 and 100 (inclusive)")
            }

            validateMatcher(role.match, "$base.match", errors)
        }

        validateAnalysis(config.analysis, errors)

        val indexed = validateRules(config, errors, findSpec)

        errors += enforceMutuallyExclusiveRuleKinds(config, indexed)

        validateExceptions(config, errors)

        validateBaseline(config, errors)
        validateExport(config.export, config.analysis, errors)

        return errors
    }

    /** Indices preserve config paths for cross-rule diagnostics. */
    private fun validateRules(
        config: ShamashAsmConfigV1,
        errors: MutableList<ValidationError>,
        findSpec: (String, String) -> RuleSpec?,
    ): List<IndexedRule> {
        val seenWildcards = LinkedHashSet<Pair<String, String>>() // (type,name)
        val seenSpecific = LinkedHashSet<RuleKey>() // (type,name,role)

        val indexed = ArrayList<IndexedRule>(config.rules.size)

        config.rules.forEachIndexed { i, rule ->
            val base = "rules[$i]"
            val type = rule.type.trim()
            val name = rule.name.trim()

            indexed += IndexedRule(index = i, path = base, type = type, name = name, rule = rule)

            if (type.isEmpty()) errors += err("$base.type", "type must be non-empty")
            if (name.isEmpty()) errors += err("$base.name", "name must be non-empty")

            if (type.isNotEmpty() && name.isNotEmpty()) {
                if (rule.roles == null) {
                    val key = type to name
                    if (!seenWildcards.add(key)) {
                        errors += err(base, "Duplicate wildcard rule definition for '$type.$name' (roles: null)")
                    }
                } else {
                    if (rule.roles.isEmpty()) {
                        errors += err("$base.roles", "roles must be non-empty when provided; use null for wildcard")
                    } else {
                        val local = LinkedHashSet<String>()
                        rule.roles.forEachIndexed { rIdx, roleId ->
                            val rid = roleId.trim()
                            if (rid.isEmpty()) {
                                errors += err("$base.roles[$rIdx]", "roleId must be non-empty")
                                return@forEachIndexed
                            }
                            if (!local.add(rid)) {
                                errors += err("$base.roles[$rIdx]", "duplicate role '$rid' in roles list")
                            }
                            if (!config.roles.containsKey(rid)) {
                                errors += err("$base.roles[$rIdx]", "Unknown role '$rid' (not defined under roles)")
                            }

                            val rk = RuleKey(type = type, name = name, role = rid)
                            if (!seenSpecific.add(rk)) {
                                errors += err(base, "Duplicate specific rule definition for '${rk.canonicalId()}'")
                            }
                        }
                    }
                }
            }

            validateScope(rule.scope, "$base.scope", config, errors)
        }

        config.rules.forEachIndexed { i, rule ->
            if (!rule.enabled) return@forEachIndexed

            val base = "rules[$i]"
            val type = rule.type.trim()
            val name = rule.name.trim()
            if (type.isEmpty() || name.isEmpty()) return@forEachIndexed

            val spec =
                try {
                    findSpec(type, name)
                } catch (e: Exception) {
                    errors += err(base, "Failed to resolve RuleSpec '$type.$name': ${e.message ?: e::class.java.simpleName}")
                    return@forEachIndexed
                }
            if (spec == null) {
                when (config.project.validation.unknownRule) {
                    UnknownRulePolicy.IGNORE, UnknownRulePolicy.ignore -> {
                    }

                    UnknownRulePolicy.WARN, UnknownRulePolicy.warn -> {
                        errors +=
                            ValidationError(
                                path = base,
                                message = "Unknown rule '$type.$name' (no RuleSpec registered)",
                                severity = ValidationSeverity.WARNING,
                            )
                    }

                    UnknownRulePolicy.ERROR, UnknownRulePolicy.error -> {
                        errors +=
                            ValidationError(
                                path = base,
                                message = "Unknown rule '$type.$name' (no RuleSpec registered)",
                                severity = ValidationSeverity.ERROR,
                            )
                    }
                }
                return@forEachIndexed
            }

            try {
                errors += spec.validate(rulePath = base, rule = rule, config = config)
            } catch (e: Exception) {
                errors += err(base, "Failed to validate rule '$type.$name': ${e.message ?: e::class.java.simpleName}")
            }
        }

        return indexed
    }

    /** Allow and forbid rules must not target the same effective role. */
    private fun enforceMutuallyExclusiveRuleKinds(
        config: ShamashAsmConfigV1,
        rules: List<IndexedRule>,
    ): List<ValidationError> {
        val out = mutableListOf<ValidationError>()

        val pairs =
            listOf(
                Triple("arch", "allowedRoleDependencies", "forbiddenRoleDependencies"),
                Triple("arch", "allowedPackages", "forbiddenPackages"),
            )

        for ((type, allowName, forbidName) in pairs) {
            val allowRules = rules.filter { it.rule.enabled && it.type == type && it.name == allowName }
            val forbidRules = rules.filter { it.rule.enabled && it.type == type && it.name == forbidName }

            if (allowRules.isEmpty() || forbidRules.isEmpty()) continue

            val allRoles = config.roles.keys

            data class Targeted(
                val rule: IndexedRule,
                val roles: Set<String>,
            )

            fun targets(rs: List<IndexedRule>): List<Targeted> =
                rs.map { r ->
                    val tr =
                        if (r.rule.roles == null) {
                            allRoles.toSet()
                        } else {
                            r.rule.roles
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .toSet()
                        }
                    Targeted(r, tr)
                }

            val allowTargets = targets(allowRules)
            val forbidTargets = targets(forbidRules)

            for (a in allowTargets) {
                if (a.roles.isEmpty()) continue
                for (f in forbidTargets) {
                    if (f.roles.isEmpty()) continue

                    val overlap = a.roles.intersect(f.roles)
                    if (overlap.isEmpty()) continue

                    overlap.forEach { roleId ->
                        out +=
                            ValidationError(
                                path = a.rule.path,
                                message =
                                    "Invalid rule combination for role '$roleId': " +
                                        "'$type.$allowName' and '$type.$forbidName' cannot both be enabled for the same role target. " +
                                        "Remove one of them. Conflicts with ${f.rule.path}.",
                                severity = ValidationSeverity.ERROR,
                            )
                    }
                }
            }
        }

        return out
    }

    private data class IndexedRule(
        val index: Int,
        val path: String,
        val type: String,
        val name: String,
        val rule: RuleDef,
    )

    private fun validateProject(
        project: ProjectConfig,
        errors: MutableList<ValidationError>,
    ) {
        @Suppress("DEPRECATION")
        val deprecatedScope = project.scan.scope == ScanScope.PROJECT_WITH_EXTERNAL_BUCKETS
        if (deprecatedScope) {
            errors +=
                ValidationError(
                    path = "project.scan.scope",
                    message =
                        "PROJECT_WITH_EXTERNAL_BUCKETS is deprecated and reads the same classes as PROJECT_ONLY. " +
                            "Use PROJECT_ONLY, or ALL_SOURCES to also read classes outside the project directory.",
                    severity = ValidationSeverity.WARNING,
                )
        }

        val roots = project.bytecode.roots
        if (roots.isEmpty()) {
            errors += err("project.bytecode.roots", "must contain at least one root path")
        } else {
            roots.forEachIndexed { i, r ->
                if (r.isBlank()) errors += err("project.bytecode.roots[$i]", "root path must be non-empty")
            }
        }

        validateGlobSet(
            project.bytecode.outputsGlobs,
            "project.bytecode.outputsGlobs",
            errors,
            allowEmptyInclude =
                project.bytecode.jarGlobs.include
                    .isNotEmpty(),
        )
        validateGlobSet(
            project.bytecode.jarGlobs,
            "project.bytecode.jarGlobs",
            errors,
            allowEmptyInclude = true,
        )

        project.scan.maxClasses?.let { if (it <= 0) errors += err("project.scan.maxClasses", "must be > 0") }
        project.scan.maxJarBytes?.let { if (it <= 0) errors += err("project.scan.maxJarBytes", "must be > 0") }
        project.scan.maxClassBytes?.let { if (it <= 0) errors += err("project.scan.maxClassBytes", "must be > 0") }
    }

    private fun validateGlobSet(
        globs: GlobSet,
        path: String,
        errors: MutableList<ValidationError>,
        allowEmptyInclude: Boolean,
    ) {
        if (!allowEmptyInclude && globs.include.isEmpty()) {
            errors += err("$path.include", "must contain at least one glob")
        } else {
            globs.include.forEachIndexed { i, g ->
                if (g.isBlank()) errors += err("$path.include[$i]", "glob must be non-empty")
            }
        }

        globs.exclude.forEachIndexed { i, g ->
            if (g.isBlank()) errors += err("$path.exclude[$i]", "glob must be non-empty")
        }
    }

    private fun validateAnalysis(
        analysis: AnalysisConfig,
        errors: MutableList<ValidationError>,
    ) {
        val graphs = analysis.graphs
        val root = graphs.moduleRoot
        if (root != null) {
            if (graphs.granularity != Granularity.MODULE) {
                errors += err("analysis.graphs.moduleRoot", "Set granularity to MODULE or remove moduleRoot.")
            }
            if (!root.matches(Regex("""[\p{L}_$][\p{L}\p{N}_$]*(\.[\p{L}_$][\p{L}\p{N}_$]*)*"""))) {
                errors += err("analysis.graphs.moduleRoot", "Use a package name such as com.acme.")
            }
        } else if (graphs.granularity == Granularity.MODULE) {
            errors +=
                ValidationError(
                    "analysis.graphs.moduleRoot",
                    "Module boundaries are inferred from all scanned packages and can change. Set moduleRoot to a stable package such as com.acme.",
                    ValidationSeverity.WARNING,
                )
        }
        if (analysis.hotspots.topN <= 0) {
            errors += err("analysis.hotspots.topN", "topN must be > 0")
        }

        fun validateThresholds(
            t: io.shamash.asm.core.config.schema.v1.model.ScoreThresholds?,
            path: String,
        ) {
            if (t == null) return
            if (t.warning.isNaN() || t.error.isNaN()) {
                errors += err(path, "thresholds must not be NaN")
                return
            }
            if (t.warning < 0.0 || t.error < 0.0) errors += err(path, "thresholds must be >= 0")
            if (t.warning >= t.error) errors += err(path, "warning must be < error")
        }

        validateThresholds(analysis.scoring.godClass.thresholds, "analysis.scoring.godClass.thresholds")
        validateThresholds(analysis.scoring.overall.thresholds, "analysis.scoring.overall.thresholds")

        fun validateWeights(
            weights: Any?,
            path: String,
        ) {
            when (weights) {
                is io.shamash.asm.core.config.schema.v1.model.GodClassWeights -> {
                    listOf(
                        "methods" to weights.methods,
                        "fields" to weights.fields,
                        "fanOut" to weights.fanOut,
                        "fanIn" to weights.fanIn,
                        "packageSpread" to weights.packageSpread,
                    ).forEach { (k, v) ->
                        if (!v.isFinite()) errors += err("$path.$k", "must be finite")
                        if (v < 0.0) errors += err("$path.$k", "must be >= 0")
                    }
                }

                is io.shamash.asm.core.config.schema.v1.model.OverallWeights -> {
                    listOf(
                        "cycles" to weights.cycles,
                        "dependencyDensity" to weights.dependencyDensity,
                        "godClassPrevalence" to weights.godClassPrevalence,
                        "externalCoupling" to weights.externalCoupling,
                    ).forEach { (k, v) ->
                        if (!v.isFinite()) errors += err("$path.$k", "must be finite")
                        if (v < 0.0) errors += err("$path.$k", "must be >= 0")
                    }
                }

                else -> {
                }
            }
        }

        validateWeights(analysis.scoring.godClass.weights, "analysis.scoring.godClass.weights")
        validateWeights(analysis.scoring.overall.weights, "analysis.scoring.overall.weights")

        if (analysis.scoring.enabled) {
            fun requireEffectiveWeight(
                values: List<Double>,
                path: String,
            ) {
                if (values.any { !it.isFinite() || it < 0.0 }) return
                val total = values.sum()
                if (!total.isFinite()) {
                    errors += err(path, "total weight must be finite")
                } else if (total == 0.0) {
                    errors += err(path, "at least one available metric must have positive weight")
                }
            }

            val godClass = analysis.scoring.godClass
            if (godClass.enabled) {
                godClass.weights?.let { weights ->
                    requireEffectiveWeight(
                        listOf(weights.methods, weights.fields, weights.fanOut, weights.fanIn, weights.packageSpread),
                        "analysis.scoring.godClass.weights",
                    )
                }
            }

            if (analysis.scoring.overall.enabled) {
                analysis.scoring.overall.weights?.let { weights ->
                    val available =
                        buildList {
                            add(weights.cycles)
                            add(weights.dependencyDensity)
                            if (godClass.enabled) add(weights.godClassPrevalence)
                            add(weights.externalCoupling)
                        }
                    requireEffectiveWeight(available, "analysis.scoring.overall.weights")
                }
            }
        }
    }

    private fun validateScope(
        scope: RuleScope?,
        path: String,
        config: ShamashAsmConfigV1,
        errors: MutableList<ValidationError>,
    ) {
        if (scope == null) return

        scope.includeRoles?.forEachIndexed { i, role ->
            if (role.isBlank()) {
                errors += err("$path.includeRoles[$i]", "role must be non-empty")
            } else if (!config.roles.containsKey(role)) {
                errors +=
                    err("$path.includeRoles[$i]", "Unknown role '$role' (not defined under roles)")
            }
        }
        scope.excludeRoles?.forEachIndexed { i, role ->
            if (role.isBlank()) {
                errors += err("$path.excludeRoles[$i]", "role must be non-empty")
            } else if (!config.roles.containsKey(role)) {
                errors +=
                    err("$path.excludeRoles[$i]", "Unknown role '$role' (not defined under roles)")
            }
        }

        scope.includePackages?.forEachIndexed { i, rx -> compileRegex(rx, "$path.includePackages[$i]", errors) }
        scope.excludePackages?.forEachIndexed { i, rx -> compileRegex(rx, "$path.excludePackages[$i]", errors) }

        scope.includeGlobs?.forEachIndexed { i, g ->
            if (g.isBlank()) errors += err("$path.includeGlobs[$i]", "glob must be non-empty")
        }
        scope.excludeGlobs?.forEachIndexed { i, g ->
            if (g.isBlank()) errors += err("$path.excludeGlobs[$i]", "glob must be non-empty")
        }
    }

    private fun validateExceptions(
        config: ShamashAsmConfigV1,
        errors: MutableList<ValidationError>,
    ) {
        config.exceptions.forEachIndexed { i, ex ->
            val base = "exceptions[$i]"
            if (ex.id.isBlank()) errors += err("$base.id", "id must be non-empty")
            if (ex.reason.isBlank()) errors += err("$base.reason", "reason must be non-empty")

            validateExceptionMatch(ex.match, "$base.match", config, errors)
        }
    }

    private fun validateExceptionMatch(
        m: ExceptionMatch,
        path: String,
        config: ShamashAsmConfigV1,
        errors: MutableList<ValidationError>,
    ) {
        if (isExceptionMatchEmpty(m)) {
            errors += err(path, "Exception match must specify at least one matcher field")
            return
        }

        if ((m.ruleType == null) != (m.ruleName == null)) {
            errors += err(path, "ruleType and ruleName must be provided together")
        }

        m.roles?.forEachIndexed { i, roleId ->
            val rid = roleId.trim()
            if (rid.isEmpty()) {
                errors += err("$path.roles[$i]", "roleId must be non-empty")
            } else if (!config.roles.containsKey(rid)) {
                errors += err("$path.roles[$i]", "Unknown role '$rid' (not defined under roles)")
            }
        }

        m.classInternalName?.let { if (it.isBlank()) errors += err("$path.classInternalName", "must be non-empty") }
        m.classNameRegex?.let { compileRegex(it, "$path.classNameRegex", errors) }
        m.packageRegex?.let { compileRegex(it, "$path.packageRegex", errors) }
        m.originPathRegex?.let { compileRegex(it, "$path.originPathRegex", errors) }

        m.glob?.let { if (it.isBlank()) errors += err("$path.glob", "glob must be non-empty") }
    }

    private fun isExceptionMatchEmpty(m: ExceptionMatch): Boolean {
        val rolesEmpty = m.roles.isNullOrEmpty()
        return m.ruleId == null &&
            m.ruleType == null &&
            m.ruleName == null &&
            rolesEmpty &&
            m.classInternalName == null &&
            m.classNameRegex == null &&
            m.packageRegex == null &&
            m.originPathRegex == null &&
            m.glob == null
    }

    private fun validateBaseline(
        config: ShamashAsmConfigV1,
        errors: MutableList<ValidationError>,
    ) {
        val mode = config.baseline.mode
        if (mode != BaselineMode.NONE && config.baseline.path.isBlank()) {
            errors += err("baseline.path", "path must be non-empty when baseline.mode is $mode")
        }
    }

    private fun validateExport(
        export: ExportConfig,
        analysis: AnalysisConfig,
        errors: MutableList<ValidationError>,
    ) {
        if (export.enabled) {
            if (export.outputDir.isBlank()) errors += err("export.outputDir", "outputDir must be non-empty when export.enabled is true")
            if (export.formats.isEmpty()) errors += err("export.formats", "formats must be non-empty when export.enabled is true")
            if (export.formats.size !=
                export.formats.distinct().size
            ) {
                errors += err("export.formats", "formats must not contain duplicates")
            }
        }

        export.artifacts?.let { artifacts ->
            validateExportArtifacts(exportEnabled = export.enabled, artifacts = artifacts, analysis = analysis, errors = errors)
        }
    }

    private fun validateExportArtifacts(
        exportEnabled: Boolean,
        artifacts: ExportArtifactsConfig,
        analysis: AnalysisConfig,
        errors: MutableList<ValidationError>,
    ) {
        val anyEnabled =
            listOfNotNull(
                artifacts.facts?.enabled,
                artifacts.roles?.enabled,
                artifacts.rulePlan?.enabled,
                artifacts.analysis?.enabled,
            ).any { it }

        if (anyEnabled && !exportEnabled) {
            errors += err("export.enabled", "export.enabled must be true when export.artifacts contains enabled artifacts")
        }

        artifacts.analysis?.let { a ->
            val path = "export.artifacts.analysis"

            if (a.enabled) {
                if (!a.graphs && !a.hotspots && !a.scoring) {
                    errors += err(path, "analysis artifacts are enabled but graphs/hotspots/scoring are all false")
                }
            } else {
                if (a.graphs || a.hotspots || a.scoring) {
                    errors += err("$path.enabled", "analysis.enabled is false but one or more analysis sidecar flags are true")
                }
            }

            if (a.enabled) {
                if (a.graphs && !analysis.graphs.enabled) {
                    errors += err("$path.graphs", "analysis.graphs.enabled must be true when exporting analysis graphs")
                }
                if (a.hotspots && !analysis.hotspots.enabled) {
                    errors += err("$path.hotspots", "analysis.hotspots.enabled must be true when exporting analysis hotspots")
                }
                if (a.scoring && !analysis.scoring.enabled) {
                    errors += err("$path.scoring", "analysis.scoring.enabled must be true when exporting analysis scores")
                }
            }
        }
    }

    private fun validateMatcher(
        m: Matcher,
        path: String,
        errors: MutableList<ValidationError>,
    ) {
        when (m) {
            is Matcher.AnyOf -> {
                if (m.anyOf.isEmpty()) errors += err("$path.anyOf", "anyOf must be non-empty")
                m.anyOf.forEachIndexed { i, it -> validateMatcher(it, "$path.anyOf[$i]", errors) }
            }

            is Matcher.AllOf -> {
                if (m.allOf.isEmpty()) errors += err("$path.allOf", "allOf must be non-empty")
                m.allOf.forEachIndexed { i, it -> validateMatcher(it, "$path.allOf[$i]", errors) }
            }

            is Matcher.Not -> {
                validateMatcher(m.not, "$path.not", errors)
            }

            is Matcher.PackageRegex -> {
                compileRegex(m.packageRegex, "$path.packageRegex", errors)
            }

            is Matcher.PackageContainsSegment -> {
                if (m.packageContainsSegment.isBlank()) {
                    errors +=
                        err("$path.packageContainsSegment", "must be non-empty")
                }
            }

            is Matcher.ClassNameEndsWith -> {
                if (m.classNameEndsWith.isBlank()) errors += err("$path.classNameEndsWith", "must be non-empty")
            }

            is Matcher.Annotation -> {
                if (m.annotation.isBlank()) errors += err("$path.annotation", "must be non-empty")
            }

            is Matcher.AnnotationPrefix -> {
                if (m.annotationPrefix.isBlank()) errors += err("$path.annotationPrefix", "must be non-empty")
            }
        }
    }

    private fun compileRegex(
        rx: String,
        path: String,
        errors: MutableList<ValidationError>,
    ) {
        if (rx.isBlank()) {
            errors += err(path, "regex must be non-empty")
            return
        }
        try {
            Pattern.compile(rx)
        } catch (e: PatternSyntaxException) {
            errors += err(path, "Invalid regex: ${e.description}")
        }
    }

    private fun err(
        path: String,
        msg: String,
    ): ValidationError = ValidationError(path = path, message = msg, severity = ValidationSeverity.ERROR)
}
