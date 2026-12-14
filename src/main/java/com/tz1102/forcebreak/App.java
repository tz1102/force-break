package com.tz1102.forcebreak;

import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.geometry.VPos;
import javafx.scene.CacheHint;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Arc;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.Circle;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.stage.FileChooser;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.awt.AWTException;
import java.awt.BasicStroke;
import java.awt.FontMetrics;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.image.BaseMultiResolutionImage;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;

public class App extends Application {

    private static final double PANEL_WIDTH = 460.0;
    private static final double PANEL_HEIGHT = 660.0;

    private CountdownManager countdownManager;
    private WarningPopup warningPopup;
    private ConfigManager configManager;

    private Stage primaryStage;
    private VBox rootBox;
    private Label timeDisplayLabel;
    private Label statusLabel;
    private ImageView heroMistView;
    private Arc heroProgressArc;
    private Circle heroOuterHalo;
    private AnimationTimer heroTimer;
    private boolean draggingWindow = false;

    private TextField workDurationInput;
    private ToggleButton inkModeBtn;
    private ToggleButton imageModeBtn;
    private Label row2Label;
    private GridPane themeRowControls;
    private Button selectImageBtn;
    private Label selectedImageLabel;
    private HBox imageRowControls;
    private TextField lockMessageInput;
    private CheckBox autoStartCheckbox;

    private TrayIcon trayIcon;
    private volatile String lastTrayKey = "";
    private SingleInstanceGuard instanceGuard;
    private boolean trayAvailable = false;
    private boolean compactLayout = false;
    private double panelHeight = PANEL_HEIGHT;

    private static volatile List<Image> cachedStageIcons;
    private static volatile Image cachedBrandIcon48;

    private String customImagePath = "";
    private String lockMode = ConfigManager.MODE_INK;
    private SceneTheme selectedTheme = SceneTheme.RANDOM;
    private int workMinutes = 60;
    private int currentTotalSeconds = 3600;
    private int cycleTotalSeconds = 3600;

    private double dragOffsetX = 0;
    private double dragOffsetY = 0;

