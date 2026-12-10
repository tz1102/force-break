package com.tz1102.forcebreak;

import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.CacheHint;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Ellipse;
import javafx.util.Duration;

import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleConsumer;

/**
 * 护眼循环视频锁屏画布（Cover 视口裁剪 + 烘焙暗角零运行时渐算 + 多屏副屏静态节能 + 异常/超时无缝回退）。
 */
public class VideoSceneCanvas extends StackPane implements LockSceneCanvas {

    private static final double UNLOCK_DURATION_SEC = 0.72;
    private static final int UNLOCK_WAVE_COUNT = 5;
    private static final int AMBIENT_RIPPLE_SLOTS = 3;
    private static final double PLAYBACK_WATCHDOG_SEC = 4.5;

    private final double stageWidth;
    private final double stageHeight;
    private final SceneTheme fallbackTheme;
    private final long seed;
    private final boolean enableVideoPlayback;

    private final ImageView posterView;
    private ImageView vignetteView;
    private MediaPlayer mediaPlayer;
    private MediaView mediaView;
    private FadeTransition revealTransition;
    private PauseTransition playbackWatchdog;
    private boolean revealed = false;

    private LockSceneCanvas fallbackCanvas;
    private volatile String lastMediaError;

    private final List<AmbientSlot> ambientSlots = new ArrayList<>();
    private final List<UnlockWaveSlot> unlockWaveSlots = new ArrayList<>();
    private final ImageView unlockBloomView;

    private AnimationTimer rippleTimer;
    private boolean started = false;
    private boolean disposed = false;

    private boolean unlocking = false;
    private long unlockStartNano = 0L;
    private double unlockOriginX = 0.0;
    private double unlockOriginY = 0.0;
    private DoubleConsumer unlockProgressCallback;
    private Runnable unlockFinishedCallback;

    private static final class AmbientSlot {
        final Circle outer;
        final Circle inner;
        boolean active = false;
        long startNs = 0L;

        AmbientSlot(Circle outer, Circle inner) {
            this.outer = outer;
            this.inner = inner;
        }
    }

    private static final class UnlockWaveSlot {
        final Ellipse wake;
        final Ellipse crest;

        UnlockWaveSlot(Ellipse wake, Ellipse crest) {
            this.wake = wake;
            this.crest = crest;
        }
    }

    public VideoSceneCanvas(double width, double height, URI videoUri, SceneTheme fallbackTheme, long seed) {
        this(width, height, videoUri, fallbackTheme, seed, true);
    }

    public VideoSceneCanvas(double width, double height, URI videoUri, SceneTheme fallbackTheme,
                            long seed, boolean enableVideoPlayback) {
        this.stageWidth = Math.max(1.0, width);
        this.stageHeight = Math.max(1.0, height);
        this.fallbackTheme = fallbackTheme != null ? fallbackTheme : SceneTheme.INK_RIVER;
        this.seed = seed;
        this.enableVideoPlayback = enableVideoPlayback;

        setPrefSize(this.stageWidth, this.stageHeight);
        setMinSize(this.stageWidth, this.stageHeight);
        setMaxSize(this.stageWidth, this.stageHeight);
        setStyle("-fx-background-color: #0B1016;");

        this.posterView = createPosterView();
        if (posterView != null) {
            getChildren().add(posterView);
        }

        if (this.enableVideoPlayback) {
            initMediaPlayback(videoUri);
        } else if (posterView == null) {
            activateFallback("副屏静态海报缺失");
        }

        // 内置 1080p MP4 已通过 FFmpeg 烘焙夜间暗角，播放时零额外全屏叠加；仅自定义视频或静态海报挂载一次离线烘焙暗角
        if (!this.fallbackTheme.isAnimeTheme() || !this.enableVideoPlayback) {
            if (fallbackCanvas == null) {
                this.vignetteView = createBakedVignetteView();
                getChildren().add(vignetteView);
            }
        }

        this.unlockBloomView = createUnlockBloomView();
        getChildren().add(unlockBloomView);
        initAmbientRipplePool();
        initUnlockWavePool();
    }

    static Rectangle2D computeCoverViewport(double srcW, double srcH, double dstW, double dstH) {
        double sw = Math.max(1.0, srcW);
        double sh = Math.max(1.0, srcH);
        double dw = Math.max(1.0, dstW);
        double dh = Math.max(1.0, dstH);

        double srcRatio = sw / sh;
        double dstRatio = dw / dh;

        if (Math.abs(srcRatio - dstRatio) < 0.001) {
            return new Rectangle2D(0.0, 0.0, sw, sh);
        } else if (srcRatio > dstRatio) {
            double cropW = sh * dstRatio;
            double x = (sw - cropW) * 0.5;
            return new Rectangle2D(x, 0.0, cropW, sh);
        } else {
            double cropH = sw / dstRatio;
            double y = (sh - cropH) * 0.5;
            return new Rectangle2D(0.0, y, sw, cropH);
        }
    }

