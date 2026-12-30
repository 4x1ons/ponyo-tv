package com.github.tvbox.osc;

import com.github.tvbox.osc.server.RemoteServer;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.viewmodel.SourceViewModel;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import fi.iki.elonen.NanoHTTPD;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class V3214StabilityAndUxTest {

    private static byte[] buildMinimalDexWithString(String value) {
        byte[] strBytes = value.getBytes(StandardCharsets.UTF_8);
        int stringIdsOff = 0x70;
        int stringDataOff = stringIdsOff + 4;
        int totalSize = stringDataOff + 1 + strBytes.length + 1;
        // Ensure >= 0x70
        byte[] dex = new byte[Math.max(totalSize, 0x80)];
        // magic "dex\n035\0"
        byte[] magic = "dex\n035\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(magic, 0, dex, 0, magic.length);
        // string_ids_size = 1 at 0x38
        putIntLE(dex, 0x38, 1);
        // string_ids_off = 0x70 at 0x3c
        putIntLE(dex, 0x3c, stringIdsOff);
        // string_ids[0] = stringDataOff
        putIntLE(dex, stringIdsOff, stringDataOff);
        // ULEB128 length (assumes < 128)
        dex[stringDataOff] = (byte) strBytes.length;
        System.arraycopy(strBytes, 0, dex, stringDataOff + 1, strBytes.length);
        dex[stringDataOff + 1 + strBytes.length] = 0;
        return dex;
    }

    private static void putIntLE(byte[] buf, int off, int v) {
        buf[off] = (byte) (v & 0xff);
        buf[off + 1] = (byte) ((v >>> 8) & 0xff);
        buf[off + 2] = (byte) ((v >>> 16) & 0xff);
        buf[off + 3] = (byte) ((v >>> 24) & 0xff);
    }

    private static String readRepoFile(String relativePath) throws Exception {
        File cwd = new File(System.getProperty("user.dir", "."));
        File candidate = new File(cwd, relativePath);
        if (!candidate.exists()) {
            candidate = new File(cwd.getParentFile(), relativePath);
        }
        assertTrue("Missing file: " + candidate.getAbsolutePath(), candidate.exists());
        return new String(Files.readAllBytes(candidate.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void protectedInitJarBlocksNativeGuardDex() throws Exception {
        Class<?> cls = Class.forName("com.github.catvod.crawler.ProtectedInitJar");
        Method m = cls.getDeclaredMethod("hasNativeGuardDex", byte[].class);
        m.setAccessible(true);

        byte[] dexNative = buildMinimalDexWithString("Lcom/github/catvod/spider/DexNative;");
        byte[] dexGuard = buildMinimalDexWithString("Lcom/github/catvod/spider/BaseSpiderGuard;");
        byte[] dexNormal = buildMinimalDexWithString("Lcom/github/catvod/spider/NormalSpider;");

        assertTrue((Boolean) m.invoke(null, (Object) dexNative));
        assertTrue((Boolean) m.invoke(null, (Object) dexGuard));
        assertFalse((Boolean) m.invoke(null, (Object) dexNormal));
    }

    @Test
    public void remoteServerSanitizesNullStatusProxyResponse() throws Exception {
        Method m = RemoteServer.class.getDeclaredMethod("sanitizeProxyResponse", NanoHTTPD.Response.class);
        m.setAccessible(true);

        NanoHTTPD.Response nullStatusResp = NanoHTTPD.newFixedLengthResponse(null, NanoHTTPD.MIME_PLAINTEXT, "bad");
        NanoHTTPD.Response sanitized = (NanoHTTPD.Response) m.invoke(null, nullStatusResp);
        assertNotNull(sanitized);
        assertEquals(NanoHTTPD.Response.Status.INTERNAL_ERROR, sanitized.getStatus());

        NanoHTTPD.Response okResp = NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, NanoHTTPD.MIME_PLAINTEXT, "ok");
        NanoHTTPD.Response passed = (NanoHTTPD.Response) m.invoke(null, okResp);
        assertEquals(NanoHTTPD.Response.Status.OK, passed.getStatus());
        passed.close();
        sanitized.close();

        NanoHTTPD.Response fromNull = (NanoHTTPD.Response) m.invoke(null, (Object) null);
        assertEquals(NanoHTTPD.Response.Status.INTERNAL_ERROR, fromNull.getStatus());
        fromNull.close();
    }

    @Test
    public void sourceViewModelFiltersAdultAndSportsReplays() {
        assertTrue(SourceViewModel.isFilteredHomeOrListTitle("女友的朋友"));
        assertTrue(SourceViewModel.isFilteredHomeOrListTitle("无修正动漫精选"));
        assertTrue(SourceViewModel.isFilteredHomeOrListTitle("12月30日26-27赛季英超联赛埃弗顿vs曼城"));
        assertFalse(SourceViewModel.isFilteredHomeOrListTitle("灌篮高手"));
        assertFalse(SourceViewModel.isFilteredHomeOrListTitle("绝杀慕尼黑"));
        assertFalse(SourceViewModel.isFilteredHomeOrListTitle("三体"));
    }

    @Test
    public void imgUtilResolveProxyUrlHandlesNormalAndEmptySafely() throws Exception {
        Method m = ImgUtil.class.getDeclaredMethod("resolveProxyUrl", String.class);
        m.setAccessible(true);
        assertEquals("", m.invoke(null, ""));
        assertEquals("https://example.com/poster.jpg", m.invoke(null, "https://example.com/poster.jpg"));
    }

    @Test
    public void searchActivityHotWordsFixAndUaApplied() throws Exception {
        String src = readRepoFile("src/main/java/com/github/tvbox/osc/ui/activity/SearchActivity.java");
        assertFalse("mGridViewWord must not call setHasFixedSize(true)", src.contains("mGridViewWord.setHasFixedSize(true)"));
        assertTrue("Hot word request should use UA.randomOne()", src.contains("UA.randomOne()"));
        assertTrue("setHotWordsData should request layout", src.contains("mGridViewWord.requestLayout()"));
        assertTrue("historyWordGrid should align top", src.contains("Gravity.FILL_HORIZONTAL | Gravity.TOP"));
    }

    @Test
    public void homeLayoutAnchorsFeaturedShelfAndRemovesTinyTs12() throws Exception {
        String homeXml = readRepoFile("src/main/res/layout/fragment_user.xml");
        assertTrue("heroSection must use layout_height=0dp", homeXml.contains("android:id=\"@+id/heroSection\"") && homeXml.contains("android:layout_height=\"0dp\""));
        assertTrue("heroSection must use layout_weight=1", homeXml.contains("android:layout_weight=\"1\""));
        assertTrue("homeScroll paddingBottom must be vs_22", homeXml.contains("android:paddingBottom=\"@dimen/vs_22\""));
        assertFalse("fragment_user.xml should not keep ts_12", homeXml.contains("@dimen/ts_12"));

        String historyXml = readRepoFile("src/main/res/layout/item_history_card.xml");
        assertFalse("item_history_card.xml should not keep ts_12", historyXml.contains("@dimen/ts_12"));
        assertTrue("selectionMark should use ts_14", historyXml.contains("android:textSize=\"@dimen/ts_14\""));
    }

    @Test
    public void sourceViewModelUsesSharedSpiderTimeoutExecutor() throws Exception {
        String src = readRepoFile("src/main/java/com/github/tvbox/osc/viewmodel/SourceViewModel.java");
        assertTrue(src.contains("SPIDER_TIMEOUT_EXECUTOR"));
        assertFalse("SourceViewModel must not spawn per-request single-thread executors", src.contains("Executors.newSingleThreadExecutor()"));
    }
}
