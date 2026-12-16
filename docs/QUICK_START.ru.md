[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# Установка Shamash CLI

## Homebrew в macOS или Linux

Distroplane подготавливает формулу Shamash 1.0.0 для tap проекта. Команда станет доступна после принятия обновления в tap.

```sh
brew install aalsanie/tap/shamash
shamash version
```

Для обновления выполните `brew update` и `brew upgrade shamash`.

## Bash / PowerShell

Требуется Java 17 или новее. Из локальной копии репозитория запустите установщик. Он скачает выбранный выпуск, проверит SHA-256 и выведет путь к программе. В примере используется версия 1.0.0.

```bash
bash scripts/install-shamash.sh 1.0.0
```

```powershell
.\scripts\install-shamash.ps1 -Version 1.0.0
```

Запустите программу из каталога JVM-проекта или добавьте каталог `bin` в `PATH`. Соберите проект, выполните `shamash scan`. Список параметров доступен по команде `shamash scan --help`.

Для ручной установки скачайте ZIP и `SHA256SUMS.txt` из [одного выпуска](https://github.com/aalsanie/shamash/releases). Перед распаковкой сравните SHA-256 с записью для точного имени архива. Используйте `sha256sum` в Linux, `shasum -a 256` в macOS или `Get-FileHash -Algorithm SHA256` в PowerShell.

[IntelliJ, правила команды и CI](./README.ru.md)
