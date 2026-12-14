package com.tz1102.forcebreak;

import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 锁屏动态画卷主题（宋韵水墨与护眼二次元意境画卷）。
 */
public enum SceneTheme {
    RANDOM("random", "随机轮换"),
    INK_RIVER("ink_river", "寒江水墨"),
    ANIME_FIREFLY("anime_firefly", "夏夜萤森"),
    ANIME_RAIN("anime_rain", "雨夜眠猫"),
    ANIME_STARSEA("anime_starsea", "星海列车"),
    ANIME_SNOW("anime_snow", "雪夜庭灯"),
    ANIME_ONSEN("anime_onsen", "竹林汤泉"),
    ANIME_LANTERN("anime_lantern", "云海天灯");

    private static final List<SceneTheme> CONCRETE_THEMES = List.of(
            INK_RIVER,
            ANIME_FIREFLY,
            ANIME_RAIN,
            ANIME_STARSEA,
            ANIME_SNOW,
            ANIME_ONSEN,
            ANIME_LANTERN
    );

    private final String id;
    private final String displayName;

    SceneTheme(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isAnimeTheme() {
        return this != RANDOM && this != INK_RIVER;
    }

    public static List<SceneTheme> concreteThemes() {
        return CONCRETE_THEMES;
    }

    public static SceneTheme fromId(String id) {
        if (id == null) {
            return RANDOM;
        }
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return RANDOM;
        }
        for (SceneTheme theme : values()) {
            if (theme.id.equals(normalized)) {
                return theme;
            }
        }
        return RANDOM;
    }

    public SceneTheme resolveForSession(SceneTheme lastShown, Random rnd) {
        if (this != RANDOM) {
            return this;
        }
        Random r = rnd != null ? rnd : ThreadLocalRandom.current();
        if (CONCRETE_THEMES.size() <= 1) {
            return CONCRETE_THEMES.get(0);
        }
        if (lastShown != null && lastShown != RANDOM && CONCRETE_THEMES.contains(lastShown)) {
            int idx = r.nextInt(CONCRETE_THEMES.size() - 1);
            int seen = 0;
            for (SceneTheme candidate : CONCRETE_THEMES) {
                if (candidate == lastShown) {
                    continue;
                }
                if (seen == idx) {
                    return candidate;
                }
                seen++;
            }
        }
        return CONCRETE_THEMES.get(r.nextInt(CONCRETE_THEMES.size()));
    }
}
