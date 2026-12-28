package com.github.tvbox.osc.ui.tv.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.view.animation.PathInterpolatorCompat;

import com.github.tvbox.osc.R;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.util.MotionHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * 首页分类的左侧竖向磨砂筛选抽屉：与右侧 4 列海报并排展示。
 * 每个筛选维度按自然宽度自动换行排布胶囊标签，选中态原地刷新（零视图重建、零焦点抖动），
 * 并维护确定性的二维方向键矩阵：左边缘锁死、右边缘穿透至右侧海报、首行 ↑ 回到触发按钮、末行 ↓ 锁死。
 */
public class GridFilterPanel extends LinearLayout {
    public interface Callback {
        void change();
    }

    private static class ChipHolder {
        final TextView view;
        final String actualValue;

        ChipHolder(TextView view, String actualValue) {
            this.view = view;
            this.actualValue = actualValue;
        }
    }

    private final ScrollView filterScrollView;
    private final LinearLayout filterContent;
    private final List<List<TextView>> visualRows = new ArrayList<>();
    private final Map<String, List<ChipHolder>> groupChips = new HashMap<>();
    private final Rect tmpRect = new Rect();

    private MovieSort.SortData activeSortData;
    private TextView lastFocusedChip;
    private Callback changeCallback;
    private Runnable closeCallback;
    private Runnable upOutCallback;
    private Runnable downOutCallback;
    private Runnable rightOutCallback;

    public GridFilterPanel(Context context) {
        this(context, null);
    }

    public GridFilterPanel(Context context, AttributeSet attrs) {
        super(context, attrs);
        LayoutInflater.from(context).inflate(R.layout.view_grid_filter, this, true);
        filterScrollView = findViewById(R.id.filterScrollView);
        filterContent = findViewById(R.id.filterContent);
    }

    public void setOnChange(Callback callback) {
        changeCallback = callback;
    }

    public void setOnSelectClose(Runnable callback) {
        closeCallback = callback;
    }

    public void setOnUpOut(Runnable callback) {
        upOutCallback = callback;
    }

    public void setOnDownOut(Runnable callback) {
        downOutCallback = callback;
    }

    public void setOnRightOut(Runnable callback) {
        rightOutCallback = callback;
    }

    public boolean isPanelVisible() {
        return getVisibility() == View.VISIBLE;
    }

    public void showPanel() {
        setVisibility(View.VISIBLE);
        post(this::focusFirstFilter);
    }

    public void hidePanel() {
        setVisibility(View.GONE);
    }

    public void focusFirstFilter() {
        if (filterScrollView != null) {
            filterScrollView.scrollTo(0, 0);
        }
        if (!visualRows.isEmpty() && !visualRows.get(0).isEmpty()) {
            visualRows.get(0).get(0).requestFocus();
            return;
        }
        View target = findFocusableChild(filterContent);
        if (target != null) {
            target.requestFocus();
        }
    }

    public void focusLastOrFirstFilter() {
        if (lastFocusedChip != null
                && lastFocusedChip.isAttachedToWindow()
                && lastFocusedChip.isFocusable()
                && lastFocusedChip.getVisibility() == View.VISIBLE) {
            lastFocusedChip.requestFocus();
            return;
        }
        focusFirstFilter();
    }

    public void refreshSelectionStates() {
        if (activeSortData == null) {
            return;
        }
        Map<String, String> selects = activeSortData.filterSelect;
        for (Map.Entry<String, List<ChipHolder>> entry : groupChips.entrySet()) {
            String current = selects != null ? selects.get(entry.getKey()) : null;
            for (ChipHolder holder : entry.getValue()) {
                applyChipVisual(holder.view, isChipSelected(holder.actualValue, current));
            }
        }
    }

