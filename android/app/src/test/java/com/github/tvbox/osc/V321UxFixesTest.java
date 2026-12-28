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
                "https://gcore.jsdelivr.net/gh/fanmingming/live@main/tv/CCTV17.png",
                LivePlayActivity.resolvePrimaryLogoUrl("CCTV17", "https://logo.wyfc.qzz.io/cctv17.png")
        );
        assertEquals(
                "https://gcore.jsdelivr.net/gh/fanmingming/live@main/tv/CCTV5%2B.png",
                LivePlayActivity.resolvePrimaryLogoUrl("CCTV5P", null)
        );
        assertEquals(
                "https://custom.cdn.example/logo/cctv1.png",
                LivePlayActivity.resolvePrimaryLogoUrl("CCTV1", "https://custom.cdn.example/logo/cctv1.png")
        );
        assertEquals(
                "https://epg.112114.xyz/logo/CCTV17.png",
                LivePlayActivity.resolveFallbackLogoUrl("CCTV17", "https://gcore.jsdelivr.net/gh/fanmingming/live@main/tv/CCTV17.png")
        );
        assertNull(
                LivePlayActivity.resolveFallbackLogoUrl("CCTV17", "https://epg.112114.xyz/logo/CCTV17.png")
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
}
