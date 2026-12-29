package com.tz1102.forcebreak;

import javafx.application.Platform;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.CacheHint;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.effect.DropShadow;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import java.util.Objects;

public class LockScreenStage extends Stage {
    private static final Color BG_COLOR = Color.web("#0E1318");

    private final Screen screen;
    private final StackPane root;
    private final Label messageLabel;
    private final Button sealButton;
    private final Region sealFrame;
    private final Rectangle hoverAura;

    private LockSceneCanvas sceneCanvas;
    private boolean unlocking = false;

    public LockScreenStage(Screen screen, Runnable onUnlockRequest) {
        this.screen = screen;

        // 1. 无边框、禁止缩放、置顶。多屏模式下用无边框+精准覆盖最稳
        initStyle(StageStyle.UNDECORATED);
        App.installStageIcon(this);
        setResizable(false);
        setAlwaysOnTop(true);
        setTitle("ForceBreak");
        setOpacity(1.0);
        setOnCloseRequest(Event::consume);

        iconifiedProperty().addListener((obs, wasIconified, isNowIconified) -> {
            if (isNowIconified && isShowing() && !unlocking) {
                Platform.runLater(() -> {
                    if (isShowing() && !unlocking) {
                        setIconified(false);
                        bringToFrontAndTop();
                    }
                });
            }
        });

        root = new StackPane();
        root.setStyle("-fx-background-color: #0E1318;");

        // 2. 中央留白书法寄语（无文字时彻底隐藏）
        messageLabel = new Label();
        messageLabel.getStyleClass().add("ink-lock-message");
        messageLabel.setWrapText(true);
        messageLabel.setAlignment(Pos.CENTER);
        messageLabel.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        messageLabel.setMaxWidth(screen.getBounds().getWidth() * 0.66);
        messageLabel.setMouseTransparent(true);
        DropShadow textShadow = new DropShadow();
        textShadow.setColor(Color.rgb(5, 8, 12, 0.88));
        textShadow.setRadius(16);
        textShadow.setOffsetY(3);
        messageLabel.setEffect(textShadow);
        messageLabel.setCache(true);
        messageLabel.setCacheHint(CacheHint.SPEED);
        messageLabel.setVisible(false);
        messageLabel.setManaged(false);

        // 3. 右上角朱砂印章解锁按钮（「解」）
        hoverAura = new Rectangle(52, 52);
        hoverAura.setArcWidth(8);
        hoverAura.setArcHeight(8);
        hoverAura.setFill(Color.TRANSPARENT);
        hoverAura.setStroke(Color.rgb(212, 78, 59, 0.0));
        hoverAura.setStrokeWidth(1.5);
        hoverAura.setMouseTransparent(true);

        sealFrame = new Region();
        sealFrame.setPrefSize(40, 40);
        sealFrame.setMaxSize(40, 40);
        sealFrame.setMouseTransparent(true);
        sealFrame.setStyle("-fx-border-color: rgba(247, 241, 229, 0.42); -fx-border-width: 1; -fx-border-radius: 3;");

        Label sealGlyph = new Label("解");
        sealGlyph.setMouseTransparent(true);
        sealGlyph.setStyle("-fx-font-family: 'KaiTi', 'FangSong', serif; -fx-font-size: 22px; -fx-text-fill: #F7F1E5;");

        StackPane sealGraphic = new StackPane(hoverAura, sealFrame, sealGlyph);
        sealGraphic.setPrefSize(48, 48);

        sealButton = new Button();
        sealButton.setGraphic(sealGraphic);
        sealButton.setPrefSize(48, 48);
        sealButton.setMinSize(48, 48);
        sealButton.setMaxSize(48, 48);
        sealButton.setTooltip(new Tooltip("点击印章 · 水波解锁"));
        sealButton.setCache(true);
        sealButton.setCacheHint(CacheHint.SPEED);
        applySealStyle(false);

        sealButton.setOnMouseEntered(e -> {
            applySealStyle(true);
            hoverAura.setStroke(Color.rgb(225, 118, 98, 0.55));
        });
        sealButton.setOnMouseExited(e -> {
            applySealStyle(false);
            hoverAura.setStroke(Color.rgb(212, 78, 59, 0.0));
        });
        sealButton.setOnAction(e -> {
            if (onUnlockRequest != null) {
                onUnlockRequest.run();
            }
        });
        sealButton.setOnMouseClicked(e -> {
            e.consume();
            if (onUnlockRequest != null) {
                onUnlockRequest.run();
            }
        });

        // 点击水墨画卷任意空白处，轻泛水波涟漪（不触发解锁）
        root.setOnMouseClicked(e -> {
            if (!unlocking && sceneCanvas != null) {
                sceneCanvas.triggerAmbientRipple(e.getX(), e.getY());
            }
        });

        root.getChildren().addAll(messageLabel, sealButton);
        StackPane.setAlignment(messageLabel, Pos.CENTER);
        StackPane.setAlignment(sealButton, Pos.TOP_RIGHT);
        StackPane.setMargin(sealButton, new Insets(28, 32, 0, 0));

        // 4. 精准覆盖目标屏幕
        Rectangle2D bounds = screen.getBounds();
        Scene scene = new Scene(root, bounds.getWidth(), bounds.getHeight(), BG_COLOR);
        try {
            scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource("/application.css")).toExternalForm());
        } catch (Exception ignored) {
        }
        setScene(scene);
        applyScreenBounds();
    }

    private void applySealStyle(boolean hovered) {
        String bg = hovered ? "#D44E3B" : "#C04231";
        String border = hovered ? "rgba(247, 241, 229, 0.45)" : "rgba(247, 241, 229, 0.25)";
        sealButton.setStyle(
                "-fx-background-color: " + bg + ";" +
                "-fx-background-radius: 5;" +
                "-fx-border-color: " + border + ";" +
                "-fx-border-width: 1;" +
                "-fx-border-radius: 5;" +
                "-fx-padding: 0;" +
                "-fx-cursor: hand;" +
                "-fx-effect: dropshadow(gaussian, rgba(0,0,0,0.45), 14, 0, 0, 4);"
        );
    }

    public void applyScreenBounds() {
        Rectangle2D bounds = screen.getBounds();
        setX(bounds.getMinX());
        setY(bounds.getMinY());
        setWidth(bounds.getWidth());
        setHeight(bounds.getHeight());
    }

    public void updateContent(String message, String imagePath) {
        updateContent(message, imagePath, ConfigManager.MODE_INK);
    }

    public void updateContent(String message, String imagePath, String lockMode) {
        updateContent(message, imagePath, lockMode, null);
    }

    public void updateContent(
            String message,
            String imagePath,
            String lockMode,
            InkWashCanvas.WeatherType initialWeather
    ) {
        updateContent(message, imagePath, lockMode, SceneTheme.INK_RIVER, initialWeather);
    }

    public void updateContent(
            String message,
            String imagePath,
            String lockMode,
            SceneTheme concreteTheme,
            InkWashCanvas.WeatherType initialWeather
    ) {
        updateContent(message, imagePath, lockMode, concreteTheme, initialWeather, true);
    }

    public void updateContent(
            String message,
            String imagePath,
            String lockMode,
            SceneTheme concreteTheme,
            InkWashCanvas.WeatherType initialWeather,
            boolean primaryDisplay
    ) {
        unlocking = false;
        setOpacity(1.0);
        messageLabel.setOpacity(1.0);
        messageLabel.setTranslateY(0.0);
        sealButton.setOpacity(1.0);
        sealButton.setScaleX(1.0);
        sealButton.setScaleY(1.0);

        if (message == null || message.trim().isEmpty()) {
            messageLabel.setVisible(false);
            messageLabel.setManaged(false);
        } else {
            messageLabel.setText(message);
            messageLabel.setVisible(true);
            messageLabel.setManaged(true);
        }

        if (sceneCanvas != null) {
            sceneCanvas.stopAnimation();
            root.getChildren().remove(sceneCanvas.asNode());
        }

        Rectangle2D bounds = screen.getBounds();
        root.setPrefSize(bounds.getWidth(), bounds.getHeight());
        long seed = Double.doubleToLongBits(bounds.getMinX() * 31 + bounds.getMinY() * 17 + bounds.getWidth());
        SceneTheme resolved = (concreteTheme != null && concreteTheme != SceneTheme.RANDOM)
                ? concreteTheme
                : SceneTheme.INK_RIVER;

        if (ConfigManager.MODE_INK.equals(lockMode) && resolved.isAnimeTheme()) {
            var themeVideo = SceneMediaResolver.resolveThemeVideoUri(resolved);
            sceneCanvas = themeVideo
                    .map(uri -> (LockSceneCanvas) new VideoSceneCanvas(
                            bounds.getWidth(), bounds.getHeight(), uri, resolved, seed, primaryDisplay))
                    .orElseGet(() -> new AnimeSceneCanvas(bounds.getWidth(), bounds.getHeight(), resolved, seed));
        } else {
            var customVideo = primaryDisplay
                    ? SceneMediaResolver.resolveCustomVideoUri(imagePath)
                    : java.util.Optional.<java.net.URI>empty();
            sceneCanvas = customVideo
                    .map(uri -> (LockSceneCanvas) new VideoSceneCanvas(
                            bounds.getWidth(), bounds.getHeight(), uri, SceneTheme.INK_RIVER, seed, true))
                    .orElseGet(() -> new InkWashCanvas(bounds.getWidth(), bounds.getHeight(), lockMode, imagePath, seed, initialWeather));
        }
        sceneCanvas.asNode().setMouseTransparent(true);
        root.getChildren().add(0, sceneCanvas.asNode());
    }

    public void previewWeatherFrame(InkWashCanvas.WeatherType weather, double sampleTimeSec) {
        if (sceneCanvas instanceof InkWashCanvas inkWash) {
            inkWash.setWeatherForPreview(weather, sampleTimeSec);
        }
    }

    public void previewThemeFrame(double sampleTimeSec) {
        if (sceneCanvas instanceof AnimeSceneCanvas anime) {
            anime.renderPreviewFrame(sampleTimeSec);
        }
    }

    public void startAnimation() {
        if (sceneCanvas != null) {
            sceneCanvas.startAnimation();
        }
    }

    public void stopAnimation() {
        if (sceneCanvas != null) {
            sceneCanvas.stopAnimation();
        }
    }

    public void disposeStage() {
        stopAnimation();
        sealButton.setTooltip(null);
        sealButton.setOnAction(null);
        sealButton.setOnMouseClicked(null);
        sealButton.setOnMouseEntered(null);
        sealButton.setOnMouseExited(null);
        sealButton.setCache(false);
        messageLabel.setEffect(null);
        messageLabel.setCache(false);
        root.setOnMouseClicked(null);
        root.getChildren().clear();
        sceneCanvas = null;
        if (isShowing()) {
            hide();
        }
        setScene(null);
    }

    Button getSealButton() {
        return sealButton;
    }

    LockSceneCanvas getSceneCanvas() {
        return sceneCanvas;
    }

    void replaceSceneCanvasForTest(LockSceneCanvas customCanvas) {
        if (sceneCanvas != null) {
            sceneCanvas.stopAnimation();
            root.getChildren().remove(sceneCanvas.asNode());
        }
        this.sceneCanvas = customCanvas;
        if (customCanvas != null) {
            customCanvas.asNode().setMouseTransparent(true);
            root.getChildren().add(0, customCanvas.asNode());
        }
    }

    public void startUnlockAnimation(Runnable onFinished) {
        if (unlocking) {
            return;
        }
        unlocking = true;

        double[] origin = resolveSealOrigin();
        if (sceneCanvas == null) {
            if (onFinished != null) onFinished.run();
            return;
        }

        try {
            sceneCanvas.playUnlockRipple(origin[0], origin[1], this::applyUnlockProgressVisuals, onFinished);
        } catch (Throwable ex) {
            if (onFinished != null) {
                onFinished.run();
            }
        }
    }

    private void applyUnlockProgressVisuals(double progress) {
        // 前 38% 期间，中央文字上浮淡出，朱砂印章轻绽隐去
        double textFade = Math.min(1.0, progress / 0.38);
        double easeText = 1.0 - Math.pow(1.0 - textFade, 2);
        messageLabel.setOpacity(Math.max(0.0, 1.0 - easeText));
        messageLabel.setTranslateY(-18.0 * easeText);

        sealButton.setOpacity(Math.max(0.0, 1.0 - easeText));
        double s = 1.0 + 0.12 * easeText;
        sealButton.setScaleX(s);
        sealButton.setScaleY(s);

        // 后 70% 期间，整幅夜墨幕布随水波荡漾柔化透明并揭示桌面
        if (progress >= 0.30) {
            double u = (progress - 0.30) / 0.70;
            double smooth = u * u * (3.0 - 2.0 * u);
            setOpacity(Math.max(0.0, 1.0 - smooth));
        }
    }

    /**
     * 供静态截图验证渲染指定水波进度帧。
     */
    public void previewUnlockFrame(double progress) {
        double[] origin = resolveSealOrigin();
        applyUnlockProgressVisuals(progress);
        if (sceneCanvas instanceof InkWashCanvas inkWash) {
            inkWash.renderUnlockPreviewFrame(origin[0], origin[1], progress);
        }
    }

    private double[] resolveSealOrigin() {
        Rectangle2D bounds = screen.getBounds();
        double cx = bounds.getWidth() - 56.0;
        double cy = 52.0;
        Bounds b = sealButton.getBoundsInParent();
        if (b != null && b.getWidth() > 0 && b.getHeight() > 0) {
            cx = b.getMinX() + b.getWidth() * 0.5;
            cy = b.getMinY() + b.getHeight() * 0.5;
        }
        return new double[]{cx, cy};
    }

    public void bringToFrontAndTop() {
        if (!isShowing() || unlocking) return;
        applyScreenBounds();
        setAlwaysOnTop(false);
        setAlwaysOnTop(true);
        toFront();
        requestFocus();
    }
}
