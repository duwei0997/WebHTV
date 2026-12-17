package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.content.Context;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.utils.ResUtil;

final class DeviceSelectDialogWindow {

    private DeviceSelectDialogWindow() {
    }

    static void configure(Context context, Dialog dialog, RecyclerView list, int itemCount) {
        if (context == null || dialog == null) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        boolean landscape = ResUtil.isLand(context);
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = Math.min(Math.round(ResUtil.getScreenWidth(context) * (landscape ? 0.68f : 0.90f)), ResUtil.dp2px(480));
        params.height = WindowManager.LayoutParams.WRAP_CONTENT;
        params.gravity = Gravity.CENTER;
        window.setAttributes(params);
        window.setLayout(params.width, params.height);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (list == null) return;
        ViewGroup.LayoutParams listParams = list.getLayoutParams();
        int wanted = ResUtil.dp2px(Math.max(1, itemCount) * 64);
        int maximum = Math.min(Math.round(ResUtil.getScreenHeight(context) * (landscape ? 0.62f : 0.55f)), ResUtil.dp2px(380));
        listParams.height = itemCount <= 0 ? 0 : Math.min(wanted, maximum);
        list.setLayoutParams(listParams);
    }
}
