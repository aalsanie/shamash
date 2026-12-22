/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import io.shamash.artifacts.baseline.BaselineCoordinator
import io.shamash.artifacts.baseline.BaselineEntries
import io.shamash.artifacts.baseline.BaselineStore
import io.shamash.artifacts.baseline.OutdatedBaselineException
import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.artifacts.report.layout.ExportOutputLayout
import io.shamash.asm.core.config.ProjectLayout
import io.shamash.asm.core.config.ValidationSeverity
import io.shamash.asm.core.config.schema.v1.model.BaselineMode
import io.shamash.asm.core.config.schema.v1.model.ExportFactsFormat
import io.shamash.asm.core.config.schema.v1.model.ScanScope
import io.shamash.asm.core.engine.ShamashAsmEngine
import io.shamash.asm.core.engine.rules.DefaultRuleRegistry
import io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider
import io.shamash.asm.core.export.analysis.AnalysisSidecarReader
import io.shamash.asm.core.export.facts.FactsClassRecord
import io.shamash.asm.core.export.facts.FactsEdgeRecord
import io.shamash.asm.core.export.facts.FactsReader
import io.shamash.asm.core.scan.RunOverrides
import io.shamash.asm.core.scan.RunnerOverrides
import io.shamash.asm.core.scan.ScanError
import io.shamash.asm.core.scan.ScanOptions
import io.shamash.asm.core.scan.ScanOverrides
import io.shamash.asm.core.scan.ShamashAsmScanRunner
import io.shamash.cli.analysis.AnalysisCliFormatter
import kotlinx.cli.ArgParser
import kotlinx.cli.ArgType
import kotlinx.cli.ExperimentalCli
import kotlinx.cli.Subcommand
import kotlinx.cli.default
import java.io.PrintWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.ServiceLoader
import kotlin.io.path.absolute
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(executeCli(args))
}

private class ParserExit(
    val text: String,
    val help: Boolean,
) : RuntimeException()

// kotlinx-cli 0.3.6 exits the JVM even for a misspelled option. Intercept its single exit hook
// before registering commands so both parent and child parsers return to our process boundary.
@Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")
private fun cliParser() =
    ArgParser(programName = "shamash", strictSubcommandOptionsOrder = true).apply {
        outputAndTerminate = { text, code -> throw ParserExit(text, code == 0) }
    }

@OptIn(ExperimentalCli::class)
internal fun executeCli(
    args: Array<String>,
    applyBaselineConfig: (BaselineConfigEditPlan) -> Unit = BaselineConfigEditPlan::apply,
    restoreBaselineFile: (Path, ByteArray?) -> Unit = ::restoreBaseline,
): Int {
    if (args.isEmpty()) {
        Console.println("Shamash checks the architecture of compiled Java and Kotlin code.")
        Console.println("Start in your project directory: build the project, then run `shamash scan`.")
        Console.println("Without a config, scan is report-only and changes no project files.")
        Console.println("For project policies, run `shamash init`, review the config, then scan again.")
        Console.println("Commands and options: shamash --help | shamash <command> --help")
        return ExitCode.OK.code
    }
    val parser = cliParser()
    val scanCommand = ScanCommand(args.toList())
    val commands =
        listOf(
            InitCommand(),
            ValidateCommand(),
            scanCommand,
            BaselineCommand(applyBaselineConfig, restoreBaselineFile),
            FactsCommand(),
            AnalysisCommand(),
            RegistryCommand(),
            VersionCommand(),
            LicenseCommand(),
        ).associateBy { it.name }
    parser.subcommands(*commands.values.toTypedArray())

    var failure: String? = null
    val requested = args.first()
    val helpCommand = CliGuidance.command(listOfNotNull(commands[requested]?.name, "--help"))
    if (!requested.startsWith("-") && requested !in commands) {
        Console.errln("Unknown command: '$requested'")
        Console.errln("Commands: ${commands.keys.joinToString()}")
        Console.errln("List the available commands and options with $helpCommand")
        return ExitCode.CONFIG_ERROR.code
    }
    val code =
        try {
            val parsed = parser.parse(args)
            commands.getValue(parsed.commandName).exitCode.code
        } catch (notice: ParserExit) {
            if (notice.help) {
                Console.println(notice.text)
                return ExitCode.OK.code
            }
            failure = CliGuidance.parserFailure(notice.text)
            Console.errln(failure)
            Console.errln("List the available commands and options with $helpCommand")
            ExitCode.CONFIG_ERROR.code
        } catch (e: IllegalArgumentException) {
            failure = e.message ?: "Invalid input."
            Console.errln(failure)
            Console.errln("Check options with $helpCommand")
            ExitCode.CONFIG_ERROR.code
        } catch (e: Exception) {
            failure = e.message ?: e.javaClass.simpleName
            Console.errln("Shamash could not finish. $failure")
            Console.errln("If this repeats, include the command and this message in your Shamash issue.")
            ExitCode.RUNTIME_ERROR.code
        }
    if (requested == "scan") {
        GitHubScanFeedback.publish(args.toList(), code, scanCommand.result, failure ?: scanCommand.recovery, scanCommand.threshold)
    }
    return code
}

private object Console {
    private val out = PrintWriter(System.out, true)
    private val err = PrintWriter(System.err, true)

    fun println(line: String = "") = out.println(line)

    fun errln(line: String = "") = err.println(line)
}

private object CliMeta {
    val version: String = CliMeta::class.java.`package`?.implementationVersion ?: "dev"
}

private enum class ExitCode(
    val code: Int,
) {
    OK(0),
    CONFIG_ERROR(2),
    RUNTIME_ERROR(3),
    FINDINGS_THRESHOLD(4),
}

private enum class FailOn {
    NONE,
    INFO,
    WARNING,
    ERROR,
    ;

    fun shouldFail(findings: Map<FindingSeverity, Int>): Boolean {
        val error = findings[FindingSeverity.ERROR] ?: 0
        val warning = findings[FindingSeverity.WARNING] ?: 0
        val info = findings[FindingSeverity.INFO] ?: 0
        return when (this) {
            NONE -> false
            ERROR -> error > 0
            WARNING -> error > 0 || warning > 0
            INFO -> error > 0 || warning > 0 || info > 0
        }
    }

