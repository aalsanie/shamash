<p align="center"><img src="../assets/shamash_logo.png" alt="Shamash" width="140"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

**Aplique regras de arquitetura em projetos Java e Kotlin. Crie uma linha de base do código existente e, em seguida, bloqueie novas violações.**

O Shamash verifica as suas classes compiladas com base em regras que você mantém em um único arquivo YAML: quais camadas podem depender de quais, nenhum ciclo entre pacotes, limites de acoplamento e de API pública. Um único comando aceita as violações que a base de código já tem, e assim o build falha apenas com as novas. Ele é executado pela linha de comando, pelo Gradle, pelo Maven e pelo GitHub Actions, e não há testes de arquitetura para escrever.

## Primeira análise

Instale a CLI com o Homebrew no macOS ou no Linux. Para Windows ou instalação por ZIP, consulte [Instalar a CLI](./QUICK_START.pt-BR.md).

```sh
brew install aalsanie/tap/shamash
```

Compile o projeto e analise-o a partir da raiz do projeto. Com Maven, compile com `./mvnw compile`.

```sh
./gradlew classes
shamash scan
```

```text
Shamash - discovery scan
Report-only mode. No project files were changed.

Shamash found 2 architecture issues

ERROR   graph.noCycles
        Cycle detected at granularity 'package': orders.domain -> orders.storage -> orders.domain
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy

ERROR   graph.noCycles
        Cycle detected at granularity 'package': orders.storage -> orders.domain -> orders.storage
        build/classes/java/main/orders/storage/JdbcOrders.class :: orders.storage.JdbcOrders

4 classes scanned
2 errors, 0 warnings, 0 info
```

O ciclo tem duas dependências, e cada uma é relatada na classe que a cria. Remover qualquer uma delas quebra o ciclo.

Sem um arquivo de política, `scan` apenas relata o que encontra. Ele não grava nada no projeto e termina com o código `0`.

## Aplicar as regras

```sh
shamash init
shamash scan
```

`init` grava a política `shamash/configs/asm.yml` com uma regra: nenhum ciclo entre pacotes. Com uma política, `scan` termina com o código `4` quando uma ocorrência atinge o limite de falha. O limite é `ERROR`, a menos que você passe `--fail-on`.

## Adotar em código existente

Uma base de código que cresceu por anos raramente passa no primeiro dia. Aceite as ocorrências que ela tem agora, e a verificação falhará apenas com as novas.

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
Future scans will report only new violations relative to this baseline.
Commit the config and baseline together.
```

| Caminho | Fazer commit? |
| --- | --- |
| `shamash/configs/asm.yml` | Sim. É a sua política. |
| `.shamash/baseline/asm-baseline.json` | Sim. Lista as ocorrências aceitas. |
| `.shamash/out/` | Não. Contém os relatórios da última análise. Adicione-o ao `.gitignore`. |

Depois de corrigir violações aceitas, ou de adicionar uma regra e querer aceitar o que ela encontra hoje, grave a linha de base novamente com `shamash baseline create --force`.

## Adicionar a sua própria regra

Suponha que o domínio não deva depender do código de armazenamento. Em `shamash/configs/asm.yml`, substitua `roles: {}` pelas duas camadas:

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

Depois, adicione a regra à lista `rules`:

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

Execute `shamash scan` novamente:

```text
Shamash found 1 architecture issue

ERROR   arch.forbiddenRoleDependencies
        Forbidden role dependency observed: 'domain' -> 'storage'. orders.domain.OrderPolicy depends on orders.storage.JdbcOrders.
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy

4 classes scanned
1 errors, 0 warnings, 0 info
2 findings accepted by the baseline
```

O ciclo que está na linha de base continua aceito. A nova ocorrência faz a verificação falhar até que você remova a dependência ou a aceite na linha de base.

[Todas as regras integradas](./rules.md) · [Referência do arquivo de política](./configuration.md)

## Executar em cada build

**Gradle.** Adicione o plugin a um módulo JVM.

```kotlin
plugins {
    id("io.github.aalsanie.shamash") version "1.0.0"
}
```

```sh
./gradlew shamashInit       # uma vez: grava shamash/configs/asm.yml
./gradlew shamashBaseline   # opcional: aceita as ocorrências que você tem agora
./gradlew check             # executa a verificação de arquitetura com as suas outras verificações
```

**Maven.** Adicione o plugin a `<build><plugins>` do módulo.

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
./mvnw shamash:init               # uma vez: grava shamash/configs/asm.yml
./mvnw compile shamash:baseline   # opcional: aceita as ocorrências que você tem agora
./mvnw verify                     # executa a verificação de arquitetura
```

**GitHub Actions.** Adicione esta etapa depois da etapa que compila o projeto. O resumo do job mostra as ocorrências e o comando para reproduzi-las.

```yaml
- uses: aalsanie/shamash@v1.0.0
```

[Configuração dos plugins de build](./build-plugins.md) · [Referência da CLI e da GitHub Action](./cli.md)

## Ir além

| Para | Leia |
| --- | --- |
| Escolher entre as 18 regras integradas: camadas, pacotes, ciclos, acoplamento, API pública, origem dos JARs | [Regras](./rules.md) |
| Definir papéis, exceções e relatórios no arquivo de política | [Arquivo de política](./configuration.md) |
| Consultar um comando, uma opção ou um código de saída | [CLI](./cli.md) |
| Escrever uma regra em Java ou Kotlin e compartilhá-la entre repositórios | [Regras personalizadas](./REGISTRY_GUIDE.pt-BR.md) |
| Executar verificações a partir do seu próprio código JVM com `shamash-asm-core` | [API para JVM](./asm/README.md#use-the-jvm-api) |
| Ver ocorrências em um projeto que viola as regras de propósito | [Projeto de exemplo](./asm/pit-violation/README.md) · [Relatórios de exemplo](./reports_samples/reports/asm/) |

## Plugin do IntelliJ IDEA

O plugin explora as dependências no código-fonte antes da compilação. Instale o Shamash em **Settings → Plugins**, abra **Tools → Shamash** em um projeto JVM importado e selecione **Analyze project**. **Explore** mostra as dependências entre pacotes. Em **Findings**, selecione um ciclo, escolha uma referência e clique em **Open source**. [Plugin do IntelliJ](https://plugins.jetbrains.com/plugin/29504-shamash) · [Como usar o plugin V1](./intellij-migration.md)

---

O núcleo, a CLI e os plugins de build usam AGPL-3.0-only. O código-fonte do plugin do IntelliJ usa Apache-2.0 e inclui as bibliotecas do núcleo sob AGPL. [Licenças](../LICENSE) · [Licença do plugin](../shamash-intellij-plugin/LICENSE) · [Avisos de terceiros](../THIRD_PARTY_NOTICES.md).

[Histórico de mudanças](../CHANGELOG.md) · [Como contribuir](../CONTRIBUTING.md) · [Segurança](../SECURITY.md)
