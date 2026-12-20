package com.tuusuario;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.function.Consumer;

public interface BuildStrategy {

    boolean matches(Path repoDir);

    String displayName();

    Path buildAndInstall(BuildContext ctx) throws Exception;

    @FunctionalInterface
    interface CommandRunner {
        int run(File dir, Map<String, String> extraEnv, Charset charset, Consumer<String> lineListener, String... cmd) throws Exception;

        default int run(File dir, Map<String, String> extraEnv, Charset charset, String... cmd) throws Exception {
            return run(dir, extraEnv, charset, null, cmd);
        }

        default int run(File dir, String... cmd) throws Exception {
            return run(dir, Collections.emptyMap(), StandardCharsets.UTF_8, null, cmd);
        }
    }

    record BuildContext(
            String repoName,
            Path repoDir,
            Path destinoFinal,
            Consumer<String> log,
            CommandRunner runCmd,
            String token,
            boolean desktopMode
    ) {
        public BuildContext(String repoName, Path repoDir, Path destinoFinal, Consumer<String> log, CommandRunner runCmd, String token) {
            this(repoName, repoDir, destinoFinal, log, runCmd, token, false);
        }
    }
}