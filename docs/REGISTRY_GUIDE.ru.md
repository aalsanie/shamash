[English](../REGISTRY_GUIDE.md) · [Español](./REGISTRY_GUIDE.es.md) · [简体中文](./REGISTRY_GUIDE.zh-CN.md) · [Português (Brasil)](./REGISTRY_GUIDE.pt-BR.md) · [Русский](./REGISTRY_GUIDE.ru.md)

# Как поделиться собственным архитектурным правилом

Предположим, что ваша команда не допускает точек входа командной строки в доменных классах. Правило, основанное на именах пакетов, не может определить, есть ли у класса метод `main`. Собственное правило может прочитать факты о скомпилированном классе и назначенную ему роль, а затем описать нарушение в тех же отчётах, что и встроенные правила.

Политика проекта определяет роли и включает правила. **Реестр** предоставляет реализации правил и проверки их параметров. CLI использует встроенный реестр `default`, в котором находятся [18 встроенных правил](./rules.md), если вы не выбрали другой.

## Соберите пример

В рабочей копии репозитория Shamash используйте JDK 17+ и Maven. Пример компилируется с `shamash-asm-core` в области видимости `provided`. В проекте провайдера на Gradle использовалась бы конфигурация `compileOnly`. Версия ядра, с которой собран провайдер, должна совпадать с версией Shamash, которую вы запускаете.

```sh
mvn -f examples/team-rules/pom.xml install
```

Команда создаёт `examples/team-rules/target/team-rules-1.0.0.jar` и устанавливает `example.shamash:team-rules:1.0.0` в локальный репозиторий Maven.

| Часть | Что она делает |
| --- | --- |
| `RuleSpec` | Требует, чтобы роль из `params.role` существовала в политике. Об опечатке сообщается при валидации. |
| `Rule` | Читает `FactIndex`, находит в выбранной роли классы с методом main и возвращает нарушения с указанием класса и уровня серьёзности. |
| `AsmRuleRegistryProvider` | Даёт реестру имя `team` и добавляет правило и его спецификацию в `DefaultRuleRegistry.create(…)`, сохраняя встроенные правила. Запись Java `ServiceLoader` указывает класс провайдера. |

[Полная реализация на Java](../examples/team-rules/src/main/java/example/shamash/TeamRegistry.java) · [Регистрация провайдера](../examples/team-rules/src/main/resources/META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider) · [Проект Maven](../examples/team-rules/pom.xml).

## Включите правило

Начните с полной политики для домена и хранилища. Добавьте этот элемент в её существующий список `rules`. Здесь `params.role` указывает на роль `domain`, которую политика назначает по пакету. [Политика домена](./asm/domain-boundary.yml).

```yaml
  - type: team
    name: noEntryPoints
    roles: null
    enabled: true
    severity: ERROR
    params: { role: domain }
```

Класс вроде `orders.domain.OrderPolicy` с Java-методом `public static void main(String[] args)` приведёт к срабатыванию правила `team.noEntryPoints`. Перенесите точку входа приложения в код запуска модуля, перекомпилируйте проект и повторите проверку.

## Загрузите провайдер

**Gradle или Maven.** Добавьте провайдер в `shamashRules` в Gradle или в `<dependencies>` плагина Maven, затем выберите реестр `team`. Теперь разработчики и CI могут запускать одну и ту же проверку обычной командой сборки. [Примеры для плагинов сборки](./build-plugins.md#choose-a-policy-or-a-team-registry).

**Отдельный CLI.** Используйте ZIP для Java или установку через Homebrew; пакет для Windows со своей средой выполнения выполняет только встроенные правила. Задайте в `SHAMASH_HOME` каталог, содержащий `lib`, а в `TEAM_RULES` — путь к JAR провайдера. Для Homebrew используйте `SHAMASH_HOME="$(brew --prefix shamash)/libexec"`. Выполняйте команды из скомпилированного проекта; политика при этом сохранена как `architecture/policy.yml`. Остальные JAR, которые нужны вашему правилу, добавьте в тот же classpath.

```sh
SHAMASH_HOME=/absolute/path/to/shamash-1.0.0
TEAM_RULES=/absolute/path/to/team-rules-1.0.0.jar
team_shamash() { java -cp "$SHAMASH_HOME/lib/*:$TEAM_RULES" io.shamash.cli.MainKt "$@"; }
team_shamash registry list
team_shamash validate --config architecture/policy.yml --registry team
team_shamash scan --config architecture/policy.yml --registry team
```

В PowerShell элементы classpath разделяются точкой с запятой. Когда пути заданы, используйте те же подкоманды.

```powershell
$shamashHome = 'C:\tools\shamash-1.0.0'
$teamRules = 'C:\tools\team-rules-1.0.0.jar'
function Invoke-TeamShamash { java -cp "$shamashHome/lib/*;$teamRules" io.shamash.cli.MainKt @args }
Invoke-TeamShamash registry list
Invoke-TeamShamash validate --config architecture/policy.yml --registry team
Invoke-TeamShamash scan --config architecture/policy.yml --registry team
```

Если `registry list` показывает только `default`, проверьте, что JAR находится в classpath этого запуска и содержит регистрацию провайдера. Если валидация отклоняет `params.role`, выберите роль, объявленную в `roles`. При обновлении Shamash пересоберите и протестируйте провайдер.

Чтобы использовать реестр из примера в Kotlin, создайте `ShamashAsmScanRunner(ShamashAsmEngine(registry = TeamRegistry().create()))` и запустите его с политикой вашего проекта. [Использование JVM API](./asm/README.md#use-the-jvm-api).
