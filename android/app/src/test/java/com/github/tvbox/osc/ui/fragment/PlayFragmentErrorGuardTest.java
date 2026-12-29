package com.github.tvbox.osc.ui.fragment;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import xyz.doikki.videoplayer.player.VideoView;

public class PlayFragmentErrorGuardTest {
    @Test
    public void errorIdleAndCompletedAreInactive() {
        assertTrue(PlayFragment.isStateErrorOrInactive(VideoView.STATE_ERROR));
        assertTrue(PlayFragment.isStateErrorOrInactive(VideoView.STATE_IDLE));
        assertTrue(PlayFragment.isStateErrorOrInactive(VideoView.STATE_PLAYBACK_COMPLETED));
    }

    @Test
    public void playingPreparedAndPausedAreActive() {
        assertFalse(PlayFragment.isStateErrorOrInactive(VideoView.STATE_PLAYING));
        assertFalse(PlayFragment.isStateErrorOrInactive(VideoView.STATE_PREPARED));
        assertFalse(PlayFragment.isStateErrorOrInactive(VideoView.STATE_PAUSED));
        assertFalse(PlayFragment.isStateErrorOrInactive(VideoView.STATE_BUFFERED));
    }
}
