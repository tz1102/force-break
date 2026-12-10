package com.tz1102.forcebreak;

import javafx.animation.AnimationTimer;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.CacheHint;
import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.ImageView;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Rectangle;
import javafx.stage.Popup;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.util.Objects;
import java.util.function.LongConsumer;

public class WarningPopup {
    private static final double CARD_WIDTH = 316.0;
    private static final double CARD_HEIGHT = 148.0;
    private static final double SHADOW_PAD = 34.0;
    private static final int TOTAL_WARN_SECONDS = 30;

    private final Popup popup;
    private final Stage dummyOwner;
    private final StackPane wrapper;
    private final StackPane card;
    private final ImageView mist1;
    private final ImageView mist2;
    private final Label timeLabel;
    private final Rectangle progressBar;

    private AnimationTimer mistTimer;
    private Timeline activeTransition;
    private long showStartNano = 0L;
    private long activeSessionId = -1L;
    private boolean hiding = false;

    public WarningPopup(LongConsumer onDelay, Runnable onIgnore) {
        dummyOwner = new Stage(StageStyle.UTILITY);
        dummyOwner.setOpacity(0);
        dummyOwner.setAlwaysOnTop(true);
        dummyOwner.setWidth(1);
        dummyOwner.setHeight(1);
        dummyOwner.setX(-10000);
        dummyOwner.setY(-10000);
        dummyOwner.show();

        popup = new Popup();
        popup.setAutoHide(false);

        // 离线烘焙卡片静态夜墨远山底图，运行期零重复重绘
        ImageView backdropView = new ImageView(bakeCardBackdrop());
        backdropView.setCache(true);
        backdropView.setCacheHint(CacheHint.SPEED);

        WritableImage mistSprite = bakeMistSprite();
        mist1 = new ImageView(mistSprite);
        mist1.setManaged(false);
        mist1.setOpacity(0.75);
        mist1.setCache(true);
        mist1.setCacheHint(CacheHint.SPEED);
        mist1.relocate(0, 26);

        mist2 = new ImageView(mistSprite);
        mist2.setManaged(false);
        mist2.setOpacity(0.65);
        mist2.setCache(true);
        mist2.setCacheHint(CacheHint.SPEED);
        mist2.relocate(0, 74);

        // 头部：夜墨高清图标 + 标题 + 右侧倒计时
        Node popupBrandIcon = App.createBrandIconView(24.0);
        if (popupBrandIcon == null) {
            Label sealMark = new Label("息");
            sealMark.setPrefSize(24, 24);
            sealMark.setMinSize(24, 24);
            sealMark.setMaxSize(24, 24);
            sealMark.setAlignment(Pos.CENTER);
            sealMark.setStyle(
                    "-fx-background-color: #C04231;" +
                    "-fx-background-radius: 4;" +
                    "-fx-border-color: rgba(247, 241, 229, 0.35);" +
                    "-fx-border-width: 1;" +
                    "-fx-border-radius: 4;" +
                    "-fx-font-family: 'KaiTi', 'FangSong', serif;" +
                    "-fx-font-size: 12px;" +
                    "-fx-text-fill: #F7F1E5;"
            );
            popupBrandIcon = sealMark;
        }

        Label titleLabel = new Label("即将入静歇息");
        titleLabel.getStyleClass().add("ink-popup-title");

        Region headerSpacer = new Region();
        HBox.setHgrow(headerSpacer, Priority.ALWAYS);

        timeLabel = new Label("30s");
        timeLabel.getStyleClass().add("ink-popup-timer");

        HBox headerRow = new HBox(9, popupBrandIcon, titleLabel, headerSpacer, timeLabel);
        headerRow.setAlignment(Pos.CENTER_LEFT);

        Label subtitleLabel = new Label("稍作停顿，松弛肩颈与双眼");
        subtitleLabel.getStyleClass().add("ink-popup-subtitle");

        Region bodySpacer = new Region();
        VBox.setVgrow(bodySpacer, Priority.ALWAYS);

        Button delayBtn = new Button("延时 15 分钟");
        delayBtn.getStyleClass().add("ink-popup-btn-primary");
        delayBtn.setOnAction(e -> {
            if (hiding) return;
            long sid = activeSessionId;
            if (onDelay != null) {
                onDelay.accept(sid);
            }
            hideAnimated();
        });

        Button ignoreBtn = new Button("暂且忽略");
        ignoreBtn.getStyleClass().add("ink-popup-btn-ghost");
        ignoreBtn.setOnAction(e -> {
            if (hiding) return;
            if (onIgnore != null) {
                onIgnore.run();
            }
            hideAnimated();
        });

        HBox btnBox = new HBox(10, delayBtn, ignoreBtn);
        btnBox.setAlignment(Pos.CENTER_RIGHT);

        VBox content = new VBox(8, headerRow, subtitleLabel, bodySpacer, btnBox);
        content.setPadding(new Insets(16, 18, 18, 18));

        progressBar = new Rectangle(CARD_WIDTH, 2.5);
        progressBar.setFill(Color.web("#5B8783"));

        card = new StackPane();
        card.setPrefSize(CARD_WIDTH, CARD_HEIGHT);
        card.setMinSize(CARD_WIDTH, CARD_HEIGHT);
        card.setMaxSize(CARD_WIDTH, CARD_HEIGHT);

        // 独立阴影底板并缓存，避免入退场位移动画触发重模糊或字体发虚
        Region shadowPlate = new Region();
        shadowPlate.setPrefSize(CARD_WIDTH, CARD_HEIGHT);
        shadowPlate.setMinSize(CARD_WIDTH, CARD_HEIGHT);
        shadowPlate.setMaxSize(CARD_WIDTH, CARD_HEIGHT);
        shadowPlate.setStyle("-fx-background-color: #141B22; -fx-background-radius: 12;");
        DropShadow shadow = new DropShadow();
        shadow.setColor(Color.rgb(4, 7, 10, 0.72));
        shadow.setRadius(22);
        shadow.setOffsetY(8);
        shadowPlate.setEffect(shadow);
        shadowPlate.setCache(true);
        shadowPlate.setCacheHint(CacheHint.SPEED);

        Rectangle clipRect = new Rectangle(CARD_WIDTH, CARD_HEIGHT);
        clipRect.setArcWidth(24);
        clipRect.setArcHeight(24);
        StackPane clippedInner = new StackPane(backdropView, mist1, mist2, content, progressBar);
        StackPane.setAlignment(progressBar, Pos.BOTTOM_LEFT);
        clippedInner.setPrefSize(CARD_WIDTH, CARD_HEIGHT);
        clippedInner.setClip(clipRect);

        Region borderOverlay = new Region();
        borderOverlay.setMouseTransparent(true);
        borderOverlay.setPrefSize(CARD_WIDTH, CARD_HEIGHT);
        borderOverlay.setStyle(
                "-fx-background-color: transparent;" +
                "-fx-border-color: #2A3642;" +
                "-fx-border-width: 1;" +
                "-fx-border-radius: 12;"
        );

        card.getChildren().setAll(shadowPlate, clippedInner, borderOverlay);

        wrapper = new StackPane(card);
        wrapper.setPadding(new Insets(SHADOW_PAD));
        wrapper.setStyle("-fx-background-color: transparent;");
        try {
            wrapper.getStylesheets().add(Objects.requireNonNull(getClass().getResource("/application.css")).toExternalForm());
        } catch (Exception ignored) {
        }

        popup.getContent().add(wrapper);
        drawCardAtmosphere(0.5);
    }

