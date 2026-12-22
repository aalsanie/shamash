<p align="center"><img src="../assets/shamash_logo.png" alt="Shamash" width="140"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

**Shamash проверяет соблюдение архитектурных правил в проектах Java и Kotlin.**

Задайте разрешённые зависимости между слоями, исключите циклы, ограничьте связанность и размер публичного API. Храните правила в YAML и проверяйте скомпилированные классы через CLI, Gradle, Maven или GitHub Actions.

В существующем проекте сохраните принятые нарушения в базовой линии. Чтобы использовать свои правила на Java или Kotlin в нескольких проектах, создайте [собственный реестр](../REGISTRY_GUIDE.md).

## Быстрый старт

Уже используете Gradle или Maven? [Подключите плагин](./build-plugins.md) без установки CLI.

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

Shamash reported 2 findings

ERROR   graph.noCycles
        1 dependency cycle (2 findings)
        orders.domain -> orders.storage -> orders.domain
        orders.domain -> orders.storage  build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
        orders.storage -> orders.domain  build/classes/java/main/orders/storage/JdbcOrders.class :: orders.storage.JdbcOrders
        Trace the return path. Look for a dependency you can remove or invert.

4 classes scanned
2 errors, 0 warnings, 0 info
```

Оба сообщения относятся к одному циклу. В каждом указан класс, создающий зависимость. Удаление любой из двух зависимостей разрывает цикл.

Без файла политики `scan` только выводит отчёт. Команда ничего не записывает в проект и завершается с кодом `0`.

## Сделайте проверку обязательной

```sh
shamash init
shamash scan
```

`init` записывает политику `shamash/configs/asm.yml` с одним правилом: между пакетами не должно быть циклов. Когда политика есть, `scan` завершается с кодом `4`, если нарушение достигает порога, при котором проверка не проходит. Порог равен `ERROR`, если не передан параметр `--fail-on`.

## Примените к существующему коду

Создавайте базовую линию, только если готовы принять **все** текущие нарушения. Принятое превышение лимита, например класс со слишком большим числом методов, снова появится в отчёте, только если показатель вырастет.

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
Future scans will report findings that do not match this baseline.
Commit the config and baseline together.
```

| Путь | Добавлять в репозиторий? |
| --- | --- |
| `shamash/configs/asm.yml` | Да. Это ваша политика. |
| `.shamash/baseline/asm-baseline.json` | Да. В нём перечислены принятые нарушения. |
| `.shamash/out/` | Нет. Здесь хранятся отчёты последнего сканирования. Добавьте этот каталог в `.gitignore`. |

После исправлений выполните `shamash baseline prune`. Команда удалит устранённые нарушения из базовой линии, а новые останутся видны. Используйте `shamash baseline create --force`, только если хотите принять **все** текущие нарушения.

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
        Check the allowed direction between these roles. Could the caller depend on an interface instead?

4 classes scanned
1 error, 0 warnings, 0 info
2 findings accepted by the baseline
```

Цикл из базовой линии остаётся принятым. Из-за нового нарушения проверка не проходит, пока вы не уберёте зависимость или не примете это нарушение в базовую линию.

[Все встроенные правила](./rules.md) · [Справочник по файлу политики](./configuration.md)

## Запускайте при каждой сборке

Выберите систему сборки проекта. Если правила уже настроены, пропустите `shamashInit` или `shamash:init`.

**Gradle** — Оставьте плагин Java или Kotlin/JVM и добавьте Maven Central в репозитории зависимостей.

```kotlin
plugins {
    java
    id("io.github.aalsanie.shamash") version "1.0.0"
}
repositories { mavenCentral() }
```

```sh
./gradlew shamashInit
./gradlew check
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
./mvnw shamash:init
./mvnw verify
```

Проверив результаты, вы можете принять все текущие нарушения командой `./gradlew shamashBaseline` или `./mvnw compile shamash:baseline`.

**GitHub Actions.** Добавьте этот шаг после шага, который компилирует проект. В сводке задания показаны нарушения и команда для их воспроизведения.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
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
