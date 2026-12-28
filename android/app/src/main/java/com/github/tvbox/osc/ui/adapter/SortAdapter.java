package com.github.tvbox.osc.ui.adapter;

import android.view.View;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.bean.MovieSort;
import com.github.tvbox.osc.util.MotionHelper;

import java.util.ArrayList;

/**
 * 首页分类导航适配器（无胶囊，仅自适应文字宽度的珊瑚下划线）：
 * - 未选未聚焦：60% 白字，隐藏下划线
 * - 已选未聚焦：纯白加粗 + 柔和半亮珊瑚细线
 * - 正在聚焦：珊瑚主色加粗 + 高亮加粗珊瑚下划线 + 轻微缩放
 *
 * 注意：禁止在 convert() 里覆盖 helper.itemView 的 OnFocusChangeListener，
 * 否则会抢占 TvRecyclerView 内部焦点监听导致 OnItemListener.onItemSelected 不触发。
 */
public class SortAdapter extends BaseQuickAdapter<MovieSort.SortData, BaseViewHolder> {
    public SortAdapter() {
        super(R.layout.item_home_sort, new ArrayList<>());
    }

    public static void applyTabVisualState(View itemView, boolean selected, boolean focused) {
        if (itemView == null) return;
        TextView title = itemView.findViewById(R.id.tvTitle);
        View bar = itemView.findViewById(R.id.sortSelectedBar);
        if (title != null) {
            if (focused) {
                title.setTextColor(ContextCompat.getColor(itemView.getContext(), R.color.md3_primary));
                title.getPaint().setFakeBoldText(true);
            } else if (selected) {
                title.setTextColor(0xFFFFFFFF);
                title.getPaint().setFakeBoldText(true);
            } else {
                title.setTextColor(0x99FFFFFF);
                title.getPaint().setFakeBoldText(false);
            }
            title.invalidate();
        }
        if (bar != null) {
            if (focused) {
                bar.setVisibility(View.VISIBLE);
                bar.setAlpha(1.0f);
                bar.setScaleY(1.20f);
            } else if (selected) {
                bar.setVisibility(View.VISIBLE);
                bar.setAlpha(0.58f);
                bar.setScaleY(0.72f);
            } else {
                bar.setVisibility(View.INVISIBLE);
                bar.setAlpha(0f);
                bar.setScaleY(1.0f);
            }
        }
        MotionHelper.applyFocusScale(itemView, focused);
        itemView.setSelected(selected);
    }

    @Override
    protected void convert(BaseViewHolder helper, MovieSort.SortData item) {
        TextView title = helper.getView(R.id.tvTitle);
        if (title != null) {
            title.setText(item == null ? "" : item.name);
        }
        boolean focused = helper.itemView.isFocused();
        boolean selected = item != null && item.select;
        applyTabVisualState(helper.itemView, selected, focused);
    }

    /** 同步数据状态与可见子项外观（无 notifyItemChanged 抖动与焦点丢失）。 */
    public void selectAndSyncVisible(RecyclerView rv, int position) {
        for (int i = 0; i < getData().size(); i++) {
            MovieSort.SortData item = getData().get(i);
            item.select = (i == position);
        }
        if (rv == null) return;
        for (int i = 0; i < rv.getChildCount(); i++) {
            View child = rv.getChildAt(i);
            if (child == null) continue;
            int adapterPos = rv.getChildAdapterPosition(child);
            boolean isSel = adapterPos == position;
            applyTabVisualState(child, isSel, child.isFocused());
        }
    }

    /** 更新当前分类的已选态，不抢占 RecyclerView 焦点。 */
    public void setSelectedPosition(int position) {
        for (int i = 0; i < getData().size(); i++) {
            MovieSort.SortData item = getData().get(i);
            boolean selected = i == position;
            if (item.select != selected) {
                item.select = selected;
                notifyItemChanged(i);
            }
        }
    }
}
