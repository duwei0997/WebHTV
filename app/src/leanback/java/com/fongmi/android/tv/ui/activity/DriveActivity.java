package com.fongmi.android.tv.ui.activity;

import android.os.Bundle;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityDriveBinding;
import com.fongmi.android.tv.netdisk.NetDiskAccount;
import com.fongmi.android.tv.netdisk.NetDiskCodec;
import com.fongmi.android.tv.netdisk.NetDiskCredentialStore;
import com.fongmi.android.tv.netdisk.NetDiskEntry;
import com.fongmi.android.tv.netdisk.NetDiskSession;
import com.fongmi.android.tv.netdisk.NetDiskUrl;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.ui.adapter.DriveAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.dialog.NetDiskDialog;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

/**
 * TV 端全屏网盘页。样式参考 TVBox 的 DriveActivity：顶部标题 + 添加按钮 + 文件列表。
 *
 * <p>底层全部复用项目现成的 netdisk 包：账号清单与密码加密存储、列目录、播放代理地址，
 * 本页只负责 TV 全屏交互（焦点列表、返回导航）。
 */
public class DriveActivity extends BaseActivity implements DriveAdapter.OnClickListener {

    private ActivityDriveBinding mBinding;
    private DriveAdapter mAdapter;

    /** 当前浏览的账号；为 null 时显示已保存的账号列表。 */
    private NetDiskAccount browsing;
    private String currentPath = "";
    private boolean loading;

    public static void start(android.content.Context context) {
        context.startActivity(new android.content.Intent(context, DriveActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityDriveBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setAdapter(mAdapter = new DriveAdapter(this));
        mBinding.add.setOnClickListener(v -> NetDiskDialog.showAdd(this, this::showAccounts));
        showAccounts();
    }

    // ------------------------------------------------------------------ 账号列表

    private void showAccounts() {
        browsing = null;
        currentPath = "";
        mBinding.title.setText(R.string.net_disk_title);
        List<DriveAdapter.Item> list = new ArrayList<>();
        for (NetDiskAccount account : NetDiskCredentialStore.get().getAccounts()) {
            list.add(new DriveAdapter.Item(account.getDisplayName(), account.getType().id().toUpperCase(java.util.Locale.ROOT), true, account));
        }
        mBinding.path.setText(getString(R.string.net_disk_account_count, list.size()));
        mAdapter.addAll(list);
        mBinding.recycler.setSelectedPosition(0);
        mBinding.recycler.requestFocus();
    }

    // ------------------------------------------------------------------ 目录浏览

    private void load(String path) {
        if (browsing == null || loading) return;
        currentPath = path == null ? "" : path;
        loading = true;
        mBinding.path.setText(getString(R.string.net_disk_loading));
        Task.execute(() -> {
            try {
                List<NetDiskEntry> entries = NetDiskSession.get().list(browsing, currentPath);
                App.post(() -> {
                    loading = false;
                    mBinding.title.setText(R.string.net_disk_browse);
                    mBinding.path.setText(browsing.getDisplayName() + " / " + currentPath);
                    List<DriveAdapter.Item> list = new ArrayList<>();
                    for (NetDiskEntry entry : entries) {
                        list.add(new DriveAdapter.Item(entry.getName(), entry.isDirectory() ? "" : formatSize(entry.getSize()), entry.isDirectory(), entry));
                    }
                    mAdapter.addAll(list);
                    mBinding.recycler.setSelectedPosition(0);
                });
            } catch (Exception e) {
                App.post(() -> {
                    loading = false;
                    NetDiskSession.get().invalidate(browsing.getId());
                    mBinding.path.setText("");
                    Notify.show(getString(R.string.net_disk_connect_failed, describe(e)));
                });
            }
        });
    }

    // ------------------------------------------------------------------ 点击

    @Override
    public void onItemClick(DriveAdapter.Item item) {
        if (item.ref == null) return;
        if (browsing == null) {
            browsing = (NetDiskAccount) item.ref;
            load(browsing.getRoot());
            return;
        }
        NetDiskEntry entry = (NetDiskEntry) item.ref;
        if (entry.isDirectory()) {
            load(entry.getPath());
            return;
        }
        if (!entry.isPlayable()) {
            Notify.show(R.string.net_disk_not_playable);
            return;
        }
        String url = NetDiskUrl.toProxyUrl(Server.get().getAddress(true), browsing.getId(), entry.getPath());
        if (url.isEmpty()) {
            Notify.show(R.string.net_disk_incomplete);
            return;
        }
        VideoActivity.start(this, url);
    }

    @Override
    public boolean onItemLongClick(DriveAdapter.Item item) {
        if (browsing != null || item.ref == null) return false;
        NetDiskAccount account = (NetDiskAccount) item.ref;
        new MaterialAlertDialogBuilder(this)
                .setTitle(account.getDisplayName())
                .setItems(new CharSequence[]{getString(R.string.net_disk_edit), getString(R.string.net_disk_delete)}, (d, which) -> {
                    if (which == 0) NetDiskDialog.showEdit(this, account, this::showAccounts);
                    else confirmDelete(account);
                })
                .show();
        return true;
    }

    private void confirmDelete(NetDiskAccount account) {
        new MaterialAlertDialogBuilder(this)
                .setMessage(R.string.net_disk_delete_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    NetDiskCredentialStore.get().remove(account.getId());
                    NetDiskCredentialStore.removePassword(account.getId());
                    NetDiskCredentialStore.save();
                    NetDiskSession.get().invalidate(account.getId());
                    showAccounts();
                })
                .show();
    }

    // ------------------------------------------------------------------ 返回

    @Override
    protected void onBackInvoked() {
        if (browsing == null) {
            super.onBackInvoked();
        } else if (!NetDiskCodec.isRoot(currentPath)) {
            String parent = currentPath.contains(String.valueOf(browsing.getType().separator()))
                    ? NetDiskCodec.parent(currentPath, browsing.getType().separator()) : "";
            load(parent);
        } else {
            showAccounts();
        }
    }

    // ------------------------------------------------------------------ 工具

    private static String formatSize(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        if (bytes < 1024L * 1024 * 1024) return (bytes / 1024 / 1024) + " MB";
        return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1024.0 / 1024 / 1024);
    }

    private static String describe(Throwable error) {
        if (error == null) return "";
        String message = error.getMessage();
        if (message == null || message.isEmpty()) return error.getClass().getSimpleName();
        return message.length() > 120 ? message.substring(0, 120) : message;
    }
}
