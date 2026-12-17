[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# Instalar a CLI do Shamash

## macOS ou Linux com Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

O Homebrew instala o Java. Para atualizar o Shamash, execute `brew update` e `brew upgrade shamash`.

## Windows ou instalação manual

1. Instale o Java 17 ou posterior. Baixe o ZIP da CLI na [página de versões do Shamash](https://github.com/aalsanie/shamash/releases). Para a versão 1.0.0, escolha `shamash-cli-1.0.0.zip`.
2. Extraia o ZIP e adicione o diretório `bin` à variável `PATH` do seu usuário.
3. Abra um novo terminal e execute `shamash version`. Para a versão 1.0.0, a saída é `shamash-cli 1.0.0`.

Para verificar o download, compare o SHA-256 do ZIP com a entrada correspondente em `SHA256SUMS.txt` da mesma versão.

No PowerShell, na raiz do projeto, compile com `.\gradlew.bat classes` ou `.\mvnw.cmd compile` e execute `shamash scan`. Com o plugin do Gradle ou do Maven, a verificação faz parte do build. [Início rápido](./README.pt-BR.md#início-rápido) · [Gradle e Maven](./build-plugins.md).
