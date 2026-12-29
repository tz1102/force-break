package com.tz1102.forcebreak;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;

import java.net.URI;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.DoubleConsumer;

/**
 * 锁屏解锁可靠性回归测试（POJO + Surefire JUnit3Provider）。
 * 覆盖：
 * 1) 视频画布空白处点击涟漪自动停止 AnimationTimer 后，再次点击「解」仍能完整播放解锁水波并回调；
 * 2) 解锁动画意外停帧（如休眠唤醒后 pulse 卡住）时，LockScreenManager 硬兜底超时自动解锁；
 * 3) 解锁动画卡住期间用户二次点击「解」（超过防抖窗口），立即强制解锁。
 */
public class LockScreenUnlockReliabilityTest {

    private static volatile boolean fxInitialized = false;

    private static synchronized void ensureFxStarted() throws Exception {
        if (fxInitialized) {
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        try {
            Platform.startup(() -> {
                Platform.setImplicitExit(false);
                latch.countDown();
            });
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("JavaFX toolkit startup timed out");
            }
        } catch (IllegalStateException alreadyStarted) {
            Platform.setImplicitExit(false);
        }
        fxInitialized = true;
    }

    private static void runOnFxAndWait(ThrowingRunnable action) throws Exception {
        ensureFxStarted();
        AtomicReference<Throwable> err = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        if (Platform.isFxApplicationThread()) {
            try {
                action.run();
            } catch (Throwable t) {
                err.set(t);
            } finally {
                done.countDown();
            }
        } else {
            Platform.runLater(() -> {
                try {
                    action.run();
                } catch (Throwable t) {
                    err.set(t);
                } finally {
                    done.countDown();
                }
            });
        }
        if (!done.await(10, TimeUnit.SECONDS)) {
            throw new AssertionError("FX task timed out");
        }
        if (err.get() != null) {
            if (err.get() instanceof Exception e) {
                throw e;
            }
            throw new RuntimeException(err.get());
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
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

    private static final class StallingLockSceneCanvas implements LockSceneCanvas {
        private final Pane node = new Pane();

        @Override
        public Node asNode() {
            return node;
        }

        @Override
        public void startAnimation() {
        }

        @Override
        public void stopAnimation() {
        }

        @Override
        public void triggerAmbientRipple(double stageX, double stageY) {
        }

        @Override
        public void playUnlockRipple(double originX, double originY, DoubleConsumer onProgress, Runnable onFinished) {
            // 故意不触发 onFinished，模拟休眠唤醒后 AnimationTimer pulse 停摆
        }
    }

    public void testVideoSceneUnlocksCleanlyAfterAmbientRippleStopsTimer() throws Exception {
        URI lanternUri = SceneMediaResolver.resolveThemeVideoUri(SceneTheme.ANIME_LANTERN)
                .orElseThrow(() -> new AssertionError("缺少测试用 anime_lantern.mp4"));

        AtomicReference<VideoSceneCanvas> canvasRef = new AtomicReference<>();
        AtomicInteger progressCount = new AtomicInteger(0);
        CountDownLatch unlockFinished = new CountDownLatch(1);

        try {
            runOnFxAndWait(() -> {
                VideoSceneCanvas canvas = new VideoSceneCanvas(
                        800, 450, lanternUri, SceneTheme.ANIME_LANTERN, 42L, true);
                canvasRef.set(canvas);
                StackPane root = new StackPane(canvas);
                new Scene(root, 800, 450);
                canvas.startAnimation();
                canvas.triggerAmbientRipple(300, 220);
            });

            // 等待 > 1.15s，让环境涟漪自然结束并触发 rippleTimer.stop()
            Thread.sleep(1350);

            runOnFxAndWait(() -> canvasRef.get().triggerAmbientRipple(420, 260));
            Thread.sleep(150);

            runOnFxAndWait(() -> canvasRef.get().playUnlockRipple(
                    744, 52, p -> progressCount.incrementAndGet(), unlockFinished::countDown));

            assertTrue(unlockFinished.await(1800, TimeUnit.MILLISECONDS),
                    "环境涟漪停掉定时器后，点击「解」必须正常完成水波动画并回调 onFinished");
            assertTrue(progressCount.get() > 0, "解锁水波应至少推进过一帧进度回调");
        } finally {
            runOnFxAndWait(() -> {
                VideoSceneCanvas c = canvasRef.get();
                if (c != null) {
                    c.stopAnimation();
                }
            });
        }
    }

    public void testLockScreenManagerHardDeadlineRecoversFromStalledUnlockAnimation() throws Exception {
        CountDownLatch unlockCallback = new CountDownLatch(1);
        try {
            runOnFxAndWait(() -> {
                LockScreenManager.showAllScreens(
                        "测试", "", ConfigManager.MODE_INK, SceneTheme.INK_RIVER, unlockCallback::countDown);
                List<LockScreenStage> stages = LockScreenManager.getActiveStagesForTest();
                assertTrue(!stages.isEmpty(), "应创建至少一个锁屏窗口");
                for (LockScreenStage stage : stages) {
                    stage.replaceSceneCanvasForTest(new StallingLockSceneCanvas());
                }
                stages.get(0).getSealButton().fire();
            });

            assertTrue(unlockCallback.await(2200, TimeUnit.MILLISECONDS),
                    "解锁动画卡住时，LockScreenManager 硬兜底超时必须完成解锁回调");
            assertFalse(LockScreenManager.isLocked(), "硬兜底解锁后 isLocked 必须为 false");
        } finally {
            runOnFxAndWait(LockScreenManager::hideAll);
        }
    }

    public void testSecondClickOnSealButtonForceUnlocksImmediatelyWhenAnimationStuck() throws Exception {
        CountDownLatch unlockCallback = new CountDownLatch(1);
        try {
            runOnFxAndWait(() -> {
                LockScreenManager.showAllScreens(
                        "测试", "", ConfigManager.MODE_INK, SceneTheme.INK_RIVER, unlockCallback::countDown);
                List<LockScreenStage> stages = LockScreenManager.getActiveStagesForTest();
                assertTrue(!stages.isEmpty(), "应创建至少一个锁屏窗口");
                for (LockScreenStage stage : stages) {
                    stage.replaceSceneCanvasForTest(new StallingLockSceneCanvas());
                }
                stages.get(0).getSealButton().fire();
            });

            // 超过 250ms 防抖窗口、且远早于 1250ms 硬兜底超时
            Thread.sleep(300);

            runOnFxAndWait(() -> {
                List<LockScreenStage> stages = LockScreenManager.getActiveStagesForTest();
                assertTrue(!stages.isEmpty(), "二次点击前锁屏窗口仍应在场");
                stages.get(0).getSealButton().fire();
            });

            assertTrue(unlockCallback.await(300, TimeUnit.MILLISECONDS),
                    "动画卡住期间二次点击「解」应立即强制解锁，无需等待硬兜底超时");
            assertFalse(LockScreenManager.isLocked(), "二次点击强制解锁后 isLocked 必须为 false");
        } finally {
            runOnFxAndWait(LockScreenManager::hideAll);
        }
    }
}
