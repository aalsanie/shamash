/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.asm.core.scan.ScanResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

internal object CliGuidance {
    private val unexpectedArgument = Regex("Too many arguments! Couldn't process argument (.+)!")

    fun parserFailure(text: String): String {
        val line = text.lineSequence().first()
        return unexpectedArgument.matchEntire(line)?.let { "Unexpected argument: '${it.groupValues[1]}'" } ?: line
    }

    fun command(
        args: List<String>,
        windows: Boolean = System.getProperty("os.name").startsWith("Windows"),
    ): String =
        (listOf("shamash") + args).joinToString(" ") { value ->
            if (value.matches(Regex("[A-Za-z0-9_./:=+-]+"))) {
                value
            } else {
                "'" + value.replace("'", if (windows) "''" else "'\"'\"'") + "'"
            }
        }

    // The build plugins fork the CLI. Users can recover using the same tool without installing the CLI separately.
    fun policyHint(
        option: String? = null,
        tool: String? = System.getProperty("shamash.buildTool"),
    ): String =
        when (tool) {
            "gradle" -> {
                if (option == null) {
                    "Run the shamashInit Gradle task or set shamash.configFile to your existing policy."
                } else {
                    "Set shamash.configFile in the Gradle build to select one policy."
                }
            }

            "maven" -> {
                if (option == null) {
                    "Run mvn shamash:init or set -Dshamash.configFile to your existing policy."
                } else {
                    "Use -Dshamash.configFile=<path> to select one policy."
                }
            }

            else -> {
                if (option == null) {
                    "Choose a policy with --config or create one with shamash init."
                } else {
                    "Choose one explicitly with $option <path>. Relative paths are resolved under --project."
                }
            }
        }

    fun replaceBaseline(
        project: Path,
        config: Path?,
        registry: String?,
        tool: String? = System.getProperty("shamash.buildTool"),
    ): String =
        "To accept the current findings in its place, run " +
            when (tool) {
                "gradle" -> "the shamashBaseline Gradle task with --replace."
                "maven" -> "mvn compile shamash:baseline -Dshamash.replaceBaseline=true."
                else -> projectCommand("baseline create --force", project, config, registry)
            }

    fun projectCommand(
        command: String,
        project: Path,
        config: Path? = null,
        registry: String? = null,
    ): String =
        command(
            command.split(' ') + listOf("--project", project.toString()) +
                (config?.let { listOf("--config", it.toString()) } ?: emptyList()) +
                (registry?.let { listOf("--registry", it) } ?: emptyList()),
        )

    fun outcome(
        exit: Int,
        discovery: Boolean,
    ): String =
        when (exit) {
            0 -> if (discovery) "Discovery complete (report only)" else "Configured check passed"
            2 -> "Check could not start"
            3 -> "Check incomplete"
            4 -> "Findings reached the failure threshold"
            else -> "Check failed before completion"
        }

    fun nextStep(exit: Int): String =
        when (exit) {
            0 -> "Review the findings for the classes analyzed."
            2 -> "Correct the input shown below and rerun the check."
            3 -> "Resolve the reported errors and rerun the check to get a complete result."
            4 -> "Start with the highest-severity finding. Review the named class or dependency, make the intended change, then rerun."
            else -> "Open the failed step's log to see what needs attention."
        }
}

