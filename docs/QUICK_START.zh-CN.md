[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# 安装 Shamash CLI

## 在 macOS 或 Linux 上使用 Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

Homebrew 会安装 Java。以后要升级 Shamash，运行 `brew update` 和 `brew upgrade shamash`。

## Windows 或手动安装

1. 安装 Java 17 或更高版本。从 [Shamash 发布页](https://github.com/aalsanie/shamash/releases) 下载 CLI 的 ZIP 文件。1.0.0 版的文件名是 `shamash-cli-1.0.0.zip`。
2. 解压 ZIP 文件，将其中的 `bin` 目录添加到用户的 `PATH` 环境变量。
3. 打开新终端，运行 `shamash version`。1.0.0 版会输出 `shamash-cli 1.0.0`。

如需校验下载的文件，请将 ZIP 的 SHA-256 与同一版本 `SHA256SUMS.txt` 中的对应条目进行比较。

在 PowerShell 中进入项目根目录，使用 `.\gradlew.bat classes` 或 `.\mvnw.cmd compile` 编译，再运行 `shamash scan`。使用 Gradle 或 Maven 插件时，构建会自动运行检查。[快速开始](./README.zh-CN.md#快速开始) · [Gradle 和 Maven](./build-plugins.md)。