    companion object {
        fun parse(raw: String): FailOn =
            when (raw.trim().uppercase()) {
                "NONE" -> NONE
                "INFO" -> INFO
                "WARNING", "WARN" -> WARNING
                "ERROR", "ERR" -> ERROR
                else -> throw IllegalArgumentException("Unknown fail-on severity: '$raw' (expected: NONE|INFO|WARNING|ERROR)")
            }
    }
}

@OptIn(ExperimentalCli::class)
private abstract class CommandBase(
    name: String,
    actionDescription: String,
) : Subcommand(name, actionDescription) {
    var exitCode: ExitCode = ExitCode.OK
        protected set

    final override fun execute() {
        exitCode = run()
    }

    protected abstract fun run(): ExitCode
}

private class VersionCommand : CommandBase("version", "Print Shamash CLI version") {
    override fun run(): ExitCode {
        Console.println("shamash-cli ${CliMeta.version}")
        return ExitCode.OK
    }
}

internal object LicenseInfo {
    private const val REPOSITORY = "https://github.com/aalsanie/shamash"

    fun sourceUrl(stream: java.io.InputStream?): String =
        stream
            ?.bufferedReader(StandardCharsets.UTF_8)
            ?.use { it.readLine()?.trim() }
            ?.takeIf { it.startsWith("$REPOSITORY/tree/") && it.length > "$REPOSITORY/tree/".length }
            ?: REPOSITORY

    fun lines(sourceUrl: String): List<String> =
        listOf(
            "Shamash CLI: AGPL-3.0-only",
            "License: https://www.gnu.org/licenses/agpl-3.0.html",
            "Source: $sourceUrl",
        )
}

private class LicenseCommand : CommandBase("license", "Show license and source") {
    override fun run(): ExitCode {
        val source = LicenseInfo.sourceUrl(CliMeta::class.java.getResourceAsStream("/META-INF/SOURCE"))
        LicenseInfo.lines(source).forEach(Console::println)
        return ExitCode.OK
    }
}

private fun discoverConfig(
    projectRoot: Path,
    option: String = "--config",
): Path? =
    try {
        ProjectLayout.discoverConfig(projectRoot)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException(
            "${e.message}\n${CliGuidance.policyHint(option)}",
            e,
        )
    }

private fun loadResourceBytes(path: String): ByteArray? = ProjectLayout::class.java.getResourceAsStream(path)?.use { it.readBytes() }

private fun noBytecode(projectRoot: Path): String {
    val build = ProjectBuildDetector.detect(projectRoot)?.let { "run ${it.command}" } ?: "build the project's JVM classes"
    return "No compiled JVM classes found. In $projectRoot, $build. " +
        "If you already built the project, check the configured class directories and JAR patterns."
}

private class InitCommand : CommandBase("init", "Create a small production-ready Shamash config") {
    private val project by option(ArgType.String, fullName = "project", description = "Project root").default(".")
    private val outPath: String? by option(ArgType.String, fullName = "path", description = "Output config path")
    private val force by option(ArgType.Boolean, fullName = "force", description = "Overwrite an existing config").default(false)
    private val stdout by option(ArgType.Boolean, fullName = "stdout", description = "Print config instead of writing it").default(false)
    private val preset by option(
        ArgType.String,
        fullName = "preset",
        description = "starter|spring|reference (default: starter)",
    ).default("starter")

    override fun run(): ExitCode {
        val projectRoot = Paths.get(project).normalize().absolute()
        val resource =
            when (preset.trim().lowercase()) {
                "starter", "default" -> {
                    ProjectLayout.STARTER_YML
                }

                "spring" -> {
                    ProjectLayout.SPRING_YML
                }

                "reference", "full" -> {
                    ProjectLayout.REFERENCE_YML
                }

                else -> {
                    Console.errln("Unknown preset '$preset' (expected: starter|spring|reference)")
                    return ExitCode.CONFIG_ERROR
                }
            }
        val bytes =
            loadResourceBytes(resource) ?: run {
                Console.errln("Embedded config resource not found: $resource")
                return ExitCode.RUNTIME_ERROR
            }
        if (stdout) {
            Console.println(String(bytes, StandardCharsets.UTF_8))
            return ExitCode.OK
        }

        val target =
            outPath?.let { projectRoot.resolve(it).normalize() }
                ?: discoverConfig(projectRoot, "--path") ?: projectRoot.resolve(ProjectLayout.ASM_CONFIG_RELATIVE_YML)
        return try {
            target.parent?.createDirectories()
            if (target.exists() && !force) {
                Console.errln("Config already exists: $target (use --force to overwrite)")
                Console.errln("To use it without replacing it: " + CliGuidance.projectCommand("validate", projectRoot, target))
                ExitCode.CONFIG_ERROR
            } else {
                Files.write(target, bytes)
                Console.println("Created: $target")
                Console.println("Preset : ${preset.trim().lowercase()}")
                Console.println()
                Console.println("Review the rules, then validate and scan:")
                Console.println("    " + CliGuidance.projectCommand("validate", projectRoot, target))
                Console.println("    " + CliGuidance.projectCommand("scan", projectRoot, target))
                Console.println("Review findings before deciding whether any existing violations should be accepted in a baseline.")
                ExitCode.OK
            }
        } catch (t: Throwable) {
            Console.errln("Failed to write config: ${t.message ?: t::class.java.simpleName}")
            ExitCode.RUNTIME_ERROR
        }
    }
}

private class ValidateCommand : CommandBase("validate", "Validate the project Shamash configuration") {
    private val project by option(ArgType.String, fullName = "project", description = "Project root").default(".")
    private val config: String? by option(ArgType.String, fullName = "config", description = "Explicit asm.yml path")
    private val registryId: String? by option(ArgType.String, fullName = "registry", description = "Advanced rule registry id")

