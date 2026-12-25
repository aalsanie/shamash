<p align="center"><img src="../assets/shamash_logo.png" alt="Shamash" width="96"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

Shamash hace que la compilación falle cuando el código Java o Kotlin incumple una regla de arquitectura definida por tu equipo. Las reglas se escriben en un único archivo YAML, sin código de pruebas. Una [línea base](#infracciones-existentes) acepta las infracciones que ya existen, de modo que solo fallan las nuevas.

Reglas que suele definir un equipo:

- El dominio no depende del código de almacenamiento ni del código web.
- Los controladores no usan los repositorios directamente.
- El dominio no lleva anotaciones de Spring ni de JPA.
- Los paquetes no dependen unos de otros en un ciclo.

Cada una ocupa unas pocas líneas de YAML y se basa en una de las [18 reglas configurables](./rules.md). Si ninguna encaja, [escribe la tuya](./REGISTRY_GUIDE.es.md) en Java o Kotlin. El mismo archivo se usa en Gradle, Maven, GitHub Actions y la CLI.

## Inicio rápido

Los [complementos de Gradle y Maven](#compilación-e-integración-continua) funcionan sin instalar la CLI por separado.

En macOS o Linux, instala la CLI con Homebrew. [Instalación en Windows y desde un ZIP](./QUICK_START.es.md)

```sh
brew install aalsanie/tap/shamash
```

Shamash lee las clases compiladas. Desde la raíz del proyecto, ejecuta `./gradlew classes` o `./mvnw compile` y luego inicia la comprobación.

```sh
shamash scan
```

Sin un archivo de política, Shamash informa de ciclos entre paquetes, clases grandes y paquetes con muchas dependencias. En este modo, si el análisis se completa, no escribe archivos y devuelve `0`.

<details>
<summary>Ejemplo de salida · Un ciclo, dos hallazgos</summary>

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

`OrderPolicy` usa `JdbcOrders` y, a su vez, `JdbcOrders` usa `OrderPolicy`. Cada dirección cuenta como un hallazgo. Eliminar cualquiera de las dos dependencias rompe el ciclo.

</details>

## Hacer cumplir las reglas

La política inicial prohíbe los ciclos entre paquetes. `shamash init` la crea en `shamash/configs/asm.yml`. Omite este paso si ya tienes una política.

```sh
shamash init
shamash scan
```

Con esta política, un ciclo entre paquetes hace que la comprobación termine con el código `4`. El umbral de fallo predeterminado es `ERROR`. Puedes cambiarlo con [`--fail-on`](./cli.md#options).

## Infracciones existentes

Revisa los hallazgos antes de crear la línea base. Al crearla, aceptas **todos los hallazgos actuales**.

```sh
shamash baseline create
```

<details>
<summary>Ejemplo de salida · Crear una línea base y repetir la comprobación</summary>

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

Incluye `.shamash/baseline/asm-baseline.json` y la política en el mismo commit. Añade `.shamash/out/` a `.gitignore` para excluir los informes generados.

Tras corregir infracciones, vuelve a compilar y ejecuta [`shamash baseline prune`](./cli.md#baseline-prune). Elimina las entradas resueltas sin aceptar otras nuevas.

## Dependencias entre paquetes

Para evitar que la capa de dominio dependa del almacenamiento, asigna **roles** a los paquetes y prohíbe `domain → storage`. [Política YAML completa](./asm/domain-boundary.yml)

<details>
<summary>Ejemplo de regla y salida · OrderPolicy depende de JdbcOrders</summary>

En la política inicial, sustituye `roles: {}` por estos roles. Se aplican a paquetes como `orders.domain` y `orders.storage`.

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

Añade esta entrada al final de la lista `rules`.

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

Vuelve a ejecutar `shamash scan`. Aunque la línea base acepte el ciclo anterior, la nueva regla detecta la dependencia directa.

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

## Compilación e integración continua

Guarda la política en el repositorio para que la CLI, los complementos y la acción de GitHub usen las mismas reglas. Los complementos requieren JDK 17 o posterior. [Proyectos con varios módulos](./build-plugins.md#multi-module-projects)

<details>
<summary>Gradle · ./gradlew check</summary>

Añade esta línea al bloque `plugins` del archivo `build.gradle.kts` del módulo. Conserva el complemento de Java o Kotlin/JVM e incluye `mavenCentral()` en los repositorios de dependencias.

```kotlin
id("io.github.aalsanie.shamash") version "1.0.0"
```

Omite el primer comando si el módulo ya tiene una política.

```sh
./gradlew shamashInit
./gradlew check
```

Para aceptar todos los hallazgos actuales después de revisarlos, ejecuta `./gradlew shamashBaseline`.

</details>

<details>
<summary>Maven · ./mvnw verify</summary>

Añade el complemento dentro de `<build><plugins>` en el archivo `pom.xml` del módulo.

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

Omite el primer comando si el módulo ya tiene una política.

```sh
./mvnw shamash:init
./mvnw verify
```

Para aceptar todos los hallazgos actuales después de revisarlos, ejecuta `./mvnw compile shamash:baseline`.

</details>

<details>
<summary>GitHub Actions · Comprobar un proyecto compilado</summary>

Añade este paso después de compilar. La [acción](./cli.md#github-actions) requiere una política de forma predeterminada y muestra los hallazgos en el resumen del trabajo.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

</details>

## Referencia

| Tarea | Guía |
| --- | --- |
| Comprobar capas, acoplamiento, API públicas y dependencias entre JAR | [18 reglas integradas](./rules.md) |
| Configurar roles, excepciones y líneas base | [Archivo de política](./configuration.md) |
| Escribir una regla en Java o Kotlin y compartirla entre proyectos | [Reglas propias y registros](./REGISTRY_GUIDE.es.md) |
| Rastrear dependencias y exportar a HTML, JSON, SARIF o XML | [Dependencias entre clases](./cli.md#facts) · [Informes](./configuration.md#export) |
| Consultar comandos, opciones y códigos de salida | [CLI](./cli.md) |
| Ejecutar comprobaciones desde una aplicación JVM | [API para JVM](./asm/README.md#use-the-jvm-api) |
| Ver las reglas aplicadas a un proyecto Java | [Proyecto de ejemplo](./asm/pit-violation/README.md) · [Informes de ejemplo](./reports_samples/reports/asm/) |

## IntelliJ IDEA

El [complemento de IntelliJ](https://plugins.jetbrains.com/plugin/29504-shamash) analiza el código fuente sin compilar. Abre **Tools → Shamash** y selecciona **Analyze project**. En **Explore** puedes ver las dependencias entre paquetes. En **Findings**, selecciona un ciclo y una referencia y pulsa **Open source**. [Guía del complemento](./intellij-migration.md)

---

El núcleo, la CLI y los complementos de Gradle y Maven usan AGPL-3.0-only. El código fuente del complemento de IntelliJ usa Apache-2.0 e incluye bibliotecas del núcleo con licencia AGPL. [Licencias](../LICENSE) · [Licencia del complemento](../shamash-intellij-plugin/LICENSE) · [Avisos de terceros](../THIRD_PARTY_NOTICES.md).

[Cambios](../CHANGELOG.md) · [Contribuir](../CONTRIBUTING.md) · [Seguridad](../SECURITY.md)
