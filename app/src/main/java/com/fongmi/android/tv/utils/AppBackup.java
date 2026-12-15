package com.fongmi.android.tv.utils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.bean.Backup;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.netdisk.NetDiskBackupCrypto;
import com.fongmi.android.tv.netdisk.NetDiskCredentialStore;
import com.fongmi.android.tv.netdisk.NetDiskBackupFormat;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Path;
import com.google.gson.JsonObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public final class AppBackup {

    public static final String PREFIX = "bak-";
    public static final String SUFFIX = ".zip";

    private static final String LEGACY_PREFIX = "webhtv-backup-";

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT);
    private static final String DATA = "backup.json";
    private static final String MANIFEST = "manifest.json";
    private static final String SHARED = "shared-files.zip";
    private static final String LOGIN = "login-state.zip";
    private static final String NETDISK = NetDiskBackupFormat.PLAIN_ENTRY;
    private static final String NETDISK_LEGACY = NetDiskBackupFormat.ENCRYPTED_ENTRY;
    private static final String APP_FILES = "app-files/";
    private static final int BUFFER_SIZE = 128 * 1024;

    private AppBackup() {
    }

    public static String fileName() {
        return PREFIX + LocalDateTime.now().format(STAMP) + SUFFIX;
    }

    public static boolean isBackup(File file) {
        if (file == null || !file.isFile()) return false;
        String name = file.getName();
        return isBackupZipName(name) || (name.startsWith("tv-") && name.endsWith(".bk.gz"));
    }

    /** Validates downloaded ZIP content independently of its temporary local filename. */
    public static boolean isBackupArchive(File file) {
        if (file == null || !file.isFile() || file.length() < 4) return false;
        try (ZipInputStream input = new ZipInputStream(new BufferedInputStream(new FileInputStream(file), BUFFER_SIZE))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                if (DATA.equals(safe(entry.getName())) && !entry.isDirectory()) return true;
            }
        } catch (IOException ignored) {
        }
        return false;
    }

    public static boolean isBackupZipName(String name) {
        return hasBackupPrefix(name) && name.endsWith(SUFFIX);
    }

    public static boolean isBackupManifestName(String name) {
        return hasBackupPrefix(name) && name.endsWith(".json");
    }

    public static String backupSortKey(String name) {
        if (!isBackupZipName(name)) return "";
        int prefixLength = name.startsWith(PREFIX) ? PREFIX.length() : LEGACY_PREFIX.length();
        return name.substring(prefixLength, name.length() - SUFFIX.length());
    }

    private static boolean hasBackupPrefix(String name) {
        return name != null && (name.startsWith(PREFIX) || name.startsWith(LEGACY_PREFIX));
    }

    public static String automaticFileName() {
        return PREFIX + LocalDateTime.now().format(STAMP) + "-auto" + SUFFIX;
    }

    public static File createTemp() throws IOException {
        return createTemp(null);
    }

    public static File createTemp(Progress progress) throws IOException {
        return createTemp(progress, null);
    }

    public static File createTemp(Progress progress, char[] password) throws IOException {
        File file = null;
        try {
            file = File.createTempFile(PREFIX, SUFFIX, Path.cache());
            create(file, progress, password);
            return file;
        } catch (Throwable error) {
            Path.clear(file);
            if (error instanceof IOException) throw (IOException) error;
            throw new IOException(error);
        } finally {
            if (password != null) java.util.Arrays.fill(password, '\0');
        }
    }

    public static CreateResult create(File target) throws IOException {
        return create(target, null, null);
    }

    public static synchronized CreateResult create(File target, Progress progress) throws IOException {
        return create(target, progress, null);
    }

    public static synchronized CreateResult create(File target, Progress progress, char[] password) throws IOException {
        return createInternal(target, progress, password, true);
    }

    /** 自动快照不包含网盘账号和密码，保留目标设备上的网盘账号。 */
    public static synchronized CreateResult createAutomatic(File target) throws IOException {
        return createInternal(target, null, null, false);
    }

    private static CreateResult createInternal(File target, Progress progress, char[] password, boolean includeNetDisk) throws IOException {
        File pending = null;
        SyncFiles.Archive shared = null;
        LoginStateSync.Archive login = null;
        byte[] netDisk = null;
        try {
            notifyProgress(progress, "整理数据库和设置", 5, 0, 0);
            Backup backup = Backup.create();
            if (backup.getConfig().isEmpty()) throw new IOException("没有可备份的接口配置");
            notifyProgress(progress, "整理共享数据文件", 15, 0, 0);
            StringBuilder warning = new StringBuilder();
            int customCspSourceFiles = 0;
            int customCspFiles = 0;
            try {
                customCspSourceFiles = SyncFiles.countFiles(SyncFiles.CUSTOM_CSP_PATH);
                shared = SyncFiles.createArchive(SyncFiles.getPaths(SyncFiles.DEFAULT_PATHS));
                customCspFiles = SyncFiles.countArchiveFiles(shared == null ? null : shared.getFile(), SyncFiles.CUSTOM_CSP_PATH);
                if (customCspFiles < customCspSourceFiles) appendWarning(warning, "站点注入文件未完整写入备份");
            } catch (Throwable e) {
                if (shared != null) shared.delete();
                shared = null;
                appendWarning(warning, "共享数据文件未写入备份");
                SpiderDebug.log("backup", "shared archive warning error=%s", e.getMessage());
            }
            notifyProgress(progress, "整理登录态和云盘凭据", 30, shared == null ? 0 : shared.getZipSize(), 0);
            try {
                login = LoginStateSync.createArchive();
            } catch (Throwable e) {
                login = null;
                appendWarning(warning, "登录态和云盘凭据未写入备份");
                SpiderDebug.log("backup", "login archive warning error=%s", e.getMessage());
            }
            int netDiskAccounts = 0;
            if (!includeNetDisk) appendWarning(warning, "自动快照未包含网盘账号和密码，请手动备份");
            try {
                com.google.gson.JsonObject accounts = includeNetDisk ? NetDiskCredentialStore.exportForBackup() : null;
                if (accounts != null) {
                    NetDiskBackupFormat.parseAccounts(accounts.toString());
                    netDiskAccounts = accounts.getAsJsonArray("accounts").size();
                    // Even an empty manual account list must be present to replace accounts on restore.
                    netDisk = accounts.toString().getBytes(StandardCharsets.UTF_8);
                }
            } catch (Exception e) {
                if (e instanceof IOException) throw (IOException) e;
                throw new IOException("网盘账号清单生成失败", e);
            }
            String warningText = warning.toString();
            byte[] data = backup.toString().getBytes(StandardCharsets.UTF_8);
            byte[] manifest = manifest(shared, login, customCspSourceFiles, customCspFiles, backup.getWebHomeExtensionPreferenceCount(), backup.getWebHomeExtensionSourceCount(), warningText, netDiskAccounts, includeNetDisk).getBytes(StandardCharsets.UTF_8);
            long total = data.length + manifest.length + appFilesSize(Path.files(), Path.files());
            if (netDisk != null) total += netDisk.length;
            if (shared != null) total += shared.getFile().length();
            if (login != null) total += login.getFile().length();
            Counter counter = new Counter(total, progress);
            File parent = target.getAbsoluteFile().getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法创建备份目录");
            pending = File.createTempFile(".webhtv-backup-", ".tmp", parent);
            try (ZipOutputStream output = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(pending), BUFFER_SIZE))) {
                addBytes(output, DATA, data, counter);
                addBytes(output, MANIFEST, manifest, counter);
                if (shared != null) addFile(output, SHARED, shared.getFile(), counter);
                if (login != null) addFile(output, LOGIN, login.getFile(), counter);
                if (netDisk != null) addBytes(output, NETDISK, netDisk, counter);
                addAppFiles(output, Path.files(), Path.files(), counter);
            }
            // Os.rename is atomic on the same filesystem and is available from minSdk 21;
            // pending is deliberately created beside target so replacement cannot cross volumes.
            android.system.Os.rename(pending.getAbsolutePath(), target.getAbsolutePath());
            pending = null;
            notifyProgress(progress, warningText.isEmpty() ? "备份完成" : "备份完成，但部分数据未写入", 100, target.length(), target.length());
            SpiderDebug.log("backup", "create complete file=%s size=%d warning=%s", target.getAbsolutePath(), target.length(), warningText);
            return new CreateResult(warningText);
        } catch (Throwable e) {
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException(e);
        } finally {
            Path.clear(pending);
            if (shared != null) shared.delete();
            if (login != null) login.delete();
            if (password != null) java.util.Arrays.fill(password, '\0');
        }
    }

    public static RestoreResult restore(File source) throws IOException {
        return restore(source, null, null);
    }

    public static RestoreResult restore(File source, Progress progress) throws IOException {
        return restore(source, progress, null);
    }

    public static RestoreResult restore(File source, Progress progress, char[] password) throws IOException {
        return restore(source, progress, password, null);
    }

    public static RestoreResult restore(File source, Progress progress, char[] password, BeforeRestore beforeRestore) throws IOException {
        try {
            return restoreInternal(source, progress, password, beforeRestore);
        } finally {
            if (password != null) java.util.Arrays.fill(password, '\0');
        }
    }

    private static RestoreResult restoreInternal(File source, Progress progress, char[] password, BeforeRestore beforeRestore) throws IOException {
        long sourceSize = source == null ? 0 : source.length();
        notifyProgress(progress, "读取备份文件", 5, sourceSize, sourceSize);
        if (!isZip(source)) {
            try {
                return restoreLegacy(source, progress, beforeRestore);
            } finally {
                if (password != null) java.util.Arrays.fill(password, '\0');
            }
        }
        File shared = null;
        File login = null;
        File stagedAppFiles = new File(Path.cache(), "webhtv-app-restore-" + System.nanoTime());
        if (!stagedAppFiles.mkdirs()) {
            if (password != null) java.util.Arrays.fill(password, '\0');
            throw new IOException("无法创建备份暂存目录");
        }
        String json = "";
        String manifestJson = "";
        String encryptedNetDisk = "";
        String plainNetDisk = "";
        Set<String> entries = new HashSet<>();
        int appFiles = 0;
        byte[] buffer = new byte[BUFFER_SIZE];
        try {
            try (ZipInputStream input = new ZipInputStream(new BufferedInputStream(new FileInputStream(source), BUFFER_SIZE))) {
                ZipEntry entry;
                while ((entry = input.getNextEntry()) != null) {
                    String name = safe(entry.getName());
                    if (!name.isEmpty() && !entries.add(name)) throw new IOException("备份包含重复条目: " + name);
                    if (entry.isDirectory() && (NETDISK.equals(name) || NETDISK_LEGACY.equals(name))) throw new IOException("网盘账号条目不是文件");
                    if (name.isEmpty() || entry.isDirectory()) {
                        input.closeEntry();
                        continue;
                    }
                    if (DATA.equals(name)) {
                        json = new String(readEntry(input, buffer), StandardCharsets.UTF_8);
                    } else if (MANIFEST.equals(name)) {
                        manifestJson = new String(readEntry(input, buffer), StandardCharsets.UTF_8);
                    } else if (SHARED.equals(name)) {
                        shared = extractTemp(input, "webhtv-shared-restore-", buffer);
                    } else if (LOGIN.equals(name)) {
                        login = extractTemp(input, "webhtv-login-restore-", buffer);
                    } else if (NETDISK.equals(name)) {
                        plainNetDisk = new String(readEntry(input, buffer), StandardCharsets.UTF_8);
                    } else if (NETDISK_LEGACY.equals(name)) {
                        encryptedNetDisk = new String(readEntry(input, buffer), StandardCharsets.UTF_8);
                    } else if (name.startsWith(APP_FILES)) {
                        String relative = safe(name.substring(APP_FILES.length()));
                        if (!relative.isEmpty()) {
                            File target = new File(stagedAppFiles, relative).getCanonicalFile();
                            if (inside(stagedAppFiles.getCanonicalFile(), target)) {
                                copyEntry(input, target, buffer);
                                appFiles++;
                            }
                        }
                    }
                    input.closeEntry();
                }
            }
            notifyProgress(progress, "校验备份内容", 45, sourceSize, sourceSize);
        } catch (Throwable e) {
            Path.clear(shared);
            Path.clear(login);
            Path.clear(stagedAppFiles);
            if (password != null) java.util.Arrays.fill(password, '\0');
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException(e);
        }
        try {
            Backup backup = Backup.objectFrom(json);
            if (backup.getConfig().isEmpty()) throw new IOException("备份缺少接口配置数据");
            boolean hasPlainNetDisk = entries.contains(NETDISK);
            boolean hasEncryptedNetDisk = entries.contains(NETDISK_LEGACY);
            String netDiskJson = "";
            try {
                NetDiskBackupFormat.validateEntries(manifestJson, hasPlainNetDisk, hasEncryptedNetDisk);
                if (hasPlainNetDisk) {
                    NetDiskBackupFormat.parseAccounts(plainNetDisk);
                    NetDiskBackupFormat.validateAccountCount(manifestJson, plainNetDisk);
                    netDiskJson = plainNetDisk;
                }
            } catch (Exception e) {
                throw new IOException("网盘备份条目或账号清单无效", e);
            }
            if (hasEncryptedNetDisk) {
                if (password == null || password.length < 8) throw new IOException("此备份包含已加密的网盘账号，请输入创建备份时设置的独立备份密码");
                try {
                    com.google.gson.JsonObject cipher = App.gson().fromJson(encryptedNetDisk, com.google.gson.JsonObject.class);
                    netDiskJson = NetDiskBackupCrypto.decrypt(cipher, password);
                    NetDiskBackupFormat.parseAccounts(netDiskJson);
                } catch (Exception e) {
                    throw new IOException("网盘备份密码错误或加密数据损坏", e);
                }
            }
            String warning = validateManifest(manifestJson, shared, backup);
            StringBuilder restoreWarning = new StringBuilder(warning);
            if (beforeRestore != null) beforeRestore.run();
            restoreStagedAppFiles(stagedAppFiles, Path.files());
            notifyProgress(progress, "恢复共享数据文件", 55, sourceSize, sourceSize);
            int sharedFiles = 0;
            try {
                sharedFiles = shared == null ? 0 : SyncFiles.restoreArchive(shared);
            } catch (Throwable e) {
                appendWarning(restoreWarning, "共享数据文件未能完整恢复");
                SpiderDebug.log("backup", "shared restore warning error=%s", e.getMessage());
            }
            notifyProgress(progress, "恢复登录态和云盘凭据", 70, sourceSize, sourceSize);
            int loginFiles = 0;
            try {
                loginFiles = login == null ? 0 : LoginStateSync.restoreArchive(login);
            } catch (Throwable e) {
                appendWarning(restoreWarning, "登录态和云盘凭据未能完整恢复");
                SpiderDebug.log("backup", "login restore warning error=%s", e.getMessage());
            }
            notifyProgress(progress, "恢复数据库和设置", 85, sourceSize, sourceSize);
            backup.restore(true);
            if (!netDiskJson.isEmpty()) {
                try {
                    NetDiskCredentialStore.restoreFromBackup(netDiskJson);
                } catch (Exception e) {
                    throw new IOException("网盘账号恢复失败", e);
                }
            }
            reload();
            if (restoreWarning.length() > 0) restoreWarning.append("，其余可用数据已恢复");
            String warningText = restoreWarning.toString();
            notifyProgress(progress, warningText.isEmpty() ? "恢复完成" : "恢复完成，但部分数据缺失", 100, sourceSize, sourceSize);
            SpiderDebug.log("backup", "restore complete shared=%d login=%d app=%d warning=%s", sharedFiles, loginFiles, appFiles, warningText);
            return new RestoreResult(sharedFiles, loginFiles, appFiles, false, warningText);
        } finally {
            Path.clear(shared);
            Path.clear(login);
            Path.clear(stagedAppFiles);
            if (password != null) java.util.Arrays.fill(password, '\0');
        }
    }

    public static boolean requiresNetDiskPassword(File source) throws IOException {
        if (!isZip(source)) return false;
        try (ZipInputStream input = new ZipInputStream(new BufferedInputStream(new FileInputStream(source), BUFFER_SIZE))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) if (NETDISK_LEGACY.equals(safe(entry.getName()))) return true;
        }
        return false;
    }

    private static RestoreResult restoreLegacy(File source, Progress progress, BeforeRestore beforeRestore) throws IOException {
        File restore = Path.cache("restore-legacy");
        try {
            FileUtil.gzipDecompress(source, restore);
            Backup backup = Backup.objectFrom(Path.read(restore));
            if (backup.getConfig().isEmpty()) throw new IOException("旧备份文件无有效配置数据");
            if (beforeRestore != null) beforeRestore.run();
            notifyProgress(progress, "恢复旧版数据库和设置", 75, source.length(), source.length());
            backup.restore();
            reload();
            notifyProgress(progress, "恢复完成", 100, source.length(), source.length());
            return new RestoreResult(0, 0, 0, true, "");
        } finally {
            Path.clear(restore);
        }
    }

    private static void reload() {
        BaseLoader.get().clear();
        VodConfig.get().clear().init().load(new Callback());
        LiveConfig.get().clear().init().load();
        WallConfig.get().init().load();
        ConfigEvent.common();
        RefreshEvent.keep();
        RefreshEvent.history();
        RefreshEvent.home();
        Backup.refreshWebHomeExtensions();
    }

    private static String manifest(SyncFiles.Archive shared, LoginStateSync.Archive login, int customCspSourceFiles, int customCspFiles, int webHomeExtensionPrefs, int webHomeExtensionSources, String warning, int netDiskAccounts, boolean includeNetDisk) {
        JsonObject object = new JsonObject();
        object.addProperty("app", "WebHTV");
        NetDiskBackupFormat.addManifestFields(object, netDiskAccounts, includeNetDisk);
        object.addProperty("createdAt", System.currentTimeMillis());
        object.addProperty("sharedFiles", shared == null ? 0 : shared.getCount());
        object.addProperty("loginStateFiles", login == null ? 0 : login.getCount());
        object.addProperty("customCspSourceFiles", customCspSourceFiles);
        object.addProperty("customCspFiles", customCspFiles);
        object.addProperty("webHomeExtensionPrefs", webHomeExtensionPrefs);
        object.addProperty("webHomeExtensionSources", webHomeExtensionSources);
        object.addProperty("warning", warning == null ? "" : warning);
        return App.gson().toJson(object);
    }

    private static String validateManifest(String text, File shared, Backup backup) {
        if (text == null || text.isEmpty()) return "";
        JsonObject object;
        try {
            object = App.gson().fromJson(text, JsonObject.class);
        } catch (Throwable e) {
            SpiderDebug.log("backup", "manifest parse warning error=%s", e.getMessage());
            return "备份清单损坏";
        }
        if (object == null || integer(object, "version") < 3) return "";
        StringBuilder warning = new StringBuilder(string(object, "warning"));
        int expectedCustomCsp = Math.max(integer(object, "customCspSourceFiles"), integer(object, "customCspFiles"));
        try {
            int actualCustomCsp = SyncFiles.countArchiveFiles(shared, SyncFiles.CUSTOM_CSP_PATH);
            if (actualCustomCsp < expectedCustomCsp) appendWarning(warning, "站点注入文件不完整");
        } catch (Throwable e) {
            appendWarning(warning, "站点注入文件无法校验");
        }
        int expectedWebHomePrefs = integer(object, "webHomeExtensionPrefs");
        if (backup.getWebHomeExtensionPreferenceCount() < expectedWebHomePrefs) appendWarning(warning, "WebHome 扩展配置不完整");
        int expectedWebHomeSources = integer(object, "webHomeExtensionSources");
        if (backup.getWebHomeExtensionSourceCount() < expectedWebHomeSources) appendWarning(warning, "WebHome 扩展源不完整");
        if (warning.length() > 0) SpiderDebug.log("backup", "restore manifest warning=%s", warning);
        return warning.toString();
    }

    private static void appendWarning(StringBuilder builder, String message) {
        if (builder.length() > 0) builder.append("、");
        builder.append(message);
    }

    private static int integer(JsonObject object, String key) {
        try {
            return object.has(key) ? Math.max(0, object.get(key).getAsInt()) : 0;
        } catch (Throwable e) {
            return 0;
        }
    }

    private static String string(JsonObject object, String key) {
        try {
            return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
        } catch (Throwable e) {
            return "";
        }
    }

    private static void addAppFiles(ZipOutputStream output, File root, File file, Counter counter) throws IOException {
        if (file == null || !file.exists() || skipAppFile(root, file)) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) addAppFiles(output, root, child, counter);
            return;
        }
        if (!file.isFile()) return;
        String relative = root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/');
        addFile(output, APP_FILES + relative, file, counter);
    }

    private static long appFilesSize(File root, File file) {
        if (file == null || !file.exists() || skipAppFile(root, file)) return 0;
        if (file.isFile()) return file.length();
        long size = 0;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) size += appFilesSize(root, child);
        return size;
    }

    private static boolean skipAppFile(File root, File file) {
        String relative = root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/');
        if (relative.isEmpty()) return false;
        String first = relative.contains("/") ? relative.substring(0, relative.indexOf('/')) : relative;
        if ("mpv".equals(first)) return "mpv/subfont.ttf".equalsIgnoreCase(relative);
        if (first.startsWith("wallpaper_") && !"wallpaper_cache".equals(first)) return false;
        return true;
    }

    private static void addBytes(ZipOutputStream output, String name, byte[] data, Counter counter) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(System.currentTimeMillis());
        output.putNextEntry(entry);
        output.write(data);
        output.closeEntry();
        counter.add(data.length);
    }

    private static void addFile(ZipOutputStream output, String name, File file, Counter counter) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(file.lastModified());
        output.putNextEntry(entry);
        byte[] buffer = new byte[BUFFER_SIZE];
        try (FileInputStream input = new FileInputStream(file)) {
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                counter.add(read);
            }
        }
        output.closeEntry();
    }

    private static byte[] readEntry(ZipInputStream input, byte[] buffer) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int read;
        while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
        return output.toByteArray();
    }

    private static File extractTemp(ZipInputStream input, String prefix, byte[] buffer) throws IOException {
        File file = File.createTempFile(prefix, ".zip", Path.cache());
        try (FileOutputStream output = new FileOutputStream(file)) {
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
        }
        return file;
    }

    private static void copyEntry(ZipInputStream input, File target, byte[] buffer) throws IOException {
        try (BufferedOutputStream output = new BufferedOutputStream(new FileOutputStream(Path.create(target)), BUFFER_SIZE)) {
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
        }
    }

    private static void restoreStagedAppFiles(File staged, File destination) throws IOException {
        File[] files = staged.listFiles();
        if (files == null) return;
        for (File file : files) restoreStagedEntry(staged, file, destination);
    }

    private static void restoreStagedEntry(File root, File entry, File destination) throws IOException {
        if (entry.isDirectory()) {
            File[] children = entry.listFiles();
            if (children != null) for (File child : children) restoreStagedEntry(root, child, destination);
            return;
        }
        if (!entry.isFile()) return;
        String relative = root.toPath().relativize(entry.toPath()).toString();
        File target = new File(destination, relative).getCanonicalFile();
        if (!inside(destination.getCanonicalFile(), target)) throw new IOException("备份文件路径无效");
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法创建恢复目录");
        try (FileInputStream input = new FileInputStream(entry); FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            output.getFD().sync();
        }
    }

    private static boolean isZip(File file) throws IOException {
        if (file == null || !file.isFile() || file.length() < 4) return false;
        try (FileInputStream input = new FileInputStream(file)) {
            return input.read() == 'P' && input.read() == 'K';
        }
    }

    private static String safe(String path) {
        if (path == null) return "";
        String value = path.replace('\\', '/');
        while (value.startsWith("/")) value = value.substring(1);
        if (value.isEmpty() || value.equals("..") || value.contains("../") || value.contains("/..")) return "";
        return value;
    }

    private static boolean inside(File root, File file) throws IOException {
        String base = root.getCanonicalPath();
        String path = file.getCanonicalPath();
        return path.equals(base) || path.startsWith(base + File.separator);
    }

    private static void notifyProgress(Progress progress, String stage, int percent, long bytes, long total) {
        if (progress != null) progress.onProgress(stage, percent, bytes, total);
    }

    public interface Progress {

        void onProgress(String stage, int percent, long bytes, long total);
    }

    public interface BeforeRestore {

        void run() throws IOException;
    }

    public static final class CreateResult {

        public final String warning;

        private CreateResult(String warning) {
            this.warning = warning == null ? "" : warning;
        }

        public boolean hasWarning() {
            return !warning.isEmpty();
        }
    }

    private static final class Counter {

        private final long total;
        private final Progress progress;
        private long written;

        private Counter(long total, Progress progress) {
            this.total = total;
            this.progress = progress;
        }

        private void add(long size) {
            written += size;
            int percent = total <= 0 ? 40 : 40 + (int) Math.min(55, written * 55 / total);
            notifyProgress(progress, "写入完整备份", percent, written, total);
        }
    }

    public static final class RestoreResult {

        public final int sharedFiles;
        public final int loginFiles;
        public final int appFiles;
        public final boolean legacy;
        public final String warning;

        private RestoreResult(int sharedFiles, int loginFiles, int appFiles, boolean legacy, String warning) {
            this.sharedFiles = sharedFiles;
            this.loginFiles = loginFiles;
            this.appFiles = appFiles;
            this.legacy = legacy;
            this.warning = warning == null ? "" : warning;
        }

        public int fileCount() {
            return sharedFiles + loginFiles + appFiles;
        }

        public boolean hasWarning() {
            return !warning.isEmpty();
        }
    }
}