    override fun run(): ExitCode {
        val projectRoot = Paths.get(project).normalize().absolute()
        val configPath = config?.let { projectRoot.resolve(it).normalize() } ?: discoverConfig(projectRoot)
        if (configPath == null || !configPath.isRegularFile()) {
            Console.errln("ASM config not found: " + (configPath ?: projectRoot.resolve(ProjectLayout.ASM_CONFIG_DIR)))
            Console.errln("Select an existing file with --config <path>, or create one: " + CliGuidance.projectCommand("init", projectRoot))
            return ExitCode.CONFIG_ERROR
        }
        val registry = RegistryProviders.resolve(registryId) ?: return ExitCode.CONFIG_ERROR
        val selectedEngine = ShamashAsmEngine(registry = registry, toolName = "Shamash", toolVersion = CliMeta.version)
        val validation =
            try {
                Files.newBufferedReader(configPath, StandardCharsets.UTF_8).use { selectedEngine.validateConfig(it) }
            } catch (t: Throwable) {
                Console.errln("Failed to read/validate config: ${t.message ?: t::class.java.simpleName}")
                return ExitCode.CONFIG_ERROR
            }
        if (validation.errors.isEmpty()) {
            Console.println("OK: $configPath")
            return ExitCode.OK
        }
        Console.errln("Config issues: ${validation.errors.size}")
        validation.errors.forEach { Console.errln("- ${it.severity.name} ${it.path}: ${it.message}") }
        return if (validation.errors.any { it.severity == ValidationSeverity.ERROR }) ExitCode.CONFIG_ERROR else ExitCode.OK
    }
}

private object RegistryProviders {
    data class LoadResult(
        val providers: Map<String, AsmRuleRegistryProvider>,
        val errors: List<String>,
    )

    private val cached by lazy { loadInternal() }

    fun load(): LoadResult = cached

    private fun loadInternal(): LoadResult {
        val errors = mutableListOf<String>()
        val providers = linkedMapOf<String, AsmRuleRegistryProvider>()
        try {
            val iterator = ServiceLoader.load(AsmRuleRegistryProvider::class.java).iterator()
            while (iterator.hasNext()) {
                val provider =
                    try {
                        iterator.next()
                    } catch (t: Throwable) {
                        errors += "Failed to load registry provider: ${t.message ?: t::class.java.simpleName}"
                        continue
                    }
                val id = provider.id.trim()
                if (id.isEmpty()) {
                    errors += "Registry provider ${provider::class.qualifiedName} has empty id"
                } else if (providers.putIfAbsent(id, provider) != null) {
                    errors += "Duplicate registry provider id: $id"
                }
            }
        } catch (t: Throwable) {
            errors += "ServiceLoader error: ${t.message ?: t::class.java.simpleName}"
        }
        return LoadResult(providers, errors)
    }

    fun resolve(raw: String?): io.shamash.asm.core.engine.rules.RuleRegistry? {
        val id = raw?.trim()?.takeIf { it.isNotEmpty() }
        if (id == null || id == "default") return DefaultRuleRegistry.create()
        val loaded = RegistryProviders.load()
        if (loaded.errors.isNotEmpty()) {
            loaded.errors.forEach { Console.errln("Registry provider load error: $it") }
            return null
        }
        val provider = loaded.providers[id]
        if (provider == null) {
            Console.errln("Unknown registry id: '$id'")
            Console.errln("Available registry ids: ${(loaded.providers.keys + "default").sorted().joinToString()}")
            Console.errln("Run: shamash registry list")
            return null
        }
        return try {
            provider.create()
        } catch (t: Throwable) {
            Console.errln("Registry '$id' failed to initialize: ${t.message ?: t::class.java.simpleName}")
            null
        }
    }
}

private class RegistryCommand : CommandBase("registry", "List available advanced rule registries") {
    private val action by argument(ArgType.String, description = "Action (supported: list)")

    override fun run(): ExitCode {
        if (action.lowercase() != "list") {
            Console.errln("Unknown registry action: '$action' (supported: list)")
            return ExitCode.CONFIG_ERROR
        }
        val loaded = RegistryProviders.load()
        if (loaded.errors.isNotEmpty()) {
            loaded.errors.forEach { Console.errln("- $it") }
            return ExitCode.RUNTIME_ERROR
        }
        val providers = loaded.providers.values.sortedBy { it.id }
        if (providers.isEmpty()) {
            Console.println("No registry providers found on the classpath. The built-in 'default' registry is available.")
            return ExitCode.OK
        }
        Console.println("ID       NAME                              IMPLEMENTATION")
        providers.forEach {
            Console.println("${it.id.padEnd(8)} ${(it.displayName.ifBlank { "(no displayName)" }).padEnd(33)} ${it::class.qualifiedName}")
        }
        return ExitCode.OK
    }
}

