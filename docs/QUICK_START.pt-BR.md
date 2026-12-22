[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# Instalar a CLI do Shamash

| Seu sistema | Instalação | Java |
| --- | --- | --- |
| macOS ou Linux | [Homebrew](#macos-ou-linux-com-homebrew) | Fornecido pelo Homebrew |
| Windows | [ZIP com runtime próprio](#windows) | Não é necessário |
| Qualquer sistema | [ZIP que requer Java](#qualquer-sistema-com-java) | Java 17 ou posterior |

Usa Gradle ou Maven no build? Você pode dispensar a CLI: os [plugins de build](./build-plugins.md) executam a mesma verificação no seu build.

## macOS ou Linux com Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

O Homebrew fornece o Java. Para atualizar depois, execute `brew update` e `brew upgrade shamash`.

## Windows

1. Baixe `shamash-cli-1.0.0-windows-x64.zip` na [página de versões do Shamash](https://github.com/aalsanie/shamash/releases).
2. Extraia-o em uma pasta própria, por exemplo `C:\Tools\shamash`.
3. Adicione essa pasta ao `PATH` do seu usuário.
4. Abra um novo terminal e execute `shamash version`. Para a versão 1.0.0, a saída é `shamash-cli 1.0.0`.

O pacote é para Windows de 64 bits e contém o runtime Java de que precisa. Ele executa as regras integradas; para carregar [as suas próprias regras](./REGISTRY_GUIDE.pt-BR.md), use o ZIP que requer Java ou um plugin de build.

## Qualquer sistema com Java

1. Instale o Java 17 ou posterior.
2. Baixe `shamash-cli-1.0.0.zip` na [página de versões do Shamash](https://github.com/aalsanie/shamash/releases).
3. Extraia-o e adicione o diretório `bin` dele ao `PATH` do seu usuário.
4. Abra um novo terminal e execute `shamash version`.

## Verificar o download

Compare o SHA-256 do ZIP com a entrada correspondente no `SHA256SUMS.txt` da mesma versão.

## Início rápido

Na raiz do projeto, compile-o e faça a análise:

```sh
./gradlew classes    # Maven: ./mvnw compile
shamash scan
```

No PowerShell, compile com `.\gradlew.bat classes` ou `.\mvnw.cmd compile`.

Sem um arquivo de política, a análise apenas informa o que encontrou. [Aplicar as regras](./README.pt-BR.md#aplicar-as-regras) · [Aceitar violações existentes](./README.pt-BR.md#violações-existentes) · [Todos os comandos](./cli.md)
