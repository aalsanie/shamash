[English](../REGISTRY_GUIDE.md) · [Español](./REGISTRY_GUIDE.es.md) · [简体中文](./REGISTRY_GUIDE.zh-CN.md) · [Português (Brasil)](./REGISTRY_GUIDE.pt-BR.md) · [Русский](./REGISTRY_GUIDE.ru.md)

# Criar e compartilhar regras de arquitetura

Uma política atribui papéis e habilita regras. Um registro fornece a implementação das regras e valida seus parâmetros. A CLI usa `default` quando nenhum registro é selecionado.

O exemplo em Java acrescenta `team.noEntryPoints` às regras integradas. Ele consulta os dados do bytecode e identifica classes com método `main` no papel configurado. A partir da raiz do Shamash, use Java 17 e Maven para compilar e instalar o provedor.

```sh
mvn -f examples/team-rules/pom.xml install
```

[Implementação Java](../examples/team-rules/src/main/java/example/shamash/TeamRegistry.java) · [Registro do provedor](../examples/team-rules/src/main/resources/META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider).

Parta da política de domínio e adicione este item à lista `rules`. A validação exige que `domain` esteja declarado em `roles`. [Política de domínio](./asm/domain-boundary.yml).

```yaml
  - type: team
    name: noEntryPoints
    roles: null
    enabled: true
    severity: ERROR
    params: { role: domain }
```

No Gradle, adicione o JAR a `shamashRules`. No Maven, declare-o nas dependências do plugin e selecione o registro `team`. [Configuração para Gradle e Maven](./build-plugins.md).

Na CLI independente, defina `SHAMASH_HOME` como o diretório da distribuição que contém `lib` e `TEAM_RULES` como o caminho absoluto do JAR. Execute estes comandos na raiz do projeto compilado.

```sh
team_shamash() { java -cp "$SHAMASH_HOME/lib/*:$TEAM_RULES" io.shamash.cli.MainKt "$@"; }
team_shamash registry list
team_shamash validate --config architecture/policy.yml --registry team
team_shamash scan --config architecture/policy.yml --registry team
```

No PowerShell, separe as entradas do classpath com `;`. Se o registro não aparecer na lista, confira o caminho do JAR e sua entrada em `META-INF/services`. Compile o provedor com a mesma versão de `shamash-asm-core` usada pela CLI. [Exemplo em PowerShell](../REGISTRY_GUIDE.md#load-the-provider).
