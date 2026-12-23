package com.tuusuario;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class BuildStrategies {

    private static final String MAVEN_BIN = "";

    private BuildStrategies() {
    }

    public static List<BuildStrategy> defaults() {
        return List.of(
                new MavenStrategy(),
                new PlainJavaStrategy(),
                new NodeViteStrategy(),
                new StaticHtmlStrategy(),
                new StubStrategy("Cargo.toml", "Rust (Cargo)", "cargo"),
                new StubStrategy("CMakeLists.txt", "C/C++ (CMake)", "cmake"),
                new StubStrategy("Makefile", "Make", "make")
        );
    }

    public static final class MavenStrategy implements BuildStrategy {
        private String mavenBin = "";
        private String mvnCmd = "mvn";

        @Override
        public boolean matches(Path repoDir) {
            return Files.exists(repoDir.resolve("pom.xml"));
        }

        @Override
        public String displayName() {
            return "Java (Maven)";
        }

        @Override
        public Path buildAndInstall(BuildContext ctx) throws Exception {
            Path tempDir = ctx.repoDir();
            Path srcDir = Files.isDirectory(tempDir.resolve("src")) ? tempDir.resolve("src") : tempDir;

            ctx.log().accept("Buscando clase principal (main)...");
            String mainClass = detectarMainClass(srcDir);
            if (mainClass == null) {
                throw new RuntimeException("No se encontro ningun metodo main() en el repositorio.");
            }
            ctx.log().accept("Clase principal detectada: " + mainClass);

            ctx.log().accept("Compilando proyecto con Maven...");
            prepararMaven(tempDir, ctx.log());
            if (ejecutarMaven(ctx, "clean", "package", "-DskipTests") != 0) {
                throw new RuntimeException("Error durante la compilacion de Maven. Mira el log.");
            }

            File jar = buscarJarPrincipal(tempDir.resolve("target"));
            Path entrada = tempDir.resolve("entrada");
            Files.createDirectories(entrada);
            Files.copy(jar.toPath(), entrada.resolve(jar.getName()), StandardCopyOption.REPLACE_EXISTING);

            ctx.log().accept("Copiando dependencias...");
            int dep = ejecutarMaven(ctx, "dependency:copy-dependencies",
                    "-DoutputDirectory=entrada", "-DincludeScope=runtime");
            if (dep != 0) {
                ctx.log().accept("Aviso: no se pudieron copiar las dependencias.");
            }

            Path salida = empaquetarJpackage(ctx, entrada, jar.getName(), mainClass);
            instalarAppImage(ctx, salida.resolve(ctx.repoName()));
            return ctx.destinoFinal().resolve(ctx.repoName() + ".exe");
        }

        private void prepararMaven(Path dir, Consumer<String> log) {
            mavenBin = buscarMavenBin();
            mvnCmd = "mvn";
            if (mavenBin == null) {
                mavenBin = "";
                if (Files.exists(dir.resolve("mvnw.cmd"))) {
                    mvnCmd = "mvnw.cmd";
                } else {
                    throw new ToolchainInfo.MissingToolchainException(ToolchainInfo.MAVEN, "No se encontro Maven en el sistema.");
                }
            }
            log.accept("Maven: " + (mavenBin.isEmpty() ? "mvnw.cmd del proyecto" : mavenBin));
        }

        private String buscarMavenBin() {
            List<Path> candidatos = new ArrayList<>();
            if (!MAVEN_BIN.isBlank()) candidatos.add(Paths.get(MAVEN_BIN));
            for (String v : new String[]{"MAVEN_HOME", "M2_HOME", "MAVEN"}) {
                String h = System.getenv(v);
                if (h != null && !h.isBlank()) candidatos.add(Paths.get(h, "bin"));
            }
            String path = GitHubLauncherApp.effectivePath();
            if (path != null) {
                for (String d : path.split(";")) {
                    if (!d.isBlank()) candidatos.add(Paths.get(d.trim()));
                }
            }
            for (String base : new String[]{"C:\\Program Files\\JetBrains", "C:\\Program Files (x86)\\JetBrains"}) {
                Path jb = Paths.get(base);
                if (Files.isDirectory(jb)) {
                    try (var ides = Files.list(jb)) {
                        ides.forEach(ide -> candidatos.add(ide.resolve("plugins").resolve("maven").resolve("lib")
                                .resolve("maven3").resolve("bin")));
                    } catch (Exception ignored) {
                    }
                }
            }
            for (Path c : candidatos) {
                try {
                    if (Files.exists(c.resolve("mvn.cmd"))) return c.toString();
                } catch (Exception ignored) {
                }
            }
            return null;
        }

        private int ejecutarMaven(BuildContext ctx, String... args) throws Exception {
            List<String> cmd = new ArrayList<>(List.of("cmd.exe", "/c", mvnCmd));
            cmd.addAll(Arrays.asList(args));
            String javaHome = GitHubLauncherApp.detectarJdk();
            if (javaHome == null || javaHome.isBlank()) {
                throw new RuntimeException("No se encontro ningun JDK valido (con bin\\javac.exe) en el equipo.");
            }
            String pathActual = GitHubLauncherApp.effectivePath();
            Map<String, String> mavenEnv = new HashMap<>();
            mavenEnv.put("JAVA_HOME", javaHome);
            mavenEnv.put("PATH", javaHome + "\\bin;" + (mavenBin.isEmpty() ? "" : mavenBin + ";") + pathActual);
            return ctx.runCmd().run(ctx.repoDir().toFile(), mavenEnv, Charset.forName("Cp850"), null,
                    cmd.toArray(new String[0]));
        }
    }

    public static final class PlainJavaStrategy implements BuildStrategy {
        @Override
        public boolean matches(Path repoDir) {
            if (Files.exists(repoDir.resolve("pom.xml"))) return false;
            try (var stream = Files.walk(repoDir)) {
                return stream.anyMatch(p -> {
                    if (!p.toString().endsWith(".java")) return false;
                    String rel = repoDir.relativize(p).toString().replace('\\', '/');
                    return !rel.startsWith(".git/") && !rel.contains("test/");
                });
            } catch (IOException e) {
                return false;
            }
        }

        @Override
        public String displayName() {
            return "Java (javac)";
        }

        @Override
        public Path buildAndInstall(BuildContext ctx) throws Exception {
            Path tempDir = ctx.repoDir();
            Path srcDir = Files.isDirectory(tempDir.resolve("src")) ? tempDir.resolve("src") : tempDir;

            ctx.log().accept("Buscando clase principal (main)...");
            String mainClass = detectarMainClass(srcDir);
            if (mainClass == null) {
                throw new RuntimeException("No se encontro ningun metodo main() en el repositorio.");
            }
            ctx.log().accept("Clase principal detectada: " + mainClass);
            ctx.log().accept("El repositorio no tiene pom.xml. Compilando con javac...");

            compilarSinMaven(ctx, srcDir, mainClass);

            File jar = buscarJarPrincipal(tempDir.resolve("target"));
            Path entrada = tempDir.resolve("entrada");
            Files.createDirectories(entrada);
            Files.copy(jar.toPath(), entrada.resolve(jar.getName()), StandardCopyOption.REPLACE_EXISTING);

            Path salida = empaquetarJpackage(ctx, entrada, jar.getName(), mainClass);
            instalarAppImage(ctx, salida.resolve(ctx.repoName()));
            return ctx.destinoFinal().resolve(ctx.repoName() + ".exe");
        }

        private void compilarSinMaven(BuildContext ctx, Path srcDir, String mainClass) throws Exception {
            Path tempDir = ctx.repoDir();
            Path clases = tempDir.resolve("build").resolve("classes");
            Path target = tempDir.resolve("target");
            Path entrada = tempDir.resolve("entrada");
            Files.createDirectories(clases);
            Files.createDirectories(target);
            Files.createDirectories(entrada);

            List<Path> libs;
            try (var stream = Files.walk(tempDir)) {
                libs = stream.filter(p -> p.toString().endsWith(".jar")).toList();
            }

            List<String> cmd = new ArrayList<>(List.of(jdkBin("javac"), "-encoding", "UTF-8", "-d", clases.toString()));
            if (!libs.isEmpty()) {
                StringBuilder cp = new StringBuilder();
                for (Path l : libs) {
                    Files.copy(l, entrada.resolve(l.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                    cp.append(l).append(";");
                }
                cmd.add("-cp");
                cmd.add(cp.toString());
            }
            try (var stream = Files.walk(srcDir)) {
                stream.filter(p -> p.toString().endsWith(".java")).forEach(p -> cmd.add(p.toString()));
            }
            if (ctx.runCmd().run(tempDir.toFile(), cmd.toArray(new String[0])) != 0) {
                throw new RuntimeException("Error compilando con javac. Mira el log.");
            }
            int code = ctx.runCmd().run(tempDir.toFile(), jdkBin("jar"), "--create",
                    "--file", target.resolve("app.jar").toString(),
                    "--main-class", mainClass,
                    "-C", clases.toString(), ".");
            if (code != 0) {
                throw new RuntimeException("Error creando el .jar.");
            }
        }
    }

    public static final class NodeViteStrategy implements BuildStrategy {
        @Override
        public boolean matches(Path repoDir) {
            return Files.exists(repoDir.resolve("package.json"));
        }

        @Override
        public String displayName() {
            return "Node / Vite";
        }

        @Override
        public Path buildAndInstall(BuildContext ctx) throws Exception {
            Path repoDir = ctx.repoDir();
            if (Files.isDirectory(repoDir.resolve("src-tauri"))) {
                boolean hasCargo = existeEnPath("cargo");
                boolean hasRustc = existeEnPath("rustc");
                if (!hasCargo || !hasRustc) {
                    List<String> faltantes = new ArrayList<>();
                    if (!hasCargo) faltantes.add("cargo");
                    if (!hasRustc) faltantes.add("rustc");
                    throw new ToolchainInfo.MissingToolchainException(ToolchainInfo.RUST,
                            "Este proyecto incluye src-tauri/ pero falta "
                                    + String.join(" y ", faltantes) + " en el PATH.");
                }
            }

            boolean hasLock = Files.exists(repoDir.resolve("package-lock.json"));
            String installSub = hasLock ? "ci" : "install";
            ctx.log().accept("Instalando dependencias con npm " + installSub + "...");

            AtomicBoolean sawEresolve = new AtomicBoolean(false);
            Consumer<String> listener = line -> {
                if (line != null && line.contains("ERESOLVE")) {
                    sawEresolve.set(true);
                }
            };

            String npmDir = buscarNpmDir();
            if (npmDir == null) {
                throw new ToolchainInfo.MissingToolchainException(ToolchainInfo.NODE,
                        "No se encontro npm.cmd en el PATH ni en las rutas habituales de Node.js.");
            }
            String pathActual = GitHubLauncherApp.effectivePath();
            Map<String, String> nodeEnv = new HashMap<>();
            nodeEnv.put("PATH", npmDir + ";" + pathActual);
            ctx.log().accept("Node/npm: " + npmDir);

            int code = ctx.runCmd().run(repoDir.toFile(), nodeEnv, StandardCharsets.UTF_8,
                    listener, "cmd.exe", "/c", "npm.cmd", installSub);
            if (code != 0 && sawEresolve.get()) {
                ctx.log().accept("Detectado ERESOLVE. Reintentando con npm install --legacy-peer-deps...");
                code = ctx.runCmd().run(repoDir.toFile(), nodeEnv, StandardCharsets.UTF_8,
                        "cmd.exe", "/c", "npm.cmd", "install", "--legacy-peer-deps");
            }
            if (code != 0) {
                throw new RuntimeException("Fallo al ejecutar npm " + installSub + ". Mira el log.");
            }

            ctx.log().accept("Compilando proyecto con npm run build...");
            if (ctx.runCmd().run(repoDir.toFile(), nodeEnv, StandardCharsets.UTF_8,
                    "cmd.exe", "/c", "npm.cmd", "run", "build") != 0) {
                throw new RuntimeException("Fallo al ejecutar npm run build. Mira el log.");
            }

            Path salidaWeb = null;
            if (Files.isDirectory(repoDir.resolve("dist"))) {
                salidaWeb = repoDir.resolve("dist");
            } else if (Files.isDirectory(repoDir.resolve("build"))) {
                salidaWeb = repoDir.resolve("build");
            }
            if (salidaWeb == null) {
                throw new RuntimeException("No se encontro carpeta dist/ ni build/ tras npm run build.");
            }

            if (ctx.desktopMode()) {
                return empaquetarTauriV2(ctx, salidaWeb);
            }
            Path webDest = ctx.destinoFinal().resolve("web");
            ctx.log().accept("Instalando version web en " + webDest + "...");
            GitHubLauncherApp.borrarDirectorio(webDest);
            Files.createDirectories(webDest);
            copiarDirectorio(salidaWeb, webDest, false);
            return crearAbrirCmd(webDest);
        }
    }

    public static final class StaticHtmlStrategy implements BuildStrategy {
        @Override
        public boolean matches(Path repoDir) {
            return Files.exists(repoDir.resolve("index.html"))
                    && !Files.exists(repoDir.resolve("package.json"))
                    && !Files.exists(repoDir.resolve("pom.xml"));
        }

        @Override
        public String displayName() {
            return "HTML estatico";
        }

        @Override
        public Path buildAndInstall(BuildContext ctx) throws Exception {
            if (ctx.desktopMode()) {
                Path staging = ctx.repoDir().resolve("_static_dist");
                GitHubLauncherApp.borrarDirectorio(staging);
                Files.createDirectories(staging);
                copiarDirectorio(ctx.repoDir(), staging, true);
                return empaquetarTauriV2(ctx, staging);
            }
            Path webDest = ctx.destinoFinal().resolve("web");
            ctx.log().accept("Instalando sitio estatico en " + webDest + "...");
            GitHubLauncherApp.borrarDirectorio(webDest);
            Files.createDirectories(webDest);
            copiarDirectorio(ctx.repoDir(), webDest, true);
            return crearAbrirCmd(webDest);
        }
    }

    public static final class StubStrategy implements BuildStrategy {
        private final String markerFile;
        private final String name;
        private final String requiredBin;

        public StubStrategy(String markerFile, String name, String requiredBin) {
            this.markerFile = markerFile;
            this.name = name;
            this.requiredBin = requiredBin;
        }

        @Override
        public boolean matches(Path repoDir) {
            return Files.exists(repoDir.resolve(markerFile));
        }

        @Override
        public String displayName() {
            return name;
        }

        @Override
        public Path buildAndInstall(BuildContext ctx) {
            if (!existeEnPath(requiredBin)) {
                ToolchainInfo tc = ToolchainInfo.fromBinary(requiredBin);
                String msg = "Proyecto " + name + " detectado (" + markerFile
                        + "), pero falta '" + requiredBin + "' en el PATH.";
                if (tc != null) {
                    throw new ToolchainInfo.MissingToolchainException(tc, msg);
                }
                throw new RuntimeException(msg + " Instalalo y reintenta.");
            }
            throw new RuntimeException("Proyecto " + name + " detectado (" + requiredBin
                    + " disponible en PATH), pero la compilacion automatica aun no esta implementada.");
        }
    }

    private static File buscarJarPrincipal(Path targetDir) {
        File[] jars = targetDir.toFile().listFiles((dir, name) -> name.endsWith(".jar")
                && !name.startsWith("original-")
                && !name.endsWith("-sources.jar")
                && !name.endsWith("-javadoc.jar"));
        if (jars == null || jars.length == 0) {
            throw new RuntimeException("No se encontro ningun .jar en target/.");
        }
        return Arrays.stream(jars).max(Comparator.comparingLong(File::length)).orElseThrow();
    }

    private static Path empaquetarJpackage(BuildStrategy.BuildContext ctx, Path entrada, String jarName, String mainClass) throws Exception {
        ctx.log().accept("Empaquetando .exe con jpackage...");
        Path salida = ctx.repoDir().resolve("salida");
        int code = ctx.runCmd().run(ctx.repoDir().toFile(), jdkBin("jpackage"),
                "--type", "app-image",
                "--name", ctx.repoName(),
                "--input", entrada.toString(),
                "--main-jar", jarName,
                "--main-class", mainClass,
                "--dest", salida.toString());
        if (code != 0) {
            throw new RuntimeException("Error al crear el ejecutable con jpackage. Mira el log.");
        }
        return salida;
    }

    private static void instalarAppImage(BuildStrategy.BuildContext ctx, Path appImageDir) throws Exception {
        ctx.log().accept("Instalando en " + ctx.destinoFinal() + "...");
        GitHubLauncherApp.borrarDirectorio(ctx.destinoFinal());
        Files.createDirectories(ctx.destinoFinal());
        copiarDirectorio(appImageDir, ctx.destinoFinal(), false);
    }

    private static String detectarMainClass(Path srcPath) throws Exception {
        if (!Files.exists(srcPath)) return null;
        Pattern pMain = Pattern.compile("static\\s+void\\s+main\\s*\\(");
        try (var stream = Files.walk(srcPath)) {
            List<Path> javaFiles = stream
                    .filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> !srcPath.relativize(p).toString().replace('\\', '/').contains("test/"))
                    .toList();
            for (Path file : javaFiles) {
                String contenido = Files.readString(file);
                if (pMain.matcher(contenido).find()) {
                    String className = file.getFileName().toString().replace(".java", "");
                    Matcher m = Pattern.compile("package\\s+([\\w\\.]+)\\s*;").matcher(contenido);
                    return m.find() ? m.group(1) + "." + className : className;
                }
            }
        }
        return null;
    }

    private static String jdkBin(String nombre) {
        String jdk = GitHubLauncherApp.detectarJdk(); Path p = Paths.get(jdk != null ? jdk : System.getProperty("java.home"), "bin", nombre + ".exe");
        return Files.exists(p) ? p.toString() : nombre;
    }

    private static boolean existeEnPath(String bin) {
        String pathEnv = GitHubLauncherApp.effectivePath();
        if (pathEnv == null || pathEnv.isBlank()) return false;
        String[] exts = {"", ".exe", ".cmd", ".bat"};
        for (String dir : pathEnv.split(File.pathSeparator)) {
            String trimmed = dir.trim();
            if (trimmed.isEmpty()) continue;
            for (String ext : exts) {
                try {
                    Path candidate = Paths.get(trimmed, bin + ext);
                    if (Files.isRegularFile(candidate)) return true;
                } catch (InvalidPathException ignored) {
                }
            }
        }
        return false;
    }

    private static void copiarDirectorio(Path origen, Path destino, boolean excluirGit) throws Exception {
        try (var stream = Files.walk(origen)) {
            for (Path src : stream.toList()) {
                Path rel = origen.relativize(src);
                if (excluirGit) {
                    String relStr = rel.toString().replace('\\', '/');
                    if (relStr.equals(".git") || relStr.startsWith(".git/")) continue;
                }
                Path dest = destino.resolve(rel);
                if (Files.isDirectory(src)) {
                    Files.createDirectories(dest);
                } else {
                    Files.createDirectories(dest.getParent());
                    Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static Path crearAbrirCmd(Path destinoFinal) throws IOException {
        Path script = destinoFinal.resolve("abrir.cmd");
        String content = String.join("\r\n",
                "@echo off",
                "setlocal",
                "cd /d \"%~dp0\"",
                "where python >nul 2>nul",
                "if errorlevel 1 (",
                "    echo [ERROR] No se encontro Python en el PATH.",
                "    pause",
                "    exit /b 1",
                ")",
                "for /f %%P in ('python -c \"import socket; s=socket.socket(); s.bind(('127.0.0.1',0)); print(s.getsockname()[1]); s.close()\"') do set \"PORT=%%P\"",
                "if not defined PORT (",
                "    echo [ERROR] No se pudo obtener un puerto libre.",
                "    pause",
                "    exit /b 1",
                ")",
                "echo Sirviendo en http://127.0.0.1:%PORT%/ (cierra esta ventana para detener)",
                "start \"\" \"http://127.0.0.1:%PORT%/\"",
                "python -m http.server %PORT% --bind 127.0.0.1",
                ""
        );
        Files.writeString(script, content, StandardCharsets.UTF_8);
        return script;
    }

    private static String buscarNpmDir() {
        List<Path> candidatos = new ArrayList<>();
        String path = GitHubLauncherApp.effectivePath();
        if (path != null) {
            for (String d : path.split(File.pathSeparator)) {
                if (!d.isBlank()) candidatos.add(Paths.get(d.trim()));
            }
        }
        candidatos.add(Paths.get("C:\\Program Files\\nodejs"));
        candidatos.add(Paths.get("C:\\Program Files (x86)\\nodejs"));
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null && !localAppData.isBlank()) {
            candidatos.add(Paths.get(localAppData, "Programs", "nodejs"));
            candidatos.add(Paths.get(localAppData, "Volta", "bin"));
        }
        for (Path c : candidatos) {
            try {
                if (Files.exists(c.resolve("npm.cmd"))) {
                    return c.toString();
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static Path empaquetarTauriV2(BuildStrategy.BuildContext ctx, Path webDistDir) throws Exception {
        String cargoDir = buscarCargoDir();
        if (cargoDir == null) {
            throw new ToolchainInfo.MissingToolchainException(ToolchainInfo.RUST,
                    "Para empaquetar la web como .exe de escritorio (Tauri v2) falta Rust (cargo / rustc).");
        }
        if (!tieneMsvcBuildTools()) {
            throw new ToolchainInfo.MissingToolchainException(ToolchainInfo.MSVC_BUILD_TOOLS,
                    "Para compilar Tauri v2 en Windows faltan las C++ Build Tools de Visual Studio (cl.exe / Windows SDK).");
        }

        String slug = ctx.repoName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        if (slug.isBlank()) slug = "app_web";
        String binName = slug;

        Path tauriDir = ctx.repoDir().resolve("_tauri_wrapper");
        GitHubLauncherApp.borrarDirectorio(tauriDir);
        Files.createDirectories(tauriDir.resolve("src"));
        Files.createDirectories(tauriDir.resolve("capabilities"));
        Files.createDirectories(tauriDir.resolve("icons"));
        copiarOCrearIcono(ctx, tauriDir.resolve("icons").resolve("icon.ico"));

        String cargoToml = String.join("\n",
                "[package]",
                "name = \"" + binName + "\"",
                "version = \"0.1.0\"",
                "edition = \"2021\"",
                "",
                "[build-dependencies]",
                "tauri-build = { version = \"2\", features = [] }",
                "",
                "[dependencies]",
                "tauri = { version = \"2\", features = [] }",
                ""
        );
        Files.writeString(tauriDir.resolve("Cargo.toml"), cargoToml, StandardCharsets.UTF_8);

        Files.writeString(tauriDir.resolve("build.rs"),
                "fn main() {\n    tauri_build::build()\n}\n", StandardCharsets.UTF_8);

        Files.writeString(tauriDir.resolve("src").resolve("main.rs"),
                "#![cfg_attr(not(debug_assertions), windows_subsystem = \"windows\")]\n\n"
                        + "fn main() {\n"
                        + "    tauri::Builder::default()\n"
                        + "        .run(tauri::generate_context!())\n"
                        + "        .expect(\"error while running tauri application\");\n"
                        + "}\n",
                StandardCharsets.UTF_8);

        Path localDist = tauriDir.resolve("dist");
        GitHubLauncherApp.borrarDirectorio(localDist);
        Files.createDirectories(localDist);
        copiarDirectorio(webDistDir, localDist, false);
        String distPathJson = "dist";
        String safeTitle = ctx.repoName().replace("\\", "\\\\").replace("\"", "\\\"");
        String tauriConf = String.join("\n",
                "{",
                "  \"$schema\": \"https://schema.tauri.app/config/2\",",
                "  \"productName\": \"" + safeTitle + "\",",
                "  \"version\": \"0.1.0\",",
                "  \"identifier\": \"com.actualizador." + slug + "\",",
                "  \"build\": {",
                "    \"frontendDist\": \"" + distPathJson + "\"",
                "  },",
                "  \"app\": {",
                "    \"windows\": [",
                "      {",
                "        \"title\": \"" + safeTitle + "\",",
                "        \"width\": 1200,",
                "        \"height\": 800,",
                "        \"resizable\": true",
                "      }",
                "    ],",
                "    \"security\": {",
                "      \"csp\": null",
                "    }",
                "  },",
                "  \"bundle\": {",
                "    \"active\": false",
                "  }",
                "}",
                ""
        );
        Files.writeString(tauriDir.resolve("tauri.conf.json"), tauriConf, StandardCharsets.UTF_8);

        String capJson = String.join("\n",
                "{",
                "  \"$schema\": \"https://schema.tauri.app/config/2\",",
                "  \"identifier\": \"default\",",
                "  \"windows\": [\"main\"],",
                "  \"permissions\": [\"core:default\"]",
                "}",
                ""
        );
        Files.writeString(tauriDir.resolve("capabilities").resolve("default.json"), capJson, StandardCharsets.UTF_8);

        ctx.log().accept("Compilando .exe de escritorio con Tauri v2 (la primera vez tarda unos minutos)...");
        String pathActual = GitHubLauncherApp.effectivePath();
        Map<String, String> rustEnv = new HashMap<>();
        rustEnv.put("PATH", cargoDir + ";" + pathActual);

        Path cargoExe = Paths.get(cargoDir, "cargo.exe");
        int code = ctx.runCmd().run(tauriDir.toFile(), rustEnv, StandardCharsets.UTF_8,
                cargoExe.toString(), "build", "--release", "--features", "tauri/custom-protocol");
        if (code != 0) {
            throw new RuntimeException("Fallo al compilar con Tauri v2 (cargo build --release). Mira el log.");
        }

        Path releaseDir = tauriDir.resolve("target").resolve("release");
        Path exeGenerado = releaseDir.resolve(binName + ".exe");
        if (!Files.exists(exeGenerado)) {
            throw new RuntimeException("Cargo termino pero no se encontro " + exeGenerado.getFileName());
        }

        Path desktopDest = ctx.destinoFinal().resolve("desktop");
        ctx.log().accept("Instalando " + ctx.repoName() + ".exe en " + desktopDest + "...");
        GitHubLauncherApp.borrarDirectorio(desktopDest);
        Files.createDirectories(desktopDest);
        Path destinoExe = desktopDest.resolve(ctx.repoName() + ".exe");
        Files.copy(exeGenerado, destinoExe, StandardCopyOption.REPLACE_EXISTING);
        return destinoExe;
    }

    private static String buscarCargoDir() {
        List<Path> candidatos = new ArrayList<>();
        String path = GitHubLauncherApp.effectivePath();
        if (path != null) {
            for (String d : path.split(File.pathSeparator)) {
                if (!d.isBlank()) candidatos.add(Paths.get(d.trim()));
            }
        }
        String home = System.getProperty("user.home");
        if (home != null && !home.isBlank()) {
            candidatos.add(Paths.get(home, ".cargo", "bin"));
        }
        for (Path c : candidatos) {
            try {
                if (Files.isRegularFile(c.resolve("cargo.exe")) && Files.isRegularFile(c.resolve("rustc.exe"))) {
                    return c.toString();
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static boolean tieneMsvcBuildTools() {
        if (existeEnPath("cl")) return true;
        Path vswhere = Paths.get("C:\\Program Files (x86)\\Microsoft Visual Studio\\Installer\\vswhere.exe");
        if (!Files.isRegularFile(vswhere)) return false;
        try {
            Process p = new ProcessBuilder(
                    vswhere.toString(),
                    "-latest",
                    "-products", "*",
                    "-requires", "Microsoft.VisualStudio.Component.VC.Tools.x86.x64",
                    "-property", "installationPath"
            ).redirectErrorStream(true).start();
            String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            return p.waitFor() == 0 && !output.isBlank();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void crearIconoMinimo(Path iconPath) throws IOException {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(32, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = img.createGraphics();
        g.setColor(new java.awt.Color(45, 118, 224));
        g.fillRoundRect(2, 2, 28, 28, 8, 8);
        g.dispose();

        java.io.ByteArrayOutputStream pngOut = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", pngOut);
        byte[] png = pngOut.toByteArray();

        java.nio.ByteBuffer ico = java.nio.ByteBuffer.allocate(6 + 16 + png.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        ico.putShort((short) 0); // reserved
        ico.putShort((short) 1); // type: icon
        ico.putShort((short) 1); // image count
        ico.put((byte) 32);      // width
        ico.put((byte) 32);      // height
        ico.put((byte) 0);       // colors
        ico.put((byte) 0);       // reserved
        ico.putShort((short) 1); // color planes
        ico.putShort((short) 32);// bits per pixel
        ico.putInt(png.length);  // image size
        ico.putInt(22);          // offset
        ico.put(png);
        Files.write(iconPath, ico.array());
    }

    private static void copiarOCrearIcono(BuildStrategy.BuildContext ctx, Path destinoIcono) throws IOException {
        Path repoDir = ctx.repoDir();
        String[] rutasPrioritarias = {
                "src-tauri/icons/icon.ico",
                "public/favicon.ico",
                "public/icon.ico",
                "assets/icon.ico",
                "favicon.ico",
                "icon.ico"
        };
        for (String rel : rutasPrioritarias) {
            Path candidato = repoDir.resolve(rel.replace("/", File.separator));
            if (Files.isRegularFile(candidato)) {
                ctx.log().accept("Usando icono del repositorio: " + rel);
                Files.copy(candidato, destinoIcono, StandardCopyOption.REPLACE_EXISTING);
                return;
            }
        }
        try (var stream = Files.walk(repoDir)) {
            Path encontrado = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ico"))
                    .filter(p -> {
                        String rel = repoDir.relativize(p).toString().replace('\\', '/').toLowerCase(Locale.ROOT);
                        return !rel.startsWith(".git/")
                                && !rel.startsWith("node_modules/")
                                && !rel.startsWith("_tauri_wrapper/")
                                && !rel.startsWith("_static_dist/");
                    })
                    .findFirst()
                    .orElse(null);
            if (encontrado != null) {
                ctx.log().accept("Usando icono encontrado: " + repoDir.relativize(encontrado));
                Files.copy(encontrado, destinoIcono, StandardCopyOption.REPLACE_EXISTING);
                return;
            }
        } catch (Exception ignored) {
        }
        ctx.log().accept("No se encontro .ico en el repositorio; usando icono predeterminado.");
        crearIconoMinimo(destinoIcono);
    }
}