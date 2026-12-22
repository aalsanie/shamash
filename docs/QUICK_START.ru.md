[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# Установка Shamash CLI

| Ваша система | Установка | Java |
| --- | --- | --- |
| macOS или Linux | [Homebrew](#macos-или-linux-с-homebrew) | Устанавливает Homebrew |
| Windows | [ZIP со своей средой выполнения](#windows) | Не нужна |
| Любая система | [ZIP для Java](#любая-система-с-java) | Java 17 или новее |

Собираете проект с помощью Gradle или Maven? CLI можно не устанавливать: [плагины сборки](./build-plugins.md) запускают ту же проверку из вашей сборки.

## macOS или Linux с Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

Homebrew устанавливает Java. Чтобы позже обновить Shamash, выполните `brew update` и `brew upgrade shamash`.

## Windows

1. Скачайте `shamash-cli-1.0.0-windows-x64.zip` со [страницы выпусков Shamash](https://github.com/aalsanie/shamash/releases).
2. Распакуйте архив в отдельную папку, например `C:\Tools\shamash`.
3. Добавьте эту папку в пользовательскую переменную `PATH`.
4. Откройте новый терминал и выполните `shamash version`. Для версии 1.0.0 команда выведет `shamash-cli 1.0.0`.

Пакет предназначен для 64-разрядной Windows и содержит нужную ему среду выполнения Java. Он выполняет встроенные правила; чтобы загрузить [собственные правила](./REGISTRY_GUIDE.ru.md), используйте ZIP для Java или плагин сборки.

## Любая система с Java

1. Установите Java 17 или новее.
2. Скачайте `shamash-cli-1.0.0.zip` со [страницы выпусков Shamash](https://github.com/aalsanie/shamash/releases).
3. Распакуйте архив и добавьте его каталог `bin` в пользовательскую переменную `PATH`.
4. Откройте новый терминал и выполните `shamash version`.

## Проверьте скачанный архив

Сравните SHA-256 ZIP-архива с его записью в файле `SHA256SUMS.txt` того же выпуска.

## Быстрый старт

Из корня проекта скомпилируйте его и просканируйте:

```sh
./gradlew classes    # для Maven: ./mvnw compile
shamash scan
```

В PowerShell компилируйте командой `.\gradlew.bat classes` или `.\mvnw.cmd compile`.

Без файла политики проверка только сообщает о нарушениях. [Сделать проверку обязательной](./README.ru.md#сделайте-проверку-обязательной) · [Принять существующие нарушения](./README.ru.md#существующие-нарушения) · [Все команды](./cli.md)
