# ActualizadorGitHub Multi-Stack

Aplicación de escritorio en Java (Swing) empaquetada en `.exe` con Launch4j que lista tus repositorios de GitHub, detecta automáticamente el tipo de proyecto, lo descarga, lo compila/prepara en `C:\Programas propios\<repositorio>` y lo ejecuta.

> **Aviso de seguridad antes de publicar:** si tu historial de Git contiene algún token antiguo (por ejemplo, en un commit inicial), revócalo en GitHub (**Settings → Developer settings → Personal access tokens**) y purga el historial o crea un repositorio nuevo limpio antes de hacerlo público.

## Características principales

- **Detección automática de stack** mediante patrón `BuildStrategy`:
  - **Java (Maven)** (`pom.xml`) → compila y empaqueta `.exe` nativo con `jpackage`.
  - **Java (sin Maven)** (`*.java`) → compila con `javac` y empaqueta `.exe` nativo con `jpackage`.
  - **Node / React / Vite** (`package.json`) → modo **Web** (`abrir.cmd` + Python) o modo **Escritorio `.exe` real (Tauri v2)**.
  - **HTML estático** (`index.html`) → modo **Web** (`abrir.cmd` + Python) o modo **Escritorio `.exe` real (Tauri v2)**.
  - **Rust / CMake / Make** (`Cargo.toml`, `CMakeLists.txt`, `Makefile`) → detección y aviso guiado si falta la herramienta en el `PATH`.
- **Subcarpetas independientes para apps web:**
  - `C:\Programas propios\<repo>\web\` → versión web (`abrir.cmd` + archivos de `dist/`/`build/` o HTML estático).
  - `C:\Programas propios\<repo>\desktop\` → versión de escritorio nativa (`<repo>.exe` con Tauri v2).
  - Actualizar un modo solo sobrescribe su propia subcarpeta sin borrar la otra.
  - Los proyectos Java se instalan directamente en `C:\Programas propios\<repo>\`.
- **Asistente guiado de herramientas faltantes:**
  - Si falta alguna dependencia, abre una ventana modal con descripción, **Abrir página oficial** (1 clic), **Copiar comando** (PowerShell/`winget`), **Reintentar** (refresca el `PATH` desde el registro de Windows en caliente sin cerrar la app) y **Cerrar**.
- **Empaquetado Tauri v2 aislado:**
  - Genera un proyecto Tauri v2 temporal en `_tauri_wrapper` sin modificar el código del repositorio clonado.
  - Copia `dist/` al wrapper local y compila con `--features tauri/custom-protocol` para incrustar los archivos web dentro del `.exe`.
  - Busca automáticamente un `.ico` del repositorio (`src-tauri/icons/icon.ico`, `public/favicon.ico`, `public/icon.ico`, `assets/icon.ico`, etc.) y, si no existe, genera un icono predeterminado de 32×32 px.

## Requisitos previos

### Para ejecutar `ActualizadorGitHub.exe`
- **Windows 10/11**
- **Java 21 o superior** instalado en el sistema (Launch4j envuelve el `.jar` sin incluir el JRE)
- **Git** instalado y accesible en el `PATH`
- Variable de entorno de usuario **`GITHUB_TOKEN`** con un Personal Access Token válido

### Configurar `GITHUB_TOKEN` en Windows
1. Abre **Panel de control → Sistema → Configuración avanzada del sistema → Variables de entorno**.
2. En **Variables de usuario**, crea una nueva variable:
   - **Nombre:** `GITHUB_TOKEN`
   - **Valor:** tu token de GitHub (`ghp_...` o `github_pat_...`)
3. Cierra y vuelve a abrir `ActualizadorGitHub.exe` para que lea la nueva variable.

## Herramientas por tipo de proyecto (catálogo `ToolchainInfo`)

No hace falta instalarlo todo: solo lo que necesiten los repositorios que vayas a compilar.

| Tipo de proyecto | Archivo marcador | Herramienta | Comando (PowerShell / `winget`) | Página oficial |
|---|---|---|---|---|
| Java (Maven) | `pom.xml` | Apache Maven | `winget install --id Apache.Maven -e` | https://maven.apache.org/download.cgi |
| Java (sin Maven) | `*.java` | JDK 21 (`javac`, `jar`, `jpackage`) | Incluido con tu JDK 21 | — |
| Node / React / Vite | `package.json` | Node.js (incluye `npm`) | `winget install --id OpenJS.NodeJS.LTS -e` | https://nodejs.org/ |
| Servidor web local (`abrir.cmd`) | `dist/`, `build/` o `index.html` | Python 3 | `winget install --id Python.Python.3.12 -e` | https://www.python.org/downloads/ |
| Rust / Tauri v2 | `Cargo.toml` / modo escritorio web | Rust (Cargo / `rustc`) | `winget install --id Rustlang.Rustup -e` | https://rustup.rs/ |
| Enlazador Tauri v2 en Windows | Modo escritorio web (Tauri v2) | Visual Studio C++ Build Tools | `winget install --id Microsoft.VisualStudio.2022.BuildTools -e --override "--quiet --wait --norestart --add Microsoft.VisualStudio.Workload.VCTools --includeRecommended"` | https://visualstudio.microsoft.com/visual-cpp-build-tools/ |
| C / C++ (CMake) | `CMakeLists.txt` | CMake | `winget install --id Kitware.CMake -e` | https://cmake.org/download/ |
| Make | `Makefile` | GNU Make | `winget install --id GnuWin32.Make -e` | https://gnuwin32.sourceforge.net/packages/make.htm |

> Si instalas una herramienta con la app abierta, pulsa **Reintentar** en la ventana de aviso para que recargue el `PATH` desde Windows automáticamente.

## Cómo usar la aplicación

1. Ejecuta `target\ActualizadorGitHub.exe`.
2. Selecciona un repositorio de la lista desplegable.
3. Si el repositorio es **web** (React/Vite o HTML estático):
   - **Casilla desmarcada:** instala en `C:\Programas propios\<repo>\web\` y lo abre en el navegador mediante `abrir.cmd` + Python en `127.0.0.1`.
   - **Casilla marcada (*Apps web: empaquetar como .exe de escritorio (Tauri v2)*):** compila un `.exe` real en `C:\Programas propios\<repo>\desktop\` y lo ejecuta. *(La primera compilación descarga y compila los crates de Tauri v2 y tarda unos minutos.)*
4. Si el repositorio es **Java**, ignora la casilla y genera directamente su `.exe` con `jpackage`.

## Seguridad integrada

- Lectura de `GITHUB_TOKEN` únicamente desde `System.getenv("GITHUB_TOKEN")` con validación *fail-fast*.
- Autenticación de `git clone` mediante variables de entorno (`GIT_CONFIG_COUNT`, `http.https://github.com/.extraheader`, `credential.helper=` vacío y `GIT_TERMINAL_PROMPT=0`), sin escribir el token en la URL ni en `.git/config`.
- Solo se permiten URLs de clonado que empiecen por `https://github.com/`.
- Redacción automática del token (`***`) y limpieza de secuencias ANSI en la ventana de progreso.

## Compilar el proyecto

Desde la raíz del proyecto (usando `mvn` en `PATH` o el Maven embebido de IntelliJ IDEA):

```powershell
& "C:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.2.2\plugins\maven\lib\maven3\bin\mvn.cmd" -DskipTests package
