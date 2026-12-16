[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# 安装 Shamash CLI

## 在 macOS 或 Linux 上使用 Homebrew

Distroplane 为项目的 Homebrew tap 生成 Shamash 1.0.0 配方。tap 更新合并后即可使用以下命令。

```sh
brew install aalsanie/tap/shamash
shamash version
```

升级时，运行 `brew update` 和 `brew upgrade shamash`。

## Bash / PowerShell

需要 Java 17 或更高版本。在本地 Shamash 仓库中运行安装脚本，它会下载指定版本、校验 SHA-256，并输出启动程序路径。以下示例使用 1.0.0。

```bash
bash scripts/install-shamash.sh 1.0.0
```

```powershell
.\scripts\install-shamash.ps1 -Version 1.0.0
```

在待检查的 JVM 项目目录中运行启动程序，或将其 `bin` 目录加入 `PATH`。先构建项目，再运行 `shamash scan`。可通过 `shamash scan --help` 查看选项。

如需手动安装，请从[同一发行版本](https://github.com/aalsanie/shamash/releases)下载 ZIP 和 `SHA256SUMS.txt`。解压前，将 ZIP 的 SHA-256 与对应文件名的记录进行核对。Linux 使用 `sha256sum`，macOS 使用 `shasum -a 256`，PowerShell 使用 `Get-FileHash -Algorithm SHA256`。

[IntelliJ、团队规则与 CI](./README.zh-CN.md)
