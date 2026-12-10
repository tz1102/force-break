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

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.DoubleConsumer;

/**
 * 深夜墨韵动态水墨画布（《寒江独钓》+ 随机流转天气 + SWPipeline 脏区域优化版）：
 * 1. 静态背景离线单次烘焙并开启节点缓存；
 * 2. 寒江独钓孤舟、渔火、垂竿、浮漂与咬钩涟漪局部脏区域 30Hz 渲染；
 * 3. 四季夜色随机流转（月明清夜 / 寒江细雨 / 独钓寒江雪 / 云深雾锁），平滑 3.5 秒过渡；
 * 4. 解锁水波使用原生矢量空心椭圆池 + 朱砂柔晕，SWPipeline 下保持流畅高帧率。
 */
public class InkWashCanvas extends StackPane implements LockSceneCanvas {

    public enum WeatherType {
        CLEAR_MOON,
        LIGHT_RAIN,
        SNOWFALL,
        MISTY_FOG
    }

    private static final double UNLOCK_DURATION_SEC = 0.72;
    private static final int UNLOCK_WAVE_COUNT = 5;
    private static final int AMBIENT_RIPPLE_SLOTS = 3;
    private static final int RAIN_COUNT = 11;
    private static final int SPLASH_COUNT = 3;
    private static final int SNOW_COUNT = 22;
    private static final int FIREFLY_COUNT = 4;
    private static final double WEATHER_BLEND_SEC = 3.5;

    private final double stageWidth;
    private final double stageHeight;
    private final String mode;
    private final Random weatherRnd;

    private final ImageView backdropView;
    private final List<MistNode> mistNodes = new ArrayList<>();
    private final List<MistNode> fogExtraMistNodes = new ArrayList<>();
    private ImageView moonVeilView;

    private Canvas waterCanvas;
    private double waterOriginX;
    private double moonLocalX;
    private final List<WaterShimmer> waterShimmers = new ArrayList<>();

    // 寒江独钓：孤舟、渔翁、鱼竿浮漂局部画布
    private ImageView boatView;
    private Canvas boatCanvas;
    private double boatBaseX;
    private double boatBaseY;

    // 随机天气节点池
    private final List<RainDrop> rainDrops = new ArrayList<>();
    private final List<RainSplash> rainSplashes = new ArrayList<>();
    private final List<SnowFlake> snowFlakes = new ArrayList<>();
    private final List<FireflyMote> fireflies = new ArrayList<>();

    private WeatherType targetWeather;
    private double nextWeatherSwitchSec;
    private double clearWeight;
    private double rainWeight;
    private double snowWeight;
    private double fogWeight;

    private final List<AmbientSlot> ambientSlots = new ArrayList<>();
    private final List<UnlockWaveSlot> unlockWaveSlots = new ArrayList<>();
    private final ImageView cinnabarBloomView;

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

    private static class MistNode {
        final ImageView view;
        final double width;
        final double startX;
        final double speed;
        final double phase;
        final double baseOpacity;

        MistNode(ImageView view, double width, double startX, double speed, double phase, double baseOpacity) {
            this.view = view;
            this.width = width;
            this.startX = startX;
            this.speed = speed;
            this.phase = phase;
            this.baseOpacity = baseOpacity;
        }
    }

    private static class WaterShimmer {
        double localY, width, phase, speed, alpha, segShift;
    }

    private static class RainDrop {
        final Line line;
        final double x0, y0, speed, length;

        RainDrop(Line line, double x0, double y0, double speed, double length) {
            this.line = line;
            this.x0 = x0;
            this.y0 = y0;
            this.speed = speed;
            this.length = length;
        }
    }

    private static class RainSplash {
        final Ellipse ellipse;
        final double phaseOffset, speed, maxRx, baseAlpha;

        RainSplash(Ellipse ellipse, double phaseOffset, double speed, double maxRx, double baseAlpha) {
            this.ellipse = ellipse;
            this.phaseOffset = phaseOffset;
            this.speed = speed;
            this.maxRx = maxRx;
            this.baseAlpha = baseAlpha;
        }
    }

    private static class SnowFlake {
        final Circle circle;
        final double x0, y0, vy, vx, swayAmp, swayFreq, phase, baseAlpha;

        SnowFlake(Circle circle, double x0, double y0, double vy, double vx, double swayAmp, double swayFreq, double phase, double baseAlpha) {
            this.circle = circle;
            this.x0 = x0;
            this.y0 = y0;
            this.vy = vy;
            this.vx = vx;
            this.swayAmp = swayAmp;
            this.swayFreq = swayFreq;
            this.phase = phase;
            this.baseAlpha = baseAlpha;
        }
    }

