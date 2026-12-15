package com.fongmi.android.tv.ui.dialog;

import android.content.Context;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.utils.ResUtil;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** Asks for a portable backup password without retaining it after the operation. */
public final class BackupPasswordDialog {

    public interface Callback {
        void onPassword(char[] password);
    }

    private BackupPasswordDialog() { }

    public static void request(Context context, boolean confirm, Callback callback) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        int padding = ResUtil.dp2px(20);
        root.setPadding(padding, ResUtil.dp2px(8), padding, 0);
        EditText password = field(context, R.string.backup_password_hint);
        root.addView(password, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        EditText repeated = null;
        if (confirm) {
            repeated = field(context, R.string.backup_password_confirm_hint);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.topMargin = ResUtil.dp2px(8);
            root.addView(repeated, params);
        }
        EditText second = repeated;
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(confirm ? R.string.backup_password_create_title : R.string.backup_password_enter_title)
                .setView(root)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String value = password.getText().toString();
            if (value.length() < 8 && (confirm || !value.isEmpty())) {
                password.setError(context.getString(R.string.backup_password_too_short));
                password.requestFocus();
                return;
            }
            if (second != null && !value.equals(second.getText().toString())) {
                second.setError(context.getString(R.string.backup_password_mismatch));
                second.requestFocus();
                return;
            }
            if (callback != null) callback.onPassword(value.toCharArray());
            password.getText().clear();
            if (second != null) second.getText().clear();
            dialog.dismiss();
        }));
        dialog.show();
    }

    private static EditText field(Context context, int hint) {
        EditText input = new EditText(context);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setSelectAllOnFocus(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return input;
    }
}
