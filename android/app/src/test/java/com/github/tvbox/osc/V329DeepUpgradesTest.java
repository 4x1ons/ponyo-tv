package com.github.tvbox.osc;

import com.github.tvbox.osc.player.IjkMediaPlayer;
import com.github.tvbox.osc.player.TrackInfo;
import com.github.tvbox.osc.player.TrackInfoBean;
import com.github.tvbox.osc.server.RemoteServer;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.OkGoHelper;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import fi.iki.elonen.NanoHTTPD;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class V329DeepUpgradesTest {

    @Test
    public void normalizePosterTitleStripsNoiseTags() {
        assertEquals("沙丘2", ImgUtil.normalizePosterTitle("[4K]沙丘2(2024) HD中字"));
        assertEquals("流浪地球2", ImgUtil.normalizePosterTitle("流浪地球2（蓝光）1080p 国语"));
        assertEquals("繁花", ImgUtil.normalizePosterTitle("繁花"));
        assertEquals("", ImgUtil.normalizePosterTitle("   "));
    }

    @Test
    public void shouldLookupHdPosterAllowsEmptyUrlWithTitle() {
        assertTrue(ImgUtil.shouldLookupHdPoster("", "沙丘2"));
        assertTrue(ImgUtil.shouldLookupHdPoster(null, "[4K]沙丘2(2024)"));
        assertFalse(ImgUtil.shouldLookupHdPoster("https://img1.doubanio.com/view/photo/l_ratio_poster/public/p1.jpg", "沙丘2"));
        assertFalse(ImgUtil.shouldLookupHdPoster("https://api.ponyo.fun/poster?title=x", "沙丘2"));
        assertFalse(ImgUtil.shouldLookupHdPoster("", "A"));
    }

    @Test
    public void buildHlsResponseHandlesUnknownStatusCode() {
        NanoHTTPD.Response resp = RemoteServer.buildHlsResponse(new Object[]{
                999,
                "text/plain",
                new ByteArrayInputStream("err".getBytes(StandardCharsets.UTF_8)),
                3L
        });
        assertNotNull(resp);
        assertEquals(NanoHTTPD.Response.Status.INTERNAL_ERROR, resp.getStatus());
    }

    @Test
    public void hasAudioTrackValidatesRestoredIndex() {
        TrackInfo info = new TrackInfo();
        TrackInfoBean b1 = new TrackInfoBean();
        b1.index = 1;
        b1.name = "国语";
        TrackInfoBean b2 = new TrackInfoBean();
        b2.index = 3;
        b2.name = "粤语";
        info.addAudio(b1);
        info.addAudio(b2);
        assertTrue(IjkMediaPlayer.hasAudioTrack(info, 1));
        assertTrue(IjkMediaPlayer.hasAudioTrack(info, 3));
        assertFalse(IjkMediaPlayer.hasAudioTrack(info, 2));
        assertFalse(IjkMediaPlayer.hasAudioTrack(null, 1));
    }

    @Test
    public void getDohUrlSafelyRejectsOutOfRangeType() {
        assertEquals("", OkGoHelper.getDohUrl(0));
        assertEquals("", OkGoHelper.getDohUrl(-1));
        assertEquals("", OkGoHelper.getDohUrl(999));
    }
}
