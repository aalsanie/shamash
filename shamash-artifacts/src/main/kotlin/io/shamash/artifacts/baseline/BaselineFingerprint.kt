/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.artifacts.baseline

import io.shamash.artifacts.contract.Finding
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlin.collections.component1
import kotlin.collections.component2

/**
 * Fingerprints use stable finding identity fields.
 * Human-readable messages are excluded so wording changes do not invalidate baselines.
 */
object BaselineFingerprint {
    fun sha256Hex(
        finding: Finding,
        normalizedProjectRelativePath: String,
    ): String {
        val md = MessageDigest.getInstance("SHA-256")

        fun put(s: String) {
            md.update(s.toByteArray(StandardCharsets.UTF_8))
            md.update(0x1F) // unit separator
        }

        val isFileBound = !finding.isBetweenRoles() && GRAPH_LEVEL_RULES.none { finding.isFrom(it) }

        put(if (isFileBound) "v3" else "v2") // baseline fingerprint version
        put(if (isFileBound) normalizedProjectRelativePath else "")
        if (isFileBound) {
            // A JAR can hold many classes. A JVM descriptor alone does not identify a member.
            put(finding.classFqn.orEmpty().trim())
            put(finding.memberName.orEmpty().trim())
        }

        put(finding.ruleId)
        put(finding.severity.name)

        put(finding.startOffset?.toString() ?: "")
        put(finding.endOffset?.toString() ?: "")

        val entries =
            finding.data.entries
                .filter { it.key !in EVIDENCE_KEYS }
                .sortedWith(compareBy<Map.Entry<String, String>> { it.key }.thenBy { it.value })
        for ((k, v) in entries) {
            put(k)
            put(v)
        }

        return md.digest().toHexLower()
    }

    private fun Finding.isFrom(rule: String): Boolean = ruleId == rule || ruleId.startsWith("$rule.")

    private fun Finding.isBetweenRoles(): Boolean = isFrom("arch.forbiddenRoleDependencies") && data["mode"] == "transitive"

    private fun ByteArray.toHexLower(): String {
        val out = CharArray(this.size * 2)
        var j = 0
        for (b in this) {
            val i = b.toInt() and 0xFF
            val hi = i ushr 4
            val lo = i and 0x0F
            out[j++] = HEX[hi]
            out[j++] = HEX[lo]
        }
        return String(out)
    }

    // Bounded samples that illustrate a finding. They change while the finding stays the same.
    private val EVIDENCE_KEYS = setOf("examples", "examplesTruncated")

    // These rules describe a package or the whole dependency graph; the class they are attached to is only a display location.
    // The same holds for a transitive role dependency, which is a dependency between two roles.
    private val GRAPH_LEVEL_RULES =
        setOf(
            "graph.noCycles",
            "graph.maxCycles",
            "graph.maxDependencyDensity",
            "graph.maxEdgeCount",
            "metrics.maxFanIn",
            "metrics.maxFanOut",
            "metrics.maxPackageSpread",
            "api.maxPublicTypes",
        )

    private val HEX: CharArray = "0123456789abcdef".toCharArray()
}
