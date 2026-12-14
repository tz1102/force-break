package com.tz1102.forcebreak;

import javafx.application.Platform;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 独立于 JavaFX Application Thread 的 UI 假死守护看门狗。
 * 仅在锁屏显示期间激活；当 UI 线程连续多个清醒周期未响应心跳时，
 * 输出全线程堆栈与内存诊断日志至 ~/.forcebreak/hang-diagnostic.log 并执行自救恢复，
 * 避免用户电脑被无响应的置顶锁屏窗口永久困住。
 */
public final class UiFreezeWatchdog implements AutoCloseable {

    private static final long DEFAULT_POLL_INTERVAL_MS = 2_000L;
    private static final long DEFAULT_MAX_AWAKE_DELTA_MS = 4_500L;
    private static final int DEFAULT_MISSED_LIMIT = 4;
    private static final long MAX_DIAGNOSTIC_LOG_BYTES = 256L * 1024L;

    private static final UiFreezeWatchdog DEFAULT_INSTANCE = new UiFreezeWatchdog(
            UiFreezeWatchdog::dispatchHeartbeatToFxThread,
            UiFreezeWatchdog::defaultEmergencyRecovery,
            defaultDiagnosticPath(),
            DEFAULT_POLL_INTERVAL_MS,
            DEFAULT_MAX_AWAKE_DELTA_MS,
            DEFAULT_MISSED_LIMIT,
            System::nanoTime
    );

    private final Consumer<Runnable> heartbeatDispatcher;
    private final Runnable onFreezeDetected;
    private final Path diagnosticLogPath;
    private final long pollIntervalMs;
    private final long maxAwakeDeltaNs;
    private final int missedLimit;
    private final LongSupplier nanoClock;

    private final AtomicBoolean armed = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicLong heartbeatSeq = new AtomicLong(0L);
    private final AtomicLong ackSeq = new AtomicLong(0L);
    private final AtomicInteger consecutiveMissed = new AtomicInteger(0);
    private final Object threadLock = new Object();

    private volatile long lastCheckNano;
    private Thread monitorThread;

    UiFreezeWatchdog(
            Consumer<Runnable> heartbeatDispatcher,
            Runnable onFreezeDetected,
            Path diagnosticLogPath,
            long pollIntervalMs,
            long maxAwakeDeltaMs,
            int missedLimit
    ) {
        this(heartbeatDispatcher, onFreezeDetected, diagnosticLogPath,
                pollIntervalMs, maxAwakeDeltaMs, missedLimit, System::nanoTime);
    }

    UiFreezeWatchdog(
            Consumer<Runnable> heartbeatDispatcher,
            Runnable onFreezeDetected,
            Path diagnosticLogPath,
            long pollIntervalMs,
            long maxAwakeDeltaMs,
            int missedLimit,
            LongSupplier nanoClock
    ) {
        this.heartbeatDispatcher = Objects.requireNonNull(heartbeatDispatcher, "heartbeatDispatcher");
        this.onFreezeDetected = Objects.requireNonNull(onFreezeDetected, "onFreezeDetected");
        this.diagnosticLogPath = diagnosticLogPath != null ? diagnosticLogPath : defaultDiagnosticPath();
        this.pollIntervalMs = Math.max(10L, pollIntervalMs);
        this.maxAwakeDeltaNs = TimeUnit.MILLISECONDS.toNanos(Math.max(100L, maxAwakeDeltaMs));
        this.missedLimit = Math.max(1, missedLimit);
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        this.lastCheckNano = this.nanoClock.getAsLong();
    }

    public static void armDefault() {
        DEFAULT_INSTANCE.arm();
    }

    public static void disarmDefault() {
        DEFAULT_INSTANCE.disarm();
    }

    public static Path defaultDiagnosticPath() {
        String home = System.getProperty("user.home", ".");
        return Paths.get(home, ".forcebreak", "hang-diagnostic.log");
    }

    private static void dispatchHeartbeatToFxThread(Runnable ping) {
        try {
            Platform.runLater(ping);
        } catch (IllegalStateException ignored) {
            // Toolkit 未启动或正在退出
        }
    }

    private static void defaultEmergencyRecovery() {
        try {
            AutoStartUtil.resolveExecutablePath().ifPresent(exe -> {
                try {
                    new ProcessBuilder(
                            "cmd", "/c",
                            "ping -n 2 127.0.0.1 >nul & start \"\" \"" + exe.toAbsolutePath().normalize() + "\" --silent"
                    ).start();
                } catch (IOException ignored) {
                }
            });
        } catch (Exception ignored) {
        } finally {
            Runtime.getRuntime().halt(1);
        }
    }

    public void arm() {
        if (closed.get()) {
            return;
        }
        long now = nanoClock.getAsLong();
        lastCheckNano = now;
        consecutiveMissed.set(0);
        long seq = heartbeatSeq.get();
        ackSeq.set(seq);
        armed.set(true);
        ensureMonitorThreadRunning();
        dispatchNextPing();
    }

