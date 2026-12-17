[English](./QUICK_START.md) · [Español](./docs/QUICK_START.es.md) · [简体中文](./docs/QUICK_START.zh-CN.md) · [Português (Brasil)](./docs/QUICK_START.pt-BR.md) · [Русский](./docs/QUICK_START.ru.md)

# Install the Shamash CLI

## macOS or Linux with Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

Homebrew supplies Java. To upgrade later, run `brew update` and `brew upgrade shamash`.

## Windows or manual installation

1. Install Java 17 or later. Download the CLI ZIP from [Shamash releases](https://github.com/aalsanie/shamash/releases). For 1.0.0, choose `shamash-cli-1.0.0.zip`.
2. Extract the ZIP and add its `bin` directory to your user `PATH`.
3. Open a new terminal and run `shamash version`. For 1.0.0, the output is `shamash-cli 1.0.0`.

To check the download, compare the ZIP’s SHA-256 with its entry in the same release’s `SHA256SUMS.txt`.

From the project root in PowerShell, compile with `.\gradlew.bat classes` or `.\mvnw.cmd compile`, then run `shamash scan`. With the Gradle or Maven plugin, your build runs the check. [Quick start](./README.md#quick-start) · [Build plugin setup](./docs/build-plugins.md).
