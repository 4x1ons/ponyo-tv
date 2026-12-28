package com.github.tvbox.osc;

import com.github.tvbox.osc.util.CrashLogHandler;
import com.github.tvbox.osc.util.PlaybackPrefsHelper;
import com.github.tvbox.osc.util.StoragePermissionHelper;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class V311AppUpgradesTest {

    @Test
    public void storagePermissionsSelectLegacyBelowApi33() {
        String[] expected = new String[]{
                StoragePermissionHelper.PERM_READ_EXTERNAL_STORAGE,
                StoragePermissionHelper.PERM_WRITE_EXTERNAL_STORAGE
        };
        assertArrayEquals(expected, StoragePermissionHelper.getMediaReadPermissions(29));
        assertArrayEquals(expected, StoragePermissionHelper.getMediaReadPermissions(32));
    }

    @Test
    public void storagePermissionsSelectMediaReadOnApi33Plus() {
        String[] expected = new String[]{
                StoragePermissionHelper.PERM_READ_MEDIA_VIDEO,
                StoragePermissionHelper.PERM_READ_MEDIA_AUDIO
        };
        assertArrayEquals(expected, StoragePermissionHelper.getMediaReadPermissions(33));
        assertArrayEquals(expected, StoragePermissionHelper.getMediaReadPermissions(34));
    }

    @Test
    public void clampSpeedHandlesEdgeCases() {
        assertEquals(1.0f, PlaybackPrefsHelper.clampSpeed(Float.NaN), 0.001f);
        assertEquals(1.0f, PlaybackPrefsHelper.clampSpeed(Float.POSITIVE_INFINITY), 0.001f);
        assertEquals(1.0f, PlaybackPrefsHelper.clampSpeed(0f), 0.001f);
        assertEquals(1.0f, PlaybackPrefsHelper.clampSpeed(-1.5f), 0.001f);
        assertEquals(0.5f, PlaybackPrefsHelper.clampSpeed(0.25f), 0.001f);
        assertEquals(3.0f, PlaybackPrefsHelper.clampSpeed(4.0f), 0.001f);
        assertEquals(1.5f, PlaybackPrefsHelper.clampSpeed(1.5f), 0.001f);
    }

    @Test
    public void buildSeriesTrackKeyUsesSeriesIdWhenAvailable() {
        assertEquals("srcA-vod123-track",
                PlaybackPrefsHelper.buildSeriesTrackKey("srcA", "vod123", "fallback-ep1"));
        assertEquals("fallback-ep1",
                PlaybackPrefsHelper.buildSeriesTrackKey("", "vod123", "fallback-ep1"));
        assertEquals("fallback-ep1",
                PlaybackPrefsHelper.buildSeriesTrackKey("srcA", null, "fallback-ep1"));
    }

    @Test
    public void summarizeCrashesJsonHandlesEmptyInvalidAndPopulated() {
        CrashLogHandler.CrashSummary empty = CrashLogHandler.summarizeCrashesJson("");
        assertEquals(0, empty.count);
        assertEquals("", empty.latestException);

        CrashLogHandler.CrashSummary invalid = CrashLogHandler.summarizeCrashesJson("{not-json");
        assertEquals(0, invalid.count);

        String sample = "{\"count\":2,\"crashes\":["
                + "{\"exception\":\"java.lang.IllegalStateException\",\"message\":\"boom\"},"
                + "{\"exception\":\"java.lang.NullPointerException\",\"message\":\"old\"}"
                + "]}";
        CrashLogHandler.CrashSummary populated = CrashLogHandler.summarizeCrashesJson(sample);
        assertEquals(2, populated.count);
        assertEquals("java.lang.IllegalStateException", populated.latestException);
        assertEquals("boom", populated.latestMessage);
    }
}
