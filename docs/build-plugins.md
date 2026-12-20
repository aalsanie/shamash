# Check architecture in Gradle or Maven

Add Shamash to a JVM module to check its architecture whenever developers or CI run the build. Use JDK 17 or later to run Gradle or Maven. The application can target a different Java version. If your project has no wrapper, use `gradle` or `mvn` in the commands below.

## Gradle

Add Shamash to the module’s existing `plugins` block in `build.gradle.kts`. Keep the Java or Kotlin/JVM plugin you already use. Make Maven Central available in your dependency repositories.

```kotlin
plugins {
    java
    id("io.github.aalsanie.shamash") version "1.0.0"
}
repositories { mavenCentral() }
```

```sh
./gradlew shamashInit
./gradlew check
```

Run `shamashInit` once and commit `shamash/configs/asm.yml`. To compile and run just the architecture check, use `./gradlew shamashCheck`. If you manage repositories in `settings.gradle.kts`, put `mavenCentral()` there.

The plugin is published to the Gradle Plugin Portal and to Maven Central. If your build resolves plugins from its own list of repositories, or Gradle cannot find the plugin, name both in `settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}
```

## Maven

Add this plugin to `<build><plugins>` in the module’s `pom.xml`.

```xml
<plugin>
  <groupId>io.github.aalsanie</groupId>
  <artifactId>shamash-maven-plugin</artifactId>
  <version>1.0.0</version>
  <executions>
    <execution><goals><goal>check</goal></goals></execution>
  </executions>
</plugin>
```

```sh
./mvnw shamash:init
./mvnw verify
```

Run `shamash:init` once and commit `shamash/configs/asm.yml`. To compile and run just the architecture check, use `./mvnw compile shamash:check`.

## Accept existing violations

On a codebase that already has violations, record them once. The check then fails only on new ones.

```sh
./gradlew shamashBaseline          # Gradle
./mvnw compile shamash:baseline    # Maven
```

Commit `shamash/configs/asm.yml` and `.shamash/baseline/asm-baseline.json` together, and add `.shamash/out/` to `.gitignore`. Neither command is part of `check` or `verify`, and neither replaces an existing baseline unless you ask for it:

```sh
./gradlew shamashBaseline --replace                               # Gradle
./mvnw compile shamash:baseline -Dshamash.replaceBaseline=true    # Maven
```

Replacing accepts everything the check reports at that moment, including violations added since the last baseline. Run the check first and read what you are about to accept.

[Built-in rules](./rules.md) · [Policy file reference](./configuration.md)

## Choose a policy or a team registry

Both plugins read `shamash/configs/asm.yml` in the module and fail the build on `ERROR` findings by default. Set `WARNING` or `INFO` to include lower severities. Use `NONE` while reviewing a new rule to report findings without failing on their severity. An invalid policy or incomplete check still fails.

| Setting | Gradle, inside `shamash { … }` | Maven, inside the plugin’s `<configuration>` |
| --- | --- | --- |
| Policy path | `configFile.set(layout.projectDirectory.file("architecture/policy.yml"))` | `<configFile>${project.basedir}/architecture/policy.yml</configFile>` |
| Failure threshold | `failOn.set("WARNING")` | `<failOn>WARNING</failOn>` |
| Team registry | `registry.set("team")` | `<registry>team</registry>` |

For a single Maven run, pass `-Dshamash.configFile=architecture/policy.yml`, `-Dshamash.failOn=WARNING` or `-Dshamash.registry=team`.

For a shared rule, add the provider JAR to the plugin and select its registry ID. In Gradle, for example, copy the JAR into the module’s `tools` directory.

```kotlin
dependencies { add("shamashRules", files("tools/team-rules-1.0.0.jar")) }
shamash { registry.set("team") }
```

In Maven, put the dependency **inside the Shamash plugin declaration**. For the runnable example, install the provider with `mvn -f examples/team-rules/pom.xml install` from the Shamash checkout. [Implement and enable the example rule](../REGISTRY_GUIDE.md).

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

## Multi-module projects

For a policy per module, apply the plugin to each JVM module. Initialize one with `./gradlew :orders:shamashInit` or `./mvnw -pl orders shamash:init`. Maven skips POM-only modules.

For a rule that crosses modules, compile all participating modules and run `shamash scan --config architecture/policy.yml` from the repository root. The [domain boundary policy](./asm/domain-boundary.yml) selects Gradle and Maven production class directories so each class is checked once.
