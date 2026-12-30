package com.github.tvbox.osc;

import com.github.tvbox.osc.server.CacheRequestProcess;
import com.github.tvbox.osc.server.RemoteServer;
import com.github.tvbox.osc.subtitle.SubtitleLoader;
import com.github.tvbox.osc.util.parser.SuperParse;

import org.junit.Test;

import java.util.ArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class V3211DeepUpgradesTest {

    @Test
    public void cachePathMatchingIsExactOrPrefixSlash() {
        assertTrue(RemoteServer.isLoopbackOnlyPath("/cache"));
        assertTrue(RemoteServer.isLoopbackOnlyPath("/cache/item"));
        assertFalse(RemoteServer.isLoopbackOnlyPath("/cachefoo"));

        CacheRequestProcess proc = new CacheRequestProcess();
        assertTrue(proc.isRequest(null, "/cache"));
        assertTrue(proc.isRequest(null, "/cache/key"));
        assertFalse(proc.isRequest(null, "/cachefoo"));
        assertFalse(proc.isRequest(null, null));
    }

    @Test
    public void superParseEscapesScriptCloseAndResetsConfigs() {
        String escaped = SuperParse.escapeJsonForScript("\"</script><script>alert(1)\"");
        assertFalse(escaped.contains("</script>"));
        assertTrue(escaped.contains("<\\/script>"));

        SuperParse.flagWebJx.put("qq", new ArrayList<>());
        SuperParse.resetConfigs();
        assertTrue(SuperParse.flagWebJx.isEmpty());
    }

    @Test
    public void subtitleSafeCacheFileNameBlocksTraversalAndWhitelistExt() {
        String safe = SubtitleLoader.buildSafeCacheFileName(
                "https://example.com/sub?id=1",
                "../../evil/movie.ass"
        );
        assertFalse(safe.contains(".."));
        assertFalse(safe.contains("/"));
        assertFalse(safe.contains("\\"));
        assertTrue(safe.endsWith(".ass"));

        String unknownExt = SubtitleLoader.buildSafeCacheFileName(
                "https://example.com/sub?id=2",
                "../../payload.exe"
        );
        assertTrue(unknownExt.endsWith(".srt"));
        assertEquals(36, unknownExt.length()); // 32 hex md5 + ".srt"
    }
}
