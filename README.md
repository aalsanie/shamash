<p align="center"><img src="assets/shamash_logo.png" alt="Shamash" width="140"></p>

[English](./README.md) · [Español](./docs/README.es.md) · [简体中文](./docs/README.zh-CN.md) · [Português (Brasil)](./docs/README.pt-BR.md) · [Русский](./docs/README.ru.md)

# Shamash

Shamash enforces the architecture rules you define for a Java or Kotlin project. Keep database dependencies out of your domain model, catch package cycles, and check the same policy from the CLI, Gradle, Maven or CI.

## Quick start

Install the CLI with Homebrew on macOS or Linux. For Windows or a ZIP installation, see the [CLI installation guide](./QUICK_START.md).

```sh
brew install aalsanie/tap/shamash
```

Run these commands from your project root. For Maven, replace `./gradlew classes` with `./mvnw compile`. If your project already has a Shamash policy, skip `shamash init`.

```sh
./gradlew classes
shamash init
shamash scan
```

The starter policy makes package cycles fail the check. Commit `shamash/configs/asm.yml` to share it with your team. To explore a compiled project before adopting a policy, run `shamash scan` before `shamash init`.

## Enforce a dependency boundary

Suppose `orders.domain.OrderPolicy` starts using `orders.storage.JdbcOrders`. Both classes compile. You want the domain to stay independent of the database. Save the [example policy](./docs/asm/domain-boundary.yml) as `domain-boundary.yml` in your project root. It assigns the roles `domain` and `storage` by package segment and applies `forbidden: { domain: [storage] }`.

```sh
shamash scan --config domain-boundary.yml
```

For that dependency, Shamash names `orders.domain.OrderPolicy`, reports `Forbidden role dependency observed: 'domain' -> 'storage'.` and exits with code `4`. Recompile and rerun after changing the dependency. The same policy can run in your build.

## Run checks with your team

| Where | How to use Shamash |
| --- | --- |
| Gradle | Apply `io.github.aalsanie.shamash` in your JVM module. Run `./gradlew shamashInit` once, then `./gradlew check`. [Gradle setup](./docs/build-plugins.md#gradle) |
| Maven | Add `io.github.aalsanie:shamash-maven-plugin` to the module. Run `./mvnw shamash:init` once, then `./mvnw verify`. [Maven setup](./docs/build-plugins.md#maven) |
| GitHub Actions | After checkout, Java setup and compilation, run the step below. The job summary explains the result and gives the command to reproduce a failed check. |

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

## Choose what to check

| What you need | What to use |
| --- | --- |
| Keep layers independent | Assign roles by package, class name or annotation. Allow or forbid direct or transitive dependencies. [Role and package rules](./docs/asm/schema/v1/examples/) |
| Understand coupling | Find cycles and classes that many others depend on. Limit fan-in, fan-out or package spread. Use `shamash scan --print-analysis-summary` for a summary of the configured graphs, hotspots and scores. [Coupling rule](./docs/asm/schema/v1/examples/10_metrics_max_fan_out.yml) |
| Protect an API or restrict dependencies | Limit public types, flag forbidden annotations, or restrict JAR dependencies and class origins. [API example](./docs/asm/schema/v1/examples/13_api_max_public_type.yml) · [JAR example](./docs/asm/schema/v1/examples/16_origin_forbidden_jar_dependecies.yml) |
| Introduce a rule in an existing project | Review current findings, then run `shamash baseline create` to accept that set. Commit the baseline and policy together so later checks surface new violations. [Policy with exceptions](./docs/asm/pit-violation/src/main/resources/shamash/configs/asm.yml) |
| Share a rule across repositories | Write a custom rule, package it in a team registry, and select it with `--registry` or your build plugin. [Custom rule walkthrough](./REGISTRY_GUIDE.md) |
| Use the results elsewhere | Export HTML for review, SARIF for code scanning, or JSON and XML for automation. With the starter policy, run `shamash scan --export-facts`, then `shamash facts --path .shamash/out/asm/facts.jsonl.gz`. In JVM code, `shamash-asm-core` runs checks, `shamash-artifacts` provides report types and `shamash-export` writes reports. [Sample reports](./docs/reports_samples/reports/asm/) · [Use the JVM API](./docs/asm/README.md#use-the-jvm-api) |

## Explore dependencies in IntelliJ IDEA

To explore source dependencies before compiling, install Shamash from **Settings → Plugins**. In an imported JVM project, open **Tools → Shamash** and select **Analyze project**. **Explore** shows package dependencies. To trace a cycle in **Findings**, select a reference and choose **Open source**. [IntelliJ plugin](https://plugins.jetbrains.com/plugin/29504-shamash).

---

The core, CLI and build plugins use AGPL-3.0-only. The IntelliJ plugin source uses Apache-2.0 and bundles AGPL core libraries. [Licenses](./LICENSE) · [Plugin license](./shamash-intellij-plugin/LICENSE) · [Third-party notices](./THIRD_PARTY_NOTICES.md).

[Changelog](./CHANGELOG.md) · [Contributing](./CONTRIBUTING.md) · [Security](./SECURITY.md)
