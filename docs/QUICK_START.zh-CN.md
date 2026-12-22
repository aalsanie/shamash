[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# 安装 Shamash CLI

| 你的系统 | 安装方式 | Java |
| --- | --- | --- |
| macOS 或 Linux | [Homebrew](#在-macos-或-linux-上使用-homebrew) | 由 Homebrew 提供 |
| Windows | [自带运行时的 ZIP](#windows) | 不需要 |
| 任何系统 | [Java ZIP](#任何已安装-java-的系统) | Java 17 或更高版本 |

使用 Gradle 或 Maven 构建？可以跳过 CLI：[构建插件](./build-plugins.md)会在构建中运行同样的检查。

## 在 macOS 或 Linux 上使用 Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

Homebrew 会提供 Java。以后要升级，运行 `brew update` 和 `brew upgrade shamash`。

## Windows

1. 从 [Shamash 发布页](https://github.com/aalsanie/shamash/releases) 下载 `shamash-cli-1.0.0-windows-x64.zip`。
2. 将它解压到一个单独的文件夹，例如 `C:\Tools\shamash`。
3. 将该文件夹添加到用户的 `PATH`。
4. 打开新终端，运行 `shamash version`。1.0.0 版的输出是 `shamash-cli 1.0.0`。

这个安装包适用于 64 位 Windows，并包含它所需的 Java 运行时。它运行内置规则；要加载[自己的规则](./REGISTRY_GUIDE.zh-CN.md)，请使用 Java ZIP 或构建插件。

## 任何已安装 Java 的系统

1. 安装 Java 17 或更高版本。
2. 从 [Shamash 发布页](https://github.com/aalsanie/shamash/releases) 下载 `shamash-cli-1.0.0.zip`。
3. 解压后，将其中的 `bin` 目录添加到用户的 `PATH`。
4. 打开新终端，运行 `shamash version`。

## 校验下载的文件

将 ZIP 的 SHA-256 与同一版本 `SHA256SUMS.txt` 中的对应条目进行比较。

## 快速开始

在项目根目录编译并扫描：

```sh
./gradlew classes    # Maven：./mvnw compile
shamash scan
```

在 PowerShell 中，使用 `.\gradlew.bat classes` 或 `.\mvnw.cmd compile` 编译。

没有策略文件时，扫描只报告结果。[强制执行规则](./README.zh-CN.md#强制执行) · [接受已有违规项](./README.zh-CN.md#已有违规项) · [全部命令](./cli.md)
