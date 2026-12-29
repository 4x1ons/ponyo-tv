package com.github.tvbox.osc;

import com.github.tvbox.osc.ui.activity.LivePlayActivity;
import com.github.tvbox.osc.util.ImgUtil;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class V321UxFixesTest {

    @Test
    public void upgradeHighResImageUrlUpgradesAllDoubanPresetsAndKeepsSuffix() {
        assertEquals(
                "https://img3.doubanio.com/view/photo/l_ratio_poster/public/p123.jpg@Referer=https://movie.douban.com/",
                ImgUtil.upgradeHighResImageUrl("https://img3.doubanio.com/view/photo/s_ratio_poster/public/p123.jpg@Referer=https://movie.douban.com/")
        );
        assertEquals(
                "https://img9.doubanio.com/view/photo/l_ratio_poster/public/p456.jpg",
                ImgUtil.upgradeHighResImageUrl("https://img9.doubanio.com/view/photo/m_ratio_poster/public/p456.jpg")
        );
        assertEquals(
                "https://img2.doubanio.com/view/photo/l_ratio_poster/public/p789.jpg",
                ImgUtil.upgradeHighResImageUrl("https://img2.doubanio.com/view/photo/m/public/p789.jpg")
        );
        assertEquals(
                "https://other.cdn.example/view/photo/s_ratio_poster/p1.jpg",
                ImgUtil.upgradeHighResImageUrl("https://other.cdn.example/view/photo/s_ratio_poster/p1.jpg")
        );
    }

    @Test
    public void formatChannelBadgeLabelHandlesCctvAndChineseNames() {
        assertEquals("CCTV13", LivePlayActivity.formatChannelBadgeLabel("CCTV13"));
        assertEquals("CCTV5+", LivePlayActivity.formatChannelBadgeLabel("cctv5+ HD"));
        assertEquals("湖南卫视", LivePlayActivity.formatChannelBadgeLabel("湖南卫视 高清"));
        assertEquals("CHC家", LivePlayActivity.formatChannelBadgeLabel("CHC家庭影院"));
        assertEquals("TV", LivePlayActivity.formatChannelBadgeLabel(""));
    }

    @Test
    public void resolveLogoUrlsReplacesDeadWyfcAndHandlesCctv5Plus() {
        assertEquals("CCTV5+", LivePlayActivity.resolveCanonicalLogoKey("CCTV5P"));
        assertEquals("CCTV5+", LivePlayActivity.resolveCanonicalLogoKey("cctv5+ HD"));
        assertEquals("CCTV17", LivePlayActivity.resolveCanonicalLogoKey("cctv-17 高清"));
        assertEquals("湖南卫视", LivePlayActivity.resolveCanonicalLogoKey("湖南卫视 超清"));

        assertEquals(
                "https://api.ponyo.fun/assets/tv-logos/CCTV17.png",
                LivePlayActivity.resolvePrimaryLogoUrl("CCTV17", "https://logo.wyfc.qzz.io/cctv17.png")
        );
        assertEquals(
                "https://api.ponyo.fun/assets/tv-logos/CCTV5%2B.png",
                LivePlayActivity.resolvePrimaryLogoUrl("CCTV5P", null)
        );
        assertEquals(
                "https://custom.cdn.example/logo/cctv1.png",
                LivePlayActivity.resolvePrimaryLogoUrl("CCTV1", "https://custom.cdn.example/logo/cctv1.png")
        );
        assertEquals(
                "https://gcore.jsdelivr.net/gh/fanmingming/live@main/tv/CCTV17.png",
                LivePlayActivity.resolveFallbackLogoUrl("CCTV17", "https://api.ponyo.fun/assets/tv-logos/CCTV17.png")
        );
        assertEquals(
                "https://epg.112114.xyz/logo/CCTV17.png",
                LivePlayActivity.resolveFallbackLogoUrl("CCTV17", "https://gcore.jsdelivr.net/gh/fanmingming/live@main/tv/CCTV17.png")
        );
    }

    @Test
    public void extractBannerProgramTitleStripsNoiseAndFiltersPlaceholders() {
        assertEquals("枫桥警事6/30", LivePlayActivity.extractBannerProgramTitle("枫桥警事6/30 --免费使用"));
        assertEquals("综艺喜乐汇", LivePlayActivity.extractBannerProgramTitle("  综艺喜乐汇  "));
        assertEquals("", LivePlayActivity.extractBannerProgramTitle("正在获取节目单..."));
        assertEquals("", LivePlayActivity.extractBannerProgramTitle("精彩节目-暂无节目预告信息"));
        assertEquals("", LivePlayActivity.extractBannerProgramTitle(""));
        assertEquals("", LivePlayActivity.extractBannerProgramTitle(null));
    }

    @Test
    public void formatUpdateProgressTextHandlesKnownAndUnknownTotalSize() {
        assertEquals(
                "正在下载 42% · 12.6 MB / 30.0 MB",
                com.github.tvbox.osc.util.AppUpdateChecker.formatProgressText(
                        Math.round(12.6 * 1024 * 1024),
                        30L * 1024 * 1024,
                        42)
        );
        assertEquals(
                "正在下载 100% · 20.0 MB / 20.0 MB",
                com.github.tvbox.osc.util.AppUpdateChecker.formatProgressText(
                        20L * 1024 * 1024,
                        20L * 1024 * 1024,
                        120)
        );
        assertEquals(
                "正在下载 5.5 MB",
                com.github.tvbox.osc.util.AppUpdateChecker.formatProgressText(
                        Math.round(5.5 * 1024 * 1024),
                        -1L,
                        -1)
        );
    }

    @Test
    public void defaultLiveCrossGroupIsEnabledAndNavigatorCrossesGroupsCleanly() {
        org.junit.Assert.assertTrue(com.github.tvbox.osc.util.HawkConfig.DEFAULT_LIVE_CROSS_GROUP);

        int[] groupSizes = new int[]{18, 0, 5, 12, 3};
        boolean[] groupLocked = new boolean[]{false, false, true, false, false};

        // Forward: end of CCTV (group 0, idx 17) skips empty group 1 and locked group 2 -> group 3, idx 0
        int[] next = com.github.tvbox.osc.player.LiveChannelNavigator.resolveNextChannel(
                groupSizes, groupLocked, 0, 17, 1, true);
        org.junit.Assert.assertArrayEquals(new int[]{3, 0}, next);

        // Forward wrap from last group end -> group 0, idx 0
        int[] wrapFwd = com.github.tvbox.osc.player.LiveChannelNavigator.resolveNextChannel(
                groupSizes, groupLocked, 4, 2, 1, true);
        org.junit.Assert.assertArrayEquals(new int[]{0, 0}, wrapFwd);

        // Backward: start of group 0 -> last non-empty non-locked group (group 4, idx 2)
        int[] prev = com.github.tvbox.osc.player.LiveChannelNavigator.resolveNextChannel(
                groupSizes, groupLocked, 0, 0, -1, true);
        org.junit.Assert.assertArrayEquals(new int[]{4, 2}, prev);

        // Backward: start of group 3 skips locked group 2 and empty group 1 -> group 0, idx 17
        int[] prevSkip = com.github.tvbox.osc.player.LiveChannelNavigator.resolveNextChannel(
                groupSizes, groupLocked, 3, 0, -1, true);
        org.junit.Assert.assertArrayEquals(new int[]{0, 17}, prevSkip);

        // With crossGroup=false: wraps within current group
        int[] sameFwd = com.github.tvbox.osc.player.LiveChannelNavigator.resolveNextChannel(
                groupSizes, groupLocked, 0, 17, 1, false);
        org.junit.Assert.assertArrayEquals(new int[]{0, 0}, sameFwd);

        int[] sameBack = com.github.tvbox.osc.player.LiveChannelNavigator.resolveNextChannel(
                groupSizes, groupLocked, 0, 0, -1, false);
        org.junit.Assert.assertArrayEquals(new int[]{0, 17}, sameBack);

        // Empty groups fallback
        int[] empty = com.github.tvbox.osc.player.LiveChannelNavigator.resolveNextChannel(
                new int[0], new boolean[0], 0, 0, 1, true);
        org.junit.Assert.assertArrayEquals(new int[]{0, 0}, empty);
    }

    @Test
    public void historyProgressPercentHandlesUnknownAndClampsValidRange() {
        assertEquals(-1, com.github.tvbox.osc.ui.adapter.HistoryAdapter.computeProgressPercent(0L, 0L));
        assertEquals(-1, com.github.tvbox.osc.ui.adapter.HistoryAdapter.computeProgressPercent(1000L, 0L));
        assertEquals(-1, com.github.tvbox.osc.ui.adapter.HistoryAdapter.computeProgressPercent(0L, 60000L));
        assertEquals(1, com.github.tvbox.osc.ui.adapter.HistoryAdapter.computeProgressPercent(100L, 3600000L));
        assertEquals(50, com.github.tvbox.osc.ui.adapter.HistoryAdapter.computeProgressPercent(1800000L, 3600000L));
        assertEquals(100, com.github.tvbox.osc.ui.adapter.HistoryAdapter.computeProgressPercent(3700000L, 3600000L));
    }

    @Test
    public void exoAsyncQueueWhitelistAndContinueProgressAndCooldownPrev() {
        // ExoPlayer SoC/API whitelist
        org.junit.Assert.assertTrue(com.github.tvbox.osc.player.ExoPlayer.shouldDisableAsyncQueueing(29, "Google", "Pixel", "qcom"));
        org.junit.Assert.assertTrue(com.github.tvbox.osc.player.ExoPlayer.shouldDisableAsyncQueueing(30, "Xiaomi", "MiBox", "amlogic"));
        org.junit.Assert.assertTrue(com.github.tvbox.osc.player.ExoPlayer.shouldDisableAsyncQueueing(31, "Generic", "TV", "rk3566"));
        org.junit.Assert.assertFalse(com.github.tvbox.osc.player.ExoPlayer.shouldDisableAsyncQueueing(33, "Xiaomi", "MiBox", "amlogic"));
        org.junit.Assert.assertFalse(com.github.tvbox.osc.player.ExoPlayer.shouldDisableAsyncQueueing(31, "Google", "Pixel 6", "tensor"));

        // HomeContinueAdapter progress helper (no fake 42% / 100%)
        assertEquals(-1, com.github.tvbox.osc.ui.adapter.HomeContinueAdapter.parseProgressOrHidden(null));
        assertEquals(-1, com.github.tvbox.osc.ui.adapter.HomeContinueAdapter.parseProgressOrHidden(""));
        assertEquals(-1, com.github.tvbox.osc.ui.adapter.HomeContinueAdapter.parseProgressOrHidden("0"));
        assertEquals(-1, com.github.tvbox.osc.ui.adapter.HomeContinueAdapter.parseProgressOrHidden("abc"));
        assertEquals(37, com.github.tvbox.osc.ui.adapter.HomeContinueAdapter.parseProgressOrHidden("37"));
        assertEquals(100, com.github.tvbox.osc.ui.adapter.HomeContinueAdapter.parseProgressOrHidden("150"));

        // LiveRouteCooldown pickPrevBestIndex skips cooled routes cleanly
        com.github.tvbox.osc.util.LiveRouteCooldown cd = new com.github.tvbox.osc.util.LiveRouteCooldown(60_000L);
        java.util.List<String> urls = java.util.Arrays.asList("http://u0", "http://u1", "http://u2");
        cd.markFailed("http://u1", 1000L);
        assertEquals(0, cd.pickPrevBestIndex(urls, 2, 2000L));
        cd.markFailed("http://u0", 1000L);
        cd.markFailed("http://u2", 1000L);
        assertEquals(1, cd.pickPrevBestIndex(urls, 2, 2000L));

        // Default EPG fallback uses self-hosted HTTPS proxy
        org.junit.Assert.assertTrue(
                LivePlayActivity.DEFAULT_EPG_ADDRESS.startsWith("https://api.ponyo.fun/epg")
        );
        org.junit.Assert.assertTrue(
                LivePlayActivity.supportsPerChannelEpgQuery("https://api.ponyo.fun/epg")
        );
        org.junit.Assert.assertTrue(
                LivePlayActivity.supportsPerChannelEpgQuery("https://api.ponyo.fun/epg?ch={name}&date={date}")
        );
        org.junit.Assert.assertFalse(
                LivePlayActivity.supportsPerChannelEpgQuery("https://example.com/guide.xml")
        );
    }
}
