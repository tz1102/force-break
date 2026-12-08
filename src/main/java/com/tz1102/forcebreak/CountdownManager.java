package com.tz1102.forcebreak;

import javafx.application.Platform;

import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public class CountdownManager {

    public static final int WARNING_THRESHOLD_SECONDS = 30;
    public static final int MAX_MINUTES = 1440;

    public interface CountdownListener {
        void onTick(int remainingSeconds);
        void onShowWarning(long sessionId, int remainingSeconds);
        void onUpdateWarning(long sessionId, int remainingSeconds);
        void onDismissWarning();
        void onLockScreen();
    }

    private final Object stateLock = new Object();
    private final CountdownListener listener;
    private final Consumer<Runnable> uiDispatcher;
    private final boolean autoSchedule;

    private ScheduledExecutorService scheduler;
    private long sessionId = 0L;
    private long stateVersion = 0L;
    private int remainingSeconds = 0;
    private boolean running = false;
    private boolean warningActive = false;

    public CountdownManager(CountdownListener listener) {
        this(listener, CountdownManager::dispatchToFxThread, true);
    }

    CountdownManager(CountdownListener listener, Consumer<Runnable> uiDispatcher, boolean autoSchedule) {
        this.listener = listener;
        this.uiDispatcher = Objects.requireNonNull(uiDispatcher, "uiDispatcher");
        this.autoSchedule = autoSchedule;
    }

    private static void dispatchToFxThread(Runnable task) {
        if (Platform.isFxApplicationThread()) {
            task.run();
        } else {
            Platform.runLater(task);
        }
    }

    public long startCountdown(int minutes) {
        int clampedMinutes = Math.max(1, Math.min(MAX_MINUTES, minutes));
        return startCountdownSeconds(clampedMinutes * 60);
    }

    long startCountdownSeconds(int totalSeconds) {
        int safeSeconds = Math.max(1, totalSeconds);
        final long sid;
        final long ver;

        synchronized (stateLock) {
            stopSchedulerLocked();
            sid = ++sessionId;
            ver = ++stateVersion;
            remainingSeconds = safeSeconds;
            running = true;
            warningActive = false;

            if (autoSchedule) {
                scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "forcebreak-countdown");
                    t.setDaemon(true);
                    return t;
                });
                scheduler.scheduleAtFixedRate(() -> tickSession(sid), 1, 1, TimeUnit.SECONDS);
            }
        }

        // 在锁外派发 UI 更新，防止跨线程锁竞争
        uiDispatcher.accept(() -> {
            if (listener == null) {
                return;
            }
            if (isCurrentSession(sid)) {
                listener.onDismissWarning();
            }
            if (isLatestVersion(sid, ver)) {
                listener.onTick(safeSeconds);
            }
        });
        return sid;
    }

    void tickSession(long sid) {
        final int current;
        final long ver;
        final boolean shouldShowWarning;
        final boolean shouldUpdateWarning;
        final boolean shouldLock;

        synchronized (stateLock) {
            if (!running || sid != sessionId) {
                return;
            }

            current = Math.max(0, remainingSeconds - 1);
            remainingSeconds = current;
            ver = ++stateVersion;

            if (current <= 0) {
                running = false;
                warningActive = false;
                stopSchedulerLocked();
                shouldShowWarning = false;
                shouldUpdateWarning = false;
                shouldLock = true;
            } else if (current <= WARNING_THRESHOLD_SECONDS) {
                shouldLock = false;
                if (!warningActive) {
                    warningActive = true;
                    shouldShowWarning = true;
                    shouldUpdateWarning = false;
                } else {
                    shouldShowWarning = false;
                    shouldUpdateWarning = true;
                }
            } else {
                shouldShowWarning = false;
                shouldUpdateWarning = false;
                shouldLock = false;
            }
        }

        uiDispatcher.accept(() -> {
            if (listener == null) {
                return;
            }
            if (isLatestVersion(sid, ver)) {
                listener.onTick(current);
            }
            if (shouldShowWarning && isWarningPhaseValid(sid)) {
                listener.onShowWarning(sid, current);
            } else if (shouldUpdateWarning && isWarningPhaseValid(sid)) {
                listener.onUpdateWarning(sid, current);
            }
            if (shouldLock && isTerminalLockValid(sid)) {
                listener.onDismissWarning();
                listener.onLockScreen();
            }
        });
    }

    public boolean addDelay(int minutes, long expectedSessionId) {
        int safeMinutes = Math.max(1, minutes);
        final int newTime;
        final long sid;
        final long ver;

        synchronized (stateLock) {
            if (expectedSessionId != sessionId
                    || !running
                    || !warningActive
                    || remainingSeconds <= 0
                    || remainingSeconds > WARNING_THRESHOLD_SECONDS) {
                return false;
            }
            newTime = remainingSeconds + safeMinutes * 60;
            remainingSeconds = newTime;
            warningActive = false;
            sid = sessionId;
            ver = ++stateVersion;
        }

        uiDispatcher.accept(() -> {
            if (listener != null && isLatestVersion(sid, ver)) {
                listener.onTick(newTime);
            }
        });
        return true;
    }

    public void stopCountdown() {
        final long sid;
        synchronized (stateLock) {
            running = false;
            warningActive = false;
            sid = ++sessionId;
            ++stateVersion;
            stopSchedulerLocked();
        }

        uiDispatcher.accept(() -> {
            if (listener != null && isCurrentSession(sid)) {
                listener.onDismissWarning();
            }
        });
    }

    public long getSessionId() {
        synchronized (stateLock) {
            return sessionId;
        }
    }

    public int getRemainingSeconds() {
        synchronized (stateLock) {
            return remainingSeconds;
        }
    }

    private void stopSchedulerLocked() {
        if (scheduler != null) {
            if (!scheduler.isShutdown()) {
                scheduler.shutdownNow();
            }
            scheduler = null;
        }
    }

    private boolean isCurrentSession(long sid) {
        synchronized (stateLock) {
            return sid == sessionId;
        }
    }

    private boolean isLatestVersion(long sid, long ver) {
        synchronized (stateLock) {
            return sid == sessionId && ver == stateVersion;
        }
    }

    private boolean isWarningPhaseValid(long sid) {
        synchronized (stateLock) {
            return running
                    && sid == sessionId
                    && warningActive
                    && remainingSeconds > 0
                    && remainingSeconds <= WARNING_THRESHOLD_SECONDS;
        }
    }

    private boolean isTerminalLockValid(long sid) {
        synchronized (stateLock) {
            return !running && sid == sessionId && remainingSeconds <= 0;
        }
    }
}
