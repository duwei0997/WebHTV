package com.fongmi.android.tv.setting;

import com.github.catvod.utils.Prefers;

/** 下载器选择及 1DM+ 调用选项。 */
public final class DownloadSetting {

    public static final int APP = 0;
    public static final int ONE_DM_PLUS = 1;
    private static final String KEY_DOWNLOADER = "download_downloader";
    private static final String KEY_FORCE_EDITOR = "download_1dm_force_editor";
    private static final String KEY_ADBLOCK = "download_adblock";

    private DownloadSetting() {
    }

    public static int getDownloader() {
        int value = Prefers.getInt(KEY_DOWNLOADER, APP);
        return value == ONE_DM_PLUS ? ONE_DM_PLUS : APP;
    }

    public static void putDownloader(int value) {
        Prefers.put(KEY_DOWNLOADER, value == ONE_DM_PLUS ? ONE_DM_PLUS : APP);
    }

    public static boolean isOneDmPlus() {
        return getDownloader() == ONE_DM_PLUS;
    }

    public static boolean isForceEditor() {
        return Prefers.getBoolean(KEY_FORCE_EDITOR, false);
    }

    public static void putForceEditor(boolean value) {
        Prefers.put(KEY_FORCE_EDITOR, value);
    }

    /** 仅控制 1DM+ 的 VOD HLS 下载是否先经过广告过滤代理；默认开启。 */
    public static boolean isAdblock() {
        return Prefers.getBoolean(KEY_ADBLOCK, true);
    }

    public static void putAdblock(boolean value) {
        Prefers.put(KEY_ADBLOCK, value);
    }
}
