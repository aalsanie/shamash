[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# Instalar a CLI do Shamash

## Homebrew no macOS ou Linux

O Distroplane prepara a fórmula do Shamash 1.0.0 para o tap do projeto. O comando ficará disponível após a aprovação da atualização do tap.

```sh
brew install aalsanie/tap/shamash
shamash version
```

Para atualizar, execute `brew update` e `brew upgrade shamash`.

## Bash / PowerShell

Use Java 17 ou posterior. Em uma cópia do repositório, o instalador baixa a versão escolhida, verifica o SHA-256 e imprime o caminho do executável. O exemplo usa a versão 1.0.0.

```bash
bash scripts/install-shamash.sh 1.0.0
```

```powershell
.\scripts\install-shamash.ps1 -Version 1.0.0
```

Execute o programa no seu projeto JVM ou acrescente o diretório `bin` ao `PATH`. Compile o projeto, execute `shamash scan` e consulte as opções com `shamash scan --help`.

Para instalar manualmente, baixe o ZIP e `SHA256SUMS.txt` da [mesma versão](https://github.com/aalsanie/shamash/releases). Antes de extrair, compare o SHA-256 com a entrada do nome exato do ZIP. Use `sha256sum` no Linux, `shasum -a 256` no macOS ou `Get-FileHash -Algorithm SHA256` no PowerShell.

[IntelliJ, regras da equipe e CI](./README.pt-BR.md)
