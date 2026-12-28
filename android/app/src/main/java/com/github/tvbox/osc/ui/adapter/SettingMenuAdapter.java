package com.github.tvbox.osc.ui.adapter;

import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;

import java.util.ArrayList;

/**
 * 设置页左侧主菜单适配器。
 * 注意：禁止在 convert() 里覆写 helper.itemView 的 OnFocusChangeListener，
 * 否则会抢占 TvRecyclerView 内部焦点监听导致 onItemSelected() 不触发、右侧页面不切换。
 */
public class SettingMenuAdapter extends BaseQuickAdapter<String, BaseViewHolder> {
    private int selectedPosition;

    public SettingMenuAdapter() {
        super(R.layout.item_setting_menu, new ArrayList<>());
    }

    public static void applyItemVisualState(View itemView, boolean selected, boolean focused) {
        if (itemView == null) return;
        itemView.setSelected(selected);
        View stateRail = itemView.findViewById(R.id.stateRail);
        if (stateRail != null) {
            stateRail.setVisibility(selected && !focused ? View.VISIBLE : View.INVISIBLE);
        }
    }

    @Override
    protected void convert(BaseViewHolder helper, String item) {
        helper.setText(R.id.tvName, item);
        helper.addOnClickListener(R.id.tvName);
        boolean selected = helper.getLayoutPosition() == selectedPosition;
        applyItemVisualState(helper.itemView, selected, helper.itemView.hasFocus());
    }

    /** 直接同步可见子项选中态与指示竖条，不调用 notifyItemChanged 破坏遥控器焦点。 */
    public void selectAndSyncVisible(RecyclerView rv, int position) {
        this.selectedPosition = position;
        if (rv == null) return;
        for (int i = 0; i < rv.getChildCount(); i++) {
            View child = rv.getChildAt(i);
            if (child == null) continue;
            int adapterPos = rv.getChildAdapterPosition(child);
            applyItemVisualState(child, adapterPos == position, child.hasFocus());
        }
    }

    public void setSelectedPosition(int selectedPosition) {
        if (this.selectedPosition == selectedPosition) return;
        int previous = this.selectedPosition;
        this.selectedPosition = selectedPosition;
        if (previous >= 0 && previous < getItemCount()) notifyItemChanged(previous);
        if (selectedPosition >= 0 && selectedPosition < getItemCount()) notifyItemChanged(selectedPosition);
    }
}