    @Override
    public void start(Stage stage) {
        this.primaryStage = stage;
        Platform.setImplicitExit(false);

        instanceGuard = SingleInstanceGuard.tryAcquireDefault(() -> Platform.runLater(this::restorePanelFromTray));
        if (instanceGuard == null) {
            Platform.exit();
            System.exit(0);
            return;
        }
        CompletableFuture.runAsync(AutoStartUtil::syncAutoStartPathIfNeeded);

        Rectangle2D visualBounds = Screen.getPrimary().getVisualBounds();
        compactLayout = visualBounds.getHeight() < PANEL_HEIGHT + 20.0;
        panelHeight = compactLayout ? Math.min(PANEL_HEIGHT, Math.max(548.0, visualBounds.getHeight() - 12.0)) : PANEL_HEIGHT;

        configManager = new ConfigManager();
        workMinutes = configManager.getWorkMinutes();
        customImagePath = configManager.getImagePath();
        lockMode = configManager.getLockMode();
        selectedTheme = SceneTheme.fromId(configManager.getSceneTheme());
        String savedMessage = configManager.getMessage();
        currentTotalSeconds = workMinutes * 60;
        cycleTotalSeconds = currentTotalSeconds;

        countdownManager = new CountdownManager(new CountdownManager.CountdownListener() {
            @Override
            public void onTick(int remainingSeconds) {
                updateTimeDisplay(remainingSeconds);
            }

            @Override
            public void onShowWarning(long sessionId, int remainingSeconds) {
                showWarningPopup(sessionId, remainingSeconds);
            }

            @Override
            public void onUpdateWarning(long sessionId, int remainingSeconds) {
                updateWarningPopupTime(sessionId, remainingSeconds);
            }

            @Override
            public void onDismissWarning() {
                dismissWarningPopup();
            }

            @Override
            public void onLockScreen() {
                triggerLockScreen();
            }
        });
        warningPopup = new WarningPopup(
                sid -> countdownManager.addDelay(15, sid),
                () -> System.out.println("用户忽略了弹窗")
        );

        primaryStage.initStyle(StageStyle.UNDECORATED);
        primaryStage.setTitle("ForceBreak - 夜墨护眼");
        primaryStage.setResizable(false);

        // ================= 1. 自定义暗色标题栏 =================
        HBox headerBar = buildHeaderBar();

        // ================= 2. 顶部夜墨计时钟表区 =================
        StackPane heroPane = buildHeroTimepiece();

        // ================= 3. 中央设置表单面板 =================
        VBox formPanel = buildSettingsForm(savedMessage);

        // ================= 4. 底部朱砂主操作按钮 =================
        Button saveBtn = new Button("保存并重新计时");
        saveBtn.getStyleClass().add("ink-btn-cinnabar");
        saveBtn.setMaxWidth(Double.MAX_VALUE);
        saveBtn.setPrefHeight(42);
        saveBtn.setOnAction(e -> applySettings());

        VBox bottomBox = new VBox(saveBtn);
        bottomBox.setPadding(compactLayout ? new Insets(10, 22, 14, 22) : new Insets(16, 22, 22, 22));

        Region flexGap = new Region();
        VBox.setVgrow(flexGap, Priority.ALWAYS);

        rootBox = new VBox(headerBar, heroPane, formPanel, flexGap, bottomBox);
        rootBox.getStyleClass().add("ink-window");
        rootBox.setPrefSize(PANEL_WIDTH, panelHeight);

        Scene scene = new Scene(rootBox, PANEL_WIDTH, panelHeight, Color.web("#0E1318"));
        try {
            scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource("/application.css")).toExternalForm());
        } catch (Exception e) {
            System.out.println("样式表加载失败：" + e.getMessage());
        }
        primaryStage.setScene(scene);

        primaryStage.setOnCloseRequest(event -> {
            event.consume();
            hidePanelQuietly();
        });

        // 仅在主界面可见时运行顶部微光动画，隐藏时零开销
        primaryStage.showingProperty().addListener((obs, wasShowing, isShowing) -> {
            if (isShowing) {
                rootBox.setOpacity(1.0);
                startHeroAnimation();
            } else {
                stopHeroAnimation();
            }
        });

        installStageIcon(primaryStage);
        initSystemTray(primaryStage);

        double initX = visualBounds.getMinX() + Math.max(0.0, (visualBounds.getWidth() - PANEL_WIDTH) * 0.5);
        double initY = visualBounds.getMinY() + Math.max(4.0, (visualBounds.getHeight() - panelHeight) * 0.5);
        primaryStage.setX(initX);
        primaryStage.setY(initY);

        boolean silentLaunch = getParameters().getRaw().contains("--silent");
        if (!silentLaunch || !trayAvailable) {
            primaryStage.show();
            startHeroAnimation();
        }

        updateTimeDisplay(workMinutes * 60);
        countdownManager.startCountdown(workMinutes);
    }

    private HBox buildHeaderBar() {
        javafx.scene.Node headerBrandIcon = createBrandIconView(22.0);
        if (headerBrandIcon == null) {
            Label miniSeal = new Label("息");
            miniSeal.setPrefSize(22, 22);
            miniSeal.setMinSize(22, 22);
            miniSeal.setMaxSize(22, 22);
            miniSeal.setAlignment(Pos.CENTER);
            miniSeal.setStyle(
                    "-fx-background-color: #C04231;" +
                    "-fx-background-radius: 4;" +
                    "-fx-border-color: rgba(247, 241, 229, 0.35);" +
                    "-fx-border-width: 1;" +
                    "-fx-border-radius: 4;" +
                    "-fx-font-family: 'KaiTi', 'FangSong', serif;" +
                    "-fx-font-size: 11px;" +
                    "-fx-text-fill: #F7F1E5;"
            );
            headerBrandIcon = miniSeal;
        }

        Label brandTitle = new Label("ForceBreak");
        brandTitle.getStyleClass().add("ink-brand-title");

        Label dotSep = new Label("·");
        dotSep.setStyle("-fx-text-fill: #4A5A68; -fx-font-size: 12px;");

        Label brandSub = new Label("夜墨护眼");
        brandSub.getStyleClass().add("ink-brand-subtitle");

        HBox leftBrand = new HBox(8, headerBrandIcon, brandTitle, dotSep, brandSub);
        leftBrand.setAlignment(Pos.CENTER_LEFT);

        Region dragSpacer = new Region();
        HBox.setHgrow(dragSpacer, Priority.ALWAYS);

        Button minBtn = createChromeIconButton("M0,5 L10,5", false, "最小化");
        minBtn.setOnAction(e -> primaryStage.setIconified(true));

        Button closeBtn = createChromeIconButton("M1,1 L9,9 M9,1 L1,9", true, "收起至系统托盘");
        closeBtn.setOnAction(e -> hidePanelQuietly());

        HBox header = new HBox(4, leftBrand, dragSpacer, minBtn, closeBtn);
        header.getStyleClass().add("ink-header");
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPrefHeight(42);
        header.setMinHeight(42);
        header.setPadding(new Insets(0, 10, 0, 16));

        header.setOnMousePressed(e -> {
            draggingWindow = true;
            dragOffsetX = e.getScreenX() - primaryStage.getX();
            dragOffsetY = e.getScreenY() - primaryStage.getY();
        });
        header.setOnMouseDragged(e -> {
            double rawX = e.getScreenX() - dragOffsetX;
            double rawY = e.getScreenY() - dragOffsetY;
            double[] clamped = clampWindowPosition(rawX, rawY);
            primaryStage.setX(clamped[0]);
            primaryStage.setY(clamped[1]);
        });
        header.setOnMouseReleased(e -> draggingWindow = false);

        return header;
    }

    private Button createChromeIconButton(String svgPathData, boolean isClose, String tooltipText) {
        SVGPath icon = new SVGPath();
        icon.setContent(svgPathData);
        icon.setStroke(Color.web("#8695A0"));
        icon.setStrokeWidth(1.4);
        icon.setFill(Color.TRANSPARENT);
        icon.setStrokeLineCap(StrokeLineCap.ROUND);

        Button btn = new Button();
        btn.setGraphic(icon);
        btn.getStyleClass().add(isClose ? "ink-win-btn-close" : "ink-win-btn");
        btn.setPrefSize(30, 26);
        btn.setTooltip(new Tooltip(tooltipText));
        btn.setOnMouseEntered(e -> icon.setStroke(Color.web(isClose ? "#F5E6D8" : "#EAE4D7")));
        btn.setOnMouseExited(e -> icon.setStroke(Color.web("#8695A0")));
        return btn;
    }

    private StackPane buildHeroTimepiece() {
        double heroW = PANEL_WIDTH - 2;
        double heroH = compactLayout ? 130.0 : 184.0;

        // 静态夜空远山底图离线单次烘焙并缓存
        ImageView heroBackdropView = new ImageView(bakeHeroBackdrop(heroW, heroH));
        heroBackdropView.setCache(true);
        heroBackdropView.setCacheHint(CacheHint.SPEED);

        heroMistView = new ImageView(bakeHeroMistSprite());
        heroMistView.setManaged(false);
        heroMistView.setOpacity(0.75);
        heroMistView.setCache(true);
        heroMistView.setCacheHint(CacheHint.SPEED);
        heroMistView.relocate(0, heroH * 0.46);

        double cx = heroW * 0.5;
        double cy = heroH * 0.47;
        double r = compactLayout ? 50.0 : 74.0;

        Circle trackRing = new Circle(cx, cy, r);
        trackRing.setManaged(false);
        trackRing.setFill(null);
        trackRing.setStroke(Color.rgb(42, 54, 66, 0.75));
        trackRing.setStrokeWidth(1.5);

        heroProgressArc = new Arc(cx, cy, r, r, 90, -360.0);
        heroProgressArc.setManaged(false);
        heroProgressArc.setFill(null);
        heroProgressArc.setType(ArcType.OPEN);
        heroProgressArc.setStroke(Color.web("#5B8783"));
        heroProgressArc.setStrokeWidth(2.6);
        heroProgressArc.setStrokeLineCap(StrokeLineCap.ROUND);

        heroOuterHalo = new Circle(cx, cy, r + 8.0);
        heroOuterHalo.setManaged(false);
        heroOuterHalo.setFill(null);
        heroOuterHalo.setStroke(Color.rgb(91, 135, 131, 0.14));
        heroOuterHalo.setStrokeWidth(1.0);

        timeDisplayLabel = new Label("00:00");
        timeDisplayLabel.getStyleClass().add("ink-time-display");

        statusLabel = new Label("专注计时中");
        statusLabel.getStyleClass().add("ink-status-label");

        VBox centerBox = new VBox(3, timeDisplayLabel, statusLabel);
        centerBox.setAlignment(Pos.CENTER);
        centerBox.setPadding(new Insets(0, 0, 10, 0));

        StackPane hero = new StackPane(heroBackdropView, heroMistView, trackRing, heroProgressArc, heroOuterHalo, centerBox);
        hero.setPrefSize(heroW, heroH);
        hero.setMinHeight(heroH);
        hero.setMaxHeight(heroH);
        return hero;
    }

    private WritableImage bakeHeroBackdrop(double w, double h) {
        Canvas c = new Canvas(w, h);
        GraphicsContext gc = c.getGraphicsContext2D();
        LinearGradient bg = new LinearGradient(
                0, 0, 0, 1, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.web("#0E1318")),
                new Stop(1.0, Color.web("#121A22"))
        );
        gc.setFill(bg);
        gc.fillRect(0, 0, w, h);

        gc.setFill(Color.rgb(25, 38, 48, 0.55));
        gc.beginPath();
        gc.moveTo(0, h);
        gc.lineTo(0, h * 0.72);
        gc.bezierCurveTo(w * 0.22, h * 0.52, w * 0.42, h * 0.78, w * 0.65, h * 0.64);
        gc.bezierCurveTo(w * 0.80, h * 0.54, w * 0.90, h * 0.68, w, h * 0.60);
        gc.lineTo(w, h);
        gc.closePath();
        gc.fill();

        WritableImage out = new WritableImage((int) w, (int) h);
        c.snapshot(null, out);
        return out;
    }

    private VBox buildSettingsForm(String savedMessage) {
        GridPane grid = new GridPane();
        grid.setHgap(14);
        grid.setVgap(compactLayout ? 8 : 12);

        ColumnConstraints labelCol = new ColumnConstraints();
        labelCol.setMinWidth(68);
        labelCol.setPrefWidth(68);

        ColumnConstraints fieldCol = new ColumnConstraints();
        fieldCol.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(labelCol, fieldCol);

        // 1. 专注时长
        workDurationInput = new TextField(String.valueOf(workMinutes));
        workDurationInput.getStyleClass().add("ink-input");
        HBox.setHgrow(workDurationInput, Priority.ALWAYS);

        Label minUnit = new Label("分钟");
        minUnit.getStyleClass().add("ink-unit-label");
        HBox durationBox = new HBox(10, workDurationInput, minUnit);
        durationBox.setAlignment(Pos.CENTER_LEFT);

        // 2. 锁屏方式（动态意境画卷 vs 自定义配图）
        ToggleGroup modeGroup = new ToggleGroup();
        inkModeBtn = new ToggleButton("动态意境画卷");
        inkModeBtn.setToggleGroup(modeGroup);
        inkModeBtn.getStyleClass().add("ink-segment-btn");
        inkModeBtn.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(inkModeBtn, Priority.ALWAYS);

        imageModeBtn = new ToggleButton("自定义图/视频");
        imageModeBtn.setToggleGroup(modeGroup);
        imageModeBtn.getStyleClass().add("ink-segment-btn");
        imageModeBtn.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(imageModeBtn, Priority.ALWAYS);

        if (ConfigManager.MODE_IMAGE.equals(lockMode)) {
            imageModeBtn.setSelected(true);
        } else {
            inkModeBtn.setSelected(true);
        }

        modeGroup.selectedToggleProperty().addListener((obs, oldT, newT) -> {
            if (newT == null) {
                if (oldT != null) oldT.setSelected(true);
                return;
            }
            lockMode = (newT == imageModeBtn) ? ConfigManager.MODE_IMAGE : ConfigManager.MODE_INK;
            updateImageRowVisualState();
        });

        HBox modeSegment = new HBox(4, inkModeBtn, imageModeBtn);
        modeSegment.getStyleClass().add("ink-segment-group");
        modeSegment.setMaxWidth(Double.MAX_VALUE);

        // 3A. 画卷主题选择区（3x3 等宽矩阵 + 右上角一键预览）
        ToggleGroup themeGroup = new ToggleGroup();
        ToggleButton randomBtn = createThemeChip(SceneTheme.RANDOM, themeGroup);
        ToggleButton inkRiverBtn = createThemeChip(SceneTheme.INK_RIVER, themeGroup);
        ToggleButton fireflyBtn = createThemeChip(SceneTheme.ANIME_FIREFLY, themeGroup);
        ToggleButton rainBtn = createThemeChip(SceneTheme.ANIME_RAIN, themeGroup);
        ToggleButton starseaBtn = createThemeChip(SceneTheme.ANIME_STARSEA, themeGroup);
        ToggleButton snowBtn = createThemeChip(SceneTheme.ANIME_SNOW, themeGroup);
        ToggleButton onsenBtn = createThemeChip(SceneTheme.ANIME_ONSEN, themeGroup);
        ToggleButton lanternBtn = createThemeChip(SceneTheme.ANIME_LANTERN, themeGroup);

        Button previewThemeBtn = new Button("预览");
        previewThemeBtn.getStyleClass().add("ink-btn-preview");
        previewThemeBtn.setMaxWidth(Double.MAX_VALUE);
        previewThemeBtn.setTooltip(new Tooltip("立即预览当前画卷锁屏效果（不影响后台倒计时）"));
        previewThemeBtn.setOnAction(e -> previewLockScreen());

        themeRowControls = new GridPane();
        themeRowControls.setHgap(6);
        themeRowControls.setVgap(6);
        for (int col = 0; col < 3; col++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(33.3333);
            cc.setHgrow(Priority.ALWAYS);
            cc.setFillWidth(true);
            themeRowControls.getColumnConstraints().add(cc);
        }
        GridPane.setHgrow(previewThemeBtn, Priority.ALWAYS);
        GridPane.setFillWidth(previewThemeBtn, true);

        themeRowControls.add(randomBtn, 0, 0);
        themeRowControls.add(inkRiverBtn, 1, 0);
        themeRowControls.add(previewThemeBtn, 2, 0);
        themeRowControls.add(fireflyBtn, 0, 1);
        themeRowControls.add(rainBtn, 1, 1);
        themeRowControls.add(starseaBtn, 2, 1);
        themeRowControls.add(snowBtn, 0, 2);
        themeRowControls.add(onsenBtn, 1, 2);
        themeRowControls.add(lanternBtn, 2, 2);

        themeGroup.selectedToggleProperty().addListener((obs, oldT, newT) -> {
            if (newT == null) {
                if (oldT != null) oldT.setSelected(true);
                return;
            }
            Object ud = newT.getUserData();
            if (ud instanceof SceneTheme st) {
                selectedTheme = st;
                refreshStatusSubtitle();
            }
        });

        // 3B. 自定义配图 / 视频选择区 + 预览
        selectImageBtn = new Button("选择文件");
        selectImageBtn.getStyleClass().add("ink-btn-secondary");
        selectImageBtn.setMinWidth(Region.USE_PREF_SIZE);

        String imageLabelText = (customImagePath == null || customImagePath.isEmpty())
                ? "未选择文件"
                : new File(customImagePath).getName();
        selectedImageLabel = new Label(imageLabelText);
        selectedImageLabel.getStyleClass().add("ink-file-name");
        selectedImageLabel.setMaxWidth(Double.MAX_VALUE);
        selectedImageLabel.setMinWidth(0);
        selectedImageLabel.setTextOverrun(OverrunStyle.ELLIPSIS);
        HBox.setHgrow(selectedImageLabel, Priority.ALWAYS);

        selectImageBtn.setOnAction(e -> {
            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("选择锁屏显示的图片或视频");
            fileChooser.getExtensionFilters().addAll(
                    new FileChooser.ExtensionFilter("图片与视频文件", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.mp4", "*.m4v"),
                    new FileChooser.ExtensionFilter("视频文件", "*.mp4", "*.m4v"),
                    new FileChooser.ExtensionFilter("图片文件", "*.png", "*.jpg", "*.jpeg", "*.gif")
            );
            File selectedFile = fileChooser.showOpenDialog(primaryStage);
            if (selectedFile != null) {
                customImagePath = selectedFile.getAbsolutePath();
                selectedImageLabel.setText(selectedFile.getName());
                imageModeBtn.setSelected(true);
                refreshStatusSubtitle();
            }
        });

        Button previewImgBtn = new Button("预览");
        previewImgBtn.getStyleClass().add("ink-btn-preview");
        previewImgBtn.setMinWidth(56);
        previewImgBtn.setTooltip(new Tooltip("预览当前自定义图片或视频锁屏效果"));
        previewImgBtn.setOnAction(e -> previewLockScreen());

        imageRowControls = new HBox(8, selectImageBtn, selectedImageLabel, previewImgBtn);
        imageRowControls.setAlignment(Pos.CENTER_LEFT);

        StackPane row2Stack = new StackPane(themeRowControls, imageRowControls);
        row2Stack.setAlignment(Pos.CENTER_LEFT);
        row2Label = createFieldLabel("画卷主题");
        updateImageRowVisualState();

        // 4. 锁屏寄语
        lockMessageInput = new TextField(savedMessage);
        lockMessageInput.setPromptText("留空则仅展示动态意境画卷");
        lockMessageInput.getStyleClass().add("ink-input");

        // 5. 开机自启
        autoStartCheckbox = new CheckBox("随 Windows 开机自动静默运行");
        autoStartCheckbox.getStyleClass().add("ink-checkbox");
        autoStartCheckbox.setSelected(AutoStartUtil.isAutoStartEnabled());

        grid.add(createFieldLabel("专注时长"), 0, 0);
        grid.add(durationBox, 1, 0);
        grid.add(createFieldLabel("锁屏方式"), 0, 1);
        grid.add(modeSegment, 1, 1);
        grid.add(row2Label, 0, 2);
        grid.add(row2Stack, 1, 2);
        grid.add(createFieldLabel("锁屏寄语"), 0, 3);
        grid.add(lockMessageInput, 1, 3);
        grid.add(createFieldLabel("开机启动"), 0, 4);
        grid.add(autoStartCheckbox, 1, 4);

        VBox formPanel = new VBox(grid);
        formPanel.getStyleClass().add("ink-form-panel");
        formPanel.setPadding(compactLayout ? new Insets(10, 18, 10, 18) : new Insets(16, 20, 16, 20));
        VBox.setMargin(formPanel, new Insets(4, 22, 0, 22));
        return formPanel;
    }

    private ToggleButton createThemeChip(SceneTheme theme, ToggleGroup group) {
        ToggleButton btn = new ToggleButton(theme.getDisplayName());
        btn.setToggleGroup(group);
        btn.setUserData(theme);
        btn.getStyleClass().add("ink-theme-chip");
        btn.setMaxWidth(Double.MAX_VALUE);
        GridPane.setHgrow(btn, Priority.ALWAYS);
        GridPane.setFillWidth(btn, true);
        if (theme == selectedTheme) {
            btn.setSelected(true);
        }
        return btn;
    }

    private Label createFieldLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("ink-field-label");
        return l;
    }

    private void updateImageRowVisualState() {
        boolean isImageMode = ConfigManager.MODE_IMAGE.equals(lockMode);
        if (themeRowControls != null) {
            themeRowControls.setVisible(!isImageMode);
            themeRowControls.setManaged(!isImageMode);
        }
        if (imageRowControls != null) {
            imageRowControls.setVisible(isImageMode);
            imageRowControls.setManaged(isImageMode);
        }
        if (row2Label != null) {
            row2Label.setText(isImageMode ? "锁屏媒体" : "画卷主题");
            GridPane.setValignment(row2Label, isImageMode ? VPos.CENTER : VPos.TOP);
            GridPane.setMargin(row2Label, isImageMode ? Insets.EMPTY : new Insets(5, 0, 0, 0));
        }
        refreshStatusSubtitle();
    }

    private void refreshStatusSubtitle() {
        if (statusLabel == null || currentTotalSeconds <= 60) {
            return;
        }
        statusLabel.setText(ConfigManager.MODE_IMAGE.equals(lockMode)
                ? (SceneMediaResolver.isVideoFilePath(customImagePath) ? "专注计时 · 视频壁纸" : "专注计时 · 配图模式")
                : "专注计时 · " + selectedTheme.getDisplayName());
        statusLabel.setStyle("-fx-text-fill: #9CA8B2;");
    }

    static ImageView createBrandIconView(double size) {
        Image icon48 = getCachedBrandIcon48();
        if (icon48 != null) {
            ImageView iv = new ImageView(icon48);
            iv.setFitWidth(size);
            iv.setFitHeight(size);
            iv.setPreserveRatio(true);
            iv.setSmooth(true);
            return iv;
        }
        return null;
    }

    private static Image getCachedBrandIcon48() {
        Image cached = cachedBrandIcon48;
        if (cached != null && !cached.isError()) {
            return cached;
        }
        try (InputStream is = App.class.getResourceAsStream("/icons/icon-48.png")) {
            if (is != null) {
                Image img = new Image(is);
                if (!img.isError()) {
                    cachedBrandIcon48 = img;
                    return img;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    static void installStageIcon(Stage stage) {
        List<Image> icons = getCachedStageIcons();
        if (!icons.isEmpty()) {
            stage.getIcons().addAll(icons);
        }
    }

    private static List<Image> getCachedStageIcons() {
        List<Image> existing = cachedStageIcons;
        if (existing != null && !existing.isEmpty()) {
            return existing;
        }
        List<Image> loaded = new ArrayList<>();
        int[] sizes = {16, 24, 32, 48, 64, 128, 256};
        for (int s : sizes) {
            try (InputStream is = App.class.getResourceAsStream("/icons/icon-" + s + ".png")) {
                if (is != null) {
                    Image img = new Image(is);
                    if (!img.isError()) {
                        loaded.add(img);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (loaded.isEmpty()) {
            try (InputStream is = App.class.getResourceAsStream("/icon.png")) {
                if (is != null) {
                    Image img = new Image(is);
                    if (!img.isError()) {
                        loaded.add(img);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (loaded.isEmpty()) {
            // 回退：绘制朱砂印章「息」作为窗口任务栏图标
            int s = 32;
            Canvas c = new Canvas(s, s);
            GraphicsContext gc = c.getGraphicsContext2D();
            gc.setFill(Color.web("#C04231"));
            gc.fillRoundRect(1, 1, s - 2, s - 2, 6, 6);
            gc.setStroke(Color.rgb(247, 241, 229, 0.45));
            gc.setLineWidth(1.2);
            gc.strokeRoundRect(4, 4, s - 8, s - 8, 3, 3);
            gc.setFill(Color.web("#F7F1E5"));
            gc.setFont(javafx.scene.text.Font.font("KaiTi", 18));
            gc.fillText("息", 7, 23);
            WritableImage img = new WritableImage(s, s);
            javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
            sp.setFill(Color.TRANSPARENT);
            c.snapshot(sp, img);
            loaded.add(img);
        }
        List<Image> immutable = List.copyOf(loaded);
        cachedStageIcons = immutable;
        return immutable;
    }

    private java.awt.Image loadStaticTrayIconImage() {
        int[] traySizes = {16, 24, 32, 48, 64};
        List<java.awt.Image> variants = new ArrayList<>();
        for (int s : traySizes) {
            try (InputStream is = getClass().getResourceAsStream("/icons/icon-" + s + ".png")) {
                if (is != null) {
                    BufferedImage bi = ImageIO.read(is);
                    if (bi != null) {
                        variants.add(bi);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (!variants.isEmpty()) {
            return new BaseMultiResolutionImage(variants.toArray(new java.awt.Image[0]));
        }
        return buildDynamicTrayImage("--", false);
    }

    static java.awt.Image buildDynamicTrayImage(String displayStr, boolean urgent) {
        int[] sizes = {16, 20, 24, 32, 48, 64};
        java.awt.Color bgColor = urgent ? java.awt.Color.decode("#C04231") : java.awt.Color.decode("#183640");
        java.awt.Color borderColor = urgent
                ? new java.awt.Color(247, 241, 229, 96)
                : new java.awt.Color(91, 135, 131, 180);
        java.awt.Color textColor = java.awt.Color.decode("#F7F1E5");

        java.awt.Image[] variants = new java.awt.Image[sizes.length];
        for (int i = 0; i < sizes.length; i++) {
            int s = sizes[i];
            BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);

            float arc = Math.max(4f, s * 0.24f);
            float pad = s >= 32 ? 1.0f : 0.5f;
            float boxSize = s - pad * 2f;

            g.setColor(bgColor);
            g.fill(new java.awt.geom.RoundRectangle2D.Float(pad, pad, boxSize, boxSize, arc, arc));

            g.setColor(borderColor);
            g.setStroke(new BasicStroke(Math.max(1.0f, s * 0.055f)));
            g.draw(new java.awt.geom.RoundRectangle2D.Float(pad, pad, boxSize, boxSize, arc, arc));

            float scaleRatio = displayStr.length() >= 3 ? 0.44f : (displayStr.length() == 2 ? 0.56f : 0.62f);
            int fontSize = Math.max(9, Math.round(s * scaleRatio));
            g.setFont(new java.awt.Font("Segoe UI", java.awt.Font.BOLD, fontSize));
            FontMetrics fm = g.getFontMetrics();
            float textWidth = (float) fm.getStringBounds(displayStr, g).getWidth();
            float tx = (s - textWidth) * 0.5f;
            float ty = (s - fm.getHeight()) * 0.5f + fm.getAscent();

            g.setColor(textColor);
            g.drawString(displayStr, tx, ty);
            g.dispose();
            variants[i] = img;
        }
        return new BaseMultiResolutionImage(variants);
    }

    private void initSystemTray(Stage stage) {
        if (!SystemTray.isSupported()) {
            System.out.println("当前系统不支持系统托盘");
            trayAvailable = false;
            return;
        }

        SystemTray tray = SystemTray.getSystemTray();

        trayIcon = new TrayIcon(loadStaticTrayIconImage(), "ForceBreak · 夜墨护眼计时准备中");
        trayIcon.setImageAutoSize(true);

        trayIcon.addActionListener(e -> Platform.runLater(this::restorePanelFromTray));

        java.awt.PopupMenu popup = new java.awt.PopupMenu();
        java.awt.Font menuFont = new java.awt.Font("Microsoft YaHei UI", java.awt.Font.PLAIN, 12);
        popup.setFont(menuFont);

        java.awt.MenuItem showItem = new java.awt.MenuItem("打开主面板");
        showItem.setFont(menuFont);
        showItem.addActionListener(e -> Platform.runLater(this::restorePanelFromTray));

        java.awt.MenuItem lockNowItem = new java.awt.MenuItem("立即锁屏歇息");
        lockNowItem.setFont(menuFont);
        lockNowItem.addActionListener(e -> Platform.runLater(this::triggerLockScreen));

        java.awt.MenuItem exitItem = new java.awt.MenuItem("退出 ForceBreak");
        exitItem.setFont(menuFont);
        exitItem.addActionListener(e -> {
            tray.remove(trayIcon);
            realExit();
        });

        popup.add(showItem);
        popup.add(lockNowItem);
        popup.addSeparator();
        popup.add(exitItem);

        trayIcon.setPopupMenu(popup);

        try {
            tray.add(trayIcon);
            trayAvailable = true;
        } catch (AWTException e) {
            trayAvailable = false;
            System.out.println("无法将图标添加到系统托盘");
        }
    }

    private double[] clampWindowPosition(double rawX, double rawY) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (Screen s : Screen.getScreens()) {
            Rectangle2D vb = s.getVisualBounds();
            minX = Math.min(minX, vb.getMinX());
            minY = Math.min(minY, vb.getMinY());
            maxX = Math.max(maxX, vb.getMaxX());
            maxY = Math.max(maxY, vb.getMaxY());
        }
        if (!Double.isFinite(minX)) {
            Rectangle2D vb = Screen.getPrimary().getVisualBounds();
            minX = vb.getMinX();
            minY = vb.getMinY();
            maxX = vb.getMaxX();
            maxY = vb.getMaxY();
        }
        double clampedX = Math.max(minX - PANEL_WIDTH + 80.0, Math.min(rawX, maxX - 80.0));
        double clampedY = Math.max(minY, Math.min(rawY, maxY - 48.0));
        return new double[]{clampedX, clampedY};
    }

    private void restorePanelFromTray() {
        rootBox.setOpacity(1.0);
        primaryStage.setIconified(false);
        double[] clamped = clampWindowPosition(primaryStage.getX(), primaryStage.getY());
        primaryStage.setX(clamped[0]);
        primaryStage.setY(clamped[1]);
        primaryStage.show();
        primaryStage.toFront();
        primaryStage.requestFocus();
    }

    private void hidePanelQuietly() {
        if (!trayAvailable) {
            primaryStage.setIconified(true);
            return;
        }
        FadeTransition ft = new FadeTransition(Duration.millis(150), rootBox);
        ft.setFromValue(rootBox.getOpacity());
        ft.setToValue(0.0);
        ft.setOnFinished(e -> {
            primaryStage.hide();
            rootBox.setOpacity(1.0);
        });
        ft.play();
    }

    private void applySettings() {
        try {
            int parsed = Integer.parseInt(workDurationInput.getText().trim());
            workMinutes = Math.max(1, Math.min(CountdownManager.MAX_MINUTES, parsed));
        } catch (NumberFormatException ex) {
            workMinutes = 60;
        }
        workDurationInput.setText(String.valueOf(workMinutes));

        lockMode = imageModeBtn.isSelected() ? ConfigManager.MODE_IMAGE : ConfigManager.MODE_INK;
        configManager.saveConfig(workMinutes, lockMessageInput.getText(), customImagePath, lockMode, selectedTheme.getId());
        AutoStartUtil.setAutoStart(autoStartCheckbox.isSelected());

        cycleTotalSeconds = workMinutes * 60;
        updateTimeDisplay(cycleTotalSeconds);
        countdownManager.startCountdown(workMinutes);
        hidePanelQuietly();
    }

    private void realExit() {
        stopHeroAnimation();
        if (warningPopup != null) {
            warningPopup.dispose();
        }
        LockScreenManager.hideAll();
        if (countdownManager != null) {
            countdownManager.stopCountdown();
        }
        if (trayIcon != null && SystemTray.isSupported()) {
            try {
                SystemTray.getSystemTray().remove(trayIcon);
            } catch (Exception ignored) {
            }
        }
        if (instanceGuard != null) {
            instanceGuard.close();
            instanceGuard = null;
        }
        Platform.exit();
        System.exit(0);
    }

    static String formatCountdown(int totalSeconds) {
        int clamped = Math.max(0, totalSeconds);
        int hours = clamped / 3600;
        int minutes = (clamped % 3600) / 60;
        int seconds = clamped % 60;
        return (hours > 0)
                ? String.format("%02d:%02d:%02d", hours, minutes, seconds)
                : String.format("%02d:%02d", minutes, seconds);
    }

    static String timeDisplayVariantClass(String formatted) {
        if (formatted == null) {
            return "";
        }
        if (formatted.length() >= 9) {
            return "ink-time-display-xlong";
        }
        if (formatted.length() >= 8) {
            return "ink-time-display-long";
        }
        return "";
    }

    public void updateTimeDisplay(int totalSeconds) {
        currentTotalSeconds = Math.max(0, totalSeconds);
        cycleTotalSeconds = Math.max(Math.max(1, cycleTotalSeconds), currentTotalSeconds);
        String timeStr = formatCountdown(currentTotalSeconds);
        String variantClass = timeDisplayVariantClass(timeStr);

        Runnable uiUpdate = () -> {
            timeDisplayLabel.setText(timeStr);
            timeDisplayLabel.getStyleClass().removeAll("ink-time-display-long", "ink-time-display-xlong");
            if (!variantClass.isEmpty()) {
                timeDisplayLabel.getStyleClass().add(variantClass);
            }
            if (currentTotalSeconds <= 60) {
                statusLabel.setText("即将入静歇息");
                statusLabel.setStyle("-fx-text-fill: #D98C4A;");
            } else {
                refreshStatusSubtitle();
            }
            if (heroProgressArc != null) {
                double totalSpan = Math.max(1.0, cycleTotalSeconds);
                double progress = Math.max(0.0, Math.min(1.0, currentTotalSeconds / totalSpan));
                heroProgressArc.setLength(-360.0 * progress);
                heroProgressArc.setStroke(currentTotalSeconds <= 60 ? Color.web("#D98C4A") : Color.web("#5B8783"));
            }
        };

        if (Platform.isFxApplicationThread()) {
            uiUpdate.run();
        } else {
            Platform.runLater(uiUpdate);
        }

        if (trayIcon != null) {
            int secSnapshot = currentTotalSeconds;
            final String displayStr;
            final boolean urgent;
            if (secSnapshot >= 60) {
                int displayMins = (int) Math.ceil(secSnapshot / 60.0);
                displayStr = displayMins > 99 ? "99+" : String.valueOf(displayMins);
                urgent = false;
            } else {
                displayStr = String.valueOf(secSnapshot);
                urgent = true;
            }
            String trayKey = (urgent ? "U:" : "N:") + displayStr;
            boolean needRedraw = !trayKey.equals(lastTrayKey);
            if (needRedraw) {
                lastTrayKey = trayKey;
            }
            java.awt.EventQueue.invokeLater(() -> {
                trayIcon.setToolTip("ForceBreak · 距歇息还有 " + timeStr);
                if (needRedraw) {
                    trayIcon.setImage(buildDynamicTrayImage(displayStr, urgent));
                }
            });
        }
    }

    private void startHeroAnimation() {
        if (heroTimer != null) return;
        final long[] t0 = {0L, 0L};
        heroTimer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (draggingWindow) return;
                if (t0[0] == 0L) {
                    t0[0] = now;
                    t0[1] = now;
                }
                if ((now - t0[1]) < 33_000_000L) {
                    return;
                }
                t0[1] = now;
                double t = (now - t0[0]) / 1_000_000_000.0;
                double w = PANEL_WIDTH - 2;
                double mistX = ((t * 14.0) % (w + 220)) - 180;
                heroMistView.setTranslateX(mistX);
                heroMistView.setTranslateY(Math.sin(t * 0.6) * 4.0);
                double breath = 0.5 + 0.5 * Math.sin(t * 1.4);
                heroOuterHalo.setOpacity(0.55 + 0.45 * breath);
            }
        };
        heroTimer.start();
    }

    private void stopHeroAnimation() {
        if (heroTimer != null) {
            heroTimer.stop();
            heroTimer = null;
        }
    }

    private WritableImage bakeHeroMistSprite() {
        int mw = 200, mh = 68;
        Canvas c = new Canvas(mw, mh);
        GraphicsContext gc = c.getGraphicsContext2D();
        RadialGradient rg = new RadialGradient(
                0, 0, 0.5, 0.5, 0.5, true, CycleMethod.NO_CYCLE,
                new Stop(0.0, Color.rgb(172, 194, 204, 0.14)),
                new Stop(0.5, Color.rgb(138, 162, 174, 0.06)),
                new Stop(1.0, Color.rgb(110, 134, 146, 0.0))
        );
        gc.setFill(rg);
        gc.fillOval(0, 0, mw, mh);
        WritableImage out = new WritableImage(mw, mh);
        javafx.scene.SnapshotParameters sp = new javafx.scene.SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        c.snapshot(sp, out);
        return out;
    }

    public void showWarningPopup(long sessionId, int remainingSeconds) {
        if (warningPopup != null) {
            warningPopup.showAtBottomRight(sessionId, remainingSeconds);
        }
    }

    public void updateWarningPopupTime(long sessionId, int seconds) {
        if (warningPopup != null) {
            warningPopup.updateSeconds(sessionId, seconds);
        }
    }

    public void dismissWarningPopup() {
        if (warningPopup != null) {
            warningPopup.hide();
        }
    }

    private void previewLockScreen() {
        String modeNow = imageModeBtn.isSelected() ? ConfigManager.MODE_IMAGE : ConfigManager.MODE_INK;
        LockScreenManager.showAllScreens(
                lockMessageInput.getText(),
                customImagePath,
                modeNow,
                selectedTheme,
                () -> {}
        );
    }

    public void triggerLockScreen() {
        dismissWarningPopup();
        LockScreenManager.showAllScreens(
                lockMessageInput.getText(),
                customImagePath,
                lockMode,
                selectedTheme,
                () -> {
                    System.out.println("用户已解锁，重新开始计时...");
                    cycleTotalSeconds = workMinutes * 60;
                    countdownManager.startCountdown(workMinutes);
                }
        );
    }

    @Override
    public void stop() {
        realExit();
    }

    public static void main(String[] args) {
        if (System.getProperty("prism.order") == null) {
            System.setProperty("prism.order", "sw");
        }
        launch(args);
    }
}
