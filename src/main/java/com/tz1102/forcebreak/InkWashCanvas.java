package com.tz1102.forcebreak;

import javafx.animation.AnimationTimer;
import javafx.scene.CacheHint;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Ellipse;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.StrokeLineCap;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.DoubleConsumer;

/**
 * 深夜墨韵动态水墨画布（SWPipeline 脏区域优化版）：
 * 1. 静态背景离线单次烘焙并开启节点缓存，零逐帧全屏重绘；
 * 2. 山岚云雾使用轻量级缓存精灵平移，仅脏化少量局部条带；
 * 3. 水月微澜限定在左侧月影倒影局部小画布（约占屏幕 6% 面积）；
 * 4. 点击与解锁水波使用原生矢量空心椭圆/圆环池 + 预烘焙朱砂柔晕精灵，在纯软件渲染下稳跑 ~60 FPS。
 */
public class InkWashCanvas extends StackPane {

    private static final double UNLOCK_DURATION_SEC = 0.72;
    private static final int UNLOCK_WAVE_COUNT = 5;
    private static final int AMBIENT_RIPPLE_SLOTS = 3;

    private final double stageWidth;
    private final double stageHeight;
    private final String mode;

    private final ImageView backdropView;
    private final List<MistNode> mistNodes = new ArrayList<>();

    private Canvas waterCanvas;
    private double waterOriginX;
    private double moonLocalX;
    private final List<WaterShimmer> waterShimmers = new ArrayList<>();

    private final List<AmbientSlot> ambientSlots = new ArrayList<>();
    private final List<UnlockWaveSlot> unlockWaveSlots = new ArrayList<>();
    private final ImageView cinnabarBloomView;

    private AnimationTimer timer;
    private long startNano = 0L;
    private long lastWaterDrawNano = 0L;

    private boolean unlocking = false;
    private long unlockStartNano = 0L;
    private double unlockOriginX = 0.0;
    private double unlockOriginY = 0.0;
    private DoubleConsumer unlockProgressCallback;
    private Runnable unlockFinishedCallback;

    private static class MistNode {
        final ImageView view;
        final double width;
        final double baseY;
        final double startX;
        final double speed;
        final double phase;

        MistNode(ImageView view, double width, double baseY, double startX, double speed, double phase) {
            this.view = view;
            this.width = width;
            this.baseY = baseY;
            this.startX = startX;
            this.speed = speed;
            this.phase = phase;
        }
    }

    private static class WaterShimmer {
        double localY, width, phase, speed, alpha, segShift;
    }

    private static class AmbientSlot {
        final Circle outer;
        final Circle inner;
        boolean active = false;
        long startNs = 0L;

        AmbientSlot(Circle outer, Circle inner) {
            this.outer = outer;
            this.inner = inner;
        }
    }

    private static class UnlockWaveSlot {
        final Ellipse wake;
        final Ellipse crest;

        UnlockWaveSlot(Ellipse wake, Ellipse crest) {
            this.wake = wake;
            this.crest = crest;
        }
    }

    public InkWashCanvas(double width, double height, String lockMode, String imagePath, long seed) {
        this.stageWidth = Math.max(320, width);
        this.stageHeight = Math.max(240, height);
        this.mode = ConfigManager.MODE_IMAGE.equalsIgnoreCase(lockMode)
                ? ConfigManager.MODE_IMAGE : ConfigManager.MODE_INK;

        setPrefSize(stageWidth, stageHeight);
        setMinSize(stageWidth, stageHeight);
        setMaxSize(stageWidth, stageHeight);
        setClip(new Rectangle(stageWidth, stageHeight));

        WritableImage mistPuffSprite = bakeMistPuff();
        WritableImage backdrop = bakeBackdrop(imagePath, seed, mistPuffSprite);

        this.backdropView = new ImageView(backdrop);
        this.backdropView.setFitWidth(stageWidth);
        this.backdropView.setFitHeight(stageHeight);
        this.backdropView.setPreserveRatio(false);
        this.backdropView.setCache(true);
        this.backdropView.setCacheHint(CacheHint.SPEED);
        getChildren().add(backdropView);

        initMistNodes(seed, mistPuffSprite);
        initLocalizedWaterCanvas(seed);

        this.cinnabarBloomView = createCinnabarBloomView();
        getChildren().add(cinnabarBloomView);

        initAmbientRipplePool();
        initUnlockWavePool();

        if (waterCanvas != null) {
            drawWaterShimmers(0.0);
        }
    }

