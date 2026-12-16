# Run architecture checks in your build

Use the Gradle plugin when your developers run `check`, or the Maven plugin when they run `verify`. Both invoke the matching Shamash CLI in a separate JVM and print its findings in the build log. An application can keep its own Java target. Run the build tool on JDK 17 or later. The examples target Shamash 1.0.0 with Gradle 8.14.5 or Maven 3.9+. Before the Central publication, use the [local candidate setup](../CONTRIBUTING.md#test-100-before-publication).

## Gradle

Gradle resolves `io.github.aalsanie.shamash` from the Gradle Plugin Portal by default. If your settings customize plugin repositories, include `gradlePluginPortal()` in `pluginManagement.repositories`. The project also needs Maven Central for the CLI runtime.

Apply the plugin to the JVM module in `build.gradle.kts`. For a Kotlin/JVM project, keep the project's existing Kotlin plugin.

```kotlin
plugins {
    java
    id("io.github.aalsanie.shamash") version "1.0.0"
}
repositories {
    mavenCentral()
}
```

Run `./gradlew shamashInit` to create the starter policy. Review it and commit it. Run `./gradlew check` to compile and check the module, or `./gradlew shamashCheck` to run the architecture check with its compilation prerequisites. Projects that centralize repositories in settings should put Maven Central in their existing `dependencyResolutionManagement.repositories` block.

## Maven

Put the plugin in the consumer's `pom.xml`. Merge `<build><plugins>` with the project's existing plugins. Maven resolves Shamash 1.0.0 from Central.

```xml
<build>
  <plugins>
    <plugin>
      <groupId>io.github.aalsanie</groupId>
      <artifactId>shamash-maven-plugin</artifactId>
      <version>1.0.0</version>
      <executions>
        <execution><goals><goal>check</goal></goals></execution>
      </executions>
    </plugin>
  </plugins>
</build>
```

Run `./mvnw shamash:init`, review and commit the policy, then run `./mvnw verify`. The execution binds the architecture check to `verify`, after compilation and packaging. For a direct goal invocation on a fresh checkout use `./mvnw compile shamash:check`.

## Choose a policy or a team registry

Both plugins default to `shamash/configs/asm.yml` in the module and an `ERROR` failure threshold. The init task honors your config path and preserves an existing file. If the policy is missing, run init for a new policy or point the build to the existing one. Relative bytecode roots and export paths are interpreted from the directory being checked.

| Option | Gradle extension | Maven configuration or user property |
| --- | --- | --- |
| Policy file | `configFile.set(layout.projectDirectory.file("architecture/policy.yml"))` | `<configFile>${project.basedir}/architecture/policy.yml</configFile>` or `-Dshamash.configFile=…` |
| Lowest failing severity | `failOn.set("WARNING")` | `<failOn>WARNING</failOn>` or `-Dshamash.failOn=WARNING` |
| Registry ID | `registry.set("team")` | `<registry>team</registry>` or `-Dshamash.registry=team` |

The accepted thresholds are `INFO`, `WARNING`, `ERROR` and `NONE`. Use `NONE` to report findings while introducing a policy. Configuration errors and incomplete analysis still fail the build. The build tool reports the task or goal failure, and the CLI output explains the underlying result.

For the example registry, build the provider with `mvn -f examples/team-rules/pom.xml install` from the Shamash checkout. In a Gradle consumer, copy its JAR to `tools/` and add it to the plugin's dedicated configuration.

```kotlin
dependencies { add("shamashRules", files("tools/team-rules-1.0.0.jar")) }
shamash { registry.set("team") }
```

In Maven, add the dependency and configuration **inside the Shamash plugin declaration**. Maven resolves the example from the same local Maven cache used by `install`. For a shared provider, publish it to your team's repository and make that repository available for plugin dependencies.

```xml
<dependencies>
  <dependency>
    <groupId>example.shamash</groupId>
    <artifactId>team-rules</artifactId>
    <version>1.0.0</version>
  </dependency>
</dependencies>
<configuration><registry>team</registry></configuration>
```

Enable `team.noEntryPoints` in your policy to use the example rule. The registry guide includes the YAML and the rule implementation. [Custom rule walkthrough](../REGISTRY_GUIDE.md).

## Choose the scope in a multi-module build

Apply the plugin to each module that owns its policy. For Gradle, use commands such as `./gradlew :orders:shamashInit`. For Maven, target the module with `./mvnw -pl orders shamash:init`. Maven skips POM-only modules during verification. Each module's findings and exports belong to that module.

For a boundary that crosses modules, compile all participants, then run one `shamash scan --config architecture/policy.yml` at the repository root with bytecode globs that include every participating module. Select either compiled directories or their packaged copies so each class is counted once. The standalone example already selects the Gradle and Maven production class directories. [Complete policy](./asm/domain-boundary.yml).
