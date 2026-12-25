<p align="center"><img src="assets/shamash_logo.png" alt="Shamash" width="96"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](./README.md) · [Español](./docs/README.es.md) · [简体中文](./docs/README.zh-CN.md) · [Português (Brasil)](./docs/README.pt-BR.md) · [Русский](./docs/README.ru.md)

# Shamash

Shamash fails the build when Java or Kotlin code breaks an architecture rule your team has set. You write the rules in one YAML file, with no test code. A [baseline](#existing-violations) accepts the violations you already have, so only new ones fail.

Rules a team typically sets:

- The domain does not depend on storage or web code.
- Controllers do not use repositories directly.
- The domain carries no Spring or JPA annotations.
- Packages do not depend on each other in a cycle.

Each is a few lines of YAML built on one of [18 configurable rules](./docs/rules.md). When none fits, [write your own](./REGISTRY_GUIDE.md) in Java or Kotlin. The same file runs in Gradle, Maven, GitHub Actions and the CLI.

## Quick start

The [Gradle and Maven plugins](#build-and-ci) run without a separate CLI installation.

To use the CLI, install it with Homebrew on macOS or Linux. [Windows and ZIP installation](./QUICK_START.md)

```sh
brew install aalsanie/tap/shamash
```

Shamash reads compiled classes. From the project root, compile with `./gradlew classes` or `./mvnw compile`. Then run the check.

```sh
shamash scan
```

Without a policy file, Shamash reports package cycles, large classes and packages with many dependencies. In this mode, a completed scan writes no files and exits with `0`.

<details>
<summary>Example output · One cycle, two findings</summary>

```text
Shamash - discovery scan
Report-only mode. No project files were changed.

Shamash reported 2 findings

ERROR   graph.noCycles
        1 dependency cycle (2 findings)
        orders.domain -> orders.storage -> orders.domain
        orders.domain -> orders.storage  build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
        orders.storage -> orders.domain  build/classes/java/main/orders/storage/JdbcOrders.class :: orders.storage.JdbcOrders
        Trace the return path. Look for a dependency you can remove or invert.

2 classes scanned
2 errors, 0 warnings, 0 info
```

`OrderPolicy` uses `JdbcOrders`, which in turn uses `OrderPolicy`. Each direction counts as one finding. Removing either dependency breaks the cycle.

</details>

## Enforce rules

The starter policy forbids cycles between packages. `shamash init` creates it in `shamash/configs/asm.yml`. Skip this step if you already have a policy.

```sh
shamash init
shamash scan
```

A package cycle now fails the check with exit code `4`. The default failure threshold is `ERROR`. Change it with [`--fail-on`](./docs/cli.md#options).

## Existing violations

Review the findings first. Creating a baseline accepts **all current findings**.

```sh
shamash baseline create
```

<details>
<summary>Example output · Create a baseline and run the check again</summary>

```text
Analyzed 2 classes.

Existing architecture debt:
  2 errors
  0 warnings
  0 info

Baseline created:
  /work/orders/.shamash/baseline/asm-baseline.json

Config baseline mode: VERIFY
Future scans will report findings that do not match this baseline.
Commit the config and baseline together.
```

```sh
shamash scan
```

```text
No new findings from the rules evaluated against the scanned classes.
2 classes scanned
0 errors, 0 warnings, 0 info
2 findings accepted by the baseline
Reports: /work/orders/.shamash/out/asm
Check complete: the configured --fail-on ERROR threshold was not reached.
```

</details>

Commit `.shamash/baseline/asm-baseline.json` with the policy. Add `.shamash/out/` to `.gitignore` to exclude generated reports.

After fixing violations, recompile and run [`shamash baseline prune`](./docs/cli.md#baseline-prune). It removes resolved entries without accepting new ones.

## Package boundaries

To keep storage code out of the domain layer, assign packages to **roles** and forbid `domain → storage`. [Complete YAML policy](./docs/asm/domain-boundary.yml)

<details>
<summary>Example rule and output · OrderPolicy depends on JdbcOrders</summary>

In the starter policy, replace `roles: {}` with the following roles. These match packages such as `orders.domain` and `orders.storage`.

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

Append this entry to the existing `rules` list.

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

Run `shamash scan` again. Even if the baseline accepts the cycle above, the new rule still catches the direct dependency.

```text
Shamash found 1 architecture issue

ERROR   arch.forbiddenRoleDependencies
        Forbidden role dependency observed: 'domain' -> 'storage'. orders.domain.OrderPolicy depends on orders.storage.JdbcOrders.
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
        Check the allowed direction between these roles. Could the caller depend on an interface instead?

2 classes scanned
1 error, 0 warnings, 0 info
2 findings accepted by the baseline
Reports: /work/orders/.shamash/out/asm
Check failed (exit 4): findings reached --fail-on ERROR.
Review the findings, make the intended changes, then rerun: shamash scan
```

</details>

## Build and CI

Commit the policy so the CLI, build plugins and GitHub Action use the same rules. The plugins require JDK 17 or later. [Multi-module setup](./docs/build-plugins.md#multi-module-projects)

<details>
<summary>Gradle · ./gradlew check</summary>

Add this line to the module’s `plugins` block in `build.gradle.kts`. Keep your Java or Kotlin/JVM plugin and include `mavenCentral()` in your dependency repositories.

```kotlin
id("io.github.aalsanie.shamash") version "1.0.0"
```

Skip the first command if the module already has a policy.

```sh
./gradlew shamashInit
./gradlew check
```

To accept all current findings after review, run `./gradlew shamashBaseline`.

</details>

<details>
<summary>Maven · ./mvnw verify</summary>

Add the plugin inside `<build><plugins>` in the module’s `pom.xml`.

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

Skip the first command if the module already has a policy.

```sh
./mvnw shamash:init
./mvnw verify
```

To accept all current findings after review, run `./mvnw compile shamash:baseline`.

</details>

<details>
<summary>GitHub Actions · Check a compiled project</summary>

Add this step after compilation. The [Action](./docs/cli.md#github-actions) requires a policy by default and shows the findings in the job summary.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

</details>

## Reference

| Task | Guide |
| --- | --- |
| Check layers, coupling, public APIs and JAR dependencies | [18 built-in rules](./docs/rules.md) |
| Configure roles, exceptions and baselines | [Policy file](./docs/configuration.md) |
| Write a Java or Kotlin rule and share it across projects | [Custom rules and registries](./REGISTRY_GUIDE.md) |
| Trace dependencies and export HTML, JSON, SARIF or XML | [Class dependencies](./docs/cli.md#facts) · [Reports](./docs/configuration.md#export) |
| Look up commands, options and exit codes | [CLI](./docs/cli.md) |
| Run checks from a JVM application | [JVM API](./docs/asm/README.md#use-the-jvm-api) |
| See the rules applied to a Java project | [Sample project](./docs/asm/pit-violation/README.md) · [Sample reports](./docs/reports_samples/reports/asm/) |

## IntelliJ IDEA

The [IntelliJ plugin](https://plugins.jetbrains.com/plugin/29504-shamash) works on source code without a build. Open **Tools → Shamash** and select **Analyze project**. Use **Explore** to see package dependencies. In **Findings**, select a cycle and a reference, then choose **Open source**. [Plugin guide](./docs/intellij-migration.md)

---

The core, CLI and build plugins use AGPL-3.0-only. The IntelliJ plugin source uses Apache-2.0 and bundles AGPL core libraries. [Licenses](./LICENSE) · [Plugin license](./shamash-intellij-plugin/LICENSE) · [Third-party notices](./THIRD_PARTY_NOTICES.md).

[Changelog](./CHANGELOG.md) · [Contributing](./CONTRIBUTING.md) · [Security](./SECURITY.md)
