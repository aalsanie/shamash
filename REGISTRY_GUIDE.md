[English](./REGISTRY_GUIDE.md) · [Español](./docs/REGISTRY_GUIDE.es.md) · [简体中文](./docs/REGISTRY_GUIDE.zh-CN.md) · [Português (Brasil)](./docs/REGISTRY_GUIDE.pt-BR.md) · [Русский](./docs/REGISTRY_GUIDE.ru.md)

# Share a custom architecture rule

Suppose your team keeps command-line entry points out of domain classes. A package naming rule cannot tell whether a class has a `main` method. A custom rule can read the compiled class facts and its assigned role, then explain the violation in the same reports as built-in rules.

The project policy defines the roles and enables the rules. A **registry** supplies the rule implementations and the checks for their parameters. The CLI uses the built-in `default` registry, which holds the [18 built-in rules](./docs/rules.md), unless you select another one.

## Build the example

From the Shamash checkout, use JDK 17+ and Maven. The example compiles against `shamash-asm-core` with `provided` scope. A Gradle provider project would use `compileOnly`. Match the provider's core version to the runtime you use.

```sh
mvn -f examples/team-rules/pom.xml install
```

This produces `examples/team-rules/target/team-rules-1.0.0.jar` and installs `example.shamash:team-rules:1.0.0` in your local Maven repository.

| Part | What it does |
| --- | --- |
| `RuleSpec` | Requires a `params.role` that exists in the policy. A typo is reported during validation. |
| `Rule` | Reads `FactIndex`, finds classes in the selected role with a main method, and returns findings identifying the class and severity. |
| `AsmRuleRegistryProvider` | Names the registry `team` and adds the rule and its specification to `DefaultRuleRegistry.create(…)`, preserving the built-in rules. A Java `ServiceLoader` entry names the provider class. |

[Complete Java implementation](./examples/team-rules/src/main/java/example/shamash/TeamRegistry.java) · [Provider registration](./examples/team-rules/src/main/resources/META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider) · [Maven project](./examples/team-rules/pom.xml).

## Enable the rule

Start with the complete domain/storage policy. Add this item to its existing `rules` list. Here `params.role` refers to the `domain` role that the policy assigns by package. [Domain policy](./docs/asm/domain-boundary.yml).

```yaml
  - type: team
    name: noEntryPoints
    roles: null
    enabled: true
    severity: ERROR
    params: { role: domain }
```

A class such as `orders.domain.OrderPolicy` with a Java `public static void main(String[] args)` will trigger `team.noEntryPoints`. Move the application entry point to the module's bootstrap code, recompile and rerun the check.

## Load the provider

**Gradle or Maven.** Add the provider to `shamashRules` in Gradle or to the Maven plugin's `<dependencies>`, then select registry `team`. Developers and CI can now run the same check with the normal build command. [Build plugin examples](./docs/build-plugins.md#choose-a-policy-or-a-team-registry).

**Standalone CLI.** Use the Java ZIP or the Homebrew installation; the Windows package with its own runtime runs the built-in rules only. Set `SHAMASH_HOME` to the directory containing `lib` and `TEAM_RULES` to the provider JAR. For Homebrew use `SHAMASH_HOME="$(brew --prefix shamash)/libexec"`. Run the commands from your compiled project, with the policy saved as `architecture/policy.yml`. Add any other JARs your rule needs to the same classpath.

```sh
SHAMASH_HOME=/absolute/path/to/shamash-1.0.0
TEAM_RULES=/absolute/path/to/team-rules-1.0.0.jar
team_shamash() { java -cp "$SHAMASH_HOME/lib/*:$TEAM_RULES" io.shamash.cli.MainKt "$@"; }
team_shamash registry list
team_shamash validate --config architecture/policy.yml --registry team
team_shamash scan --config architecture/policy.yml --registry team
```

PowerShell uses a semicolon between classpath entries. With the paths set, use the same subcommands.

```powershell
$shamashHome = 'C:\tools\shamash-1.0.0'
$teamRules = 'C:\tools\team-rules-1.0.0.jar'
function Invoke-TeamShamash { java -cp "$shamashHome/lib/*;$teamRules" io.shamash.cli.MainKt @args }
Invoke-TeamShamash registry list
Invoke-TeamShamash validate --config architecture/policy.yml --registry team
Invoke-TeamShamash scan --config architecture/policy.yml --registry team
```

If `registry list` shows only `default`, check that the JAR is on this invocation's classpath and contains the provider registration. If validation rejects `params.role`, choose a role declared under `roles`. Rebuild and test the provider when upgrading Shamash.

## How custom findings match a baseline

Return one `Finding` for each violation. Use a stable rule ID, severity, path, class and member name. For JAR entries include the entry path, for example `lib/app.jar!/orders/Order.class`. Put overload descriptors, dependency targets or other distinguishing values in `data`. Source offsets also participate when supplied.

Messages and the optional `examples` and `examplesTruncated` fields are display-only. Treat all other data as part of the finding’s identity. To test your rule, accept one violation, add another with the same signature in a different class, and check that the new violation appears.

To use the example registry from Kotlin, construct `ShamashAsmScanRunner(ShamashAsmEngine(registry = TeamRegistry().create()))` and run it with your project’s policy. [Use the JVM API](./docs/asm/README.md#use-the-jvm-api).
