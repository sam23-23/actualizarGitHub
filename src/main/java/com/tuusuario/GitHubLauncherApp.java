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
    private static final Pattern ANSI_PATTERN = Pattern.compile("\\u001B\\[[0-9;?]*[ -/]*[@-~]");

    private static String leerToken() {
        String raw = System.getenv("GITHUB_TOKEN");
        if (raw == null) return "";
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? "" : trimmed;
    }

    private static boolean hasToken() {
        return !TOKEN.isEmpty();
    }

    private JComboBox<RepoInfo> comboRepos;
    private JButton btnActualizar;
    private JTextArea logArea;
    private JLabel statusLabel;
    private JCheckBox chkModoEscritorioWeb;

    public GitHubLauncherApp() {
        setTitle("Actualizador GitHub Multi-Stack");
        setSize(560, 400);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(10, 10));

        JPanel topPanel = new JPanel(new GridLayout(4, 1, 5, 5));
        topPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 0, 10));
        topPanel.add(new JLabel("Selecciona un repositorio de tu GitHub:"));

        comboRepos = new JComboBox<>();
        topPanel.add(comboRepos);

        chkModoEscritorioWeb = new JCheckBox("Apps web: empaquetar como .exe de escritorio (Tauri v2)");
        topPanel.add(chkModoEscritorioWeb);

        btnActualizar = new JButton("Descargar, compilar y actualizar");
        btnActualizar.setEnabled(false);
        topPanel.add(btnActualizar);
        add(topPanel, BorderLayout.NORTH);

        logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane scrollPane = new JScrollPane(logArea);
        scrollPane.setBorder(BorderFactory.createTitledBorder("Progreso"));
        add(scrollPane, BorderLayout.CENTER);

        statusLabel = new JLabel("Conectando con GitHub...");
        statusLabel.setBorder(BorderFactory.createEmptyBorder(0, 10, 10, 10));
        add(statusLabel, BorderLayout.SOUTH);

        btnActualizar.addActionListener(e -> iniciarProceso());
        if (!hasToken()) {
            mostrarErrorTokenAusente();
        } else {
            cargarRepositoriosAsync();
        }
    }

    private void mostrarErrorTokenAusente() {
        String msg = "No se encontro la variable de entorno GITHUB_TOKEN (o esta vacia).\n"
                + "Definela como variable de usuario en Windows y reinicia la aplicacion.";
        btnActualizar.setEnabled(false);
        comboRepos.setEnabled(false);
        chkModoEscritorioWeb.setEnabled(false);
        statusLabel.setText("Falta la variable de entorno GITHUB_TOKEN.");
        logArea.append("[ERROR] " + msg + "\n");
        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(
                GitHubLauncherApp.this, msg, "GITHUB_TOKEN ausente", JOptionPane.ERROR_MESSAGE));
    }

    private void cargarRepositoriosAsync() {
        if (!hasToken()) {
            mostrarErrorTokenAusente();
            return;
        }
        new SwingWorker<List<RepoInfo>, Void>() {
            @Override
            protected List<RepoInfo> doInBackground() throws Exception {
                HttpClient client = HttpClient.newHttpClient();
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create("https://api.github.com/user/repos?per_page=100&sort=updated"))
                        .header("Authorization", "Bearer " + TOKEN)
                        .header("Accept", "application/vnd.github+json")
                        .GET()
                        .build();

                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) {
                    throw new RuntimeException("Error HTTP " + response.statusCode() + " al consultar GitHub. Revisa el token.");
                }

                List<RepoInfo> lista = new ArrayList<>();
                Pattern p = Pattern.compile(
                        "\"name\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"full_name\".*?\"clone_url\"\\s*:\\s*\"([^\"]+\\.git)\"",
                        Pattern.DOTALL);
                Matcher m = p.matcher(response.body());
                while (m.find()) {
                    lista.add(new RepoInfo(m.group(1), m.group(2)));
                }
                lista.sort(Comparator.comparing(r -> r.name.toLowerCase()));
                return lista;
            }

            @Override
            protected void done() {
                try {
                    List<RepoInfo> repos = get();
                    for (RepoInfo r : repos) {
                        comboRepos.addItem(r);
                    }
                    statusLabel.setText("Repositorios cargados: " + repos.size());
                    btnActualizar.setEnabled(!repos.isEmpty());
                } catch (Exception ex) {
                    Throwable c = ex.getCause() != null ? ex.getCause() : ex;
                    statusLabel.setText("Error al conectar con GitHub.");
                    JOptionPane.showMessageDialog(GitHubLauncherApp.this, c.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void iniciarProceso() {
        if (!hasToken()) {
            mostrarErrorTokenAusente();
            return;
        }
        RepoInfo repo = (RepoInfo) comboRepos.getSelectedItem();
        if (repo == null) return;

        btnActualizar.setEnabled(false);
        comboRepos.setEnabled(false);
        chkModoEscritorioWeb.setEnabled(false);
        logArea.setText("");

        new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() throws Exception {
                Path tempDir = Paths.get(System.getProperty("java.io.tmpdir"), "java_auto_build");
                Path destinoFinal = Paths.get(CARPETA_BASE, repo.name);
                String exeName = repo.name + ".exe";

                publish("Cerrando " + exeName + " si estaba abierto...");
                cerrarProceso(exeName);

                publish("Clonando repositorio: " + repo.name + "...");
                if (repo.cloneUrl == null || !repo.cloneUrl.startsWith("https://github.com/")) {
                    throw new RuntimeException("URL de repositorio no permitida: solo se acepta https://github.com/.");
                }
                borrarDirectorio(tempDir);
                String basicAuth = Base64.getEncoder()
                        .encodeToString(("x-access-token:" + TOKEN).getBytes(StandardCharsets.UTF_8));
                Map<String, String> gitEnv = new HashMap<>();
                gitEnv.put("GIT_CONFIG_COUNT", "2");
                gitEnv.put("GIT_CONFIG_KEY_0", "http.https://github.com/.extraheader");
                gitEnv.put("GIT_CONFIG_VALUE_0", "AUTHORIZATION: basic " + basicAuth);
                gitEnv.put("GIT_CONFIG_KEY_1", "credential.helper");
                gitEnv.put("GIT_CONFIG_VALUE_1", "");
                gitEnv.put("GIT_TERMINAL_PROMPT", "0");
                if (ejecutarComando(new File("."), gitEnv, StandardCharsets.UTF_8,
                        "git", "clone", "--depth", "1", repo.cloneUrl, tempDir.toString()) != 0) {
                    throw new RuntimeException("Fallo al ejecutar git clone. Revisa el token y que git este instalado.");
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
                        TOKEN,
                        chkModoEscritorioWeb.isSelected()
                );
                Path launchTarget = strategy.buildAndInstall(ctx);

                publish("Actualizacion completada. Abriendo " + launchTarget.getFileName() + "...");
                File launchDir = launchTarget.getParent() != null
                        ? launchTarget.getParent().toFile()
                        : destinoFinal.toFile();
                if (launchTarget.getFileName().toString().toLowerCase().endsWith(".cmd")) {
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
                    btnActualizar.setEnabled(true);
                    comboRepos.setEnabled(true);
                    chkModoEscritorioWeb.setEnabled(true);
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

        String javaHome = System.getProperty("java.home");
        Map<String, String> env = pb.environment();
        String pathActual = effectivePath();
        env.put("JAVA_HOME", javaHome);
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("PATH", javaHome + "\\bin;" + pathActual);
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

    static class RepoInfo {
        String name;
        String cloneUrl;

        RepoInfo(String name, String cloneUrl) {
            this.name = name;
            this.cloneUrl = cloneUrl;
        }

        @Override
        public String toString() {
            return name;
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
                + "Tras instalarlo, cierra y vuelve a abrir ActualizadorGitHub para que detecte el nuevo PATH.";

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
}