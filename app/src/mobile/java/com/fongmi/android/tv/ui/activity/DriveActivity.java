package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityDriveBinding;
import com.fongmi.android.tv.netdisk.NetDiskAccount;
import com.fongmi.android.tv.netdisk.NetDiskCodec;
import com.fongmi.android.tv.netdisk.NetDiskCredentialStore;
import com.fongmi.android.tv.netdisk.NetDiskEntry;
import com.fongmi.android.tv.netdisk.NetDiskFileOperations;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** TV 端全屏网盘浏览与管理页。 */
public class DriveActivity extends BaseActivity implements DriveAdapter.OnClickListener {

    private static final Object CLIPBOARD_LOCK = new Object();
    private static String clipboardAccountId = "";
    private static List<NetDiskEntry> clipboard = new ArrayList<>();
    private static boolean clipboardCut;

    private ActivityDriveBinding mBinding;
    private DriveAdapter mAdapter;
    private NetDiskAccount browsing;
    private String currentPath = "";
    private boolean loading;
    private boolean selectionMode;
    private boolean operationBusy;
    private long generation;
    private final Set<String> selectedPaths = new HashSet<>();
    private final Map<String, String> focusedPathByDirectory = new HashMap<>();
    private final Map<String, Integer> scrollByDirectory = new HashMap<>();

