package com.fongmi.android.tv.netdisk;

import android.content.Context;
import android.content.SharedPreferences;

import com.fongmi.android.tv.App;
import com.github.catvod.utils.Path;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 网络存储账号清单的落盘与缓存，以及密码的加密保存。
 *
 * <p>清单走应用私有目录的 JSON 文件，密码走 AndroidKeyStore（不可用时回退到本地密钥），
 * 复用与 {@code GitCloudTokenStore} 相同的方案 —— 后者已经在本项目里处理过
 * 「部分 OEM 没有 AndroidKeyStore」的情况，不另起一套。
 */
public final class NetDiskCredentialStore {

    private static final String FILE_NAME = "net_disk_accounts.json";
    private static final String PREF = "net_disk_credentials";
    private static final String ALIAS_PREFIX = "webhtv_net_disk_";

    private static NetDiskStore cache;

    private NetDiskCredentialStore() {
    }

    // ------------------------------------------------------------------ 清单

    public static synchronized NetDiskStore get() {
        if (cache == null) cache = NetDiskStore.fromJson(Path.read(file()));
        return cache;
    }

    public static synchronized void save() {
        NetDiskStore store = cache;
        if (store == null) return;
        try {
            Path.write(file(), store.toJson().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            // 落盘失败不阻断使用：内存里仍是准的，下次改动会再试。
        }
    }

    public static synchronized void reload() {
        cache = NetDiskStore.fromJson(Path.read(file()));
    }

    private static File file() {
        return Path.files(FILE_NAME);
    }

    /** 明文仅供立即交给备份加密器，不写入磁盘或日志。 */
    public static synchronized JsonObject exportForBackup() {
        JsonObject root = new JsonObject();
        JsonArray accounts = new JsonArray();
        for (NetDiskAccount account : get().getAccounts()) {
            JsonObject item = account.toJson();
            item.addProperty("password", getPassword(account.getId()));
            accounts.add(item);
        }
        root.add("accounts", accounts);
        return root;
    }

    /** 完整替换账号清单，并把密码重新加密到当前设备的本地密钥中。 */
    public static synchronized int restoreFromBackup(String text) throws Exception {
        JsonElement parsed = JsonParser.parseString(text == null ? "" : text);
        if (parsed == null || !parsed.isJsonObject()) throw new IllegalArgumentException("网盘备份内容无效");
        JsonElement list = parsed.getAsJsonObject().get("accounts");
        if (list == null || !list.isJsonArray()) throw new IllegalArgumentException("网盘备份缺少账号列表");
        NetDiskStore restored = NetDiskStore.empty();
        java.util.Map<String, String> passwords = new java.util.LinkedHashMap<>();
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (JsonElement element : list.getAsJsonArray()) {
            if (!element.isJsonObject()) throw new IllegalArgumentException("网盘备份账号格式无效");
            JsonObject object = element.getAsJsonObject();
            NetDiskAccount account = NetDiskAccount.fromJson(object);
            if (account == null || !account.isUsable() || !ids.add(account.getId())) throw new IllegalArgumentException("网盘备份账号无效或重复");
            String password = object.has("password") && !object.get("password").isJsonNull() ? object.get("password").getAsString() : "";
            account.setPassword("");
            restored.put(account);
            passwords.put(account.getId(), password);
        }
        SharedPreferences preferences = prefs();
        java.util.Map<String, ?> previous = new java.util.HashMap<>(preferences.getAll());
        File accountFile = file();
        byte[] previousFile = accountFile.isFile() ? readFile(accountFile) : null;
        byte[] restoredFile = restored.toJson().getBytes(StandardCharsets.UTF_8);
        try {
            writeChecked(accountFile, restoredFile);
            SharedPreferences.Editor editor = preferences.edit();
            for (String existing : previous.keySet()) if (existing.startsWith(ALIAS_PREFIX)) editor.remove(existing);
            for (java.util.Map.Entry<String, String> entry : passwords.entrySet()) {
                editor.putString(key(entry.getKey()), NetDiskCrypto.encrypt(entry.getValue()));
            }
            if (!editor.commit()) throw new IllegalStateException("无法保存网盘密码");
        } catch (Exception error) {
            if (previousFile == null) {
                if (accountFile.exists() && !accountFile.delete()) throw new IllegalStateException("恢复账号清单失败", error);
            } else {
                writeChecked(accountFile, previousFile);
            }
            SharedPreferences.Editor rollback = preferences.edit();
            for (String existing : preferences.getAll().keySet()) if (existing.startsWith(ALIAS_PREFIX)) rollback.remove(existing);
            for (java.util.Map.Entry<String, ?> entry : previous.entrySet()) {
                if (entry.getKey().startsWith(ALIAS_PREFIX) && entry.getValue() instanceof String) rollback.putString(entry.getKey(), (String) entry.getValue());
            }
            if (!rollback.commit()) throw new IllegalStateException("网盘凭据回滚失败", error);
            throw error;
        }
        cache = restored;
        NetDiskSession.get().close();
        return restored.size();
    }

    private static void writeChecked(File target, byte[] data) throws Exception {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new java.io.IOException("无法创建网盘账号目录");
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(target)) {
            output.write(data);
            output.flush();
            output.getFD().sync();
        }
        if (!java.util.Arrays.equals(data, readFile(target))) throw new IOException("网盘账号清单写入校验失败");
    }

    private static byte[] readFile(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            return output.toByteArray();
        }
    }

    // ------------------------------------------------------------------ 密码

    public static void putPassword(String accountId, String password) {
        if (accountId == null || accountId.isEmpty()) return;
        String value = password == null ? "" : password;
        try {
            prefs().edit().putString(key(accountId), NetDiskCrypto.encrypt(value)).apply();
        } catch (Throwable e) {
            // 加密不可用时绝不明文落盘，宁可本次会话内存有效。
        }
    }

    public static String getPassword(String accountId) {
        if (accountId == null || accountId.isEmpty()) return "";
        String stored = prefs().getString(key(accountId), "");
        if (stored == null || stored.isEmpty()) return "";
        try {
            return NetDiskCrypto.decrypt(stored);
        } catch (Throwable e) {
            return "";
        }
    }

    public static void removePassword(String accountId) {
        if (accountId == null || accountId.isEmpty()) return;
        prefs().edit().remove(key(accountId)).apply();
    }

    /** 把密码装进账号对象，供客户端使用。 */
    public static NetDiskAccount withPassword(NetDiskAccount account) {
        if (account == null) return null;
        account.setPassword(getPassword(account.getId()));
        return account;
    }

    private static String key(String accountId) {
        return ALIAS_PREFIX + accountId;
    }

    private static SharedPreferences prefs() {
        return App.get().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 仅用于测试：清掉内存缓存。 */
    static synchronized void resetCache() {
        cache = null;
    }
}
