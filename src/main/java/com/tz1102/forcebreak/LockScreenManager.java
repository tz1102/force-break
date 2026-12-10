package com.tz1102.forcebreak;

import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class LockScreenManager {
    private static final List<LockScreenStage> activeStages = new ArrayList<>();
    private static boolean isLocked = false;
    private static boolean rebuilding = false;
    private static boolean unlocking = false;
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
        if (!isLocked || unlocking) {
            return;
        }
        unlocking = true;
        Runnable callback = currentOnUnlock;
        AtomicBoolean completed = new AtomicBoolean(false);

        if (activeStages.isEmpty()) {
            hideAll();
            if (callback != null) callback.run();
            return;
        }

        List<LockScreenStage> snapshot = new ArrayList<>(activeStages);
        for (LockScreenStage stage : snapshot) {
            stage.startUnlockAnimation(() -> {
                if (completed.compareAndSet(false, true)) {
                    hideAll();
                    if (callback != null) {
                        callback.run();
                    }
                }
            });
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
        boolean wasLocked = isLocked || !activeStages.isEmpty();
        isLocked = false;
        unlocking = false;
        if (screenChangeListener != null) {
            Screen.getScreens().removeListener(screenChangeListener);
            screenChangeListener = null;
        }
        hideStagesOnly();
        currentOnUnlock = null;
        if (wasLocked && !rebuilding) {
            CompletableFuture.delayedExecutor(1500, TimeUnit.MILLISECONDS).execute(() -> {
                if (!isLocked) {
                    System.gc();
                }
            });
        }
    }
}
