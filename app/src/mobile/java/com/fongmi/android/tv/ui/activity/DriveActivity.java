package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityDriveBinding;
import com.fongmi.android.tv.netdisk.NetDiskAccount;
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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 与 TV 相同的账号/目录/播放功能，两个手机入口共用本页。 */
public class DriveActivity extends BaseActivity implements DriveAdapter.OnClickListener {
    private ActivityDriveBinding mBinding;
    private DriveAdapter mAdapter;
    private NetDiskAccount browsing;
    private String currentPath = "";
    private final ArrayDeque<String> parents = new ArrayDeque<>();
    private boolean loading;
    private int generation;

    public static void start(Context context) {
        context.startActivity(new Intent(context, DriveActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityDriveBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mBinding.recycler.setAdapter(mAdapter = new DriveAdapter(this));
        mBinding.toolbar.setNavigationOnClickListener(v -> onBackInvoked());
        mBinding.add.setOnClickListener(v -> NetDiskDialog.showAdd(this, this::showAccounts));
        showAccounts();
    }

    private boolean alive() {
        return !isFinishing() && !isDestroyed();
    }

    private void showAccounts() {
        if (!alive()) return;
        generation++;
        loading = false;
        browsing = null;
        currentPath = "";
        parents.clear();
        mBinding.toolbar.setTitle(R.string.net_disk_title);
        List<DriveAdapter.Item> list = new ArrayList<>();
        for (NetDiskAccount account : NetDiskCredentialStore.get().getAccounts()) {
            list.add(new DriveAdapter.Item(account.getDisplayName(),
                    account.getType().id().toUpperCase(Locale.ROOT), true, account));
        }
        mBinding.path.setText(getString(R.string.net_disk_account_count, list.size()));
        mAdapter.addAll(list);
        mBinding.recycler.scrollToPosition(0);
    }

    private void load(String path) {
        if (browsing == null) return;
        NetDiskAccount account = browsing;
        String requestedPath = path == null ? "" : path;
        int request = ++generation;
        currentPath = requestedPath;
        loading = true;
        mBinding.path.setText(R.string.net_disk_loading);
        mAdapter.addAll(new ArrayList<>());
        Task.execute(() -> {
            try {
                List<NetDiskEntry> entries = NetDiskSession.get().list(account, requestedPath);
                List<DriveAdapter.Item> list = new ArrayList<>();
                for (NetDiskEntry entry : entries) {
                    list.add(new DriveAdapter.Item(entry.getName(),
                            entry.isDirectory() ? "" : formatSize(entry.getSize()), entry.isDirectory(), entry));
                }
                App.post(() -> {
                    if (!alive() || request != generation) return;
                    loading = false;
                    mBinding.toolbar.setTitle(R.string.net_disk_browse);
                    mBinding.path.setText(account.getDisplayName() + " / " + requestedPath);
                    mAdapter.addAll(list);
                    mBinding.recycler.scrollToPosition(0);
                });
            } catch (Exception e) {
                App.post(() -> {
                    if (!alive() || request != generation) return;
                    loading = false;
                    NetDiskSession.get().invalidate(account.getId());
                    String message = getString(R.string.net_disk_connect_failed, describe(e));
                    mBinding.path.setText(message);
                    Notify.show(message);
                });
            }
        });
    }

    @Override
    public void onItemClick(DriveAdapter.Item item) {
        if (loading || item.ref == null) return;
        if (browsing == null) {
            browsing = (NetDiskAccount) item.ref;
            parents.clear();
            load(browsing.getRoot());
            return;
        }
        NetDiskEntry entry = (NetDiskEntry) item.ref;
        if (entry.isDirectory()) {
            parents.push(currentPath);
            load(entry.getPath());
        } else if (!entry.isPlayable()) {
            Notify.show(R.string.net_disk_not_playable);
        } else {
            String url = NetDiskUrl.toProxyUrl(Server.get().getAddress(true), browsing.getId(), entry.getPath());
            if (url.isEmpty()) Notify.show(R.string.net_disk_incomplete);
            else VideoActivity.start(this, url);
        }
    }

    @Override
    public boolean onItemLongClick(DriveAdapter.Item item) {
        if (loading || browsing != null || item.ref == null) return false;
        NetDiskAccount account = (NetDiskAccount) item.ref;
        new MaterialAlertDialogBuilder(this)
                .setTitle(account.getDisplayName())
                .setItems(new CharSequence[]{getString(R.string.net_disk_edit), getString(R.string.net_disk_delete)}, (d, which) -> {
                    if (which == 0) NetDiskDialog.showEdit(this, account, this::showAccounts);
                    else confirmDelete(account);
                }).show();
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
                }).show();
    }

    @Override
    protected void onBackInvoked() {
        if (browsing == null) super.onBackInvoked();
        else if (!parents.isEmpty()) load(parents.pop());
        else showAccounts();
    }

    @Override
    protected void onDestroy() {
        generation++;
        super.onDestroy();
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return bytes / 1024 + " KB";
        if (bytes < 1024L * 1024 * 1024) return bytes / 1024 / 1024 + " MB";
        return String.format(Locale.ROOT, "%.1f GB", bytes / 1024.0 / 1024 / 1024);
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isEmpty()) return error.getClass().getSimpleName();
        return message.length() > 120 ? message.substring(0, 120) : message;
    }
}
