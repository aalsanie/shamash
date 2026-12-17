[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

Com o Shamash, você define e aplica regras de arquitetura em projetos Java ou Kotlin. É possível impedir que o domínio dependa do código de acesso ao banco de dados, detectar ciclos entre pacotes e verificar a mesma política na CLI, no Gradle, no Maven ou na CI.

## Início rápido

Instale a CLI pelo Homebrew no macOS ou Linux. Para Windows ou instalação por ZIP, consulte o [guia de instalação](./QUICK_START.pt-BR.md).

```sh
brew install aalsanie/tap/shamash
```

Execute estes comandos na raiz do projeto. Com Maven, use `./mvnw compile` no lugar de `./gradlew classes`. Se o projeto já tiver uma política do Shamash, pule `shamash init`.

```sh
./gradlew classes
shamash init
shamash scan
```

Com a política inicial, a verificação falha quando encontra um ciclo entre pacotes. Inclua `shamash/configs/asm.yml` no repositório para compartilhar a política com a equipe. Para explorar um projeto compilado antes de adotar regras, execute `shamash scan` antes de `shamash init`.

## Verificar um limite entre camadas

Suponha que `orders.domain.OrderPolicy` use `orders.storage.JdbcOrders`. Salve a [política de exemplo](./asm/domain-boundary.yml) como `domain-boundary.yml` na raiz do projeto. Ela atribui os papéis `domain` e `storage` pelo nome do pacote e proíbe que o domínio dependa do armazenamento.

```sh
shamash scan --config domain-boundary.yml
```

O Shamash identifica `orders.domain.OrderPolicy` como a classe que introduz a dependência e retorna o código `4`. Altere a dependência, recompile e repita a verificação.

## Executar as regras no projeto

- Gradle. Aplique `io.github.aalsanie.shamash`, execute `./gradlew shamashInit` uma vez e use `./gradlew check`. [Configurar o Gradle](./build-plugins.md#gradle)
- Maven. Adicione `io.github.aalsanie:shamash-maven-plugin`, execute `./mvnw shamash:init` uma vez e use `./mvnw verify`. [Configurar o Maven](./build-plugins.md#maven)

No GitHub Actions, adicione esta etapa após configurar o Java e compilar o projeto. O resumo do job mostra como reproduzir uma falha.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

## O que verificar

- Atribua papéis por pacote, nome de classe ou anotação. Limite dependências diretas ou transitivas, acoplamento, API pública e uso de JARs. [Exemplos de regras](./asm/schema/v1/examples/)
- Para adotar uma regra em um projeto existente, revise as ocorrências e aceite as conhecidas com `shamash baseline create`. Versione a linha de base junto com a política para identificar novas violações.
- Compartilhe regras próprias em um registro da equipe e selecione-o com `--registry`. [Criar uma regra](./REGISTRY_GUIDE.pt-BR.md)
- Exporte HTML, SARIF, JSON ou XML. Com a política inicial, execute `shamash scan --export-facts` e consulte os dados com `shamash facts --path .shamash/out/asm/facts.jsonl.gz`. Em Java ou Kotlin, use `shamash-asm-core` para executar regras e consultar resultados. [Relatórios de exemplo](./reports_samples/reports/asm/) · [Usar a API em Java](./asm/README.md#use-the-jvm-api)

## Explorar dependências no IntelliJ IDEA

Para explorar as dependências no código-fonte antes de compilar, instale o Shamash em **Settings → Plugins**. Em um projeto JVM importado, abra **Tools → Shamash** e selecione **Analyze project**. **Explore** mostra as dependências entre pacotes. Para investigar um ciclo em **Findings**, selecione uma referência e clique em **Open source**. [Plugin do IntelliJ](https://plugins.jetbrains.com/plugin/29504-shamash).

---

[AGPL-3.0-only](../LICENSE) · [Código-fonte do plugin do IntelliJ (Apache-2.0)](../shamash-intellij-plugin/LICENSE) · [Avisos de terceiros](../THIRD_PARTY_NOTICES.md) · [Histórico de mudanças](../CHANGELOG.md)