/** The job summary is optional. The scan remains authoritative if the runner cannot write it. */
internal object GitHubScanFeedback {
    fun publish(
        args: List<String>,
        exitCode: Int,
        result: ScanResult?,
        failure: String?,
        threshold: String?,
        environment: Map<String, String> = System.getenv(),
        output: (String) -> Unit = ::println,
        warning: (String) -> Unit = System.err::println,
    ) {
        if (environment["GITHUB_ACTIONS"] != "true") return
        val destination = environment["GITHUB_STEP_SUMMARY"]?.takeIf { it.isNotBlank() } ?: return
        val discovery = result != null && result.configPath == null
        try {
            val summary = render(args, exitCode, result, failure, threshold)
            Files.writeString(Path.of(destination), summary, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        } catch (e: Exception) {
            warning("Could not write the GitHub job summary. Scan exit code remains $exitCode. See the step log. ${e.message}")
        }
        if (exitCode != 0 || discovery) {
            val level = if (exitCode == 0) "notice" else "error"
            val detail =
                (failure ?: CliGuidance.nextStep(exitCode))
                    .take(500)
                    .replace("%", "%25")
                    .replace("\r", "%0D")
                    .replace("\n", "%0A")
            output("::$level title=Shamash::${CliGuidance.outcome(exitCode, discovery)}. $detail")
        }
    }

    internal fun render(
        args: List<String>,
        exitCode: Int,
        result: ScanResult?,
        failure: String?,
        threshold: String?,
    ): String =
        buildString {
            val discovery = result != null && result.configPath == null
            appendLine("\n### Shamash · ${CliGuidance.outcome(exitCode, discovery)}")
            appendLine()
            appendLine("Exit **$exitCode**. ${CliGuidance.nextStep(exitCode)}")
            appendLine()
            if (result != null) {
                if (discovery) {
                    appendLine("**Discovery only.** This scan used the built-in rules. Project policy enforcement was off.")
                } else {
                    appendLine("**Project rules.** Failure threshold: **$threshold**.")
                }
                appendLine()
                appendLine("<pre>Project: ${data(result.options.projectBasePath.toString())}")
                result.configPath?.let { appendLine("Config: ${data(it.toString())}") }
                result.engine?.export?.let { appendLine("Reports on the runner: ${data(it.outputDir.toString())}") }
                appendLine("</pre>")
                result.engine?.let { engine ->
                    val findings = engine.findings
                    val counts = findings.groupingBy { it.severity }.eachCount()
                    val severities = FindingSeverity.entries
                    val tallies = severities.joinToString(", ") { "${it.name.lowercase()}: ${counts[it] ?: 0}" }
                    val scanned = if (result.truncated) "${result.classUnits}+ (limited)" else result.classUnits.toString()
                    val accepted = engine.summary.findingStats.acceptedByBaseline
                    val baseline = if (accepted > 0) " Accepted by the baseline: **$accepted**." else ""
                    appendLine("Compiled classes: **$scanned**. Findings by severity: **$tallies**.$baseline")
                    if (findings.isNotEmpty()) {
                        appendLine()
                        // A failing error must stay visible even if earlier rules produced many lower-severity findings.
                        val sample =
                            severities
                                .asSequence()
                                .flatMap { severity ->
                                    findings.asSequence().filter { it.severity == severity }
                                }.take(10)
                        appendLine("<table><thead><tr><th>Severity</th><th>Rule</th><th>Finding</th><th>Location</th></tr></thead><tbody>")
                        val hints = mutableSetOf<String>()
                        for (group in FindingGuidance.groups(sample.toList())) {
                            val finding = group.first()
                            val locations = group.joinToString("<br>") { data(FindingGuidance.location(it, group.size > 1)) }
                            val advice = FindingGuidance.advice(finding)?.takeIf(hints::add)
                            val message =
                                listOfNotNull(FindingGuidance.describe(group), FindingGuidance.examples(finding), advice)
                                    .joinToString("<br>") { data(it) }
                            appendLine(
                                "<tr><td>${finding.severity}</td><td>${data(finding.ruleId)}</td>" +
                                    "<td>$message</td><td>$locations</td></tr>",
                            )
                        }
                        appendLine("</tbody></table>")
                        if (findings.size >
                            10
                        ) {
                            appendLine("Showing 10 of ${findings.size} findings. Rerun with `--all-findings` for the full list.")
                        }
                    }
                }
            }
            val diagnostics =
                sequence {
                    failure?.let { yield(it) }
                    if (result != null) {
                        if (result.truncated) yield("Class limit reached. Increase --max-classes or narrow the configured bytecode roots.")
                        for (issue in result.configErrors) yield("${issue.path}: ${issue.message}")
                        for (issue in result.scanErrors) yield("${issue.path ?: issue.phase}: ${issue.message}")
                        for (issue in result.factsErrors) yield("${issue.originId}: ${issue.message}")
                        for (issue in result.engine?.errors.orEmpty()) yield(issue.message)
                    }
                }.take(10).toList()
            if (diagnostics.isNotEmpty()) {
                appendLine()
                appendLine("Diagnostics (up to 10)")
                appendLine("<pre>" + diagnostics.joinToString("\n") { data(it) } + "</pre>")
            }
            appendLine()
            appendLine("Rerun from the same directory after building the project:")
            appendLine("<pre>${data(CliGuidance.command(args))}</pre>")
            appendLine()
        }

    // Render project-controlled strings only inside block-level HTML, where Markdown is not interpreted.
    private fun data(value: String): String =
        value
            .take(2000)
            .replace(Regex("[\\p{Cntrl}]"), " ")
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
}
