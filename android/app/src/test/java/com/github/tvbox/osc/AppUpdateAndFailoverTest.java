package com.github.tvbox.osc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.util.AppUpdateChecker;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public class AppUpdateAndFailoverTest {

    @Test
    public void fallbackSubscriptionUrlMatchesPrimaryOnly() {
        assertEquals(
                ApiConfig.BACKUP_SUBSCRIPTION_URL,
                ApiConfig.getFallbackSubscriptionUrl(ApiConfig.PRIMARY_SUBSCRIPTION_URL)
        );
        assertEquals(
                ApiConfig.BACKUP_SUBSCRIPTION_URL,
                ApiConfig.getFallbackSubscriptionUrl(ApiConfig.PRIMARY_SUBSCRIPTION_URL + "?t=123")
        );
        assertEquals(
                ApiConfig.BACKUP_LIVE_URL,
                ApiConfig.getFallbackSubscriptionUrl(ApiConfig.PRIMARY_LIVE_URL)
        );
        assertEquals(
                ApiConfig.BACKUP_LIVE_URL,
                ApiConfig.getFallbackSubscriptionUrl(ApiConfig.PRIMARY_LIVE_URL + "?v=2")
        );
        assertNull(ApiConfig.getFallbackSubscriptionUrl("https://example.com/ponyo.json"));
        assertNull(ApiConfig.getFallbackSubscriptionUrl(null));
        assertNull(ApiConfig.getFallbackSubscriptionUrl(""));
    }

    @Test
    public void trustedSelfHostedMainJarRequiresExactHostAndMd5() {
        assertTrue(ApiConfig.isTrustedSelfHostedMainJar(
                "https://api.ponyo.fun/assets/jar/spider.jar",
                "979a0f38641dc90f27fcb0f1209cf025"
        ));
        assertTrue(ApiConfig.isTrustedSelfHostedMainJar(
                "img+https://api.ponyo.fun/assets/jar/spider.jar?v=1",
                "979a0f38641dc90f27fcb0f1209cf025"
        ));
        assertFalse(ApiConfig.isTrustedSelfHostedMainJar(
                "https://api.ponyo.fun/assets/jar/spider.jar",
                ""
        ));
        assertFalse(ApiConfig.isTrustedSelfHostedMainJar(
                "https://api.ponyo.fun/assets/jar/spider.jar.evil",
                "979a0f38641dc90f27fcb0f1209cf025"
        ));
        assertFalse(ApiConfig.isTrustedSelfHostedMainJar(
                "https://evil.example.com/spider.jar",
                "979a0f38641dc90f27fcb0f1209cf025"
        ));
    }

    @Test
    public void slowRemoteScriptApiDetectionFiltersGithubMirrors() {
        assertTrue(ApiConfig.isSlowRemoteScriptApi("https://ghproxy.net/https://raw.githubusercontent.com/a/b.js"));
        assertTrue(ApiConfig.isSlowRemoteScriptApi("https://github.com/foo/bar.js"));
        assertTrue(ApiConfig.isSlowRemoteScriptApi("https://raw.githubusercontent.com/foo/bar.js"));
        assertFalse(ApiConfig.isSlowRemoteScriptApi("https://api.ponyo.fun/libs/douban.js"));
        assertFalse(ApiConfig.isSlowRemoteScriptApi("csp_AppYsV2"));
        assertFalse(ApiConfig.isSlowRemoteScriptApi(""));
        assertFalse(ApiConfig.isSlowRemoteScriptApi(null));
    }

    @Test
    public void parseUpdateInfoAndVersionComparisonWork() {
        String valid = "{"
                + "\"version_code\": 202612251,"
                + "\"version_name\": \"Ponyo-20261225-jx3.0.3\","
                + "\"apk_url\": \"https://api.ponyo.fun/releases/ponyo.apk\","
                + "\"sha256\": \"ABCDEF1234\","
                + "\"notes\": \"修复spider加载\","
                + "\"force\": true"
                + "}";
        AppUpdateChecker.UpdateInfo info = AppUpdateChecker.parseUpdateInfo(valid);
        assertNotNull(info);
        assertEquals(202612251, info.versionCode);
        assertEquals("Ponyo-20261225-jx3.0.3", info.versionName);
        assertEquals("https://api.ponyo.fun/releases/ponyo.apk", info.apkUrl);
        assertEquals("abcdef1234", info.sha256);
        assertEquals("修复spider加载", info.notes);
        assertTrue(info.force);

        assertTrue(AppUpdateChecker.hasNewerVersion(202612243, info));
        assertFalse(AppUpdateChecker.hasNewerVersion(202612251, info));
        assertFalse(AppUpdateChecker.hasNewerVersion(202612252, info));
        assertFalse(AppUpdateChecker.hasNewerVersion(202612243, null));

        assertNull(AppUpdateChecker.parseUpdateInfo(""));
        assertNull(AppUpdateChecker.parseUpdateInfo(null));
        assertNull(AppUpdateChecker.parseUpdateInfo("{bad json"));
        assertNull(AppUpdateChecker.parseUpdateInfo("{\"version_code\": 0, \"apk_url\": \"https://x/a.apk\"}"));
        assertNull(AppUpdateChecker.parseUpdateInfo("{\"version_code\": 10, \"apk_url\": \"ftp://x/a.apk\"}"));
    }

    @Test
    public void parseUpdateInfoSelectsAbiSpecificDirectApkWithUniversalFallback() {
        String abiJson = "{"
                + "\"version_code\": 202612281,"
                + "\"version_name\": \"Ponyo-20261228-jx3.0.4\","
                + "\"apk_url\": \"https://api.ponyo.fun/releases/univ.apk\","
                + "\"sha256\": \"0000\","
                + "\"apk_urls\": {"
                + "  \"arm64-v8a\": {\"url\": \"https://api.ponyo.fun/releases/v8a.apk\", \"backup_url\": \"https://github.com/o/r/releases/download/v3.0.4/v8a.apk\", \"sha256\": \"AAA\"},"
                + "  \"armeabi-v7a\": {\"url\": \"https://api.ponyo.fun/releases/v7a.apk\", \"backup_url\": \"https://github.com/o/r/releases/download/v3.0.4/v7a.apk\", \"sha256\": \"BBB\"},"
                + "  \"universal\": {\"url\": \"https://api.ponyo.fun/releases/univ.apk\", \"backup_url\": \"https://github.com/o/r/releases/download/v3.0.4/univ.apk\", \"sha256\": \"CCC\"}"
                + "}"
                + "}";
        AppUpdateChecker.UpdateInfo v8 = AppUpdateChecker.parseUpdateInfo(abiJson, new String[]{"arm64-v8a", "armeabi-v7a"});
        assertNotNull(v8);
        assertEquals("https://api.ponyo.fun/releases/v8a.apk", v8.apkUrl);
        assertEquals("https://github.com/o/r/releases/download/v3.0.4/v8a.apk", v8.backupApkUrl);
        assertEquals("aaa", v8.sha256);

        AppUpdateChecker.UpdateInfo v7 = AppUpdateChecker.parseUpdateInfo(abiJson, new String[]{"armeabi-v7a"});
        assertNotNull(v7);
        assertEquals("https://api.ponyo.fun/releases/v7a.apk", v7.apkUrl);
        assertEquals("bbb", v7.sha256);

        AppUpdateChecker.UpdateInfo univ = AppUpdateChecker.parseUpdateInfo(abiJson, new String[]{"x86_64"});
        assertNotNull(univ);
        assertEquals("https://api.ponyo.fun/releases/univ.apk", univ.apkUrl);
        assertEquals("ccc", univ.sha256);

        assertFalse(AppUpdateChecker.isValidApkContentType("text/html; charset=utf-8"));
        assertFalse(AppUpdateChecker.isValidApkContentType("application/xhtml+xml"));
        assertTrue(AppUpdateChecker.isValidApkContentType("application/vnd.android.package-archive"));
        assertTrue(AppUpdateChecker.isValidApkContentType("application/octet-stream"));
        assertTrue(AppUpdateChecker.isValidApkContentType(""));
    }

    @Test
    public void doubanPosterUrlsUpgradeToHighResPreservingSuffix() {
        assertEquals(
                "https://img3.doubanio.com/view/photo/l_ratio_poster/public/p2936060033.jpg@Referer=https://www.douban.com/",
                com.github.tvbox.osc.util.ImgUtil.upgradeHighResImageUrl(
                        "https://img3.doubanio.com/view/photo/s_ratio_poster/public/p2936060033.jpg@Referer=https://www.douban.com/"
                )
        );
        assertEquals(
                "https://img9.doubanio.com/view/photo/l_ratio_poster/public/p123.jpg",
                com.github.tvbox.osc.util.ImgUtil.upgradeHighResImageUrl(
                        "https://img9.doubanio.com/view/photo/m/public/p123.jpg"
                )
        );
        String other = "https://cdn.example.com/view/photo/s_ratio_poster/a.jpg";
        assertEquals(other, com.github.tvbox.osc.util.ImgUtil.upgradeHighResImageUrl(other));
    }

    @Test
    public void inlineImageHeadersDecodeSpacesAndNormalizeDoubanReferer() {
        assertEquals(
                "Mozilla/5.0 (Windows NT 10.0) A+B",
                com.github.tvbox.osc.util.ImgUtil.normalizeInlineHeaderValue("Mozilla/5.0%20(Windows%20NT%2010.0)%20A+B")
        );
        assertEquals(
                "https://movie.douban.com/",
                com.github.tvbox.osc.util.ImgUtil.normalizeDoubanReferer(
                        "https://img3.doubanio.com/view/photo/l_ratio_poster/public/p1.jpg",
                        "https://api.douban.com/"
                )
        );
        assertEquals(
                "https://api.douban.com/",
                com.github.tvbox.osc.util.ImgUtil.normalizeDoubanReferer(
                        "https://cdn.example.com/p1.jpg",
                        "https://api.douban.com/"
                )
        );
    }

    @Test
    public void sortDataSelectedFilterLabelsFollowFilterOrderAndSkipEmpty() {
        com.github.tvbox.osc.bean.MovieSort.SortData data = new com.github.tvbox.osc.bean.MovieSort.SortData("1", "电视剧筛选");
        com.github.tvbox.osc.bean.MovieSort.SortFilter f1 = new com.github.tvbox.osc.bean.MovieSort.SortFilter();
        f1.key = "type";
        f1.name = "类型";
        f1.values = new java.util.LinkedHashMap<>();
        f1.values.put("不限", "");
        f1.values.put("电视剧", "tv");
        f1.values.put("综艺", "show");

        com.github.tvbox.osc.bean.MovieSort.SortFilter f2 = new com.github.tvbox.osc.bean.MovieSort.SortFilter();
        f2.key = "genre";
        f2.name = "形式";
        f2.values = new java.util.LinkedHashMap<>();
        f2.values.put("不限", "");
        f2.values.put("悬疑", "mystery");
        f2.values.put("喜剧", "comedy");

        data.filters.add(f1);
        data.filters.add(f2);
        data.filterSelect.put("genre", "mystery");
        data.filterSelect.put("type", "tv");
        assertEquals(java.util.Arrays.asList("电视剧", "悬疑"), data.getSelectedFilterLabels());

        data.filterSelect.put("type", "");
        assertEquals(java.util.Collections.singletonList("悬疑"), data.getSelectedFilterLabels());

        data.filterSelect.clear();
        assertTrue(data.getSelectedFilterLabels().isEmpty());
    }

    @Test
    public void sha256HexMatchesKnownDigest() throws Exception {
        File tmp = File.createTempFile("ponyo_sha_test", ".bin");
        try {
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write("abc".getBytes(StandardCharsets.UTF_8));
            }
            assertEquals(
                    "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                    AppUpdateChecker.sha256Hex(tmp)
            );
        } finally {
            tmp.delete();
        }
    }
}