private class ScanCommand(
    private val invocation: List<String>,
) : CommandBase("scan", "Check compiled JVM code against architecture rules") {
    var result: io.shamash.asm.core.scan.ScanResult? = null
        private set
    var recovery: String? = null
        private set
    var threshold: String? = null
        private set
    private val project by option(ArgType.String, fullName = "project", description = "Project root").default(".")
    private val config: String? by option(ArgType.String, fullName = "config", description = "Explicit asm.yml path")
    private val requireConfig by option(
        ArgType.Boolean,
        fullName = "require-config",
        description = "Fail if no policy is found",
    ).default(false)
    private val scopeRaw: String? by option(ArgType.String, fullName = "scope", description = "Override scan scope")
    private val followSymlinksRaw: String? by option(ArgType.String, fullName = "follow-symlinks", description = "true|false")
    private val maxClassesOverride: Int? by option(ArgType.Int, fullName = "max-classes", description = "Max classes (>0)")
    private val maxJarBytesOverride: Int? by option(ArgType.Int, fullName = "max-jar-bytes", description = "Max jar bytes (>0)")
    private val maxClassBytesOverride: Int? by option(ArgType.Int, fullName = "max-class-bytes", description = "Max class bytes (>0)")
    private val registryId: String? by option(ArgType.String, fullName = "registry", description = "Advanced rule registry id")

    @Suppress("unused")
    private val includeFacts by option(
        ArgType.Boolean,
        fullName = "include-facts",
        description = "Deprecated: has no effect",
    ).default(false)
    private val exportFacts by option(ArgType.Boolean, fullName = "export-facts", description = "Force facts export").default(false)
    private val factsFormatRaw: String? by option(ArgType.String, fullName = "facts-format", description = "JSON|JSONL_GZ")
    private val failOnRaw by option(ArgType.String, fullName = "fail-on", description = "NONE|INFO|WARNING|ERROR").default("ERROR")

    @Suppress("unused")
    private val printFindings by option(
        ArgType.Boolean,
        fullName = "print-findings",
        description = "Deprecated: findings are printed by default",
    ).default(false)
    private val allFindings by option(ArgType.Boolean, fullName = "all-findings", description = "Print every finding").default(false)
    private val verbose by option(ArgType.Boolean, fullName = "verbose", description = "Print engine and scan diagnostics").default(false)
    private val printAnalysisSummary by option(
        ArgType.Boolean,
        fullName = "print-analysis-summary",
        description = "Print graphs/hotspots/scoring summary",
    ).default(false)

    override fun run(): ExitCode {
        val projectRoot = Paths.get(project).normalize().absolute()
        require(Files.isDirectory(projectRoot)) { "Project directory not found: $projectRoot. Use --project with the directory you built." }
        val failOn = FailOn.parse(failOnRaw)
        threshold = failOn.name
        val scope = parseScanScopeOrNull(scopeRaw)

        @Suppress("DEPRECATION")
        val deprecatedScope = scope == ScanScope.PROJECT_WITH_EXTERNAL_BUCKETS
        if (deprecatedScope) {
            Console.errln("--scope PROJECT_WITH_EXTERNAL_BUCKETS is deprecated and reads the same classes as PROJECT_ONLY.")
        }
        val follow = parseBoolOrNull(followSymlinksRaw, "--follow-symlinks")

        fun positive(
            value: Int?,
            name: String,
        ): Int? {
            require(value == null || value > 0) { "Invalid $name: $value (must be > 0)" }
            return value
        }
        val maxClasses = positive(maxClassesOverride, "--max-classes")
        val maxJarBytes = positive(maxJarBytesOverride, "--max-jar-bytes")
        val maxClassBytes = positive(maxClassBytesOverride, "--max-class-bytes")
        val factsFormat = parseFactsFormatOrNull(factsFormatRaw, exportFacts)
        val projectConfig = config?.let { projectRoot.resolve(it).normalize() } ?: discoverConfig(projectRoot)
        require(!requireConfig || projectConfig != null) {
            "No Shamash policy found in ${projectRoot.resolve(ProjectLayout.ASM_CONFIG_DIR)}. ${CliGuidance.policyHint()}"
        }
        require(projectConfig != null || !exportFacts) {
            "--export-facts requires a project config. Create and review one first: " + CliGuidance.projectCommand("init", projectRoot)
        }
        val scanOverrides = ScanOverrides(scope, follow, maxClasses, maxJarBytes, maxClassBytes)
        val overrides =
            RunOverrides(scan = scanOverrides).takeIf {
                listOf(scope, follow, maxClasses, maxJarBytes, maxClassBytes).any { value -> value != null }
            }
        val registry =
            RegistryProviders.resolve(registryId) ?: run {
                recovery = "Could not load the selected rule registry. Check its provider and run shamash registry list."
                return ExitCode.CONFIG_ERROR
            }
        val runner = ShamashAsmScanRunner(ShamashAsmEngine(registry = registry, toolName = "Shamash", toolVersion = CliMeta.version))
        val res =
            runner.run(
                ScanOptions(
                    projectBasePath = projectRoot,
                    projectName = projectRoot.fileName?.toString() ?: "project",
                    configPath = projectConfig,
                    exportFacts = exportFacts,
                    factsFormatOverride = factsFormat,
                ),
                overrides,
            )
        result = res
        val discoveryMode = res.configPath == null

        if (res.configErrors.isNotEmpty()) {
            Console.errln("Config issues: ${res.configErrors.size}")
            res.configErrors.forEach { Console.errln("- ${it.severity.name} ${it.path}: ${it.message}") }
            if (res.hasConfigErrors) {
                Console.errln(
                    "Validate the corrected rules: " + CliGuidance.projectCommand("validate", projectRoot, projectConfig, registryId),
                )
                return ExitCode.CONFIG_ERROR
            }
        }
        if (res.scanErrors.isNotEmpty()) {
            Console.errln("Scan errors: ${res.scanErrors.size}")
            res.scanErrors.forEach { Console.errln("- ${it.phase.name}: ${it.message}${it.path?.let { p -> " [$p]" } ?: ""}") }
        }
        if (res.factsErrors.isNotEmpty()) {
            Console.errln("Facts errors: ${res.factsErrors.size}")
            if (verbose) {
                res.factsErrors.forEach { Console.errln("- ${it.originId} :: ${it.phase}: ${it.message}") }
            } else {
                Console.errln("Inspect the affected bytecode: " + CliGuidance.command(invocation + "--verbose"))
            }
        }
        if (res.truncated) {
            Console.errln("Scan incomplete: the class limit was reached. Increase --max-classes or reduce the scan scope.")
        }
        val engine = res.engine
        if (engine == null) {
            val configReadFailed = projectConfig != null && res.scanErrors.all { it.phase == ScanError.Phase.CONFIG_READ }
            if (res.hasScanErrors) {
                Console.errln("Correct the paths or permissions shown above, then retry: " + CliGuidance.command(invocation))
                return if (configReadFailed) ExitCode.CONFIG_ERROR else ExitCode.RUNTIME_ERROR
            }
            if (res.classUnits == 0) {
                val hint = noBytecode(projectRoot)
                recovery = hint
                Console.errln(hint)
                Console.errln("Then retry: " + CliGuidance.command(invocation))
                return ExitCode.CONFIG_ERROR
            }
            Console.errln("Engine did not run.")
            return ExitCode.RUNTIME_ERROR
        }
        engine.errors.forEach { Console.errln("Engine error: ${it.message}") }
        if (engine.errors.any { it.cause?.type == OutdatedBaselineException::class.qualifiedName }) {
            Console.errln(CliGuidance.replaceBaseline(projectRoot, projectConfig, registryId))
        }

        val findings = engine.findings
        val counts = findings.groupingBy { it.severity }.eachCount()
        val accepted = engine.summary.findingStats.acceptedByBaseline
        if (discoveryMode) {
            Console.println("Shamash - discovery scan")
            Console.println("Report-only mode. No project files were changed.")
            Console.println()
        }
        if (findings.isEmpty()) {
            val message =
                if (!res.isSuccess) {
                    "No findings in the incomplete analysis."
                } else if (accepted > 0) {
                    "No new findings from the rules evaluated against the scanned classes."
                } else {
                    "No findings from the rules evaluated against the scanned classes."
                }
            Console.println(message)
        } else {
            val limit = if (allFindings || printFindings) findings.size else 20
            val groups = FindingGuidance.groups(findings.take(limit))
            if (groups.any { it.size > 1 }) {
                Console.println("Shamash reported ${findings.size} findings")
            } else {
                Console.println("Shamash found ${findings.size} architecture issue${if (findings.size == 1) "" else "s"}")
            }
            Console.println()
            val adviceShown = mutableSetOf<String>()
            for (group in groups) {
                val first = group.first()
                Console.println("${first.severity.toString().padEnd(7)} ${first.ruleId}")
                Console.println(FindingGuidance.describe(group).prependIndent("        "))
                for (finding in group) {
                    val location = FindingGuidance.location(finding, group.size > 1)
                    if (location.isNotBlank()) Console.println("        $location")
                }
                FindingGuidance.examples(first)?.let { Console.println("        $it") }
                val advice = FindingGuidance.advice(first)
                if (advice != null && adviceShown.add(advice)) Console.println("        $advice")
                Console.println()
            }
            if (findings.size > limit) {
                Console.println("Showing $limit of ${findings.size} findings. Use --all-findings to print everything.")
                Console.println()
            }
        }

        val scanned = if (res.truncated) "${res.classUnits}+ classes" else quantity(res.classUnits, "class", "classes")
        Console.println("$scanned scanned")
        Console.println(
            "${quantity(counts[FindingSeverity.ERROR] ?: 0, "error")}, " +
                "${quantity(counts[FindingSeverity.WARNING] ?: 0, "warning")}, ${counts[FindingSeverity.INFO] ?: 0} info",
        )
        if (accepted > 0) {
            Console.println("$accepted finding${if (accepted == 1) "" else "s"} accepted by the baseline")
        }

        if (discoveryMode) {
            Console.println()
            Console.println("Project rules were not enforced; --fail-on does not apply in discovery mode.")
            Console.println("To choose project rules, create and review a config: " + CliGuidance.projectCommand("init", projectRoot))
        }

        engine.export?.outputDir?.let { Console.println("Reports: $it") }

        if (verbose) printVerbose(res, engine.summary)
        if (printAnalysisSummary) printAnalysis(engine)

        if (!res.isSuccess) {
            Console.errln("Check incomplete (exit 3). Resolve the errors above before treating this check as a pass.")
            return ExitCode.RUNTIME_ERROR
        }
        return if (discoveryMode) {
            ExitCode.OK
        } else if (failOn.shouldFail(counts)) {
            Console.errln("Check failed (exit 4): findings reached --fail-on ${failOn.name}.")
            Console.errln("Review the findings, make the intended changes, then rerun: " + CliGuidance.command(invocation))
            ExitCode.FINDINGS_THRESHOLD
        } else {
            Console.println("Check complete: the configured --fail-on ${failOn.name} threshold was not reached.")
            ExitCode.OK
        }
    }

    private fun printVerbose(
        res: io.shamash.asm.core.scan.ScanResult,
        summary: io.shamash.asm.core.engine.EngineRunSummary,
    ) {
        Console.println()
        Console.println("--- Diagnostics ---")
        Console.println("Project     : ${summary.projectName}")
        Console.println("Base path   : ${summary.projectBasePath}")
        Console.println("Config      : ${res.configPath}")
        Console.println(
            "Facts       : classes=${summary.factsStats.classes} methods=${summary.factsStats.methods} fields=${summary.factsStats.fields} edges=${summary.factsStats.edges}",
        )
        Console.println(
            "Rules       : configured=${summary.ruleStats.configuredRules} executed=${summary.ruleStats.executedRules} skipped=${summary.ruleStats.skippedRules}",
        )
        res.appliedOverrides?.scan?.let { Console.println("Overrides   : $it") }
        res.appliedOverrides?.runner?.let { Console.println("Run override: $it") }
        Console.println("Export dir  : ${res.engine?.export?.outputDir ?: "(disabled)"}")
    }

    private fun printAnalysis(engine: io.shamash.asm.core.engine.EngineResult) {
        val export = engine.export
        val fromExport =
            export?.let {
                AnalysisSidecarReader.readAll(
                    graphsPath = it.analysisGraphsPath,
                    hotspotsPath = it.analysisHotspotsPath,
                    scoresPath = it.analysisScoresPath,
                )
            }
        val analysis = engine.analysis ?: fromExport
        Console.println()
        if (analysis == null || analysis.isEmpty) {
            Console.println("Analysis: (none)")
        } else {
            AnalysisCliFormatter.summaryLines(analysis, topCycles = 5, topHotspots = 5, topScores = 5).forEach { Console.println(it) }
        }
    }
}

