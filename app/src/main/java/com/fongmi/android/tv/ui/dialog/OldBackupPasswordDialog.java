package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.utils.ResUtil;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** Requests the legacy password only after a downloaded archive is identified as encrypted. */
public final class OldBackupPasswordDialog {

    public interface Callback {
        void onPassword(char[] password);
    }

    private OldBackupPasswordDialog() { }

    public static androidx.appcompat.app.AlertDialog request(Context context, androidx.lifecycle.LifecycleOwner owner, Callback callback, Runnable onDismiss) {
        if (owner.getLifecycle().getCurrentState() == androidx.lifecycle.Lifecycle.State.DESTROYED) {
            onDismiss.run();
            return null;
        }
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        int padding = ResUtil.dp2px(20);
        root.setPadding(padding, ResUtil.dp2px(8), padding, 0);
        EditText input = new EditText(context);
        input.setHint(R.string.backup_password_hint);
        input.setSingleLine(true);
        input.setSelectAllOnFocus(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.backup_password_enter_title)
                .setView(root)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        final boolean[] delivered = {false};
        dialog.setOnShowListener(ignored -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String value = input.getText().toString();
            if (value.length() < 8) {
                input.setError(context.getString(R.string.backup_password_too_short));
                input.requestFocus();
                return;
            }
            char[] secret = new char[value.length()];
            value.getChars(0, value.length(), secret, 0);
            try {
                if (callback != null) callback.onPassword(secret);
                delivered[0] = true;
            } finally {
                if (!delivered[0]) java.util.Arrays.fill(secret, '\0');
                input.getText().clear();
                dialog.dismiss();
            }
        }));
        androidx.lifecycle.LifecycleEventObserver observer = (source, event) -> {
            if (event == androidx.lifecycle.Lifecycle.Event.ON_DESTROY) dialog.dismiss();
        };
        owner.getLifecycle().addObserver(observer);
        dialog.setOnDismissListener(ignored -> {
            owner.getLifecycle().removeObserver(observer);
            input.getText().clear();
            if (!delivered[0] && onDismiss != null) onDismiss.run();
        });
        try {
            dialog.show();
            return dialog;
        } catch (RuntimeException error) {
            owner.getLifecycle().removeObserver(observer);
            input.getText().clear();
            if (onDismiss != null) onDismiss.run();
            throw error;
        }
    }
}