    private WritableImage bakeCardBackdrop() {
        int w = (int) CARD_WIDTH;
        int h = (int) CARD_HEIGHT;
        Canvas c = new Canvas(w, h);
        GraphicsContext gc = c.getGraphicsContext2D();

        LinearGradient base = new LinearGradient(
                0, 0, 1, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.web("#16202A")),
                new Stop(0.6, Color.web("#131A22")),
                new Stop(1.0, Color.web("#0F151C"))
        );
        gc.setFill(base);
        gc.fillRect(0, 0, w, h);

        LinearGradient ridgeGrad = new LinearGradient(
                0, h * 0.56, 0, h, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(28, 44, 56, 0.45)),
                new Stop(1.0, Color.rgb(15, 21, 28, 0.0))
        );
        gc.setFill(ridgeGrad);
        gc.beginPath();
        gc.moveTo(0, h);
        gc.lineTo(0, h * 0.78);
        gc.bezierCurveTo(w * 0.25, h * 0.58, w * 0.48, h * 0.80, w * 0.74, h * 0.68);
        gc.bezierCurveTo(w * 0.86, h * 0.63, w * 0.94, h * 0.66, w, h * 0.70);
        gc.lineTo(w, h);
        gc.closePath();
        gc.fill();

        WritableImage out = new WritableImage(w, h);
        c.snapshot(null, out);
        return out;
    }

    private WritableImage bakeMistSprite() {
        int mw = 170, mh = 56;
        Canvas c = new Canvas(mw, mh);
        GraphicsContext gc = c.getGraphicsContext2D();
        RadialGradient rg = new RadialGradient(
                0, 0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(176, 198, 208, 0.14)),
                new Stop(0.5, Color.rgb(140, 166, 178, 0.06)),
                new Stop(1.0, Color.rgb(110, 136, 148, 0.0))
        );
        gc.setFill(rg);
        gc.fillOval(0, 0, mw, mh);
        WritableImage out = new WritableImage(mw, mh);
        SnapshotParameters sp = new SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        c.snapshot(sp, out);
        return out;
    }

    public boolean isShowing() {
        return popup.isShowing();
    }

    public Node getPreviewNode() {
        return wrapper;
    }

    public void showAtBottomRight(long sessionId, int initialSeconds) {
        hiding = false;
        activeSessionId = sessionId;
        stopTransition();

        updateSecondsSync(initialSeconds);

        if (!isShowing()) {
            Rectangle2D bounds = Screen.getPrimary().getVisualBounds();
            double x = bounds.getMaxX() - (CARD_WIDTH + SHADOW_PAD * 2) + (SHADOW_PAD - 20);
            double y = bounds.getMaxY() - (CARD_HEIGHT + SHADOW_PAD * 2) + (SHADOW_PAD - 20);

            card.setOpacity(0.0);
            card.setTranslateY(18.0);
            popup.show(dummyOwner, x, y);
        }

        Interpolator easeOut = Interpolator.SPLINE(0.16, 1.0, 0.3, 1.0);
        activeTransition = new Timeline(
                new KeyFrame(Duration.ZERO,
                        new KeyValue(card.opacityProperty(), card.getOpacity()),
                        new KeyValue(card.translateYProperty(), card.getTranslateY())
                ),
                new KeyFrame(Duration.millis(360),
                        new KeyValue(card.opacityProperty(), 1.0, easeOut),
                        new KeyValue(card.translateYProperty(), 0.0, easeOut)
                )
        );
        activeTransition.setOnFinished(e -> {
            if (isShowing() && !hiding) {
                startMistAnimation();
            }
        });
        activeTransition.play();
    }

    public void updateSeconds(long sessionId, int seconds) {
        Runnable task = () -> {
            if (isShowing() && !hiding && activeSessionId == sessionId) {
                updateSecondsSync(seconds);
            }
        };
        if (Platform.isFxApplicationThread()) {
            task.run();
        } else {
            Platform.runLater(task);
        }
    }

    public void updateSecondsSync(int seconds) {
        int clamped = Math.max(0, seconds);
        timeLabel.setText(clamped + "s");

        double ratio = Math.min(1.0, clamped / (double) TOTAL_WARN_SECONDS);
        progressBar.setWidth(CARD_WIDTH * ratio);
        progressBar.setFill(clamped <= 10 ? Color.web("#D98C4A") : Color.web("#5B8783"));
        timeLabel.setStyle(clamped <= 5
                ? "-fx-text-fill: #E87D5F;"
                : "-fx-text-fill: #D98C4A;");
    }

    private void hideAnimated() {
        if (hiding) return;
        if (!isShowing()) {
            return;
        }
        hiding = true;
        stopTransition();
        stopMistAnimation();

        Interpolator easeIn = Interpolator.SPLINE(0.4, 0.0, 1.0, 1.0);
        activeTransition = new Timeline(
                new KeyFrame(Duration.ZERO,
                        new KeyValue(card.opacityProperty(), card.getOpacity()),
                        new KeyValue(card.translateYProperty(), card.getTranslateY())
                ),
                new KeyFrame(Duration.millis(200),
                        new KeyValue(card.opacityProperty(), 0.0, easeIn),
                        new KeyValue(card.translateYProperty(), 14.0, easeIn)
                )
        );
        activeTransition.setOnFinished(e -> hide());
        activeTransition.play();
    }

    public void hide() {
        activeSessionId = -1L;
        hiding = false;
        stopTransition();
        stopMistAnimation();
        if (popup != null && popup.isShowing()) {
            popup.hide();
        }
    }

    public void dispose() {
        hide();
        if (dummyOwner != null && dummyOwner.isShowing()) {
            dummyOwner.close();
        }
    }

    private void stopTransition() {
        if (activeTransition != null) {
            activeTransition.stop();
            activeTransition = null;
        }
    }

    private void startMistAnimation() {
        if (mistTimer != null) return;
        showStartNano = 0L;
        mistTimer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (showStartNano == 0L) {
                    showStartNano = now;
                }
                drawCardAtmosphere((now - showStartNano) / 1_000_000_000.0);
            }
        };
        mistTimer.start();
    }

    private void stopMistAnimation() {
        if (mistTimer != null) {
            mistTimer.stop();
            mistTimer = null;
        }
    }

    public void drawCardAtmosphere(double t) {
        double m1x = ((t * 11.0 + 20) % (CARD_WIDTH + 190)) - 170;
        double m2x = ((t * 15.0 + 180) % (CARD_WIDTH + 190)) - 170;
        mist1.setTranslateX(m1x);
        mist1.setTranslateY(Math.sin(t * 0.8) * 3.5);
        mist2.setTranslateX(m2x);
        mist2.setTranslateY(Math.cos(t * 0.7) * 3.5);
    }
}