private fun quantity(
    count: Int,
    singular: String,
    plural: String = "${singular}s",
): String = "$count ${if (count == 1) singular else plural}"

private class BaselineCommand(
    private val applyBaselineConfig: (BaselineConfigEditPlan) -> Unit,
    private val restoreBaselineFile: (Path, ByteArray?) -> Unit,
) : CommandBase("baseline", "Manage accepted architecture debt") {
    private val action by argument(ArgType.String, description = "Action (create or prune)")
    private val project by option(ArgType.String, fullName = "project", description = "Project root").default(".")
    private val config: String? by option(ArgType.String, fullName = "config", description = "Explicit asm.yml path")
    private val registryId: String? by option(ArgType.String, fullName = "registry", description = "Advanced rule registry id")
    private val force by option(ArgType.Boolean, fullName = "force", description = "Replace an existing baseline").default(false)

    override fun run(): ExitCode {
        val prune = action.trim().equals("prune", ignoreCase = true)
        if (!prune && !action.trim().equals("create", ignoreCase = true)) {
            Console.errln("Unknown baseline action: '$action' (supported: create, prune)")
            return ExitCode.CONFIG_ERROR
        }
        val projectRoot = Paths.get(project).normalize().absolute()
        val configPath = config?.let { projectRoot.resolve(it).normalize() } ?: discoverConfig(projectRoot)
        if (configPath == null || !configPath.isRegularFile()) {
            Console.errln("No Shamash config found: " + (configPath ?: projectRoot.resolve(ProjectLayout.ASM_CONFIG_DIR)))
            Console.errln(CliGuidance.policyHint())
            return ExitCode.CONFIG_ERROR
        }
        val registry = RegistryProviders.resolve(registryId) ?: return ExitCode.CONFIG_ERROR
        val selectedEngine = ShamashAsmEngine(registry = registry, toolName = "Shamash", toolVersion = CliMeta.version)
        val originalPolicy: String
        val validation =
            try {
                originalPolicy = Files.readString(configPath)
                selectedEngine.validateConfig(originalPolicy.reader())
            } catch (t: Throwable) {
                Console.errln("Failed to read config: ${t.message ?: t::class.java.simpleName}")
                return ExitCode.CONFIG_ERROR
            }
        val cfg = validation.config
        if (!validation.ok || cfg == null) {
            validation.errors.forEach { Console.errln("- ${it.severity.name} ${it.path}: ${it.message}") }
            return ExitCode.CONFIG_ERROR
        }
        require(cfg.baseline.path.isNotBlank()) {
            "Set baseline.path to .shamash/baseline/asm-baseline.json before running baseline $action."
        }
        require(!prune || cfg.baseline.mode == BaselineMode.VERIFY) { "Pruning requires baseline.mode: VERIFY." }
        require(!prune || !force) { "Remove --force. Pruning only removes entries that no longer match." }
        val configEdit =
            try {
                val plan = BaselineConfigEditPlan.prepare(configPath, cfg.baseline.mode)
                plan.updated?.let { text ->
                    val proposed = selectedEngine.validateConfig(text.reader())
                    val expected = cfg.copy(baseline = cfg.baseline.copy(mode = BaselineMode.VERIFY))
                    require(proposed.ok && proposed.config == expected) { "Could not safely change only baseline.mode." }
                }
                plan
            } catch (t: Throwable) {
                Console.errln(t.message ?: "Unable to prepare baseline configuration update")
                Console.errln(
                    "Set baseline.mode to VERIFY in $configPath, then retry: " +
                        CliGuidance.projectCommand("baseline $action", projectRoot, configPath, registryId),
                )
                return ExitCode.CONFIG_ERROR
            }
        val baselinePath = resolveBaselinePath(projectRoot, cfg.baseline.path)
        require(baselinePath != configPath) { "Choose a baseline.path separate from the policy file." }
        val reportDir = projectRoot.resolve(cfg.export.outputDir.trim()).normalize()
        require(
            !cfg.export.enabled || baselinePath.parent != reportDir ||
                baselinePath.fileName.toString() !in ExportOutputLayout.MANAGED_REPORT_FILE_NAMES,
        ) {
            "Choose a baseline.path separate from the generated reports."
        }
        if (!prune && baselinePath.exists() && !force) {
            Console.errln("Baseline already exists: $baselinePath")
            Console.errln("Review new findings with " + CliGuidance.projectCommand("scan", projectRoot, configPath, registryId))
            Console.errln("Use --force only if you intend to replace the accepted baseline with the current findings.")
            return ExitCode.CONFIG_ERROR
        }
        val previousBaseline =
            try {
                if (baselinePath.exists()) Files.readAllBytes(baselinePath) else null
            } catch (t: Throwable) {
                Console.errln("Cannot safely snapshot existing baseline: ${t.message ?: t::class.java.simpleName}")
                return ExitCode.RUNTIME_ERROR
            }

        val store = BaselineStore()
        val accepted =
            if (prune) {
                val existing =
                    try {
                        store.loadFile(baselinePath)
                    } catch (e: Exception) {
                        Console.errln("Cannot prune $baselinePath. ${e.message}")
                        Console.errln(
                            if (e is OutdatedBaselineException) {
                                CliGuidance.replaceBaseline(projectRoot, configPath, registryId)
                            } else {
                                "Restore a valid baseline from version control, then retry pruning."
                            },
                        )
                        return ExitCode.RUNTIME_ERROR
                    }
                requireNotNull(existing) { "No baseline at $baselinePath. Run baseline create first." }.fingerprints
            } else {
                emptySet()
            }
        // Scan without publishing. Decide what to keep only after a complete analysis.
        val runner = ShamashAsmScanRunner(selectedEngine)
        val res =
            runner.run(
                ScanOptions(projectBasePath = projectRoot, configPath = configPath),
                RunOverrides(runner = RunnerOverrides(baselineMode = BaselineMode.NONE, exportEnabled = false)),
            )
        if (res.configErrors.isNotEmpty()) {
            res.configErrors.forEach { Console.errln("- ${it.severity.name} ${it.path}: ${it.message}") }
            if (res.hasConfigErrors) return ExitCode.CONFIG_ERROR
        }
        if (res.scanErrors.isNotEmpty()) {
            res.scanErrors.forEach { Console.errln("- ${it.phase}: ${it.message}") }
            return ExitCode.RUNTIME_ERROR
        }
        if (res.classUnits == 0) {
            Console.errln(noBytecode(projectRoot))
            Console.errln("Then retry: " + CliGuidance.projectCommand("baseline $action", projectRoot, configPath, registryId))
            return ExitCode.CONFIG_ERROR
        }
        val engine = res.engine ?: return ExitCode.RUNTIME_ERROR.also { Console.errln("Engine did not run.") }
        if (engine.errors.isNotEmpty()) {
            engine.errors.forEach { Console.errln("- ${it.message}") }
            Console.errln("Baseline update skipped because the engine reported errors.")
            return ExitCode.RUNTIME_ERROR
        }
        if (!res.isSuccess) {
            Console.errln("Baseline update skipped because analysis was incomplete.")
            return ExitCode.RUNTIME_ERROR
        }
        val current = BaselineCoordinator().computeFingerprints(projectRoot, engine.findings)
        val baseline = BaselineEntries(accepted)
        val retained = if (prune) baseline.retain(BaselineEntries(current)) else current
        val bytes = store.serialize(retained).toByteArray(StandardCharsets.UTF_8)
        try {
            check(Files.readString(configPath) == originalPolicy) { "Policy changed during analysis. Review it and retry." }
            val onDisk = if (baselinePath.exists()) Files.readAllBytes(baselinePath) else null
            check(previousBaseline.contentEquals(onDisk)) { "Baseline changed during analysis. Review it and retry." }
            Files.createDirectories(baselinePath.parent)
            restoreBaseline(baselinePath, bytes)
        } catch (t: Exception) {
            Console.errln("Baseline generation failed: ${t.message}")
            return ExitCode.RUNTIME_ERROR
        }
        if (prune) {
            Console.println("Resolved entries removed: ${accepted.size - retained.size}")
            Console.println("Accepted values lowered: ${retained.count { it !in accepted }}")
            Console.println("Remaining accepted entries: ${retained.size}")
            Console.println("Findings outside the baseline: ${current.count { !baseline.accepts(it) }}")
            Console.println("Run " + CliGuidance.projectCommand("scan", projectRoot, configPath, registryId) + " to check the policy.")
            return ExitCode.OK
        }
        try {
            applyBaselineConfig(configEdit)
        } catch (t: Throwable) {
            Console.errln("Failed to switch baseline config to VERIFY: ${t.message ?: t::class.java.simpleName}")
            try {
                check(bytes.contentEquals(Files.readAllBytes(baselinePath))) { "Baseline changed after publication. Review $baselinePath." }
                restoreBaselineFile(baselinePath, previousBaseline)
            } catch (restore: Throwable) {
                Console.errln("Baseline restoration also failed: ${restore.message ?: restore::class.java.simpleName}")
            }
            return ExitCode.RUNTIME_ERROR
        }
        val counts = engine.findings.groupingBy { it.severity }.eachCount()
        Console.println("Analyzed ${quantity(res.classUnits, "class", "classes")}.")
        Console.println()
        Console.println("Existing architecture debt:")
        Console.println("  ${quantity(counts[FindingSeverity.ERROR] ?: 0, "error")}")
        Console.println("  ${quantity(counts[FindingSeverity.WARNING] ?: 0, "warning")}")
        Console.println("  ${counts[FindingSeverity.INFO] ?: 0} info")
        Console.println()
        Console.println("Baseline created:")
        Console.println("  $baselinePath")
        Console.println()
        Console.println("Config baseline mode: VERIFY")
        Console.println("Future scans will report findings that do not match this baseline.")
        Console.println("Commit the config and baseline together.")
        return ExitCode.OK
    }
}

