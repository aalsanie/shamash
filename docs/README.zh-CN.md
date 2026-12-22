<p align="center"><img src="../assets/shamash_logo.png" alt="Shamash" width="140"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

**Shamash 在 Java 和 Kotlin 项目中检查架构规则。**

定义各层之间允许的依赖关系，避免循环依赖，限制耦合度并控制公共 API 的范围。将规则保存在 YAML 文件中，通过 CLI、Gradle、Maven 或 GitHub Actions 检查编译后的类。

对于现有项目，可以用基线记录已接受的违规项。通过[自定义注册表](../REGISTRY_GUIDE.md)，可以在多个项目中复用用 Java 或 Kotlin 编写的规则。

## 快速开始

已在使用 Gradle 或 Maven？[添加构建插件](./build-plugins.md)即可，无需安装 CLI。

在 macOS 或 Linux 上，使用 Homebrew 安装 CLI。Windows 用户或需要 ZIP 安装包的用户，请参阅[安装 CLI](./QUICK_START.zh-CN.md)。

```sh
brew install aalsanie/tap/shamash
```

先编译项目，再在项目根目录运行扫描。Maven 项目使用 `./mvnw compile` 编译。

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

这两条结果描述的是同一个循环。每条结果都指出了引入依赖的类。移除其中任意一条依赖即可打破循环。

没有策略文件时，`scan` 只报告结果。它不会向项目写入任何内容，并以退出码 `0` 结束。

## 强制执行

```sh
shamash init
shamash scan
```

`init` 会写入策略文件 `shamash/configs/asm.yml`，其中只有一条规则：包之间不能有循环依赖。有了策略之后，只要有问题达到失败阈值，`scan` 就以退出码 `4` 结束。除非传入 `--fail-on`，否则阈值为 `ERROR`。

## 在已有代码中引入

只有在准备接受**所有**当前问题时才创建基线。已接受的超限问题（例如方法过多的类）只有在数值增大时才会再次报告。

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

| 路径 | 是否提交？ |
| --- | --- |
| `shamash/configs/asm.yml` | 是。这是你的策略。 |
| `.shamash/baseline/asm-baseline.json` | 是。它列出已接受的问题。 |
| `.shamash/out/` | 否。它保存最近一次扫描的报告。请将它加入 `.gitignore`。 |

修复后运行 `shamash baseline prune`，从基线中移除已解决的问题。新违规项仍会显示。只有在确实要接受**所有**当前问题时才使用 `shamash baseline create --force`。

## 添加自己的规则

假设领域层不能依赖存储层的代码。在 `shamash/configs/asm.yml` 中，将 `roles: {}` 替换为这两个层：

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

然后将规则加入 `rules` 列表：

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

再次运行 `shamash scan`：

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

基线中的循环依赖仍然是已接受的。新的问题会让检查失败，直到你移除这条依赖，或在基线中接受它。

[全部内置规则](./rules.md) · [策略文件参考](./configuration.md)

## 在每次构建中运行

选择项目使用的构建工具。如果已有策略文件，请跳过 `shamashInit` 或 `shamash:init`。

**Gradle** — 保留 Java 或 Kotlin/JVM 插件，并将 Maven Central 加入依赖仓库。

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

**Maven**：将插件添加到模块的 `<build><plugins>` 中。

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

查看结果后，如需接受当前的所有问题，请运行 `./gradlew shamashBaseline` 或 `./mvnw compile shamash:baseline`。

**GitHub Actions**：在编译项目的步骤之后添加以下步骤。任务摘要会显示发现的问题以及复现它们的命令。

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

[构建插件配置](./build-plugins.md) · [CLI 和 GitHub Action 参考](./cli.md)

## 进一步了解

| 目标 | 阅读 |
| --- | --- |
| 从 18 条内置规则中选择：分层、包、循环依赖、耦合、公开 API、JAR 来源 | [规则](./rules.md) |
| 在策略文件中定义角色、例外和报告 | [策略文件](./configuration.md) |
| 查询命令、选项或退出码 | [CLI](./cli.md) |
| 用 Java 或 Kotlin 编写规则，并在多个仓库之间共享 | [自定义规则](./REGISTRY_GUIDE.zh-CN.md) |
| 通过 `shamash-asm-core` 在自己的 JVM 代码中运行检查 | [JVM API](./asm/README.md#use-the-jvm-api) |
| 查看一个故意违反规则的项目中的问题 | [示例项目](./asm/pit-violation/README.md) · [示例报告](./reports_samples/reports/asm/) |

## IntelliJ IDEA 插件

这个插件可以在编译之前查看源码中的依赖关系。在 **Settings → Plugins** 中安装 Shamash，在已导入的 JVM 项目中打开 **Tools → Shamash**，然后选择 **Analyze project**。**Explore** 显示包之间的依赖。在 **Findings** 中选中一个循环依赖，选择一条引用，再点击 **Open source**。[IntelliJ 插件](https://plugins.jetbrains.com/plugin/29504-shamash) · [使用 V1 插件](./intellij-migration.md)

---

核心库、CLI 和构建插件使用 AGPL-3.0-only 许可证。IntelliJ 插件的源码使用 Apache-2.0 许可证，并捆绑了 AGPL 许可的核心库。[许可证](../LICENSE) · [插件许可证](../shamash-intellij-plugin/LICENSE) · [第三方声明](../THIRD_PARTY_NOTICES.md)。

[更新记录](../CHANGELOG.md) · [参与贡献](../CONTRIBUTING.md) · [安全](../SECURITY.md)