    public void setData(MovieSort.SortData sortData) {
        activeSortData = sortData;
        lastFocusedChip = null;
        filterContent.removeAllViews();
        visualRows.clear();
        groupChips.clear();
        if (sortData == null || sortData.filters == null) {
            return;
        }
        if (sortData.filterSelect == null) {
            sortData.filterSelect = new HashMap<>();
        }

        Context ctx = getContext();
        int innerWidthPx = AutoSizeUtils.mm2px(ctx, 328);
        int groupTopGapPx = AutoSizeUtils.mm2px(ctx, 12);
        int groupTitleBottomPx = AutoSizeUtils.mm2px(ctx, 6);
        int titleSizePx = AutoSizeUtils.mm2px(ctx, 13);
        int chipTextSizePx = AutoSizeUtils.mm2px(ctx, 14);
        int chipHeightPx = AutoSizeUtils.mm2px(ctx, 30);
        int minChipWidthPx = AutoSizeUtils.mm2px(ctx, 44);
        int chipPadHPx = AutoSizeUtils.mm2px(ctx, 12);
        int gapHPx = AutoSizeUtils.mm2px(ctx, 6);
        int gapVPx = AutoSizeUtils.mm2px(ctx, 6);
        int titleColor = Color.parseColor("#8A8480");

        TextPaint measurePaint = new TextPaint();
        measurePaint.setAntiAlias(true);
        measurePaint.setTextSize(chipTextSizePx);
        measurePaint.setTypeface(Typeface.DEFAULT_BOLD);

        int groupIndex = 0;
        for (MovieSort.SortFilter filter : sortData.filters) {
            if (filter == null || filter.values == null || filter.values.isEmpty()) {
                continue;
            }

            TextView header = new TextView(ctx);
            header.setText(filter.name != null ? filter.name : "");
            header.setTextSize(TypedValue.COMPLEX_UNIT_PX, titleSizePx);
            header.setTypeface(Typeface.DEFAULT_BOLD);
            header.setTextColor(titleColor);
            header.setIncludeFontPadding(false);
            header.setSingleLine(true);
            header.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            headerLp.topMargin = groupIndex == 0 ? 0 : groupTopGapPx;
            headerLp.bottomMargin = groupTitleBottomPx;
            filterContent.addView(header, headerLp);

            final String key = filter.key;
            String currentSelected = sortData.filterSelect.get(key);
            List<ChipHolder> holders = new ArrayList<>();
            groupChips.put(key, holders);

            LinearLayout currentRowLayout = null;
            List<TextView> currentRowViews = null;
            int currentRowIdx = -1;
            int currentRowWidth = 0;

            for (Map.Entry<String, String> entry : filter.values.entrySet()) {
                String label = entry.getKey() != null ? entry.getKey() : "";
                String actualValue = entry.getValue();
                int textW = (int) Math.ceil(measurePaint.measureText(label));
                int chipW = Math.min(innerWidthPx, Math.max(minChipWidthPx, textW + chipPadHPx * 2 + 2));

                if (currentRowLayout == null || (currentRowWidth > 0 && currentRowWidth + gapHPx + chipW > innerWidthPx)) {
                    currentRowLayout = new LinearLayout(ctx);
                    currentRowLayout.setOrientation(LinearLayout.HORIZONTAL);
                    currentRowLayout.setClipChildren(false);
                    currentRowLayout.setClipToPadding(false);
                    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                    );
                    if (currentRowViews != null) {
                        rowLp.topMargin = gapVPx;
                    }
                    filterContent.addView(currentRowLayout, rowLp);
                    currentRowViews = new ArrayList<>();
                    currentRowIdx = visualRows.size();
                    visualRows.add(currentRowViews);
                    currentRowWidth = 0;
                }

                final int rowIdx = currentRowIdx;
                final int colIdx = currentRowViews.size();
                final TextView chip = new TextView(ctx);
                chip.setText(label);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_PX, chipTextSizePx);
                chip.setGravity(Gravity.CENTER);
                chip.setSingleLine(true);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                chip.setIncludeFontPadding(false);
                chip.setPadding(chipPadHPx, 0, chipPadHPx, 0);
                chip.setMinimumWidth(minChipWidthPx);
                chip.setFocusable(true);
                chip.setClickable(true);

                applyChipVisual(chip, isChipSelected(actualValue, currentSelected));

                chip.setOnFocusChangeListener((v, hasFocus) -> {
                    if (hasFocus) {
                        lastFocusedChip = chip;
                        scrollChipIntoView(chip);
                    }
                    if (MotionHelper.isReduceMotion()) {
                        v.animate().cancel();
                        v.setScaleX(1.0f);
                        v.setScaleY(1.0f);
                        return;
                    }
                    v.animate().cancel();
                    v.animate()
                            .scaleX(hasFocus ? 1.04f : 1.0f)
                            .scaleY(hasFocus ? 1.04f : 1.0f)
                            .setDuration(120L)
                            .setInterpolator(PathInterpolatorCompat.create(0.05f, 0.7f, 0.1f, 1f))
                            .start();
                });

                chip.setOnKeyListener((v, keyCode, event) -> {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) {
                        return false;
                    }
                    if (rowIdx < 0 || rowIdx >= visualRows.size()) {
                        return false;
                    }
                    List<TextView> row = visualRows.get(rowIdx);
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        if (colIdx > 0 && colIdx - 1 < row.size()) {
                            row.get(colIdx - 1).requestFocus();
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        if (colIdx + 1 < row.size()) {
                            row.get(colIdx + 1).requestFocus();
                            return true;
                        }
                        if (rightOutCallback != null) {
                            rightOutCallback.run();
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        if (rowIdx == 0) {
                            if (upOutCallback != null) {
                                upOutCallback.run();
                            }
                            return true;
                        }
                        List<TextView> prev = visualRows.get(rowIdx - 1);
                        if (!prev.isEmpty()) {
                            prev.get(Math.min(colIdx, prev.size() - 1)).requestFocus();
                        }
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        if (rowIdx == visualRows.size() - 1) {
                            if (downOutCallback != null) {
                                downOutCallback.run();
                            }
                            return true;
                        }
                        List<TextView> next = visualRows.get(rowIdx + 1);
                        if (!next.isEmpty()) {
                            next.get(Math.min(colIdx, next.size() - 1)).requestFocus();
                        }
                        return true;
                    }
                    return false;
                });

                chip.setOnClickListener(v -> {
                    if (activeSortData == null || key == null) {
                        return;
                    }
                    if (activeSortData.filterSelect == null) {
                        activeSortData.filterSelect = new HashMap<>();
                    }
                    String current = activeSortData.filterSelect.get(key);
                    if (actualValue == null) {
                        return;
                    }
                    String nextSelected;
                    if (actualValue.isEmpty() || actualValue.equals(current)) {
                        activeSortData.filterSelect.remove(key);
                        nextSelected = null;
                    } else {
                        activeSortData.filterSelect.put(key, actualValue);
                        nextSelected = actualValue;
                    }
                    List<ChipHolder> group = groupChips.get(key);
                    if (group != null) {
                        for (ChipHolder h : group) {
                            applyChipVisual(h.view, isChipSelected(h.actualValue, nextSelected));
                        }
                    }
                    flushImmediateRefresh();
                    // 多维度连续筛选：不自动关闭面板，实时刷新右侧海报；仅外部显式设置 closeCallback 时收起
                    if (closeCallback != null) {
                        closeCallback.run();
                    }
                });

                LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(chipW, chipHeightPx);
                if (colIdx > 0) {
                    chipLp.leftMargin = gapHPx;
                }
                currentRowLayout.addView(chip, chipLp);
                currentRowViews.add(chip);
                holders.add(new ChipHolder(chip, actualValue));
                currentRowWidth += (colIdx > 0 ? gapHPx : 0) + chipW;
            }

