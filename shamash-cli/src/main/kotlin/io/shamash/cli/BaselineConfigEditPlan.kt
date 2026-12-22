/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal data class BaselineConfigEditPlan(
    val path: Path,
    val updated: String?,
    private val original: String? = null,
) {
    fun apply() {
        val content = updated ?: return
        val tmp = Files.createTempFile(path.parent, ".${path.fileName}.", ".tmp")
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8)
            check(Files.readString(path) == original) { "Policy changed during analysis. Review it and retry." }
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    companion object {
        private const val CANNOT_SWITCH = "Cannot switch baseline.mode to VERIFY automatically:"
        private val TOP_LEVEL_BASELINE = Regex("^baseline\\s*:")
        private val BLOCK_MODE_KEY = Regex("^\\s+mode\\s*:")
        private val BLOCK_MODE = Regex("^(\\s*)mode\\s*:\\s*[^#\\r]*?(\\s*(#.*)?)$")
        private val INLINE_MODE = Regex("([{,]\\s*(?:mode|\"mode\"|'mode')\\s*:\\s*)(?:\"[^\"]*\"|'[^']*'|[^\\s,}]+)")

        fun prepare(
            path: Path,
            currentMode: BaselineMode,
        ): BaselineConfigEditPlan {
            if (currentMode == BaselineMode.VERIFY) return BaselineConfigEditPlan(path, null)

            val text = Files.readString(path, StandardCharsets.UTF_8)
            val lines = text.splitToSequence("\n").toMutableList()
            val baselineIndex = lines.indexOfFirst(TOP_LEVEL_BASELINE::containsMatchIn)
            require(baselineIndex >= 0) { "$CANNOT_SWITCH top-level baseline block not found." }

            val inline = lines[baselineIndex].substringAfter(':').trim()
            if (inline.isEmpty() || inline.startsWith("#")) {
                switchBlockMode(path, lines, baselineIndex)
            } else {
                switchInlineMode(lines, baselineIndex)
            }

            val newline = if (text.endsWith("\n")) "\n" else ""
            val updated = lines.joinToString("\n").trimEnd('\n') + newline
            return BaselineConfigEditPlan(path, updated, text)
        }

        private fun switchBlockMode(
            path: Path,
            lines: MutableList<String>,
            baselineIndex: Int,
        ) {
            var modeIndex = -1
            for (i in baselineIndex + 1 until lines.size) {
                val line = lines[i]
                if (line.isNotBlank() && !line.first().isWhitespace() && !line.trimStart().startsWith("#")) break
                if (BLOCK_MODE_KEY.containsMatchIn(line)) {
                    modeIndex = i
                    break
                }
            }
            require(modeIndex >= 0) { "$CANNOT_SWITCH block-style baseline.mode not found." }

            val match = BLOCK_MODE.matchEntire(lines[modeIndex]) ?: error("Cannot safely update baseline.mode in $path")
            lines[modeIndex] = "${match.groupValues[1]}mode: VERIFY${match.groupValues[2]}"
        }

        // Exactly one match is required: a second one is text that only looks like the key.
        private fun switchInlineMode(
            lines: MutableList<String>,
            baselineIndex: Int,
        ) {
            val line = lines[baselineIndex]
            val match = INLINE_MODE.findAll(line).singleOrNull()
            require(match != null) { "$CANNOT_SWITCH baseline.mode not found on the baseline line." }
            lines[baselineIndex] = line.replaceRange(match.range, match.groupValues[1] + "VERIFY")
        }
    }
}
