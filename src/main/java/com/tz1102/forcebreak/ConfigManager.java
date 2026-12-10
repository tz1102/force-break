package com.tz1102.forcebreak;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

public class ConfigManager {
    public static final String MODE_INK = "ink";
    public static final String MODE_IMAGE = "image";

    // 配置文件路径：C:\Users\你的用户名\.forcebreak\config.properties
    private static final String CONFIG_FILE = System.getProperty("user.home") + File.separator + ".forcebreak" + File.separator + "config.properties";
    private final File configFile;
    private final Properties props = new Properties();

    public ConfigManager() {
        this(new File(CONFIG_FILE));
    }

    ConfigManager(File configFile) {
        this.configFile = configFile;
        loadConfig();
    }

    private void loadConfig() {
        if (configFile.exists()) {
            try (FileInputStream fis = new FileInputStream(configFile)) {
                props.load(fis);
            } catch (IOException | IllegalArgumentException e) {
                System.out.println("读取配置文件失败: " + e.getMessage());
            }
        }
    }

    public void saveConfig(int workMinutes, String message, String imagePath) {
        saveConfig(workMinutes, message, imagePath, getLockMode(), getSceneTheme());
    }

    public void saveConfig(int workMinutes, String message, String imagePath, String lockMode) {
        saveConfig(workMinutes, message, imagePath, lockMode, getSceneTheme());
    }

    public void saveConfig(int workMinutes, String message, String imagePath, String lockMode, String sceneTheme) {
        Path target = configFile.toPath().toAbsolutePath().normalize();
        Path parent = target.getParent();
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            System.out.println("创建配置目录失败: " + e.getMessage());
            return;
        }

        int clampedMinutes = Math.max(1, Math.min(CountdownManager.MAX_MINUTES, workMinutes));
        String normalizedMode = MODE_IMAGE.equalsIgnoreCase(lockMode) ? MODE_IMAGE : MODE_INK;
        String normalizedTheme = SceneTheme.fromId(sceneTheme).getId();
        props.setProperty("workMinutes", String.valueOf(clampedMinutes));
        props.setProperty("message", message != null ? message : "");
        props.setProperty("imagePath", imagePath != null ? imagePath : "");
        props.setProperty("lockMode", normalizedMode);
        props.setProperty("sceneTheme", normalizedTheme);

        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            try (OutputStream os = Files.newOutputStream(tmp)) {
                props.store(os, "ForceBreak Configuration");
            }
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            System.out.println("保存配置文件失败: " + e.getMessage());
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
        }
    }

    // 获取配置，带异常回退与边界钳位
    public int getWorkMinutes() {
        String raw = props.getProperty("workMinutes", "60");
        if (raw == null || raw.isBlank()) {
            return 60;
        }
        try {
            int val = Integer.parseInt(raw.trim());
            return Math.max(1, Math.min(CountdownManager.MAX_MINUTES, val));
        } catch (NumberFormatException e) {
            return 60;
        }
    }

    public String getMessage() {
        return props.getProperty("message", "休息时间到！去摸摸微笑，放松一下眼睛吧~");
    }

    public String getImagePath() {
        return props.getProperty("imagePath", "");
    }

    public String getLockMode() {
        String val = props.getProperty("lockMode", MODE_INK);
        return MODE_IMAGE.equalsIgnoreCase(val) ? MODE_IMAGE : MODE_INK;
    }

    public String getSceneTheme() {
        return SceneTheme.fromId(props.getProperty("sceneTheme", SceneTheme.RANDOM.getId())).getId();
    }
}
