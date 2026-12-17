[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# Установка Shamash CLI

## macOS или Linux с Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

Homebrew установит Java. Для обновления Shamash выполните `brew update` и `brew upgrade shamash`.

## Windows или установка из архива

1. Установите Java 17 или новее. Скачайте ZIP-архив CLI со [страницы выпусков Shamash](https://github.com/aalsanie/shamash/releases). Для версии 1.0.0 выберите `shamash-cli-1.0.0.zip`.
2. Распакуйте ZIP и добавьте каталог `bin` в пользовательскую переменную `PATH`.
3. Откройте новый терминал и выполните `shamash version`. Для версии 1.0.0 команда выведет `shamash-cli 1.0.0`.

Чтобы проверить архив, сравните его SHA-256 со значением в файле `SHA256SUMS.txt` из того же выпуска.

В PowerShell из корня проекта выполните `.\gradlew.bat classes` или `.\mvnw.cmd compile`, затем `shamash scan`. С плагином Gradle или Maven проверка запускается при сборке. [Быстрый старт](./README.ru.md#быстрый-старт) · [Gradle и Maven](./build-plugins.md).
