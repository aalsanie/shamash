<p align="center"><img src="../assets/shamash_logo.png" alt="Shamash" width="96"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

O Shamash faz o build falhar quando o código Java ou Kotlin viola uma regra de arquitetura definida pela sua equipe. As regras ficam em um único arquivo YAML, sem código de teste. Uma [linha de base](#violações-existentes) aceita as violações que já existem, e só as novas fazem o build falhar.

Regras que uma equipe costuma definir:

- O domínio não depende de código de armazenamento nem de código web.
- Os controladores não usam os repositórios diretamente.
- O domínio não tem anotações do Spring nem do JPA.
- Os pacotes não dependem uns dos outros em ciclo.

Cada uma ocupa poucas linhas de YAML e se baseia em uma das [18 regras configuráveis](./rules.md). Se nenhuma servir, [escreva a sua](./REGISTRY_GUIDE.pt-BR.md) em Java ou Kotlin. O mesmo arquivo é usado no Gradle, no Maven, no GitHub Actions e na CLI.

## Início rápido

Os [plugins do Gradle e do Maven](#build-e-integração-contínua) funcionam sem instalar a CLI separadamente.

No macOS ou Linux, instale a CLI com o Homebrew. [Instalação no Windows ou por arquivo ZIP](./QUICK_START.pt-BR.md)

```sh
brew install aalsanie/tap/shamash
```

O Shamash lê as classes compiladas. Na raiz do projeto, execute `./gradlew classes` ou `./mvnw compile` e depois inicie a verificação.

```sh
shamash scan
```

Sem um arquivo de política, o Shamash aponta ciclos entre pacotes, classes grandes e pacotes com muitas dependências. Nesse modo, uma análise concluída retorna `0` sem gravar arquivos.

<details>
<summary>Exemplo de saída · Um ciclo, duas ocorrências</summary>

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

`OrderPolicy` usa `JdbcOrders`, que por sua vez usa `OrderPolicy`. Cada direção conta como uma ocorrência. Remover qualquer uma das duas dependências interrompe o ciclo.

</details>

## Aplicar as regras

A política inicial proíbe ciclos entre pacotes. O comando `shamash init` cria essa política em `shamash/configs/asm.yml`. Pule essa etapa se já tiver uma política.

```sh
shamash init
shamash scan
```

Com essa política, um ciclo entre pacotes faz a verificação falhar com o código `4`. Por padrão, o nível mínimo para falha é `ERROR`. Para alterá-lo, use [`--fail-on`](./cli.md#options).

## Violações existentes

Revise as ocorrências antes de criar uma linha de base. Ao criá-la, você aceita **todas as ocorrências atuais**.

```sh
shamash baseline create
```

<details>
<summary>Exemplo de saída · Criar uma linha de base e repetir a verificação</summary>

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

Inclua `.shamash/baseline/asm-baseline.json` e a política no mesmo commit. Adicione `.shamash/out/` ao `.gitignore` para excluir os relatórios gerados.

Depois de corrigir violações, recompile o projeto e execute [`shamash baseline prune`](./cli.md#baseline-prune). O comando remove as entradas resolvidas sem aceitar novas ocorrências.

## Dependências entre pacotes

Para evitar que a camada de domínio dependa da camada de armazenamento, atribua **papéis** aos pacotes e proíba `domain → storage`. [Política completa em YAML](./asm/domain-boundary.yml)

<details>
<summary>Exemplo de regra e saída · OrderPolicy depende de JdbcOrders</summary>

Na política inicial, substitua `roles: {}` pelos papéis abaixo. Eles se aplicam a pacotes como `orders.domain` e `orders.storage`.

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

Acrescente esta entrada ao final da lista `rules`.

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

Execute `shamash scan` novamente. Mesmo que a linha de base aceite o ciclo anterior, a nova regra detecta a dependência direta.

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

## Build e integração contínua

Salve a política no repositório para que a CLI, os plugins e a ação do GitHub usem as mesmas regras. Os plugins exigem JDK 17 ou posterior. [Projetos com vários módulos](./build-plugins.md#multi-module-projects)

<details>
<summary>Gradle · ./gradlew check</summary>

Adicione esta linha ao bloco `plugins` do `build.gradle.kts` do módulo. Mantenha o plugin Java ou Kotlin/JVM e inclua `mavenCentral()` nos repositórios de dependências.

```kotlin
id("io.github.aalsanie.shamash") version "1.0.0"
```

Pule o primeiro comando se o módulo já tiver uma política.

```sh
./gradlew shamashInit
./gradlew check
```

Para aceitar todas as ocorrências atuais após a revisão, execute `./gradlew shamashBaseline`.

</details>

<details>
<summary>Maven · ./mvnw verify</summary>

Adicione o plugin dentro de `<build><plugins>` no `pom.xml` do módulo.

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

Pule o primeiro comando se o módulo já tiver uma política.

```sh
./mvnw shamash:init
./mvnw verify
```

Para aceitar todas as ocorrências atuais após a revisão, execute `./mvnw compile shamash:baseline`.

</details>

<details>
<summary>GitHub Actions · Verificar um projeto compilado</summary>

Adicione esta etapa após a compilação. Por padrão, a [ação](./cli.md#github-actions) exige uma política e mostra as ocorrências no resumo do job.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

</details>

## Referência

| Tarefa | Guia |
| --- | --- |
| Verificar camadas, acoplamento, APIs públicas e dependências entre JARs | [18 regras integradas](./rules.md) |
| Configurar papéis, exceções e linhas de base | [Arquivo de política](./configuration.md) |
| Escrever uma regra em Java ou Kotlin e compartilhá-la entre projetos | [Regras personalizadas e registros](./REGISTRY_GUIDE.pt-BR.md) |
| Rastrear dependências e exportar em HTML, JSON, SARIF ou XML | [Dependências entre classes](./cli.md#facts) · [Relatórios](./configuration.md#export) |
| Consultar comandos, opções e códigos de saída | [CLI](./cli.md) |
| Executar verificações em uma aplicação JVM | [API para JVM](./asm/README.md#use-the-jvm-api) |
| Ver as regras aplicadas a um projeto Java | [Projeto de exemplo](./asm/pit-violation/README.md) · [Relatórios de exemplo](./reports_samples/reports/asm/) |

## IntelliJ IDEA

O [plugin do IntelliJ](https://plugins.jetbrains.com/plugin/29504-shamash) analisa o código-fonte sem precisar compilar. Abra **Tools → Shamash** e selecione **Analyze project**. Em **Explore**, veja as dependências entre pacotes. Em **Findings**, selecione um ciclo e uma referência e clique em **Open source**. [Guia do plugin](./intellij-migration.md)

---

O núcleo, a CLI e os plugins de build usam AGPL-3.0-only. O código-fonte do plugin do IntelliJ usa Apache-2.0 e inclui as bibliotecas do núcleo sob AGPL. [Licenças](../LICENSE) · [Licença do plugin](../shamash-intellij-plugin/LICENSE) · [Avisos de terceiros](../THIRD_PARTY_NOTICES.md).

[Histórico de mudanças](../CHANGELOG.md) · [Como contribuir](../CONTRIBUTING.md) · [Segurança](../SECURITY.md)
