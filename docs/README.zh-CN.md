[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

为 JVM 项目定义清晰的架构边界。给类分配职责角色，描述哪些角色可以相互依赖，并在每次构建时检查约定。在 IntelliJ 中可以探索包之间的关系，沿着依赖环定位到相应的 Java 或 Kotlin 代码。

## 快速开始

在 macOS 或 Linux 上，可以使用 Homebrew 安装 Shamash 1.0.0 和 Java 17。在 Windows 上可使用 PowerShell 安装器或下载 ZIP。 [安装说明](./QUICK_START.zh-CN.md).

```sh
brew install aalsanie/tap/shamash
```

在 JVM 项目的根目录编译并检查代码。Maven 项目请将 `./gradlew classes` 换成 `./mvnw compile`。

```sh
./gradlew classes
shamash init
shamash validate
shamash scan
```

`init` 创建 `shamash/configs/asm.yml`，其中包含包依赖环规则。`validate` 校验配置，`scan` 对编译后的类执行规则。如果只是想了解尚未配置策略的项目，编译后直接运行 `shamash scan`。

## 用一条规则保护领域层

假设 `orders.domain` 中的 `OrderPolicy` 使用了 `orders.storage` 中的 `JdbcOrders`。代码可以编译，但领域逻辑已经依赖具体的存储实现。示例策略根据包名中的片段分配 `domain` 和 `storage` 两个角色，并禁止这个方向的依赖。

```yaml
params:
  direction: direct
  forbidden: { domain: [storage] }
```

运行 `shamash scan --config 路径/domain-boundary.yml`。移除依赖并重新编译，再次运行即可验证修复。 [完整策略](./asm/domain-boundary.yml).

## 可以检查什么

- **角色与边界.** 按包名、类名后缀或注解分配角色，允许或禁止角色之间的直接或传递依赖。 [内置规则示例](./asm/schema/v1/examples/).
- **耦合与 API.** 查看依赖环、扇入、扇出以及依赖集中的位置。限制公开类型、JAR 依赖及允许的来源。
- **渐进式采用.** 先审查已有问题，再用 `shamash baseline create` 接受已知问题。将基线和策略一起提交，针对特定情况设置例外。
- **自定义规则.** 将规则实现和参数校验加入团队注册表，打包为 JAR 并通过 `--registry` 选择。 [注册表示例](./REGISTRY_GUIDE.zh-CN.md).
- **报告与库.** 导出 HTML、SARIF、JSON 或 XML。Java 和 Kotlin 程序可以调用 `shamash-asm-core` 查询事实数据并运行规则。 [报告示例](./reports_samples/reports/asm/) · [Java 调用示例](../verification/consumers/maven-java/src/main/java/shamash/verification/JavaSmoke.java).

## 在现有工作流中使用

**IntelliJ IDEA.** 打开 **Tools → Shamash** 并选择 **Analyze project**。**Findings** 解释依赖环并定位引用代码，**Explore** 展示包之间的关系。此流程可在编译或编写 YAML 之前使用。 [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/29504-shamash).

**Gradle / Maven.** Shamash 1.0.0 的 Gradle 插件发布到 Gradle Plugin Portal，Maven 插件发布到 Maven Central。两者在 `./gradlew check` 或 `./mvnw verify` 中执行同一份策略。 [配置 Gradle 或 Maven](./build-plugins.md).

**GitHub Actions.** 配置 Java 并编译后，在 CI 中明确指定策略文件路径。

```yaml
- run: ./gradlew classes
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
    fail-on: ERROR
```

[AGPL-3.0-only](../LICENSE) · [IntelliJ Apache-2.0](../shamash-intellij-plugin/LICENSE) · [Third-party notices](../THIRD_PARTY_NOTICES.md) · [Changelog](../CHANGELOG.md)
