package com.github.tvbox.osc.util;

import android.graphics.Outline;
import android.os.Build;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.TextView;

import com.github.tvbox.osc.R;

/** Shared layout behavior for clean below-poster cards (zero dark scrim covering artwork). */
public final class PosterCardLayout {
    private PosterCardLayout() {
    }

    /**
     * Enforce hardware rounded-rect outline clipping from API 21+.
     * The XML attribute android:clipToOutline only took effect on API 31+,
     * which caused square poster bitmaps to poke out of rounded focus rings on Android TV 9/10/11.
     */
    public static void applyRoundedOutline(View target, float radiusPx) {
        if (target == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        final float safeRadius = Math.max(0f, radiusPx);
        Object tagged = target.getTag(R.id.tag_poster_outline_radius);
        if (tagged instanceof Float && Math.abs(((Float) tagged) - safeRadius) < 0.01f && target.getClipToOutline()) {
            return;
        }
        target.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), safeRadius);
            }
        });
        target.setClipToOutline(true);
        target.setTag(R.id.tag_poster_outline_radius, safeRadius);
    }

    /** Bind the shared title and subtitle hierarchy and enforce hardware rounded clipping. */
    public static void apply(View card, PosterMetaFormatter.Meta meta) {
        if (card == null || meta == null) return;

        View frame = card.findViewById(R.id.mItemFrame);
        if (frame != null) {
            applyRoundedOutline(frame, card.getResources().getDimension(R.dimen.cinema_poster_radius));
        } else {
            View thumb = card.findViewById(R.id.ivThumb);
            if (thumb != null) {
                applyRoundedOutline(thumb, card.getResources().getDimension(R.dimen.cinema_mini_poster_radius));
            }
        }

        TextView title = card.findViewById(R.id.tvName);
        TextView subtitle = card.findViewById(R.id.tvNote);
        if (title != null) title.setText(meta.title);
        if (subtitle != null) {
            subtitle.setText(meta.subtitle);
            subtitle.setVisibility(TextUtils.isEmpty(meta.subtitle) ? View.GONE : View.VISIBLE);
        }
    }
}
