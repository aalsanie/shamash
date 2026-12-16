/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.cli

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal object CliTestProcess {
    data class Result(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
    )

    @Synchronized
    fun run(vararg args: String): Result = runProcess(null, "io.shamash.cli.MainKt", null, *args)

    @Synchronized
    fun runWithAdditionalClasspath(
        root: Path,
        vararg args: String,
    ): Result = runProcess(root, "io.shamash.cli.MainKt", null, *args)

    @Synchronized
    fun runWithoutRegistryProviders(vararg args: String): Result = runProcess(null, "io.shamash.cli.RegistryFreeCli", null, *args)

    @Synchronized
    fun runInDirectory(
        directory: Path,
        vararg args: String,
    ): Result = runProcess(null, "io.shamash.cli.MainKt", directory, *args)

    @Synchronized
    fun runWithEnvironment(
        environment: Map<String, String>,
        vararg args: String,
    ): Result = runProcess(null, "io.shamash.cli.MainKt", null, *args, environment = environment)

    private fun runProcess(
        additionalClasspath: Path?,
        entryPoint: String,
        directory: Path?,
        vararg args: String,
        environment: Map<String, String> = emptyMap(),
    ): Result {
        val executable = if (System.getProperty("os.name").lowercase().contains("win")) "java.exe" else "java"
        val java = Path.of(System.getProperty("java.home"), "bin", executable)
        val command = arrayListOf(java.toString(), "-Dfile.encoding=UTF-8")
        val agent = System.getProperty("shamash.cli.coverage.agent")
        val settings = System.getProperty("shamash.cli.coverage.settings")
        val report = System.getProperty("shamash.cli.coverage.report")
        check(listOf(agent, settings, report).all { it == null } || listOf(agent, settings, report).all { it != null }) {
            "Incomplete CLI coverage configuration"
        }
        if (agent != null) {
            command.add("-javaagent:$agent=file:$settings")
        }
        val classpath = System.getProperty("java.class.path") + (additionalClasspath?.let { File.pathSeparator + it } ?: "")
        command.addAll(listOf("-cp", classpath, entryPoint))
        command.addAll(args)

        val temp = Files.createTempDirectory("shamash-cli-process-")
        try {
            val stdout = temp.resolve("stdout.txt")
            val stderr = temp.resolve("stderr.txt")
            val process =
                ProcessBuilder(command)
                    .apply {
                        // Child tests must not append hundreds of artificial scans to the CI job summary.
                        environment().keys.removeAll(setOf("GITHUB_ACTIONS", "GITHUB_STEP_SUMMARY", "GITHUB_OUTPUT"))
                        environment().putAll(environment)
                    }.directory(directory?.toFile())
                    .redirectOutput(stdout.toFile())
                    .redirectError(stderr.toFile())
                    .start()
            try {
                check(process.waitFor(60, TimeUnit.SECONDS)) { "CLI timed out: ${args.joinToString(" ")}" }
                if (report != null) {
                    val coverageFile = Path.of(report)
                    check(Files.isRegularFile(coverageFile) && Files.size(coverageFile) > 0) {
                        "CLI process did not produce coverage: ${Files.readString(stderr, StandardCharsets.UTF_8)}"
                    }
                }
                return Result(
                    process.exitValue(),
                    Files.readString(stdout, StandardCharsets.UTF_8),
                    Files.readString(stderr, StandardCharsets.UTF_8),
                )
            } finally {
                if (process.isAlive) {
                    process.destroyForcibly()
                    check(process.waitFor(10, TimeUnit.SECONDS)) { "CLI process did not terminate" }
                }
            }
        } finally {
            temp.toFile().deleteRecursively()
        }
    }
}
