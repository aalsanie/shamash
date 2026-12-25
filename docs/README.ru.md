<p align="center"><img src="../assets/shamash_logo.png" alt="Shamash" width="96"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

Shamash останавливает сборку, когда код на Java или Kotlin нарушает архитектурное правило, заданное вашей командой. Правила описываются в одном YAML-файле, без тестового кода. [Базовая линия](#существующие-нарушения) принимает уже существующие нарушения, поэтому сборку останавливают только новые.

Правила, которые обычно задаёт команда:

- Доменный слой не зависит от кода хранилища и веб-кода.
- Контроллеры не обращаются к репозиториям напрямую.
- В доменном слое нет аннотаций Spring и JPA.
- Пакеты не образуют циклических зависимостей.

Каждое занимает несколько строк YAML и основано на одном из [18 настраиваемых правил](./rules.md). Если ни одно не подходит, [напишите своё](./REGISTRY_GUIDE.ru.md) на Java или Kotlin. Один и тот же файл используется в Gradle, Maven, GitHub Actions и CLI.

## Быстрый старт

Для работы с [плагинами Gradle и Maven](#сборка-и-ci) отдельно устанавливать CLI не нужно.

В macOS и Linux установите CLI через Homebrew. [Установка в Windows и из ZIP-архива](./QUICK_START.ru.md)

```sh
brew install aalsanie/tap/shamash
```

Shamash читает скомпилированные классы. Из корня проекта выполните `./gradlew classes` или `./mvnw compile`, затем запустите проверку.

```sh
shamash scan
```

Без файла политики Shamash показывает циклы между пакетами, крупные классы и пакеты с большим числом зависимостей. В этом режиме завершённая проверка возвращает код `0` и не записывает файлы.

<details>
<summary>Пример вывода · Один цикл, два нарушения</summary>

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

2 classes scanned
2 errors, 0 warnings, 0 info
```

`OrderPolicy` использует `JdbcOrders`, а `JdbcOrders` использует `OrderPolicy`. Каждое направление зависимости считается отдельным нарушением. Чтобы разорвать цикл, достаточно удалить одну из зависимостей.

</details>

## Сделайте проверку обязательной

Начальная политика запрещает циклы между пакетами. Команда `shamash init` создаёт её в `shamash/configs/asm.yml`. Если у вас уже есть политика, пропустите этот шаг.

```sh
shamash init
shamash scan
```

Теперь при обнаружении цикла между пакетами проверка завершится с кодом `4`. По умолчанию порог срабатывания — `ERROR`. Его можно изменить параметром [`--fail-on`](./cli.md#options).

## Существующие нарушения

Прежде чем создавать базовую линию, просмотрите результаты. При создании базовой линии вы принимаете **все текущие нарушения**.

```sh
shamash baseline create
```

<details>
<summary>Пример вывода · Создание базовой линии и повторная проверка</summary>

```text
Analyzed 2 classes.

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

```sh
shamash scan
```

```text
No new findings from the rules evaluated against the scanned classes.
2 classes scanned
0 errors, 0 warnings, 0 info
2 findings accepted by the baseline
Reports: /work/orders/.shamash/out/asm
Check complete: the configured --fail-on ERROR threshold was not reached.
```

</details>

Добавьте `.shamash/baseline/asm-baseline.json` и файл политики в один коммит. Включите `.shamash/out/` в `.gitignore`, чтобы исключить сгенерированные отчёты.

После исправлений заново скомпилируйте проект и выполните [`shamash baseline prune`](./cli.md#baseline-prune). Команда удаляет записи об устранённых нарушениях, не принимая новые.

## Зависимости между пакетами

Чтобы доменный слой не зависел от кода хранилища, назначьте пакетам **роли** и запретите зависимость `domain → storage`. [Полный файл политики в YAML](./asm/domain-boundary.yml)

<details>
<summary>Пример правила и вывода · OrderPolicy зависит от JdbcOrders</summary>

В начальной политике замените `roles: {}` определениями ролей ниже. Они подходят, например, для пакетов `orders.domain` и `orders.storage`.

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

Добавьте эту запись в конец списка `rules`.

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

Снова выполните `shamash scan`. Даже если базовая линия уже учитывает цикл из примера, новое правило выявит прямую зависимость.

```text
Shamash found 1 architecture issue

ERROR   arch.forbiddenRoleDependencies
        Forbidden role dependency observed: 'domain' -> 'storage'. orders.domain.OrderPolicy depends on orders.storage.JdbcOrders.
        build/classes/java/main/orders/domain/OrderPolicy.class :: orders.domain.OrderPolicy
        Check the allowed direction between these roles. Could the caller depend on an interface instead?

2 classes scanned
1 error, 0 warnings, 0 info
2 findings accepted by the baseline
Reports: /work/orders/.shamash/out/asm
Check failed (exit 4): findings reached --fail-on ERROR.
Review the findings, make the intended changes, then rerun: shamash scan
```

</details>

## Сборка и CI

Добавьте файл политики в репозиторий, чтобы CLI, плагины сборки и GitHub Action использовали одни и те же правила. Для плагинов нужен JDK 17 или новее. [Настройка многомодульных проектов](./build-plugins.md#multi-module-projects)

<details>
<summary>Gradle · ./gradlew check</summary>

Добавьте эту строку в блок `plugins` файла `build.gradle.kts` модуля. Сохраните плагин Java или Kotlin/JVM и убедитесь, что в списке репозиториев зависимостей есть `mavenCentral()`.

```kotlin
id("io.github.aalsanie.shamash") version "1.0.0"
```

Пропустите первую команду, если у модуля уже есть политика.

```sh
./gradlew shamashInit
./gradlew check
```

Чтобы после проверки принять все текущие нарушения, выполните `./gradlew shamashBaseline`.

</details>

<details>
<summary>Maven · ./mvnw verify</summary>

Добавьте плагин в раздел `<build><plugins>` файла `pom.xml` модуля.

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

Пропустите первую команду, если у модуля уже есть политика.

```sh
./mvnw shamash:init
./mvnw verify
```

Чтобы после проверки принять все текущие нарушения, выполните `./mvnw compile shamash:baseline`.

</details>

<details>
<summary>GitHub Actions · Проверка скомпилированного проекта</summary>

Добавьте этот шаг после компиляции. По умолчанию [GitHub Action](./cli.md#github-actions) требует файл политики. Результаты проверки появятся в сводке задания.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

</details>

## Справочник

| Задача | Руководство |
| --- | --- |
| Проверить слои, связанность, публичные API и зависимости между JAR-файлами | [18 встроенных правил](./rules.md) |
| Настроить роли, исключения и базовую линию | [Файл политики](./configuration.md) |
| Написать правило на Java или Kotlin и использовать его в нескольких проектах | [Собственные правила и реестры](./REGISTRY_GUIDE.ru.md) |
| Проследить зависимости и выгрузить данные в HTML, JSON, SARIF или XML | [Зависимости между классами](./cli.md#facts) · [Отчёты](./configuration.md#export) |
| Найти команды, параметры и коды выхода | [CLI](./cli.md) |
| Запустить проверку из приложения на JVM | [API для JVM](./asm/README.md#use-the-jvm-api) |
| Посмотреть, как правила работают в проекте на Java | [Пример проекта](./asm/pit-violation/README.md) · [Примеры отчётов](./reports_samples/reports/asm/) |

## IntelliJ IDEA

[Плагин IntelliJ](https://plugins.jetbrains.com/plugin/29504-shamash) анализирует исходный код без сборки. Откройте **Tools → Shamash** и выберите **Analyze project**. В разделе **Explore** видны зависимости между пакетами. В разделе **Findings** выберите цикл и ссылку, затем нажмите **Open source**. [Руководство по плагину](./intellij-migration.md)

---

Ядро, CLI и плагины сборки распространяются по лицензии AGPL-3.0-only. Исходный код плагина IntelliJ распространяется по лицензии Apache-2.0, а в состав плагина входят библиотеки ядра под AGPL. [Лицензии](../LICENSE) · [Лицензия плагина](../shamash-intellij-plugin/LICENSE) · [Сторонние компоненты](../THIRD_PARTY_NOTICES.md).

[История изменений](../CHANGELOG.md) · [Участие в разработке](../CONTRIBUTING.md) · [Безопасность](../SECURITY.md)