    public static void start(Context context) {
        context.startActivity(new Intent(context, DriveActivity.class));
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
        mBinding.management.setOnClickListener(v -> openManagementMenu());
        mBinding.path.setOnClickListener(v -> showFullPath());
        showAccounts();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                && event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            openManagementMenu();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // ------------------------------------------------------------------ 账号列表

    private void showAccounts() {
        clearClipboard();
        generation++;
        browsing = null;
        currentPath = "";
        loading = false;
        selectionMode = false;
        selectedPaths.clear();
        focusedPathByDirectory.clear();
        scrollByDirectory.clear();
        mAdapter.setSelectionMode(false);
        mAdapter.setSelectedPaths(selectedPaths);
        mBinding.title.setText(R.string.net_disk_title);
        List<DriveAdapter.Item> list = new ArrayList<>();
        for (NetDiskAccount account : NetDiskCredentialStore.get().getAccounts()) {
            list.add(new DriveAdapter.Item(account.getDisplayName(), account.getType().id().toUpperCase(java.util.Locale.ROOT), true, account));
        }
        mBinding.path.setText(getString(R.string.net_disk_account_count, list.size()));
        mAdapter.addAll(list);
        mBinding.recycler.scrollToPosition(0);
        mBinding.recycler.requestFocus();
    }

    // ------------------------------------------------------------------ 目录浏览

    private void load(String requestedPath) {
        final NetDiskAccount account = browsing;
        if (account == null) return;
        final char separator = account.getType().separator();
        final String path = NetDiskCodec.normalize(requestedPath, separator);
        final long requestGeneration = ++generation;
        loading = true;
        mBinding.path.setText(getString(R.string.net_disk_loading));
        Task.execute(() -> {
            try (com.fongmi.android.tv.netdisk.NetDiskClient client = NetDiskSession.get().openIndependent(account)) {
                List<NetDiskEntry> result = client.list(path);
                List<NetDiskEntry> snapshot = new ArrayList<>(result);
                App.post(() -> {
                    if (isFinishing() || requestGeneration != generation || browsing == null
                            || !account.getId().equals(browsing.getId())) return;
                    loading = false;
                    currentPath = path;
                    mBinding.title.setText(R.string.net_disk_browse);
                    mBinding.path.setText(account.getDisplayName() + (path.isEmpty() ? "" : " / " + path));
                    List<DriveAdapter.Item> items = new ArrayList<>();
                    for (NetDiskEntry entry : snapshot) {
                        items.add(new DriveAdapter.Item(entry.getName(), entry.isDirectory() ? "" : formatSize(entry.getSize()), entry.isDirectory(), entry));
                    }
                    mAdapter.addAll(items);
                    mAdapter.setSelectedPaths(selectedPaths);
                    restoreFocus(path, snapshot);
                });
            } catch (Exception error) {
                App.post(() -> {
                    if (isFinishing() || requestGeneration != generation || browsing == null
                            || !account.getId().equals(browsing.getId())) return;
                    loading = false;
                    mBinding.path.setText(browsing.getDisplayName() + (currentPath.isEmpty() ? "" : " / " + currentPath));
                    Notify.show(getString(R.string.net_disk_connect_failed, describe(error)));
                });
            }
        });
    }

    private String accountRoot(NetDiskAccount account) {
        // The client resolves the configured account root internally; the UI always starts
        // from the account-relative empty path for SMB, WebDAV and FTP alike.
        return "";
    }

    private void restoreFocus(String path, List<NetDiskEntry> entries) {
        String wanted = focusedPathByDirectory.get(path);
        int position = 0;
        if (wanted != null) {
            for (int i = 0; i < entries.size(); i++) {
                if (wanted.equals(entries.get(i).getPath())) {
                    position = i;
                    break;
                }
            }
        }
        if (wanted != null && position < entries.size() && wanted.equals(entries.get(position).getPath())) {
            final int focusPosition = position;
            mBinding.recycler.scrollToPosition(focusPosition);
            mBinding.recycler.post(() -> {
                RecyclerView.ViewHolder holder = mBinding.recycler.findViewHolderForAdapterPosition(focusPosition);
                if (holder != null) holder.itemView.requestFocus();
            });
        } else {
            Integer savedScroll = scrollByDirectory.get(path);
            mBinding.recycler.scrollToPosition(savedScroll == null ? position : savedScroll);
        }
    }

    // ------------------------------------------------------------------ 条目动作

    @Override
    public void onItemClick(DriveAdapter.Item item) {
        if (item == null || item.ref == null || loading) return;
        if (browsing == null) {
            browsing = (NetDiskAccount) item.ref;
            clearClipboardForAccountChange(browsing.getId());
            load(accountRoot(browsing));
            return;
        }
        NetDiskEntry entry = (NetDiskEntry) item.ref;
        if (selectionMode) {
            toggleSelection(entry);
            return;
        }
        if (entry.isDirectory()) {
            focusedPathByDirectory.put(currentPath, entry.getPath());
            LinearLayoutManager manager = (LinearLayoutManager) mBinding.recycler.getLayoutManager();
            if (manager != null) scrollByDirectory.put(currentPath, manager.findFirstVisibleItemPosition());
            load(entry.getPath());
            return;
        }
        if (entry.isImage()) {
            openImages(entry);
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

    private void openImages(NetDiskEntry entry) {
        ArrayList<String> paths = new ArrayList<>();
        ArrayList<String> names = new ArrayList<>();
        int index = 0;
        for (DriveAdapter.Item item : mAdapter.getItems()) {
            if (!(item.ref instanceof NetDiskEntry)) continue;
            NetDiskEntry candidate = (NetDiskEntry) item.ref;
            if (!candidate.isImage()) continue;
            if (candidate.getPath().equals(entry.getPath())) index = paths.size();
            paths.add(candidate.getPath());
            names.add(candidate.getName());
        }
        NetDiskImageActivity.start(this, browsing.getId(), paths, names, index);
    }

    @Override
    public boolean onItemLongClick(DriveAdapter.Item item) {
        if (browsing == null && item != null && item.ref instanceof NetDiskAccount) {
            NetDiskAccount account = (NetDiskAccount) item.ref;
            new MaterialAlertDialogBuilder(this)
                    .setTitle(account.getDisplayName())
                    .setItems(new CharSequence[]{getString(R.string.net_disk_edit), getString(R.string.net_disk_delete)}, (d, which) -> {
                        if (which == 0) NetDiskDialog.showEdit(this, account, this::showAccounts);
                        else confirmDeleteAccount(account);
                    })
                    .show();
        } else if (browsing != null && item != null && item.ref instanceof NetDiskEntry) {
            openManagementMenu((NetDiskEntry) item.ref);
        }
        return true;
    }

    private void openManagementMenu() {
        View child = mBinding.recycler.getFocusedChild();
        int position = child == null ? -1 : mBinding.recycler.getChildAdapterPosition(child);
        DriveAdapter.Item focused = mAdapter.getItem(position);
        if (browsing == null) {
            if (focused != null) onItemLongClick(focused);
            return;
        }
        openManagementMenu(focused != null && focused.ref instanceof NetDiskEntry ? (NetDiskEntry) focused.ref : null);
    }

    private void openManagementMenu(NetDiskEntry focused) {
        final List<NetDiskEntry> chosen = selectedEntries();
        final boolean hasSelection = !chosen.isEmpty();
        final String targetPath = focused != null && focused.isDirectory() ? focused.getPath() : currentPath;
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add(getString(selectionMode ? R.string.net_disk_exit_selection : R.string.net_disk_multi_select));
        actions.add(() -> setSelectionMode(!selectionMode));
        labels.add(getString(R.string.net_disk_select_all));
        actions.add(this::selectAll);
        labels.add(getString(R.string.net_disk_invert_selection));
        actions.add(this::invertSelection);
        labels.add(getString(R.string.net_disk_copy));
        actions.add(() -> copyOrCut(hasSelection ? selectedEntries() : singleton(focused), false));
        labels.add(getString(R.string.net_disk_cut));
        actions.add(() -> copyOrCut(hasSelection ? selectedEntries() : singleton(focused), true));
        if (clipboardForCurrentAccount().size() > 0) {
            labels.add(getString(R.string.net_disk_paste, clipboardForCurrentAccount().size()));
            actions.add(() -> paste(targetPath));
        }
        if (!hasSelection && focused != null) {
            labels.add(getString(R.string.net_disk_rename));
            actions.add(() -> renameEntry(focused));
        }
        labels.add(getString(R.string.net_disk_manage_delete));
        actions.add(() -> confirmDeleteEntries(hasSelection ? selectedEntries() : singleton(focused)));
        new MaterialAlertDialogBuilder(this)
                .setTitle(focused == null ? getString(R.string.net_disk_manage) : focused.getName())
                .setItems(labels.toArray(new CharSequence[0]), (dialog, which) -> actions.get(which).run())
                .show();
    }

    private List<NetDiskEntry> singleton(NetDiskEntry entry) {
        List<NetDiskEntry> result = new ArrayList<>();
        if (entry != null) result.add(entry);
        return result;
    }

    private void setSelectionMode(boolean enabled) {
        selectionMode = enabled;
        if (!enabled) selectedPaths.clear();
        mAdapter.setSelectionMode(enabled);
        mAdapter.setSelectedPaths(selectedPaths);
        if (enabled) updateTitleSelectionCount();
        else mBinding.title.setText(R.string.net_disk_browse);
    }

    private void toggleSelection(NetDiskEntry entry) {
        if (entry == null) return;
        if (!selectedPaths.add(entry.getPath())) selectedPaths.remove(entry.getPath());
        mAdapter.setSelectedPaths(selectedPaths);
        updateTitleSelectionCount();
    }

    private void selectAll() {
        for (DriveAdapter.Item item : mAdapter.getItems()) {
            if (item.ref instanceof NetDiskEntry) selectedPaths.add(((NetDiskEntry) item.ref).getPath());
        }
        setSelectionMode(true);
    }

    private void invertSelection() {
        for (DriveAdapter.Item item : mAdapter.getItems()) {
            if (!(item.ref instanceof NetDiskEntry)) continue;
            String path = ((NetDiskEntry) item.ref).getPath();
            if (!selectedPaths.add(path)) selectedPaths.remove(path);
        }
        setSelectionMode(true);
    }

    private void updateTitleSelectionCount() {
        mBinding.title.setText(getString(R.string.net_disk_selection_count, selectedPaths.size()));
    }

    private List<NetDiskEntry> selectedEntries() {
        List<NetDiskEntry> result = new ArrayList<>();
        for (DriveAdapter.Item item : mAdapter.getItems()) {
            if (item.ref instanceof NetDiskEntry) {
                NetDiskEntry entry = (NetDiskEntry) item.ref;
                if (selectedPaths.contains(entry.getPath())) result.add(entry);
            }
        }
        return result;
    }

    private void copyOrCut(List<NetDiskEntry> entries, boolean cut) {
        if (entries.isEmpty()) return;
        synchronized (CLIPBOARD_LOCK) {
            clipboardAccountId = browsing.getId();
            clipboard = new ArrayList<>(entries);
            clipboardCut = cut;
        }
        setSelectionMode(false);
        Notify.show(getString(R.string.net_disk_clipboard_ready, getString(cut ? R.string.net_disk_cut : R.string.net_disk_copy), entries.size()));
    }

    private List<NetDiskEntry> clipboardForCurrentAccount() {
        synchronized (CLIPBOARD_LOCK) {
            if (browsing == null || !browsing.getId().equals(clipboardAccountId)) return new ArrayList<>();
            return new ArrayList<>(clipboard);
        }
    }

    private boolean isClipboardCut() {
        synchronized (CLIPBOARD_LOCK) {
            return browsing != null && browsing.getId().equals(clipboardAccountId) && clipboardCut;
        }
    }

    private void clearClipboard() {
        synchronized (CLIPBOARD_LOCK) {
            clipboardAccountId = "";
            clipboard = new ArrayList<>();
            clipboardCut = false;
        }
    }

    private void removeSucceededFromClipboard(List<NetDiskEntry> succeeded) {
        synchronized (CLIPBOARD_LOCK) {
            if (!clipboardCut || browsing == null || !browsing.getId().equals(clipboardAccountId)) return;
            Set<String> paths = new HashSet<>();
            for (NetDiskEntry entry : succeeded) paths.add(entry.getPath());
            List<NetDiskEntry> remaining = new ArrayList<>();
            for (NetDiskEntry entry : clipboard) if (!paths.contains(entry.getPath())) remaining.add(entry);
            clipboard = remaining;
            if (clipboard.isEmpty()) {
                clipboardAccountId = "";
                clipboardCut = false;
            }
        }
    }

    private void clearClipboardForAccountChange(String accountId) {
        synchronized (CLIPBOARD_LOCK) {
            if (!accountId.equals(clipboardAccountId)) {
                clipboardAccountId = "";
                clipboard = new ArrayList<>();
                clipboardCut = false;
            }
        }
    }

    private void paste(String targetPath) {
        if (operationBusy) {
            Notify.show(R.string.net_disk_operation_busy);
            return;
        }
        List<NetDiskEntry> entries = clipboardForCurrentAccount();
        if (entries.isEmpty()) return;
        final NetDiskAccount account = browsing;
        final char separator = account.getType().separator();
        final boolean cut = isClipboardCut();
        final String destination = targetPath;
        final long requestGeneration = ++generation;
        operationBusy = true;
        Task.execute(() -> {
            try (com.fongmi.android.tv.netdisk.NetDiskClient client = NetDiskSession.get().openIndependent(account)) {
                final NetDiskFileOperations.Result completed = NetDiskFileOperations.paste(client, entries, destination, separator, cut);
                App.post(() -> {
                    operationBusy = false;
                    if (requestGeneration != generation || browsing == null || !account.getId().equals(browsing.getId())) return;
                    if (cut && !completed.succeeded.isEmpty()) removeSucceededFromClipboard(completed.succeeded);
                    reportResult(completed);
                    load(currentPath);
                });
            } catch (Exception error) {
                App.post(() -> operationFailed(account, requestGeneration, error));
            }
        });
    }

    private void renameEntry(NetDiskEntry entry) {
        if (entry == null || operationBusy || browsing == null) return;
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(entry.getName());
        input.setSelectAllOnFocus(true);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.net_disk_rename)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String newName = input.getText().toString();
                    if (newName.equals(entry.getName())) return;
                    renameEntryNow(entry, newName);
                })
                .show();
    }

