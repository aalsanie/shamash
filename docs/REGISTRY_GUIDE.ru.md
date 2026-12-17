[English](../REGISTRY_GUIDE.md) · [Español](./REGISTRY_GUIDE.es.md) · [简体中文](./REGISTRY_GUIDE.zh-CN.md) · [Português (Brasil)](./REGISTRY_GUIDE.pt-BR.md) · [Русский](./REGISTRY_GUIDE.ru.md)

# Разработка собственных архитектурных правил

Политика назначает роли и включает правила. Реестр предоставляет исполняемые реализации и проверяет параметры правил. По умолчанию CLI использует реестр `default`.

Пример на Java добавляет `team.noEntryPoints` к встроенным правилам. Он читает данные байткода и находит классы с методом `main` среди классов указанной роли. Из корня Shamash соберите и установите провайдер с помощью Java 17 и Maven.

```sh
mvn -f examples/team-rules/pom.xml install
```

[Реализация на Java](../examples/team-rules/src/main/java/example/shamash/TeamRegistry.java) · [Регистрация провайдера](../examples/team-rules/src/main/resources/META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider).

Возьмите политику для доменного слоя и добавьте этот элемент в список `rules`. При валидации проверяется, что `domain` объявлен в `roles`. [Политика домена](./asm/domain-boundary.yml).

```yaml
  - type: team
    name: noEntryPoints
    roles: null
    enabled: true
    severity: ERROR
    params: { role: domain }
```

В Gradle добавьте JAR в `shamashRules`. В Maven укажите его в зависимостях плагина и выберите реестр `team`. [Настройка Gradle и Maven](./build-plugins.md).

Для отдельного CLI задайте в `SHAMASH_HOME` путь к каталогу дистрибутива с подкаталогом `lib`, а в `TEAM_RULES` — полный путь к JAR провайдера. Выполните команды в корне собранного проекта.

```sh
team_shamash() { java -cp "$SHAMASH_HOME/lib/*:$TEAM_RULES" io.shamash.cli.MainKt "$@"; }
team_shamash registry list
team_shamash validate --config architecture/policy.yml --registry team
team_shamash scan --config architecture/policy.yml --registry team
```

В PowerShell разделяйте элементы classpath символом `;`. Если реестр отсутствует в списке, проверьте путь к JAR и запись в `META-INF/services`. Для сборки провайдера используйте ту же версию `shamash-asm-core`, что и в CLI. [Пример для PowerShell](../REGISTRY_GUIDE.md#load-the-provider).
