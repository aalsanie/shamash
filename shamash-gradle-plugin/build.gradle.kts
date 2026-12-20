import org.gradle.plugin.compatibility.compatibility

plugins {
    `java-gradle-plugin`
    id("com.gradle.plugin-publish") version "2.2.1"
    id("com.vanniktech.maven.publish")
}

description = "Run Shamash architecture policy checks in Gradle builds."

gradlePlugin {
    website.set("https://github.com/aalsanie/shamash")
    vcsUrl.set("https://github.com/aalsanie/shamash")
    plugins {
        create("shamash") {
            id = "io.github.aalsanie.shamash"
            implementationClass = "io.shamash.gradle.ShamashPlugin"
            displayName = "Shamash architecture checks"
            description = project.description
            tags.set(listOf("architecture", "verification", "java", "kotlin"))
            compatibility { features { configurationCache.set(true) } }
        }
    }
}

val cliVersion = project.version.toString()
tasks.test {
    useJUnit()
    jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
    systemProperty("shamash.expectedVersion", cliVersion)
}

tasks.processResources {
    inputs.property("cliVersion", cliVersion)
    filesMatching("io/shamash/gradle/version.txt") { expand("version" to cliVersion) }
}