    private void renameEntryNow(NetDiskEntry entry, String newName) {
        final NetDiskAccount account = browsing;
        final char separator = account.getType().separator();
        final String parent = NetDiskCodec.parent(entry.getPath(), separator);
        final String target = parent.isEmpty() ? newName : parent + separator + newName;
        focusedPathByDirectory.put(currentPath, target);
        final long requestGeneration = ++generation;
        operationBusy = true;
        Task.execute(() -> {
            NetDiskFileOperations.Result result;
            try (com.fongmi.android.tv.netdisk.NetDiskClient client = NetDiskSession.get().openIndependent(account)) {
                result = NetDiskFileOperations.rename(client, entry, newName, separator);
            } catch (Exception error) {
                result = NetDiskFileOperations.Result.failure(error);
            }
            NetDiskFileOperations.Result completed = result;
            App.post(() -> {
                operationBusy = false;
                if (requestGeneration != generation || browsing == null || !account.getId().equals(browsing.getId())) return;
                focusedPathByDirectory.put(currentPath, completed.succeeded.isEmpty() ? entry.getPath() : target);
                reportResult(completed);
                load(currentPath);
            });
        });
    }

    private String focusPathBeforeDelete(List<NetDiskEntry> actuallyDeleted) {
        List<NetDiskEntry> visible = new ArrayList<>();
        for (DriveAdapter.Item item : mAdapter.getItems()) if (item.ref instanceof NetDiskEntry) visible.add((NetDiskEntry) item.ref);
        return NetDiskFileOperations.focusAfterDelete(visible, actuallyDeleted);
    }

