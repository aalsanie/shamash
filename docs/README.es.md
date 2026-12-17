[English](../README.md) · [Español](./README.es.md) · [简体中文](./README.zh-CN.md) · [Português (Brasil)](./README.pt-BR.md) · [Русский](./README.ru.md)

# Shamash

Con Shamash puedes definir y aplicar reglas de arquitectura en proyectos Java o Kotlin. Puedes impedir que el dominio dependa del código de acceso a la base de datos, detectar ciclos entre paquetes y comprobar la misma política desde la CLI, Gradle, Maven o CI.

## Inicio rápido

Instala la CLI con Homebrew en macOS o Linux. Para Windows o una instalación desde un ZIP, consulta la [guía de instalación](./QUICK_START.es.md).

```sh
brew install aalsanie/tap/shamash
```

Ejecuta estos comandos desde la raíz del proyecto. Con Maven, sustituye `./gradlew classes` por `./mvnw compile`. Si el proyecto ya tiene una política de Shamash, omite `shamash init`.

```sh
./gradlew classes
shamash init
shamash scan
```

Con la política inicial, un ciclo entre paquetes hace fallar la comprobación. Guarda `shamash/configs/asm.yml` en el repositorio para compartirla con tu equipo. Si quieres explorar un proyecto compilado antes de definir reglas, ejecuta `shamash scan` antes de `shamash init`.

## Comprobar un límite entre capas

Supón que `orders.domain.OrderPolicy` usa `orders.storage.JdbcOrders`. Guarda la [política de ejemplo](./asm/domain-boundary.yml) como `domain-boundary.yml` en la raíz del proyecto. Asigna los roles `domain` y `storage` según el nombre del paquete y prohíbe que el dominio dependa del almacenamiento.

```sh
shamash scan --config domain-boundary.yml
```

Shamash señala que la dependencia parte de `orders.domain.OrderPolicy` y devuelve el código `4`. Cambia la dependencia, recompila y repite la comprobación.

## Ejecutar las reglas en el proyecto

- Gradle. Aplica `io.github.aalsanie.shamash`, ejecuta `./gradlew shamashInit` una vez y usa `./gradlew check`. [Configuración de Gradle](./build-plugins.md#gradle)
- Maven. Añade `io.github.aalsanie:shamash-maven-plugin`, ejecuta `./mvnw shamash:init` una vez y usa `./mvnw verify`. [Configuración de Maven](./build-plugins.md#maven)

En GitHub Actions, añade este paso después de preparar Java y compilar el proyecto. El resumen del trabajo indica cómo reproducir un fallo.

```yaml
- uses: aalsanie/shamash@v1.0.0
  with:
    config: shamash/configs/asm.yml
```

## Qué puedes comprobar

- Asigna roles por paquete, nombre de clase o anotación. Limita las dependencias directas o transitivas, el acoplamiento, la API pública y el uso de JAR. [Ejemplos de reglas](./asm/schema/v1/examples/)
- Para adoptar una regla en un proyecto existente, revisa los hallazgos actuales y acéptalos con `shamash baseline create`. Guarda la línea base y la política juntas para detectar infracciones nuevas.
- Comparte reglas propias en un registro de equipo y selecciónalo con `--registry`. [Crear una regla](./REGISTRY_GUIDE.es.md)
- Exporta HTML, SARIF, JSON o XML. Con la política inicial, ejecuta `shamash scan --export-facts` y consulta los datos con `shamash facts --path .shamash/out/asm/facts.jsonl.gz`. Desde Java o Kotlin puedes usar `shamash-asm-core` para ejecutar reglas y consultar los resultados. [Informes de ejemplo](./reports_samples/reports/asm/) · [Usar la API desde Java](./asm/README.md#use-the-jvm-api)

## Explorar dependencias en IntelliJ IDEA

Para explorar las dependencias del código fuente antes de compilar, instala Shamash desde **Settings → Plugins**. En un proyecto JVM importado, abre **Tools → Shamash** y pulsa **Analyze project**. **Explore** muestra las dependencias entre paquetes. Para investigar un ciclo en **Findings**, selecciona una referencia y pulsa **Open source**. [Complemento de IntelliJ](https://plugins.jetbrains.com/plugin/29504-shamash).

---

[AGPL-3.0-only](../LICENSE) · [Código fuente del complemento de IntelliJ (Apache-2.0)](../shamash-intellij-plugin/LICENSE) · [Avisos de terceros](../THIRD_PARTY_NOTICES.md) · [Cambios](../CHANGELOG.md)
