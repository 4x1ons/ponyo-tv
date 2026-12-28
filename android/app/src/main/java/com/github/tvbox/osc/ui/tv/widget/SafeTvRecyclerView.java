package com.github.tvbox.osc.ui.tv.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

import com.owen.tvrecyclerview.widget.TvRecyclerView;

/**
 * TvRecyclerView wrapper hardened against concurrent adapter mutations during TV DPAD scrolling:
 * - Guards getChildDrawingOrder() when focused child detaches mid-scroll (fixes -1 index crash).
 * - Catches transient IndexOutOfBoundsException in onLayout() and focusSearch().
 * - Scrolls up smoothly when DPAD_UP hits top of visible children while more content sits above.
 */
public class SafeTvRecyclerView extends TvRecyclerView {

    public SafeTvRecyclerView(Context context) {
        super(context);
    }

    public SafeTvRecyclerView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SafeTvRecyclerView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
    }

    @Override
    protected int getChildDrawingOrder(int childCount, int i) {
        View focused = getFocusedChild();
        if (focused == null) {
            return i;
        }
        int index = indexOfChild(focused);
        if (index < 0 || index >= childCount) {
            return i;
        }
        if (i == childCount - 1) {
            return Math.min(index, i);
        }
        if (index == i) {
            return childCount - 1;
        }
        return i;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        try {
            super.onLayout(changed, l, t, r, b);
        } catch (IndexOutOfBoundsException ignored) {
        }
    }

    @Override
    public View focusSearch(View focused, int direction) {
        View result;
        try {
            result = super.focusSearch(focused, direction);
        } catch (IndexOutOfBoundsException e) {
            return focused;
        }
        if (result == null && direction == View.FOCUS_UP && canScrollVertically(-1)) {
            int dy = -Math.max(120, getHeight() / 2);
            scrollBy(0, dy);
            return focused != null ? focused : findFirstVisibleFocusableChild();
        }
        return result;
    }

    private View findFirstVisibleFocusableChild() {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child != null && child.getVisibility() == View.VISIBLE && child.isFocusable()) {
                return child;
            }
        }
        return null;
    }
}
