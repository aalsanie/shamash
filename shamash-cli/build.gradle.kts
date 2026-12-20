/*
 * Shamash is a JVM architecture enforcement tool.
 * Copyright © 2025-2026 | Author: @aalsanie
 * SPDX-License-Identifier: AGPL-3.0-only.
 */
import java.io.ByteArrayOutputStream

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

val licenseFiles =
    copySpec {
        from(rootProject.file("LICENSE"))
        from(rootProject.file("THIRD_PARTY_NOTICES.md"))
        from(rootProject.file("LICENSES")) { into("LICENSES") }
    }

distributions {
    main {
        contents {
            with(licenseFiles)
        }
    }
}

interface ProcessRunner {
    @get:Inject
    val operations: ExecOperations
}

val windowsImageDirectory = layout.buildDirectory.dir("windows/image")

val windowsImage by tasks.registering {
    group = "distribution"
    description = "Builds shamash.exe with a bundled Java runtime. Runs on 64-bit Windows only."
    val libraries = tasks.installDist.map { it.destinationDir.resolve("lib") }
    val mainJar = tasks.jar.flatMap { it.archiveFileName }
    val mainClass = application.mainClass
    val release = java.toolchain.languageVersion.map { it.asInt().toString() }
    val jdkTools =
        javaToolchains.launcherFor(java.toolchain).map {
            it.metadata.installationPath.asFile
                .resolve("bin")
        }
    val appVersion = project.version.toString()
    val runner = objects.newInstance<ProcessRunner>()
    inputs.dir(libraries)
    inputs.property("release", release)
    outputs.dir(windowsImageDirectory)
    doLast {
        check(System.getProperty("os.name").startsWith("Windows") && System.getProperty("os.arch") == "amd64") {
            "The Windows package embeds a native launcher and runtime. Build it on 64-bit Windows."
        }
        val jars =
            libraries
                .get()
                .listFiles { file -> file.extension == "jar" }
                .orEmpty()
                .sorted()
        val modules = ByteArrayOutputStream()
        runner.operations.exec {
            executable = jdkTools.get().resolve("jdeps").path
            args("--multi-release", release.get(), "--ignore-missing-deps", "--print-module-deps")
            args(jars)
            standardOutput = modules
        }
        val image = windowsImageDirectory.get().asFile
        image.deleteRecursively()
        runner.operations.exec {
            executable = jdkTools.get().resolve("jpackage").path
            args("--type", "app-image", "--name", "shamash", "--app-version", appVersion, "--win-console")
            args("--input", libraries.get(), "--main-jar", mainJar.get(), "--main-class", mainClass.get())
            args("--add-modules", modules.toString().trim(), "--dest", image)
        }
    }
}

tasks.register<Zip>("windowsDistZip") {
    group = "distribution"
    description = "Packages the Windows image as a ZIP with shamash.exe at its root."
    dependsOn(windowsImage)
    archiveFileName.set("shamash-cli-${project.version}-windows-x64.zip")
    destinationDirectory.set(layout.buildDirectory.dir("windows"))
    from(windowsImageDirectory.map { it.dir("shamash") })
    with(licenseFiles)
}