    private ImageView createPosterView() {
        String posterPath = SceneMediaResolver.posterResourcePath(fallbackTheme).orElse(null);
        if (posterPath == null) {
            return null;
        }
        try (InputStream is = VideoSceneCanvas.class.getResourceAsStream(posterPath)) {
            if (is == null) {
                return null;
            }
            Image img = new Image(is);
            if (img.isError() || img.getWidth() <= 0 || img.getHeight() <= 0) {
                return null;
            }
            ImageView iv = new ImageView(img);
            iv.setPreserveRatio(false);
            iv.setSmooth(false);
            iv.setMouseTransparent(true);
            iv.setViewport(computeCoverViewport(img.getWidth(), img.getHeight(), stageWidth, stageHeight));
            iv.setFitWidth(stageWidth);
            iv.setFitHeight(stageHeight);
            return iv;
        } catch (Exception ignored) {
            return null;
        }
    }

    private ImageView createBakedVignetteView() {
        int bw = 480;
        int bh = 270;
        Canvas c = new Canvas(bw, bh);
        GraphicsContext gc = c.getGraphicsContext2D();
        gc.setFill(new RadialGradient(
                0, 0,
                0.5, 0.48,
                0.68,
                true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(6, 9, 14, 0.04)),
                new Stop(0.62, Color.rgb(6, 9, 14, 0.14)),
                new Stop(1.0, Color.rgb(5, 8, 12, 0.36))
        ));
        gc.fillRect(0, 0, bw, bh);

        WritableImage img = new WritableImage(bw, bh);
        javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        c.snapshot(sp, img);

