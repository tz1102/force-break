package com.tz1102.forcebreak;

import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.stage.Screen;
import javafx.stage.Stage;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

public class LockScreenManager {
    private static final List<LockScreenStage> activeStages = new ArrayList<>();
    private static boolean isLocked = false;
    private static boolean rebuilding = false;
    private static boolean unlocking = false;
    private static String currentMessage;
    private static String currentImagePath;
    private static String currentLockMode = ConfigManager.MODE_INK;
    private static InkWashCanvas.WeatherType currentWeather = InkWashCanvas.WeatherType.CLEAR_MOON;
    private static Runnable currentOnUnlock;
    private static ListChangeListener<Screen> screenChangeListener;

    public static void showAllScreens(String message, String imagePath, Runnable onUnlock) {
        showAllScreens(message, imagePath, ConfigManager.MODE_INK, onUnlock);
    }

    public static void showAllScreens(String message, String imagePath, String lockMode, Runnable onUnlock) {
        hideAll();

        currentMessage = message;
        currentImagePath = imagePath;
        currentLockMode = ConfigManager.MODE_IMAGE.equalsIgnoreCase(lockMode)
                ? ConfigManager.MODE_IMAGE : ConfigManager.MODE_INK;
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

        for (Screen screen : Screen.getScreens()) {
            LockScreenStage stage = new LockScreenStage(screen, triggerUnlockWave);
            stage.updateContent(currentMessage, currentImagePath, currentLockMode, currentWeather);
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
            stage.stopAnimation();
            if (stage.isShowing()) {
                stage.hide();
            }
        }
        activeStages.clear();
    }

    public static void hideAll() {
        isLocked = false;
        unlocking = false;
        if (screenChangeListener != null) {
            Screen.getScreens().removeListener(screenChangeListener);
            screenChangeListener = null;
        }
        hideStagesOnly();
        currentOnUnlock = null;
    }
}
