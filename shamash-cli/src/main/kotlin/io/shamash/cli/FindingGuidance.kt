/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.artifacts.contract.Finding

/** Group only visible evidence. Baselines, severity totals and exported reports retain one finding per edge. */
internal object FindingGuidance {
    private fun rule(f: Finding) =
        f.ruleId
            .split('.', limit = 3)
            .take(2)
            .joinToString(".")

    fun advice(f: Finding): String? =
        when (rule(f)) {
            "graph.noCycles" -> {
                "Trace the return path. Look for a dependency you can remove or invert."
            }

            "arch.forbiddenRoleDependencies", "arch.allowedRoleDependencies" -> {
                "Check the allowed direction between these roles. Could the caller depend on an interface instead?"
            }

            "metrics.maxFanOut" -> {
                "Review which dependencies belong together and which responsibilities could move."
            }

            "api.maxPublicTypes" -> {
                "Check which types need to be visible to callers outside this package."
            }

            "api.forbiddenAnnotationUsage" -> {
                "Check whether the annotated code belongs in a layer that allows this annotation."
            }

            "metrics.maxMethodsPerClass", "metrics.maxFieldsPerClass" -> {
                "Look for a responsibility that can move with its related methods and fields."
            }

            else -> {
                null
            }
        }

    fun examples(f: Finding): String? =
        when (rule(f)) {
            "metrics.maxFanOut" -> f.data["examples"]?.let { "Dependencies include $it." }
            "api.maxPublicTypes" -> f.data["examples"]?.let { "Public types include $it." }
            else -> null
        }

    fun groups(findings: List<Finding>): List<List<Finding>> {
        // A node belongs to at most one cyclic component in a given rule and scope.
        val incident = mutableMapOf<Pair<String, String>, MutableList<Int>>()

        fun endpoints(f: Finding) = listOfNotNull(f.data["from"], f.data["to"]).map { f.ruleId to it }
        findings.forEachIndexed { index, f ->
            if (rule(f) == "graph.noCycles") {
                endpoints(f).forEach { incident.getOrPut(it) { mutableListOf() }.add(index) }
            }
        }
        val seen = BooleanArray(findings.size)
        val groups = mutableListOf<List<Finding>>()
        for ((index, first) in findings.withIndex()) {
            if (seen[index]) continue
            val group = mutableListOf(first)
            seen[index] = true
            var next = 0
            while (next < group.size) {
                for (node in endpoints(group[next++])) {
                    for (neighbor in incident.remove(node).orEmpty()) {
                        if (seen[neighbor]) continue
                        seen[neighbor] = true
                        group += findings[neighbor]
                    }
                }
            }
            groups += group
        }
        return groups
    }

    fun describe(group: List<Finding>): String {
        val first = group.first()
        if (group.size == 1) return first.message
        val second = group[1]
        val pair = group.size == 2 && first.data["from"] == second.data["to"] && first.data["to"] == second.data["from"]
        return if (pair) {
            "1 dependency cycle (2 findings)\n${first.data["from"]} -> ${first.data["to"]} -> ${first.data["from"]}"
        } else {
            "${group.size} related cyclic dependencies\n${first.message}"
        }
    }

    fun location(
        f: Finding,
        grouped: Boolean,
    ): String {
        val location = buildLocation(f.filePath, f.classFqn, f.memberName)
        return if (grouped) "${f.data["from"]} -> ${f.data["to"]}  $location" else location
    }
}
