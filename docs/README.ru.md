[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

Shamash проверяет правила архитектуры, которые вы задаёте для проекта на Java или Kotlin. Можно запретить зависимости доменной модели от кода базы данных и выявлять циклы между пакетами. Одни и те же правила действуют при запуске из CLI, Gradle, Maven или CI.

## Быстрый старт

В macOS или Linux установите CLI через Homebrew. Для Windows и установки из ZIP-архива см. [инструкцию по установке](./QUICK_START.ru.md).

```sh
brew install aalsanie/tap/shamash
```

Выполните команды из корня проекта. Для Maven замените `./gradlew classes` на `./mvnw compile`. Если в проекте уже настроены правила Shamash, пропустите `shamash init`.

```sh
./gradlew classes
shamash init
shamash scan
```

Со стартовыми правилами проверка завершается ошибкой, если найдёт цикл между пакетами. Добавьте `shamash/configs/asm.yml` в репозиторий, чтобы вся команда использовала одни правила. Чтобы сначала изучить зависимости в собранном проекте, выполните `shamash scan` до `shamash init`.

## Проверка границы между слоями

Предположим, что `orders.domain.OrderPolicy` использует `orders.storage.JdbcOrders`. Сохраните [пример правил](./asm/domain-boundary.yml) под именем `domain-boundary.yml` в корне проекта. По имени пакета классам назначаются роли `domain` и `storage`. Правило запрещает доменному слою зависеть от хранилища.

```sh
shamash scan --config domain-boundary.yml
```

Shamash укажет класс `orders.domain.OrderPolicy`, в котором возникает зависимость, и вернёт код `4`. Измените зависимость, пересоберите проект и повторите проверку.

## Проверка при сборке

- Gradle. Подключите `io.github.aalsanie.shamash`, один раз выполните `./gradlew shamashInit`, затем запускайте `./gradlew check`. [Настройка Gradle](./build-plugins.md#gradle)
- Maven. Добавьте `io.github.aalsanie:shamash-maven-plugin`, один раз выполните `./mvnw shamash:init`, затем запускайте `./mvnw verify`. [Настройка Maven](./build-plugins.md#maven)

В GitHub Actions добавьте этот шаг после настройки Java и компиляции проекта. В сводке задания появится команда для воспроизведения ошибки.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

## Что можно проверить

- Назначайте роли по пакету, имени класса или аннотации. Ограничивайте прямые и транзитивные зависимости, связность классов, публичный API и использование JAR. [Примеры правил](./asm/schema/v1/examples/)
- В существующем проекте разберите текущие нарушения, затем зафиксируйте принятые командой случаи с помощью `shamash baseline create`. Добавьте базовую линию и правила в репозиторий, чтобы отслеживать новые нарушения.
- Соберите собственные правила в общий реестр и выбирайте его через `--registry`. [Пример своего правила](./REGISTRY_GUIDE.ru.md)
- Экспортируйте отчёты в HTML, SARIF, JSON или XML. Со стартовой конфигурацией выполните `shamash scan --export-facts`, затем откройте данные командой `shamash facts --path .shamash/out/asm/facts.jsonl.gz`. Библиотека `shamash-asm-core` позволяет выполнять правила и читать результаты из Java или Kotlin. [Примеры отчётов](./reports_samples/reports/asm/) · [Пример работы с API на Java](./asm/README.md#use-the-jvm-api)

## Просмотр зависимостей в IntelliJ IDEA

Чтобы изучить зависимости в исходном коде до сборки, установите Shamash через **Settings → Plugins**. Откройте импортированный JVM-проект, выберите **Tools → Shamash** и нажмите **Analyze project**. В **Explore** видны зависимости между пакетами. Чтобы изучить цикл в **Findings**, выберите ссылку и нажмите **Open source**. [Плагин IntelliJ](https://plugins.jetbrains.com/plugin/29504-shamash).

---

[AGPL-3.0-only](../LICENSE) · [Исходный код плагина IntelliJ (Apache-2.0)](../shamash-intellij-plugin/LICENSE) · [Сторонние компоненты](../THIRD_PARTY_NOTICES.md) · [История изменений](../CHANGELOG.md)
