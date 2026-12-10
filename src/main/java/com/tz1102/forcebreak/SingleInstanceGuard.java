package com.tz1102.forcebreak;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 基于 OS 文件排他锁的单实例守护与唤醒器（零网络端口占用，不触发防火墙弹窗）。
 */
public final class SingleInstanceGuard implements AutoCloseable {

    private static final String LOCK_FILE_NAME = "instance.lock";
    private static final String WAKEUP_FILE_NAME = "wakeup.signal";
    private static final long POLL_INTERVAL_MS = 750L;

    private final Path wakeupFile;
    private final FileChannel channel;
    private final FileLock lock;
    private final Runnable onWakeup;
    private final ScheduledExecutorService watcher;
    private volatile boolean closed = false;

    private SingleInstanceGuard(Path wakeupFile, FileChannel channel, FileLock lock,
                                Runnable onWakeup, boolean startWatcher) {
        this.wakeupFile = wakeupFile;
        this.channel = channel;
        this.lock = lock;
        this.onWakeup = onWakeup;
        if (startWatcher && onWakeup != null) {
            this.watcher = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "forcebreak-instance-watch");
                t.setDaemon(true);
                return t;
            });
            this.watcher.scheduleWithFixedDelay(this::pollWakeupSafely, POLL_INTERVAL_MS, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
        } else {
            this.watcher = null;
        }
    }

    /**
     * 尝试获取默认目录（~/.forcebreak）的单实例锁。若已有实例运行，写入唤醒信号并返回 null。
     */
    public static SingleInstanceGuard tryAcquireDefault(Runnable onWakeup) {
        Path lockDir = Path.of(System.getProperty("user.home"), ".forcebreak");
        return tryAcquire(lockDir, onWakeup, true);
    }

    static SingleInstanceGuard tryAcquire(Path lockDir, Runnable onWakeup, boolean startWatcher) {
        Objects.requireNonNull(lockDir, "lockDir");
        try {
            Files.createDirectories(lockDir);
        } catch (IOException e) {
            // 目录不可创建时不阻塞启动，降级为允许启动
            return null;
        }

        Path lockFile = lockDir.resolve(LOCK_FILE_NAME);
        Path wakeupFile = lockDir.resolve(WAKEUP_FILE_NAME);

        FileChannel ch = null;
        try {
            ch = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock fl = ch.tryLock();
            if (fl != null) {
                // 清理历史残留的唤醒信号，避免本实例刚启动被旧信号误唤醒
                try {
                    Files.deleteIfExists(wakeupFile);
                } catch (IOException ignored) {
                }
                return new SingleInstanceGuard(wakeupFile, ch, fl, onWakeup, startWatcher);
            }
            closeQuietly(ch);
            writeWakeupSignal(wakeupFile);
            return null;
        } catch (OverlappingFileLockException e) {
            closeQuietly(ch);
            writeWakeupSignal(wakeupFile);
            return null;
        } catch (IOException e) {
            closeQuietly(ch);
            return null;
        }
    }

    private static void writeWakeupSignal(Path wakeupFile) {
        try {
            Files.writeString(wakeupFile, Long.toString(System.currentTimeMillis()), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    private void pollWakeupSafely() {
        if (closed) {
            return;
        }
        try {
            pollWakeupNow();
        } catch (Throwable ignored) {
        }
    }

    boolean pollWakeupNow() {
        if (closed) {
            return false;
        }
        try {
            if (Files.deleteIfExists(wakeupFile)) {
                if (onWakeup != null) {
                    onWakeup.run();
                }
                return true;
            }
        } catch (IOException ignored) {
        }
        return false;
    }

    @Override
    public void close() {
        closed = true;
        if (watcher != null && !watcher.isShutdown()) {
            watcher.shutdownNow();
        }
        if (lock != null && lock.isValid()) {
            try {
                lock.release();
            } catch (IOException ignored) {
            }
        }
        closeQuietly(channel);
    }

    private static void closeQuietly(FileChannel ch) {
        if (ch != null && ch.isOpen()) {
            try {
                ch.close();
            } catch (IOException ignored) {
            }
        }
    }
}
