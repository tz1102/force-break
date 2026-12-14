package com.tz1102.forcebreak;

import javafx.scene.image.Image;

import java.io.InputStream;
import java.lang.ref.SoftReference;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 解析锁屏动画场景视频（外部 scenes/*.mp4 或用户自定义视频）与兜底海报图路径。
 */
public final class SceneMediaResolver {

    private static final List<String> VIDEO_EXTENSIONS = List.of(".mp4", ".m4v");
    private static final Map<SceneTheme, SoftReference<Image>> POSTER_IMAGE_CACHE = new ConcurrentHashMap<>();

    private SceneMediaResolver() {
    }

    /**
     * 判断路径扩展名是否为受支持的视频文件（.mp4 / .m4v）。
     */
    public static boolean isVideoFilePath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String lower = path.trim().toLowerCase(Locale.ROOT);
        for (String ext : VIDEO_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析内置二次元主题对应的外部 MP4 视频 URI。
     */
    public static Optional<URI> resolveThemeVideoUri(SceneTheme theme) {
        return resolveThemeVideoUri(theme, defaultSceneRoots());
    }

    static Optional<URI> resolveThemeVideoUri(SceneTheme theme, List<Path> candidateSceneRoots) {
        if (theme == null || !theme.isAnimeTheme() || candidateSceneRoots == null) {
            return Optional.empty();
        }
        String fileName = theme.getId() + ".mp4";
        for (Path root : candidateSceneRoots) {
            if (root == null) {
                continue;
            }
            Path candidate = root.resolve(fileName).toAbsolutePath().normalize();
            if (Files.isRegularFile(candidate) && Files.isReadable(candidate)) {
                return Optional.of(candidate.toUri());
            }
        }
        return Optional.empty();
    }

    /**
     * 解析用户选择的本地视频文件 URI，不存在或非受支持扩展名返回 empty。
     */
    public static Optional<URI> resolveCustomVideoUri(String path) {
        if (!isVideoFilePath(path)) {
            return Optional.empty();
        }
        try {
            Path p = Paths.get(path.trim()).toAbsolutePath().normalize();
            if (Files.isRegularFile(p) && Files.isReadable(p)) {
                return Optional.of(p.toUri());
            }
        } catch (Exception ignored) {
            // 非法路径视作不可用，交由调用方回退
        }
        return Optional.empty();
    }

    /**
     * 获取内置二次元主题对应的静态高分辨率海报资源路径（用于首帧瞬显及异常回退）。
     */
    public static Optional<String> posterResourcePath(SceneTheme theme) {
        if (theme == null || !theme.isAnimeTheme()) {
            return Optional.empty();
        }
        return Optional.of("/scenes/" + theme.getId() + ".jpg");
    }

    /**
     * 加载并软引用缓存内置二次元主题静态高分辨率海报，避免高频锁屏循环重复解码 8MB 位图。
     */
    static Image loadCachedPosterImage(SceneTheme theme) {
        if (theme == null || !theme.isAnimeTheme()) {
            return null;
        }
        SoftReference<Image> ref = POSTER_IMAGE_CACHE.get(theme);
        Image cached = ref != null ? ref.get() : null;
        if (cached != null && !cached.isError() && cached.getWidth() > 0 && cached.getHeight() > 0) {
            return cached;
        }
        String posterPath = posterResourcePath(theme).orElse(null);
        if (posterPath == null) {
            return null;
        }
        try (InputStream is = SceneMediaResolver.class.getResourceAsStream(posterPath)) {
            if (is == null) {
                return null;
            }
            Image img = new Image(is);
            if (!img.isError() && img.getWidth() > 0 && img.getHeight() > 0) {
                POSTER_IMAGE_CACHE.put(theme, new SoftReference<>(img));
                return img;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static List<Path> defaultSceneRoots() {
        Set<Path> roots = new LinkedHashSet<>();
        addCodeSourceSceneRoots(roots);
        String userDir = System.getProperty("user.dir");
        if (userDir != null && !userDir.isBlank()) {
            Path cwd = Paths.get(userDir).toAbsolutePath().normalize();
            roots.add(cwd.resolve("scenes"));
            roots.add(cwd.resolve("app").resolve("scenes"));
        }
        roots.add(Paths.get("scenes").toAbsolutePath().normalize());
        roots.add(Paths.get("app", "scenes").toAbsolutePath().normalize());
        return new ArrayList<>(roots);
    }

    private static void addCodeSourceSceneRoots(Set<Path> roots) {
        try {
            CodeSource cs = Launcher.class.getProtectionDomain().getCodeSource();
            URL loc = cs != null ? cs.getLocation() : null;
            if (loc == null) {
                return;
            }
            Path codePath = Paths.get(loc.toURI()).toAbsolutePath().normalize();
            Path baseDir = Files.isRegularFile(codePath) ? codePath.getParent() : codePath;
            if (baseDir == null) {
                return;
            }
            roots.add(baseDir.resolve("scenes").normalize());
            if (baseDir.getParent() != null) {
                roots.add(baseDir.getParent().resolve("scenes").normalize());
                if (baseDir.getParent().getParent() != null) {
                    roots.add(baseDir.getParent().getParent().resolve("scenes").normalize());
                }
            }
        } catch (Exception ignored) {
        }
    }
}