internal fun restoreBaseline(
    path: Path,
    previous: ByteArray?,
) {
    if (previous == null) {
        Files.deleteIfExists(path)
        return
    }
    require(!Files.isSymbolicLink(path)) { "Choose a baseline file that is not a symbolic link: $path" }
    val tmp = Files.createTempFile(path.parent, ".${path.fileName}.", ".tmp")
    try {
        Files.write(tmp, previous)
        Files.move(tmp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    } finally {
        Files.deleteIfExists(tmp)
    }
}

private fun resolveBaselinePath(
    projectRoot: Path,
    raw: String,
): Path {
    val p =
        Paths
            .get(raw)
            .let { if (it.isAbsolute) it else projectRoot.resolve(it) }
            .normalize()
            .absolute()
    return if (p.toString().endsWith(".json")) p else p.resolve("baseline.json").normalize()
}

internal fun buildLocation(
    filePath: String,
    classFqn: String?,
    memberName: String?,
): String =
    buildString {
        if (filePath.isNotBlank()) append(filePath)
        if (!classFqn.isNullOrBlank()) {
            if (isNotEmpty()) append(" :: ")
            append(classFqn)
            if (!memberName.isNullOrBlank()) append('#').append(memberName)
        }
    }

private fun parseFactsFormatOrNull(
    raw: String?,
    enabled: Boolean,
): ExportFactsFormat? {
    if (!enabled) return null
    return when (val value = raw?.trim()?.takeIf { it.isNotEmpty() }?.uppercase() ?: return null) {
        "JSON" -> ExportFactsFormat.JSON
        "JSONL_GZ", "JSONL", "JSONL.GZ" -> ExportFactsFormat.JSONL_GZ
        else -> throw IllegalArgumentException("Unknown --facts-format: '$value' (expected: JSON|JSONL_GZ)")
    }
}

@Suppress("DEPRECATION")
private fun parseScanScopeOrNull(raw: String?): ScanScope? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() }?.uppercase() ?: return null
    return when (value) {
        "PROJECT_ONLY" -> ScanScope.PROJECT_ONLY

        "ALL_SOURCES" -> ScanScope.ALL_SOURCES

        "PROJECT_WITH_EXTERNAL_BUCKETS" -> ScanScope.PROJECT_WITH_EXTERNAL_BUCKETS

        else -> throw IllegalArgumentException(
            "Unknown --scope: '$value' (expected: PROJECT_ONLY|ALL_SOURCES)",
        )
    }
}

