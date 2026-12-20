/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.engine.rules.metrics

import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.params.ParamError
import io.shamash.artifacts.params.Params
import io.shamash.asm.core.config.schema.v1.model.Granularity
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleUtil
import io.shamash.asm.core.facts.model.DependencyEdge
import io.shamash.asm.core.facts.query.FactIndex
import java.util.LinkedHashMap
import java.util.LinkedHashSet

/**
 * Counts distinct target packages per source package. Scope applies to the producing class;
 * externality is determined by whether the target package occurs in project facts.
 */
class MaxPackageSpreadRule : Rule {
    override val id: String = "metrics.maxPackageSpread"

    override fun evaluate(
        facts: FactIndex,
        rule: RuleDef,
        config: ShamashAsmConfigV1,
    ): List<Finding> {
        val params = readParams(rule) ?: return emptyList()
        val scope = RuleUtil.compileScope(rule.scope)

        if (facts.edges.isEmpty() || facts.classes.isEmpty()) return emptyList()

        val projectPackages: Set<String> =
            facts.classes
                .asSequence()
                .map { it.packageName }
                .toSet()

        val classPkg = facts.classes.associate { it.fqName to it.packageName }
        val inScopeFromClass =
            facts.classes.associate { c ->
                c.fqName to RuleUtil.ownerAllowed(c, rule, scope, facts.classToRole)
            }

        val spread = LinkedHashMap<String, LinkedHashSet<String>>()

        val edges =
            facts.edges.sortedWith(
                compareBy<DependencyEdge>({ it.from.fqName }, { it.to.fqName }, { it.kind.name }, { it.detail ?: "" }),
            )

        for (e in edges) {
            if (inScopeFromClass[e.from.fqName] != true) continue

            val fromPkg = classPkg[e.from.fqName] ?: e.from.packageName
            val toPkg = classPkg[e.to.fqName] ?: e.to.packageName

            if (!params.includeSelf && fromPkg == toPkg) continue

            if (!params.includeExternal && toPkg !in projectPackages) continue

            spread.getOrPut(fromPkg) { LinkedHashSet() }.add(toPkg)
        }

        return RuleUtil.nodeLimitFindings(
            facts = facts,
            rule = rule,
            scope = scope,
            granularity = Granularity.PACKAGE,
            metric = "Package spread",
            counts = spread.mapValues { it.value.size },
            max = params.max,
            details =
                mapOf(
                    "includeExternal" to params.includeExternal.toString(),
                    "includeSelf" to params.includeSelf.toString(),
                ),
        )
    }

    private data class ReadParams(
        val max: Int,
        val includeExternal: Boolean,
        val includeSelf: Boolean,
    )

    private fun readParams(rule: RuleDef): ReadParams? {
        val p = Params.of(rule.params, path = "rules.${rule.type}.${rule.name}.params")

        val max =
            try {
                p.requireInt("max")
            } catch (_: ParamError) {
                return null
            }
        if (max < 0) return null

        val includeExternal = runCatching { p.optionalBoolean("includeExternal") }.getOrNull() ?: false
        val includeSelf = runCatching { p.optionalBoolean("includeSelf") }.getOrNull() ?: false

        return ReadParams(
            max = max,
            includeExternal = includeExternal,
            includeSelf = includeSelf,
        )
    }
}
