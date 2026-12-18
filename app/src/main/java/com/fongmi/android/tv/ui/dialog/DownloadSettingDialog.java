package com.fongmi.android.tv.ui.dialog;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.setting.DownloadSetting;

/** 设置页的下载器选择：应用内下载器或 1DM+，并可控制 1DM+ 是否强制打开编辑器。 */
public final class DownloadSettingDialog {

    private DownloadSettingDialog() {
    }

    public static void show(Fragment fragment, Runnable changed) {
        CharSequence[] items = labels(fragment.getString(R.string.download_manager_app), fragment.getString(R.string.download_manager_1dm));
        ChoiceDialog.showSingle(fragment, R.string.setting_download_manager, items, DownloadSetting.getDownloader(), which -> {
            DownloadSetting.putDownloader(which);
            if (which == DownloadSetting.ONE_DM_PLUS) showForceEditor(fragment, changed);
            else if (changed != null) changed.run();
        });
    }

    public static void show(FragmentActivity activity, Runnable changed) {
        CharSequence[] items = labels(activity.getString(R.string.download_manager_app), activity.getString(R.string.download_manager_1dm));
        ChoiceDialog.showSingle(activity, R.string.setting_download_manager, items, DownloadSetting.getDownloader(), which -> {
            DownloadSetting.putDownloader(which);
            if (which == DownloadSetting.ONE_DM_PLUS) showForceEditor(activity, changed);
            else if (changed != null) changed.run();
        });
    }

    private static CharSequence[] labels(String app, String oneDm) {
        return new CharSequence[]{app, oneDm};
    }

    private static void showForceEditor(Fragment fragment, Runnable changed) {
        ChoiceDialog.showSingle(fragment, R.string.download_manager_1dm_editor, new CharSequence[]{
                fragment.getString(R.string.download_manager_1dm_direct),
                fragment.getString(R.string.download_manager_1dm_force)
        }, DownloadSetting.isForceEditor() ? 1 : 0, which -> {
            DownloadSetting.putForceEditor(which == 1);
            if (changed != null) changed.run();
        });
    }

    private static void showForceEditor(FragmentActivity activity, Runnable changed) {
        ChoiceDialog.showSingle(activity, R.string.download_manager_1dm_editor, new CharSequence[]{
                activity.getString(R.string.download_manager_1dm_direct),
                activity.getString(R.string.download_manager_1dm_force)
        }, DownloadSetting.isForceEditor() ? 1 : 0, which -> {
            DownloadSetting.putForceEditor(which == 1);
            if (changed != null) changed.run();
        });
    }

    public static String summary(android.content.Context context) {
        if (!DownloadSetting.isOneDmPlus()) return context.getString(R.string.download_manager_app);
        return context.getString(DownloadSetting.isForceEditor()
                ? R.string.download_manager_1dm_force
                : R.string.download_manager_1dm_direct);
    }
}
