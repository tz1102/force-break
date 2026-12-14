package com.tz1102.forcebreak;

import java.io.File;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * SceneTheme 与 ConfigManager sceneTheme 持久化回归测试（零外部依赖 POJO 测试）。
 */
public class SceneThemeTest {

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

    public void testFromIdDefaultsAndRoundTrip() {
        assertEquals(SceneTheme.RANDOM, SceneTheme.fromId(null), "null 应回退 RANDOM");
        assertEquals(SceneTheme.RANDOM, SceneTheme.fromId(""), "空字符串应回退 RANDOM");
        assertEquals(SceneTheme.RANDOM, SceneTheme.fromId("   "), "空白字符串应回退 RANDOM");
        assertEquals(SceneTheme.RANDOM, SceneTheme.fromId("unknown_theme"), "未知 ID 应回退 RANDOM");

        for (SceneTheme theme : SceneTheme.values()) {
            assertEquals(theme, SceneTheme.fromId(theme.getId()), "ID 往返解析必须一致: " + theme.name());
            assertEquals(theme, SceneTheme.fromId("  " + theme.getId().toUpperCase() + " "), "大小写与前后空白应兼容");
        }
        assertEquals(SceneTheme.ANIME_SNOW, SceneTheme.fromId("anime_snow"), "应解析雪夜庭灯");
        assertEquals(SceneTheme.ANIME_ONSEN, SceneTheme.fromId("anime_onsen"), "应解析竹林汤泉");
        assertEquals(SceneTheme.ANIME_LANTERN, SceneTheme.fromId("anime_lantern"), "应解析云海天灯");
        assertTrue(SceneTheme.ANIME_SNOW.isAnimeTheme(), "雪夜庭灯应属于二次元主题");
        assertTrue(SceneTheme.ANIME_ONSEN.isAnimeTheme(), "竹林汤泉应属于二次元主题");
        assertTrue(SceneTheme.ANIME_LANTERN.isAnimeTheme(), "云海天灯应属于二次元主题");
        assertFalse(SceneTheme.INK_RIVER.isAnimeTheme(), "寒江水墨不应属于二次元主题");
        assertFalse(SceneTheme.RANDOM.isAnimeTheme(), "RANDOM 不应属于二次元主题");
    }

    public void testConcreteThemesList() {
        List<SceneTheme> concrete = SceneTheme.concreteThemes();
        assertEquals(7, concrete.size(), "具体画卷数量应为 7");
        assertFalse(concrete.contains(SceneTheme.RANDOM), "concreteThemes 不应包含 RANDOM");
        assertTrue(concrete.contains(SceneTheme.INK_RIVER), "应包含寒江水墨");
        assertTrue(concrete.contains(SceneTheme.ANIME_FIREFLY), "应包含夏夜萤森");
        assertTrue(concrete.contains(SceneTheme.ANIME_RAIN), "应包含雨夜眠猫");
        assertTrue(concrete.contains(SceneTheme.ANIME_STARSEA), "应包含星海列车");
        assertTrue(concrete.contains(SceneTheme.ANIME_SNOW), "应包含雪夜庭灯");
        assertTrue(concrete.contains(SceneTheme.ANIME_ONSEN), "应包含竹林汤泉");
        assertTrue(concrete.contains(SceneTheme.ANIME_LANTERN), "应包含云海天灯");
    }

    public void testResolveFixedThemeAlwaysReturnsSelf() {
        Random rnd = new Random(42L);
        for (SceneTheme theme : SceneTheme.concreteThemes()) {
            for (SceneTheme last : SceneTheme.concreteThemes()) {
                assertEquals(theme, theme.resolveForSession(last, rnd), "固定主题必须恒返回自身");
            }
        }
    }

    public void testResolveRandomAvoidsImmediateRepeatAndCoversAllThemes() {
        Random rnd = new Random(20261209L);
        SceneTheme last = null;
        Set<SceneTheme> seen = new HashSet<>();

        for (int i = 0; i < 90; i++) {
            SceneTheme next = SceneTheme.RANDOM.resolveForSession(last, rnd);
            assertTrue(next != SceneTheme.RANDOM, "解析结果不得为 RANDOM");
            if (last != null) {
                assertTrue(next != last, "随机轮换第 " + i + " 次不得连续重复: " + next);
            }
            seen.add(next);
            last = next;
        }
        assertEquals(7, seen.size(), "90 次随机轮换应覆盖全部 7 套画卷");
    }

    public void testConfigManagerPersistsSceneTheme() throws Exception {
        File tempDir = Files.createTempDirectory("fb-theme-test").toFile();
        File tempCfg = new File(tempDir, "config.properties");
        try {
            ConfigManager initial = new ConfigManager(tempCfg);
            assertEquals(SceneTheme.RANDOM.getId(), initial.getSceneTheme(), "新配置文件缺省应返回 random");

            initial.saveConfig(45, "歇息片刻", "", ConfigManager.MODE_INK, SceneTheme.ANIME_STARSEA.getId());

            ConfigManager reloaded = new ConfigManager(tempCfg);
            assertEquals(45, reloaded.getWorkMinutes(), "workMinutes 应持久化");
            assertEquals(ConfigManager.MODE_INK, reloaded.getLockMode(), "lockMode 应持久化");
            assertEquals(SceneTheme.ANIME_STARSEA.getId(), reloaded.getSceneTheme(), "sceneTheme 应持久化");

            // 验证旧 4 参重载不丢失已保存的 sceneTheme
            reloaded.saveConfig(50, "再歇一下", "", ConfigManager.MODE_INK);
            ConfigManager afterLegacySave = new ConfigManager(tempCfg);
            assertEquals(SceneTheme.ANIME_STARSEA.getId(), afterLegacySave.getSceneTheme(), "4 参重载应保留现有 sceneTheme");
        } finally {
            if (tempCfg.exists()) tempCfg.delete();
            tempDir.delete();
        }
    }

    public static void main(String[] args) throws Exception {
        SceneThemeTest t = new SceneThemeTest();
        t.testFromIdDefaultsAndRoundTrip();
        t.testConcreteThemesList();
        t.testResolveFixedThemeAlwaysReturnsSelf();
        t.testResolveRandomAvoidsImmediateRepeatAndCoversAllThemes();
        t.testConfigManagerPersistsSceneTheme();
        System.out.println("ALL 5 SceneThemeTest CASES PASSED");
    }
}
