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
import io.shamash.asm.core.facts.query.FactIndex

class MaxFanOutRule : Rule {
    override val id: String = "metrics.maxFanOut"

    override fun evaluate(
        facts: FactIndex,
        rule: RuleDef,
        config: ShamashAsmConfigV1,
    ): List<Finding> {
        val params = readParams(rule) ?: return emptyList()

        val scope = RuleUtil.compileScope(rule.scope)

        val g =
            RuleUtil.buildDependencyGraph(
                facts = facts,
                granularity = params.granularity,
                includeExternalBuckets = params.includeExternal,
                scope = scope,
                rule = rule,
            )

        return RuleUtil
            .nodeLimitFindings(
                facts = facts,
                rule = rule,
                scope = scope,
                granularity = params.granularity,
                metric = "Fan-out",
                counts = RuleUtil.fanOut(g),
                max = params.max,
                details =
                    mapOf(
                        "granularity" to params.granularity.name.lowercase(),
                        "includeExternal" to params.includeExternal.toString(),
                    ),
            ).map { finding ->
                val dependencies = g.successors(finding.data.getValue("node")).sorted().take(5)
                finding.copy(data = finding.data + ("examples" to dependencies.joinToString(", ")))
            }
    }

    private data class ReadParams(
        val max: Int,
        val granularity: Granularity,
        val includeExternal: Boolean,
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

        val granularity = parseGranularity(runCatching { p.optionalString("granularity") }.getOrNull())
        val includeExternal = runCatching { p.optionalBoolean("includeExternal") }.getOrNull() ?: false

        return ReadParams(
            max = max,
            granularity = granularity,
            includeExternal = includeExternal,
        )
    }

    private fun parseGranularity(s: String?): Granularity {
        val v = s?.trim()?.lowercase()
        return when (v) {
            "class" -> Granularity.CLASS
            "module" -> Granularity.MODULE
            "package", null, "" -> Granularity.PACKAGE
            else -> Granularity.PACKAGE
        }
    }
}
