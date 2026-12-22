<p align="center"><img src="../assets/shamash_logo.png" alt="Shamash" width="140"></p>

<p align="center">
  <a href="https://github.com/aalsanie/shamash/releases"><img src="https://img.shields.io/github/v/release/aalsanie/shamash?label=release" alt="Release"></a>
  <a href="https://github.com/aalsanie/shamash/actions/workflows/ci.yml"><img src="https://github.com/aalsanie/shamash/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg" alt="License: AGPL-3.0-only"></a>
</p>

[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

**Shamash aplica reglas de arquitectura en proyectos Java y Kotlin.**

Define qué capas pueden depender de otras, evita ciclos, limita el acoplamiento y controla la API pública. Guarda las reglas en YAML y comprueba las clases compiladas desde la CLI, Gradle, Maven o GitHub Actions.

En un proyecto existente, registra las infracciones que aceptas en una línea base. Comparte tus reglas de Java o Kotlin entre proyectos con un [registro personalizado](../REGISTRY_GUIDE.md).

## Inicio rápido

¿Ya usas Gradle o Maven? [Añade el complemento](./build-plugins.md) y omite la instalación de la CLI.

Instala la CLI con Homebrew en macOS o Linux. Para Windows o un ZIP, consulta [Instalar la CLI](./QUICK_START.es.md).

```sh
brew install aalsanie/tap/shamash
```

Compila tu proyecto y analízalo desde la raíz del proyecto. Con Maven, compila con `./mvnw compile`.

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

Los dos hallazgos describen un ciclo. Cada uno señala la clase que crea la dependencia. Eliminar cualquiera de las dos dependencias rompe el ciclo.

Sin un archivo de política, `scan` solo informa. No escribe nada en tu proyecto y termina con el código `0`.

## Hacer cumplir las reglas

```sh
shamash init
shamash scan
```

`init` escribe la política `shamash/configs/asm.yml` con una regla: ningún ciclo entre paquetes. Con una política, `scan` termina con el código `4` cuando un hallazgo alcanza el umbral de fallo. El umbral es `ERROR`, salvo que pases `--fail-on`.

## Adoptarlo en código existente

Crea la línea base solo si quieres aceptar **todos** los hallazgos actuales. Un hallazgo aceptado por encima de un límite, como una clase con demasiados métodos, solo vuelve a aparecer si su valor aumenta.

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

| Ruta | ¿Se guarda en el repositorio? |
| --- | --- |
| `shamash/configs/asm.yml` | Sí. Es tu política. |
| `.shamash/baseline/asm-baseline.json` | Sí. Enumera los hallazgos aceptados. |
| `.shamash/out/` | No. Contiene los informes del último análisis. Añádela a `.gitignore`. |

Tras corregir infracciones, ejecuta `shamash baseline prune` para retirar las resueltas. Las nuevas seguirán visibles. Usa `shamash baseline create --force` solo para aceptar **todos** los hallazgos actuales.

## Añadir una regla propia

Supón que el dominio no debe depender del código de almacenamiento. En `shamash/configs/asm.yml`, sustituye `roles: {}` por las dos capas:

```yaml
roles:
  domain: { priority: 20, match: { packageContainsSegment: domain } }
  storage: { priority: 10, match: { packageContainsSegment: storage } }
```

Después, añade la regla a la lista `rules`:

```yaml
  - type: arch
    name: forbiddenRoleDependencies
    roles: null
    enabled: true
    severity: ERROR
    params: { direction: direct, forbidden: { domain: [storage] } }
```

Ejecuta `shamash scan` de nuevo:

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

El ciclo de la línea base sigue aceptado. El nuevo hallazgo hace fallar la comprobación hasta que elimines la dependencia o lo aceptes en la línea base.

[Todas las reglas integradas](./rules.md) · [Referencia del archivo de política](./configuration.md)

## Ejecutarlo en cada compilación

Elige la herramienta de tu proyecto. Si ya tienes una política, omite `shamashInit` o `shamash:init`.

**Gradle** — Conserva el complemento de Java o Kotlin/JVM y usa Maven Central para las dependencias.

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

**Maven.** Añade el complemento a `<build><plugins>` del módulo.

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

Después de revisar los resultados, puedes aceptar todos los hallazgos actuales con `./gradlew shamashBaseline` o `./mvnw compile shamash:baseline`.

**GitHub Actions.** Añade este paso después del paso que compila tu proyecto. El resumen del trabajo muestra los hallazgos y el comando para reproducirlos.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

[Configuración de los complementos de Gradle y Maven](./build-plugins.md) · [Referencia de la CLI y de la GitHub Action](./cli.md)

## Ir más allá

| Para | Lee |
| --- | --- |
| Elegir entre las 18 reglas integradas: capas, paquetes, ciclos, acoplamiento, API pública, origen de los JAR | [Reglas](./rules.md) |
| Definir roles, excepciones e informes en el archivo de política | [Archivo de política](./configuration.md) |
| Consultar un comando, una opción o un código de salida | [CLI](./cli.md) |
| Escribir una regla en Java o Kotlin y compartirla entre repositorios | [Reglas propias](./REGISTRY_GUIDE.es.md) |
| Ejecutar comprobaciones desde tu propio código JVM con `shamash-asm-core` | [API para JVM](./asm/README.md#use-the-jvm-api) |
| Ver hallazgos en un proyecto que incumple las reglas a propósito | [Proyecto de ejemplo](./asm/pit-violation/README.md) · [Informes de ejemplo](./reports_samples/reports/asm/) |

## Complemento de IntelliJ IDEA

El complemento explora las dependencias de tu código fuente antes de compilar. Instala Shamash desde **Settings → Plugins**, abre **Tools → Shamash** en un proyecto JVM importado y selecciona **Analyze project**. **Explore** muestra las dependencias entre paquetes. En **Findings**, selecciona un ciclo, elige una referencia y pulsa **Open source**. [Complemento de IntelliJ](https://plugins.jetbrains.com/plugin/29504-shamash) · [Usar el complemento V1](./intellij-migration.md)

---

El núcleo, la CLI y los complementos de Gradle y Maven usan AGPL-3.0-only. El código fuente del complemento de IntelliJ usa Apache-2.0 e incluye bibliotecas del núcleo con licencia AGPL. [Licencias](../LICENSE) · [Licencia del complemento](../shamash-intellij-plugin/LICENSE) · [Avisos de terceros](../THIRD_PARTY_NOTICES.md).

[Cambios](../CHANGELOG.md) · [Contribuir](../CONTRIBUTING.md) · [Seguridad](../SECURITY.md)