    private static class FireflyMote {
        final Circle circle;
        final double baseX, baseY, driftAmpX, driftAmpY, phase, speed;

        FireflyMote(Circle circle, double baseX, double baseY, double driftAmpX, double driftAmpY, double phase, double speed) {
            this.circle = circle;
            this.baseX = baseX;
            this.baseY = baseY;
            this.driftAmpX = driftAmpX;
            this.driftAmpY = driftAmpY;
            this.phase = phase;
            this.speed = speed;
        }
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
        this(width, height, lockMode, imagePath, seed, null);
    }

    public InkWashCanvas(
            double width,
            double height,
            String lockMode,
            String imagePath,
            long seed,
            WeatherType initialWeather
    ) {
        this.stageWidth = Math.max(320, width);
        this.stageHeight = Math.max(240, height);
        this.mode = ConfigManager.MODE_IMAGE.equalsIgnoreCase(lockMode)
                ? ConfigManager.MODE_IMAGE : ConfigManager.MODE_INK;
        this.weatherRnd = new Random(System.nanoTime() ^ seed);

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

        if (ConfigManager.MODE_INK.equals(mode)) {
            initMoonVeil();
            initLocalizedWaterCanvas(seed);
            initFishingBoat();
            initWeatherNodes(seed, mistPuffSprite);

            WeatherType chosen = initialWeather != null
                    ? initialWeather
                    : WeatherType.values()[weatherRnd.nextInt(WeatherType.values().length)];
            setImmediateWeather(chosen);
            this.nextWeatherSwitchSec = 18.0 + weatherRnd.nextDouble() * 8.0;

            drawWaterShimmers(0.0);
            drawBoatCanvas(0.0);
            applyWeatherVisuals(0.0);
        }

        this.cinnabarBloomView = createCinnabarBloomView();
        getChildren().add(cinnabarBloomView);

        initAmbientRipplePool();
        initUnlockWavePool();
    }

    @Override
    public Node asNode() {
        return this;
    }

    private void initMistNodes(long seed, WritableImage mistPuffSprite) {
        Random rnd = new Random(seed ^ 0x9E3779B97F4A7C15L);
        int mistCount = ConfigManager.MODE_IMAGE.equals(mode) ? 2 : 3;
        for (int i = 0; i < mistCount; i++) {
            double mw = stageWidth * (0.22 + rnd.nextDouble() * 0.12);
            double mh = stageHeight * (0.08 + rnd.nextDouble() * 0.04);
            ImageView mv = new ImageView(mistPuffSprite);
            mv.setManaged(false);
            mv.setFitWidth(mw);
            mv.setFitHeight(mh);
            mv.setPreserveRatio(false);
            mv.setCache(true);
            mv.setCacheHint(CacheHint.SPEED);

            double baseY = ConfigManager.MODE_IMAGE.equals(mode)
                    ? ((i % 2 == 0) ? stageHeight * 0.06 : stageHeight * 0.75)
                    : stageHeight * (0.35 + (i / (double) mistCount) * 0.28);
            double startX = rnd.nextDouble() * (stageWidth + mw) - mw;
            double speed = (14.0 + rnd.nextDouble() * 14.0) * (i % 2 == 0 ? 1.0 : -0.7);
            double baseOp = ConfigManager.MODE_IMAGE.equals(mode) ? 0.55 : (0.52 + rnd.nextDouble() * 0.20);
            mv.setOpacity(baseOp);
            mv.relocate(0, baseY);
            mv.setTranslateX(startX);

            mistNodes.add(new MistNode(mv, mw, startX, speed, rnd.nextDouble() * Math.PI * 2, baseOp));
            getChildren().add(mv);
        }
    }

    private void initMoonVeil() {
        int vs = 440;
        Canvas c = new Canvas(vs, vs);
        GraphicsContext gc = c.getGraphicsContext2D();
        RadialGradient rg = new RadialGradient(
                0, 0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(12, 19, 26, 0.72)),
                new Stop(0.40, Color.rgb(15, 24, 32, 0.50)),
                new Stop(0.75, Color.rgb(16, 26, 35, 0.22)),
                new Stop(1.0, Color.rgb(14, 22, 30, 0.0))
        );
        gc.setFill(rg);
        gc.fillOval(0, 0, vs, vs);
        WritableImage img = new WritableImage(vs, vs);
        SnapshotParameters sp = new SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        c.snapshot(sp, img);

