<p align="center"><img src="../assets/shamash_logo.png" alt="Shamash" width="140"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

**Контролируйте соблюдение архитектурных правил в проектах на Java и Kotlin. Создайте базовую линию для существующего кода, затем блокируйте новые нарушения.**

Shamash проверяет скомпилированные классы по правилам, которые вы храните в одном YAML-файле: какие слои могут зависеть от каких, отсутствие циклов между пакетами, ограничения на связанность и публичный API. Одна команда принимает нарушения, которые уже есть в кодовой базе, поэтому сборка падает только из-за новых. Shamash запускается из командной строки, Gradle, Maven и GitHub Actions, а писать архитектурные тесты не нужно.

## Первое сканирование

В macOS или Linux установите CLI через Homebrew. Для Windows или установки из ZIP-архива см. страницу [Установка CLI](./QUICK_START.ru.md).

```sh
brew install aalsanie/tap/shamash
```

Скомпилируйте проект, затем просканируйте его из корня проекта. Для Maven компилируйте командой `./mvnw compile`.

```sh
./gradlew classes
shamash scan
```

```text
Shamash - discovery scan
Report-only mode. No project files were changed.

Shamash found 2 architecture issues

ERROR   graph.noCycles
        Cycle detected at granularity 'package': orders.domain -> orders.storage -> orders.domain
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy

ERROR   graph.noCycles
        Cycle detected at granularity 'package': orders.storage -> orders.domain -> orders.storage
        build/classes/java/main/orders/storage/JdbcOrders.class :: orders.storage.JdbcOrders

4 classes scanned
2 errors, 0 warnings, 0 info
```

Цикл состоит из двух зависимостей, и каждая показана у класса, который её создаёт. Чтобы разорвать цикл, достаточно убрать любую из них.

Без файла политики `scan` только выводит отчёт. Команда ничего не записывает в проект и завершается с кодом `0`.

## Сделайте проверку обязательной

```sh
shamash init
shamash scan
```

`init` записывает политику `shamash/configs/asm.yml` с одним правилом: между пакетами не должно быть циклов. Когда политика есть, `scan` завершается с кодом `4`, если нарушение достигает порога, при котором проверка не проходит. Порог равен `ERROR`, если не передан параметр `--fail-on`.

## Примените к существующему коду

Кодовая база, которая росла годами, редко проходит проверку с первого дня. Примите нарушения, которые есть в ней сейчас, и проверка будет падать только на новых.

```sh
shamash baseline create
```

```text
Analyzed 4 classes.

Existing architecture debt:
  2 errors
  0 warnings
  0 info

Baseline created:
  /work/orders/.shamash/baseline/asm-baseline.json

Config baseline mode: VERIFY
Future scans will report only new violations relative to this baseline.
Commit the config and baseline together.
```

| Путь | Добавлять в репозиторий? |
| --- | --- |
| `shamash/configs/asm.yml` | Да. Это ваша политика. |
| `.shamash/baseline/asm-baseline.json` | Да. В нём перечислены принятые нарушения. |
| `.shamash/out/` | Нет. Здесь хранятся отчёты последнего сканирования. Добавьте этот каталог в `.gitignore`. |

Когда вы исправите принятые нарушения или добавите правило и захотите принять то, что оно находит сегодня, запишите базовую линию заново командой `shamash baseline create --force`.

## Добавьте своё правило

Предположим, что домен не должен зависеть от кода хранилища. В `shamash/configs/asm.yml` замените `roles: {}` на два слоя:

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

Затем добавьте правило в список `rules`:

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

Снова выполните `shamash scan`:

```text
Shamash found 1 architecture issue

ERROR   arch.forbiddenRoleDependencies
        Forbidden role dependency observed: 'domain' -> 'storage'. orders.domain.OrderPolicy depends on orders.storage.JdbcOrders.
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy

4 classes scanned
1 errors, 0 warnings, 0 info
2 findings accepted by the baseline
```

Цикл из базовой линии остаётся принятым. Из-за нового нарушения проверка не проходит, пока вы не уберёте зависимость или не примете это нарушение в базовую линию.

[Все встроенные правила](./rules.md) · [Справочник по файлу политики](./configuration.md)

## Запускайте при каждой сборке

**Gradle.** Добавьте плагин в JVM-модуль.

```kotlin
plugins {
    id("io.github.aalsanie.shamash") version "1.0.0"
}
```

```sh
./gradlew shamashInit       # один раз: записывает shamash/configs/asm.yml
./gradlew shamashBaseline   # необязательно: принимает нарушения, которые есть сейчас
./gradlew check             # запускает проверку архитектуры вместе с остальными проверками
```

**Maven.** Добавьте плагин в `<build><plugins>` модуля.

```xml
<plugin>
  <groupId>io.github.aalsanie</groupId>
  <artifactId>shamash-maven-plugin</artifactId>
  <version>1.0.0</version>
  <executions>
    <execution><goals><goal>check</goal></goals></execution>
  </executions>
</plugin>
```

```sh
./mvnw shamash:init               # один раз: записывает shamash/configs/asm.yml
./mvnw compile shamash:baseline   # необязательно: принимает нарушения, которые есть сейчас
./mvnw verify                     # запускает проверку архитектуры
```

**GitHub Actions.** Добавьте этот шаг после шага, который компилирует проект. В сводке задания показаны нарушения и команда для их воспроизведения.

```yaml
- uses: aalsanie/shamash@v1.0.0
```

[Настройка плагинов сборки](./build-plugins.md) · [Справочник по CLI и GitHub Action](./cli.md)

## Что дальше

| Задача | Где читать |
| --- | --- |
| Выбрать из 18 встроенных правил: слои, пакеты, циклы, связанность, публичный API, происхождение классов из JAR | [Правила](./rules.md) |
| Описать роли, исключения и отчёты в файле политики | [Файл политики](./configuration.md) |
| Найти команду, параметр или код завершения | [CLI](./cli.md) |
| Написать правило на Java или Kotlin и использовать его в разных репозиториях | [Собственные правила](./REGISTRY_GUIDE.ru.md) |
| Запускать проверки из своего JVM-кода с помощью `shamash-asm-core` | [JVM API](./asm/README.md#use-the-jvm-api) |
| Посмотреть нарушения в проекте, который намеренно нарушает правила | [Пример проекта](./asm/pit-violation/README.md) · [Примеры отчётов](./reports_samples/reports/asm/) |

## Плагин для IntelliJ IDEA

Плагин позволяет изучить зависимости в исходном коде ещё до компиляции. Установите Shamash через **Settings → Plugins**, откройте **Tools → Shamash** в импортированном JVM-проекте и выберите **Analyze project**. В **Explore** видны зависимости между пакетами. В **Findings** выберите цикл, затем ссылку и нажмите **Open source**. [Плагин IntelliJ](https://plugins.jetbrains.com/plugin/29504-shamash) · [Работа с плагином V1](./intellij-migration.md)

---

Ядро, CLI и плагины сборки распространяются по лицензии AGPL-3.0-only. Исходный код плагина IntelliJ распространяется по лицензии Apache-2.0, а в состав плагина входят библиотеки ядра под AGPL. [Лицензии](../LICENSE) · [Лицензия плагина](../shamash-intellij-plugin/LICENSE) · [Сторонние компоненты](../THIRD_PARTY_NOTICES.md).

[История изменений](../CHANGELOG.md) · [Участие в разработке](../CONTRIBUTING.md) · [Безопасность](../SECURITY.md)
