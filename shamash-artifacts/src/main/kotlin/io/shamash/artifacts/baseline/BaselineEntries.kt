/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.artifacts.baseline

/**
 * The findings a baseline accepts. An entry is a fingerprint, or `fingerprint:value` for a finding of a limit rule.
 * Such a finding stays accepted until its value rises above the accepted one.
 */
class BaselineEntries(
    entries: Collection<String>,
) {
    private val plain = LinkedHashSet<String>()
    private val limits = LinkedHashMap<String, String>()

    init {
        for (entry in entries) {
            val value = entry.substringAfter(':', "")
            if (VALUE.matches(value)) {
                limits.merge(entry.substringBefore(':'), value) { accepted, other -> higher(accepted, other) }
            } else {
                plain += entry
            }
        }
    }

    fun accepts(entry: String): Boolean {
        val accepted = limits[entry.substringBefore(':')] ?: return entry in plain
        val value = entry.substringAfter(':', "")
        return VALUE.matches(value) && higher(accepted, value) == accepted
    }

    /** The accepted entries that [current] still contains. A limit keeps the lower of its accepted and current values. */
    fun retain(current: BaselineEntries): Set<String> {
        val retained = LinkedHashSet<String>()
        plain.filterTo(retained) { it in current.plain }
        for ((fingerprint, accepted) in limits) {
            val value = current.limits[fingerprint] ?: continue
            retained += "$fingerprint:${if (higher(accepted, value) == accepted) value else accepted}"
        }
        return retained
    }

    /** One entry per fingerprint. Of several values for the same fingerprint, the highest is kept. */
    fun toSet(): Set<String> = plain + limits.map { (fingerprint, value) -> "$fingerprint:$value" }

    private fun higher(
        first: String,
        second: String,
    ): String = if (second.toDouble() > first.toDouble()) second else first

    internal companion object {
        val VALUE = Regex("""(0|[1-9]\d*)(\.\d+)?([eE][-+]?\d+)?""")
    }
}