        ImageView iv = new ImageView(img);
        iv.setPreserveRatio(false);
        iv.setFitWidth(stageWidth);
        iv.setFitHeight(stageHeight);
        iv.setMouseTransparent(true);
        iv.setCache(true);
        iv.setCacheHint(CacheHint.SPEED);
        return iv;
    }

    private void initMediaPlayback(URI videoUri) {
        if (videoUri == null) {
            activateFallback("视频 URI 为空");
            return;
        }
        try {
            Media media = new Media(videoUri.toString());
            media.setOnError(() -> handleMediaError(media.getError()));

            MediaPlayer player = new MediaPlayer(media);
            player.setMute(true);
            player.setCycleCount(MediaPlayer.INDEFINITE);
            player.setOnError(() -> handleMediaError(player.getError()));

            MediaView mv = new MediaView(player);
            mv.setPreserveRatio(false);
            mv.setSmooth(false);
            mv.setMouseTransparent(true);
            mv.setFitWidth(stageWidth);
            mv.setFitHeight(stageHeight);
            mv.setOpacity(posterView != null ? 0.0 : 1.0);

            player.setOnReady(() -> {
                if (disposed || fallbackCanvas != null) {
                    return;
                }
                int w = media.getWidth();
                int h = media.getHeight();
                if (w > 0 && h > 0) {
                    mv.setViewport(computeCoverViewport(w, h, stageWidth, stageHeight));
                }
                if (started && player.getStatus() != MediaPlayer.Status.PLAYING) {
                    player.play();
                }
            });

            player.statusProperty().addListener((obs, oldStatus, newStatus) -> {
                if (disposed || fallbackCanvas != null) {
                    return;
                }
                if (newStatus == MediaPlayer.Status.PLAYING) {
                    cancelPlaybackWatchdog();
                    if (!revealed) {
                        revealed = true;
                        revealMediaView(mv);
                    }
                }
            });

            this.mediaPlayer = player;
            this.mediaView = mv;
            getChildren().add(mv);
        } catch (Exception | LinkageError ex) {
            handleMediaError(ex);
        }
    }

    private void revealMediaView(MediaView mv) {
        if (mv.getOpacity() >= 0.99) {
            if (posterView != null && fallbackCanvas == null) {
                posterView.setVisible(false);
            }
            return;
        }
        revealTransition = new FadeTransition(Duration.millis(220), mv);
        revealTransition.setFromValue(mv.getOpacity());
        revealTransition.setToValue(1.0);
        revealTransition.setOnFinished(e -> {
            if (posterView != null && fallbackCanvas == null) {
                posterView.setVisible(false);
            }
        });
        revealTransition.play();
    }

    private void armPlaybackWatchdog() {
        cancelPlaybackWatchdog();
        if (!enableVideoPlayback || mediaPlayer == null || fallbackCanvas != null || disposed) {
            return;
        }
        playbackWatchdog = new PauseTransition(Duration.seconds(PLAYBACK_WATCHDOG_SEC));
        playbackWatchdog.setOnFinished(e -> {
            if (!disposed && fallbackCanvas == null && getMediaStatus() != MediaPlayer.Status.PLAYING) {
                activateFallback("视频解码超时回退");
            }
        });
        playbackWatchdog.play();
    }

    private void cancelPlaybackWatchdog() {
        if (playbackWatchdog != null) {
            playbackWatchdog.stop();
            playbackWatchdog = null;
        }
    }

    private void handleMediaError(Throwable error) {
        String msg = error != null ? error.getMessage() : "未知媒体错误";
        this.lastMediaError = msg;
        if (Platform.isFxApplicationThread()) {
            activateFallback(msg);
        } else {
            Platform.runLater(() -> activateFallback(msg));
        }
    }

    private void activateFallback(String reason) {
        if (disposed || fallbackCanvas != null) {
            return;
        }
        this.lastMediaError = reason;
        cancelPlaybackWatchdog();
        disposePlayerOnly();

        LockSceneCanvas fb = fallbackTheme.isAnimeTheme()
                ? new AnimeSceneCanvas(stageWidth, stageHeight, fallbackTheme, seed)
                : new InkWashCanvas(stageWidth, stageHeight, ConfigManager.MODE_INK, null, seed);
        Node fbNode = fb.asNode();
        fbNode.setMouseTransparent(true);

        if (posterView != null) {
            posterView.setVisible(false);
        }
        if (mediaView != null) {
            mediaView.setVisible(false);
        }
        if (vignetteView != null) {
            vignetteView.setVisible(false);
        }

        getChildren().add(0, fbNode);
        this.fallbackCanvas = fb;
        if (started) {
            fb.startAnimation();
        }
    }

    @Override
    public Node asNode() {
        return this;
    }

    @Override
    public void startAnimation() {
        if (disposed) {
            return;
        }
        started = true;
        if (fallbackCanvas != null) {
            fallbackCanvas.startAnimation();
            return;
        }
        if (!enableVideoPlayback) {
            return;
        }
        if (mediaPlayer != null) {
            MediaPlayer.Status status = mediaPlayer.getStatus();
            if (status != MediaPlayer.Status.PLAYING && status != MediaPlayer.Status.DISPOSED) {
                mediaPlayer.play();
                armPlaybackWatchdog();
            }
        }
    }

    @Override
    public void stopAnimation() {
        started = false;
        disposed = true;
        unlocking = false;
        cancelPlaybackWatchdog();
        if (rippleTimer != null) {
            rippleTimer.stop();
            rippleTimer = null;
        }
        if (revealTransition != null) {
            revealTransition.stop();
            revealTransition = null;
        }
        if (fallbackCanvas != null) {
            fallbackCanvas.stopAnimation();
        }
        disposePlayerOnly();
    }

    private void disposePlayerOnly() {
        if (mediaView != null) {
            mediaView.setMediaPlayer(null);
        }
        if (mediaPlayer != null) {
            try {
                mediaPlayer.stop();
            } catch (Exception ignored) {
            }
            try {
                mediaPlayer.dispose();
            } catch (Exception ignored) {
            }
            mediaPlayer = null;
        }
    }

    MediaPlayer.Status getMediaStatus() {
        return mediaPlayer != null ? mediaPlayer.getStatus() : null;
    }

    String getLastMediaError() {
        return lastMediaError;
    }

    boolean isUsingFallback() {
        return fallbackCanvas != null;
    }

    boolean isVideoPlaybackEnabled() {
        return enableVideoPlayback;
    }

    // ==================== 交互与解锁水波 ====================

    @Override
    public void triggerAmbientRipple(double x, double y) {
        if (disposed) {
            return;
        }
        if (fallbackCanvas != null) {
            fallbackCanvas.triggerAmbientRipple(x, y);
            return;
        }
        if (unlocking) {
            return;
        }
        AmbientSlot chosen = ambientSlots.get(0);
        for (AmbientSlot slot : ambientSlots) {
            if (!slot.active) {
                chosen = slot;
                break;
            }
            if (slot.startNs < chosen.startNs) {
                chosen = slot;
            }
        }
        chosen.active = true;
        chosen.startNs = System.nanoTime();
        chosen.outer.setCenterX(x);
        chosen.outer.setCenterY(y);
        chosen.outer.setRadius(10);
        chosen.outer.setVisible(true);

        chosen.inner.setCenterX(x);
        chosen.inner.setCenterY(y);
        chosen.inner.setRadius(6);
        chosen.inner.setVisible(true);

        ensureRippleTimerRunning();
    }

    @Override
    public void playUnlockRipple(double originX, double originY, DoubleConsumer onProgress, Runnable onFinished) {
        if (disposed) {
            return;
        }
        if (fallbackCanvas != null) {
            fallbackCanvas.playUnlockRipple(originX, originY, onProgress, onFinished);
            return;
        }
        // 解锁涟漪期间暂停后台视频解码，把软件渲染带宽让给全屏水波
        cancelPlaybackWatchdog();
        if (mediaPlayer != null && mediaPlayer.getStatus() == MediaPlayer.Status.PLAYING) {
            try {
                mediaPlayer.pause();
            } catch (Exception ignored) {
            }
        }

        this.unlockOriginX = originX;
        this.unlockOriginY = originY;
        this.unlockProgressCallback = onProgress;
        this.unlockFinishedCallback = onFinished;
        this.unlockStartNano = System.nanoTime();
        this.unlocking = true;

        unlockBloomView.relocate(originX - 130.0, originY - 130.0);
        unlockBloomView.setVisible(true);
        ensureRippleTimerRunning();
    }

    private void ensureRippleTimerRunning() {
        if (rippleTimer != null) {
            return;
        }
        rippleTimer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                boolean anyAmbient = updateAmbientRipples(now);
                boolean unlockActive = updateUnlockState(now);
                if (!anyAmbient && !unlockActive) {
                    stop();
                }
            }
        };
        rippleTimer.start();
    }

    private boolean updateAmbientRipples(long now) {
        boolean anyActive = false;
        for (AmbientSlot slot : ambientSlots) {
            if (!slot.active) {
                continue;
            }
            double elapsed = (now - slot.startNs) / 1_000_000_000.0;
            if (elapsed >= 1.15) {
                slot.active = false;
                slot.outer.setVisible(false);
                slot.inner.setVisible(false);
                continue;
            }
            anyActive = true;
            double u = elapsed / 1.15;
            double ease = 1.0 - Math.pow(1.0 - u, 2.4);
            double r = 10.0 + ease * 135.0;
            double fade = 1.0 - ease;

            slot.outer.setRadius(r);
            slot.outer.setOpacity(0.55 * fade);
            slot.inner.setRadius(r * 0.86);
            slot.inner.setOpacity(0.45 * fade);
        }
        return anyActive;
    }

    private boolean updateUnlockState(long now) {
        if (!unlocking) {
            return false;
        }
        double elapsed = (now - unlockStartNano) / 1_000_000_000.0;
        double progress = Math.min(1.0, elapsed / UNLOCK_DURATION_SEC);
        updateUnlockWaveNodes(unlockOriginX, unlockOriginY, progress);
        if (unlockProgressCallback != null) {
            unlockProgressCallback.accept(progress);
        }
        if (progress >= 1.0) {
            unlocking = false;
            unlockBloomView.setVisible(false);
            for (UnlockWaveSlot slot : unlockWaveSlots) {
                slot.wake.setVisible(false);
                slot.crest.setVisible(false);
            }
            Runnable done = unlockFinishedCallback;
            unlockFinishedCallback = null;
            if (done != null) {
                done.run();
            }
            return false;
        }
        return true;
    }

    private void updateUnlockWaveNodes(double ox, double oy, double progress) {
        double maxR = Math.hypot(stageWidth, stageHeight) * 0.92;
        double bloomP = Math.min(1.0, progress / 0.42);
        unlockBloomView.setOpacity(Math.max(0.0, 1.0 - bloomP));
        double bloomScale = 0.6 + bloomP * 1.4;
        unlockBloomView.setScaleX(bloomScale);
        unlockBloomView.setScaleY(bloomScale);

        for (int i = 0; i < unlockWaveSlots.size(); i++) {
            double delay = i * 0.085;
            double u = Math.max(0.0, Math.min(1.0, (progress - delay) / (1.0 - delay)));
            UnlockWaveSlot slot = unlockWaveSlots.get(i);
            if (u <= 0.0 || u >= 1.0) {
                slot.wake.setVisible(false);
                slot.crest.setVisible(false);
                continue;
            }
            double ease = 1.0 - Math.pow(1.0 - u, 2.6);
            double rx = 18.0 + ease * maxR * (1.0 - i * 0.06);
            double ry = rx * 0.90;
            double fade = (1.0 - u) * (1.0 - i * 0.11);

            slot.wake.setCenterX(ox);
            slot.wake.setCenterY(oy);
            slot.wake.setRadiusX(rx);
            slot.wake.setRadiusY(ry);
            slot.wake.setOpacity(fade);
            slot.wake.setVisible(true);

            slot.crest.setCenterX(ox);
            slot.crest.setCenterY(oy);
            slot.crest.setRadiusX(rx * 0.97);
            slot.crest.setRadiusY(ry * 0.97);
            slot.crest.setOpacity(fade);
            slot.crest.setVisible(true);
        }
    }

    private Color accentRingColor() {
        return switch (fallbackTheme) {
            case ANIME_FIREFLY -> Color.rgb(122, 190, 162, 0.52);
            case ANIME_RAIN -> Color.rgb(142, 174, 202, 0.50);
            case ANIME_STARSEA -> Color.rgb(126, 182, 232, 0.54);
            default -> Color.rgb(122, 186, 178, 0.50);
        };
    }

    private Color accentCoreColor() {
        return switch (fallbackTheme) {
            case ANIME_FIREFLY -> Color.rgb(244, 242, 198, 0.65);
            case ANIME_RAIN -> Color.rgb(232, 236, 242, 0.60);
            case ANIME_STARSEA -> Color.rgb(230, 242, 255, 0.68);
            default -> Color.rgb(234, 228, 215, 0.62);
        };
    }

    private ImageView createUnlockBloomView() {
        Color c = accentCoreColor();
        WritableImage img = bakeRadialSprite(260,
                Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.34),
                Color.color(0.75, 0.26, 0.19, 0.20),
                Color.TRANSPARENT);
        ImageView iv = new ImageView(img);
        iv.setManaged(false);
        iv.setMouseTransparent(true);
        iv.setVisible(false);
        iv.setCache(true);
        iv.setCacheHint(CacheHint.SPEED);
        return iv;
    }

    private static WritableImage bakeRadialSprite(int size, Color inner, Color mid, Color outer) {
        WritableImage img = new WritableImage(size, size);
        PixelWriter pw = img.getPixelWriter();
        double half = size / 2.0;
        for (int y = 0; y < size; y++) {
            double dy = (y + 0.5 - half) / half;
            for (int x = 0; x < size; x++) {
                double dx = (x + 0.5 - half) / half;
                double d = Math.hypot(dx, dy);
                if (d >= 1.0) {
                    pw.setColor(x, y, Color.TRANSPARENT);
                } else if (d < 0.35) {
                    double t = d / 0.35;
                    pw.setColor(x, y, inner.interpolate(mid, t));
                } else {
                    double t = (d - 0.35) / 0.65;
                    pw.setColor(x, y, mid.interpolate(outer, t));
                }
            }
        }
        return img;
    }

    private void initAmbientRipplePool() {
        Color ringCol = accentRingColor();
        Color coreCol = accentCoreColor();
        for (int i = 0; i < AMBIENT_RIPPLE_SLOTS; i++) {
            Circle outer = new Circle(10);
            outer.setManaged(false);
            outer.setMouseTransparent(true);
            outer.setFill(null);
            outer.setStroke(ringCol);
            outer.setStrokeWidth(2.6);
            outer.setVisible(false);

            Circle inner = new Circle(8);
            inner.setManaged(false);
            inner.setMouseTransparent(true);
            inner.setFill(null);
            inner.setStroke(coreCol);
            inner.setStrokeWidth(1.5);
            inner.setVisible(false);

            ambientSlots.add(new AmbientSlot(outer, inner));
            getChildren().addAll(outer, inner);
        }
    }

    private void initUnlockWavePool() {
        Color ringCol = accentRingColor();
        Color coreCol = accentCoreColor();
        for (int i = 0; i < UNLOCK_WAVE_COUNT; i++) {
            Ellipse wake = new Ellipse(20, 20);
            wake.setManaged(false);
            wake.setMouseTransparent(true);
            wake.setFill(null);
            wake.setStroke(Color.color(ringCol.getRed(), ringCol.getGreen(), ringCol.getBlue(), 0.24));
            wake.setStrokeWidth(Math.max(12.0, 22.0 - i * 2.0));
            wake.setVisible(false);

            Ellipse crest = new Ellipse(20, 20);
            crest.setManaged(false);
            crest.setMouseTransparent(true);
            crest.setFill(null);
            crest.setStroke(coreCol);
            crest.setStrokeWidth(Math.max(1.4, 2.8 - i * 0.25));
            crest.setVisible(false);

            unlockWaveSlots.add(new UnlockWaveSlot(wake, crest));
            getChildren().addAll(wake, crest);
        }
    }
}
