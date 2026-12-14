package com.tz1102.forcebreak;

import javafx.animation.AnimationTimer;
import javafx.scene.CacheHint;
import javafx.scene.Node;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Ellipse;
import javafx.scene.shape.Line;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.StrokeLineCap;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.DoubleConsumer;

/**
 * 护眼二次元动态意境画卷渲染引擎（夏夜萤森 / 雨夜眠猫 / 星海列车 / 雪夜庭灯 / 竹林汤泉 / 云海天灯）。
 * 遵循 SWPipeline 高性能原则：静态底图与发光精灵离线单次烘焙并开启节点缓存，
 * 局部水面/蒸汽重绘严格控制在小型脏区域 Canvas 并以 30Hz 节流刷新。
 */
public class AnimeSceneCanvas extends StackPane implements LockSceneCanvas {

    private static final double UNLOCK_DURATION_SEC = 0.72;
    private static final int UNLOCK_WAVE_COUNT = 5;
    private static final int AMBIENT_RIPPLE_SLOTS = 3;

    private final double stageWidth;
    private final double stageHeight;
    private final SceneTheme theme;
    private final Random rnd;

    private double imgDrawX = 0.0;
    private double imgDrawY = 0.0;
    private double imgDrawW;
    private double imgDrawH;

    private final ImageView backdropView;
    private final List<MistPuff> mistPuffs = new ArrayList<>();
    private final List<PulseGlow> pulseGlows = new ArrayList<>();

    // 夏夜萤森
    private final List<Firefly> fireflies = new ArrayList<>();
    private final List<DriftingMote> floatingMotes = new ArrayList<>();

    // 雨夜眠猫
    private final List<RainStreak> rainStreaks = new ArrayList<>();
    private final List<WindowDroplet> windowDroplets = new ArrayList<>();
    private double rainWinMinX, rainWinMaxX, rainWinMinY, rainWinMaxY;

    // 星海列车 / 云海天灯
    private final List<TwinkleStar> stars = new ArrayList<>();
    private Line meteorLine;
    private Circle meteorHead;
    private Line meteorReflectLine;

    // 雪夜庭灯
    private final List<SnowFlake> snowFlakes = new ArrayList<>();

    // 局部脏区域动态画布（溪流反光 / 茶杯蒸汽 / 海面波光）
    private Canvas localCanvas;
    private final List<ShimmerBand> shimmerBands = new ArrayList<>();

    // 点击涟漪与解锁水波池
    private final List<AmbientSlot> ambientSlots = new ArrayList<>();
    private final List<UnlockWaveSlot> unlockWaveSlots = new ArrayList<>();
    private final ImageView unlockBloomView;

    private AnimationTimer timer;
    private long startNano = 0L;
    private long lastTickNano = 0L;
    private long lastLocalCanvasNano = 0L;
    private long lastMistNano = 0L;

    private boolean unlocking = false;
    private long unlockStartNano = 0L;
    private double unlockOriginX = 0.0;
    private double unlockOriginY = 0.0;
    private DoubleConsumer unlockProgressCallback;
    private Runnable unlockFinishedCallback;

    private static final class MistPuff {
        final ImageView view;
        final double width, startX, speed, phase, baseOpacity;

        MistPuff(ImageView view, double width, double startX, double speed, double phase, double baseOpacity) {
            this.view = view;
            this.width = width;
            this.startX = startX;
            this.speed = speed;
            this.phase = phase;
            this.baseOpacity = baseOpacity;
        }
    }

    private static final class PulseGlow {
        final ImageView view;
        final double minOp, maxOp, speed, phase;

        PulseGlow(ImageView view, double minOp, double maxOp, double speed, double phase) {
            this.view = view;
            this.minOp = minOp;
            this.maxOp = maxOp;
            this.speed = speed;
            this.phase = phase;
        }
    }

    private static final class Firefly {
        final ImageView view;
        final double cx, cy, ampX, ampY, freqX, freqY, phase, blinkSpeed, blinkPhase, baseScale;

        Firefly(ImageView view, double cx, double cy, double ampX, double ampY,
                double freqX, double freqY, double phase, double blinkSpeed, double blinkPhase, double baseScale) {
            this.view = view;
            this.cx = cx;
            this.cy = cy;
            this.ampX = ampX;
            this.ampY = ampY;
            this.freqX = freqX;
            this.freqY = freqY;
            this.phase = phase;
            this.blinkSpeed = blinkSpeed;
            this.blinkPhase = blinkPhase;
            this.baseScale = baseScale;
        }
    }

    private static final class DriftingMote {
        final Circle circle;
        final double baseX, startY, riseSpan, speed, swayAmp, phase, baseAlpha;

        DriftingMote(Circle circle, double baseX, double startY, double riseSpan,
                     double speed, double swayAmp, double phase, double baseAlpha) {
            this.circle = circle;
            this.baseX = baseX;
            this.startY = startY;
            this.riseSpan = riseSpan;
            this.speed = speed;
            this.swayAmp = swayAmp;
            this.phase = phase;
            this.baseAlpha = baseAlpha;
        }
    }

    private static final class RainStreak {
        final Line line;
        final double x0, y0, speed, length;

        RainStreak(Line line, double x0, double y0, double speed, double length) {
            this.line = line;
            this.x0 = x0;
            this.y0 = y0;
            this.speed = speed;
            this.length = length;
        }
    }

    private static final class WindowDroplet {
        final Circle bead;
        final Line trail;
        final double x0, y0, cycleSec, slideSpan, phase, swayFreq;

        WindowDroplet(Circle bead, Line trail, double x0, double y0, double cycleSec, double slideSpan, double phase, double swayFreq) {
            this.bead = bead;
            this.trail = trail;
            this.x0 = x0;
            this.y0 = y0;
            this.cycleSec = cycleSec;
            this.slideSpan = slideSpan;
            this.phase = phase;
            this.swayFreq = swayFreq;
        }
    }

    private static final class TwinkleStar {
        final Node node;
        final double minOp, maxOp, speed, phase;

        TwinkleStar(Node node, double minOp, double maxOp, double speed, double phase) {
            this.node = node;
            this.minOp = minOp;
            this.maxOp = maxOp;
            this.speed = speed;
            this.phase = phase;
        }
    }

    private static final class SnowFlake {
        final Circle circle;
        final double baseX, y0, spanY, speed, swayAmp, swayFreq, phase, baseAlpha;

        SnowFlake(Circle circle, double baseX, double y0, double spanY, double speed,
                  double swayAmp, double swayFreq, double phase, double baseAlpha) {
            this.circle = circle;
            this.baseX = baseX;
            this.y0 = y0;
            this.spanY = spanY;
            this.speed = speed;
            this.swayAmp = swayAmp;
            this.swayFreq = swayFreq;
            this.phase = phase;
            this.baseAlpha = baseAlpha;
        }
    }

    private static final class ShimmerBand {
        final double xRatio, yRatio, widthRatio, phase, speed, alpha;
        final Color color;

        ShimmerBand(double xRatio, double yRatio, double widthRatio, double phase, double speed, double alpha, Color color) {
            this.xRatio = xRatio;
            this.yRatio = yRatio;
            this.widthRatio = widthRatio;
            this.phase = phase;
            this.speed = speed;
            this.alpha = alpha;
            this.color = color;
        }
    }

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

