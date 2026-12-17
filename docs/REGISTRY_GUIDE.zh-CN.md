[English](../REGISTRY_GUIDE.md) · [Español](./REGISTRY_GUIDE.es.md) · [简体中文](./REGISTRY_GUIDE.zh-CN.md) · [Português (Brasil)](./REGISTRY_GUIDE.pt-BR.md) · [Русский](./REGISTRY_GUIDE.ru.md)

# 编写和共享架构规则

项目策略为类分配角色并启用规则。注册表提供规则实现并校验参数。未指定注册表时，CLI 使用内置的 `default`。

Java 示例将 `team.noEntryPoints` 添加到内置规则中。它读取字节码事实，查找指定角色中包含 `main` 方法的类。在 Shamash 根目录使用 Java 17 和 Maven 构建并安装提供者。

```sh
mvn -f examples/team-rules/pom.xml install
```

[Java 实现](../examples/team-rules/src/main/java/example/shamash/TeamRegistry.java) · [服务注册文件](../examples/team-rules/src/main/resources/META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider).

使用领域层策略作为起点，将以下条目加入已有的 `rules` 列表。校验时要求 `roles` 中已定义 `domain`。 [完整领域层策略](./asm/domain-boundary.yml).

```yaml
  - type: team
    name: noEntryPoints
    roles: null
    enabled: true
    severity: ERROR
    params: { role: domain }
```

在 Gradle 中将 JAR 加入 `shamashRules`，在 Maven 中将其声明为插件依赖，然后选择 `team` 注册表。 [Gradle 和 Maven 配置](./build-plugins.md).

使用独立 CLI 时，将 `SHAMASH_HOME` 设为包含 `lib` 的发行目录，将 `TEAM_RULES` 设为提供者 JAR 的绝对路径。在已编译项目的根目录运行以下命令。

```sh
team_shamash() { java -cp "$SHAMASH_HOME/lib/*:$TEAM_RULES" io.shamash.cli.MainKt "$@"; }
team_shamash registry list
team_shamash validate --config architecture/policy.yml --registry team
team_shamash scan --config architecture/policy.yml --registry team
```

PowerShell 使用分号 `;` 分隔类路径。如果列表中没有注册表，请检查 JAR 路径和 `META-INF/services` 注册文件。使用与运行时相同版本的 `shamash-asm-core` 编译提供者。 [PowerShell 示例](../REGISTRY_GUIDE.md#load-the-provider).
