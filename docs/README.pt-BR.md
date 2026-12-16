[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

Defina quais partes de uma aplicação JVM podem depender umas das outras. Atribua responsabilidades às classes por meio de papéis, descreva os limites em uma política e verifique-os a cada build. No IntelliJ, explore essas relações e acompanhe um ciclo até o trecho Java ou Kotlin que o cria.

## Início rápido

Instale o Shamash 1.0.0 com Homebrew no macOS ou Linux. O Homebrew também instala o Java 17. No Windows, use o instalador do PowerShell ou baixe o ZIP. [Instalação](./QUICK_START.pt-BR.md).

```sh
brew install aalsanie/tap/shamash
```

No projeto JVM, compile o código e verifique a política. Com Maven, troque `./gradlew classes` por `./mvnw compile`.

```sh
./gradlew classes
shamash init
shamash validate
shamash scan
```

`init` cria `shamash/configs/asm.yml` com uma regra de ciclos entre pacotes. `validate` verifica a política. `scan` analisa as classes compiladas. Para explorar um projeto sem política, compile e execute apenas `shamash scan`.

## Um limite de arquitetura

Imagine que `OrderPolicy`, em `orders.domain`, usa `JdbcOrders`, em `orders.storage`. O código compila, mas o domínio depende de uma implementação de armazenamento. A política de exemplo atribui os papéis `domain` e `storage` pelo segmento de pacote e proíbe essa direção de dependência.

```yaml
params:
  direction: direct
  forbidden: { domain: [storage] }
```

Verifique com `shamash scan --config caminho/para/domain-boundary.yml`. Remova a dependência e recompile para confirmar que a ocorrência desapareceu. [Política completa](./asm/domain-boundary.yml).

## O que verificar

- **Responsabilidades e limites.** Atribua papéis por pacote, sufixo ou anotação. Permita ou proíba dependências diretas ou transitivas. [Exemplos de regras](./asm/schema/v1/examples/).
- **Acoplamento e API.** Investigue ciclos, dependências de entrada e saída e pontos de concentração. Limite a API pública, as dependências entre JARs e as origens permitidas.
- **Adoção gradual.** Revise as ocorrências existentes antes de aceitá-las com `shamash baseline create`. Versione a linha de base com a política e configure exceções específicas.
- **Regras próprias.** Acrescente regras executáveis e a validação dos parâmetros a um registro da equipe. Compartilhe o JAR e selecione-o com `--registry`. [Registro de exemplo](./REGISTRY_GUIDE.pt-BR.md).
- **Relatórios e bibliotecas.** Gere HTML, SARIF, JSON ou XML. Em Java ou Kotlin, consulte os fatos e execute regras com `shamash-asm-core`. [Exemplos de relatórios](./reports_samples/reports/asm/) · [Exemplo em Java](../verification/consumers/maven-java/src/main/java/shamash/verification/JavaSmoke.java).

## Onde usar

**IntelliJ IDEA.** Em **Tools → Shamash**, selecione **Analyze project**. **Findings** explica os ciclos e abre as referências. **Explore** mostra as dependências entre pacotes. Esse fluxo funciona antes da compilação e sem YAML. [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/29504-shamash).

**Gradle / Maven.** O Shamash 1.0.0 publica o plugin do Gradle no Gradle Plugin Portal e o do Maven no Maven Central. Ambos aplicam a mesma política em `./gradlew check` ou `./mvnw verify`. [Configurar Gradle ou Maven](./build-plugins.md).

**GitHub Actions.** Após configurar o Java e compilar, informe o caminho da política no fluxo de CI.

```yaml
- run: ./gradlew classes
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
    fail-on: ERROR
```

[AGPL-3.0-only](../LICENSE) · [IntelliJ Apache-2.0](../shamash-intellij-plugin/LICENSE) · [Third-party notices](../THIRD_PARTY_NOTICES.md) · [Changelog](../CHANGELOG.md)
