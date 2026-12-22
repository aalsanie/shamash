<p align="center"><img src="assets/shamash_logo.png" alt="Shamash" width="140"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](./README.md) · [Español](./docs/README.es.md) · [简体中文](./docs/README.zh-CN.md) · [Português (Brasil)](./docs/README.pt-BR.md) · [Русский](./docs/README.ru.md)

# Shamash

**Shamash enforces architecture rules in Java and Kotlin projects.**

Define which layers can depend on each other, prevent dependency cycles, limit coupling and control your public API. Keep the rules in YAML and check compiled classes from the CLI, Gradle, Maven or GitHub Actions.

On an existing project, record the violations you accept in a baseline. Share your own Java or Kotlin rules across projects with a [custom registry](./REGISTRY_GUIDE.md).

## Quick start

Already using Gradle or Maven? [Add the build plugin](./docs/build-plugins.md) and skip the CLI installation.

Install the CLI with Homebrew on macOS or Linux. For Windows or a ZIP, see [Install the CLI](./QUICK_START.md).

```sh
brew install aalsanie/tap/shamash
```

Compile your project, then scan it from the project root. With Maven, compile with `./mvnw compile`.

```sh
./gradlew classes
shamash scan
```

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

4 classes scanned
2 errors, 0 warnings, 0 info
```

The two findings describe one cycle. Each points to a class that creates a dependency. Removing either dependency breaks this cycle.

Without a policy file, `scan` only reports. It writes nothing to your project and exits with code `0`.

## Enforce it

```sh
shamash init
shamash scan
```

`init` writes the policy `shamash/configs/asm.yml` with one rule: no cycles between packages. With a policy, `scan` exits with code `4` when a finding reaches the failure threshold. The threshold is `ERROR` unless you pass `--fail-on`.

## Adopt it on existing code

Create a baseline only when you’re ready to accept **all** current findings. A finding accepted over a limit, such as a class with too many methods, is reported again only when its number grows.

```sh
shamash baseline create
```

```text
Analyzed 4 classes.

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

| Path | Commit it? |
| --- | --- |
| `shamash/configs/asm.yml` | Yes. It is your policy. |
| `.shamash/baseline/asm-baseline.json` | Yes. It lists the accepted findings. |
| `.shamash/out/` | No. It holds the reports of the last scan. Add it to `.gitignore`. |

After a cleanup, run `shamash baseline prune` to remove resolved entries. New violations stay visible. Use `shamash baseline create --force` only when you intend to accept **all** current findings.

## Add a rule of your own

Suppose the domain must not depend on storage code. In `shamash/configs/asm.yml`, replace `roles: {}` with the two layers:

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

Then add the rule to the `rules` list:

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

Run `shamash scan` again:

```text
Shamash found 1 architecture issue

ERROR   arch.forbiddenRoleDependencies
        Forbidden role dependency observed: 'domain' -> 'storage'. orders.domain.OrderPolicy depends on orders.storage.JdbcOrders.
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
        Check the allowed direction between these roles. Could the caller depend on an interface instead?

4 classes scanned
1 error, 0 warnings, 0 info
2 findings accepted by the baseline
```

The cycle in the baseline stays accepted. The new finding fails the check until you remove the dependency or accept it in the baseline.

[All built-in rules](./docs/rules.md) · [Policy file reference](./docs/configuration.md)

## Run it on every build

Choose one build tool. Skip `shamashInit` or `shamash:init` if your project already has a policy.

**Gradle** — Keep your Java or Kotlin/JVM plugin and make Maven Central available for dependencies.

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

**Maven.** Add the plugin to the module's `<build><plugins>`.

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

After reviewing the results, you can accept all current findings with `./gradlew shamashBaseline` or `./mvnw compile shamash:baseline`.

**GitHub Actions.** Add this step after the step that compiles your project. The job summary shows the findings and the command to reproduce them.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

[Build plugin setup](./docs/build-plugins.md) · [CLI and GitHub Action reference](./docs/cli.md)

## Go further

| To | Read |
| --- | --- |
| Pick from the 18 built-in rules: layers, packages, cycles, coupling, public API, JAR origins | [Rules](./docs/rules.md) |
| Define roles, exceptions and reports in the policy file | [Policy file](./docs/configuration.md) |
| Look up a command, an option or an exit code | [CLI](./docs/cli.md) |
| Write a rule in Java or Kotlin and share it across repositories | [Custom rules](./REGISTRY_GUIDE.md) |
| Run checks from your own JVM code with `shamash-asm-core` | [JVM API](./docs/asm/README.md#use-the-jvm-api) |
| See findings on a project that breaks the rules on purpose | [Sample project](./docs/asm/pit-violation/README.md) · [Sample reports](./docs/reports_samples/reports/asm/) |

## IntelliJ IDEA plugin

The plugin explores dependencies in your source code before you compile. Install Shamash from **Settings → Plugins**, open **Tools → Shamash** in an imported JVM project and select **Analyze project**. **Explore** shows package dependencies. In **Findings**, select a cycle, choose a reference and click **Open source**. [IntelliJ plugin](https://plugins.jetbrains.com/plugin/29504-shamash) · [Using the V1 plugin](./docs/intellij-migration.md)

---

The core, CLI and build plugins use AGPL-3.0-only. The IntelliJ plugin source uses Apache-2.0 and bundles AGPL core libraries. [Licenses](./LICENSE) · [Plugin license](./shamash-intellij-plugin/LICENSE) · [Third-party notices](./THIRD_PARTY_NOTICES.md).

[Changelog](./CHANGELOG.md) · [Contributing](./CONTRIBUTING.md) · [Security](./SECURITY.md)
