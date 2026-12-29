package com.github.tvbox.osc;

import com.github.catvod.crawler.js.DrpySRuleManager;
import com.github.catvod.crawler.js.DrpySRuntime;
import com.github.tvbox.osc.util.HlsCacheProxy;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class V3210DeepUpgradesTest {

    @Test
    public void drpySRuntimeDefersDestroyUntilReleased() {
        DrpySRuntime rt = new DrpySRuntime();
        assertTrue(rt.retain());
        rt.destroy();
        assertTrue(rt.isPendingDestroy());
        assertFalse(rt.isDestroyed());
        assertFalse(rt.retain());
        rt.release();
        assertTrue(rt.isDestroyed());
    }

    @Test
    public void drpySRuleManagerSha256MatchesKnownVector() {
        assertEquals(
                "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
                DrpySRuleManager.sha256String("hello")
        );
        assertEquals("", DrpySRuleManager.sha256String(null));
    }

    @Test
    public void hlsCacheProxySkipsTmpFilesDuringEviction() throws Exception {
        File tmp = File.createTempFile("ponyo_test_", ".stream.tmp");
        File ts = File.createTempFile("ponyo_test_", ".ts");
        try {
            assertFalse(HlsCacheProxy.isEvictableCacheFile(tmp));
            assertTrue(HlsCacheProxy.isEvictableCacheFile(ts));
            assertFalse(HlsCacheProxy.isEvictableCacheFile(null));
        } finally {
            tmp.delete();
            ts.delete();
        }
    }
}
