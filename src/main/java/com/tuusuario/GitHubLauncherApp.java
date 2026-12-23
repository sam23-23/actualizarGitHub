package com.tuusuario;

import javax.swing.*;
import java.awt.*;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GitHubLauncherApp extends JFrame {

    private static final String TOKEN = leerToken();
    private static volatile String runtimePath = System.getenv("PATH") == null ? "" : System.getenv("PATH");

    static String effectivePath() {
        return runtimePath == null ? "" : runtimePath;
    }

    static void refrescarPathDesdeWindows() {
        try {
            Process p = new ProcessBuilder(
                    "powershell.exe", "-NoProfile", "-Command",
                    "([Environment]::GetEnvironmentVariable('Path','Machine') + ';' + [Environment]::GetEnvironmentVariable('Path','User'))"
            ).redirectErrorStream(true).start();
            String fresh = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (p.waitFor() == 0 && !fresh.isBlank()) {
                runtimePath = fresh;
            }
        } catch (Exception ignored) {
        }
    }

    private static final String CARPETA_BASE = "C:\\Programas propios";
    private static final String USER_AGENT = "ActualizadorGitHub-MultiStack";
    private static final int MAX_PAGES = 5;
    private static final Pattern ANSI_PATTERN = Pattern.compile("\\u001B\\[[0-9;?]*[ -/]*[@-~]");
    private static final Pattern GITHUB_USER_PATTERN = Pattern.compile("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$");
    private static final Pattern NEXT_LINK_PATTERN = Pattern.compile("<([^>]+)>;\\s*rel=\"next\"");
    private static final DateTimeFormatter RESET_FMT = DateTimeFormatter.ofPattern("HH:mm");

    private static String leerToken() {
        String raw = System.getenv("GITHUB_TOKEN");
        if (raw == null) return "";
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? "" : trimmed;
    }

    private static boolean hasToken() {
        return !TOKEN.isEmpty();
    }

    private JRadioButton rbToken;
    private JRadioButton rbPublico;
    private JTextField txtPerfilPublico;
    private JButton btnCargarRepos;
    private JLabel lblRepos;
    private JComboBox<RepoInfo> comboRepos;
    private JButton btnActualizar;
    private JTextArea logArea;
    private JLabel statusLabel;
    private JCheckBox chkModoEscritorioWeb;
    private int loadSeq = 0;

    public GitHubLauncherApp() {
        setTitle("Actualizador GitHub Multi-Stack");
        setSize(600, 480);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(10, 10));

        JPanel topPanel = new JPanel(new GridBagLayout());
        topPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 0, 10));
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.insets = new Insets(2, 0, 2, 0);

        gbc.gridy = 0;
        JPanel modePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        rbToken = new JRadioButton("Mi cuenta (GITHUB_TOKEN)");
        rbPublico = new JRadioButton("Perfil publico (URL o usuario)");
        ButtonGroup bgModo = new ButtonGroup();
        bgModo.add(rbToken);
        bgModo.add(rbPublico);
        modePanel.add(rbToken);
        modePanel.add(Box.createHorizontalStrut(14));
        modePanel.add(rbPublico);
        topPanel.add(modePanel, gbc);

        gbc.gridy = 1;
        JPanel profilePanel = new JPanel(new BorderLayout(6, 0));
        txtPerfilPublico = new JTextField();
        txtPerfilPublico.setToolTipText("Ejemplo: https://github.com/sam23-23, https://github.com/sam23-23?tab=repositories o sam23-23");
        btnCargarRepos = new JButton("Cargar repos");
        profilePanel.add(txtPerfilPublico, BorderLayout.CENTER);
        profilePanel.add(btnCargarRepos, BorderLayout.EAST);
        topPanel.add(profilePanel, gbc);

        gbc.gridy = 2;
        gbc.insets = new Insets(6, 0, 2, 0);
        lblRepos = new JLabel("Selecciona un repositorio:");
        topPanel.add(lblRepos, gbc);

        gbc.gridy = 3;
        gbc.insets = new Insets(2, 0, 2, 0);
        comboRepos = new JComboBox<>();
        topPanel.add(comboRepos, gbc);

        gbc.gridy = 4;
        chkModoEscritorioWeb = new JCheckBox("Apps web: empaquetar como .exe de escritorio (Tauri v2)");
        topPanel.add(chkModoEscritorioWeb, gbc);

        gbc.gridy = 5;
        gbc.insets = new Insets(4, 0, 4, 0);
        btnActualizar = new JButton("Descargar, compilar y actualizar");
        btnActualizar.setEnabled(false);
        topPanel.add(btnActualizar, gbc);

        add(topPanel, BorderLayout.NORTH);

        logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane scrollPane = new JScrollPane(logArea);
        scrollPane.setBorder(BorderFactory.createTitledBorder("Progreso"));
        add(scrollPane, BorderLayout.CENTER);

        statusLabel = new JLabel("Listo.");
        statusLabel.setBorder(BorderFactory.createEmptyBorder(0, 10, 10, 10));
        add(statusLabel, BorderLayout.SOUTH);

        boolean iniciarConToken = hasToken();
        rbToken.setSelected(iniciarConToken);
        rbPublico.setSelected(!iniciarConToken);

        rbToken.addActionListener(e -> aplicarEstadoModo(true));
        rbPublico.addActionListener(e -> aplicarEstadoModo(false));
        btnCargarRepos.addActionListener(e -> cargarDesdeControles());
        txtPerfilPublico.addActionListener(e -> {
            if (rbPublico.isSelected()) {
                cargarDesdeControles();
            }
        });
        btnActualizar.addActionListener(e -> iniciarProceso());

        if (iniciarConToken) {
            aplicarEstadoModo(true);
        } else {
            txtPerfilPublico.setEnabled(true);
            btnCargarRepos.setText("Cargar repos");
            lblRepos.setText("Selecciona un repositorio publico:");
            statusLabel.setText("Sin GITHUB_TOKEN: pega un perfil publico y pulsa 'Cargar repos'.");
            logArea.append("Modo perfil publico activo (no se detecto GITHUB_TOKEN).\n");
            logArea.append("Formatos validos: https://github.com/usuario | https://github.com/usuario?tab=repositories | usuario\n");
            SwingUtilities.invokeLater(() -> txtPerfilPublico.requestFocusInWindow());
        }
    }

    private void aplicarEstadoModo(boolean modoToken) {
        loadSeq++;
        comboRepos.removeAllItems();
        btnActualizar.setEnabled(false);

        if (modoToken) {
            txtPerfilPublico.setEnabled(false);
            btnCargarRepos.setText("Recargar repos");
            lblRepos.setText("Selecciona un repositorio de tu cuenta (GITHUB_TOKEN):");
            if (!hasToken()) {
                mostrarAvisoTokenAusente();
            } else {
                cargarRepositoriosAsync(true, null);
            }
        } else {
            txtPerfilPublico.setEnabled(true);
            btnCargarRepos.setText("Cargar repos");
            lblRepos.setText("Selecciona un repositorio publico:");
            statusLabel.setText("Introduce una URL o usuario publico de GitHub y pulsa 'Cargar repos'.");
            SwingUtilities.invokeLater(() -> txtPerfilPublico.requestFocusInWindow());
        }
    }

    private void cargarDesdeControles() {
        if (rbToken.isSelected()) {
            if (!hasToken()) {
                mostrarAvisoTokenAusente();
                return;
            }
            cargarRepositoriosAsync(true, null);
            return;
        }
        try {
            String usuario = parsearUsuarioGitHub(txtPerfilPublico.getText());
            cargarRepositoriosAsync(false, usuario);
        } catch (IllegalArgumentException ex) {
            statusLabel.setText("Perfil de GitHub no valido.");
            logArea.append("[ERROR] " + ex.getMessage() + "\n");
            JOptionPane.showMessageDialog(GitHubLauncherApp.this, ex.getMessage(), "URL o usuario no valido", JOptionPane.WARNING_MESSAGE);
        }
    }

    private void mostrarAvisoTokenAusente() {
        String msg = "No se encontro la variable de entorno GITHUB_TOKEN (o esta vacia).\n"
                + "Puedes definirla en Windows y reiniciar la app, o cambiar al modo 'Perfil publico' para acceder a repositorios publicos sin token.";
        btnActualizar.setEnabled(false);
        statusLabel.setText("Falta GITHUB_TOKEN (usa 'Perfil publico' o define la variable).");
        logArea.append("[AVISO] " + msg + "\n");
        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(
                GitHubLauncherApp.this, msg, "GITHUB_TOKEN ausente", JOptionPane.WARNING_MESSAGE));
    }

    private void cargarRepositoriosAsync(boolean useToken, String publicUsername) {
        final int mySeq = ++loadSeq;
        comboRepos.removeAllItems();
        btnActualizar.setEnabled(false);
        statusLabel.setText(useToken
                ? "Conectando con GitHub (GITHUB_TOKEN)..."
                : "Cargando repositorios publicos de " + publicUsername + "...");

        new SwingWorker<LoadResult, Void>() {
            @Override
            protected LoadResult doInBackground() throws Exception {
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(10))
                        .build();

                List<RepoInfo> lista = new ArrayList<>();
                String nextUrl = useToken
                        ? "https://api.github.com/user/repos?per_page=100&sort=updated"
                        : "https://api.github.com/users/" + publicUsername + "/repos?per_page=100&type=owner&sort=updated";
                boolean truncated = false;

                for (int page = 1; page <= MAX_PAGES && nextUrl != null; page++) {
                    if (!nextUrl.startsWith("https://api.github.com/")) {
                        throw new RuntimeException("URL de paginacion inesperada de GitHub.");
                    }
                    HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                            .uri(URI.create(nextUrl))
                            .timeout(Duration.ofSeconds(15))
                            .header("Accept", "application/vnd.github+json")
                            .header("User-Agent", USER_AGENT)
                            .GET();
                    if (useToken) {
                        reqBuilder.header("Authorization", "Bearer " + TOKEN);
                    }

                    HttpResponse<String> response = client.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    int code = response.statusCode();
                    if (code == 404 && !useToken) {
                        throw new RuntimeException("No existe el usuario u organizacion de GitHub: " + publicUsername);
                    }
                    if (code == 401 && useToken) {
                        throw new RuntimeException("Error HTTP 401: GITHUB_TOKEN invalido o caducado.");
                    }
                    if (code == 403 || code == 429) {
                        throw new RuntimeException(construirMensajeRateLimit(response, useToken));
                    }
                    if (code != 200) {
                        throw new RuntimeException("Error HTTP " + code + " al consultar GitHub."
                                + (useToken ? " Revisa el token." : ""));
                    }

                    lista.addAll(parseReposFromJson(response.body(), useToken, useToken));
                    nextUrl = extraerNextLink(response.headers().firstValue("Link").orElse(""));
                    if (nextUrl != null && page == MAX_PAGES) {
                        truncated = true;
                    }
                }

                lista.sort(Comparator.comparing(r -> r.name.toLowerCase(Locale.ROOT)));
                return new LoadResult(lista, truncated);
            }

            @Override
            protected void done() {
                if (mySeq != loadSeq) return;
                try {
                    LoadResult res = get();
                    for (RepoInfo r : res.repos()) {
                        comboRepos.addItem(r);
                    }
                    if (!useToken) {
                        lblRepos.setText("Repositorios publicos de " + publicUsername + ":");
                    }
                    String sufijoTrunc = res.truncated() ? " (mostrando los primeros " + (MAX_PAGES * 100) + ")" : "";
                    if (res.repos().isEmpty()) {
                        statusLabel.setText(useToken
                                ? "No se encontraron repositorios en tu cuenta."
                                : "No se encontraron repositorios publicos para " + publicUsername + ".");
                        logArea.append("> " + statusLabel.getText() + "\n");
                    } else {
                        statusLabel.setText((useToken ? "Repositorios cargados: " : "Repositorios publicos cargados: ")
                                + res.repos().size() + sufijoTrunc);
                        logArea.append("> " + statusLabel.getText()
                                + (useToken ? "" : " (perfil: " + publicUsername + ")") + "\n");
                    }
                    btnActualizar.setEnabled(!res.repos().isEmpty());
                } catch (Exception ex) {
                    Throwable c = ex.getCause() != null ? ex.getCause() : ex;
                    statusLabel.setText("Error al conectar con GitHub.");
                    logArea.append("[ERROR] " + c.getMessage() + "\n");
                    JOptionPane.showMessageDialog(GitHubLauncherApp.this, c.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private static String construirMensajeRateLimit(HttpResponse<String> response, boolean useToken) {
        String remaining = response.headers().firstValue("X-RateLimit-Remaining").orElse("");
        if ("0".equals(remaining)) {
            String resetRaw = response.headers().firstValue("X-RateLimit-Reset").orElse("");
            String horaReset = "";
            try {
                if (!resetRaw.isBlank()) {
                    long epoch = Long.parseLong(resetRaw.trim());
                    horaReset = " (se restablece aprox. a las "
                            + Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault()).format(RESET_FMT)
                            + ")";
                }
            } catch (Exception ignored) {
            }
            if (useToken) {
                return "Limite de peticiones de la API de GitHub alcanzado" + horaReset + ".";
            }
            return "Limite horario de la API publica de GitHub alcanzado (60 peticiones/hora sin token)" + horaReset
                    + ". Espera un poco o usa el modo 'Mi cuenta (GITHUB_TOKEN)'.";
        }
        return "Error HTTP " + response.statusCode() + " al consultar GitHub."
                + (useToken ? " Revisa los permisos del token." : " Acceso rechazado.");
    }

    private static String extraerNextLink(String linkHeader) {
        if (linkHeader == null || linkHeader.isBlank()) return null;
        Matcher m = NEXT_LINK_PATTERN.matcher(linkHeader);
        if (m.find()) {
            String candidate = m.group(1).trim();
            if (candidate.startsWith("https://api.github.com/")) {
                return candidate;
            }
        }
        return null;
    }

    static String parsearUsuarioGitHub(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            throw new IllegalArgumentException("Introduce una URL de perfil de GitHub o un nombre de usuario.");
        }
        String s = rawInput.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://")) {
            throw new IllegalArgumentException("Usa HTTPS en el enlace (ejemplo: https://github.com/usuario).");
        }
        if (lower.startsWith("github.com/") || lower.startsWith("www.github.com/")) {
            s = "https://" + s;
            lower = s.toLowerCase(Locale.ROOT);
        }
        if (!lower.contains("://") && !s.contains("/") && !s.contains("?") && !s.contains("#")) {
            if (GITHUB_USER_PATTERN.matcher(s).matches()) {
                return s;
            }
            throw new IllegalArgumentException("Nombre de usuario de GitHub no valido: " + s);
        }

        URI uri;
        try {
            uri = URI.create(s);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("La URL introducida no es valida: " + s);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("Solo se aceptan enlaces HTTPS de github.com.");
        }
        if (uri.getUserInfo() != null || uri.getPort() != -1) {
            throw new IllegalArgumentException("La URL de GitHub no debe incluir credenciales ni puerto personalizado.");
        }
        String host = uri.getHost();
        if (host == null || (!host.equalsIgnoreCase("github.com") && !host.equalsIgnoreCase("www.github.com"))) {
            throw new IllegalArgumentException("Solo se admiten perfiles de https://github.com/.");
        }

        String path = uri.getPath() == null ? "" : uri.getPath();
        while (path.startsWith("/")) path = path.substring(1);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);

        if (path.isEmpty()) {
            throw new IllegalArgumentException("La URL no incluye un nombre de usuario (ejemplo: https://github.com/sam23-23).");
        }
        if (path.contains("/")) {
            throw new IllegalArgumentException("Introduce la URL del perfil (ejemplo: https://github.com/sam23-23), no la de un repositorio o subpagina.");
        }
        if (!GITHUB_USER_PATTERN.matcher(path).matches()) {
            throw new IllegalArgumentException("Nombre de usuario de GitHub no valido en la URL: " + path);
        }
        return path;
    }

    private static boolean esCloneUrlGithubValida(String url) {
        if (url == null || url.isBlank()) return false;
        try {
            URI u = URI.create(url.trim());
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            if (!"github.com".equalsIgnoreCase(u.getHost())) return false;
            if (u.getUserInfo() != null || u.getPort() != -1) return false;
            if (u.getQuery() != null || u.getFragment() != null) return false;
            String path = u.getPath();
            if (path == null || !path.startsWith("/") || !path.endsWith(".git")) return false;
            String[] parts = path.substring(1).split("/");
            return parts.length == 2 && !parts[0].isBlank() && parts[1].length() > 4;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean esNombreRepoSeguro(String name) {
        return name != null
                && !name.isBlank()
                && !name.equals(".")
                && !name.equals("..")
                && !name.contains("/")
                && !name.contains("\\")
                && !name.contains(":");
    }

    private static List<RepoInfo> parseReposFromJson(String json, boolean includePrivate, boolean useToken) {
        Object root = new SimpleJsonParser(json).parse();
        if (!(root instanceof List<?> items)) {
            throw new RuntimeException("Respuesta JSON inesperada de la API de GitHub.");
        }
        List<RepoInfo> lista = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> map)) continue;
            Object privObj = map.get("private");
            if (!includePrivate && !Boolean.FALSE.equals(privObj)) continue;
            Object nameObj = map.get("name");
            Object urlObj = map.get("clone_url");
            if (nameObj instanceof String name && urlObj instanceof String cloneUrl) {
                lista.add(new RepoInfo(name, cloneUrl, useToken));
            }
        }
        return lista;
    }

    private void iniciarProceso() {
        RepoInfo repo = (RepoInfo) comboRepos.getSelectedItem();
        if (repo == null) return;
        if (repo.useToken && !hasToken()) {
            mostrarAvisoTokenAusente();
            return;
        }

        rbToken.setEnabled(false);
        rbPublico.setEnabled(false);
        txtPerfilPublico.setEnabled(false);
        btnCargarRepos.setEnabled(false);
        btnActualizar.setEnabled(false);
        comboRepos.setEnabled(false);
        chkModoEscritorioWeb.setEnabled(false);
        logArea.setText("");

        new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() throws Exception {
                if (!esNombreRepoSeguro(repo.name)) {
                    throw new RuntimeException("Nombre de repositorio no seguro: " + repo.name);
                }
                if (!esCloneUrlGithubValida(repo.cloneUrl)) {
                    throw new RuntimeException("URL de repositorio no permitida: solo se acepta https://github.com/<usuario>/<repo>.git");
                }

                Path tempDir = Paths.get(System.getProperty("java.io.tmpdir"), "java_auto_build");
                Path destinoFinal = Paths.get(CARPETA_BASE, repo.name);
                String exeName = repo.name + ".exe";

                publish("Cerrando " + exeName + " si estaba abierto...");
                cerrarProceso(exeName);

                publish("Clonando repositorio" + (repo.useToken ? ": " : " publico: ") + repo.name + "...");
                borrarDirectorio(tempDir);

                Map<String, String> gitEnv = new HashMap<>();
                gitEnv.put("GIT_TERMINAL_PROMPT", "0");
                if (repo.useToken) {
                    String basicAuth = Base64.getEncoder()
                            .encodeToString(("x-access-token:" + TOKEN).getBytes(StandardCharsets.UTF_8));
                    gitEnv.put("GIT_CONFIG_COUNT", "2");
                    gitEnv.put("GIT_CONFIG_KEY_0", "http.https://github.com/.extraheader");
                    gitEnv.put("GIT_CONFIG_VALUE_0", "AUTHORIZATION: basic " + basicAuth);
                    gitEnv.put("GIT_CONFIG_KEY_1", "credential.helper");
                    gitEnv.put("GIT_CONFIG_VALUE_1", "");
                } else {
                    gitEnv.put("GIT_CONFIG_COUNT", "1");
                    gitEnv.put("GIT_CONFIG_KEY_0", "credential.helper");
                    gitEnv.put("GIT_CONFIG_VALUE_0", "");
                }

                if (ejecutarComando(new File("."), gitEnv, StandardCharsets.UTF_8,
                        "git", "clone", "--depth", "1", repo.cloneUrl, tempDir.toString()) != 0) {
                    throw new RuntimeException(repo.useToken
                            ? "Fallo al ejecutar git clone. Revisa el token y que git este instalado."
                            : "Fallo al ejecutar git clone. Comprueba que el repositorio siga siendo publico y que git este instalado.");
                }

                publish("Detectando stack del repositorio...");
                BuildStrategy strategy = BuildStrategies.defaults().stream()
                        .filter(s -> s.matches(tempDir))
                        .findFirst()
                        .orElseThrow(() -> new RuntimeException(
                                "No se reconocio el tipo de proyecto en el repositorio."));
                publish("Stack detectado: " + strategy.displayName());

                BuildStrategy.BuildContext ctx = new BuildStrategy.BuildContext(
                        repo.name,
                        tempDir,
                        destinoFinal,
                        this::publish,
                        GitHubLauncherApp.this::ejecutarComando,
                        repo.useToken ? TOKEN : "",
                        chkModoEscritorioWeb.isSelected()
                );
                Path launchTarget = strategy.buildAndInstall(ctx);

                publish("Actualizacion completada. Abriendo " + launchTarget.getFileName() + "...");
                File launchDir = launchTarget.getParent() != null
                        ? launchTarget.getParent().toFile()
                        : destinoFinal.toFile();
                if (launchTarget.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".cmd")) {
                    new ProcessBuilder("cmd.exe", "/c", "start", "", launchTarget.toString())
                            .directory(launchDir)
                            .start();
                } else {
                    new ProcessBuilder(launchTarget.toString())
                            .directory(launchDir)
                            .start();
                }
                return null;
            }

            @Override
            protected void process(List<String> chunks) {
                for (String msg : chunks) {
                    statusLabel.setText(msg);
                    logArea.append("> " + msg + "\n");
                }
            }

            @Override
            protected void done() {
                try {
                    get();
                    JOptionPane.showMessageDialog(GitHubLauncherApp.this, "Aplicacion actualizada y ejecutada con exito.");
                    System.exit(0);
                } catch (Exception ex) {
                    Throwable c = ex.getCause() != null ? ex.getCause() : ex;
                    statusLabel.setText("Error en el proceso.");
                    logArea.append("\n[ERROR] " + c.getMessage() + "\n");
                    if (c instanceof ToolchainInfo.MissingToolchainException mte) {
                        mostrarDialogoToolchain(mte);
                    } else {
                        JOptionPane.showMessageDialog(GitHubLauncherApp.this, c.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
                    }
                    rbToken.setEnabled(true);
                    rbPublico.setEnabled(true);
                    txtPerfilPublico.setEnabled(rbPublico.isSelected());
                    btnCargarRepos.setEnabled(true);
                    comboRepos.setEnabled(true);
                    chkModoEscritorioWeb.setEnabled(true);
                    btnActualizar.setEnabled(comboRepos.getItemCount() > 0);
                }
            }
        }.execute();
    }

    private void cerrarProceso(String exe) {
        try {
            ProcessBuilder pb = new ProcessBuilder("taskkill", "/F", "/IM", exe);
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.start().waitFor();
        } catch (Exception ignored) {
        }
    }

    private int ejecutarComando(File directorio, Map<String, String> extraEnv, Charset charset, String... comando) throws Exception {
        return ejecutarComando(directorio, extraEnv, charset, null, comando);
    }

    private int ejecutarComando(File directorio, Map<String, String> extraEnv, Charset charset, Consumer<String> lineListener, String... comando) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(comando);
        pb.directory(directorio);
        pb.redirectErrorStream(true);

        String javaHome = detectarJdk();
        Map<String, String> env = pb.environment();
        String pathActual = effectivePath();
        if (javaHome != null && !javaHome.isBlank()) {
            env.put("JAVA_HOME", javaHome);
            env.put("PATH", javaHome + "\\bin;" + pathActual);
        } else {
            env.put("PATH", pathActual);
        }
        env.put("GIT_TERMINAL_PROMPT", "0");
        if (extraEnv != null && !extraEnv.isEmpty()) {
            env.putAll(extraEnv);
        }
        env.put("NO_COLOR", "1");

        Charset efectivo = charset != null ? charset : StandardCharsets.UTF_8;
        Process p = pb.start();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(p.getInputStream(), efectivo))) {
            String linea;
            while ((linea = reader.readLine()) != null) {
                final String l = limpiarLineaLog(linea);
                if (lineListener != null) {
                    lineListener.accept(l);
                }
                SwingUtilities.invokeLater(() -> {
                    logArea.append(l + "\n");
                    logArea.setCaretPosition(logArea.getDocument().getLength());
                });
            }
        }
        return p.waitFor();
    }

    private static String limpiarLineaLog(String linea) {
        String limpia = ANSI_PATTERN.matcher(linea).replaceAll("");
        if (hasToken()) {
            limpia = limpia.replace(TOKEN, "***");
        }
        return limpia;
    }

    static void borrarDirectorio(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        List<Path> rutas;
        try (var stream = Files.walk(dir)) {
            rutas = stream.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path p : rutas) {
            File f = p.toFile();
            if (f.exists() && !f.canWrite()) {
                if (!f.setWritable(true) && !f.canWrite()) {
                    throw new IOException("No se pudo habilitar escritura en: " + p.toAbsolutePath());
                }
            }
            if (f.exists() && !f.delete()) {
                throw new IOException("No se pudo eliminar la ruta (bloqueada o en uso): " + p.toAbsolutePath());
            }
        }
    }

    private record LoadResult(List<RepoInfo> repos, boolean truncated) {}

    static class RepoInfo {
        final String name;
        final String cloneUrl;
        final boolean useToken;

        RepoInfo(String name, String cloneUrl, boolean useToken) {
            this.name = name;
            this.cloneUrl = cloneUrl;
            this.useToken = useToken;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private static final class SimpleJsonParser {
        private final String s;
        private int pos = 0;

        SimpleJsonParser(String s) {
            this.s = s == null ? "" : s;
        }

        Object parse() {
            skipWs();
            Object val = parseValue();
            skipWs();
            return val;
        }

        private void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        private Object parseValue() {
            if (pos >= s.length()) {
                throw new IllegalArgumentException("Fin inesperado de JSON.");
            }
            char c = s.charAt(pos);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> {
                    expect("true");
                    yield Boolean.TRUE;
                }
                case 'f' -> {
                    expect("false");
                    yield Boolean.FALSE;
                }
                case 'n' -> {
                    expect("null");
                    yield null;
                }
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield parseNumber();
                    }
                    throw new IllegalArgumentException("Caracter JSON inesperado '" + c + "' en posicion " + pos);
                }
            };
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // '{'
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWs();
                String key = parseString();
                skipWs();
                expect(":");
                skipWs();
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (pos >= s.length()) {
                    throw new IllegalArgumentException("Objeto JSON sin cerrar.");
                }
                char sep = s.charAt(pos++);
                if (sep == '}') break;
                if (sep != ',') {
                    throw new IllegalArgumentException("Se esperaba ',' o '}' en posicion " + (pos - 1));
                }
            }
            return map;
        }

        private List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            pos++; // '['
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (true) {
                skipWs();
                list.add(parseValue());
                skipWs();
                if (pos >= s.length()) {
                    throw new IllegalArgumentException("Array JSON sin cerrar.");
                }
                char sep = s.charAt(pos++);
                if (sep == ']') break;
                if (sep != ',') {
                    throw new IllegalArgumentException("Se esperaba ',' o ']' en posicion " + (pos - 1));
                }
            }
            return list;
        }

        private String parseString() {
            expect("\"");
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= s.length()) {
                        throw new IllegalArgumentException("Escape JSON incompleto.");
                    }
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > s.length()) {
                                throw new IllegalArgumentException("Escape unicode JSON incompleto.");
                            }
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            pos += 4;
                        }
                        default -> sb.append(esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Cadena JSON sin cerrar.");
        }

        private String parseNumber() {
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            while (pos < s.length() && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            if (pos < s.length() && s.charAt(pos) == '.') {
                pos++;
                while (pos < s.length() && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                while (pos < s.length() && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            }
            return s.substring(start, pos);
        }

        private void expect(String literal) {
            if (!s.startsWith(literal, pos)) {
                throw new IllegalArgumentException("Se esperaba '" + literal + "' en posicion " + pos);
            }
            pos += literal.length();
        }
    }

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
        }
        SwingUtilities.invokeLater(() -> new GitHubLauncherApp().setVisible(true));
    }

    private void mostrarDialogoToolchain(ToolchainInfo.MissingToolchainException mte) {
        ToolchainInfo tc = mte.toolchain();
        JDialog dialog = new JDialog(this, "Falta herramienta: " + tc.displayName(), true);
        dialog.setLayout(new BorderLayout(10, 10));
        dialog.setSize(560, 270);
        dialog.setLocationRelativeTo(this);

        String texto = mte.getMessage() + "\n\n"
                + tc.description() + "\n\n"
                + "Pagina oficial: " + tc.officialUrl() + "\n"
                + "Comando (PowerShell): " + tc.installCommand() + "\n\n"
                + "Tras instalarlo, pulsa 'Reintentar' para recargar el PATH automaticamente (o cierra y vuelve a abrir la app).";

        JTextArea area = new JTextArea(texto);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        area.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        dialog.add(new JScrollPane(area), BorderLayout.CENTER);

        JPanel botones = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        JButton btnWeb = new JButton("Abrir pagina oficial");
        btnWeb.addActionListener(e -> {
            try {
                String url = tc.officialUrl();
                if (url.startsWith("https://") && Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().browse(URI.create(url));
                } else {
                    JOptionPane.showMessageDialog(dialog, "Abre manualmente: " + url);
                }
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(dialog, "No se pudo abrir el navegador: " + ex.getMessage());
            }
        });

        JButton btnCopiar = new JButton("Copiar comando");
        btnCopiar.addActionListener(e -> {
            var sel = new java.awt.datatransfer.StringSelection(tc.installCommand());
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(sel, null);
            btnCopiar.setText("Copiado!");
        });

        JButton btnReintentar = new JButton("Reintentar");
        btnReintentar.addActionListener(e -> {
            dialog.dispose();
            refrescarPathDesdeWindows();
            SwingUtilities.invokeLater(this::iniciarProceso);
        });

        JButton btnCerrar = new JButton("Cerrar");
        btnCerrar.addActionListener(e -> dialog.dispose());

        botones.add(btnWeb);
        botones.add(btnCopiar);
        botones.add(btnReintentar);
        botones.add(btnCerrar);
        dialog.add(botones, BorderLayout.SOUTH);
        dialog.setVisible(true);
    }

    static String detectarJdk() {
        String javacName = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "javac.exe" : "javac";

        String envHome = System.getenv("JAVA_HOME");
        if (envHome != null && !envHome.isBlank() && esJdkValido(Path.of(envHome), javacName)) {
            return envHome;
        }

        String propHome = System.getProperty("java.home");
        if (propHome != null && !propHome.isBlank()) {
            Path p = Path.of(propHome);
            if (esJdkValido(p, javacName)) return p.toString();
            if (p.getParent() != null && esJdkValido(p.getParent(), javacName)) return p.getParent().toString();
        }

        String pathEnv = effectivePath();
        if (pathEnv != null && !pathEnv.isBlank()) {
            for (String dir : pathEnv.split(File.pathSeparator)) {
                if (dir == null || dir.isBlank()) continue;
                try {
                    Path cand = Path.of(dir.trim(), javacName);
                    if (Files.isExecutable(cand)) {
                        Path jdkRoot = cand.toAbsolutePath().normalize().getParent().getParent();
                        if (jdkRoot != null && esJdkValido(jdkRoot, javacName)) return jdkRoot.toString();
                    }
                } catch (Exception ignored) { }
            }
        }

        List<Path> roots = List.of(
                Path.of("C:\\Program Files\\Eclipse Adoptium"),
                Path.of("C:\\Program Files\\Java"),
                Path.of("C:\\Program Files\\Microsoft"),
                Path.of("C:\\Program Files\\Zulu"),
                Path.of(System.getProperty("user.home"), ".jdks")
        );
        for (Path r : roots) {
            if (!Files.isDirectory(r)) continue;
            try (var ds = Files.list(r)) {
                var found = ds.filter(c -> esJdkValido(c, javacName))
                        .sorted(Comparator.comparing(Path::toString).reversed())
                        .findFirst();
                if (found.isPresent()) return found.get().toString();
            } catch (Exception ignored) { }
        }
        return null;
    }

    private static boolean esJdkValido(Path dir, String javacName) {
        try {
            return Files.isRegularFile(dir.resolve("bin").resolve(javacName));
        } catch (Exception ignored) {
            return false;
        }
    }
}