    public AnimeSceneCanvas(double width, double height, SceneTheme theme, long seed) {
        this.stageWidth = Math.max(320, width);
        this.stageHeight = Math.max(240, height);
        this.imgDrawW = this.stageWidth;
        this.imgDrawH = this.stageHeight;
        this.theme = (theme != null && theme.isAnimeTheme()) ? theme : SceneTheme.ANIME_FIREFLY;
        this.rnd = new Random(seed ^ this.theme.ordinal() * 0x9E3779B97F4A7C15L);

        setPrefSize(stageWidth, stageHeight);
        setMinSize(stageWidth, stageHeight);
        setMaxSize(stageWidth, stageHeight);
        setClip(new Rectangle(stageWidth, stageHeight));

        WritableImage backdrop = bakeSceneBackdrop();
        this.backdropView = new ImageView(backdrop);
        this.backdropView.setFitWidth(stageWidth);
        this.backdropView.setFitHeight(stageHeight);
        this.backdropView.setPreserveRatio(false);
        getChildren().add(backdropView);

        switch (this.theme) {
            case ANIME_FIREFLY -> initFireflyForestScene();
            case ANIME_RAIN -> initRainWindowScene();
            case ANIME_STARSEA -> initStarSeaTrainScene();
            case ANIME_SNOW -> initSnowCourtyardScene();
            case ANIME_ONSEN -> initBambooOnsenScene();
            case ANIME_LANTERN -> initCloudLanternScene();
            default -> initFireflyForestScene();
        }

        this.unlockBloomView = createUnlockBloomView();
        getChildren().add(unlockBloomView);

        initAmbientRipplePool();
        initUnlockWavePool();

        renderPreviewFrame(0.0);
    }

    @Override
    public Node asNode() {
        return this;
    }

    private double imgX(double nx) {
        return imgDrawX + nx * imgDrawW;
    }

    private double imgY(double ny) {
        return imgDrawY + ny * imgDrawH;
    }

    private WritableImage bakeSceneBackdrop() {
        int w = (int) Math.round(stageWidth);
        int h = (int) Math.round(stageHeight);
        Canvas c = new Canvas(w, h);
        GraphicsContext gc = c.getGraphicsContext2D();

        Image loaded = loadSceneResource(theme);
        if (loaded != null) {
            double imgRatio = loaded.getWidth() / loaded.getHeight();
            double viewRatio = (double) w / h;
            if (imgRatio > viewRatio) {
                imgDrawH = h;
                imgDrawW = h * imgRatio;
                imgDrawX = (w - imgDrawW) * 0.5;
                imgDrawY = 0.0;
            } else {
                imgDrawW = w;
                imgDrawH = w / imgRatio;
                imgDrawX = 0.0;
                imgDrawY = (h - imgDrawH) * 0.5;
            }
            gc.setFill(Color.web("#080D14"));
            gc.fillRect(0, 0, w, h);
            gc.drawImage(loaded, imgDrawX, imgDrawY, imgDrawW, imgDrawH);
        } else {
            imgDrawX = 0.0;
            imgDrawY = 0.0;
            imgDrawW = w;
            imgDrawH = h;
            LinearGradient fallback = new LinearGradient(
                    0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                    new Stop(0.0, Color.web("#070D18")),
                    new Stop(1.0, Color.web("#132433"))
            );
            gc.setFill(fallback);
            gc.fillRect(0, 0, w, h);
        }

        // 柔和中心压暗与四周护眼暗角，保证中央寄语清晰同时不刺眼
        RadialGradient nightVeil = new RadialGradient(
                0, 0, 0.5, 0.48, 0.68, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(7, 11, 16, 0.16)),
                new Stop(0.60, Color.rgb(7, 11, 16, 0.18)),
                new Stop(1.0, Color.rgb(6, 9, 13, 0.44))
        );
        gc.setFill(nightVeil);
        gc.fillRect(0, 0, w, h);

