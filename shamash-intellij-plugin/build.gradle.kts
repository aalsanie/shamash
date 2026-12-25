// SPDX-License-Identifier: Apache-2.0
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import java.util.Base64

plugins {
    kotlin("jvm")
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.kotlinx.kover")
}

kotlin {
    jvmToolchain(17)
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    implementation(project(":shamash-psi-core"))
    implementation(project(":shamash-artifacts"))

    intellijPlatform {
        intellijIdeaCommunity("2024.2.1")
        bundledPlugin("com.intellij.java")
        bundledPlugin("org.jetbrains.kotlin")
        testFramework(TestFrameworkType.Platform)
    }

    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
    maxHeapSize = "2g"
}

kover {
    currentProject {
        sources {
            excludedSourceSets.add("integrationTest")
        }
        instrumentation {
            disabledForTestTasks.add("integrationTest")
        }
    }
}

// Real IDE journeys use Starter/Driver (JUnit 5), isolated from the legacy JUnit 4 fixtures.
val integrationTestSourceSet =
    sourceSets.create("integrationTest") {
        compileClasspath += sourceSets.main.get().output
        runtimeClasspath += sourceSets.main.get().output
    }

val integrationTestImplementation by configurations.getting {
    extendsFrom(configurations.testImplementation.get())
}

dependencies {
    intellijPlatform {
        testFramework(TestFrameworkType.Starter, configurationName = "integrationTestImplementation")
    }
    integrationTestImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    integrationTestImplementation("org.kodein.di:kodein-di-jvm:7.20.2")
    integrationTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.10.1")
}

val pluginArchive = tasks.named<Zip>("buildPlugin")
// Community is a separate distribution through 2025.2. Later versions use the free core of unified IDEA.
val supportedIdes = listOf("2024.2.1", "2024.3", "2025.1", "2025.2", "2025.3", "2026.1", "2026.2", "2026.3")

fun ideProduct(version: String): IntelliJPlatformType {
    val release = version.split('.').take(2).map { it.toIntOrNull() }
    require(release.size == 2 && release.all { it != null }) { "Use an IntelliJ release version such as 2025.2 or 2025.3" }
    val (year, minor) = release.filterNotNull()
    return if (year < 2025 || (year == 2025 && minor < 3)) IntelliJPlatformType.IntellijIdeaCommunity else IntelliJPlatformType.IntellijIdea
}

val journeyVersion = providers.gradleProperty("shamashIdeJourneyVersion").orElse("2024.2.1").get()
val journeySuite = providers.gradleProperty("shamashIdeJourneySuite").orElse("full").get()
require(journeySuite in setOf("full", "essential", "benchmark")) {
    "shamashIdeJourneySuite must be 'full', 'essential' or 'benchmark'"
}

val integrationTest by intellijPlatformTesting.testIdeUi.registering {
    task {
        dependsOn(pluginArchive)
        systemProperty(
            "path.to.build.plugin",
            pluginArchive
                .get()
                .archiveFile
                .get()
                .asFile.absolutePath,
        )
        testClassesDirs = integrationTestSourceSet.output.classesDirs
        classpath = integrationTestSourceSet.runtimeClasspath
        useJUnitPlatform {
            when (journeySuite) {
                "essential" -> includeTags("essential")
                "benchmark" -> includeTags("benchmark")
                else -> excludeTags("benchmark")
            }
        }
        maxHeapSize = "2g"
        systemProperty(
            "shamash.fixture.root",
            layout.projectDirectory
                .dir("src/integrationTest/fixtures")
                .asFile.absolutePath,
        )
        systemProperty("shamash.ide.version", journeyVersion)
        systemProperty("shamash.ide.community", ideProduct(journeyVersion) == IntelliJPlatformType.IntellijIdeaCommunity)
        maxParallelForks = 1
    }
}

tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "shamash-intellij-plugin",
            "Implementation-Version" to project.version.toString(),
        )
    }
}

// IntelliJ Platform Gradle Plugin 2.10.5 finds the signed archive by path and passes an inline certificate chain to
// the verifier as an extra argument, so verification takes both as files from the tasks that produce them.
val signingCertificateChain by tasks.registering {
    val chain = intellijPlatform.signing.certificateChain
    val file = layout.buildDirectory.file("tmp/signingCertificateChain/chain.crt")
    inputs.property("certificateChain", chain)
    outputs.file(file)
    doLast {
        val content = chain.get()
        val pem = runCatching { String(Base64.getDecoder().decode(content.trim())) }.getOrDefault(content)
        file.get().asFile.writeText(pem)
    }
}

tasks.verifyPluginSignature {
    inputArchiveFile = tasks.signPlugin.flatMap { it.signedArchiveFile }
    certificateChain.convention(null as String?)
    certificateChainFile = layout.file(signingCertificateChain.map { it.outputs.files.singleFile })
}

intellijPlatform {
    pluginConfiguration {
        id = "io.shamash"
        name = "Shamash"
        version = rootProject.version.toString()

        ideaVersion {
            sinceBuild = "242.21829.142"
            untilBuild = "263.*"
        }
    }

    pluginVerification {
        ides {
            supportedIdes.forEach { version -> create(ideProduct(version), version) }
        }
    }

    signing {
        certificateChain = providers.environmentVariable("JETBRAINS_CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("JETBRAINS_PRIVATE_KEY")
        password = providers.environmentVariable("JETBRAINS_PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("JETBRAINS_MARKETPLACE_TOKEN")
        channels = listOf("default")
    }
}
