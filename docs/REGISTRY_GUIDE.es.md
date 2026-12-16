[English](../REGISTRY_GUIDE.md) · [Español](./REGISTRY_GUIDE.es.md) · [简体中文](./REGISTRY_GUIDE.zh-CN.md) · [Português (Brasil)](./REGISTRY_GUIDE.pt-BR.md) · [Русский](./REGISTRY_GUIDE.ru.md)

# Crear y compartir reglas de arquitectura

Una política asigna roles y habilita reglas. Un registro proporciona las reglas ejecutables y valida sus parámetros. La CLI selecciona `default` si no se especifica otro registro.

El ejemplo Java añade `team.noEntryPoints` a las reglas integradas. Lee los hechos del bytecode y detecta clases con un método `main` en el rol configurado. Desde la raíz de Shamash, compila e instala el proveedor con Java 17 y Maven.

```sh
mvn -f examples/team-rules/pom.xml install
```

[Implementación Java](../examples/team-rules/src/main/java/example/shamash/TeamRegistry.java) · [Registro del proveedor](../examples/team-rules/src/main/resources/META-INF/services/io.shamash.asm.core.engine.rules.spi.AsmRuleRegistryProvider).

Parte de la política de dominio y añade este elemento a su lista `rules`. La validación exige que `domain` esté declarado en `roles`. [Política de dominio](./asm/domain-boundary.yml).

```yaml
  - type: team
    name: noEntryPoints
    roles: null
    enabled: true
    severity: ERROR
    params: { role: domain }
```

En Gradle añade el JAR a `shamashRules`. En Maven decláralo en las dependencias del complemento y selecciona el registro `team`. [Configuración de Gradle y Maven](./build-plugins.md).

Para la CLI independiente, establece `SHAMASH_HOME` al directorio de la distribución que contiene `lib` y `TEAM_RULES` a la ruta absoluta del JAR. Ejecuta estos comandos desde el proyecto compilado.

```sh
team_shamash() { java -cp "$SHAMASH_HOME/lib/*:$TEAM_RULES" io.shamash.cli.MainKt "$@"; }
team_shamash registry list
team_shamash validate --config architecture/policy.yml --registry team
team_shamash scan --config architecture/policy.yml --registry team
```

Con PowerShell usa `;` para separar las entradas del classpath. Si el registro no aparece en la lista, verifica la ruta al JAR y su entrada `META-INF/services`. Compila el proveedor contra la misma versión de `shamash-asm-core` que utiliza la CLI. [Ejemplo de PowerShell](../REGISTRY_GUIDE.md#load-the-provider).
