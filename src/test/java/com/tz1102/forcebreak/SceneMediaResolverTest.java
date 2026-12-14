package com.tz1102.forcebreak;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * SceneMediaResolver 单元测试（零外部依赖 Surefire POJO 测试）。
 */
public class SceneMediaResolverTest {

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(msg + " | expected=" + expected + ", actual=" + actual);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void assertFalse(boolean cond, String msg) {
        if (cond) {
            throw new AssertionError(msg);
        }
    }

    public void testDetectsSupportedVideoExtensionsCaseInsensitively() {
        assertTrue(SceneMediaResolver.isVideoFilePath("C:/videos/chill.mp4"), "小写 mp4 应识别");
        assertTrue(SceneMediaResolver.isVideoFilePath("D:\\wallpapers\\LOOP.MP4"), "大写 MP4 应识别");
        assertTrue(SceneMediaResolver.isVideoFilePath("D:\\wallpapers\\clip.M4V"), "大写 M4V 应识别");
        assertFalse(SceneMediaResolver.isVideoFilePath("D:\\images\\photo.png"), "png 不应识别为视频");
        assertFalse(SceneMediaResolver.isVideoFilePath("D:\\images\\photo.jpg"), "jpg 不应识别为视频");
        assertFalse(SceneMediaResolver.isVideoFilePath(null), "null 不应识别为视频");
        assertFalse(SceneMediaResolver.isVideoFilePath("   "), "空白路径不应识别为视频");
    }

    public void testResolvesThemeVideoFromCandidateSceneRoots() throws IOException {
        Path tempDir = Files.createTempDirectory("forcebreak-scene-test-");
        try {
            Path emptyRoot = tempDir.resolve("empty");
            Path appScenes = tempDir.resolve("app").resolve("scenes");
            Files.createDirectories(emptyRoot);
            Files.createDirectories(appScenes);
            Path fireflyMp4 = Files.writeString(appScenes.resolve("anime_firefly.mp4"), "stub");

            Optional<URI> resolved = SceneMediaResolver.resolveThemeVideoUri(
                    SceneTheme.ANIME_FIREFLY,
                    List.of(emptyRoot, appScenes)
            );

            assertTrue(resolved.isPresent(), "应解析出 anime_firefly.mp4");
            assertEquals(fireflyMp4.toUri(), resolved.get(), "应返回规范化 file URI");
            assertTrue(SceneMediaResolver.resolveThemeVideoUri(SceneTheme.INK_RIVER, List.of(appScenes)).isEmpty(),
                    "墨画主题无外部 MP4");
            assertTrue(SceneMediaResolver.resolveThemeVideoUri(SceneTheme.ANIME_RAIN, List.of(appScenes)).isEmpty(),
                    "缺失的 MP4 应返回 empty");
        } finally {
            deleteRecursively(tempDir);
        }
    }

    public void testResolvesExistingCustomVideoAndRejectsMissingOrImageFiles() throws IOException {
        Path tempDir = Files.createTempDirectory("forcebreak-custom-test-");
        try {
            Path customMp4 = Files.writeString(tempDir.resolve("night_loop.MP4"), "stub");
            Path customPng = Files.writeString(tempDir.resolve("cover.png"), "stub");

            Optional<URI> resolvedMp4 = SceneMediaResolver.resolveCustomVideoUri(customMp4.toString());
            assertTrue(resolvedMp4.isPresent(), "有效自定义 MP4 应解析");
            assertEquals(customMp4.toUri(), resolvedMp4.get(), "自定义 MP4 URI 应匹配");

            assertTrue(SceneMediaResolver.resolveCustomVideoUri(customPng.toString()).isEmpty(), "PNG 不应返回视频 URI");
            assertTrue(SceneMediaResolver.resolveCustomVideoUri(tempDir.resolve("missing.mp4").toString()).isEmpty(),
                    "不存在的 MP4 应返回 empty");
            assertTrue(SceneMediaResolver.resolveCustomVideoUri(tempDir.toString()).isEmpty(), "目录不应返回视频 URI");
        } finally {
            deleteRecursively(tempDir);
        }
    }

    public void testResolvesPosterResourcePathOnlyForAnimeThemes() {
        assertEquals("/scenes/anime_firefly.jpg",
                SceneMediaResolver.posterResourcePath(SceneTheme.ANIME_FIREFLY).orElseThrow(),
                "firefly 海报路径");
        assertEquals("/scenes/anime_rain.jpg",
                SceneMediaResolver.posterResourcePath(SceneTheme.ANIME_RAIN).orElseThrow(),
                "rain 海报路径");
        assertEquals("/scenes/anime_starsea.jpg",
                SceneMediaResolver.posterResourcePath(SceneTheme.ANIME_STARSEA).orElseThrow(),
                "starsea 海报路径");
        assertEquals("/scenes/anime_snow.jpg",
                SceneMediaResolver.posterResourcePath(SceneTheme.ANIME_SNOW).orElseThrow(),
                "snow 海报路径");
        assertEquals("/scenes/anime_onsen.jpg",
                SceneMediaResolver.posterResourcePath(SceneTheme.ANIME_ONSEN).orElseThrow(),
                "onsen 海报路径");
        assertEquals("/scenes/anime_lantern.jpg",
                SceneMediaResolver.posterResourcePath(SceneTheme.ANIME_LANTERN).orElseThrow(),
                "lantern 海报路径");
        for (SceneTheme theme : SceneTheme.concreteThemes()) {
            if (theme.isAnimeTheme()) {
                String path = SceneMediaResolver.posterResourcePath(theme).orElseThrow();
                assertTrue(SceneMediaResolver.class.getResource(path) != null,
                        "海报资源必须存在于 classpath: " + path);
            }
        }
        assertTrue(SceneMediaResolver.posterResourcePath(SceneTheme.INK_RIVER).isEmpty(), "水墨无二次元海报");
        assertTrue(SceneMediaResolver.posterResourcePath(SceneTheme.RANDOM).isEmpty(), "RANDOM 无具体海报");
    }

    private static void deleteRecursively(Path dir) throws IOException {
        try (var walk = Files.walk(dir)) {
            walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }
}
