<p align="center"><img src="assets/shamash_logo.png" alt="Shamash" width="140"></p>

[English](./README.md) · [Español](./docs/README.es.md) · [简体中文](./docs/README.zh-CN.md) · [Português (Brasil)](./docs/README.pt-BR.md) · [Русский](./docs/README.ru.md)

# Shamash

**Define how your JVM code is allowed to fit together and catch architecture drift before it reaches main.** Give classes roles such as `domain` or `storage`, describe which relationships are allowed, and check those decisions in every build. In IntelliJ, developers can explore dependencies and follow a cycle back to the Java or Kotlin source that creates it.

[![Release](https://img.shields.io/github/v/release/aalsanie/shamash?label=release)](https://github.com/aalsanie/shamash/releases) [![CI](https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg)](https://github.com/aalsanie/shamash/actions/workflows/ci.yml)

## Quick start

Install Shamash 1.0.0 with Homebrew on macOS or Linux. Homebrew supplies Java 17. Windows users can install the same CLI from the release ZIP or with PowerShell. [CLI installation](./QUICK_START.md).

```sh
brew install aalsanie/tap/shamash
```

These instructions target the upcoming 1.0.0 release. The Homebrew command becomes available when its tap update is merged.

From your JVM project, compile the code and check its architecture. For Maven use `./mvnw compile` in place of `./gradlew classes`.

```sh
./gradlew classes
shamash init
shamash validate
shamash scan
```

`init` creates `shamash/configs/asm.yml` with a package-cycle rule. `validate` checks the policy. `scan` evaluates the compiled code and prints findings. A finding at the configured threshold fails the check. If you just want to explore a project that has no policy yet, build it and run `shamash scan` on its own.

## Enforce a dependency boundary

Suppose `OrderPolicy` in `orders.domain` starts using `JdbcOrders` in `orders.storage`. The application still compiles. Your team wants storage implementations to depend on the domain and wants to catch dependencies going the other way.

In the starter policy, replace `roles` with the two roles below and add the rule to `rules`. A role gives classes a shared architectural responsibility. Here, the package segment determines the role. The rule checks the direction of the dependency.

```yaml
roles:
  domain:
    priority: 20
    match: { packageContainsSegment: domain }
  storage:
    priority: 10
    match: { packageContainsSegment: storage }

rules:
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params:
      direction: direct
      forbidden: { domain: [storage] }
```

Run `shamash validate` and `shamash scan`. For that dependency, the `arch.forbiddenRoleDependencies` finding reads `Forbidden role dependency observed: 'domain' -> 'storage'.` Open the classes named in the finding. If the domain needs a storage operation, one option is to declare an interface in the domain and implement it in storage. Recompile and rerun the check to verify the change. Use the complete example as a standalone policy with `shamash scan --config path/to/domain-boundary.yml`. [Complete Gradle/Maven example](./docs/asm/domain-boundary.yml) · [All built-in rule examples](./docs/asm/schema/v1/examples/).

## What else can a team check?

| When you need to… | Use |
| --- | --- |
| Keep architectural layers independent | Identify roles by package, class-name suffix or annotation. Allow or forbid direct or transitive role dependencies and restrict which packages a role can use. [Role rules](./docs/asm/schema/v1/examples/01_arch_forbidden_role_dependencies.yml) |
| Understand a tangled codebase | Inspect class, package or module dependency graphs, cycles, fan-in, fan-out and hotspots. Optional scoring provides additional evidence for a review. [Cycle budget](./docs/asm/schema/v1/examples/18_graph_max_cycles.yml) · [Coupling limit](./docs/asm/schema/v1/examples/10_metrics_max_fan_out.yml) |
| Protect APIs and dependency origins | Limit public types, flag forbidden annotations or internal names, and restrict JAR dependencies or allowed origins. [Public API rule](./docs/asm/schema/v1/examples/13_api_max_public_type.yml) · [JAR origin rule](./docs/asm/schema/v1/examples/16_origin_forbidden_jar_dependecies.yml) |
| Adopt rules in an existing codebase | Review current findings, then use `shamash baseline create` to accept the reviewed set. Commit the baseline with its config. Scoped exceptions describe deliberate allowances. [Example project policies](./docs/asm/pit-violation/src/main/resources/shamash/configs/asm.yml) |
| Review and share evidence | Export HTML for reviewers, SARIF for code scanning, and JSON or XML for automation. Optional exports include class and dependency facts, assigned roles, the rule plan, graphs and hotspots. Inspect them with `shamash facts` and `shamash analysis`. [Sample reports](./docs/reports_samples/reports/asm/) |
| Enforce a convention unique to your organization | Implement a `Rule` and its parameter checks, package them in a registry provider and share that JAR across repositories. Select it with `--registry`. [Custom rules and registries](./REGISTRY_GUIDE.md) |

## Use Shamash where you work

**IntelliJ IDEA.** Open **Tools → Shamash**, then select **Analyze project**. **Findings** explains package cycles and opens the references in the editor. **Explore** shows which packages depend on each other. This source workflow works in an imported JVM project before compiling or writing YAML. Choose **Details** when coverage is incomplete. [IntelliJ plugin](https://plugins.jetbrains.com/plugin/29504-shamash) · [IDE migration guide](./docs/intellij-migration.md).

**Gradle and Maven.** Keep the policy beside the code. V1 releases the Gradle plugin to the Gradle Plugin Portal and the Maven plugin to Maven Central. Both resolve the matching CLI runtime from Central, so a contributor or CI runner needs only the project's build command. [Build plugin setup, team rules and multi-module builds](./docs/build-plugins.md).

<details>
<summary>Gradle · check architecture with <code>./gradlew check</code></summary>

Apply the Plugin Portal ID in the JVM module’s `build.gradle.kts` and include Maven Central for the architecture-check runtime.

```kotlin
plugins {
    java
    id("io.github.aalsanie.shamash") version "1.0.0"
}
repositories { mavenCentral() }
```

Run `./gradlew shamashInit` once, review the policy, then run `./gradlew check`. For the architecture check alone, use `./gradlew shamashCheck`.

</details>

<details>
<summary>Maven · check architecture with <code>./mvnw verify</code></summary>

Add this to `<build><plugins>` in a JVM module’s `pom.xml`.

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

Run `./mvnw shamash:init` once, review the policy, then run `./mvnw verify`.

</details>

**GitHub Actions.** After checkout and Java setup, compile the code and apply your policy. An explicit config path makes a missing policy visible in CI. The job summary explains the outcome and how to reproduce a failure locally.

```yaml
- run: ./gradlew classes
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
    fail-on: ERROR
```

**JVM libraries.** Embed `io.github.aalsanie:shamash-asm-core` to run policies and query facts in Java or Kotlin. `shamash-artifacts` supplies shared report types and `shamash-export` writes report formats. Check `ScanResult.isSuccess` before using findings for an enforcement decision. [Java consumer](./verification/consumers/maven-java/src/main/java/shamash/verification/JavaSmoke.java) · [Kotlin consumer with a custom rule](./verification/consumers/kotlin-gradle/src/main/kotlin/shamash/verification/KotlinSmoke.kt).

The V1 core, CLI and build plugins use AGPL-3.0-only. The IntelliJ module uses Apache-2.0 and bundles AGPL core libraries. Use the license shipped with a particular release. [Licenses](./LICENSE) · [Plugin license](./shamash-intellij-plugin/LICENSE) · [Third-party notices](./THIRD_PARTY_NOTICES.md).

[Changelog](./CHANGELOG.md) · [Contributing](./CONTRIBUTING.md) · [Security](./SECURITY.md)