    private void confirmDeleteEntries(List<NetDiskEntry> entries) {
        if (entries.isEmpty()) return;
        List<NetDiskEntry> snapshot = new ArrayList<>(entries);
        new MaterialAlertDialogBuilder(this)
                .setMessage(getString(R.string.net_disk_delete_entries_confirm, snapshot.size()))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, which) -> deleteEntries(snapshot))
                .show();
    }

    private void deleteEntries(List<NetDiskEntry> entries) {
        if (operationBusy) {
            Notify.show(R.string.net_disk_operation_busy);
            return;
        }
        final NetDiskAccount account = browsing;
        final char separator = account.getType().separator();
        final List<NetDiskEntry> snapshot = new ArrayList<>(entries);
        final long requestGeneration = ++generation;
        operationBusy = true;
        Task.execute(() -> {
            NetDiskFileOperations.Result finished = NetDiskFileOperations.deleteRecovering(
                    () -> NetDiskSession.get().openIndependent(account), snapshot, separator);
            App.post(() -> {
                operationBusy = false;
                if (isFinishing() || requestGeneration != generation || browsing == null || !account.getId().equals(browsing.getId())) return;
                String focusPath = focusPathBeforeDelete(finished.succeeded);
                if (focusPath != null) focusedPathByDirectory.put(currentPath, focusPath);
                for (NetDiskEntry entry : finished.succeeded) selectedPaths.remove(entry.getPath());
                mAdapter.setSelectedPaths(selectedPaths);
                reportResult(finished);
                load(currentPath);
            });
        });
    }

    private void reportResult(NetDiskFileOperations.Result result) {
        int success = result.succeeded == null ? 0 : result.succeeded.size();
        int failures = Math.max(result.failed.size(), result.errors.isEmpty() ? 0 : 1);
        if (!result.errors.isEmpty()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.net_disk_operation_result, success, failures))
                    .setMessage(android.text.TextUtils.join("\n", result.errors))
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        } else Notify.show(getString(R.string.net_disk_operation_result, success, failures));
    }

    private void operationFailed(NetDiskAccount account, long requestGeneration, Throwable error) {
        operationBusy = false;
        if (requestGeneration != generation || browsing == null || !account.getId().equals(browsing.getId())) return;
        Notify.show(describe(error));
    }

    private void showFullPath() {
        if (browsing == null) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.net_disk_full_path)
                .setMessage(browsing.getDisplayName() + " / " + currentPath)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    // ------------------------------------------------------------------ 账号删除及返回

    private void confirmDeleteAccount(NetDiskAccount account) {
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

    @Override
    protected void onBackInvoked() {
        if (selectionMode) {
            setSelectionMode(false);
        } else if (browsing == null) {
            super.onBackInvoked();
        } else {
            String root = accountRoot(browsing);
            if (currentPath.equals(root)) {
                showAccounts();
                return;
            }
            String parent = NetDiskCodec.parent(currentPath, browsing.getType().separator());
            focusedPathByDirectory.put(parent, currentPath);
            LinearLayoutManager manager = (LinearLayoutManager) mBinding.recycler.getLayoutManager();
            if (manager != null) scrollByDirectory.put(parent, manager.findFirstVisibleItemPosition());
            if (!root.isEmpty() && !parent.equals(root) && !parent.startsWith(root + browsing.getType().separator())) parent = root;
            load(parent);
        }
    }

    // ------------------------------------------------------------------ 工具

    @Override
    protected void onDestroy() {
        generation++;
        super.onDestroy();
    }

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
