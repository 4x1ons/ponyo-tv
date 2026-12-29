package com.github.tvbox.osc.server;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RemoteServerLoopbackTest {
    @Test
    public void recognizesIpv4MappedIpv6Loopback() {
        assertTrue(RemoteServer.isLoopbackAddress("127.0.0.1"));
        assertTrue(RemoteServer.isLoopbackAddress("::1"));
        assertTrue(RemoteServer.isLoopbackAddress("::ffff:127.0.0.1"));
        assertTrue(RemoteServer.isLoopbackAddress("::FFFF:127.0.0.1%lo"));
        assertFalse(RemoteServer.isLoopbackAddress("192.168.1.20"));
        assertFalse(RemoteServer.isLoopbackAddress("::ffff:192.168.1.20"));
    }
}
