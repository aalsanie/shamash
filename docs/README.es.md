[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

Define qué partes de una aplicación JVM pueden depender unas de otras. Asigna responsabilidades a las clases mediante roles, expresa los límites en una política y compruébalos en cada compilación. En IntelliJ puedes explorar esas relaciones y seguir un ciclo hasta el código Java o Kotlin que lo origina.

## Inicio rápido

Instala Shamash 1.0.0 con Homebrew en macOS o Linux. Homebrew también instala Java 17. En Windows puedes usar el instalador de PowerShell o descargar el ZIP. [Instalación](./QUICK_START.es.md).

```sh
brew install aalsanie/tap/shamash
```

Desde el proyecto JVM, compila el código y ejecuta la política. Para Maven, sustituye `./gradlew classes` por `./mvnw compile`.

```sh
./gradlew classes
shamash init
shamash validate
shamash scan
```

`init` crea `shamash/configs/asm.yml` con una regla de ciclos entre paquetes. `validate` comprueba la política. `scan` analiza las clases compiladas. Para explorar un proyecto sin política, compílalo y ejecuta solo `shamash scan`.

## Un límite de arquitectura

Supón que `OrderPolicy` en `orders.domain` usa `JdbcOrders` en `orders.storage`. El código compila, pero el dominio depende de una implementación de almacenamiento. La política de ejemplo asigna los roles `domain` y `storage` por segmento de paquete y prohíbe esa dirección de dependencia.

```yaml
params:
  direction: direct
  forbidden: { domain: [storage] }
```

Comprueba la política con `shamash scan --config ruta/a/domain-boundary.yml`. Al eliminar la dependencia y recompilar, desaparece ese hallazgo. [Política completa](./asm/domain-boundary.yml).

## Qué puedes comprobar

- **Responsabilidades y límites.** Asigna roles por paquete, sufijo o anotación. Permite o prohíbe dependencias directas o transitivas. [Ejemplos de reglas](./asm/schema/v1/examples/).
- **Acoplamiento y API.** Examina ciclos, dependencias entrantes y salientes y puntos de concentración. Limita la superficie pública, las dependencias entre JAR y los orígenes permitidos.
- **Adopción gradual.** Revisa los hallazgos existentes con el equipo antes de aceptarlos con `shamash baseline create`. Guarda la línea base junto a la política y usa excepciones para casos concretos.
- **Reglas propias.** Añade reglas ejecutables y su validación a un registro de equipo. Comparte el JAR y selecciónalo con `--registry`. [Registro de ejemplo](./REGISTRY_GUIDE.es.md).
- **Informes y bibliotecas.** Genera HTML, SARIF, JSON o XML. Desde Java o Kotlin puedes consultar los hechos y ejecutar reglas con `shamash-asm-core`. [Informes de ejemplo](./reports_samples/reports/asm/) · [Código Java de ejemplo](../verification/consumers/maven-java/src/main/java/shamash/verification/JavaSmoke.java).

## Dónde usarlo

**IntelliJ IDEA.** En **Tools → Shamash**, pulsa **Analyze project**. **Findings** explica los ciclos y abre sus referencias. **Explore** muestra qué paquetes dependen de otros. Este flujo funciona sin compilar ni escribir YAML. [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/29504-shamash).

**Gradle / Maven.** Shamash 1.0.0 publica el complemento de Gradle en el Gradle Plugin Portal y el de Maven en Maven Central. Ambos aplican la misma política con `./gradlew check` o `./mvnw verify`. [Configurar Gradle o Maven](./build-plugins.md).

**GitHub Actions.** Tras configurar Java y compilar, indica la ruta de la política en el flujo de CI.

```yaml
- run: ./gradlew classes
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
    fail-on: ERROR
```

[AGPL-3.0-only](../LICENSE) · [IntelliJ Apache-2.0](../shamash-intellij-plugin/LICENSE) · [Third-party notices](../THIRD_PARTY_NOTICES.md) · [Changelog](../CHANGELOG.md)
