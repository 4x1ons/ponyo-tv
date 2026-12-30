package com.github.tvbox.osc;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class V3213UxPolishTest {

    private static String readProjectFile(String relativePath) throws IOException {
        File cwd = new File(".").getAbsoluteFile();
        File candidate = new File(cwd, relativePath);
        if (!candidate.exists()) {
            candidate = new File(cwd, "app/" + relativePath);
        }
        if (!candidate.exists()) {
            candidate = new File(cwd, "android/app/" + relativePath);
        }
        assertTrue("Expected file to exist: " + relativePath + " (cwd=" + cwd + ")", candidate.exists());
        return new String(Files.readAllBytes(candidate.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void posterOutlinesUseJavaClipAndMmTokens() throws IOException {
        String posterCardLayout = readProjectFile("src/main/java/com/github/tvbox/osc/util/PosterCardLayout.java");
        assertTrue(posterCardLayout.contains("setClipToOutline(true)"));
        assertTrue(posterCardLayout.contains("ViewOutlineProvider"));
        assertTrue(posterCardLayout.contains("R.dimen.cinema_poster_radius"));
        assertTrue(posterCardLayout.contains("R.dimen.cinema_mini_poster_radius"));

        String continueAdapter = readProjectFile("src/main/java/com/github/tvbox/osc/ui/adapter/HomeContinueAdapter.java");
        assertTrue(continueAdapter.contains("applyRoundedOutline"));

        String surface = readProjectFile("src/main/res/drawable/ponyo_poster_surface.xml");
        String focusRing = readProjectFile("src/main/res/drawable/bg_poster_focus_ring.xml");
        String cardState = readProjectFile("src/main/res/drawable/md3_poster_card_state.xml");
        assertTrue(surface.contains("@dimen/cinema_poster_radius"));
        assertTrue(focusRing.contains("@dimen/cinema_poster_radius"));
        assertTrue(focusRing.contains("@dimen/cinema_focus_stroke"));
        assertTrue(cardState.contains("@dimen/cinema_poster_radius"));
        assertTrue(cardState.contains("@dimen/cinema_focus_stroke"));
        assertFalse(surface.contains("14dp"));
        assertFalse(focusRing.contains("14dp"));
        assertFalse(cardState.contains("14dp"));

        String hotVodItem = readProjectFile("src/main/res/layout/item_user_hot_vod.xml");
        assertTrue(hotVodItem.contains("android:foreground=\"@drawable/bg_poster_focus_ring\""));
        int fgIdx = hotVodItem.indexOf("android:foreground=\"@drawable/bg_poster_focus_ring\"");
        int frameIdx = hotVodItem.indexOf("android:id=\"@+id/mItemFrame\"");
        assertTrue("Focus ring must live on outer unclipped container before mItemFrame", fgIdx >= 0 && frameIdx > fgIdx);
    }

    @Test
    public void homeTopBarTypographyScaledForTenFootUi() throws IOException {
        String sortItem = readProjectFile("src/main/res/layout/item_home_sort.xml");
        assertTrue(sortItem.contains("android:textSize=\"@dimen/ts_20\""));

        String homeXml = readProjectFile("src/main/res/layout/activity_home.xml");
        assertTrue(homeXml.contains("android:textSize=\"@dimen/ts_20\""));
        assertTrue(homeXml.contains("android:textSize=\"@dimen/ts_17\""));
        assertFalse(homeXml.contains("android:textSize=\"@dimen/ts_14\""));

        String homeJava = readProjectFile("src/main/java/com/github/tvbox/osc/ui/activity/HomeActivity.java");
        assertTrue(homeJava.contains("getDimension(R.dimen.ts_20)"));
        assertTrue(homeJava.contains("getDimension(R.dimen.ts_17)"));
    }

    @Test
    public void detailPageUsesFeatheredHeroAndFocusesPlayFirst() throws IOException {
        String detailXml = readProjectFile("src/main/res/layout/activity_detail.xml");
        assertTrue(detailXml.contains("android:background=\"@drawable/bg_hero_feather_left\""));
        assertTrue(detailXml.contains("android:background=\"@drawable/bg_hero_feather_bottom\""));
        assertTrue(detailXml.contains("android:layout_marginLeft=\"@dimen/vs_10_\""));
        assertFalse(detailXml.contains("layout_marginLeft=\"-10dp\""));

        String detailJava = readProjectFile("src/main/java/com/github/tvbox/osc/ui/activity/DetailActivity.java");
        assertTrue(detailJava.contains("loadHeroTopCrop"));
        assertTrue(detailJava.contains("focusPrimaryPlayAction()"));
        assertFalse(detailJava.contains("new View[]{tvPlay, tvQuickSearch, tvDes, tvCollect"));
        assertTrue(detailJava.contains("new View[]{tvPlay, tvQuickSearch, tvCollect"));
    }

    @Test
    public void liveSettingsDefaultInvisibleAndMascotsPreserved() throws IOException {
        String liveXml = readProjectFile("src/main/res/layout/activity_live_play.xml");
        int settingIdx = liveXml.indexOf("android:id=\"@+id/tvRightSettingLayout\"");
        assertTrue(settingIdx >= 0);
        String block = liveXml.substring(settingIdx, Math.min(liveXml.length(), settingIdx + 550));
        assertTrue("tvRightSettingLayout must default to invisible (not visible or gone)",
                block.contains("android:visibility=\"invisible\""));
        assertTrue(liveXml.contains("com.github.tvbox.osc.ui.tv.widget.PonyoTopBarView"));

        String historyXml = readProjectFile("src/main/res/layout/activity_history.xml");
        String collectXml = readProjectFile("src/main/res/layout/activity_collect.xml");
        String settingXml = readProjectFile("src/main/res/layout/activity_setting.xml");
        assertTrue(historyXml.contains("com.github.tvbox.osc.ui.tv.widget.PonyoTopBarView"));
        assertTrue(collectXml.contains("com.github.tvbox.osc.ui.tv.widget.PonyoTopBarView"));
        assertTrue(settingXml.contains("com.github.tvbox.osc.ui.tv.widget.PonyoTopBarView"));
        assertTrue(settingXml.contains("android:clipChildren=\"false\""));
    }

    @Test
    public void visualAlignmentInvariantsHoldAcrossScreens() throws IOException {
        String seriesGroup = readProjectFile("src/main/res/layout/item_series_group.xml");
        assertTrue(seriesGroup.contains("android:layout_height=\"@dimen/vs_36\""));
        assertTrue(seriesGroup.contains("android:textSize=\"@dimen/ts_15\""));

        String detailXml = readProjectFile("src/main/res/layout/activity_detail.xml");
        int grpIdx = detailXml.indexOf("android:id=\"@+id/mSeriesGroupView\"");
        assertTrue(grpIdx >= 0);
        String grpBlock = detailXml.substring(grpIdx, Math.min(detailXml.length(), grpIdx + 220));
        assertTrue(grpBlock.contains("android:layout_height=\"@dimen/vs_36\""));

        int flagIdx = detailXml.indexOf("android:id=\"@+id/mGridViewFlag\"");
        assertTrue(flagIdx >= 0);
        String flagBlock = detailXml.substring(flagIdx, Math.min(detailXml.length(), flagIdx + 220));
        assertTrue(flagBlock.contains("android:layout_height=\"@dimen/vs_40\""));

        String sortItem = readProjectFile("src/main/res/layout/item_home_sort.xml");
        assertFalse(sortItem.contains("layout_constraintVertical_bias=\"0.47\""));

        String fastPill = readProjectFile("src/main/res/layout/item_fast_source_pill.xml");
        assertTrue(fastPill.contains("android:layout_height=\"@dimen/vs_38\""));
        assertTrue(fastPill.contains("android:textSize=\"@dimen/ts_15\""));
        String fastXml = readProjectFile("src/main/res/layout/activity_fast_search.xml");
        int fastWordIdx = fastXml.indexOf("android:id=\"@+id/mGridViewWord\"");
        assertTrue(fastWordIdx >= 0);
        assertTrue(fastXml.substring(fastWordIdx, Math.min(fastXml.length(), fastWordIdx + 220))
                .contains("android:layout_height=\"@dimen/vs_38\""));

        String historyXml = readProjectFile("src/main/res/layout/activity_history.xml");
        String collectXml = readProjectFile("src/main/res/layout/activity_collect.xml");
        assertFalse(historyXml.contains("android:layout_height=\"@dimen/vs_42\""));
        assertFalse(collectXml.contains("android:layout_height=\"@dimen/vs_42\""));

        String modelXml = readProjectFile("src/main/res/layout/fragment_model.xml");
        assertTrue(modelXml.contains("android:paddingTop=\"@dimen/vs_20\""));
        assertFalse(modelXml.contains("android:paddingTop=\"@dimen/md3_space_2\""));
        assertTrue(modelXml.contains("android:text=\"订阅与启动\"\n                android:textColor=\"@color/md3_on_surface\"\n                android:textSize=\"@dimen/ts_22\"")
                || modelXml.contains("android:text=\"订阅与启动\"\r\n                android:textColor=\"@color/md3_on_surface\"\r\n                android:textSize=\"@dimen/ts_22\""));
    }
}
