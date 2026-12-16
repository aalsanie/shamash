[English](../QUICK_START.md) · [Español](./QUICK_START.es.md) · [简体中文](./QUICK_START.zh-CN.md) · [Português (Brasil)](./QUICK_START.pt-BR.md) · [Русский](./QUICK_START.ru.md)

# Instalar la CLI de Shamash

## Homebrew en macOS o Linux

Distroplane prepara la fórmula de Shamash 1.0.0 para el tap del proyecto. El comando estará disponible cuando se apruebe la actualización del tap.

```sh
brew install aalsanie/tap/shamash
shamash version
```

Para actualizar, ejecuta `brew update` y `brew upgrade shamash`.

## Bash / PowerShell

Necesitas Java 17 o posterior. Desde una copia del repositorio, el instalador descarga la versión elegida, verifica su SHA-256 e imprime la ruta del ejecutable. El ejemplo usa la versión 1.0.0.

```bash
bash scripts/install-shamash.sh 1.0.0
```

```powershell
.\scripts\install-shamash.ps1 -Version 1.0.0
```

Ejecuta el programa desde tu proyecto JVM o añade su directorio `bin` al `PATH`. Compila el proyecto, ejecuta `shamash scan` y consulta las opciones con `shamash scan --help`.

Para instalar manualmente, descarga el ZIP y `SHA256SUMS.txt` de la [misma versión](https://github.com/aalsanie/shamash/releases). Antes de extraerlo, compara el SHA-256 con la entrada del nombre exacto del ZIP. Usa `sha256sum` en Linux, `shasum -a 256` en macOS o `Get-FileHash -Algorithm SHA256` en PowerShell.

[IntelliJ, reglas de equipo y CI](./README.es.md)
