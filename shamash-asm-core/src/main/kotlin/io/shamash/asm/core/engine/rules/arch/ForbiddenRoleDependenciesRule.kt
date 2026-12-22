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
import java.util.ArrayDeque

/**
 * Reports each dependency of a class on a class of a role that its own role must not use.
 * With `direction: transitive` it also reports each dependency between roles that connects the two through other roles.
 * Role and package/path scope filters apply to the producing source class.
 */
class ForbiddenRoleDependenciesRule : Rule {
    override val id: String = "arch.forbiddenRoleDependencies"

    override fun evaluate(
        facts: FactIndex,
        rule: RuleDef,
        config: ShamashAsmConfigV1,
    ): List<Finding> {
        val params = readParams(rule) ?: return emptyList()
        if (params.forbiddenPairs.isEmpty()) return emptyList()

        val scope = RuleUtil.compileScope(rule.scope)
        val classByFqn: Map<String, ClassFact> = facts.classes.associateBy { it.fqName }

        // Unclassified targets have no role and cannot participate in role restrictions.
        // Inclusions select starting roles. Keep intermediate edges, respecting exclusions and file/package filters.
        val transitive = params.direction == Direction.TRANSITIVE
        val dependencies =
            if (transitive) {
                RuleUtil.roleDependencies(facts, rule.copy(roles = null), scope.copy(includeRoles = null))
            } else {
                RuleUtil.roleDependencies(facts, rule, scope)
            }
        val roleGraph = if (transitive) RoleGraph(dependencies.keys) else null

        val findings = ArrayList<Finding>()

        for ((fromRole, toRole) in params.forbiddenPairs) {
            if (fromRole == toRole || !RuleUtil.roleAllowed(rule, scope, fromRole)) continue

            dependencies[fromRole to toRole]?.let { direct ->
                findings +=
                    RuleUtil.dependencyFindings(
                        classes = classByFqn,
                        rule = rule,
                        violation = "Forbidden role dependency observed: '$fromRole' -> '$toRole'.",
                        dependencies = direct,
                        details = details(fromRole, toRole, Direction.DIRECT),
                    )
            }

            if (roleGraph == null) continue

            for (link in roleGraph.linksBetween(fromRole, toRole)) {
                // A dependency between roles has no single class; the first class that creates it locates the finding.
                val anchorClass = classByFqn.getValue(dependencies.getValue(link.from to link.to).keys.first())

                findings +=
                    Finding(
                        ruleId = RuleUtil.canonicalRuleId(rule),
                        message =
                            "Forbidden transitive role dependency observed: '$fromRole' -> '$toRole'. " +
                                "'${link.from}' depends on '${link.to}' on the path ${link.path.joinToString(" -> ")}.",
                        filePath = RuleUtil.filePathOf(anchorClass.location),
                        severity = rule.severity,
                        classFqn = anchorClass.fqName,
                        memberName = null,
                        data = details(fromRole, toRole, Direction.TRANSITIVE) + mapOf("from" to link.from, "to" to link.to),
                    )
            }
        }

        return findings
    }

    private fun details(
        fromRole: String,
        toRole: String,
        direction: Direction,
    ): Map<String, String> =
        mapOf(
            "fromRole" to fromRole,
            "toRole" to toRole,
            // Keep the exported "mode" key for compatibility with existing report consumers.
            "mode" to direction.wire,
        )

    private fun readParams(rule: RuleDef): ReadParams? {
        val params =
            Params.of(
                rule.params,
                path = "rules.${rule.type}.${rule.name}.params",
            )

        val forbidden =
            try {
                params.requireMap("forbidden")
            } catch (_: ParamError) {
                return null
            }

        val direction =
            try {
                params.optionalEnum<Direction>("direction") ?: Direction.DIRECT
            } catch (_: ParamError) {
                return null
            }

        val forbiddenPairs = ArrayList<Pair<String, String>>()

        for ((rawFromRole, rawTargets) in forbidden) {
            val fromRole = rawFromRole.trim()
            if (fromRole.isEmpty()) continue

            val targets = rawTargets as? List<*> ?: continue

            for (rawTarget in targets) {
                val toRole = (rawTarget as? String)?.trim() ?: continue
                if (toRole.isEmpty()) continue

                forbiddenPairs += fromRole to toRole
            }
        }

        return ReadParams(
            forbiddenPairs =
                forbiddenPairs
                    .distinct()
                    .sortedWith(
                        compareBy<Pair<String, String>>(
                            { it.first },
                            { it.second },
                        ),
                    ),
            direction = direction,
        )
    }

    private data class Link(
        val from: String,
        val to: String,
        val path: List<String>,
    )

    private class RoleGraph(
        dependencies: Set<Pair<String, String>>,
    ) {
        private val links = dependencies.sortedWith(compareBy({ it.first }, { it.second }))
        private val successors = links.groupBy({ it.first }, { it.second })
        private val predecessors = links.groupBy({ it.second }, { it.first })

        /**
         * The dependencies between roles that lead from [start] to [end] through at least one other role,
         * each with the shortest path that follows it.
         */
        fun linksBetween(
            start: String,
            end: String,
        ): List<Link> {
            val fromStart = reach(start, end, successors)
            val toEnd = reach(end, start, predecessors)

            return links
                .filter { (from, to) -> from != end && to != start && (from != start || to != end) }
                .filter { (from, to) -> from in fromStart && to in toEnd }
                .map { (from, to) -> Link(from, to, trace(fromStart, from).asReversed() + trace(toEnd, to)) }
        }

        /** Maps each role reached from [root] to the role it was reached from. [barrier] is reached but never passed. */
        private fun reach(
            root: String,
            barrier: String,
            edges: Map<String, List<String>>,
        ): Map<String, String?> {
            val reachedFrom = HashMap<String, String?>()
            val queue = ArrayDeque<String>()

            reachedFrom[root] = null
            queue.add(root)

            while (queue.isNotEmpty()) {
                val role = queue.removeFirst()
                if (role == barrier) continue

                for (next in edges[role].orEmpty()) {
                    if (next in reachedFrom) continue

                    reachedFrom[next] = role
                    queue.add(next)
                }
            }

            return reachedFrom
        }

        private fun trace(
            reachedFrom: Map<String, String?>,
            role: String,
        ): List<String> = generateSequence(role) { reachedFrom[it] }.toList()
    }

    private data class ReadParams(
        val forbiddenPairs: List<Pair<String, String>>,
        val direction: Direction,
    )

    private enum class Direction(
        val wire: String,
    ) {
        DIRECT("direct"),
        TRANSITIVE("transitive"),
    }
}
