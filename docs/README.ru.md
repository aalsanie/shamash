[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

Опишите, какие части JVM-приложения могут зависеть друг от друга. Назначьте классам архитектурные роли, задайте допустимые зависимости и проверяйте их при каждой сборке. В IntelliJ можно изучать связи между пакетами и переходить от цикла к строкам Java или Kotlin, которые его образуют.

## Быстрый старт

Установите Shamash 1.0.0 через Homebrew в macOS или Linux. Homebrew также установит Java 17. Для Windows используйте установщик PowerShell или ZIP-архив. [Установка](./QUICK_START.ru.md).

```sh
brew install aalsanie/tap/shamash
```

В каталоге JVM-проекта скомпилируйте код и запустите проверку. Для Maven замените `./gradlew classes` на `./mvnw compile`.

```sh
./gradlew classes
shamash init
shamash validate
shamash scan
```

`init` создаёт `shamash/configs/asm.yml` с правилом для циклов между пакетами. `validate` проверяет конфигурацию, а `scan` применяет её к скомпилированным классам. Чтобы изучить проект без конфигурации, соберите его и выполните `shamash scan`.

## Пример архитектурной границы

Предположим, `OrderPolicy` из `orders.domain` обращается к `JdbcOrders` из `orders.storage`. Код компилируется, но доменная логика зависит от реализации хранилища. Политика в примере назначает роли `domain` и `storage` по сегменту имени пакета и запрещает такую зависимость.

```yaml
params:
  direction: direct
  forbidden: { domain: [storage] }
```

Выполните `shamash scan --config путь/к/domain-boundary.yml`. Уберите зависимость и пересоберите проект, чтобы подтвердить исправление. [Полная конфигурация](./asm/domain-boundary.yml).

## Возможности

- **Роли и границы.** Назначайте роли по пакету, суффиксу имени класса или аннотации. Разрешайте и запрещайте прямые и транзитивные зависимости. [Примеры правил](./asm/schema/v1/examples/).
- **Связность и API.** Исследуйте циклы, входящие и исходящие зависимости, узлы с высокой связностью. Ограничивайте публичный API, зависимости между JAR и допустимые источники классов.
- **Постепенное внедрение.** Изучите существующие нарушения перед вызовом `shamash baseline create`. Сохраните базовую линию вместе с политикой. Для отдельных случаев задайте исключения.
- **Собственные правила.** Добавьте исполняемое правило и проверку его параметров в реестр команды. Распространяйте его как JAR и выбирайте через `--registry`. [Пример реестра](./REGISTRY_GUIDE.ru.md).
- **Отчёты и библиотеки.** Создавайте отчёты в HTML, SARIF, JSON или XML. Через `shamash-asm-core` можно получать данные о классах и проверять правила из Java и Kotlin. [Примеры отчётов](./reports_samples/reports/asm/) · [Пример на Java](../verification/consumers/maven-java/src/main/java/shamash/verification/JavaSmoke.java).

## Интеграции

**IntelliJ IDEA.** Откройте **Tools → Shamash** и нажмите **Analyze project**. **Findings** объясняет циклы и открывает ссылки в редакторе. **Explore** показывает связи между пакетами. Для анализа исходного кода не нужна сборка или YAML. [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/29504-shamash).

**Gradle / Maven.** Плагин Gradle для Shamash 1.0.0 публикуется в Gradle Plugin Portal, а плагин Maven — в Maven Central. Оба применяют одну и ту же политику при `./gradlew check` и `./mvnw verify`. [Настройка Gradle и Maven](./build-plugins.md).

**GitHub Actions.** Настройте Java, скомпилируйте проект и укажите в CI явный путь к политике.

```yaml
- run: ./gradlew classes
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
    fail-on: ERROR
```

[AGPL-3.0-only](../LICENSE) · [IntelliJ Apache-2.0](../shamash-intellij-plugin/LICENSE) · [Third-party notices](../THIRD_PARTY_NOTICES.md) · [Changelog](../CHANGELOG.md)
