package com.tz1102.forcebreak;

import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class LockScreenManager {
    private static final long UNLOCK_SECOND_CLICK_GRACE_NS = TimeUnit.MILLISECONDS.toNanos(250L);
    private static final long UNLOCK_HARD_DEADLINE_MS = 1_250L;
    private static final ScheduledExecutorService UNLOCK_DEADLINE_EXECUTOR =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "forcebreak-unlock-deadline");
                t.setDaemon(true);
                return t;
            });

    private static final List<LockScreenStage> activeStages = new ArrayList<>();
    private static boolean isLocked = false;
    private static boolean rebuilding = false;
    private static boolean unlocking = false;
    private static long lockSessionToken = 0L;
    private static long unlockStartedNano = 0L;
    private static AtomicBoolean activeUnlockDone = null;
    private static ScheduledFuture<?> unlockDeadlineFuture = null;
    private static String currentMessage;
    private static String currentImagePath;
    private static String currentLockMode = ConfigManager.MODE_INK;
    private static SceneTheme currentTheme = SceneTheme.INK_RIVER;
    private static SceneTheme lastShownConcreteTheme = null;
    private static InkWashCanvas.WeatherType currentWeather = InkWashCanvas.WeatherType.CLEAR_MOON;
    private static Runnable currentOnUnlock;
    private static ListChangeListener<Screen> screenChangeListener;

    public static void showAllScreens(String message, String imagePath, Runnable onUnlock) {
        showAllScreens(message, imagePath, ConfigManager.MODE_INK, SceneTheme.RANDOM, onUnlock);
    }

    public static void showAllScreens(String message, String imagePath, String lockMode, Runnable onUnlock) {
        showAllScreens(message, imagePath, lockMode, SceneTheme.RANDOM, onUnlock);
    }

    public static void showAllScreens(
            String message,
            String imagePath,
            String lockMode,
            SceneTheme requestedTheme,
            Runnable onUnlock
    ) {
        hideAll();
        ++lockSessionToken;

        currentMessage = message;
        currentImagePath = imagePath;
        currentLockMode = ConfigManager.MODE_IMAGE.equalsIgnoreCase(lockMode)
                ? ConfigManager.MODE_IMAGE : ConfigManager.MODE_INK;
        SceneTheme req = requestedTheme != null ? requestedTheme : SceneTheme.RANDOM;
        currentTheme = req.resolveForSession(lastShownConcreteTheme, ThreadLocalRandom.current());
        if (ConfigManager.MODE_INK.equals(currentLockMode)) {
            lastShownConcreteTheme = currentTheme;
        }
        InkWashCanvas.WeatherType[] allWeathers = InkWashCanvas.WeatherType.values();
        currentWeather = allWeathers[ThreadLocalRandom.current().nextInt(allWeathers.length)];
        currentOnUnlock = onUnlock;
        isLocked = true;
        unlocking = false;
        UiFreezeWatchdog.armDefault();

        screenChangeListener = change -> {
            if (isLocked && !rebuilding && !unlocking) {
                Platform.runLater(LockScreenManager::rebuildStagesForCurrentScreens);
            }
        };
        Screen.getScreens().addListener(screenChangeListener);

        buildStages();
    }

    private static void buildStages() {
        Runnable triggerUnlockWave = LockScreenManager::triggerUnlockAcrossAllScreens;
        List<Screen> screens = Screen.getScreens();
        Screen primary = Screen.getPrimary();
        boolean matchedPrimary = false;
        for (Screen s : screens) {
            if (s.equals(primary)) {
                matchedPrimary = true;
                break;
            }
        }

        for (int i = 0; i < screens.size(); i++) {
            Screen screen = screens.get(i);
            boolean isPrimaryDisplay = matchedPrimary ? screen.equals(primary) : (i == 0);
            LockScreenStage stage = new LockScreenStage(screen, triggerUnlockWave);
            stage.updateContent(
                    currentMessage, currentImagePath, currentLockMode,
                    currentTheme, currentWeather, isPrimaryDisplay);
            stage.focusedProperty().addListener((obs, wasFocused, isNowFocused) -> {
                if (wasFocused && !isNowFocused && isLocked && !rebuilding && !unlocking) {
                    Platform.runLater(() -> {
                        if (!isLocked || rebuilding || unlocking) return;
                        boolean anyFocused = activeStages.stream().anyMatch(Stage::isFocused);
                        if (!anyFocused) {
                            for (LockScreenStage s : activeStages) {
                                s.bringToFrontAndTop();
                            }
                        }
                    });
                }
            });
            stage.show();
            stage.toFront();
            stage.startAnimation();
            activeStages.add(stage);
        }

        Platform.runLater(() -> {
            if (!isLocked || unlocking) return;
            for (LockScreenStage s : activeStages) {
                s.bringToFrontAndTop();
            }
        });
    }

    private static void triggerUnlockAcrossAllScreens() {
        if (!isLocked) {
            return;
        }
        if (unlocking) {
            // 动画期间若超过防抖窗口再次点击「解」，立即强制解锁避免任何渲染停帧困住用户
            if (System.nanoTime() - unlockStartedNano >= UNLOCK_SECOND_CLICK_GRACE_NS) {
                completeUnlockSession(lockSessionToken);
            }
            return;
        }
        unlocking = true;
        unlockStartedNano = System.nanoTime();
        final long token = lockSessionToken;
        activeUnlockDone = new AtomicBoolean(false);
        unlockDeadlineFuture = UNLOCK_DEADLINE_EXECUTOR.schedule(
                () -> Platform.runLater(() -> completeUnlockSession(token)),
                UNLOCK_HARD_DEADLINE_MS,
                TimeUnit.MILLISECONDS
        );

        if (activeStages.isEmpty()) {
            completeUnlockSession(token);
            return;
        }

        List<LockScreenStage> snapshot = new ArrayList<>(activeStages);
        for (LockScreenStage stage : snapshot) {
            stage.startUnlockAnimation(() -> completeUnlockSession(token));
        }
    }

    private static void completeUnlockSession(long token) {
        if (!isLocked || token != lockSessionToken) {
            return;
        }
        if (activeUnlockDone != null && !activeUnlockDone.compareAndSet(false, true)) {
            return;
        }
        Runnable callback = currentOnUnlock;
        hideAll();
        if (callback != null) {
            callback.run();
        }
    }

    private static void rebuildStagesForCurrentScreens() {
        if (!isLocked || rebuilding || unlocking) return;
        rebuilding = true;
        try {
            hideStagesOnly();
            buildStages();
        } finally {
            rebuilding = false;
        }
    }

    private static void hideStagesOnly() {
        for (LockScreenStage stage : activeStages) {
            stage.disposeStage();
        }
        activeStages.clear();
    }

    public static void hideAll() {
        ++lockSessionToken;
        if (unlockDeadlineFuture != null) {
            unlockDeadlineFuture.cancel(false);
            unlockDeadlineFuture = null;
        }
        activeUnlockDone = null;
        isLocked = false;
        unlocking = false;
        UiFreezeWatchdog.disarmDefault();
        if (screenChangeListener != null) {
            Screen.getScreens().removeListener(screenChangeListener);
            screenChangeListener = null;
        }
        hideStagesOnly();
        currentOnUnlock = null;
    }

    public static boolean isLocked() {
        return isLocked;
    }

    static List<LockScreenStage> getActiveStagesForTest() {
        return List.copyOf(activeStages);
    }
}
