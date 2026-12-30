package com.github.tvbox.osc;

import com.github.tvbox.osc.server.RemoteServer;
import com.github.tvbox.osc.util.Proxy;

import org.junit.Test;

import java.io.File;
import java.util.HashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class V3212DeepUpgradesTest {

    @Test
    public void proxyResolveRedirectHandlesRelativeAndAbsolute() {
        assertEquals(
                "https://cdn.example.com/live/stream.m3u8",
                Proxy.resolveRedirectUrl("https://cdn.example.com/api/play?id=1", "/live/stream.m3u8")
        );
        assertEquals(
                "https://other.example.com/v2.m3u8",
                Proxy.resolveRedirectUrl("https://cdn.example.com/api/play", "https://other.example.com/v2.m3u8")
        );
        assertEquals(
                "https://cdn.example.com/api/play",
                Proxy.resolveRedirectUrl("https://cdn.example.com/api/play", null)
        );
        assertEquals(
                "https://cdn.example.com/api/play",
                Proxy.resolveRedirectUrl("https://cdn.example.com/api/play", "   ")
        );
    }

    @Test
    public void proxyRejectsMissingParamsWithoutThrowing() throws Exception {
        assertNull(Proxy.proxy(null));
        assertNull(Proxy.proxy(new HashMap<>()));
        assertNull(Proxy.itv(new HashMap<>()));
        assertNull(Proxy.removeBOMFromM3U8(new HashMap<>()));
    }

    @Test
    public void remoteServerPathWithinBaseBlocksTraversal() throws Exception {
        File root = File.createTempFile("ponyo_root_", "");
        root.delete();
        root.mkdirs();
        try {
            File inside = new File(root, "sub/file.txt");
            File outside = new File(root.getParentFile(), root.getName() + "_evil/file.txt");
            assertTrue(RemoteServer.isPathWithinBase(root, root));
            assertTrue(RemoteServer.isPathWithinBase(root, inside));
            assertFalse(RemoteServer.isPathWithinBase(root, outside));
        } finally {
            root.delete();
        }
    }
}
