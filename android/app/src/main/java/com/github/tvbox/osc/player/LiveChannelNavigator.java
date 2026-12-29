package com.github.tvbox.osc.player;

/** Pure-Java helpers for numeric TV channel preview formatting and indexing. */
public final class LiveChannelNavigator {
    private LiveChannelNavigator() {
    }

    public static String formatNumericPreview(int channelNumber, String channelName) {
        String num = Integer.toString(Math.max(0, channelNumber));
        if (channelName == null || channelName.trim().isEmpty()) {
            return num;
        }
        return num + " · " + channelName.trim();
    }

    public static int[] resolveNextChannel(
            int[] groupSizes,
            boolean[] groupLocked,
            int currentGroupIndex,
            int currentChannelIndex,
            int direction,
            boolean crossGroup) {
        if (groupSizes == null || groupSizes.length == 0) {
            return new int[]{0, 0};
        }
        int groupIdx = Math.max(0, Math.min(currentGroupIndex, groupSizes.length - 1));
        int curSize = Math.max(0, groupSizes[groupIdx]);
        int nextChannel;
        if (direction > 0) {
            nextChannel = currentChannelIndex + 1;
            if (nextChannel >= curSize) {
                nextChannel = 0;
                if (crossGroup && groupSizes.length > 1) {
                    int cand = groupIdx;
                    for (int attempts = 0; attempts < groupSizes.length; attempts++) {
                        cand = (cand + 1) % groupSizes.length;
                        if (cand != groupIdx
                                && !(groupLocked != null && cand < groupLocked.length && groupLocked[cand])
                                && groupSizes[cand] > 0) {
                            groupIdx = cand;
                            break;
                        }
                    }
                }
            }
        } else {
            nextChannel = currentChannelIndex - 1;
            if (nextChannel < 0) {
                if (crossGroup && groupSizes.length > 1) {
                    int cand = groupIdx;
                    for (int attempts = 0; attempts < groupSizes.length; attempts++) {
                        cand = (cand - 1 + groupSizes.length) % groupSizes.length;
                        if (cand != groupIdx
                                && !(groupLocked != null && cand < groupLocked.length && groupLocked[cand])
                                && groupSizes[cand] > 0) {
                            groupIdx = cand;
                            break;
                        }
                    }
                }
                nextChannel = Math.max(0, groupSizes[groupIdx] - 1);
            }
        }
        return new int[]{groupIdx, nextChannel};
    }
}
