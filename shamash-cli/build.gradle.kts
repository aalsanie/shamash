/*
 * Shamash is a JVM architecture enforcement tool.
 * Copyright © 2025-2026 | Author: @aalsanie
 * SPDX-License-Identifier: AGPL-3.0-only.
 */
plugins {
    application
    id("org.jetbrains.dokka")
    id("com.vanniktech.maven.publish")
}

description = "Shamash command-line runtime for JVM architecture checks and build integrations."

val cliCoverageAgent by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    implementation(project(":shamash-asm-core"))
    implementation(project(":shamash-export"))
    implementation(project(":shamash-artifacts"))
    implementation("org.jetbrains.kotlinx:kotlinx-cli:0.3.6")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.17")
    add(cliCoverageAgent.name, "org.jetbrains.kotlinx:kover-jvm-agent:0.9.9")
}

application {
    mainClass.set("io.shamash.cli.MainKt")
    applicationName = "shamash"
}

val cliProcessCoverage = layout.buildDirectory.file("kover/cli-process.ic")
val cliCoverageSettings = layout.buildDirectory.file("kover/cli-process.args")

tasks.test {
    maxParallelForks = 1
    inputs.files(cliCoverageAgent)
    outputs.file(cliProcessCoverage)
    doFirst {
        val report = cliProcessCoverage.get().asFile
        val settings = cliCoverageSettings.get().asFile
        report.parentFile.mkdirs()
        if (report.exists()) {
            check(report.delete()) { "Cannot remove stale CLI coverage report: $report" }
        }
        settings.writeText(
            "report.file=${report.invariantSeparatorsPath}\n" +
                "report.append=true\n" +
                "include=io.shamash.*\n",
            Charsets.UTF_8,
        )
        systemProperty("shamash.cli.coverage.agent", cliCoverageAgent.singleFile.absolutePath)
        systemProperty("shamash.cli.coverage.settings", settings.absolutePath)
        systemProperty("shamash.cli.coverage.report", report.absolutePath)
    }
}

tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "shamash-cli",
            "Implementation-Version" to project.version.toString(),
        )
    }
}

distributions {
    main {
        contents {
            from(rootProject.file("LICENSE"))
            from(rootProject.file("THIRD_PARTY_NOTICES.md"))
            from(rootProject.file("LICENSES")) { into("LICENSES") }
        }
    }
}
