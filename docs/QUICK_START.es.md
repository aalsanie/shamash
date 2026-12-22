[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# Instalar la CLI de Shamash

| Tu sistema | Instalación | Java |
| --- | --- | --- |
| macOS o Linux | [Homebrew](#macos-o-linux-con-homebrew) | Lo proporciona Homebrew |
| Windows | [ZIP con su propio entorno de ejecución](#windows) | No hace falta |
| Cualquier sistema | [ZIP para Java](#cualquier-sistema-con-java) | Java 17 o posterior |

¿Compilas con Gradle o Maven? Puedes prescindir de la CLI: los [complementos de Gradle y Maven](./build-plugins.md) ejecutan la misma comprobación desde tu compilación.

## macOS o Linux con Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

Homebrew proporciona Java. Para actualizar más adelante, ejecuta `brew update` y `brew upgrade shamash`.

## Windows

1. Descarga `shamash-cli-1.0.0-windows-x64.zip` desde [las versiones de Shamash](https://github.com/aalsanie/shamash/releases).
2. Descomprímelo en una carpeta propia, por ejemplo `C:\Tools\shamash`.
3. Añade esa carpeta a la variable `PATH` de tu usuario.
4. Abre una terminal nueva y ejecuta `shamash version`. Para la versión 1.0.0, la salida es `shamash-cli 1.0.0`.

El paquete es para Windows de 64 bits e incluye el entorno de ejecución de Java que necesita. Ejecuta las reglas integradas; para cargar [tus propias reglas](./REGISTRY_GUIDE.es.md), usa el ZIP para Java o un complemento de Gradle o Maven.

## Cualquier sistema con Java

1. Instala Java 17 o posterior.
2. Descarga `shamash-cli-1.0.0.zip` desde [las versiones de Shamash](https://github.com/aalsanie/shamash/releases).
3. Descomprímelo y añade su directorio `bin` a la variable `PATH` de tu usuario.
4. Abre una terminal nueva y ejecuta `shamash version`.

## Verificar la descarga

Compara el SHA-256 del ZIP con su entrada en el archivo `SHA256SUMS.txt` de la misma versión.

## Inicio rápido

Desde la raíz de tu proyecto, compílalo y analízalo:

```sh
./gradlew classes    # Maven: ./mvnw compile
shamash scan
```

En PowerShell, compila con `.\gradlew.bat classes` o `.\mvnw.cmd compile`.

Sin un archivo de política, el análisis solo informa de los hallazgos. [Hacer cumplir las reglas](./README.es.md#hacer-cumplir-las-reglas) · [Aceptar infracciones existentes](./README.es.md#infracciones-existentes) · [Todos los comandos](./cli.md)