private fun parseBoolOrNull(
    raw: String?,
    optionName: String,
): Boolean? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() }?.lowercase() ?: return null
    return when (value) {
        "true" -> true
        "false" -> false
        else -> throw IllegalArgumentException("Unknown $optionName: '$value' (expected: true|false)")
    }
}

private class AnalysisCommand : CommandBase("analysis", "Print summaries from exported graph/hotspot/score artifacts") {
    private val dirRaw: String? by option(ArgType.String, fullName = "dir", description = "Export output directory")
    private val top by option(ArgType.Int, fullName = "top", description = "Entries per section").default(5)

    override fun run(): ExitCode {
        if (top < 0) {
            Console.errln("--top must be >= 0; use 0 to show section totals only.")
            return ExitCode.CONFIG_ERROR
        }
        val projectBase = Paths.get(".").toAbsolutePath().normalize()
        val defaultOut = ExportOutputLayout.normalizeOutputDir(projectBasePath = projectBase, outputDir = null)
        val dir = (dirRaw?.let { Paths.get(it) } ?: defaultOut).toAbsolutePath().normalize()
        val graphs = dir.resolve(ExportOutputLayout.ANALYSIS_GRAPHS_JSON_FILE_NAME)
        val hotspots = dir.resolve(ExportOutputLayout.ANALYSIS_HOTSPOTS_JSON_FILE_NAME)
        val scores = dir.resolve(ExportOutputLayout.ANALYSIS_SCORES_JSON_FILE_NAME)
        if (!Files.exists(graphs) && !Files.exists(hotspots) && !Files.exists(scores)) {
            Console.errln("No analysis artifacts found under: $dir")
            Console.errln("Run a configured scan with analysis exports enabled, then use --dir with the printed Reports directory.")
            return ExitCode.RUNTIME_ERROR
        }
        try {
            AnalysisCliFormatter
                .summaryLines(
                    AnalysisSidecarReader.readAll(graphs, hotspots, scores),
                    top,
                    top,
                    top,
                ).forEach { Console.println(it) }
        } catch (e: Exception) {
            Console.errln("Could not read analysis reports in $dir: ${e.message}")
            Console.errln("Regenerate the reports with the configured scan, then retry with the printed Reports directory.")
            return ExitCode.RUNTIME_ERROR
        }
        return ExitCode.OK
    }
}

