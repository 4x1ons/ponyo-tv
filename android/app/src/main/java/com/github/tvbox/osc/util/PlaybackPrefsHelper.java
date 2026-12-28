package com.github.tvbox.osc.util;

/**
 * 播放偏好辅助函数：倍速范围约束与跨剧集音轨/字幕记忆键生成。
 */
public final class PlaybackPrefsHelper {
    public static final float MIN_SPEED = 0.5f;
    public static final float MAX_SPEED = 3.0f;
    public static final float DEFAULT_SPEED = 1.0f;

    private PlaybackPrefsHelper() {
    }

    public static float clampSpeed(float speed) {
        if (Float.isNaN(speed) || Float.isInfinite(speed) || speed <= 0f) {
            return DEFAULT_SPEED;
        }
        if (speed < MIN_SPEED) {
            return MIN_SPEED;
        }
        if (speed > MAX_SPEED) {
            return MAX_SPEED;
        }
        return speed;
    }

    public static String buildSeriesTrackKey(String sourceKey, String vodId, String fallbackProgressKey) {
        String s = sourceKey == null ? "" : sourceKey.trim();
        String id = vodId == null ? "" : vodId.trim();
        if (!s.isEmpty() && !id.isEmpty()) {
            return s + "-" + id + "-track";
        }
        return fallbackProgressKey;
    }
}
