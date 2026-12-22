[English](../REGISTRY_GUIDE.md) · [Español](./REGISTRY_GUIDE.es.md) · [简体中文](./REGISTRY_GUIDE.zh-CN.md) · [Português (Brasil)](./REGISTRY_GUIDE.pt-BR.md) · [Русский](./REGISTRY_GUIDE.ru.md)

# Compartir una regla de arquitectura propia

Supón que tu equipo mantiene los puntos de entrada de línea de comandos fuera de las clases de dominio. Una regla basada en nombres de paquete no puede saber si una clase tiene un método `main`. Una regla propia puede leer los hechos de la clase compilada y su rol asignado, y explicar después la infracción en los mismos informes que las reglas integradas.

La política del proyecto define los roles y habilita las reglas. Un **registro** proporciona las implementaciones de las reglas y las comprobaciones de sus parámetros. La CLI usa el registro integrado `default`, que contiene las [18 reglas integradas](./rules.md), salvo que selecciones otro.

## Compilar el ejemplo

Desde la copia local del repositorio de Shamash, usa JDK 17+ y Maven. El ejemplo se compila contra `shamash-asm-core` con el ámbito `provided`. Un proyecto de proveedor con Gradle usaría `compileOnly`. Haz que la versión del núcleo del proveedor coincida con la del entorno de ejecución que uses.

```sh
mvn -f examples/team-rules/pom.xml install
```

Esto genera `examples/team-rules/target/team-rules-1.0.0.jar` e instala `example.shamash:team-rules:1.0.0` en tu repositorio local de Maven.

| Parte | Qué hace |
| --- | --- |
| `RuleSpec` | Exige un `params.role` que exista en la política. Un error tipográfico se notifica durante la validación. |
| `Rule` | Lee `FactIndex`, busca en el rol seleccionado las clases con un método main y devuelve hallazgos que identifican la clase y la severidad. |
| `AsmRuleRegistryProvider` | Da al registro el nombre `team` y añade la regla y su especificación a `DefaultRuleRegistry.create(…)`, conservando las reglas integradas. Una entrada de `ServiceLoader` de Java indica la clase del proveedor. |

[Implementación completa en Java](../examples/team-rules/src/main/java/example/shamash/TeamRegistry.java) · [Registro del proveedor](../examples/team-rules/src/main/resources/META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider) · [Proyecto Maven](../examples/team-rules/pom.xml).

## Habilitar la regla

Parte de la política completa de dominio y almacenamiento. Añade este elemento a su lista `rules` existente. Aquí `params.role` se refiere al rol `domain` que la política asigna por paquete. [Política de dominio](./asm/domain-boundary.yml).

```yaml
  - type: team
    name: noEntryPoints
    roles: null
    enabled: true
    severity: ERROR
    params: { role: domain }
```

Una clase como `orders.domain.OrderPolicy` con un `public static void main(String[] args)` de Java activará `team.noEntryPoints`. Mueve el punto de entrada de la aplicación al código de arranque del módulo, recompila y repite la comprobación.

## Cargar el proveedor

**Gradle o Maven.** Añade el proveedor a `shamashRules` en Gradle o a las `<dependencies>` del complemento de Maven y, después, selecciona el registro `team`. Los desarrolladores y la CI ya pueden ejecutar la misma comprobación con el comando de compilación habitual. [Ejemplos para los complementos de Gradle y Maven](./build-plugins.md#choose-a-policy-or-a-team-registry).

**CLI independiente.** Usa el ZIP para Java o la instalación de Homebrew; el paquete de Windows con su propio entorno de ejecución solo ejecuta las reglas integradas. Asigna a `SHAMASH_HOME` el directorio que contiene `lib` y a `TEAM_RULES` el JAR del proveedor. Con Homebrew usa `SHAMASH_HOME="$(brew --prefix shamash)/libexec"`. Ejecuta los comandos desde tu proyecto compilado, con la política guardada como `architecture/policy.yml`. Añade al mismo classpath cualquier otro JAR que necesite tu regla.

```sh
SHAMASH_HOME=/absolute/path/to/shamash-1.0.0
TEAM_RULES=/absolute/path/to/team-rules-1.0.0.jar
team_shamash() { java -cp "$SHAMASH_HOME/lib/*:$TEAM_RULES" io.shamash.cli.MainKt "$@"; }
team_shamash registry list
team_shamash validate --config architecture/policy.yml --registry team
team_shamash scan --config architecture/policy.yml --registry team
```

PowerShell usa un punto y coma entre las entradas del classpath. Con las rutas definidas, usa los mismos subcomandos.

```powershell
$shamashHome = 'C:\tools\shamash-1.0.0'
$teamRules = 'C:\tools\team-rules-1.0.0.jar'
function Invoke-TeamShamash { java -cp "$shamashHome/lib/*;$teamRules" io.shamash.cli.MainKt @args }
Invoke-TeamShamash registry list
Invoke-TeamShamash validate --config architecture/policy.yml --registry team
Invoke-TeamShamash scan --config architecture/policy.yml --registry team
```

Si `registry list` solo muestra `default`, comprueba que el JAR está en el classpath de esta invocación y que contiene la entrada que registra el proveedor. Si la validación rechaza `params.role`, elige un rol declarado en `roles`. Al actualizar Shamash, vuelve a compilar y a probar el proveedor.

Para usar el registro de ejemplo desde Kotlin, construye `ShamashAsmScanRunner(ShamashAsmEngine(registry = TeamRegistry().create()))` y ejecútalo con la política de tu proyecto. [Usar la API para JVM](./asm/README.md#use-the-jvm-api).
