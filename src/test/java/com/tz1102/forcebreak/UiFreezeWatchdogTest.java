package com.tz1102.forcebreak;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 独立非 FX 守护看门狗单元测试（覆盖健康心跳、连续假死触发诊断日志与逃生回调、系统休眠时间跳变防误报）。
 */
public class UiFreezeWatchdogTest {

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertEquals(int expected, int actual, String msg) {
        if (expected != actual) {
            throw new AssertionError(msg + " | expected=" + expected + ", actual=" + actual);
        }
    }

    public void testHealthyFxHeartbeatDoesNotTriggerFreeze() throws Exception {
        Path tmpDir = Files.createTempDirectory("fb-watchdog-healthy-");
        AtomicInteger freezeCount = new AtomicInteger(0);
        try (UiFreezeWatchdog watchdog = new UiFreezeWatchdog(
                Runnable::run,
                () -> freezeCount.incrementAndGet(),
                tmpDir.resolve("hang-diagnostic.log"),
                25L,
                500L,
                4
        )) {
            watchdog.arm();
            Thread.sleep(220);
            watchdog.disarm();
            assertEquals(0, freezeCount.get(), "正常响应心跳时绝不应触发假死告警");
        } finally {
            deleteDir(tmpDir);
        }
    }

    public void testConsecutiveMissedAwakeTicksDumpsDiagnosticsAndTriggersRecovery() throws Exception {
        Path tmpDir = Files.createTempDirectory("fb-watchdog-freeze-");
        Path diagPath = tmpDir.resolve("hang-diagnostic.log");
        CountDownLatch freezeLatch = new CountDownLatch(1);
        AtomicInteger freezeCount = new AtomicInteger(0);

        // uiDispatcher 故意丢弃任务，模拟 JavaFX Application Thread 死锁
        try (UiFreezeWatchdog watchdog = new UiFreezeWatchdog(
                task -> {},
                () -> {
                    freezeCount.incrementAndGet();
                    freezeLatch.countDown();
                },
                diagPath,
                30L,
                800L,
                4
        )) {
            watchdog.arm();
            assertTrue(freezeLatch.await(2, TimeUnit.SECONDS), "连续 4 个周期 UI 无响应应触发假死逃生");
            Thread.sleep(60);
            assertEquals(1, freezeCount.get(), "单次卡死应只触发一次逃生恢复并自动 disarm");
            assertTrue(Files.isRegularFile(diagPath), "假死触发前应写出 hang-diagnostic.log");
            String logText = Files.readString(diagPath);
            assertTrue(logText.contains("UI_FREEZE_DETECTED") && logText.contains("Thread"),
                    "诊断日志应包含假死标记与线程栈转储");
        } finally {
            deleteDir(tmpDir);
        }
    }

    public void testOsSleepTimeJumpDoesNotFalsePositive() throws Exception {
        Path tmpDir = Files.createTempDirectory("fb-watchdog-sleep-");
        Path diagPath = tmpDir.resolve("hang-diagnostic.log");
        AtomicInteger freezeCount = new AtomicInteger(0);
        AtomicLong fakeNano = new AtomicLong(1_000_000_000L);

        // 构建一个只检查不真正长期挂起的单元测试调度验证逻辑
        UiFreezeWatchdog watchdog = new UiFreezeWatchdog(
                task -> {},
                freezeCount::incrementAndGet,
                diagPath,
                20L,
                500L,
                4,
                fakeNano::get
        );
        try {
            // 连续 2 次正常间隔未应答（计数 = 2，未达阈值 4）
            fakeNano.addAndGet(TimeUnit.MILLISECONDS.toNanos(30));
            watchdog.evaluateTickForTest();
            fakeNano.addAndGet(TimeUnit.MILLISECONDS.toNanos(30));
            watchdog.evaluateTickForTest();
            assertEquals(0, freezeCount.get(), "未达到连续 4 次不应触发");

            // 模拟电脑睡眠 2 小时（单次间隔 7,200,000 ms >> maxAwakeDeltaMs 500 ms）
            fakeNano.addAndGet(TimeUnit.HOURS.toNanos(2));
            watchdog.evaluateTickForTest();
            assertEquals(0, freezeCount.get(), "系统睡眠唤醒单次大跨度时间跳变绝不能误判假死");
            assertEquals(0, watchdog.getConsecutiveMissedForTest(), "休眠恢复后应重置连续漏检计数");
        } finally {
            watchdog.close();
            deleteDir(tmpDir);
        }
    }

    private static void deleteDir(Path dir) throws Exception {
        try (var s = Files.walk(dir)) {
            s.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                }
            });
        }
    }
}
