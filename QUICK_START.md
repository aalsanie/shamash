[English](./QUICK_START.md) · [Español](./docs/QUICK_START.es.md) · [简体中文](./docs/QUICK_START.zh-CN.md) · [Português (Brasil)](./docs/QUICK_START.pt-BR.md) · [Русский](./docs/QUICK_START.ru.md)

# Install the Shamash CLI

Choose Homebrew, a platform installer or the release ZIP. The version command should print `shamash-cli 1.0.0`. The [README quick start](./README.md#quick-start) takes you from compiled code to an architecture check.

## Homebrew on macOS or Linux

Distroplane publishes the Shamash 1.0.0 formula to the project’s Homebrew tap. Once the V1 tap update is merged, Homebrew downloads the release archive, verifies its digest and supplies Java 17.

```sh
brew install aalsanie/tap/shamash
shamash version
```

For a later release, run `brew update` and `brew upgrade shamash`.

## Shell or PowerShell

Use Java 17 or later. From the Shamash checkout, run the installer for your platform. It verifies the checksum and prints the launcher's full path. The examples add its directory to the current terminal's `PATH`.

```sh
launcher="$(bash scripts/install-shamash.sh 1.0.0)"
export PATH="$(dirname "$launcher"):$PATH"
shamash version
```

```powershell
$launcher = .\scripts\install-shamash.ps1 -Version 1.0.0
$env:Path = (Split-Path $launcher) + [IO.Path]::PathSeparator + $env:Path
shamash version
```

The shell installer uses Bash, curl and Python 3. To keep the command available in future terminals, add that same `bin` directory to your user `PATH`.

## Download a ZIP

Download `shamash-cli-<version>.zip` and `SHA256SUMS.txt` from the same release. Compare the archive's digest with the line for its exact filename, extract the ZIP, and add the extracted `bin` directory to `PATH`. Use `sha256sum` on Linux, `shasum -a 256` on macOS, or `Get-FileHash -Algorithm SHA256` in PowerShell. [Shamash releases](https://github.com/aalsanie/shamash/releases).

To run Shamash through an existing build, use the Gradle or Maven plugin. Both resolve their own runtime. [Build plugin setup](./docs/build-plugins.md).