            groupIndex++;
        }
    }

    private boolean isChipSelected(String actualValue, String currentSelected) {
        if (actualValue == null || actualValue.isEmpty()) {
            return currentSelected == null || currentSelected.isEmpty();
        }
        return actualValue.equals(currentSelected);
    }

    private void applyChipVisual(TextView chip, boolean selected) {
        Context ctx = getContext();
        chip.setBackgroundResource(selected
                ? R.drawable.bg_cinema_filter_option_selected
                : R.drawable.bg_cinema_filter_option);
        ColorStateList textColors = ContextCompat.getColorStateList(ctx,
                selected ? R.color.cinema_filter_option_selected_text : R.color.cinema_filter_option_text);
        if (textColors != null) {
            chip.setTextColor(textColors);
        }
        chip.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
    }

    private void scrollChipIntoView(View chip) {
        if (filterScrollView == null || filterContent == null || chip == null) {
            return;
        }
        filterScrollView.post(() -> {
            if (!chip.isAttachedToWindow()) {
                return;
            }
            int viewportH = filterScrollView.getHeight();
            if (viewportH <= 0) {
                return;
            }
            tmpRect.set(0, 0, chip.getWidth(), chip.getHeight());
            try {
                filterContent.offsetDescendantRectToMyCoords(chip, tmpRect);
            } catch (IllegalArgumentException ignored) {
                return;
            }
            int margin = AutoSizeUtils.mm2px(getContext(), 36);
            int scrollY = filterScrollView.getScrollY();
            int targetTop = tmpRect.top - margin;
            int targetBottom = tmpRect.bottom + margin;
            int maxScroll = Math.max(0, filterContent.getHeight() - viewportH);
            if (targetTop < scrollY) {
                filterScrollView.smoothScrollTo(0, Math.max(0, targetTop));
            } else if (targetBottom > scrollY + viewportH) {
                filterScrollView.smoothScrollTo(0, Math.min(maxScroll, targetBottom - viewportH));
            }
        });
    }

    private void flushImmediateRefresh() {
        if (changeCallback == null) {
            return;
        }
        changeCallback.change();
    }

    private View findFocusableChild(View view) {
        if (view == null) return null;
        if (view.isFocusable() && view.getVisibility() == View.VISIBLE) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = findFocusableChild(group.getChildAt(i));
                if (result != null) return result;
            }
        }
        return null;
    }
}
