package com.tz1102.forcebreak;

import java.io.IOException;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Windows 开机自启注册表管理工具。
 * 通过 jpackage.app-path / ProcessHandle / CodeSource 解析真实 EXE 路径，避免依赖工作目录，
 * 并使用静默参数 --silent 与 ProcessBuilder 参数列表避免引号注入与阻塞。
 */
public class AutoStartUtil {

    private static final String REG_KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    private static final String APP_NAME = "ForceBreak";
    private static final long REG_TIMEOUT_SEC = 3L;

    public static boolean isAutoStartEnabled() {
        ProcessResult res = runReg(List.of("reg", "query", REG_KEY, "/v", APP_NAME));
        return res.exitCode == 0;
    }

    public static void setAutoStart(boolean enable) {
        if (enable) {
            Optional<Path> exeOpt = resolveExecutablePath();
            if (exeOpt.isEmpty()) {
                System.out.println("未定位到 ForceBreak.exe（可能处于开发调试环境），跳过写入开机启动项");
                return;
            }
            String regValue = buildRegistryValue(exeOpt.get());
            ProcessResult res = runReg(List.of(
                    "reg", "add", REG_KEY, "/v", APP_NAME, "/t", "REG_SZ", "/d", regValue, "/f"
            ));
            if (res.exitCode == 0) {
                System.out.println("开机自启动已开启 -> " + regValue);
            } else {
                System.out.println("修改开机启动项失败，exit=" + res.exitCode);
            }
        } else {
            ProcessResult res = runReg(List.of("reg", "delete", REG_KEY, "/v", APP_NAME, "/f"));
            if (res.exitCode == 0) {
                System.out.println("开机自启动已关闭");
            }
        }
    }

    /**
     * 若已启用开机自启且用户移动了便携版目录，启动时自动修正注册表中的 EXE 路径。
     */
    public static void syncAutoStartPathIfNeeded() {
        ProcessResult res = runReg(List.of("reg", "query", REG_KEY, "/v", APP_NAME));
        if (res.exitCode != 0 || res.output == null) {
            return;
        }
        Optional<Path> exeOpt = resolveExecutablePath();
        if (exeOpt.isEmpty()) {
            return;
        }
        String expected = buildRegistryValue(exeOpt.get());
        if (!res.output.toLowerCase(Locale.ROOT).contains(expected.toLowerCase(Locale.ROOT))) {
            setAutoStart(true);
        }
    }

    static String buildRegistryValue(Path exePath) {
        return "\"" + exePath.toAbsolutePath().normalize() + "\" --silent";
    }

    static Optional<Path> resolveExecutablePath() {
        String jpackageAppPath = System.getProperty("jpackage.app-path");
        String procCmd = ProcessHandle.current().info().command().orElse(null);
        Path codeSourceDir = locateCodeSourceDirectory();
        return resolveExecutablePath(jpackageAppPath, procCmd, codeSourceDir);
    }

    static Optional<Path> resolveExecutablePath(String jpackageAppPath, String processCommand, Path codeSourceDir) {
        Optional<Path> fromJpackage = validateExePath(jpackageAppPath, false);
        if (fromJpackage.isPresent()) {
            return fromJpackage;
        }

        Optional<Path> fromProc = validateExePath(processCommand, true);
        if (fromProc.isPresent()) {
            return fromProc;
        }

        if (codeSourceDir != null) {
            Path normalized = codeSourceDir.toAbsolutePath().normalize();
            Path[] candidates = new Path[]{
                    normalized.resolve(APP_NAME + ".exe"),
                    normalized.getParent() != null ? normalized.getParent().resolve(APP_NAME + ".exe") : null
            };
            for (Path c : candidates) {
                if (c != null && Files.isRegularFile(c)) {
                    return Optional.of(c.toAbsolutePath().normalize());
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<Path> validateExePath(String rawPath, boolean rejectJvmLaunchers) {
        if (rawPath == null || rawPath.isBlank()) {
            return Optional.empty();
        }
        try {
            Path p = Path.of(rawPath.trim()).toAbsolutePath().normalize();
            if (!Files.isRegularFile(p)) {
                return Optional.empty();
            }
            String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
            if (!name.endsWith(".exe")) {
                return Optional.empty();
            }
            if (rejectJvmLaunchers && ("java.exe".equals(name) || "javaw.exe".equals(name))) {
                return Optional.empty();
            }
            return Optional.of(p);
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private static Path locateCodeSourceDirectory() {
        try {
            CodeSource cs = Launcher.class.getProtectionDomain().getCodeSource();
            URL loc = cs != null ? cs.getLocation() : null;
            if (loc == null) {
                return null;
            }
            Path p = Path.of(loc.toURI()).toAbsolutePath().normalize();
            return Files.isRegularFile(p) ? p.getParent() : p;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static ProcessResult runReg(List<String> args) {
        try {
            ProcessBuilder pb = new ProcessBuilder(args);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            byte[] rawOut = process.getInputStream().readAllBytes();
            boolean finished = process.waitFor(REG_TIMEOUT_SEC, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new ProcessResult(-1, "");
            }
            String out = new String(rawOut, Charset.defaultCharset());
            return new ProcessResult(process.exitValue(), out);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new ProcessResult(-1, "");
        }
    }

    private record ProcessResult(int exitCode, String output) {
    }
}
