package com.tz1102.forcebreak;

import javafx.scene.Node;

import java.util.function.DoubleConsumer;

/**
 * 锁屏动态画卷统一契约（供宋韵水墨与护眼二次元画卷共用）。
 */
public interface LockSceneCanvas {
    Node asNode();

    void startAnimation();

    void stopAnimation();

    void triggerAmbientRipple(double x, double y);

    void playUnlockRipple(double originX, double originY, DoubleConsumer onProgress, Runnable onFinished);
}
