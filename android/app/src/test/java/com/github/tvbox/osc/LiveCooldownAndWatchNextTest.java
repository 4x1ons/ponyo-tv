package com.github.tvbox.osc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.tvprovider.media.tv.TvContractCompat;

import com.github.tvbox.osc.util.LiveRouteCooldown;
import com.github.tvbox.osc.util.TvWatchNextHelper;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class LiveCooldownAndWatchNextTest {

    @Test
    public void liveRouteCooldownSkipsFailedAndExpiresOrClears() {
        LiveRouteCooldown cooldown = new LiveRouteCooldown(10_000L);
        List<String> urls = Arrays.asList("http://a/1.m3u8", "http://b/2.m3u8", "http://c/3.m3u8");
        long t0 = 1_000_000L;

        assertEquals(0, cooldown.pickInitialBestIndex(urls, 0, t0));
        assertEquals(1, cooldown.pickNextBestIndex(urls, 0, t0));

        cooldown.markFailed(urls.get(0), t0);
        cooldown.markFailed(urls.get(1), t0);
        assertTrue(cooldown.isInCooldown(urls.get(0), t0 + 1_000L));
        assertTrue(cooldown.isInCooldown(urls.get(1), t0 + 1_000L));
        assertFalse(cooldown.isInCooldown(urls.get(2), t0 + 1_000L));

        // Initial & next selection skip cooled-down routes 0 and 1
        assertEquals(2, cooldown.pickInitialBestIndex(urls, 0, t0 + 1_000L));
        assertEquals(2, cooldown.pickNextBestIndex(urls, 0, t0 + 1_000L));

        // If all routes fail, fallback sequentially rather than getting stuck
        cooldown.markFailed(urls.get(2), t0);
        assertEquals(1, cooldown.pickNextBestIndex(urls, 0, t0 + 1_000L));

        // Success immediately clears cooldown
        cooldown.markSuccess(urls.get(1));
        assertFalse(cooldown.isInCooldown(urls.get(1), t0 + 1_000L));
        assertEquals(1, cooldown.pickNextBestIndex(urls, 0, t0 + 1_000L));

        // Cooldown expires after TTL
        assertFalse(cooldown.isInCooldown(urls.get(0), t0 + 10_001L));
    }

    @Test
    public void watchNextHelpersValidateThresholdsAndTitles() {
        assertFalse(TvWatchNextHelper.shouldPublishWatchNext(5_000L, 600_000L));
        assertFalse(TvWatchNextHelper.shouldPublishWatchNext(100_000L, 0L));
        assertTrue(TvWatchNextHelper.shouldPublishWatchNext(60_000L, 600_000L));
        assertFalse(TvWatchNextHelper.shouldPublishWatchNext(580_000L, 600_000L));

        assertEquals(
                TvContractCompat.PreviewProgramColumns.TYPE_TV_EPISODE,
                TvWatchNextHelper.computeWatchNextType(true)
        );
        assertEquals(
                TvContractCompat.PreviewProgramColumns.TYPE_MOVIE,
                TvWatchNextHelper.computeWatchNextType(false)
        );

        assertEquals("繁花 · 第03集", TvWatchNextHelper.buildDisplayTitle("繁花", "第03集"));
        assertEquals("繁花", TvWatchNextHelper.buildDisplayTitle("繁花", ""));
        assertEquals("繁花", TvWatchNextHelper.buildDisplayTitle("繁花", "繁花"));
    }
}
