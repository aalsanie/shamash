<p align="center"><img src="../assets/shamash_logo.png" alt="Shamash" width="96"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

当 Java 或 Kotlin 代码违反团队制定的架构规则时，Shamash 会让构建失败。规则写在一个 YAML 文件中，无需编写测试代码。[基线](#已有违规项)会接受已有的违规项，只有新增的违规项才会导致构建失败。

团队通常会制定这样的规则：

- 领域层不依赖存储层或 Web 层的代码。
- 控制器不直接使用仓储类。
- 领域层不使用 Spring 或 JPA 注解。
- 包之间不出现循环依赖。

每条规则只需几行 YAML，并基于 [18 条可配置规则](./rules.md)中的一条。如果都不适用，可以用 Java 或 Kotlin [编写自己的规则](./REGISTRY_GUIDE.zh-CN.md)。同一个文件可用于 Gradle、Maven、GitHub Actions 和 CLI。

## 快速开始

使用 [Gradle 或 Maven 插件](#构建与持续集成)时，无需单独安装 CLI。

在 macOS 或 Linux 上，用 Homebrew 安装 CLI。[Windows 和 ZIP 安装说明](./QUICK_START.zh-CN.md)

```sh
brew install aalsanie/tap/shamash
```

Shamash 读取编译后的类文件。在项目根目录运行 `./gradlew classes` 或 `./mvnw compile`，然后执行检查。

```sh
shamash scan
```

没有策略文件时，Shamash 会报告包之间的循环依赖、过大的类以及依赖过多的包。在此模式下，检查完成后返回 `0`，不会写入文件。

<details>
<summary>输出示例 · 一个循环，两条结果</summary>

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

`OrderPolicy` 引用了 `JdbcOrders`，而 `JdbcOrders` 又引用了 `OrderPolicy`。两个方向的依赖各产生一条结果。移除任意一条依赖即可打破循环。

</details>

## 强制执行

初始策略禁止包之间出现循环依赖。运行 `shamash init` 会将策略写入 `shamash/configs/asm.yml`。如果已有策略，请跳过这一步。

```sh
shamash init
shamash scan
```

启用这条规则后，包之间的循环依赖会导致检查失败，退出码为 `4`。触发失败的最低级别默认为 `ERROR`，可以通过 [`--fail-on`](./cli.md#options) 修改。

## 已有违规项

创建基线前，请先查看检查结果。创建基线会接受**当前所有违规项**。

```sh
shamash baseline create
```

<details>
<summary>输出示例 · 创建基线后重新检查</summary>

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

将 `.shamash/baseline/asm-baseline.json` 和策略文件一起提交。把 `.shamash/out/` 加入 `.gitignore`，避免提交生成的报告。

修复问题后，重新编译并运行 [`shamash baseline prune`](./cli.md#baseline-prune)。该命令会移除已解决的条目，不会接受新的违规项。

## 包之间的依赖限制

要阻止领域层直接依赖存储层，可以为包分配**角色**并禁止 `domain → storage` 方向的依赖。[完整 YAML 策略](./asm/domain-boundary.yml)

<details>
<summary>规则与输出示例 · OrderPolicy 依赖 JdbcOrders</summary>

在初始策略中，将 `roles: {}` 替换为以下角色定义。它们分别匹配 `orders.domain` 和 `orders.storage` 这样的包。

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

在现有的 `rules` 列表末尾添加以下条目。

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

再次运行 `shamash scan`。即使基线已接受前面的循环依赖，新规则仍会报告这条直接依赖。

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

## 构建与持续集成

将策略文件提交到仓库，让 CLI、构建插件和 GitHub Action 使用同一套规则。构建插件需要 JDK 17 或更高版本。[多模块配置](./build-plugins.md#multi-module-projects)

<details>
<summary>Gradle · ./gradlew check</summary>

在模块的 `build.gradle.kts` 文件中，将下面这行代码添加到已有的 `plugins` 块中。保留 Java 或 Kotlin/JVM 插件，并确保依赖仓库中包含 `mavenCentral()`。

```kotlin
id("io.github.aalsanie.shamash") version "1.0.0"
```

如果模块已有策略文件，请跳过第一条命令。

```sh
./gradlew shamashInit
./gradlew check
```

查看结果后，如需接受当前所有违规项，请运行 `./gradlew shamashBaseline`。

</details>

<details>
<summary>Maven · ./mvnw verify</summary>

将插件添加到模块的 `pom.xml` 文件中的 `<build><plugins>` 下。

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

如果模块已有策略文件，请跳过第一条命令。

```sh
./mvnw shamash:init
./mvnw verify
```

查看结果后，如需接受当前所有违规项，请运行 `./mvnw compile shamash:baseline`。

</details>

<details>
<summary>GitHub Actions · 检查已编译的项目</summary>

在编译步骤后添加以下步骤。[该 Action](./cli.md#github-actions) 默认要求提供策略文件，并在任务摘要中显示检查结果。

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

</details>

## 参考资料

| 任务 | 指南 |
| --- | --- |
| 检查分层、耦合度、公共 API 和 JAR 之间的依赖 | [18 条内置规则](./rules.md) |
| 配置角色、例外和基线 | [策略文件](./configuration.md) |
| 用 Java 或 Kotlin 编写规则并在多个项目中共享 | [自定义规则和注册表](./REGISTRY_GUIDE.zh-CN.md) |
| 追踪依赖并导出 HTML、JSON、SARIF 或 XML | [类之间的依赖](./cli.md#facts) · [报告](./configuration.md#export) |
| 查询命令、选项和退出码 | [CLI](./cli.md) |
| 在 JVM 应用中运行检查 | [JVM API](./asm/README.md#use-the-jvm-api) |
| 查看规则在 Java 项目中的实际应用 | [示例项目](./asm/pit-violation/README.md) · [示例报告](./reports_samples/reports/asm/) |

## IntelliJ IDEA

[IntelliJ 插件](https://plugins.jetbrains.com/plugin/29504-shamash)直接分析源代码，无需编译。打开 **Tools → Shamash** 并选择 **Analyze project**。在 **Explore** 中查看包之间的依赖。要追踪循环依赖，请在 **Findings** 中选择一个循环和一条引用，然后点击 **Open source**。[插件指南](./intellij-migration.md)

---

核心库、CLI 和构建插件使用 AGPL-3.0-only 许可证。IntelliJ 插件的源码使用 Apache-2.0 许可证，并捆绑了 AGPL 许可的核心库。[许可证](../LICENSE) · [插件许可证](../shamash-intellij-plugin/LICENSE) · [第三方声明](../THIRD_PARTY_NOTICES.md)。

[更新记录](../CHANGELOG.md) · [参与贡献](../CONTRIBUTING.md) · [安全](../SECURITY.md)
