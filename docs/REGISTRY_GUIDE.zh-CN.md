[English](../REGISTRY_GUIDE.md) · [Español](./REGISTRY_GUIDE.es.md) · [简体中文](./REGISTRY_GUIDE.zh-CN.md) · [Português (Brasil)](./REGISTRY_GUIDE.pt-BR.md) · [Русский](./REGISTRY_GUIDE.ru.md)

# 共享自定义架构规则

假设你的团队不允许领域类包含命令行入口。按包名编写的规则无法判断一个类是否有 `main` 方法。自定义规则可以读取编译后的类事实及其分配到的角色，并在与内置规则相同的报告中说明违规。

项目策略定义角色并启用规则。**注册表**提供规则的实现以及对规则参数的校验。除非你选择其他注册表，否则 CLI 使用内置的 `default` 注册表，其中包含 [18 条内置规则](./rules.md)。

## 构建示例

在检出的 Shamash 仓库中，使用 JDK 17+ 和 Maven。示例以 `provided` 作用域针对 `shamash-asm-core` 编译。Gradle 的提供者项目则使用 `compileOnly`。提供者所用的核心库版本应与你使用的运行时一致。

```sh
mvn -f examples/team-rules/pom.xml install
```

这会生成 `examples/team-rules/target/team-rules-1.0.0.jar`，并将 `example.shamash:team-rules:1.0.0` 安装到本地 Maven 仓库。

| 组成部分 | 作用 |
| --- | --- |
| `RuleSpec` | 要求 `params.role` 是策略中已存在的角色。拼写错误会在校验时报告。 |
| `Rule` | 读取 `FactIndex`，在所选角色中查找带有 main 方法的类，并返回标明类和严重级别的问题。 |
| `AsmRuleRegistryProvider` | 将注册表命名为 `team`，并把规则及其规格添加到 `DefaultRuleRegistry.create(…)` 中，同时保留内置规则。Java 的 `ServiceLoader` 条目指明提供者类。 |

[完整的 Java 实现](../examples/team-rules/src/main/java/example/shamash/TeamRegistry.java) · [提供者注册文件](../examples/team-rules/src/main/resources/META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider) · [Maven 项目](../examples/team-rules/pom.xml)。

## 启用规则

以完整的领域层/存储层策略为起点，将以下条目加入其中已有的 `rules` 列表。这里的 `params.role` 指向策略按包分配的 `domain` 角色。[领域层策略](./asm/domain-boundary.yml)。

```yaml
  - type: team
    name: noEntryPoints
    roles: null
    enabled: true
    severity: ERROR
    params: { role: domain }
```

像 `orders.domain.OrderPolicy` 这样带有 Java `public static void main(String[] args)` 方法的类会触发 `team.noEntryPoints`。将应用入口移到模块的启动代码中，重新编译并再次运行检查。

## 加载提供者

**Gradle 或 Maven**：在 Gradle 中将提供者添加到 `shamashRules`，或在 Maven 中添加到插件的 `<dependencies>`，然后选择 `team` 注册表。这样，开发者和 CI 就可以用常规的构建命令运行同样的检查。[构建插件示例](./build-plugins.md#choose-a-policy-or-a-team-registry)。

**独立 CLI**：请使用 Java ZIP 或通过 Homebrew 安装的版本；自带运行时的 Windows 安装包只运行内置规则。将 `SHAMASH_HOME` 设为包含 `lib` 的目录，将 `TEAM_RULES` 设为提供者 JAR。使用 Homebrew 时，设置 `SHAMASH_HOME="$(brew --prefix shamash)/libexec"`。在已编译的项目中运行以下命令，策略保存为 `architecture/policy.yml`。规则需要的其他 JAR 也要加入同一个类路径。

```sh
SHAMASH_HOME=/absolute/path/to/shamash-1.0.0
TEAM_RULES=/absolute/path/to/team-rules-1.0.0.jar
team_shamash() { java -cp "$SHAMASH_HOME/lib/*:$TEAM_RULES" io.shamash.cli.MainKt "$@"; }
team_shamash registry list
team_shamash validate --config architecture/policy.yml --registry team
team_shamash scan --config architecture/policy.yml --registry team
```

PowerShell 使用分号分隔类路径条目。设置好路径后，使用相同的子命令。

```powershell
$shamashHome = 'C:\tools\shamash-1.0.0'
$teamRules = 'C:\tools\team-rules-1.0.0.jar'
function Invoke-TeamShamash { java -cp "$shamashHome/lib/*;$teamRules" io.shamash.cli.MainKt @args }
Invoke-TeamShamash registry list
Invoke-TeamShamash validate --config architecture/policy.yml --registry team
Invoke-TeamShamash scan --config architecture/policy.yml --registry team
```

如果 `registry list` 只显示 `default`，请检查该 JAR 是否在本次调用的类路径中，并且包含提供者注册文件。如果校验拒绝了 `params.role`，请选择在 `roles` 下声明的角色。升级 Shamash 时，请重新构建并测试提供者。

要在 Kotlin 中使用示例注册表，请构造 `ShamashAsmScanRunner(ShamashAsmEngine(registry = TeamRegistry().create()))`，并用你项目的策略运行它。[使用 JVM API](./asm/README.md#use-the-jvm-api)。
