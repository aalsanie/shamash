[English](./QUICK_START.md) · [Español](./docs/QUICK_START.es.md) · [简体中文](./docs/QUICK_START.zh-CN.md) · [Português (Brasil)](./docs/QUICK_START.pt-BR.md) · [Русский](./docs/QUICK_START.ru.md)

# Install the Shamash CLI

| Your system | Install | Java |
| --- | --- | --- |
| macOS or Linux | [Homebrew](#macos-or-linux-with-homebrew) | Supplied by Homebrew |
| Windows | [ZIP with its own runtime](#windows) | Not needed |
| Any system | [Java ZIP](#any-system-with-java) | Java 17 or later |

Building with Gradle or Maven? You can skip the CLI: the [build plugins](./docs/build-plugins.md) run the same check from your build.

## macOS or Linux with Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

Homebrew supplies Java. To upgrade later, run `brew update` and `brew upgrade shamash`.

## Windows

1. Download `shamash-cli-1.0.0-windows-x64.zip` from [Shamash releases](https://github.com/aalsanie/shamash/releases).
2. Extract it into a folder of its own, for example `C:\Tools\shamash`.
3. Add that folder to your user `PATH`.
4. Open a new terminal and run `shamash version`. For 1.0.0, the output is `shamash-cli 1.0.0`.

The package is for 64-bit Windows and contains the Java runtime it needs. It runs the built-in rules; to load [your own rules](./REGISTRY_GUIDE.md), use the Java ZIP or a build plugin.

## Any system with Java

1. Install Java 17 or later.
2. Download `shamash-cli-1.0.0.zip` from [Shamash releases](https://github.com/aalsanie/shamash/releases).
3. Extract it and add its `bin` directory to your user `PATH`.
4. Open a new terminal and run `shamash version`.

## Check the download

Compare the SHA-256 of the ZIP with its entry in the `SHA256SUMS.txt` of the same release.

## Quick start

From the root of your project, compile it and scan:

```sh
./gradlew classes    # Maven: ./mvnw compile
shamash scan
```

In PowerShell, compile with `.\gradlew.bat classes` or `.\mvnw.cmd compile`.

Without a policy file, the scan only reports findings. [Enforce rules](./README.md#enforce-rules) · [Baseline existing violations](./README.md#existing-violations) · [All commands](./docs/cli.md)
