/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.artifacts.baseline

import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadFeature
import io.shamash.artifacts.util.json.JsonEscaper
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.name

/** A baseline in an earlier format. Its entries identify findings differently, so none of them can match. */
class OutdatedBaselineException(
    message: String,
) : IllegalStateException(message)

/** Persists versioned fingerprints in `<outputDir>/baseline.json`. */
class BaselineStore {
    constructor()

    internal constructor(replacement: (Path, Path) -> Unit) {
        replaceBaseline = replacement
    }

    private var replaceBaseline: (Path, Path) -> Unit = { from, to ->
        Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        Unit
    }

    data class Baseline(
        val version: Int,
        val fingerprints: Set<String>,
    )

    private companion object {
        private const val FILE_NAME: String = "baseline.json"
        private const val VERSION: Int = 2
        private val ENTRY = Regex("[0-9a-f]{64}(:${BaselineEntries.VALUE.pattern})?")
        private val JSON_FACTORY = JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()
    }

    fun baselinePath(outputDir: Path): Path = outputDir.resolve(FILE_NAME).normalize()

    /**
     * Loads baseline from `<outputDir>/baseline.json`.
     *
     * Returns null if the file does not exist.
     *
     * @throws IllegalStateException if the file exists but cannot be parsed safely.
     */
    fun load(outputDir: Path): Baseline? = loadFile(baselinePath(outputDir))

    /** Reads a baseline from its exact path; missing files produce null. */
    fun loadFile(path: Path): Baseline? {
        if (!Files.exists(path)) return null

        val parsed = parseBaseline(Files.readString(path, StandardCharsets.UTF_8))
        if (parsed.version < VERSION) {
            throw OutdatedBaselineException(
                "Baseline $path was written by an earlier Shamash version, so its entries no longer match. " +
                    "Review the current findings, then replace the baseline.",
            )
        }
        if (parsed.version > VERSION) {
            throw IllegalStateException(
                "Unsupported baseline version ${parsed.version} in $path (supported: $VERSION).",
            )
        }
        return parsed
    }

    /**
     * Writes baseline to `<outputDir>/baseline.json` atomically (best-effort on the current filesystem).
     */
    fun write(
        outputDir: Path,
        fingerprints: Set<String>,
    ) {
        val path = baselinePath(outputDir)
        Files.createDirectories(path.parent)

        val json = serialize(fingerprints)

        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                "Baseline destination must be a regular file: $path"
            }
        }

        val tmp = Files.createTempFile(path.parent, ".${path.name}.", ".tmp")
        var previous: Path? = null
        var retainPrevious = false
        var failure: Throwable? = null
        try {
            Files.writeString(tmp, json, StandardCharsets.UTF_8)
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                val snapshot = Files.createTempFile(path.parent, ".${path.name}.previous-", ".tmp")
                previous = snapshot
                Files.copy(path, snapshot, StandardCopyOption.REPLACE_EXISTING)
            }
            try {
                replaceBaseline(tmp, path)
            } catch (error: Throwable) {
                failure = error
                try {
                    val snapshot = previous
                    if (snapshot == null) {
                        if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                            Files.delete(path)
                        }
                    } else if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ||
                        Files.mismatch(path, snapshot) != -1L
                    ) {
                        Files.move(
                            snapshot,
                            path,
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE,
                        )
                    }
                } catch (restoreFailure: Throwable) {
                    retainPrevious = true
                    error.addSuppressed(
                        IllegalStateException(
                            "Baseline restoration failed; inspect retained backup in ${path.parent}",
                            restoreFailure,
                        ),
                    )
                }
                throw error
            }
        } finally {
            cleanupTemporary(tmp, failure)
            if (!retainPrevious) {
                previous?.let { snapshot -> cleanupTemporary(snapshot, failure) }
            }
        }
    }

    private fun cleanupTemporary(
        path: Path,
        failure: Throwable?,
    ) {
        try {
            Files.deleteIfExists(path)
        } catch (cleanupFailure: Throwable) {
            failure?.addSuppressed(cleanupFailure)
        }
    }

    /** Encodes the same versioned baseline format used by the ASM engine. */
    fun serialize(fingerprints: Set<String>): String {
        require(fingerprints.all(ENTRY::matches)) {
            "Baseline fingerprints must be lowercase SHA-256 hex strings, each optionally followed by ':' and its accepted value."
        }
        val entries = BaselineEntries(fingerprints).toSet()
        val sb = StringBuilder(64 + entries.size * 72)
        sb.append("{\n")
        sb.append("  \"version\": ").append(VERSION).append(",\n")
        sb.append("  \"fingerprints\": [")

        var first = true
        for (fp in entries.sorted()) {
            if (!first) sb.append(',')
            sb
                .append('\n')
                .append("    \"")
                .append(JsonEscaper.escape(fp))
                .append('"')
            first = false
        }

        if (entries.isNotEmpty()) {
            sb.append('\n').append("  ")
        }
        sb.append("]\n")
        sb.append("}\n")
        return sb.toString()
    }

    private fun parseBaseline(raw: String): Baseline =
        try {
            JSON_FACTORY.createParser(raw).use { parser ->
                if (parser.nextToken() != JsonToken.START_OBJECT) {
                    invalid("expected a JSON object")
                }

                var version: Int? = null
                var fingerprints: Set<String>? = null

                while (true) {
                    val field = parser.nextToken() ?: invalid("unexpected end of object")
                    if (field == JsonToken.END_OBJECT) break
                    if (field != JsonToken.FIELD_NAME) invalid("expected a field name")

                    when (parser.currentName) {
                        "version" -> {
                            if (parser.nextToken() != JsonToken.VALUE_NUMBER_INT) {
                                invalid("\"version\" is not a number")
                            }
                            version = parser.text.toIntOrNull() ?: invalid("\"version\" must be a 32-bit integer")
                        }

                        "fingerprints" -> {
                            if (parser.nextToken() != JsonToken.START_ARRAY) {
                                invalid("\"fingerprints\" must be an array")
                            }
                            val values = LinkedHashSet<String>()
                            val seen = HashSet<String>()
                            while (true) {
                                val token = parser.nextToken() ?: invalid("unterminated fingerprints array")
                                if (token == JsonToken.END_ARRAY) break
                                if (token != JsonToken.VALUE_STRING) invalid("fingerprints must contain only strings")
                                val entry = parser.text
                                if (!ENTRY.matches(entry)) {
                                    invalid(
                                        "fingerprint must be a lowercase 64-character SHA-256 hex string, " +
                                            "optionally followed by ':' and its accepted value",
                                    )
                                }
                                if (!seen.add(entry.substringBefore(':'))) invalid("duplicate fingerprint")
                                values += entry
                            }
                            fingerprints = values
                        }

                        else -> {
                            invalid("unknown field ${parser.currentName}")
                        }
                    }
                }

                if (parser.nextToken() != null) invalid("trailing data after baseline object")
                Baseline(
                    version = version ?: invalid("missing field \"version\""),
                    fingerprints = fingerprints ?: invalid("missing field \"fingerprints\""),
                )
            }
        } catch (e: JacksonException) {
            throw IllegalStateException("Invalid baseline JSON: ${e.originalMessage}", e)
        }

    private fun invalid(message: String): Nothing = throw IllegalStateException("Invalid baseline JSON: $message.")
}
