package com.tuusuario;

public enum ToolchainInfo {
    MAVEN(
            "Apache Maven",
            "Necesario para compilar proyectos Java con pom.xml.",
            "https://maven.apache.org/download.cgi",
            "winget install --id Apache.Maven -e"
    ),
    NODE(
            "Node.js (incluye npm)",
            "Necesario para instalar dependencias y compilar proyectos Node, React o Vite (package.json).",
            "https://nodejs.org/",
            "winget install --id OpenJS.NodeJS.LTS -e"
    ),
    PYTHON(
            "Python 3",
            "Necesario para servir localmente aplicaciones web estaticas o compiladas con Vite (abrir.cmd).",
            "https://www.python.org/downloads/",
            "winget install --id Python.Python.3.12 -e"
    ),
    RUST(
            "Rust (Cargo / rustc)",
            "Necesario para compilar proyectos Rust (Cargo.toml) o empaquetar apps web como .exe con Tauri v2.",
            "https://rustup.rs/",
            "winget install --id Rustlang.Rustup -e"
    ),
    MSVC_BUILD_TOOLS(
            "Visual Studio C++ Build Tools",
            "Necesario para enlazar binarios de Rust y Tauri v2 en Windows (marca 'Desktop development with C++').",
            "https://visualstudio.microsoft.com/visual-cpp-build-tools/",
            "winget install --id Microsoft.VisualStudio.2022.BuildTools -e --override \"--quiet --wait --norestart --add Microsoft.VisualStudio.Workload.VCTools --includeRecommended\""
    ),
    CMAKE(
            "CMake",
            "Necesario para configurar y compilar proyectos C/C++ (CMakeLists.txt).",
            "https://cmake.org/download/",
            "winget install --id Kitware.CMake -e"
    ),
    MAKE(
            "GNU Make",
            "Necesario para compilar proyectos con Makefile.",
            "https://gnuwin32.sourceforge.net/packages/make.htm",
            "winget install --id GnuWin32.Make -e"
    );

    private final String displayName;
    private final String description;
    private final String officialUrl;
    private final String installCommand;

    ToolchainInfo(String displayName, String description, String officialUrl, String installCommand) {
        this.displayName = displayName;
        this.description = description;
        this.officialUrl = officialUrl;
        this.installCommand = installCommand;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public String officialUrl() {
        return officialUrl;
    }

    public String installCommand() {
        return installCommand;
    }

    public static ToolchainInfo fromBinary(String bin) {
        if (bin == null) return null;
        return switch (bin.toLowerCase()) {
            case "mvn" -> MAVEN;
            case "node", "npm" -> NODE;
            case "python", "python3" -> PYTHON;
            case "cargo", "rustc" -> RUST;
            case "cl", "msvc" -> MSVC_BUILD_TOOLS;
            case "cmake" -> CMAKE;
            case "make" -> MAKE;
            default -> null;
        };
    }

    public static final class MissingToolchainException extends RuntimeException {
        private final ToolchainInfo toolchain;

        public MissingToolchainException(ToolchainInfo toolchain, String detail) {
            super(detail);
            this.toolchain = toolchain;
        }

        public ToolchainInfo toolchain() {
            return toolchain;
        }
    }
}