        moonVeilView = new ImageView(img);
        moonVeilView.setManaged(false);
        moonVeilView.setCache(true);
        moonVeilView.setCacheHint(CacheHint.SPEED);
        moonVeilView.relocate(stageWidth * 0.21 - vs * 0.5, stageHeight * 0.23 - vs * 0.5);
        moonVeilView.setOpacity(0.0);
        moonVeilView.setVisible(false);
        getChildren().add(moonVeilView);
    }

    private void initLocalizedWaterCanvas(long seed) {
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

    private void initFishingBoat() {
        WritableImage boatImg = bakeFishingBoatSprite();
        this.boatBaseX = stageWidth * 0.59;
        this.boatBaseY = stageHeight * 0.655;

        boatView = new ImageView(boatImg);
        boatView.setManaged(false);
        boatView.setCache(true);
        boatView.setCacheHint(CacheHint.SPEED);
        boatView.relocate(boatBaseX, boatBaseY);

        // 局部小画布覆盖渔船倒影、垂竿、钓丝与浮漂咬钩涟漪（380x220 仅占 ~4% 屏幕面积）
        boatCanvas = new Canvas(380, 220);
        boatCanvas.setManaged(false);
        boatCanvas.relocate(boatBaseX - 135, boatBaseY - 22);

        getChildren().addAll(boatView, boatCanvas);
    }

    private WritableImage bakeFishingBoatSprite() {
        int bw = 220, bh = 115;
        Canvas c = new Canvas(bw, bh);
        GraphicsContext gc = c.getGraphicsContext2D();
        gc.setLineCap(StrokeLineCap.ROUND);

        // 1. 乌篷竹席小棚（船尾偏右）
        gc.setFill(Color.web("#0A1016", 0.96));
        gc.beginPath();
        gc.moveTo(120, 77);
        gc.bezierCurveTo(122, 54, 158, 50, 174, 71);
        gc.lineTo(170, 82);
        gc.lineTo(120, 82);
        gc.closePath();
        gc.fill();
        gc.setStroke(Color.rgb(176, 194, 202, 0.28));
        gc.setLineWidth(1.2);
        gc.beginPath();
        gc.moveTo(123, 73);
        gc.bezierCurveTo(127, 56, 156, 53, 171, 70);
        gc.stroke();

        // 2. 坐钓渔翁（蓑笠翁，面朝左）
        // 蓑衣身形
        gc.setFill(Color.web("#070B0F", 0.98));
        gc.beginPath();
        gc.moveTo(76, 77);
        gc.quadraticCurveTo(84, 52, 95, 50);
        gc.quadraticCurveTo(108, 53, 114, 77);
        gc.closePath();
        gc.fill();
        gc.setStroke(Color.rgb(176, 194, 202, 0.24));
        gc.setLineWidth(1.1);
        gc.beginPath();
        gc.moveTo(77, 74);
        gc.quadraticCurveTo(84, 54, 94, 51);
        gc.stroke();

        // 斗笠剪影 + 月色帽檐亮边
        gc.setFill(Color.web("#060A0D", 0.99));
        gc.beginPath();
        gc.moveTo(69, 51);
        gc.quadraticCurveTo(83, 45, 92, 37);
        gc.quadraticCurveTo(100, 46, 113, 52);
        gc.quadraticCurveTo(91, 56, 69, 51);
        gc.closePath();
        gc.fill();
        gc.setStroke(Color.rgb(218, 220, 210, 0.45));
        gc.setLineWidth(1.3);
        gc.beginPath();
        gc.moveTo(70, 51);
        gc.quadraticCurveTo(83, 45, 92, 37);
        gc.quadraticCurveTo(99, 43, 108, 49);
        gc.stroke();

        // 3. 宋式轻舟乌木船身（左翘船头、平缓船腹、微翘船尾）
        gc.setFill(Color.web("#06090D", 0.98));
        gc.beginPath();
        gc.moveTo(24, 65);
        gc.bezierCurveTo(46, 80, 74, 83, 118, 82);
        gc.bezierCurveTo(156, 82, 180, 78, 198, 69);
        gc.bezierCurveTo(192, 83, 174, 91, 145, 92);
        gc.bezierCurveTo(104, 93, 62, 91, 35, 80);
        gc.quadraticCurveTo(27, 74, 24, 65);
        gc.closePath();
        gc.fill();

        // 船舷月色微光轮廓（确保深水背景下清朗可辨）
        gc.setStroke(Color.rgb(184, 200, 208, 0.36));
        gc.setLineWidth(1.3);
        gc.beginPath();
        gc.moveTo(26, 66);
        gc.bezierCurveTo(48, 79, 76, 82, 118, 81);
        gc.bezierCurveTo(154, 81, 178, 77, 196, 69);
        gc.stroke();

        // 4. 船首微弱暖灯「渔火」
        double lx = 24, ly = 73;
        RadialGradient lampHalo = new RadialGradient(
                0, 0, lx, ly, 24, false, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(255, 232, 186, 0.70)),
                new Stop(0.32, Color.rgb(217, 140, 74, 0.34)),
                new Stop(1.0, Color.rgb(217, 140, 74, 0.0))
        );
        gc.setFill(lampHalo);
        gc.fillOval(lx - 24, ly - 24, 48, 48);
        gc.setStroke(Color.rgb(180, 170, 150, 0.55));
        gc.setLineWidth(1.0);
        gc.strokeLine(25, 65, lx, ly - 3);
        gc.setFill(Color.web("#FFF0CC"));
        gc.fillOval(lx - 2.3, ly - 2.8, 4.6, 5.6);

        WritableImage out = new WritableImage(bw, bh);
        SnapshotParameters sp = new SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        c.snapshot(sp, out);
        return out;
    }

    private void initWeatherNodes(long seed, WritableImage mistPuffSprite) {
        Random rnd = new Random(seed ^ 0xA24BAED4963EE407L);

        // 1. 雾天额外浓岚精灵
        for (int i = 0; i < 2; i++) {
            double mw = stageWidth * (0.42 + i * 0.08);
            double mh = stageHeight * 0.19;
            ImageView mv = new ImageView(mistPuffSprite);
            mv.setManaged(false);
            mv.setFitWidth(mw);
            mv.setFitHeight(mh);
            mv.setPreserveRatio(false);
            mv.setCache(true);
            mv.setCacheHint(CacheHint.SPEED);
            double baseY = stageHeight * (0.20 + i * 0.32);
            double startX = rnd.nextDouble() * stageWidth;
            mv.relocate(0, baseY);
            mv.setOpacity(0.0);
            mv.setVisible(false);
            fogExtraMistNodes.add(new MistNode(mv, mw, startX, 11.0 + i * 6.0, rnd.nextDouble() * 6.28, 0.72));
            getChildren().add(mv);
        }

        // 2. 寒江细雨：11 根均匀分布的银灰雨丝 + 3 个江面雨点溅圈（控制在 15 个脏区域内，兼顾满屏雨景与高帧率）
        for (int i = 0; i < RAIN_COUNT; i++) {
            double len = 38.0 + rnd.nextDouble() * 20.0;
            Line line = new Line(0, 0, -len * 0.25, len);
            line.setManaged(false);
            double alpha = 0.26 + rnd.nextDouble() * 0.22;
            line.setStroke(Color.rgb(206, 220, 228, alpha));
            line.setStrokeWidth(1.15);
            line.setVisible(false);
            double x0 = ((i + 0.25 + rnd.nextDouble() * 0.5) / RAIN_COUNT) * stageWidth;
            double y0 = rnd.nextDouble() * stageHeight;
            rainDrops.add(new RainDrop(line, x0, y0, 560.0 + rnd.nextDouble() * 240.0, len));
            getChildren().add(line);
        }

        for (int i = 0; i < SPLASH_COUNT; i++) {
            double sx = stageWidth * (0.08 + rnd.nextDouble() * 0.84);
            double sy = stageHeight * (0.71 + rnd.nextDouble() * 0.23);
            Ellipse e = new Ellipse(sx, sy, 6, 2);
            e.setManaged(false);
            e.setFill(null);
            e.setStroke(Color.rgb(216, 210, 197, 0.42));
            e.setStrokeWidth(1.0);
            e.setVisible(false);
            rainSplashes.add(new RainSplash(e, rnd.nextDouble(), 1.15 + rnd.nextDouble() * 0.55, 16.0 + rnd.nextDouble() * 10.0, 0.52));
            getChildren().add(e);
        }

        // 3. 独钓寒江雪：32 片轻雪
        for (int i = 0; i < SNOW_COUNT; i++) {
            double r = 1.3 + rnd.nextDouble() * 1.8;
            double alpha = 0.42 + rnd.nextDouble() * 0.36;
            Circle c = new Circle(r, Color.rgb(235, 238, 240, alpha));
            c.setManaged(false);
            c.setVisible(false);
            snowFlakes.add(new SnowFlake(
                    c,
                    rnd.nextDouble() * stageWidth,
                    rnd.nextDouble() * stageHeight,
                    48.0 + rnd.nextDouble() * 44.0,
                    -16.0 - rnd.nextDouble() * 18.0,
                    14.0 + rnd.nextDouble() * 22.0,
                    0.9 + rnd.nextDouble() * 1.1,
                    rnd.nextDouble() * Math.PI * 2,
                    alpha
            ));
            getChildren().add(c);
        }

        // 4. 月明清夜：左下芦苇松岸旁微弱萤火/露光
        for (int i = 0; i < FIREFLY_COUNT; i++) {
            Circle c = new Circle(1.5 + rnd.nextDouble() * 0.8, Color.rgb(234, 217, 174, 0.72));
            c.setManaged(false);
            c.setVisible(false);
            double fx = stageWidth * (0.05 + rnd.nextDouble() * 0.20);
            double fy = stageHeight * (0.64 + rnd.nextDouble() * 0.16);
            fireflies.add(new FireflyMote(
                    c, fx, fy,
                    10.0 + rnd.nextDouble() * 12.0,
                    6.0 + rnd.nextDouble() * 8.0,
                    rnd.nextDouble() * Math.PI * 2,
                    0.8 + rnd.nextDouble() * 0.9
            ));
            getChildren().add(c);
        }
    }

    private void setImmediateWeather(WeatherType w) {
        this.targetWeather = w;
        this.clearWeight = (w == WeatherType.CLEAR_MOON) ? 1.0 : 0.0;
        this.rainWeight = (w == WeatherType.LIGHT_RAIN) ? 1.0 : 0.0;
        this.snowWeight = (w == WeatherType.SNOWFALL) ? 1.0 : 0.0;
        this.fogWeight = (w == WeatherType.MISTY_FOG) ? 1.0 : 0.0;
    }

    public void setWeatherForPreview(WeatherType weather, double sampleTimeSec) {
        if (!ConfigManager.MODE_INK.equals(mode) || weather == null) {
            return;
        }
        setImmediateWeather(weather);
        updateMistNodes(sampleTimeSec);
        drawWaterShimmers(sampleTimeSec);
        drawBoatCanvas(sampleTimeSec);
        applyWeatherVisuals(sampleTimeSec);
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
                double maxW = Math.ceil(stageWidth * 1.25);
                double maxH = Math.ceil(stageHeight * 1.25);
                Image img = new Image(f.toURI().toString(), maxW, maxH, true, true, false);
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
                double dt = Math.min(0.1, (now - lastTickNano) / 1_000_000_000.0);
                lastTickNano = now;
                double elapsedSec = (now - startNano) / 1_000_000_000.0;

                if (!unlocking) {
                    // 缓动云雾 20Hz 更新（每秒仅漂移 ~14px，视觉顺滑且不和雨雪抢脏区域）
                    if ((now - lastMistNano) >= 50_000_000L) {
                        lastMistNano = now;
                        updateMistNodes(elapsedSec);
                    }

                    if (ConfigManager.MODE_INK.equals(mode)) {
                        stepWeatherTransition(elapsedSec, dt);
                        applyWeatherVisuals(elapsedSec);

                        if ((now - lastLocalCanvasNano) >= 33_000_000L) {
                            lastLocalCanvasNano = now;
                            updateBoatTransform(elapsedSec);
                            if (waterCanvas != null) {
                                drawWaterShimmers(elapsedSec);
                            }
                            if (boatCanvas != null) {
                                drawBoatCanvas(elapsedSec);
                            }
                        }
                    }

                    updateAmbientRipples(now);
                } else {
                    double prog = Math.min(1.0, (now - unlockStartNano) / (UNLOCK_DURATION_SEC * 1_000_000_000.0));
                    fadeAtmosphereDuringUnlock(prog);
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

    private void stepWeatherTransition(double elapsedSec, double dt) {
        if (elapsedSec >= nextWeatherSwitchSec) {
            WeatherType[] all = WeatherType.values();
            WeatherType next = targetWeather;
            while (next == targetWeather) {
                next = all[weatherRnd.nextInt(all.length)];
            }
            targetWeather = next;
            nextWeatherSwitchSec = elapsedSec + 18.0 + weatherRnd.nextDouble() * 8.0;
        }

        double step = dt / WEATHER_BLEND_SEC;
        clearWeight = approach(clearWeight, targetWeather == WeatherType.CLEAR_MOON ? 1.0 : 0.0, step);
        rainWeight = approach(rainWeight, targetWeather == WeatherType.LIGHT_RAIN ? 1.0 : 0.0, step);
        snowWeight = approach(snowWeight, targetWeather == WeatherType.SNOWFALL ? 1.0 : 0.0, step);
        fogWeight = approach(fogWeight, targetWeather == WeatherType.MISTY_FOG ? 1.0 : 0.0, step);
    }

    private double approach(double cur, double target, double maxDelta) {
        if (cur < target) return Math.min(target, cur + maxDelta);
        if (cur > target) return Math.max(target, cur - maxDelta);
        return cur;
    }

    private void applyWeatherVisuals(double t) {
        if (moonVeilView != null) {
            double veilAlpha = 0.72 * fogWeight + 0.45 * rainWeight + 0.30 * snowWeight;
            if (veilAlpha > 0.02) {
                moonVeilView.setVisible(true);
                moonVeilView.setOpacity(veilAlpha);
            } else if (moonVeilView.isVisible()) {
                moonVeilView.setVisible(false);
            }
        }

        double fogExtraAlpha = fogWeight;
        for (MistNode m : fogExtraMistNodes) {
            if (fogExtraAlpha > 0.02) {
                m.view.setVisible(true);
                m.view.setOpacity(m.baseOpacity * fogExtraAlpha);
                double span = stageWidth + m.width * 1.3;
                double rawX = (m.startX + t * m.speed) % span;
                if (rawX < -m.width) rawX += span;
                m.view.setTranslateX(rawX - m.width * 0.15);
                m.view.setTranslateY(Math.sin(t * 0.28 + m.phase) * 9.0);
            } else if (m.view.isVisible()) {
                m.view.setVisible(false);
            }
        }

        boolean showRain = rainWeight > 0.02;
        for (RainDrop rd : rainDrops) {
            if (showRain) {
                if (!rd.line.isVisible()) rd.line.setVisible(true);
                double x = (rd.x0 - t * rd.speed * 0.25) % stageWidth;
                if (x < 0) x += stageWidth;
                double y = (rd.y0 + t * rd.speed) % (stageHeight + rd.length) - rd.length;
                rd.line.setTranslateX(x);
                rd.line.setTranslateY(y);
                rd.line.setOpacity(rainWeight);
            } else if (rd.line.isVisible()) {
                rd.line.setVisible(false);
            }
        }
        for (RainSplash sp : rainSplashes) {
            if (showRain) {
                if (!sp.ellipse.isVisible()) sp.ellipse.setVisible(true);
                double p = (t * sp.speed + sp.phaseOffset) % 1.0;
                double rx = 4.0 + p * sp.maxRx;
                sp.ellipse.setRadiusX(rx);
                sp.ellipse.setRadiusY(rx * 0.28);
                sp.ellipse.setOpacity((1.0 - p) * sp.baseAlpha * rainWeight);
            } else if (sp.ellipse.isVisible()) {
                sp.ellipse.setVisible(false);
            }
        }

        boolean showSnow = snowWeight > 0.02;
        for (SnowFlake sf : snowFlakes) {
            if (showSnow) {
                if (!sf.circle.isVisible()) sf.circle.setVisible(true);
                double x = (sf.x0 + t * sf.vx + Math.sin(t * sf.swayFreq + sf.phase) * sf.swayAmp) % stageWidth;
                if (x < 0) x += stageWidth;
                double y = (sf.y0 + t * sf.vy) % (stageHeight + 12.0) - 6.0;
                sf.circle.setTranslateX(x);
                sf.circle.setTranslateY(y);
                sf.circle.setOpacity(snowWeight);
            } else if (sf.circle.isVisible()) {
                sf.circle.setVisible(false);
            }
        }

        boolean showClear = clearWeight > 0.02;
        for (FireflyMote fm : fireflies) {
            if (showClear) {
                if (!fm.circle.isVisible()) fm.circle.setVisible(true);
                double fx = fm.baseX + Math.sin(t * fm.speed + fm.phase) * fm.driftAmpX;
                double fy = fm.baseY + Math.cos(t * fm.speed * 0.8 + fm.phase) * fm.driftAmpY;
                fm.circle.setTranslateX(fx);
                fm.circle.setTranslateY(fy);
                double twinkle = 0.28 + 0.72 * (0.5 + 0.5 * Math.sin(t * 2.1 + fm.phase * 1.7));
                fm.circle.setOpacity(twinkle * clearWeight);
            } else if (fm.circle.isVisible()) {
                fm.circle.setVisible(false);
            }
        }
    }

    private void updateBoatTransform(double t) {
        if (boatView == null) return;
        double waveAmp = 1.0 + 0.45 * rainWeight - 0.30 * fogWeight - 0.15 * snowWeight;
        double bobY = Math.sin(t * 0.95) * 3.0 * waveAmp;
        double tiltDeg = Math.sin(t * 0.72) * 1.35 * waveAmp;
        boatView.setTranslateY(bobY);
        boatView.setRotate(tiltDeg);
    }

    private void drawBoatCanvas(double t) {
        if (boatCanvas == null) return;
        GraphicsContext gc = boatCanvas.getGraphicsContext2D();
        double cw = boatCanvas.getWidth();
        double ch = boatCanvas.getHeight();
        gc.clearRect(0, 0, cw, ch);

        double waveAmp = 1.0 + 0.45 * rainWeight - 0.30 * fogWeight - 0.15 * snowWeight;
        double bobY = Math.sin(t * 0.95) * 3.0 * waveAmp;

        // 1. 船底暗墨倒影与船首暖灯水影（局部区域）
        double waterlineY = 113.0 + bobY * 0.4;
        gc.setLineCap(StrokeLineCap.ROUND);
        for (int i = 0; i < 6; i++) {
            double ry = waterlineY + 4 + i * 5.2;
            double halfSpan = 62.0 - i * 6.5;
            double sway = Math.sin(t * 1.3 + i * 0.9) * 5.0;
            gc.setGlobalAlpha(0.32 - i * 0.04);
            gc.setStroke(Color.web("#060A0E"));
            gc.setLineWidth(2.6);
            gc.strokeLine(245 + sway - halfSpan, ry, 245 + sway + halfSpan, ry);
        }

        // 渔火暖灯水上倒影（位于船首左下方 x=159）
        double lanternX = 159.0;
        for (int i = 0; i < 6; i++) {
            double ry = waterlineY + 3 + i * 6.0;
            double w = 13.0 - i * 1.3 + Math.sin(t * 2.2 + i) * 2.5;
            double sway = Math.sin(t * 1.7 + i * 1.1) * 4.5;
            gc.setGlobalAlpha((0.36 - i * 0.05) * (0.85 + 0.15 * Math.sin(t * 2.8 + i)));
            gc.setStroke(Color.web("#D98C4A"));
            gc.setLineWidth(1.6);
            gc.strokeLine(lanternX + sway - w * 0.5, ry, lanternX + sway + w * 0.5, ry);
        }

        // 2. 鱼咬钩周期与竹竿、钓丝、浮漂联动（每 6.5s 一次轻啄咬钩）
        double cycle = t % 6.5;
        double biteDip = 0.0;
        double biteRippleProgress = -1.0;
        if (cycle >= 4.4 && cycle <= 6.2) {
            double local = cycle - 4.4; // 0..1.8s
            biteRippleProgress = local / 1.8;
            if (local < 0.75) {
                biteDip = Math.max(0.0, Math.sin((local / 0.75) * Math.PI * 2.0)) * 4.2;
            }
        }

        double handX = 213.0;
        double handY = 86.0 + bobY;
        double tipX = 104.0;
        double tipY = 48.0 + bobY * 0.75 + biteDip * 1.4;

        // 细长弧形竹钓竿
        gc.setGlobalAlpha(0.92);
        gc.setStroke(Color.web("#141E26"));
        gc.setLineWidth(2.2);
        gc.beginPath();
        gc.moveTo(handX, handY);
        gc.quadraticCurveTo(164, 58 + bobY * 0.85, tipX, tipY);
        gc.stroke();

        gc.setGlobalAlpha(0.36);
        gc.setStroke(Color.web("#9FB4BE"));
        gc.setLineWidth(0.9);
        gc.beginPath();
        gc.moveTo(handX - 4, handY - 2);
        gc.quadraticCurveTo(164, 57 + bobY * 0.85, tipX, tipY);
        gc.stroke();

        // 柔细钓丝与浮漂
        double floatX = 98.0;
        double floatY = waterlineY + 1.0 + Math.sin(t * 1.6) * 0.9 + biteDip;
        gc.setGlobalAlpha(0.42);
        gc.setStroke(Color.web("#D8D2C5"));
        gc.setLineWidth(0.85);
        gc.beginPath();
        gc.moveTo(tipX, tipY);
        gc.quadraticCurveTo(99, (tipY + floatY) * 0.5 + 3.0, floatX, floatY);
        gc.stroke();

        // 浮漂小点
        gc.setGlobalAlpha(0.88);
        gc.setFill(Color.web("#D98C4A"));
        gc.fillOval(floatX - 1.8, floatY - 3.2, 3.6, 5.4);

        // 3. 浮漂水波涟漪（咬钩时两重波纹荡开，平时轻缓呼吸）
        if (biteRippleProgress >= 0.0) {
            for (int rIdx = 0; rIdx < 2; rIdx++) {
                double d = rIdx * 0.18;
                if (biteRippleProgress <= d) continue;
                double rp = (biteRippleProgress - d) / (1.0 - d);
                double eased = 1.0 - Math.pow(1.0 - rp, 2.0);
                double rx = 6.0 + eased * 44.0;
                double ry = rx * 0.28;
                gc.setGlobalAlpha((1.0 - rp) * 0.52);
                gc.setStroke(Color.web("#D8D2C5"));
                gc.setLineWidth(1.2);
                gc.strokeOval(floatX - rx, waterlineY + 1.5 - ry, rx * 2, ry * 2);
            }
        } else {
            double quietP = (t * 0.45) % 1.0;
            double rx = 5.0 + quietP * 20.0;
            double ry = rx * 0.28;
            gc.setGlobalAlpha((1.0 - quietP) * 0.24);
            gc.setStroke(Color.web("#90B6BF"));
            gc.setLineWidth(1.0);
            gc.strokeOval(floatX - rx, waterlineY + 1.5 - ry, rx * 2, ry * 2);
        }

        gc.setGlobalAlpha(1.0);
    }

    private void updateMistNodes(double t) {
        double fogBoost = ConfigManager.MODE_INK.equals(mode) ? (1.0 + 0.35 * fogWeight) : 1.0;
        for (MistNode m : mistNodes) {
            double span = stageWidth + m.width * 1.4;
            double rawX = (m.startX + t * m.speed) % span;
            if (rawX < -m.width) rawX += span;
            m.view.setTranslateX(rawX - m.width * 0.2);
            m.view.setTranslateY(Math.sin(t * 0.35 + m.phase) * 7.0);
            m.view.setOpacity(Math.min(1.0, m.baseOpacity * fogBoost));
        }
    }

    private void drawWaterShimmers(double t) {
        GraphicsContext gc = waterCanvas.getGraphicsContext2D();
        double cw = waterCanvas.getWidth();
        double ch = waterCanvas.getHeight();
        gc.clearRect(0, 0, cw, ch);
        gc.setLineCap(StrokeLineCap.ROUND);

        double fogDim = Math.max(0.28, 1.0 - 0.65 * fogWeight - 0.28 * rainWeight);
        for (WaterShimmer ws : waterShimmers) {
            double swayX = Math.sin(t * ws.speed + ws.phase) * 24.0;
            double wLen = ws.width * (0.75 + 0.25 * Math.cos(t * ws.speed * 0.8 + ws.phase));
            double a = ws.alpha * fogDim * (0.55 + 0.45 * Math.sin(t * 1.1 + ws.phase));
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

        for (AmbientSlot slot : ambientSlots) {
            slot.active = false;
            slot.outer.setVisible(false);
            slot.inner.setVisible(false);
        }

        if (timer == null) {
            startAnimation();
        }
    }

    private void fadeAtmosphereDuringUnlock(double prog) {
        double fade = Math.max(0.0, 1.0 - Math.min(1.0, prog / 0.36));
        if (boatView != null) boatView.setOpacity(fade);
        if (boatCanvas != null) boatCanvas.setOpacity(fade);
        if (waterCanvas != null) waterCanvas.setOpacity(fade);
        if (moonVeilView != null && moonVeilView.isVisible()) moonVeilView.setVisible(false);
        for (MistNode m : fogExtraMistNodes) {
            if (m.view.isVisible()) m.view.setVisible(false);
        }
        for (RainDrop rd : rainDrops) {
            if (rd.line.isVisible()) rd.line.setVisible(false);
        }
        for (RainSplash sp : rainSplashes) {
            if (sp.ellipse.isVisible()) sp.ellipse.setVisible(false);
        }
        for (SnowFlake sf : snowFlakes) {
            if (sf.circle.isVisible()) sf.circle.setVisible(false);
        }
        for (FireflyMote fm : fireflies) {
            if (fm.circle.isVisible()) fm.circle.setVisible(false);
        }
    }

    public void renderUnlockPreviewFrame(double stageOriginX, double stageOriginY, double progress) {
        this.unlockOriginX = stageOriginX;
        this.unlockOriginY = stageOriginY;
        updateUnlockRipples(Math.max(0.0, Math.min(1.0, progress)));
    }

    private void updateUnlockRipples(double unlockProg) {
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