    private void initMistNodes(long seed, WritableImage mistPuffSprite) {
        Random rnd = new Random(seed ^ 0x9E3779B97F4A7C15L);
        int mistCount = ConfigManager.MODE_IMAGE.equals(mode) ? 3 : 4;
        for (int i = 0; i < mistCount; i++) {
            double mw = stageWidth * (0.28 + rnd.nextDouble() * 0.18);
            double mh = stageHeight * (0.10 + rnd.nextDouble() * 0.06);
            ImageView mv = new ImageView(mistPuffSprite);
            mv.setManaged(false);
            mv.setFitWidth(mw);
            mv.setFitHeight(mh);
            mv.setPreserveRatio(false);
            mv.setCache(true);
            mv.setCacheHint(CacheHint.SPEED);

            double baseY = ConfigManager.MODE_IMAGE.equals(mode)
                    ? ((i % 2 == 0) ? stageHeight * 0.05 : stageHeight * 0.74)
                    : stageHeight * (0.33 + (i / (double) mistCount) * 0.30);
            double startX = rnd.nextDouble() * (stageWidth + mw) - mw;
            double speed = (14.0 + rnd.nextDouble() * 14.0) * (i % 2 == 0 ? 1.0 : -0.7);
            mv.setOpacity(ConfigManager.MODE_IMAGE.equals(mode) ? 0.55 : (0.58 + rnd.nextDouble() * 0.25));
            mv.relocate(0, baseY);
            mv.setTranslateX(startX);

            mistNodes.add(new MistNode(mv, mw, baseY, startX, speed, rnd.nextDouble() * Math.PI * 2));
            getChildren().add(mv);
        }
    }

    private void initLocalizedWaterCanvas(long seed) {
        if (!ConfigManager.MODE_INK.equals(mode)) {
            return;
        }
        Random rnd = new Random(seed ^ 0x4CF5AD432745937FL);
        double cw = Math.min(460.0, stageWidth * 0.28);
        double ch = Math.max(120.0, stageHeight * 0.28);
        this.waterOriginX = stageWidth * 0.21 - cw * 0.5;
        this.moonLocalX = cw * 0.5;

        waterCanvas = new Canvas(cw, ch);
        waterCanvas.setManaged(false);
        waterCanvas.relocate(waterOriginX, stageHeight * 0.69);
        getChildren().add(waterCanvas);

        for (int i = 0; i < 14; i++) {
            WaterShimmer ws = new WaterShimmer();
            double ratio = Math.pow((i + 0.4) / 14.0, 1.15);
            ws.localY = ch * (0.04 + ratio * 0.90);
            ws.width = cw * (0.10 + ratio * 0.36) * (0.75 + rnd.nextDouble() * 0.5);
            ws.phase = rnd.nextDouble() * Math.PI * 2;
            ws.speed = 0.75 + rnd.nextDouble() * 1.0;
            ws.alpha = (0.20 - ratio * 0.11) * (0.7 + rnd.nextDouble() * 0.4);
            ws.segShift = (i % 3 - 1) * 14.0;
            waterShimmers.add(ws);
        }
    }

    private ImageView createCinnabarBloomView() {
        int s = 260;
        Canvas c = new Canvas(s, s);
        GraphicsContext gc = c.getGraphicsContext2D();
        RadialGradient rg = new RadialGradient(
                0, 0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(192, 66, 49, 0.0)),
                new Stop(0.55, Color.rgb(192, 66, 49, 0.28)),
                new Stop(0.82, Color.rgb(240, 180, 164, 0.34)),
                new Stop(1.0, Color.rgb(192, 66, 49, 0.0))
        );
        gc.setFill(rg);
        gc.fillOval(0, 0, s, s);
        WritableImage img = new WritableImage(s, s);
        SnapshotParameters sp = new SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        c.snapshot(sp, img);