    public void disarm() {
        armed.set(false);
        consecutiveMissed.set(0);
        ackSeq.set(heartbeatSeq.get());
    }

    @Override
    public void close() {
        closed.set(true);
        disarm();
        synchronized (threadLock) {
            if (monitorThread != null) {
                monitorThread.interrupt();
                monitorThread = null;
            }
        }
    }

    private void ensureMonitorThreadRunning() {
        synchronized (threadLock) {
            if (monitorThread != null && monitorThread.isAlive()) {
                return;
            }
            Thread t = new Thread(this::monitorLoop, "forcebreak-ui-watchdog");
            t.setDaemon(true);
            monitorThread = t;
            t.start();
        }
    }

    private void monitorLoop() {
        while (!closed.get()) {
            try {
                Thread.sleep(pollIntervalMs);
            } catch (InterruptedException ignored) {
                if (closed.get()) {
                    return;
                }
            }
            if (!armed.get() || closed.get()) {
                continue;
            }
            evaluateTick();
        }
    }

    void evaluateTickForTest() {
        armed.set(true);
        evaluateTick();
    }

    int getConsecutiveMissedForTest() {
        return consecutiveMissed.get();
    }

    private void evaluateTick() {
        long now = nanoClock.getAsLong();
        long elapsed = now - lastCheckNano;
        lastCheckNano = now;

        // 若单次睡眠超过 maxAwakeDeltaNs（例如系统合盖休眠恢复），重置漏检计数防止误报
        if (elapsed > maxAwakeDeltaNs || elapsed < 0L) {
            consecutiveMissed.set(0);
            dispatchNextPing();
            return;
        }

        long expected = heartbeatSeq.get();
        long acked = ackSeq.get();
        if (acked >= expected) {
            consecutiveMissed.set(0);
            dispatchNextPing();
            return;
        }

        int missed = consecutiveMissed.incrementAndGet();
        if (missed >= missedLimit) {
            if (armed.compareAndSet(true, false)) {
                consecutiveMissed.set(0);
                writeDiagnosticSnapshot(missed, elapsed);
                try {
                    onFreezeDetected.run();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void dispatchNextPing() {
        long seq = heartbeatSeq.incrementAndGet();
        try {
            heartbeatDispatcher.accept(() -> {
                long cur;
                do {
                    cur = ackSeq.get();
                    if (seq <= cur) {
                        return;
                    }
                } while (!ackSeq.compareAndSet(cur, seq));
            });
        } catch (Exception ignored) {
        }
    }

    private void writeDiagnosticSnapshot(int missedTicks, long lastElapsedNs) {
        try {
            Path parent = diagnosticLogPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            if (Files.isRegularFile(diagnosticLogPath) && Files.size(diagnosticLogPath) > MAX_DIAGNOSTIC_LOG_BYTES) {
                Files.deleteIfExists(diagnosticLogPath);
            }

            StringBuilder sb = new StringBuilder(8192);
            sb.append("=== UI_FREEZE_DETECTED ").append(Instant.now()).append(" ===\n");
            sb.append("missedTicks=").append(missedTicks)
              .append(", lastElapsedMs=").append(TimeUnit.NANOSECONDS.toMillis(lastElapsedNs))
              .append(", sentSeq=").append(heartbeatSeq.get())
              .append(", ackSeq=").append(ackSeq.get()).append('\n');

            MemoryMXBean mem = ManagementFactory.getMemoryMXBean();
            MemoryUsage heap = mem.getHeapMemoryUsage();
            MemoryUsage nonHeap = mem.getNonHeapMemoryUsage();
            sb.append("heapUsedMB=").append(heap.getUsed() / (1024 * 1024))
              .append(", heapCommittedMB=").append(heap.getCommitted() / (1024 * 1024))
              .append(", heapMaxMB=").append(heap.getMax() / (1024 * 1024))
              .append(", nonHeapUsedMB=").append(nonHeap.getUsed() / (1024 * 1024)).append('\n');

            Map<Thread, StackTraceElement[]> allStacks = Thread.getAllStackTraces();
            for (Map.Entry<Thread, StackTraceElement[]> entry : allStacks.entrySet()) {
                Thread t = entry.getKey();
                sb.append('"').append(t.getName()).append("\" #").append(t.threadId())
                  .append(t.isDaemon() ? " daemon" : "")
                  .append(" state=").append(t.getState()).append('\n');
                for (StackTraceElement ste : entry.getValue()) {
                    sb.append("    at ").append(ste).append('\n');
                }
            }
            sb.append('\n');

            Files.writeString(
                    diagnosticLogPath,
                    sb.toString(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.APPEND
            );
        } catch (IOException ignored) {
        }
    }
}