        WritableImage out = new WritableImage(w, h);
        c.snapshot(null, out);
        return out;
    }

    private Image loadSceneResource(SceneTheme target) {
        return SceneMediaResolver.loadCachedPosterImage(target);
    }

    private WritableImage bakeRadialSprite(int size, Color core, Color mid, Color edge) {
        Canvas c = new Canvas(size, size);
        GraphicsContext gc = c.getGraphicsContext2D();
        RadialGradient rg = new RadialGradient(
                0, 0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, core),
                new Stop(0.38, mid),
                new Stop(1.0, edge)
        );
        gc.setFill(rg);
        gc.fillOval(0, 0, size, size);
        WritableImage out = new WritableImage(size, size);
        SnapshotParameters sp = new SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        c.snapshot(sp, out);
        return out;
    }

    private WritableImage bakeSparkleSprite(int size, Color color) {
        Canvas c = new Canvas(size, size);
        GraphicsContext gc = c.getGraphicsContext2D();
        double half = size * 0.5;
        RadialGradient rg = new RadialGradient(
                0, 0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.color(color.getRed(), color.getGreen(), color.getBlue(), 0.95)),
                new Stop(0.32, Color.color(color.getRed(), color.getGreen(), color.getBlue(), 0.35)),
                new Stop(1.0, Color.color(color.getRed(), color.getGreen(), color.getBlue(), 0.0))
        );
        gc.setFill(rg);
        gc.fillOval(0, 0, size, size);

        gc.setStroke(Color.color(1.0, 1.0, 1.0, 0.72));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.setLineWidth(Math.max(1.0, size * 0.05));
        gc.strokeLine(half, size * 0.12, half, size * 0.88);
        gc.strokeLine(size * 0.12, half, size * 0.88, half);

        WritableImage out = new WritableImage(size, size);
        SnapshotParameters sp = new SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        c.snapshot(sp, out);
        return out;
    }

    private ImageView addAnchoredGlow(double nx, double ny, int size, Color core, Color mid,
                                      double minOp, double maxOp, double speed, double phase) {
        WritableImage sprite = bakeRadialSprite(size, core, mid, Color.TRANSPARENT);
        ImageView iv = new ImageView(sprite);
        iv.setManaged(false);
        iv.setMouseTransparent(true);
        iv.setCache(true);
        iv.setCacheHint(CacheHint.SPEED);
        iv.relocate(imgX(nx) - size * 0.5, imgY(ny) - size * 0.5);
        pulseGlows.add(new PulseGlow(iv, minOp, maxOp, speed, phase));
        getChildren().add(iv);
        return iv;
    }

    // ==================== 1. 夏夜萤森 ====================

    private void initFireflyForestScene() {
        // 1) 林间漂浮山雾
        WritableImage mistSprite = bakeRadialSprite(240,
                Color.rgb(120, 178, 168, 0.16),
                Color.rgb(78, 132, 128, 0.07),
                Color.rgb(40, 82, 82, 0.0));
        for (int i = 0; i < 2; i++) {
            double mw = stageWidth * (0.28 + i * 0.08);
            double mh = stageHeight * 0.12;
            ImageView mv = new ImageView(mistSprite);
            mv.setManaged(false);
            mv.setMouseTransparent(true);
            mv.setFitWidth(mw);
            mv.setFitHeight(mh);
            mv.setPreserveRatio(false);
            mv.setCache(true);
            mv.setCacheHint(CacheHint.SPEED);
            double sx = i == 0 ? stageWidth * 0.10 : stageWidth * 0.58;
            mv.relocate(0, imgY(0.36 + i * 0.13));
            mv.setTranslateX(sx);
            mistPuffs.add(new MistPuff(mv, mw, sx, i == 0 ? 11.0 : -8.5, i * 1.9, 0.62));
            getChildren().add(mv);
        }

        // 2) 石灯暖光与月光轻晕（对齐实测坐标 0.877, 0.523 与 0.680, 0.097）
        addAnchoredGlow(0.877, 0.523, 210,
                Color.rgb(255, 206, 120, 0.36), Color.rgb(225, 148, 66, 0.12),
                0.35, 0.72, 1.35, 0.4);
        addAnchoredGlow(0.680, 0.097, 240,
                Color.rgb(222, 238, 224, 0.20), Color.rgb(138, 182, 168, 0.06),
                0.35, 0.60, 0.65, 1.2);

        // 3) 溪面石灯与月影动态碎波局部脏区域 Canvas
        double cw = Math.min(680.0, imgDrawW * 0.44);
        double ch = Math.min(220.0, imgDrawH * 0.24);
        localCanvas = new Canvas(cw, ch);
        localCanvas.setManaged(false);
        localCanvas.setMouseTransparent(true);
        localCanvas.relocate(imgX(0.50), imgY(0.75));
        getChildren().add(localCanvas);

        for (int i = 0; i < 16; i++) {
            boolean lanternSide = (i % 2 == 0);
            double xr = lanternSide ? (0.64 + rnd.nextDouble() * 0.26) : (0.12 + rnd.nextDouble() * 0.42);
            double yr = 0.14 + (i / 16.0) * 0.78;
            Color col = lanternSide ? Color.rgb(245, 198, 118) : Color.rgb(198, 228, 214);
            shimmerBands.add(new ShimmerBand(
                    xr, yr, 0.07 + rnd.nextDouble() * 0.12,
                    rnd.nextDouble() * Math.PI * 2,
                    0.9 + rnd.nextDouble() * 0.9,
                    lanternSide ? (0.28 + rnd.nextDouble() * 0.20) : (0.14 + rnd.nextDouble() * 0.12),
                    col
            ));
        }

        // 4) 10 颗极细微林间上浮微尘
        for (int i = 0; i < 10; i++) {
            Circle c = new Circle(1.1 + rnd.nextDouble() * 1.1, Color.rgb(210, 232, 212));
            c.setManaged(false);
            c.setMouseTransparent(true);
            floatingMotes.add(new DriftingMote(
                    c, imgX(0.08 + rnd.nextDouble() * 0.84), imgY(0.86),
                    imgDrawH * (0.35 + rnd.nextDouble() * 0.30),
                    7.0 + rnd.nextDouble() * 6.0, 10.0 + rnd.nextDouble() * 12.0,
                    rnd.nextDouble() * 100.0, 0.24 + rnd.nextDouble() * 0.16
            ));
            getChildren().add(c);
        }

        // 5) 26 只双层呼吸流萤
        WritableImage ffSprite = bakeRadialSprite(34,
                Color.rgb(248, 255, 204, 0.98),
                Color.rgb(184, 238, 126, 0.42),
                Color.rgb(120, 200, 96, 0.0));
        for (int i = 0; i < 26; i++) {
            ImageView iv = new ImageView(ffSprite);
            iv.setManaged(false);
            iv.setMouseTransparent(true);
            iv.setCache(true);
            iv.setCacheHint(CacheHint.SPEED);
            double cx = imgX(0.06 + rnd.nextDouble() * 0.88);
            double cy = imgY(0.18 + rnd.nextDouble() * 0.72);
            double scale = 0.45 + rnd.nextDouble() * 0.62;
            fireflies.add(new Firefly(
                    iv, cx, cy,
                    22.0 + rnd.nextDouble() * 44.0,
                    14.0 + rnd.nextDouble() * 28.0,
                    0.22 + rnd.nextDouble() * 0.32,
                    0.18 + rnd.nextDouble() * 0.28,
                    rnd.nextDouble() * Math.PI * 2,
                    0.9 + rnd.nextDouble() * 1.3,
                    rnd.nextDouble() * Math.PI * 2,
                    scale
            ));
            getChildren().add(iv);
        }
    }

    // ==================== 2. 雨夜眠猫 ====================

    private void initRainWindowScene() {
        // 1) 左侧复古台灯微弱暖晕（0.065, 0.471）
        addAnchoredGlow(0.065, 0.471, 280,
                Color.rgb(255, 198, 118, 0.26), Color.rgb(218, 146, 72, 0.08),
                0.35, 0.64, 0.85, 0.2);

        // 2) 使用单个纯矩形窗口裁剪（SWPipeline 原生整数裁剪极速无遮罩开销），精准覆盖中央大玻璃窗格
        rainWinMinX = imgX(0.256);
        rainWinMaxX = imgX(0.844);
        rainWinMinY = imgY(0.00);
        rainWinMaxY = imgY(0.713);
        double winW = Math.max(40.0, rainWinMaxX - rainWinMinX);
        double winH = Math.max(40.0, rainWinMaxY - rainWinMinY);

        Pane glassLayer = new Pane();
        glassLayer.setManaged(false);
        glassLayer.setMouseTransparent(true);
        glassLayer.setPrefSize(winW, winH);
        glassLayer.relocate(rainWinMinX, rainWinMinY);
        glassLayer.setClip(new Rectangle(winW, winH));
        getChildren().add(glassLayer);

        // 2a) 6 枚远处街道霓虹柔和散景光斑（相对玻璃层局部坐标）
        Color[] bokehColors = {
                Color.rgb(245, 186, 110),
                Color.rgb(142, 188, 224),
                Color.rgb(242, 168, 96)
        };
        for (int i = 0; i < 6; i++) {
            Color c = bokehColors[i % bokehColors.length];
            int sz = 42 + (i % 3) * 14;
            WritableImage bokehSprite = bakeRadialSprite(sz,
                    Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.42),
                    Color.color(c.getRed(), c.getGreen(), c.getBlue(), 0.16),
                    Color.TRANSPARENT);
            ImageView bv = new ImageView(bokehSprite);
            bv.setManaged(false);
            bv.setCache(true);
            bv.setCacheHint(CacheHint.SPEED);
            double bx = winW * (0.06 + rnd.nextDouble() * 0.86) - sz * 0.5;
            double by = winH * (0.68 + rnd.nextDouble() * 0.25) - sz * 0.5;
            bv.relocate(bx, by);
            pulseGlows.add(new PulseGlow(bv, 0.28, 0.72, 0.65 + rnd.nextDouble() * 0.6, rnd.nextDouble() * Math.PI * 2));
            glassLayer.getChildren().add(bv);
        }

        // 2b) 18 道窗外斜织夜雨丝
        for (int i = 0; i < 18; i++) {
            Line line = new Line();
            line.setStroke(Color.rgb(188, 212, 232, 0.18 + rnd.nextDouble() * 0.18));
            line.setStrokeWidth(0.9 + rnd.nextDouble() * 0.5);
            line.setStrokeLineCap(StrokeLineCap.ROUND);
            rainStreaks.add(new RainStreak(
                    line,
                    rnd.nextDouble() * winW,
                    rnd.nextDouble() * winH,
                    340.0 + rnd.nextDouble() * 200.0,
                    22.0 + rnd.nextDouble() * 26.0
            ));
            glassLayer.getChildren().add(line);
        }

        // 2c) 14 颗紧贴玻璃表面、带停顿重力滑落的水珠
        for (int i = 0; i < 14; i++) {
            double r = 1.6 + rnd.nextDouble() * 1.4;
            Circle bead = new Circle(r, Color.rgb(212, 228, 242, 0.54));
            bead.setStroke(Color.rgb(245, 250, 255, 0.35));
            bead.setStrokeWidth(0.6);

            Line trail = new Line();
            trail.setStroke(Color.rgb(190, 214, 232, 0.18));
            trail.setStrokeWidth(r * 0.65);
            trail.setStrokeLineCap(StrokeLineCap.ROUND);

            windowDroplets.add(new WindowDroplet(
                    bead, trail,
                    winW * (0.04 + rnd.nextDouble() * 0.92),
                    winH * (0.06 + rnd.nextDouble() * 0.50),
                    6.5 + rnd.nextDouble() * 5.0,
                    winH * (0.30 + rnd.nextDouble() * 0.28),
                    rnd.nextDouble() * 10.0,
                    2.5 + rnd.nextDouble() * 2.5
            ));
            glassLayer.getChildren().addAll(trail, bead);
        }

        // 3) 茶杯杯口局部热气画布（对齐实测杯口中心 nx=0.214, ny=0.739）
        double sw = Math.min(180.0, imgDrawW * 0.11);
        double sh = Math.min(200.0, imgDrawH * 0.22);
        localCanvas = new Canvas(sw, sh);
        localCanvas.setManaged(false);
        localCanvas.setMouseTransparent(true);
        localCanvas.relocate(imgX(0.214) - sw * 0.5, imgY(0.739) - sh + 4.0);
        getChildren().add(localCanvas);
    }

    // ==================== 3. 星海列车 ====================

    private void initStarSeaTrainScene() {
        // 1) 上左弯月与右栈桥海岸灯微晕（对齐 0.166, 0.166 与 0.906, 0.334）
        addAnchoredGlow(0.166, 0.166, 260,
                Color.rgb(236, 228, 204, 0.22), Color.rgb(138, 174, 222, 0.08),
                0.42, 0.72, 0.55, 0.0);
        addAnchoredGlow(0.906, 0.334, 200,
                Color.rgb(255, 202, 122, 0.34), Color.rgb(220, 142, 68, 0.10),
                0.38, 0.70, 1.25, 0.8);

        // 2) 海天轻霭两片
        WritableImage seaMist = bakeRadialSprite(260,
                Color.rgb(122, 162, 206, 0.14),
                Color.rgb(74, 114, 164, 0.06),
                Color.rgb(40, 70, 110, 0.0));
        for (int i = 0; i < 2; i++) {
            double mw = stageWidth * 0.32;
            double mh = stageHeight * 0.09;
            ImageView mv = new ImageView(seaMist);
            mv.setManaged(false);
            mv.setMouseTransparent(true);
            mv.setFitWidth(mw);
            mv.setFitHeight(mh);
            mv.setPreserveRatio(false);
            mv.setCache(true);
            mv.setCacheHint(CacheHint.SPEED);
            double sx = i == 0 ? stageWidth * 0.08 : stageWidth * 0.52;
            mv.relocate(0, imgY(0.56 + i * 0.06));
            mv.setTranslateX(sx);
            mistPuffs.add(new MistPuff(mv, mw, sx, i == 0 ? 9.5 : -7.5, i * 2.1, 0.55));
            getChildren().add(mv);
        }

        // 3) 28 颗独立闪烁繁星（22 柔和圆星 + 6 十字星芒）
        WritableImage sparkleSprite = bakeSparkleSprite(22, Color.rgb(224, 238, 255));
        Color[] starPalette = {
                Color.rgb(234, 242, 255),
                Color.rgb(250, 236, 206),
                Color.rgb(186, 218, 255)
        };
        for (int i = 0; i < 28; i++) {
            double nx = 0.04 + rnd.nextDouble() * 0.80;
            double ny = 0.03 + rnd.nextDouble() * 0.50;
            // 充分避开月亮本体圆盘与光晕周围
            if (Math.hypot(nx - 0.166, ny - 0.166) < 0.095) {
                nx = 0.30 + rnd.nextDouble() * 0.48;
            }
            Node starNode;
            if (i < 6) {
                ImageView sv = new ImageView(sparkleSprite);
                sv.setManaged(false);
                sv.setMouseTransparent(true);
                sv.setCache(true);
                sv.setCacheHint(CacheHint.SPEED);
                sv.relocate(imgX(nx) - 11, imgY(ny) - 11);
                starNode = sv;
            } else {
                Circle c = new Circle(0.9 + rnd.nextDouble() * 1.1, starPalette[i % starPalette.length]);
                c.setManaged(false);
                c.setMouseTransparent(true);
                c.relocate(imgX(nx), imgY(ny));
                starNode = c;
            }
            stars.add(new TwinkleStar(
                    starNode,
                    0.18 + rnd.nextDouble() * 0.18,
                    0.75 + rnd.nextDouble() * 0.25,
                    1.1 + rnd.nextDouble() * 1.9,
                    rnd.nextDouble() * Math.PI * 2
            ));
            getChildren().add(starNode);
        }

        // 4) 天际流星与海面微弱流光倒影
        meteorLine = new Line();
        meteorLine.setManaged(false);
        meteorLine.setMouseTransparent(true);
        meteorLine.setStroke(Color.rgb(228, 242, 255));
        meteorLine.setStrokeWidth(1.4);
        meteorLine.setStrokeLineCap(StrokeLineCap.ROUND);
        meteorLine.setVisible(false);

        meteorHead = new Circle(2.2, Color.rgb(250, 252, 255));
        meteorHead.setManaged(false);
        meteorHead.setMouseTransparent(true);
        meteorHead.setVisible(false);

        meteorReflectLine = new Line();
        meteorReflectLine.setManaged(false);
        meteorReflectLine.setMouseTransparent(true);
        meteorReflectLine.setStroke(Color.rgb(174, 212, 248, 0.34));
        meteorReflectLine.setStrokeWidth(1.2);
        meteorReflectLine.setStrokeLineCap(StrokeLineCap.ROUND);
        meteorReflectLine.setVisible(false);
        getChildren().addAll(meteorReflectLine, meteorLine, meteorHead);

        // 5) 12 颗浅海微光上浮粒子
        for (int i = 0; i < 12; i++) {
            Circle c = new Circle(1.0 + rnd.nextDouble() * 1.2, Color.rgb(186, 222, 255));
            c.setManaged(false);
            c.setMouseTransparent(true);
            floatingMotes.add(new DriftingMote(
                    c, imgX(0.06 + rnd.nextDouble() * 0.72), imgY(0.95),
                    imgDrawH * (0.20 + rnd.nextDouble() * 0.14),
                    6.0 + rnd.nextDouble() * 5.0, 9.0 + rnd.nextDouble() * 10.0,
                    rnd.nextDouble() * 100.0, 0.22 + rnd.nextDouble() * 0.18
            ));
            getChildren().add(c);
        }

        // 6) 局部镜海波光画布（列车暖窗倒影 + 月色海波，覆盖 nx 0.34..0.86, ny 0.665..0.93）
        double cw = Math.min(760.0, imgDrawW * 0.54);
        double ch = Math.min(230.0, imgDrawH * 0.26);
        localCanvas = new Canvas(cw, ch);
        localCanvas.setManaged(false);
        localCanvas.setMouseTransparent(true);
        localCanvas.relocate(imgX(0.32), imgY(0.665));
        getChildren().add(localCanvas);

        for (int i = 0; i < 20; i++) {
            boolean warmWindow = (i < 13);
            double xr = warmWindow ? (0.18 + rnd.nextDouble() * 0.66) : (0.04 + rnd.nextDouble() * 0.90);
            double yr = warmWindow ? (0.06 + rnd.nextDouble() * 0.56) : (0.10 + rnd.nextDouble() * 0.84);
            Color col = warmWindow ? Color.rgb(246, 194, 114) : Color.rgb(176, 214, 248);
            shimmerBands.add(new ShimmerBand(
                    xr, yr, warmWindow ? (0.05 + rnd.nextDouble() * 0.08) : (0.07 + rnd.nextDouble() * 0.12),
                    rnd.nextDouble() * Math.PI * 2,
                    0.95 + rnd.nextDouble() * 0.95,
                    warmWindow ? (0.24 + rnd.nextDouble() * 0.18) : (0.14 + rnd.nextDouble() * 0.10),
                    col
            ));
        }
    }

    // ==================== 4. 雪夜庭灯 ====================

    private void initSnowCourtyardScene() {
        // 1) 右上木檐纸灯笼、庭院石灯与左侧障子门暖光微晕
        addAnchoredGlow(0.856, 0.215, 240,
                Color.rgb(255, 206, 126, 0.34), Color.rgb(225, 146, 66, 0.11),
                0.36, 0.72, 1.25, 0.3);
        addAnchoredGlow(0.761, 0.575, 160,
                Color.rgb(255, 202, 124, 0.28), Color.rgb(218, 142, 68, 0.09),
                0.35, 0.68, 1.05, 1.4);
        addAnchoredGlow(0.128, 0.515, 180,
                Color.rgb(248, 186, 112, 0.22), Color.rgb(206, 132, 62, 0.07),
                0.34, 0.56, 0.75, 2.1);

        // 2) 34 枚庭院轻盈落雪
        double spanY = imgDrawH * 0.86;
        for (int i = 0; i < 34; i++) {
            double r = 1.0 + rnd.nextDouble() * 1.3;
            Circle c = new Circle(r, Color.rgb(236, 244, 255));
            c.setManaged(false);
            c.setMouseTransparent(true);
            snowFlakes.add(new SnowFlake(
                    c,
                    imgX(0.115 + rnd.nextDouble() * 0.790),
                    rnd.nextDouble() * spanY,
                    spanY,
                    18.0 + rnd.nextDouble() * 18.0,
                    6.0 + rnd.nextDouble() * 11.0,
                    0.55 + rnd.nextDouble() * 0.65,
                    rnd.nextDouble() * Math.PI * 2,
                    0.34 + rnd.nextDouble() * 0.40
            ));
            getChildren().add(c);
        }

        // 3) 缘侧茶壶/茶盏袅袅热气
        double sw = Math.min(150.0, imgDrawW * 0.10);
        double sh = Math.min(180.0, imgDrawH * 0.20);
        localCanvas = new Canvas(sw, sh);
        localCanvas.setManaged(false);
        localCanvas.setMouseTransparent(true);
        localCanvas.relocate(imgX(0.212) - sw * 0.5, imgY(0.775) - sh + 4.0);
        getChildren().add(localCanvas);
    }

    // ==================== 5. 竹林汤泉 ====================

    private void initBambooOnsenScene() {
        // 1) 右上满月清辉与左岸石灯暖晕
        addAnchoredGlow(0.713, 0.088, 220,
                Color.rgb(228, 238, 248, 0.22), Color.rgb(142, 180, 212, 0.07),
                0.38, 0.66, 0.58, 0.2);
        addAnchoredGlow(0.114, 0.536, 240,
                Color.rgb(255, 206, 120, 0.36), Color.rgb(222, 148, 66, 0.12),
                0.38, 0.74, 1.30, 0.9);

        // 2) 3 道汤池漂浮温润薄雾
        WritableImage mistSprite = bakeRadialSprite(240,
                Color.rgb(212, 228, 236, 0.16),
                Color.rgb(138, 174, 192, 0.07),
                Color.rgb(70, 108, 128, 0.0));
        double[] mistNys = {0.48, 0.58, 0.68};
        for (int i = 0; i < 3; i++) {
            double mw = stageWidth * (0.28 + i * 0.06);
            double mh = stageHeight * 0.11;
            ImageView mv = new ImageView(mistSprite);
            mv.setManaged(false);
            mv.setMouseTransparent(true);
            mv.setFitWidth(mw);
            mv.setFitHeight(mh);
            mv.setPreserveRatio(false);
            mv.setCache(true);
            mv.setCacheHint(CacheHint.SPEED);
            double sx = stageWidth * (0.10 + i * 0.26);
            mv.relocate(0, imgY(mistNys[i]));
            mv.setTranslateX(sx);
            mistPuffs.add(new MistPuff(mv, mw, sx, (i % 2 == 0) ? 10.0 : -8.0, i * 1.7, 0.58));
            getChildren().add(mv);
        }

        // 3) 14 颗缓缓上升的温泉暖雾微粒
        for (int i = 0; i < 14; i++) {
            Circle c = new Circle(1.2 + rnd.nextDouble() * 1.4, Color.rgb(226, 238, 242));
            c.setManaged(false);
            c.setMouseTransparent(true);
            floatingMotes.add(new DriftingMote(
                    c, imgX(0.14 + rnd.nextDouble() * 0.72), imgY(0.86),
                    imgDrawH * (0.26 + rnd.nextDouble() * 0.22),
                    8.0 + rnd.nextDouble() * 7.0, 9.0 + rnd.nextDouble() * 12.0,
                    rnd.nextDouble() * 100.0, 0.22 + rnd.nextDouble() * 0.16
            ));
            getChildren().add(c);
        }

        // 4) 池面灯影与月波碎光局部画布
        double cw = Math.min(860.0, imgDrawW * 0.76);
        double ch = Math.min(240.0, imgDrawH * 0.28);
        localCanvas = new Canvas(cw, ch);
        localCanvas.setManaged(false);
        localCanvas.setMouseTransparent(true);
        localCanvas.relocate(imgX(0.09), imgY(0.64));
        getChildren().add(localCanvas);

        for (int i = 0; i < 18; i++) {
            boolean warmLamp = (i % 3 == 0);
            double xr = warmLamp ? (0.03 + rnd.nextDouble() * 0.21) : (0.25 + rnd.nextDouble() * 0.67);
            double yr = 0.08 + (i / 18.0) * 0.84;
            Color col = warmLamp ? Color.rgb(246, 198, 118) : Color.rgb(186, 218, 224);
            shimmerBands.add(new ShimmerBand(
                    xr, yr, 0.06 + rnd.nextDouble() * 0.11,
                    rnd.nextDouble() * Math.PI * 2,
                    0.85 + rnd.nextDouble() * 0.90,
                    warmLamp ? (0.26 + rnd.nextDouble() * 0.18) : (0.14 + rnd.nextDouble() * 0.11),
                    col
            ));
        }
    }

    // ==================== 6. 云海天灯 ====================

    private void initCloudLanternScene() {
        // 1) 左上新月、左栏风灯及远方主天灯柔光晕
        addAnchoredGlow(0.148, 0.122, 230,
                Color.rgb(228, 236, 248, 0.20), Color.rgb(138, 174, 220, 0.07),
                0.38, 0.66, 0.55, 0.1);
        addAnchoredGlow(0.151, 0.544, 220,
                Color.rgb(255, 206, 124, 0.36), Color.rgb(224, 146, 66, 0.12),
                0.38, 0.76, 1.35, 0.6);
        addAnchoredGlow(0.860, 0.453, 170,
                Color.rgb(255, 210, 132, 0.34), Color.rgb(228, 150, 68, 0.10),
                0.35, 0.74, 1.15, 1.5);
        addAnchoredGlow(0.720, 0.573, 140,
                Color.rgb(255, 206, 128, 0.30), Color.rgb(220, 142, 66, 0.09),
                0.32, 0.68, 1.05, 2.3);

        // 2) 3 层平流云海轻霭
        WritableImage cloudMist = bakeRadialSprite(260,
                Color.rgb(136, 164, 202, 0.16),
                Color.rgb(84, 114, 158, 0.07),
                Color.rgb(40, 64, 102, 0.0));
        double[] cloudNys = {0.64, 0.74, 0.84};
        for (int i = 0; i < 3; i++) {
            double mw = stageWidth * (0.34 + i * 0.05);
            double mh = stageHeight * 0.11;
            ImageView mv = new ImageView(cloudMist);
            mv.setManaged(false);
            mv.setMouseTransparent(true);
            mv.setFitWidth(mw);
            mv.setFitHeight(mh);
            mv.setPreserveRatio(false);
            mv.setCache(true);
            mv.setCacheHint(CacheHint.SPEED);
            double sx = stageWidth * (0.06 + i * 0.25);
            mv.relocate(0, imgY(cloudNys[i]));
            mv.setTranslateX(sx);
            mistPuffs.add(new MistPuff(mv, mw, sx, (i % 2 == 0) ? 9.0 : -7.5, i * 2.0, 0.56));
            getChildren().add(mv);
        }

        // 3) 24 颗深空闪烁星辰
        WritableImage sparkleSprite = bakeSparkleSprite(20, Color.rgb(228, 240, 255));
        Color[] starPalette = {
                Color.rgb(236, 244, 255),
                Color.rgb(250, 236, 208),
                Color.rgb(190, 220, 255)
        };
        for (int i = 0; i < 24; i++) {
            double nx = 0.04 + rnd.nextDouble() * 0.91;
            double ny = 0.03 + rnd.nextDouble() * 0.33;
            if (Math.hypot(nx - 0.148, ny - 0.122) < 0.09) {
                nx = 0.32 + rnd.nextDouble() * 0.58;
            }
            Node starNode;
            if (i < 5) {
                ImageView sv = new ImageView(sparkleSprite);
                sv.setManaged(false);
                sv.setMouseTransparent(true);
                sv.setCache(true);
                sv.setCacheHint(CacheHint.SPEED);
                sv.relocate(imgX(nx) - 10, imgY(ny) - 10);
                starNode = sv;
            } else {
                Circle c = new Circle(0.9 + rnd.nextDouble() * 1.1, starPalette[i % starPalette.length]);
                c.setManaged(false);
                c.setMouseTransparent(true);
                c.relocate(imgX(nx), imgY(ny));
                starNode = c;
            }
            stars.add(new TwinkleStar(
                    starNode,
                    0.18 + rnd.nextDouble() * 0.18,
                    0.76 + rnd.nextDouble() * 0.24,
                    1.0 + rnd.nextDouble() * 1.8,
                    rnd.nextDouble() * Math.PI * 2
            ));
            getChildren().add(starNode);
        }

        // 4) 12 点柔和暖金天灯星火微光
        WritableImage emberSprite = bakeRadialSprite(34,
                Color.rgb(255, 224, 156, 0.95),
                Color.rgb(242, 162, 78, 0.38),
                Color.rgb(200, 110, 42, 0.0));
        for (int i = 0; i < 12; i++) {
            ImageView iv = new ImageView(emberSprite);
            iv.setManaged(false);
            iv.setMouseTransparent(true);
            iv.setCache(true);
            iv.setCacheHint(CacheHint.SPEED);
            fireflies.add(new Firefly(
                    iv,
                    imgX(0.28 + rnd.nextDouble() * 0.62),
                    imgY(0.40 + rnd.nextDouble() * 0.24),
                    12.0 + rnd.nextDouble() * 20.0,
                    8.0 + rnd.nextDouble() * 14.0,
                    0.18 + rnd.nextDouble() * 0.22,
                    0.14 + rnd.nextDouble() * 0.20,
                    rnd.nextDouble() * Math.PI * 2,
                    0.85 + rnd.nextDouble() * 1.15,
                    rnd.nextDouble() * Math.PI * 2,
                    0.28 + rnd.nextDouble() * 0.24
            ));
            getChildren().add(iv);
        }
    }

    // ==================== 涟漪与水波解锁 ====================

    private Color accentRingColor() {
        return switch (theme) {
            case ANIME_FIREFLY -> Color.rgb(122, 190, 162, 0.52);
            case ANIME_RAIN -> Color.rgb(142, 174, 202, 0.50);
            case ANIME_STARSEA -> Color.rgb(126, 182, 232, 0.54);
            case ANIME_SNOW -> Color.rgb(176, 206, 232, 0.52);
            case ANIME_ONSEN -> Color.rgb(138, 192, 178, 0.52);
            case ANIME_LANTERN -> Color.rgb(228, 182, 118, 0.52);
            default -> Color.rgb(122, 186, 178, 0.50);
        };
    }

    private Color accentCoreColor() {
        return switch (theme) {
            case ANIME_FIREFLY -> Color.rgb(244, 242, 198, 0.65);
            case ANIME_RAIN -> Color.rgb(232, 236, 242, 0.60);
            case ANIME_STARSEA -> Color.rgb(230, 242, 255, 0.68);
            case ANIME_SNOW -> Color.rgb(242, 246, 255, 0.66);
            case ANIME_ONSEN -> Color.rgb(244, 236, 210, 0.64);
            case ANIME_LANTERN -> Color.rgb(255, 234, 188, 0.66);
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
            crest.setStroke(Color.color(coreCol.getRed(), coreCol.getGreen(), coreCol.getBlue(), 0.44));
            crest.setStrokeWidth(Math.max(2.2, 3.6 - i * 0.28));
            crest.setVisible(false);

            unlockWaveSlots.add(new UnlockWaveSlot(wake, crest));
            getChildren().addAll(wake, crest);
        }
    }

    // ==================== 动画循环与预览 ====================

    @Override
    public void startAnimation() {
        if (timer != null) return;
        startNano = 0L;
        lastTickNano = 0L;
        lastLocalCanvasNano = 0L;
        lastMistNano = 0L;

        timer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (startNano == 0L) {
                    startNano = now;
                    lastTickNano = now;
                    lastLocalCanvasNano = now;
                    lastMistNano = now;
                }
                if ((now - lastTickNano) < 16_000_000L) {
                    return;
                }
                lastTickNano = now;
                double t = (now - startNano) / 1_000_000_000.0;

                if ((now - lastMistNano) >= 32_000_000L) {
                    lastMistNano = now;
                    updateMistAndGlows(t);
                }

                updateSceneMotion(t);

                if ((now - lastLocalCanvasNano) >= 33_000_000L) {
                    lastLocalCanvasNano = now;
                    drawLocalCanvas(t);
                }

                updateAmbientRipples(now);

                if (unlocking) {
                    double progress = Math.min(1.0,
                            ((now - unlockStartNano) / 1_000_000_000.0) / UNLOCK_DURATION_SEC);
                    if (unlockProgressCallback != null) {
                        unlockProgressCallback.accept(progress);
                    }
                    updateUnlockWaveNodes(unlockOriginX, unlockOriginY, progress);
                    if (progress >= 1.0) {
                        unlocking = false;
                        hideUnlockWaves();
                        stopAnimation();
                        if (unlockFinishedCallback != null) {
                            unlockFinishedCallback.run();
                        }
                    }
                }
            }
        };
        timer.start();
    }

    @Override
    public void stopAnimation() {
        if (timer != null) {
            timer.stop();
            timer = null;
        }
    }

    public void renderPreviewFrame(double sampleTimeSec) {
        updateMistAndGlows(sampleTimeSec);
        updateSceneMotion(sampleTimeSec);
        drawLocalCanvas(sampleTimeSec);
    }

    private void updateMistAndGlows(double t) {
        for (MistPuff mp : mistPuffs) {
            double span = stageWidth + mp.width + 80;
            double x = mp.startX + t * mp.speed;
            double modX = ((x % span) + span) % span - mp.width;
            mp.view.setTranslateX(modX);
            mp.view.setTranslateY(Math.sin(t * 0.25 + mp.phase) * 7.0);
            mp.view.setOpacity(mp.baseOpacity * (0.85 + 0.15 * Math.sin(t * 0.35 + mp.phase)));
        }

        for (PulseGlow pg : pulseGlows) {
            double pulse = 0.5 + 0.5 * Math.sin(t * pg.speed + pg.phase);
            pg.view.setOpacity(pg.minOp + (pg.maxOp - pg.minOp) * pulse);
        }
    }

    private void updateSceneMotion(double t) {
        switch (theme) {
            case ANIME_FIREFLY -> updateFireflyMotion(t);
            case ANIME_RAIN -> updateRainMotion(t);
            case ANIME_STARSEA -> updateStarSeaMotion(t);
            case ANIME_SNOW -> updateSnowMotion(t);
            case ANIME_ONSEN -> updateDriftingMotes(t);
            case ANIME_LANTERN -> updateCloudLanternMotion(t);
            default -> updateFireflyMotion(t);
        }
    }

    private void updateSnowMotion(double t) {
        for (SnowFlake sf : snowFlakes) {
            double fall = (sf.y0 + t * sf.speed) % sf.spanY;
            double prog = fall / sf.spanY;
            double y = imgY(0.01) + fall;
            double x = sf.baseX + Math.sin(t * sf.swayFreq + sf.phase) * sf.swayAmp;
            double edgeFade = Math.min(1.0, Math.min(prog / 0.12, (1.0 - prog) / 0.16));
            sf.circle.setCenterX(x);
            sf.circle.setCenterY(y);
            sf.circle.setOpacity(sf.baseAlpha * Math.max(0.0, edgeFade));
        }
    }

    private void updateCloudLanternMotion(double t) {
        for (TwinkleStar st : stars) {
            double p = 0.5 + 0.5 * Math.sin(t * st.speed + st.phase);
            st.node.setOpacity(st.minOp + (st.maxOp - st.minOp) * p);
        }
        updateFireflyMotion(t);
    }

    private void updateFireflyMotion(double t) {
        for (Firefly ff : fireflies) {
            double x = ff.cx + Math.sin(t * ff.freqX + ff.phase) * ff.ampX
                    + Math.cos(t * ff.freqY * 0.7 + ff.phase) * (ff.ampX * 0.32);
            double y = ff.cy + Math.cos(t * ff.freqY + ff.phase * 1.3) * ff.ampY;
            double pulse = 0.5 + 0.5 * Math.sin(t * ff.blinkSpeed + ff.blinkPhase);
            double op = 0.14 + 0.84 * Math.pow(pulse, 1.5);
            double scale = ff.baseScale * (0.82 + 0.28 * pulse);

            ff.view.setLayoutX(x - 17.0);
            ff.view.setLayoutY(y - 17.0);
            ff.view.setScaleX(scale);
            ff.view.setScaleY(scale);
            ff.view.setOpacity(op);
        }
        updateDriftingMotes(t);
    }

    private void updateRainMotion(double t) {
        double winW = Math.max(40.0, rainWinMaxX - rainWinMinX);
        double winH = Math.max(40.0, rainWinMaxY - rainWinMinY);
        double spanH = winH + 50.0;
        for (RainStreak rs : rainStreaks) {
            double fall = (rs.y0 + t * rs.speed) % spanH;
            double y1 = -25.0 + fall;
            double drift = ((rs.x0 - t * rs.speed * 0.13) % winW + winW) % winW;
            rs.line.setStartX(drift);
            rs.line.setStartY(y1);
            rs.line.setEndX(drift - rs.length * 0.13);
            rs.line.setEndY(y1 + rs.length);
        }

        for (WindowDroplet wd : windowDroplets) {
            double u = ((t + wd.phase) % wd.cycleSec) / wd.cycleSec;
            // 前 35% 停顿凝聚，后 65% 缓加速下滑后淡出
            double slideProg = u < 0.35 ? 0.0 : Math.pow((u - 0.35) / 0.65, 1.45);
            double dy = slideProg * wd.slideSpan;
            double dx = Math.sin(slideProg * Math.PI * wd.swayFreq + wd.phase) * 3.5;
            double alpha = u > 0.85 ? (1.0 - (u - 0.85) / 0.15) : (u < 0.10 ? u / 0.10 : 1.0);

            double bx = wd.x0 + dx;
            double by = wd.y0 + dy;
            wd.bead.setCenterX(bx);
            wd.bead.setCenterY(by);
            wd.bead.setOpacity(alpha * 0.72);

            double trailLen = Math.min(dy, 22.0);
            wd.trail.setStartX(bx - dx * 0.35);
            wd.trail.setStartY(by - trailLen);
            wd.trail.setEndX(bx);
            wd.trail.setEndY(by);
            wd.trail.setOpacity(alpha * 0.45 * (slideProg > 0.01 ? 1.0 : 0.0));
        }
    }

    private void updateStarSeaMotion(double t) {
        for (TwinkleStar st : stars) {
            double p = 0.5 + 0.5 * Math.sin(t * st.speed + st.phase);
            st.node.setOpacity(st.minOp + (st.maxOp - st.minOp) * p);
        }

        // 流星周期 7.5s，每次出现于 [2.0s, 3.15s] 区间内
        double period = 7.5;
        double local = t % period;
        int cycleIdx = (int) Math.floor(t / period);
        if (local >= 2.0 && local <= 3.15) {
            double u = (local - 2.0) / 1.15;
            double ease = 1.0 - Math.pow(1.0 - u, 1.6);
            double startNx = 0.34 + ((cycleIdx * 17) % 19) * 0.012;
            double startNy = 0.08 + ((cycleIdx * 11) % 13) * 0.008;
            double endNx = startNx + 0.24;
            double endNy = startNy + 0.18;

            double headX = imgX(startNx + (endNx - startNx) * ease);
            double headY = imgY(startNy + (endNy - startNy) * ease);
            double tailU = Math.max(0.0, ease - 0.26);
            double tailX = imgX(startNx + (endNx - startNx) * tailU);
            double tailY = imgY(startNy + (endNy - startNy) * tailU);
            double fade = Math.sin(u * Math.PI);

            meteorLine.setStartX(tailX);
            meteorLine.setStartY(tailY);
            meteorLine.setEndX(headX);
            meteorLine.setEndY(headY);
            meteorLine.setOpacity(0.82 * fade);
            meteorLine.setVisible(true);

            meteorHead.setCenterX(headX);
            meteorHead.setCenterY(headY);
            meteorHead.setOpacity(0.95 * fade);
            meteorHead.setVisible(true);

            // 镜海弱化对称流星尾影（沿 horizonY = 0.668 翻转）
            double horizon = imgY(0.668);
            meteorReflectLine.setStartX(tailX);
            meteorReflectLine.setStartY(horizon + (horizon - tailY) * 0.42);
            meteorReflectLine.setEndX(headX);
            meteorReflectLine.setEndY(horizon + (horizon - headY) * 0.42);
            meteorReflectLine.setOpacity(0.32 * fade);
            meteorReflectLine.setVisible(true);
        } else {
            meteorLine.setVisible(false);
            meteorHead.setVisible(false);
            meteorReflectLine.setVisible(false);
        }

        updateDriftingMotes(t);
    }

    private void updateDriftingMotes(double t) {
        for (DriftingMote m : floatingMotes) {
            double prog = ((t * m.speed + m.phase) % m.riseSpan) / m.riseSpan;
            double x = m.baseX + Math.sin(t * 0.7 + m.phase) * m.swayAmp;
            double y = m.startY - prog * m.riseSpan;
            double fade = Math.sin(prog * Math.PI);
            m.circle.setCenterX(x);
            m.circle.setCenterY(y);
            m.circle.setOpacity(m.baseAlpha * fade);
        }
    }

    private void drawLocalCanvas(double t) {
        if (localCanvas == null) return;
        GraphicsContext gc = localCanvas.getGraphicsContext2D();
        double cw = localCanvas.getWidth();
        double ch = localCanvas.getHeight();
        gc.clearRect(0, 0, cw, ch);

        if (theme == SceneTheme.ANIME_RAIN || theme == SceneTheme.ANIME_SNOW) {
            drawTeaSteam(gc, cw, ch, t);
        } else {
            drawWaterShimmers(gc, cw, ch, t);
        }
    }

    private void drawWaterShimmers(GraphicsContext gc, double cw, double ch, double t) {
        gc.setLineCap(StrokeLineCap.ROUND);
        for (ShimmerBand sb : shimmerBands) {
            double wave = 0.55 + 0.45 * Math.sin(t * sb.speed + sb.phase);
            double xCenter = sb.xRatio * cw + Math.sin(t * 0.65 + sb.phase) * 7.0;
            double y = sb.yRatio * ch;
            double len = sb.widthRatio * cw * (0.72 + 0.38 * wave);

            gc.setStroke(Color.color(sb.color.getRed(), sb.color.getGreen(), sb.color.getBlue(), sb.alpha * wave));
            gc.setLineWidth(1.6);
            gc.strokeLine(xCenter - len * 0.5, y, xCenter + len * 0.5, y);
        }
    }

    private void drawTeaSteam(GraphicsContext gc, double cw, double ch, double t) {
        gc.setLineCap(StrokeLineCap.ROUND);
        double baseX = cw * 0.5;
        double baseY = ch - 8.0;

        for (int wisp = 0; wisp < 3; wisp++) {
            double wispPhase = wisp * 2.1;
            double offsetX = (wisp - 1) * 11.0;
            double speed = 1.25 + wisp * 0.22;
            int steps = 16;
            double maxRise = ch * (0.64 + (wisp % 2) * 0.14);

            for (int i = 0; i < steps; i++) {
                double u0 = i / (double) steps;
                double u1 = (i + 1) / (double) steps;
                double x0 = baseX + offsetX + Math.sin(u0 * 5.2 - t * speed + wispPhase) * (6.0 + u0 * 14.0);
                double y0 = baseY - u0 * maxRise;
                double x1 = baseX + offsetX + Math.sin(u1 * 5.2 - t * speed + wispPhase) * (6.0 + u1 * 14.0);
                double y1 = baseY - u1 * maxRise;

                double fade = Math.sin(u0 * Math.PI) * (1.0 - u0 * 0.35);
                gc.setStroke(Color.rgb(232, 230, 224, 0.22 * fade));
                gc.setLineWidth(3.6 - u0 * 1.4);
                gc.strokeLine(x0, y0, x1, y1);
            }
        }
    }

    // ==================== 交互与解锁水波 ====================

    @Override
    public void triggerAmbientRipple(double x, double y) {
        if (unlocking) return;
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
    }

    private void updateAmbientRipples(long now) {
        for (AmbientSlot slot : ambientSlots) {
            if (!slot.active) continue;
            double elapsed = (now - slot.startNs) / 1_000_000_000.0;
            if (elapsed >= 1.15) {
                slot.active = false;
                slot.outer.setVisible(false);
                slot.inner.setVisible(false);
                continue;
            }
            double u = elapsed / 1.15;
            double ease = 1.0 - Math.pow(1.0 - u, 2.4);
            double r = 10.0 + ease * 135.0;
            double fade = 1.0 - ease;

            slot.outer.setRadius(r);
            slot.outer.setOpacity(0.55 * fade);
            slot.inner.setRadius(r * 0.86);
            slot.inner.setOpacity(0.45 * fade);
        }
    }

    @Override
    public void playUnlockRipple(double originX, double originY, DoubleConsumer onProgress, Runnable onFinished) {
        this.unlockOriginX = originX;
        this.unlockOriginY = originY;
        this.unlockProgressCallback = onProgress;
        this.unlockFinishedCallback = onFinished;
        this.unlockStartNano = System.nanoTime();
        this.unlocking = true;

        unlockBloomView.relocate(originX - 130.0, originY - 130.0);
        unlockBloomView.setVisible(true);
        startAnimation();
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

    private void hideUnlockWaves() {
        unlockBloomView.setVisible(false);
        for (UnlockWaveSlot slot : unlockWaveSlots) {
            slot.wake.setVisible(false);
            slot.crest.setVisible(false);
        }
    }
}
