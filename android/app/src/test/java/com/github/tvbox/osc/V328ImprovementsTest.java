package com.github.tvbox.osc;

import com.github.tvbox.osc.util.HlsCacheProxy;
import com.github.tvbox.osc.util.ImgUtil;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class V328ImprovementsTest {

    @Test
    public void shouldLookupHdPosterFiltersProperly() {
        assertTrue(ImgUtil.shouldLookupHdPoster("https://other.cdn.com/p.jpg", "沙丘2"));
        assertFalse(ImgUtil.shouldLookupHdPoster("https://img9.doubanio.com/view/photo/s_ratio_poster/public/p1.jpg", "沙丘2"));
        assertFalse(ImgUtil.shouldLookupHdPoster("https://api.ponyo.fun/poster?title=x", "沙丘2"));
        assertFalse(ImgUtil.shouldLookupHdPoster("https://other.cdn.com/p.jpg", " "));
        assertFalse(ImgUtil.shouldLookupHdPoster("https://other.cdn.com/p.jpg", "A"));
        assertFalse(ImgUtil.shouldLookupHdPoster("", "沙丘2"));
        assertFalse(ImgUtil.shouldLookupHdPoster("assets://placeholder.png", "沙丘2"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void hlsCacheProxyTrimsOversizedPlaylistsWhileKeepingActive() throws Exception {
        Field plField = HlsCacheProxy.class.getDeclaredField("playlists");
        plField.setAccessible(true);
        ConcurrentHashMap<String, List<String>> playlists =
                (ConcurrentHashMap<String, List<String>>) plField.get(null);
        playlists.clear();

        String active = "https://cdn.example.com/active.m3u8";
        for (int i = 0; i < 70; i++) {
            playlists.put("https://cdn.example.com/old_" + i + ".m3u8", Collections.emptyList());
        }
        playlists.put(active, Collections.emptyList());

        java.lang.reflect.Method trim = HlsCacheProxy.class.getDeclaredMethod("trimInMemoryMapsIfNeeded", String.class);
        trim.setAccessible(true);
        trim.invoke(null, active);

        assertEquals(1, playlists.size());
        assertTrue(playlists.containsKey(active));
        playlists.clear();
    }
}
