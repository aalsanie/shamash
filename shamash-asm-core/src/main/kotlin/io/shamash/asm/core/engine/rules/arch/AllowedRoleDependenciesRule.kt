/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.asm.core.engine.rules.arch

import io.shamash.artifacts.contract.Finding
import io.shamash.artifacts.params.ParamError
import io.shamash.artifacts.params.Params
import io.shamash.asm.core.config.schema.v1.model.RuleDef
import io.shamash.asm.core.config.schema.v1.model.ShamashAsmConfigV1
import io.shamash.asm.core.engine.rules.Rule
import io.shamash.asm.core.engine.rules.RuleUtil
import io.shamash.asm.core.facts.model.ClassFact
import io.shamash.asm.core.facts.query.FactIndex

/**
 * Reports each dependency of a class on a class of a role that the allow list does not permit for its own role.
 * Same-role edges are allowed; external or unclassified endpoints are ignored.
 * Role and package/path scope filters apply to the source of each edge.
 */
class AllowedRoleDependenciesRule : Rule {
    override val id: String = "arch.allowedRoleDependencies"

    override fun evaluate(
        facts: FactIndex,
        rule: RuleDef,
        config: ShamashAsmConfigV1,
    ): List<Finding> {
        val allowEdges = readAllowEdges(rule) ?: return emptyList()
        if (allowEdges.isEmpty()) return emptyList()

        val scope = RuleUtil.compileScope(rule.scope)
        val classByFqn: Map<String, ClassFact> = facts.classes.associateBy { it.fqName }
        val allowed = allowEdges.toSet()

        return RuleUtil
            .roleDependencies(facts, rule, scope)
            .filterKeys { it !in allowed }
            .toSortedMap(compareBy({ it.first }, { it.second }))
            .flatMap { (roles, dependencies) ->
                val (fromRole, toRole) = roles
                RuleUtil.dependencyFindings(
                    classes = classByFqn,
                    rule = rule,
                    violation = "Disallowed role dependency observed: '$fromRole' -> '$toRole' (not in allow list).",
                    dependencies = dependencies,
                    details = mapOf("fromRole" to fromRole, "toRole" to toRole),
                )
            }
    }

    private fun readAllowEdges(rule: RuleDef): List<Pair<String, String>>? {
        val p = Params.of(rule.params, path = "rules.${rule.type}.${rule.name}.params")
        val allow: List<String> =
            try {
                p.requireStringList("allow", nonEmpty = true).map { it.trim() }
            } catch (_: ParamError) {
                return null
            }

        val parsed = ArrayList<Pair<String, String>>(allow.size)
        for (edge in allow) {
            if (edge.isBlank()) continue
            val parts = edge.split("->")
            if (parts.size != 2) continue
            val from = parts[0].trim()
            val to = parts[1].trim()
            if (from.isEmpty() || to.isEmpty()) continue
            parsed += from to to
        }

        return parsed
            .distinct()
            .sortedWith(compareBy({ it.first }, { it.second }))
    }
}
