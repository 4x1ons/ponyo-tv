package com.github.tvbox.osc.ui.tv.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.owen.tvrecyclerview.widget.V7GridLayoutManager;

/**
 * V7GridLayoutManager hardened against RecyclerView predictive-animation inconsistency crashes
 * when search results stream in while the user scrolls with the DPAD.
 */
public class SafeGridLayoutManager extends V7GridLayoutManager {

    public SafeGridLayoutManager(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SafeGridLayoutManager(Context context, int spanCount) {
        super(context, spanCount);
    }

    public SafeGridLayoutManager(Context context, int spanCount, int orientation, boolean reverseLayout) {
        super(context, spanCount, orientation, reverseLayout);
    }

    @Override
    public boolean supportsPredictiveItemAnimations() {
        return false;
    }

    @Override
    public void onLayoutChildren(RecyclerView.Recycler recycler, RecyclerView.State state) {
        try {
            super.onLayoutChildren(recycler, state);
        } catch (IndexOutOfBoundsException | IllegalArgumentException ignored) {
        }
    }

    @Override
    public int scrollHorizontallyBy(int dx, RecyclerView.Recycler recycler, RecyclerView.State state) {
        try {
            return super.scrollHorizontallyBy(dx, recycler, state);
        } catch (IndexOutOfBoundsException | IllegalArgumentException ignored) {
            return 0;
        }
    }

    @Override
    public int scrollVerticallyBy(int dy, RecyclerView.Recycler recycler, RecyclerView.State state) {
        try {
            return super.scrollVerticallyBy(dy, recycler, state);
        } catch (IndexOutOfBoundsException | IllegalArgumentException ignored) {
            return 0;
        }
    }

    @Override
    public View onFocusSearchFailed(View focused, int focusDirection,
                                    @NonNull RecyclerView.Recycler recycler,
                                    @NonNull RecyclerView.State state) {
        try {
            return super.onFocusSearchFailed(focused, focusDirection, recycler, state);
        } catch (IndexOutOfBoundsException | IllegalArgumentException ignored) {
            return focused;
        }
    }
}
