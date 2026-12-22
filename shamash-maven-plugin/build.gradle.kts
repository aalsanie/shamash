plugins {
    `java-library`
    id("com.vanniktech.maven.publish")
}

description = "Run Shamash architecture policy checks in Maven builds."

dependencies {
    compileOnly("org.apache.maven:maven-plugin-api:3.9.9")
    testImplementation("org.apache.maven:maven-plugin-api:3.9.9")
    runtimeOnly(project(":shamash-cli"))
}

val cliVersion = project.version.toString()
val cliRuntime = configurations.runtimeClasspath
tasks.test {
    useJUnit()
    inputs.files(cliRuntime)
    doFirst { systemProperty("shamash.test.runtime", cliRuntime.get().asPath) }
}

tasks.processResources {
    inputs.property("cliVersion", cliVersion)
    filesMatching("META-INF/maven/plugin.xml") { filter { it.replace("@VERSION@", cliVersion) } }
}

publishing.publications.withType<MavenPublication>().configureEach { pom.packaging = "maven-plugin" }
