package com.github.tvbox.osc;

import com.github.tvbox.osc.player.ExoPlayer;
import com.github.tvbox.osc.ui.activity.LivePlayActivity;
import com.github.tvbox.osc.util.parser.Utils;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class V325AuditFixesTest {

    @Test
    public void computeEpgProgressPercentClampsAndRejectsInvalidRanges() {
        assertEquals(-1, LivePlayActivity.computeEpgProgressPercent(0L, 1000L, 500L));
        assertEquals(-1, LivePlayActivity.computeEpgProgressPercent(1000L, 1000L, 1000L));
        assertEquals(-1, LivePlayActivity.computeEpgProgressPercent(2000L, 3000L, 1000L));
        assertEquals(1, LivePlayActivity.computeEpgProgressPercent(1000L, 100_000L, 1001L));
        assertEquals(50, LivePlayActivity.computeEpgProgressPercent(1000L, 2000L, 1500L));
        assertEquals(100, LivePlayActivity.computeEpgProgressPercent(1000L, 2000L, 2500L));
    }

    @Test
    public void normalizeTrackLanguageAvoidsSubstringFalsePositives() {
        assertEquals("", ExoPlayer.normalizeTrackLanguage("Theatrical Mix"));
        assertEquals("", ExoPlayer.normalizeTrackLanguage("Smooth Stereo"));
        assertEquals("", ExoPlayer.normalizeTrackLanguage("with commentary"));
        assertEquals("泰语", ExoPlayer.normalizeTrackLanguage("th"));
        assertEquals("泰语", ExoPlayer.normalizeTrackLanguage("tha stereo"));
        assertEquals("泰语", ExoPlayer.normalizeTrackLanguage("Thai Audio"));
        assertEquals("国语", ExoPlayer.normalizeTrackLanguage("zh-CN"));
        assertEquals("粤语", ExoPlayer.normalizeTrackLanguage("yue"));
        assertEquals("英语", ExoPlayer.normalizeTrackLanguage("eng"));
        assertEquals("日语", ExoPlayer.normalizeTrackLanguage("jpn"));
        assertEquals("韩语", ExoPlayer.normalizeTrackLanguage("kor"));
    }

    @Test
    public void bilibiliRefererAndWatchNextHelpersWorkOnJvm() {
        assertFalse(Utils.UaWinChrome.startsWith(" "));
        org.junit.Assert.assertTrue(Utils.isVip("https://www.bilibili.com/video/BV1xx411c7mD"));
        org.junit.Assert.assertTrue(
                com.github.tvbox.osc.util.TvWatchNextHelper.shouldPublishWatchNext(120_000L, 1_800_000L)
        );
    }
}
