package com.tz1102.forcebreak;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 兼容性与稳定性单元测试（ConfigManager 容错/原子保存、SingleInstanceGuard、AutoStartUtil）。
 */
public class ReleaseCompatibilityTest {

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " | expected=" + expected + ", actual=" + actual);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertFalse(boolean cond, String msg) {
        if (cond) {
            throw new AssertionError(msg);
        }
    }

    public void testConfigManagerResilienceAndAtomicSave() throws IOException {
        Path tempDir = Files.createTempDirectory("forcebreak-cfg-test-");
        try {
            Path cfgPath = tempDir.resolve("config.properties");

            Files.writeString(cfgPath, "workMinutes=abc\n", StandardCharsets.UTF_8);
            assertEquals(60, new ConfigManager(cfgPath.toFile()).getWorkMinutes(), "非法字符串应回退默认值 60");

            Files.writeString(cfgPath, "workMinutes=   \n", StandardCharsets.UTF_8);
            assertEquals(60, new ConfigManager(cfgPath.toFile()).getWorkMinutes(), "空白字符串应回退默认值 60");

            Files.writeString(cfgPath, "workMinutes=-5\n", StandardCharsets.UTF_8);
            assertEquals(1, new ConfigManager(cfgPath.toFile()).getWorkMinutes(), "负数应钳位至 1");

            Files.writeString(cfgPath, "workMinutes=99999\n", StandardCharsets.UTF_8);
            assertEquals(CountdownManager.MAX_MINUTES, new ConfigManager(cfgPath.toFile()).getWorkMinutes(),
                    "超大分钟数应钳位至 MAX_MINUTES");

            ConfigManager writer = new ConfigManager(cfgPath.toFile());
            String cnMsg = "歇息片刻，远眺青山 · 茶汤尚温";
            String cnPath = "D:\\夜墨 壁纸 (2026)\\夏夜 萤森.mp4";
            writer.saveConfig(45, cnMsg, cnPath, ConfigManager.MODE_IMAGE, SceneTheme.ANIME_STARSEA.getId());

            assertFalse(Files.exists(tempDir.resolve("config.properties.tmp")), "原子保存后不应残留 .tmp 文件");

            ConfigManager reader = new ConfigManager(cfgPath.toFile());
            assertEquals(45, reader.getWorkMinutes(), "workMinutes 应正确往返");
            assertEquals(cnMsg, reader.getMessage(), "中文寄语应正确往返");
            assertEquals(cnPath, reader.getImagePath(), "带空格和中文的路径应正确往返");
            assertEquals(ConfigManager.MODE_IMAGE, reader.getLockMode(), "lockMode 应正确往返");
            assertEquals(SceneTheme.ANIME_STARSEA.getId(), reader.getSceneTheme(), "sceneTheme 应正确往返");
        } finally {
            deleteRecursively(tempDir);
        }
    }

    public void testSingleInstanceGuardLockAndWakeupSignal() throws Exception {
        Path lockDir = Files.createTempDirectory("forcebreak-lock-test-");
        try {
            AtomicInteger wakeups = new AtomicInteger(0);
            SingleInstanceGuard first = SingleInstanceGuard.tryAcquire(lockDir, wakeups::incrementAndGet, false);
            assertTrue(first != null, "首个实例应成功获取文件锁");

            try {
                SingleInstanceGuard second = SingleInstanceGuard.tryAcquire(lockDir, () -> {}, false);
                assertTrue(second == null, "第二个实例应被互斥拦截并返回 null");
                assertTrue(Files.exists(lockDir.resolve("wakeup.signal")), "第二个实例应写入 wakeup.signal");

                assertTrue(first.pollWakeupNow(), "首次轮询应消费 wakeup.signal");
                assertEquals(1, wakeups.get(), "唤醒回调应触发 1 次");
                assertFalse(Files.exists(lockDir.resolve("wakeup.signal")), "wakeup.signal 消费后应被删除");
                assertFalse(first.pollWakeupNow(), "无信号时再次轮询不应触发");
            } finally {
                first.close();
            }

            SingleInstanceGuard third = SingleInstanceGuard.tryAcquire(lockDir, () -> {}, false);
            assertTrue(third != null, "首个实例释放锁后，新实例应可重新获取锁");
            third.close();
        } finally {
            deleteRecursively(lockDir);
        }
    }

    public void testAutoStartExecutablePathResolutionAndQuoting() throws IOException {
        Path tempDir = Files.createTempDirectory("forcebreak-autostart-test-");
        try {
            Path appDir = tempDir.resolve("Program Files (x86)").resolve("夜墨护眼 ForceBreak");
            Path subApp = appDir.resolve("app");
            Path jdkBin = tempDir.resolve("jdk21").resolve("bin");
            Files.createDirectories(subApp);
            Files.createDirectories(jdkBin);

            Path realExe = Files.writeString(appDir.resolve("ForceBreak.exe"), "mz");
            Path fakeJava = Files.writeString(jdkBin.resolve("java.exe"), "mz");
            Path fakeJavaw = Files.writeString(jdkBin.resolve("javaw.exe"), "mz");

            Optional<Path> byJpackage = AutoStartUtil.resolveExecutablePath(
                    realExe.toString(), fakeJava.toString(), subApp);
            assertEquals(realExe.toAbsolutePath().normalize(), byJpackage.orElse(null),
                    "应优先采用 jpackage.app-path");

            Optional<Path> byCmd = AutoStartUtil.resolveExecutablePath(
                    null, realExe.toString(), null);
            assertEquals(realExe.toAbsolutePath().normalize(), byCmd.orElse(null),
                    "非 java/javaw 的有效 exe 进程路径应识别");

            Optional<Path> byCodeSource = AutoStartUtil.resolveExecutablePath(
                    null, fakeJavaw.toString(), subApp);
            assertEquals(realExe.toAbsolutePath().normalize(), byCodeSource.orElse(null),
                    "进程为 javaw.exe 时应从 codeSource 父目录回溯 ForceBreak.exe");

            Optional<Path> devMode = AutoStartUtil.resolveExecutablePath(
                    null, fakeJava.toString(), tempDir.resolve("target"));
            assertTrue(devMode.isEmpty(), "开发/IDE 运行态找不到真实 ForceBreak.exe 时应返回 empty");

            String regVal = AutoStartUtil.buildRegistryValue(realExe);
            assertEquals("\"" + realExe.toAbsolutePath().normalize() + "\" --silent", regVal,
                    "注册表自启命令应精确加引号并附带 --silent 参数");
        } finally {
            deleteRecursively(tempDir);
        }
    }

    private static void deleteRecursively(Path dir) throws IOException {
        try (var walk = Files.walk(dir)) {
            walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }
}
