[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

使用 Shamash 可以为 Java 或 Kotlin 项目定义并执行架构规则，例如禁止领域模型依赖数据库代码，或检测包之间的循环依赖。同一份策略可以在 CLI、Gradle、Maven 或 CI 中运行。

## 快速开始

在 macOS 或 Linux 上，可以通过 Homebrew 安装 CLI。Windows 用户或需要 ZIP 安装包的用户，请参阅[安装指南](./QUICK_START.zh-CN.md)。

```sh
brew install aalsanie/tap/shamash
```

在项目根目录运行以下命令。Maven 项目将 `./gradlew classes` 换成 `./mvnw compile`。如果项目已有 Shamash 策略，请跳过 `shamash init`。

```sh
./gradlew classes
shamash init
shamash scan
```

初始策略会在发现包之间的循环依赖时让检查失败。将 `shamash/configs/asm.yml` 提交到仓库，团队即可共用这份策略。如果想先了解已编译项目的依赖关系，可以在 `shamash init` 之前运行 `shamash scan`。

## 检查分层依赖

假设 `orders.domain.OrderPolicy` 引用了 `orders.storage.JdbcOrders`。将[示例策略](./asm/domain-boundary.yml)另存为项目根目录下的 `domain-boundary.yml`。策略按包名分配 `domain` 和 `storage` 两种角色，并禁止领域层依赖存储层。

```sh
shamash scan --config domain-boundary.yml
```

Shamash 会指出这条依赖来自 `orders.domain.OrderPolicy`，并返回退出码 `4`。调整依赖并重新编译，再运行检查即可验证修改。

## 在构建中执行规则

- Gradle：应用 `io.github.aalsanie.shamash`，首次运行 `./gradlew shamashInit`，之后运行 `./gradlew check`。[Gradle 配置](./build-plugins.md#gradle)
- Maven：添加 `io.github.aalsanie:shamash-maven-plugin`，首次运行 `./mvnw shamash:init`，之后运行 `./mvnw verify`。[Maven 配置](./build-plugins.md#maven)

在 GitHub Actions 中，配置 Java 并编译项目后，添加以下步骤。检查失败时，任务摘要会给出可在本地复现的命令。

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

## 可用的规则和结果

- 按包名、类名或注解分配角色。限制直接或传递依赖、类间耦合、公开 API 和 JAR 的使用。[内置规则示例](./asm/schema/v1/examples/)
- 为已有项目引入规则时，先审查现有问题，再用 `shamash baseline create` 将团队接受的问题记录为基线。将基线和策略一起提交，以后即可发现新增的违规。
- 将自定义规则打包成团队共用的注册表，并通过 `--registry` 选择它。[编写自定义规则](./REGISTRY_GUIDE.zh-CN.md)
- 可以导出 HTML、SARIF、JSON 或 XML。使用初始策略时，先运行 `shamash scan --export-facts`，再用 `shamash facts --path .shamash/out/asm/facts.jsonl.gz` 查看导出的数据。Java 或 Kotlin 程序可以通过 `shamash-asm-core` 执行规则并读取结果。[报告示例](./reports_samples/reports/asm/) · [在 Java 中使用 API](./asm/README.md#use-the-jvm-api)

## 在 IntelliJ IDEA 中查看依赖关系

如果想在编译前查看源码中的依赖关系，可以在 **Settings → Plugins** 中安装 Shamash。打开已导入的 JVM 项目，在 **Tools → Shamash** 中点击 **Analyze project**。**Explore** 显示包之间的依赖。要查看 **Findings** 中某个循环依赖的来源，请选中一条引用，再点击 **Open source**。[IntelliJ 插件](https://plugins.jetbrains.com/plugin/29504-shamash)。

---

[AGPL-3.0-only](../LICENSE) · [IntelliJ 插件源码（Apache-2.0）](../shamash-intellij-plugin/LICENSE) · [第三方声明](../THIRD_PARTY_NOTICES.md) · [更新记录](../CHANGELOG.md)
