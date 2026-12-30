package com.github.tvbox.osc.ui.adapter;

import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.chad.library.adapter.base.BaseViewHolder;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.MotionHelper;

import java.util.ArrayList;

import me.jessyan.autosize.utils.AutoSizeUtils;

/** 首页「继续观看」横向左图右文卡片（保留完整 2:3 竖海报 + 珊瑚进度条）。 */
public class HomeContinueAdapter extends BaseQuickAdapter<Movie.Video, BaseViewHolder> {
    public HomeContinueAdapter() {
        super(R.layout.item_home_continue, new ArrayList<>());
    }

    public static int parseProgressOrHidden(String rawTag) {
        if (rawTag == null || rawTag.trim().isEmpty()) {
            return -1;
        }
        try {
            int parsed = Integer.parseInt(rawTag.trim());
            if (parsed <= 0) return -1;
            return Math.min(100, parsed);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    @Override
    protected void convert(BaseViewHolder helper, Movie.Video item) {
        MotionHelper.resetFocusScale(helper.itemView);
        String name = item != null && item.name != null ? item.name : "";
        String note = item != null && item.note != null ? item.note : "上次观看";
        helper.setText(R.id.tvContinueTitle, name);
        helper.setText(R.id.tvContinueNote, note);

        View delLayer = helper.getView(R.id.delFrameLayout);
        if (delLayer != null) {
            boolean showDel = HawkConfig.hotVodDelete && item != null && !TextUtils.isEmpty(item.id);
            delLayer.setVisibility(showDel ? View.VISIBLE : View.GONE);
        }

        ProgressBar pb = helper.getView(R.id.pbContinueProgress);
        if (pb != null) {
            int progress = item == null ? -1 : parseProgressOrHidden(item.tag);
            if (progress > 0) {
                pb.setVisibility(View.VISIBLE);
                pb.setProgress(progress);
                pb.setProgressDrawable(androidx.core.content.ContextCompat.getDrawable(
                        mContext, R.drawable.bg_cinema_coral_bar));
            } else {
                pb.setProgress(0);
                pb.setVisibility(View.GONE);
            }
        }

        ImageView thumb = helper.getView(R.id.ivContinueThumb);
        com.github.tvbox.osc.util.PosterCardLayout.applyRoundedOutline(
                thumb, mContext.getResources().getDimension(R.dimen.cinema_mini_poster_radius));
        int w = AutoSizeUtils.mm2px(mContext, 66);
        int h = AutoSizeUtils.mm2px(mContext, 98);
        int decodeW = Math.max(1, Math.round(w * 1.5f));
        int decodeH = Math.max(1, Math.round(h * 1.5f));
        String pic = item == null || item.pic == null ? "" : item.pic.trim();
        if (TextUtils.isEmpty(pic)) {
            thumb.setImageDrawable(ImgUtil.createImagePlaceholderDrawable(w, h, 0));
        } else {
            ImgUtil.load(pic, thumb, 0, decodeW, decodeH, name);
        }
    }
}
