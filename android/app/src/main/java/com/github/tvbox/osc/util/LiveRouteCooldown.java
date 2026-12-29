package com.github.tvbox.osc.util;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 直播线路短期冷却与智能选线状态机（纯 Java，便于 JUnit 单测）。
 * 记录失败/断流 URL 的冷却截止时间，切台或自动切源时优先跳过冷却中的死流；
 * 若所有线路都处于冷却态则退回顺序轮询，避免用户无路可播。
 */
public final class LiveRouteCooldown {
    public static final long DEFAULT_COOLDOWN_MS = 5L * 60L * 1000L;

    private final long cooldownMs;
    private final Map<String, Long> failUntilMs = new HashMap<>();
    private final Map<String, Integer> failCounts = new HashMap<>();

    public LiveRouteCooldown() {
        this(DEFAULT_COOLDOWN_MS);
    }

    public LiveRouteCooldown(long cooldownMs) {
        this.cooldownMs = Math.max(1000L, cooldownMs);
    }

    public synchronized void markFailed(String url) {
        markFailed(url, System.currentTimeMillis());
    }

    public synchronized void markFailed(String url, long nowMs) {
        if (url == null || url.trim().isEmpty()) return;
        String key = url.trim();
        int count = failCounts.containsKey(key) ? failCounts.get(key) + 1 : 1;
        failCounts.put(key, count);
        // 连续失败指数退避（封顶 4x 默认冷却时长）
        long multiplier = Math.min(4L, 1L << Math.min(2, count - 1));
        failUntilMs.put(key, nowMs + cooldownMs * multiplier);
    }

    public synchronized void markSuccess(String url) {
        if (url == null || url.trim().isEmpty()) return;
        String key = url.trim();
        failUntilMs.remove(key);
        failCounts.remove(key);
    }

    public synchronized boolean isInCooldown(String url) {
        return isInCooldown(url, System.currentTimeMillis());
    }

    public synchronized boolean isInCooldown(String url, long nowMs) {
        if (url == null || url.trim().isEmpty()) return false;
        String key = url.trim();
        Long until = failUntilMs.get(key);
        if (until == null) return false;
        if (nowMs >= until) {
            failUntilMs.remove(key);
            return false;
        }
        return true;
    }

    public synchronized int pickNextBestIndex(List<String> urls, int currentIndex) {
        return pickNextBestIndex(urls, currentIndex, System.currentTimeMillis());
    }

    public synchronized int pickNextBestIndex(List<String> urls, int currentIndex, long nowMs) {
        if (urls == null || urls.isEmpty()) return 0;
        int size = urls.size();
        if (size == 1) return 0;
        int start = ((currentIndex % size) + size) % size;
        for (int step = 1; step < size; step++) {
            int candidate = (start + step) % size;
            if (!isInCooldown(urls.get(candidate), nowMs)) {
                return candidate;
            }
        }
        // 所有线路均处于冷却态：退回顺序下一条，避免死锁
        return (start + 1) % size;
    }

    public synchronized int pickPrevBestIndex(List<String> urls, int currentIndex) {
        return pickPrevBestIndex(urls, currentIndex, System.currentTimeMillis());
    }

    public synchronized int pickPrevBestIndex(List<String> urls, int currentIndex, long nowMs) {
        if (urls == null || urls.isEmpty()) return 0;
        int size = urls.size();
        if (size == 1) return 0;
        int start = ((currentIndex % size) + size) % size;
        for (int step = 1; step < size; step++) {
            int candidate = (start - step + size) % size;
            if (!isInCooldown(urls.get(candidate), nowMs)) {
                return candidate;
            }
        }
        return (start - 1 + size) % size;
    }

    public synchronized int pickInitialBestIndex(List<String> urls, int preferredIndex) {
        return pickInitialBestIndex(urls, preferredIndex, System.currentTimeMillis());
    }

    public synchronized int pickInitialBestIndex(List<String> urls, int preferredIndex, long nowMs) {
        if (urls == null || urls.isEmpty()) return 0;
        int size = urls.size();
        int start = ((preferredIndex % size) + size) % size;
        if (!isInCooldown(urls.get(start), nowMs)) {
            return start;
        }
        return pickNextBestIndex(urls, start, nowMs);
    }

    public synchronized void clear() {
        failUntilMs.clear();
        failCounts.clear();
    }
}