private fun packageOf(fqn: String): String = fqn.lastIndexOf('.').let { if (it <= 0) "" else fqn.substring(0, it) }

private class BoundedCounter(
    private val maxKeys: Int,
) {
    private val counts = HashMap<String, Long>()
    var droppedIncrements: Long = 0
        private set

    fun increment(
        key: String,
        delta: Long = 1L,
    ) {
        if (key.isEmpty()) return
        val current = counts[key]
        if (current != null) {
            counts[key] = current + delta
        } else if (counts.size >= maxKeys) {
            droppedIncrements += delta
        } else {
            counts[key] = delta
        }
    }

    fun get(key: String): Long = counts[key] ?: 0L

    fun top(n: Int): List<Pair<String, Long>> =
        counts.entries
            .asSequence()
            .map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first })
            .take(n.coerceAtLeast(0))
            .toList()
}

private class FactsCommand : CommandBase("facts", "Inspect exported facts") {
    private val path: String? by option(ArgType.String, fullName = "path", description = "facts.jsonl.gz or facts.json")
    private val classFqn: String? by option(ArgType.String, fullName = "class", description = "Class FQN")
    private val packagePrefix: String? by option(ArgType.String, fullName = "package", description = "Package prefix")
    private val edgeFrom: String? by option(ArgType.String, fullName = "edge-from", description = "Edge source FQN")
    private val edgeTo: String? by option(ArgType.String, fullName = "edge-to", description = "Edge target FQN")
    private val top by option(ArgType.Int, fullName = "top", description = "Top N").default(20)
    private val maxKeys by option(ArgType.Int, fullName = "max-keys", description = "Counter key cap").default(200_000)

    override fun run(): ExitCode {
        val raw = path?.trim().orEmpty()
        if (raw.isEmpty()) {
            Console.errln("Missing --path")
            Console.errln("Choose an exported facts file: shamash facts --path <facts.json or facts.jsonl.gz>")
            Console.errln("To generate it, run a configured scan with --export-facts and use the printed Reports directory.")
            return ExitCode.CONFIG_ERROR
        }
        val p = Paths.get(raw).normalize().absolute()
        if (!p.isRegularFile()) {
            Console.errln("Facts file not found: $p")
            return ExitCode.CONFIG_ERROR
        }
        if (maxKeys <= 0 || top < 0) {
            Console.errln("--max-keys must be > 0 and --top must be >= 0")
            return ExitCode.CONFIG_ERROR
        }

        val target = classFqn?.trim()?.takeIf { it.isNotEmpty() }
        val pkgPrefix = packagePrefix?.trim()?.takeIf { it.isNotEmpty() }
        val fromFilter = edgeFrom?.trim()?.takeIf { it.isNotEmpty() }
        val toFilter = edgeTo?.trim()?.takeIf { it.isNotEmpty() }
        val wantEdges = target != null || pkgPrefix != null || fromFilter != null || toFilter != null

        var projectName: String? = null
        var tool: String? = null
        var toolVersion: String? = null
        var classes = 0
        var edges = 0
        var methods = 0L
        var fields = 0L
        var targetClass: FactsClassRecord? = null
        val pkgClasses = BoundedCounter(maxKeys)
        val pkgEdgesFrom = BoundedCounter(maxKeys)
        val fanOut = BoundedCounter(maxKeys)
        val fanIn = BoundedCounter(maxKeys)

        fun matches(e: FactsEdgeRecord): Boolean {
            if (fromFilter != null && e.from != fromFilter) return false
            if (toFilter != null && e.to != toFilter) return false
            if (target != null && e.from != target && e.to != target) return false
            if (pkgPrefix != null && !packageOf(e.from).startsWith(pkgPrefix) && !packageOf(e.to).startsWith(pkgPrefix)) return false
            return true
        }

        try {
            FactsReader.read(
                path = p,
                onMeta = {
                    projectName = it.projectName
                    tool = it.toolName
                    toolVersion = it.toolVersion
                },
                onClass = {
                    classes++
                    methods += it.methodCount
                    fields += it.fieldCount
                    pkgClasses.increment(it.packageName)
                    if (target != null && it.fqName == target) targetClass = it
                },
                onEdge = {
                    edges++
                    fanOut.increment(it.from)
                    fanIn.increment(it.to)
                    pkgEdgesFrom.increment(packageOf(it.from))
                    if (wantEdges &&
                        matches(it)
                    ) {
                        Console.println("${it.from} -> ${it.to} [${it.kind}${it.detail?.let { d -> ":$d" } ?: ""}]")
                    }
                },
            )
        } catch (t: Throwable) {
            Console.errln("Failed to read facts: ${t.message ?: t::class.java.simpleName}")
            return ExitCode.RUNTIME_ERROR
        }

        Console.println("Project     : ${projectName ?: "?"}")
        Console.println("Tool        : ${tool ?: "?"} ${toolVersion ?: ""}")
        Console.println("Classes     : $classes")
        Console.println("Methods     : $methods")
        Console.println("Fields      : $fields")
        Console.println("Edges       : $edges")
        Console.println()

        target?.let {
            val c = targetClass
            if (c == null) {
                Console.errln("Class not found in facts: $target")
            } else {
                Console.println("--- Class ---")
                Console.println("FQN         : ${c.fqName}")
                Console.println("Package     : ${c.packageName}")
                Console.println("Role        : ${c.role ?: ""}")
                Console.println("Visibility  : ${c.visibility}")
                Console.println("Methods     : ${c.methodCount}")
                Console.println("Fields      : ${c.fieldCount}")
                Console.println("Fan-out     : ${fanOut.get(c.fqName)}")
                Console.println("Fan-in      : ${fanIn.get(c.fqName)}")
                Console.println()
            }
        }

        fun printTop(
            title: String,
            counter: BoundedCounter,
        ) {
            Console.println("--- $title ---")
            counter.top(top).forEachIndexed { index, item -> Console.println("${index + 1}. ${item.first} = ${item.second}") }
            if (counter.droppedIncrements >
                0
            ) {
                Console.errln("$title: dropped increments due to --max-keys cap: ${counter.droppedIncrements}")
            }
            Console.println()
        }
        printTop("Top packages by classes", pkgClasses)
        printTop("Top packages by edges-from", pkgEdgesFrom)
        printTop("Top fan-out", fanOut)
        printTop("Top fan-in", fanIn)
        return ExitCode.OK
    }
}
