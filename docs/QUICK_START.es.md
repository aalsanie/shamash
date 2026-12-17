[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# Instalar la CLI de Shamash

## macOS o Linux con Homebrew

```sh
brew install aalsanie/tap/shamash
shamash version
```

Homebrew instala Java. Para actualizar Shamash, ejecuta `brew update` y `brew upgrade shamash`.

## Windows o instalación manual

1. Instala Java 17 o posterior. Descarga el ZIP de la CLI desde [las versiones de Shamash](https://github.com/aalsanie/shamash/releases). Para la versión 1.0.0, elige `shamash-cli-1.0.0.zip`.
2. Descomprime el ZIP y añade su directorio `bin` a la variable `PATH` de tu usuario.
3. Abre una terminal nueva y ejecuta `shamash version`. Para la versión 1.0.0 verás `shamash-cli 1.0.0`.

Para verificar la descarga, compara el SHA-256 del ZIP con su entrada en `SHA256SUMS.txt` de la misma versión.

En PowerShell, desde la raíz del proyecto, compila con `.\gradlew.bat classes` o `.\mvnw.cmd compile` y ejecuta `shamash scan`. Con el complemento de Gradle o Maven, la comprobación forma parte de la compilación. [Inicio rápido](./README.es.md#inicio-rápido) · [Gradle y Maven](./build-plugins.md).
