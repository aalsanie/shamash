/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.engine.rules.graph

import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.params.ParamError
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleUtil
import io.shamash.asm.core.facts.query.FactIndex

/**
 * Reports every dependency that lies on a cycle, so that a new one is a new finding wherever it appears.
 * The dependency identifies the finding; the cycle in the message only explains it.
 */
class NoCyclesRule : Rule {
    override val id: String = "graph.noCycles"

    override fun evaluate(
        facts: FactIndex,
        rule: RuleDef,
        config: ShamashAsmConfigV1,
    ): List<Finding> {
        if (rule.params.isNotEmpty()) {
            throw ParamError("rules.${rule.type}.${rule.name}.params", "does not accept parameters")
        }
        val scope = RuleUtil.compileScope(rule.scope)
        val granularity = config.analysis.graphs.granularity
        val includeExternal = config.analysis.graphs.includeExternalBuckets

        val g =
            RuleUtil.buildDependencyGraph(
                facts = facts,
                granularity = granularity,
                includeExternalBuckets = includeExternal,
                scope = scope,
                rule = rule,
                moduleRoot = config.analysis.graphs.moduleRoot,
            )

        val dependencies = RuleUtil.cyclicDependencies(g, MAX_PRINTED_NODES)
        if (dependencies.isEmpty()) return emptyList()

        val owners = RuleUtil.edgeOwners(facts, granularity, scope, rule, config.analysis.graphs.moduleRoot)
        val level = granularity.name.lowercase()

        return dependencies.map { dependency ->
            val owner = owners.getValue(dependency.from to dependency.to)
            Finding(
                ruleId = RuleUtil.canonicalRuleId(rule),
                message = "Cycle detected at granularity '$level': ${describe(dependency)}",
                filePath = RuleUtil.filePathOf(owner.location),
                severity = rule.severity,
                classFqn = owner.fqName,
                memberName = null,
                data =
                    mapOf(
                        "granularity" to level,
                        "includeExternal" to includeExternal.toString(),
                        "from" to dependency.from,
                        "to" to dependency.to,
                    ),
            )
        }
    }

    private fun describe(dependency: RuleUtil.CyclicDependency): String {
        val shown = dependency.path.joinToString(" -> ")
        return when (dependency.length) {
            dependency.path.size -> "$shown -> ${dependency.from}"
            null -> "$shown -> ... -> ${dependency.from}"
            else -> "$shown -> ... -> ${dependency.from} (${dependency.length} nodes)"
        }
    }

    private companion object {
        const val MAX_PRINTED_NODES = 12
    }
}