        ImageView iv = new ImageView(img);
        iv.setManaged(false);
        iv.setVisible(false);
        iv.setOpacity(0.0);
        iv.setCache(true);
        iv.setCacheHint(CacheHint.SPEED);
        return iv;
    }

    private void initAmbientRipplePool() {
        for (int i = 0; i < AMBIENT_RIPPLE_SLOTS; i++) {
            Circle outer = new Circle(10);
            outer.setManaged(false);
            outer.setFill(null);
            outer.setStroke(Color.rgb(91, 135, 131, 0.25));
            outer.setStrokeWidth(11.0);
            outer.setVisible(false);

            Circle inner = new Circle(10);
            inner.setManaged(false);
            inner.setFill(null);
            inner.setStroke(Color.rgb(225, 220, 206, 0.48));
            inner.setStrokeWidth(2.2);
            inner.setVisible(false);

            ambientSlots.add(new AmbientSlot(outer, inner));
            getChildren().addAll(outer, inner);
        }
    }

    private void initUnlockWavePool() {
        for (int i = 0; i < UNLOCK_WAVE_COUNT; i++) {
            Ellipse wake = new Ellipse(20, 20);
            wake.setManaged(false);
            wake.setFill(null);
            wake.setStroke(Color.rgb(91, 135, 131, 0.22));
            wake.setStrokeWidth(Math.max(12.0, 22.0 - i * 2.0));
            wake.setVisible(false);

            Ellipse crest = new Ellipse(20, 20);
            crest.setManaged(false);
            crest.setFill(null);
            crest.setStroke(Color.rgb(216, 210, 197, 0.44));
            crest.setStrokeWidth(Math.max(2.2, 3.6 - i * 0.28));
            crest.setVisible(false);

            unlockWaveSlots.add(new UnlockWaveSlot(wake, crest));
            getChildren().addAll(wake, crest);
        }
    }

    private WritableImage bakeMistPuff() {
        int pw = 260;
        int ph = 110;
        Canvas c = new Canvas(pw, ph);
        GraphicsContext gc = c.getGraphicsContext2D();
        RadialGradient rg = new RadialGradient(
                0, 0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(184, 202, 210, 0.20)),
                new Stop(0.45, Color.rgb(148, 170, 182, 0.10)),
                new Stop(1.0, Color.rgb(120, 140, 154, 0.0))
        );
        gc.setFill(rg);
        gc.fillOval(0, 0, pw, ph);
        WritableImage out = new WritableImage(pw, ph);
        SnapshotParameters sp = new SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        c.snapshot(sp, out);
        return out;
    }

    private WritableImage bakeBackdrop(String imagePath, long seed, WritableImage mistPuffSprite) {
        int w = (int) Math.round(stageWidth);
        int h = (int) Math.round(stageHeight);
        Canvas c = new Canvas(w, h);
        GraphicsContext gc = c.getGraphicsContext2D();

        if (ConfigManager.MODE_IMAGE.equals(mode)) {
            Image loaded = loadImageSafely(imagePath);
            if (loaded != null) {
                bakeImageWithInkVeil(gc, w, h, loaded, mistPuffSprite);
                WritableImage out = new WritableImage(w, h);
                c.snapshot(null, out);
                return out;
            }
        }

        bakeNocturnalInkLandscape(gc, w, h, seed);
        WritableImage out = new WritableImage(w, h);
        c.snapshot(null, out);
        return out;
    }

    private Image loadImageSafely(String imagePath) {
        if (imagePath == null || imagePath.trim().isEmpty()) {
            return null;
        }
        try {
            File f = new File(imagePath);
            if (f.exists() && f.isFile()) {
                Image img = new Image(f.toURI().toString());
                if (!img.isError() && img.getWidth() > 0 && img.getHeight() > 0) {
                    return img;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void bakeImageWithInkVeil(GraphicsContext gc, int w, int h, Image img, WritableImage mistPuffSprite) {
        gc.setFill(Color.web("#0E1318"));
        gc.fillRect(0, 0, w, h);

        double imgRatio = img.getWidth() / img.getHeight();
        double viewRatio = (double) w / h;
        double drawW, drawH, drawX, drawY;
        if (imgRatio > viewRatio) {
            drawH = h;
            drawW = h * imgRatio;
            drawX = (w - drawW) / 2.0;
            drawY = 0;
        } else {
            drawW = w;
            drawH = w / imgRatio;
            drawX = 0;
            drawY = (h - drawH) / 2.0;
        }
        gc.drawImage(img, drawX, drawY, drawW, drawH);

        gc.setFill(Color.rgb(10, 15, 20, 0.22));
        gc.fillRect(0, 0, w, h);

        RadialGradient vignette = new RadialGradient(
                0, 0, 0.5, 0.48, 0.65, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(10, 15, 20, 0.04)),
                new Stop(0.55, Color.rgb(10, 15, 20, 0.34)),
                new Stop(1.0, Color.rgb(8, 12, 16, 0.88))
        );
        gc.setFill(vignette);
        gc.fillRect(0, 0, w, h);

        LinearGradient bottomInk = new LinearGradient(
                0, h * 0.72, 0, h, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(12, 18, 24, 0.0)),
                new Stop(0.6, Color.rgb(12, 18, 24, 0.65)),
                new Stop(1.0, Color.rgb(8, 12, 16, 0.94))
        );
        gc.setFill(bottomInk);
        gc.fillRect(0, h * 0.72, w, h * 0.28);

        drawInkMountainLayer(gc, w, h, h * 0.84, h * 0.10, 1.4, 1.1,
                Color.web("#0E161E", 0.62), Color.web("#080C10", 0.90));

        gc.drawImage(mistPuffSprite, -w * 0.05, h * 0.04, w * 0.36, h * 0.22);
        gc.drawImage(mistPuffSprite, w * 0.68, h * 0.70, w * 0.38, h * 0.24);
    }

    private void bakeNocturnalInkLandscape(GraphicsContext gc, int w, int h, long seed) {
        Random rnd = new Random(seed ^ 0x517CC1B727220A95L);
        double horizonY = h * 0.68;

        LinearGradient skyGrad = new LinearGradient(
                0, 0, 0, horizonY, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.web("#070B0F")),
                new Stop(0.45, Color.web("#0E161E")),
                new Stop(0.82, Color.web("#182530")),
                new Stop(1.0, Color.web("#21323E"))
        );
        gc.setFill(skyGrad);
        gc.fillRect(0, 0, w, horizonY + 2);

        LinearGradient waterGrad = new LinearGradient(
                0, horizonY, 0, h, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.web("#1C2B36")),
                new Stop(0.28, Color.web("#121D26")),
                new Stop(0.75, Color.web("#0B1117")),
                new Stop(1.0, Color.web("#070B0F"))
        );
        gc.setFill(waterGrad);
        gc.fillRect(0, horizonY, w, h - horizonY);

        gc.setStroke(Color.rgb(225, 220, 205, 0.018));
        gc.setLineWidth(1.0);
        for (int i = 0; i < 180; i++) {
            double sx = rnd.nextDouble() * w;
            double sy = rnd.nextDouble() * h;
            double len = 40 + rnd.nextDouble() * 140;
            gc.strokeLine(sx, sy, sx + len, sy + (rnd.nextDouble() - 0.5) * 4);
        }

        double moonX = w * 0.21;
        double moonY = h * 0.23;
        double moonR = Math.min(w, h) * 0.044;

        RadialGradient halo = new RadialGradient(
                0, 0, moonX, moonY, moonR * 5.8, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(239, 235, 224, 0.26)),
                new Stop(0.24, Color.rgb(210, 214, 212, 0.12)),
                new Stop(0.60, Color.rgb(120, 152, 164, 0.04)),
                new Stop(1.0, Color.rgb(120, 152, 164, 0.0))
        );
        gc.setFill(halo);
        gc.fillOval(moonX - moonR * 5.8, moonY - moonR * 5.8, moonR * 11.6, moonR * 11.6);

        gc.setFill(Color.web("#EFEBE0", 0.92));
        gc.fillOval(moonX - moonR, moonY - moonR, moonR * 2, moonR * 2);
        gc.setFill(Color.rgb(190, 198, 200, 0.09));
        gc.fillOval(moonX - moonR * 0.55, moonY - moonR * 0.35, moonR * 0.9, moonR * 0.7);

        RadialGradient waterMoonGlow = new RadialGradient(
                0, 0, moonX, horizonY + (h - horizonY) * 0.35, moonR * 4.5, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(225, 220, 205, 0.12)),
                new Stop(0.55, Color.rgb(140, 168, 176, 0.04)),
                new Stop(1.0, Color.rgb(140, 168, 176, 0.0))
        );
        gc.setFill(waterMoonGlow);
        gc.fillRect(moonX - moonR * 4.5, horizonY, moonR * 9.0, h - horizonY);

        double p1 = rnd.nextDouble() * 10.0;
        double p2 = rnd.nextDouble() * 10.0;
        double p3 = rnd.nextDouble() * 10.0;
        double p4 = rnd.nextDouble() * 10.0;

        drawInkMountainLayer(gc, w, horizonY,
                h * 0.31, h * 0.16, p1, 0.85,
                Color.web("#1D2C37", 0.56), Color.web("#182530", 0.04));

        drawInkMountainLayer(gc, w, horizonY + 4,
                h * 0.40, h * 0.14, p2, 1.15,
                Color.web("#15212A", 0.78), Color.web("#15222C", 0.10));

        drawInkMountainLayer(gc, w, horizonY + 8,
                h * 0.49, h * 0.12, p3, 1.55,
                Color.web("#0E171F", 0.92), Color.web("#131F29", 0.22));

        drawWaterReflectionLayer(gc, w, horizonY, h, p2, 1.15, h * 0.10, Color.web("#0B1218", 0.34));
        drawWaterReflectionLayer(gc, w, horizonY, h, p3, 1.55, h * 0.07, Color.web("#080D12", 0.42));

        LinearGradient horizonMist = new LinearGradient(
                0, horizonY - h * 0.06, 0, horizonY + h * 0.04, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(165, 185, 194, 0.0)),
                new Stop(0.55, Color.rgb(165, 185, 194, 0.11)),
                new Stop(1.0, Color.rgb(165, 185, 194, 0.0))
        );
        gc.setFill(horizonMist);
        gc.fillRect(0, horizonY - h * 0.06, w, h * 0.10);

        drawForegroundShoreAndPine(gc, w, h, p4);

        // 静态夜露微粒合并烘焙入底图，节省每帧绘制开销
        gc.setFill(Color.rgb(216, 210, 197, 0.16));
        for (int i = 0; i < 18; i++) {
            double mx = rnd.nextDouble() * w;
            double my = rnd.nextDouble() * h * 0.65;
            double mr = 1.5 + rnd.nextDouble() * 1.8;
            gc.fillOval(mx, my, mr, mr);
        }
    }

    private void drawInkMountainLayer(
            GraphicsContext gc, int w, double baseY,
            double topBaseY, double amp, double phase, double freq,
            Color crestColor, Color valleyColor
    ) {
        int steps = 96;
        double[] xs = new double[steps + 3];
        double[] ys = new double[steps + 3];

        double minY = baseY;
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double x = t * w;
            double valleyDip = 1.0 - 0.35 * Math.exp(-Math.pow((t - 0.50) / 0.24, 2));
            double hWave = 0.55 * Math.sin(t * Math.PI * 2.2 * freq + phase)
                    + 0.28 * Math.sin(t * Math.PI * 5.1 * freq - phase * 0.7)
                    + 0.17 * Math.cos(t * Math.PI * 9.7 * freq + phase * 1.3);
            double y = topBaseY + (0.5 - hWave * 0.5) * amp * valleyDip;
            xs[i] = x;
            ys[i] = y;
            if (y < minY) minY = y;
        }
        xs[steps + 1] = w;
        ys[steps + 1] = baseY;
        xs[steps + 2] = 0;
        ys[steps + 2] = baseY;

        LinearGradient fill = new LinearGradient(
                0, minY, 0, baseY, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, crestColor.deriveColor(0, 1, 1, 0.85)),
                new Stop(0.14, crestColor),
                new Stop(0.70, crestColor.interpolate(valleyColor, 0.58)),
                new Stop(1.0, valleyColor)
        );
        gc.setFill(fill);
        gc.fillPolygon(xs, ys, steps + 3);
    }

    private void drawWaterReflectionLayer(
            GraphicsContext gc, int w, double horizonY, int h,
            double phase, double freq, double amp, Color color
    ) {
        int steps = 72;
        double[] xs = new double[steps + 3];
        double[] ys = new double[steps + 3];
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            double x = t * w;
            double hWave = 0.55 * Math.sin(t * Math.PI * 2.2 * freq + phase)
                    + 0.28 * Math.sin(t * Math.PI * 5.1 * freq - phase * 0.7);
            double y = horizonY + Math.max(8, (0.5 + hWave * 0.5) * amp);
            xs[i] = x;
            ys[i] = Math.min(h, y);
        }
        xs[steps + 1] = w;
        ys[steps + 1] = horizonY;
        xs[steps + 2] = 0;
        ys[steps + 2] = horizonY;

        LinearGradient grad = new LinearGradient(
                0, horizonY, 0, horizonY + amp * 1.4, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, color),
                new Stop(1.0, Color.TRANSPARENT)
        );
        gc.setFill(grad);
        gc.fillPolygon(xs, ys, steps + 3);
    }

    private void drawForegroundShoreAndPine(GraphicsContext gc, int w, int h, double phase) {
        double[] rx = {w * 0.68, w * 0.77, w * 0.87, w * 0.96, w, w};
        double[] ry = {h, h * 0.91, h * 0.86, h * 0.83, h * 0.81, h};
        LinearGradient shoreGrad = new LinearGradient(
                w * 0.68, h * 0.82, w, h, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.web("#0A1016", 0.92)),
                new Stop(1.0, Color.web("#06090C", 0.98))
        );
        gc.setFill(shoreGrad);
        gc.fillPolygon(rx, ry, rx.length);

        double[] lx = {0, w * 0.08, w * 0.16, w * 0.22, 0};
        double[] ly = {h * 0.76, h * 0.81, h * 0.89, h, h};
        gc.setFill(Color.web("#070B0F", 0.96));
        gc.fillPolygon(lx, ly, lx.length);

        gc.setStroke(Color.web("#060A0D", 0.95));
        gc.setLineCap(StrokeLineCap.ROUND);
        gc.setLineWidth(Math.max(4.0, w * 0.0045));
        gc.beginPath();
        gc.moveTo(w * 0.02, h * 0.84);
        gc.bezierCurveTo(w * 0.07, h * 0.78, w * 0.11, h * 0.74, w * 0.17, h * 0.73);
        gc.stroke();

        gc.setLineWidth(Math.max(2.2, w * 0.0024));
        gc.beginPath();
        gc.moveTo(w * 0.10, h * 0.76);
        gc.quadraticCurveTo(w * 0.13, h * 0.70, w * 0.19, h * 0.68);
        gc.stroke();

        double scale = w / 1920.0 + 0.35;
        double[][] pineClusters = {
                {w * 0.165, h * 0.728, 22, 0.92, -0.35},
                {w * 0.188, h * 0.682, 20, 0.82, -0.25},
                {w * 0.145, h * 0.698, 18, 0.76, -0.45},
                {w * 0.112, h * 0.735, 19, 0.86, -0.30},
                {w * 0.174, h * 0.710, 15, 0.65, -0.15}
        };
        for (double[] cl : pineClusters) {
            drawPineNeedles(gc, cl[0], cl[1], cl[2] * scale, phase + cl[0], cl[3], cl[4]);
        }
    }

    private void drawPineNeedles(GraphicsContext gc, double cx, double cy, double len, double seed, double baseAlpha, double tilt) {
        Random r = new Random(Double.doubleToLongBits(seed));
        int count = 7 + r.nextInt(4);
        for (int i = 0; i < count; i++) {
            double frac = i / (double) Math.max(1, count - 1);
            double spread = -Math.PI * 0.72 + frac * Math.PI * 0.68 + tilt + (r.nextDouble() - 0.5) * 0.18;
            double needleLen = len * (0.58 + r.nextDouble() * 0.55);
            double ox = (r.nextDouble() - 0.5) * 5.0;
            double oy = (r.nextDouble() - 0.5) * 3.5;
            double sx = cx + ox;
            double sy = cy + oy;
            double ex = sx + Math.cos(spread) * needleLen;
            double ey = sy + Math.sin(spread) * needleLen;
            double mx = (sx + ex) * 0.5 + (r.nextDouble() - 0.5) * 3.0;
            double my = (sy + ey) * 0.5 - 2.0 - r.nextDouble() * 2.5;

            gc.setStroke(Color.web("#070B0F", baseAlpha * (0.55 + r.nextDouble() * 0.45)));
            gc.setLineWidth(1.0 + r.nextDouble() * 0.9);
            gc.beginPath();
            gc.moveTo(sx, sy);
            gc.quadraticCurveTo(mx, my, ex, ey);
            gc.stroke();
        }
    }

    public void startAnimation() {
        if (timer != null) {
            return;
        }
        startNano = 0L;
        lastWaterDrawNano = 0L;
        timer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (startNano == 0L) {
                    startNano = now;
                    lastWaterDrawNano = now;
                }
                double elapsedSec = (now - startNano) / 1_000_000_000.0;

                if (!unlocking) {
                    updateMistNodes(elapsedSec);
                    // 水月波光 30Hz 局部更新即可，节省 CPU
                    if (waterCanvas != null && (now - lastWaterDrawNano) >= 33_000_000L) {
                        lastWaterDrawNano = now;
                        drawWaterShimmers(elapsedSec);
                    }
                    updateAmbientRipples(now);
                } else {
                    double prog = Math.min(1.0, (now - unlockStartNano) / (UNLOCK_DURATION_SEC * 1_000_000_000.0));
                    updateUnlockRipples(prog);
                    if (unlockProgressCallback != null) {
                        unlockProgressCallback.accept(prog);
                    }
                    if (prog >= 1.0) {
                        Runnable done = unlockFinishedCallback;
                        unlockFinishedCallback = null;
                        unlockProgressCallback = null;
                        stopAnimation();
                        if (done != null) {
                            done.run();
                        }
                    }
                }
            }
        };
        timer.start();
    }

    public void stopAnimation() {
        if (timer != null) {
            timer.stop();
            timer = null;
        }
    }

    private void updateMistNodes(double t) {
        for (MistNode m : mistNodes) {
            double span = stageWidth + m.width * 1.4;
            double rawX = (m.startX + t * m.speed) % span;
            if (rawX < -m.width) rawX += span;
            m.view.setTranslateX(rawX - m.width * 0.2);
            m.view.setTranslateY(Math.sin(t * 0.35 + m.phase) * 7.0);
        }
    }

    private void drawWaterShimmers(double t) {
        GraphicsContext gc = waterCanvas.getGraphicsContext2D();
        double cw = waterCanvas.getWidth();
        double ch = waterCanvas.getHeight();
        gc.clearRect(0, 0, cw, ch);
        gc.setLineCap(StrokeLineCap.ROUND);

        for (WaterShimmer ws : waterShimmers) {
            double swayX = Math.sin(t * ws.speed + ws.phase) * 24.0;
            double wLen = ws.width * (0.75 + 0.25 * Math.cos(t * ws.speed * 0.8 + ws.phase));
            double a = ws.alpha * (0.55 + 0.45 * Math.sin(t * 1.1 + ws.phase));
            double x1 = moonLocalX + swayX + ws.segShift - wLen * 0.5;
            double x2 = moonLocalX + swayX + ws.segShift + wLen * 0.5;

            gc.setGlobalAlpha(a * 0.45);
            gc.setStroke(Color.web("#7FA4B0"));
            gc.setLineWidth(3.2);
            gc.strokeLine(x1 - 5, ws.localY, x2 + 5, ws.localY);

            gc.setGlobalAlpha(a);
            gc.setStroke(Color.web("#E6E0D2"));
            gc.setLineWidth(1.4);
            gc.strokeLine(x1, ws.localY, x2, ws.localY);
        }
        gc.setGlobalAlpha(1.0);
    }

    public void triggerAmbientRipple(double stageX, double stageY) {
        if (unlocking) {
            return;
        }
        AmbientSlot target = ambientSlots.get(0);
        for (AmbientSlot slot : ambientSlots) {
            if (!slot.active) {
                target = slot;
                break;
            }
            if (slot.startNs < target.startNs) {
                target = slot;
            }
        }
        target.active = true;
        target.startNs = System.nanoTime();
        target.outer.setCenterX(stageX);
        target.outer.setCenterY(stageY);
        target.inner.setCenterX(stageX);
        target.inner.setCenterY(stageY);
        target.outer.setRadius(10);
        target.inner.setRadius(10);
        target.outer.setVisible(true);
        target.inner.setVisible(true);
    }

    private void updateAmbientRipples(long nowNs) {
        for (AmbientSlot slot : ambientSlots) {
            if (!slot.active) continue;
            double p = (nowNs - slot.startNs) / 1_100_000_000.0;
            if (p >= 1.0) {
                slot.active = false;
                slot.outer.setVisible(false);
                slot.inner.setVisible(false);
                continue;
            }
            double eased = 1.0 - Math.pow(1.0 - p, 2.4);
            double r = 14.0 + eased * 240.0;
            double alpha = (1.0 - p) * 0.72;
            slot.outer.setRadius(r);
            slot.outer.setOpacity(alpha);
            slot.inner.setRadius(r);
            slot.inner.setOpacity(alpha);
        }
    }

    public void playUnlockRipple(
            double stageOriginX,
            double stageOriginY,
            DoubleConsumer onProgress,
            Runnable onFinished
    ) {
        if (unlocking) {
            return;
        }
        this.unlocking = true;
        this.unlockStartNano = System.nanoTime();
        this.unlockOriginX = stageOriginX;
        this.unlockOriginY = stageOriginY;
        this.unlockProgressCallback = onProgress;
        this.unlockFinishedCallback = onFinished;

        // 清理交互泛漪，全速投入水波荡漾解锁动画
        for (AmbientSlot slot : ambientSlots) {
            slot.active = false;
            slot.outer.setVisible(false);
            slot.inner.setVisible(false);
        }

        if (timer == null) {
            startAnimation();
        }
    }

    public void renderUnlockPreviewFrame(double stageOriginX, double stageOriginY, double progress) {
        this.unlockOriginX = stageOriginX;
        this.unlockOriginY = stageOriginY;
        updateUnlockRipples(Math.max(0.0, Math.min(1.0, progress)));
    }

    private void updateUnlockRipples(double unlockProg) {
        // 1. 印章起势朱砂水晕
        if (unlockProg < 0.60) {
            double burstP = unlockProg / 0.60;
            double sc = 0.25 + Math.pow(burstP, 0.72) * 1.15;
            double bw = cinnabarBloomView.getImage().getWidth();
            double bh = cinnabarBloomView.getImage().getHeight();
            cinnabarBloomView.relocate(unlockOriginX - bw * 0.5, unlockOriginY - bh * 0.5);
            cinnabarBloomView.setScaleX(sc);
            cinnabarBloomView.setScaleY(sc);
            cinnabarBloomView.setOpacity((1.0 - burstP) * 0.85);
            cinnabarBloomView.setVisible(true);
        } else {
            cinnabarBloomView.setVisible(false);
        }

        // 2. 五重柔性解析水波椭圆（随相位微幅呼吸变形，呈现水波荡漾感且 SWPipeline 稳跑 ~60 FPS）
        double maxR = Math.hypot(stageWidth, stageHeight) * 1.06;
        for (int i = 0; i < UNLOCK_WAVE_COUNT; i++) {
            UnlockWaveSlot slot = unlockWaveSlots.get(i);
            double delay = i * 0.095;
            if (unlockProg <= delay) {
                slot.wake.setVisible(false);
                slot.crest.setVisible(false);
                continue;
            }
            double localT = Math.min(1.0, (unlockProg - delay) / (1.0 - delay));
            double eased = 1.0 - Math.pow(1.0 - localT, 1.85);
            double r = 24.0 + eased * maxR;
            double phase = unlockProg * 7.5 + i * 1.3;
            double rx = r * (1.0 + 0.024 * Math.sin(phase));
            double ry = r * (1.0 - 0.024 * Math.sin(phase));
            double rot = (i % 2 == 0 ? 12.0 : -14.0) + Math.cos(phase * 0.7) * 8.0;
            double alpha = Math.pow(1.0 - localT, 1.1) * (0.85 - i * 0.08);

            slot.wake.setCenterX(unlockOriginX);
            slot.wake.setCenterY(unlockOriginY);
            slot.wake.setRadiusX(rx);
            slot.wake.setRadiusY(ry);
            slot.wake.setRotate(rot);
            slot.wake.setOpacity(alpha * 0.85);
            slot.wake.setVisible(true);

            slot.crest.setCenterX(unlockOriginX);
            slot.crest.setCenterY(unlockOriginY);
            slot.crest.setRadiusX(rx);
            slot.crest.setRadiusY(ry);
            slot.crest.setRotate(rot);
            slot.crest.setOpacity(alpha);
            slot.crest.setVisible(true);
        }
    }
}
