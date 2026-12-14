package com.fongmi.android.tv.netdisk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Same-account, synchronous operations. Call on a worker with an independent client. */
public final class NetDiskFileOperations {
    private NetDiskFileOperations() { }

    public static final class Result {
        public final List<NetDiskEntry> succeeded;
        public final List<String> errors;

        private Result(List<NetDiskEntry> succeeded, List<String> errors) {
            this.succeeded = Collections.unmodifiableList(new ArrayList<>(succeeded));
            this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
        }

        public static Result failure(Throwable error) {
            List<String> messages = new ArrayList<>();
            messages.add(error == null || error.getMessage() == null ? "操作失败" : error.getMessage());
            return new Result(Collections.emptyList(), messages);
        }
    }

    public static Result paste(NetDiskClient client, List<NetDiskEntry> entries,
                               String target, char separator, boolean cut) {
        return run(client, entries, target, separator, cut, false);
    }

    public static Result delete(NetDiskClient client, List<NetDiskEntry> entries, char sep) {
        return run(client, entries, "", sep, false, true);
    }

    private static Result run(NetDiskClient client, List<NetDiskEntry> entries, String target,
                              char sep, boolean cut, boolean deleting) {
        List<NetDiskEntry> ok = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        if (entries == null) {
            errors.add("选择项为空");
            return new Result(ok, errors);
        }
        // Snapshot and validate the entire batch before the first write.
        List<NetDiskEntry> batch = new ArrayList<>(entries);
        String[] paths = new String[batch.size()];
        String[] destinations = new String[batch.size()];
        String[] failures = new String[batch.size()];
        String destination = "";
        String global = null;
        try {
            if (client == null) throw new IllegalArgumentException("客户端为空");
            destination = checkedPath(target, sep);
        } catch (Exception e) { global = message(e); }
        Map<String, List<Integer>> names = new HashMap<>();
        for (int i = 0; i < batch.size(); i++) {
            try {
                NetDiskEntry entry = batch.get(i);
                if (entry == null) throw new IllegalArgumentException("选择项为空");
                paths[i] = checkedPath(entry.getPath(), sep);
                if (paths[i].isEmpty()) throw new IllegalArgumentException("账号根不能作为操作源");
                String name = checkedName(entry.getName(), sep);
                if (!name.equals(NetDiskCodec.name(paths[i], sep)))
                    throw new IllegalArgumentException("名称与路径不一致");
                destinations[i] = destination.isEmpty() ? name : destination + sep + name;
                if (!deleting) validateTransfer(paths[i], destinations[i], entry.isDirectory(), sep);
                String key = key(deleting ? paths[i] : name, sep);
                names.computeIfAbsent(key, ignored -> new ArrayList<>()).add(i);
            } catch (Exception e) { failures[i] = message(e); }
        }
        for (List<Integer> duplicates : names.values()) {
            if (duplicates.size() > 1) for (int i : duplicates) failures[i] = "批量选择含同名或重复路径";
        }
        for (int i = 0; i < batch.size(); i++) {
            for (int j = i + 1; j < batch.size(); j++) {
                if (paths[i] == null || paths[j] == null || batch.get(i) == null || batch.get(j) == null) continue;
                if ((batch.get(i).isDirectory() && descendant(paths[j], paths[i], sep))
                        || (batch.get(j).isDirectory() && descendant(paths[i], paths[j], sep))) {
                    failures[i] = failures[j] = "批量选择含父子重叠路径";
                }
            }
        }
        if (!deleting && global == null) {
            try {
                List<NetDiskEntry> existing = client.list(destination);
                if (existing == null) throw new IllegalStateException("目标目录枚举失败");
                Set<String> occupied = new HashSet<>();
                for (NetDiskEntry entry : existing) occupied.add(key(entry.getName(), sep));
                for (int i = 0; i < batch.size(); i++) {
                    if (batch.get(i) != null && occupied.contains(key(batch.get(i).getName(), sep)))
                        failures[i] = "目标已存在同名项";
                }
            } catch (Exception e) { global = message(e); }
        }
        for (int i = 0; i < batch.size(); i++) {
            NetDiskEntry entry = batch.get(i);
            String failure = global != null ? global : failures[i];
            try {
                if (failure != null) throw new IllegalArgumentException(failure);
                if (deleting) client.delete(paths[i], entry.isDirectory());
                else if (cut) client.move(paths[i], destinations[i], entry.isDirectory());
                else client.copy(paths[i], destinations[i], entry.isDirectory());
                ok.add(entry);
            } catch (Exception e) {
                errors.add((entry == null ? "<空项>" : entry.getName()) + ": " + message(e));
            }
        }
        return new Result(ok, errors);
    }

    /** Strict validation before normalization: never silently retarget destructive operations. */
    static String checkedPath(String path, char sep) {
        if (sep != '/' && sep != '\\') throw new IllegalArgumentException("路径分隔符无效");
        if (path == null) throw new IllegalArgumentException("路径为空");
        if (path.indexOf(':') >= 0) throw new IllegalArgumentException("仅接受账号相对路径");
        for (int i = 0; i < path.length(); i++) {
            if (path.charAt(i) < 32 || path.charAt(i) == 127) throw new IllegalArgumentException("路径含控制字符");
        }
        String value = path.replace('\\', '/');
        if (value.startsWith("/")) throw new IllegalArgumentException("仅接受账号相对路径");
        for (String segment : value.split("/", -1)) {
            if (".".equals(segment) || "..".equals(segment)) throw new IllegalArgumentException("路径含相对跳转");
            if (!segment.equals(segment.trim())) throw new IllegalArgumentException("路径段含首尾空白");
        }
        return NetDiskCodec.normalize(value, sep);
    }

    static String checkedName(String name, char sep) {
        String value = checkedPath(name, sep);
        if (value.isEmpty() || !value.equals(name) || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0)
            throw new IllegalArgumentException("名称无效");
        return value;
    }

    static void validateTransfer(String source, String target, boolean directory, char sep) {
        if (source.isEmpty() || target.isEmpty()) throw new IllegalArgumentException("账号根不能作为操作源或覆盖目标");
        if (key(source, sep).equals(key(target, sep)) || (directory && descendant(target, source, sep)))
            throw new IllegalArgumentException("目标不能是源本身或其后代");
    }

    private static boolean descendant(String child, String parent, char sep) {
        return key(child, sep).startsWith(key(parent, sep) + sep);
    }

    private static String key(String value, char sep) {
        return sep == '\\' ? value.toLowerCase(Locale.ROOT) : value;
    }

    private static String message(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
