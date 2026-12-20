[English](../REGISTRY_GUIDE.md) · [Español](./REGISTRY_GUIDE.es.md) · [简体中文](./REGISTRY_GUIDE.zh-CN.md) · [Português (Brasil)](./REGISTRY_GUIDE.pt-BR.md) · [Русский](./REGISTRY_GUIDE.ru.md)

# Compartilhar uma regra de arquitetura personalizada

Suponha que a sua equipe mantenha os pontos de entrada de linha de comando fora das classes de domínio. Uma regra baseada em nomes de pacotes não consegue saber se uma classe tem um método `main`. Uma regra personalizada pode ler os dados da classe compilada e o papel atribuído a ela e, então, explicar a violação nos mesmos relatórios das regras integradas.

A política do projeto define os papéis e habilita as regras. Um **registro** fornece as implementações das regras e as validações dos parâmetros delas. A CLI usa o registro integrado `default`, que contém as [18 regras integradas](./rules.md), a menos que você selecione outro.

## Compilar o exemplo

No checkout do repositório do Shamash, use JDK 17+ e Maven. O exemplo é compilado com `shamash-asm-core` no escopo `provided`. Um projeto de provedor em Gradle usaria `compileOnly`. A versão do núcleo usada pelo provedor deve ser a mesma do runtime que você usa.

```sh
mvn -f examples/team-rules/pom.xml install
```

Isso gera `examples/team-rules/target/team-rules-1.0.0.jar` e instala `example.shamash:team-rules:1.0.0` no seu repositório Maven local.

| Parte | O que faz |
| --- | --- |
| `RuleSpec` | Exige um `params.role` que exista na política. Um erro de digitação é informado durante a validação. |
| `Rule` | Lê o `FactIndex`, encontra as classes do papel selecionado que têm um método main e retorna ocorrências que identificam a classe e a severidade. |
| `AsmRuleRegistryProvider` | Dá ao registro o nome `team` e adiciona a regra e a especificação dela a `DefaultRuleRegistry.create(…)`, preservando as regras integradas. Uma entrada do `ServiceLoader` do Java indica a classe do provedor. |

[Implementação completa em Java](../examples/team-rules/src/main/java/example/shamash/TeamRegistry.java) · [Registro do provedor](../examples/team-rules/src/main/resources/META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider) · [Projeto Maven](../examples/team-rules/pom.xml).

## Habilitar a regra

Comece pela política completa de domínio e armazenamento. Adicione este item à lista `rules` que ela já tem. Aqui, `params.role` se refere ao papel `domain`, que a política atribui por pacote. [Política de domínio](./asm/domain-boundary.yml).

```yaml
  - type: team
    name: noEntryPoints
    roles: null
    enabled: true
    severity: ERROR
    params: { role: domain }
```

Uma classe como `orders.domain.OrderPolicy` com um `public static void main(String[] args)` em Java aciona `team.noEntryPoints`. Mova o ponto de entrada da aplicação para o código de inicialização do módulo, recompile e execute a verificação novamente.

## Carregar o provedor

**Gradle ou Maven.** Adicione o provedor a `shamashRules` no Gradle ou às `<dependencies>` do plugin do Maven e, em seguida, selecione o registro `team`. Agora os desenvolvedores e a CI podem executar a mesma verificação com o comando normal de build. [Exemplos dos plugins de build](./build-plugins.md#choose-a-policy-or-a-team-registry).

**CLI independente.** Use o ZIP que requer Java ou a instalação pelo Homebrew; o pacote para Windows com runtime próprio executa apenas as regras integradas. Defina `SHAMASH_HOME` como o diretório que contém `lib` e `TEAM_RULES` como o JAR do provedor. Com o Homebrew, use `SHAMASH_HOME="$(brew --prefix shamash)/libexec"`. Execute os comandos a partir do seu projeto compilado, com a política salva como `architecture/policy.yml`. Adicione ao mesmo classpath os outros JARs de que a sua regra precisar.

```sh
SHAMASH_HOME=/absolute/path/to/shamash-1.0.0
TEAM_RULES=/absolute/path/to/team-rules-1.0.0.jar
team_shamash() { java -cp "$SHAMASH_HOME/lib/*:$TEAM_RULES" io.shamash.cli.MainKt "$@"; }
team_shamash registry list
team_shamash validate --config architecture/policy.yml --registry team
team_shamash scan --config architecture/policy.yml --registry team
```

O PowerShell usa ponto e vírgula entre as entradas do classpath. Com os caminhos definidos, use os mesmos subcomandos.

```powershell
$shamashHome = 'C:\tools\shamash-1.0.0'
$teamRules = 'C:\tools\team-rules-1.0.0.jar'
function Invoke-TeamShamash { java -cp "$shamashHome/lib/*;$teamRules" io.shamash.cli.MainKt @args }
Invoke-TeamShamash registry list
Invoke-TeamShamash validate --config architecture/policy.yml --registry team
Invoke-TeamShamash scan --config architecture/policy.yml --registry team
```

Se `registry list` mostrar apenas `default`, verifique se o JAR está no classpath desta invocação e se contém o registro do provedor. Se a validação rejeitar `params.role`, escolha um papel declarado em `roles`. Recompile e teste o provedor ao atualizar o Shamash.

Para usar o registro de exemplo a partir do Kotlin, construa `ShamashAsmScanRunner(ShamashAsmEngine(registry = TeamRegistry().create()))` e execute-o com a política do seu projeto. [Usar a API para JVM](./asm/README.md#use-the-jvm-api).
