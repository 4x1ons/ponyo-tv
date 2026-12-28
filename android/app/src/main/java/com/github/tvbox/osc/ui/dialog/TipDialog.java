package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.content.DialogInterface;
import android.view.Gravity;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.tvbox.osc.R;

import org.jetbrains.annotations.NotNull;

public class TipDialog extends BaseDialog {

    public TipDialog(@NonNull @NotNull Context context, String tip, String left, String right, OnListener listener) {
        super(context);
        setContentView(R.layout.dialog_tip);
        setCanceledOnTouchOutside(false);
        ScrollView tipScrollView = findViewById(R.id.tipScrollView);
        TextView tipInfo = findViewById(R.id.tipInfo);
        TextView leftBtn = findViewById(R.id.leftBtn);
        TextView rightBtn = findViewById(R.id.rightBtn);
        String safeTip = tip == null ? "" : tip;
        tipInfo.setText(safeTip);
        tipInfo.setGravity(!safeTip.contains("\n") && safeTip.length() <= 20 ? Gravity.CENTER : Gravity.START);
        leftBtn.setText(left);
        rightBtn.setText(right);
        leftBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.left();
            }
        });
        rightBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.right();
            }
        });
        setOnShowListener(dialog -> leftBtn.post(() -> {
            leftBtn.requestFocus();
            if (tipScrollView != null) {
                boolean canScroll = tipScrollView.canScrollVertically(1) || tipScrollView.canScrollVertically(-1);
                tipScrollView.setFocusable(canScroll);
                tipScrollView.setNextFocusDownId(R.id.leftBtn);
                int upTarget = canScroll ? R.id.tipScrollView : R.id.leftBtn;
                leftBtn.setNextFocusUpId(upTarget);
                rightBtn.setNextFocusUpId(canScroll ? R.id.tipScrollView : R.id.rightBtn);
            }
        }));
        setOnCancelListener(new OnCancelListener() {
            @Override
            public void onCancel(DialogInterface dialog) {
                listener.cancel();
            }
        });
    }

    public interface OnListener {
        void left();

        void right();

        void cancel();
    }
}
