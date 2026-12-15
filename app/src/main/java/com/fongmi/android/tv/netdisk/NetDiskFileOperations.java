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
        public final List<NetDiskEntry> failed;
        public final List<String> errors;
        private final List<NetDiskEntry> retryable;

        private Result(List<NetDiskEntry> succeeded, List<NetDiskEntry> failed, List<String> errors) {
            this(succeeded, failed, errors, Collections.emptyList());
        }

        private Result(List<NetDiskEntry> succeeded, List<NetDiskEntry> failed, List<String> errors, List<NetDiskEntry> retryable) {
            this.retryable = Collections.unmodifiableList(new ArrayList<>(retryable));
            this.succeeded = Collections.unmodifiableList(new ArrayList<>(succeeded));
            this.failed = Collections.unmodifiableList(new ArrayList<>(failed));
            this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
        }

        public static Result failure(Throwable error) {
            List<String> messages = new ArrayList<>();
            messages.add(error == null || error.getMessage() == null ? "操作失败" : error.getMessage());
            return new Result(Collections.emptyList(), Collections.emptyList(), messages);
        }

        public static Result failure(NetDiskEntry entry, Throwable error) {
            return failure(entry, error, false);
        }

        private static Result failure(NetDiskEntry entry, Throwable error, boolean retryable) {
            List<String> messages = new ArrayList<>();
            messages.add((entry == null ? "<空项>" : entry.getName()) + ": " + message(error));
            List<NetDiskEntry> item = entry == null ? Collections.emptyList() : Collections.singletonList(entry);
            return new Result(Collections.emptyList(), item, messages, retryable ? item : Collections.emptyList());
        }
    }

    public static Result paste(NetDiskClient client, List<NetDiskEntry> entries,
                               String target, char separator, boolean cut) {
        return run(client, entries, target, separator, cut, false);
    }

    public static Result delete(NetDiskClient client, List<NetDiskEntry> entries, char sep) {
        return run(client, entries, "", sep, false, true);
    }

    /** Previous surviving item before the first successful deletion; otherwise the new first item. */
    public static String focusAfterDelete(List<NetDiskEntry> visible, List<NetDiskEntry> deleted) {
        if (visible == null || deleted == null || deleted.isEmpty()) return null;
        Set<String> removed = new HashSet<>();
        for (NetDiskEntry entry : deleted) if (entry != null) removed.add(entry.getPath());
        int first = visible.size();
        for (int i = 0; i < visible.size(); i++) {
            if (removed.contains(visible.get(i).getPath())) { first = i; break; }
        }
        if (first == visible.size()) return null;
        for (int i = first - 1; i >= 0; i--) {
            if (!removed.contains(visible.get(i).getPath())) return visible.get(i).getPath();
        }
        for (NetDiskEntry entry : visible) {
            if (!removed.contains(entry.getPath())) return entry.getPath();
        }
        return null;
    }

    @FunctionalInterface
    public interface ClientFactory {
        NetDiskClient open() throws Exception;
    }

    /** Delete each selected entry with an isolated session, then verify ambiguous failures on a new one. */
    public static Result deleteRecovering(ClientFactory factory, List<NetDiskEntry> entries, char sep) {
        if (factory == null || entries == null) return Result.failure(new IllegalArgumentException("客户端或选择项为空"));
        List<NetDiskEntry> batch = new ArrayList<>(entries);
        List<String> preflightErrors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (NetDiskEntry entry : batch) {
            try {
                if (entry == null) throw new IllegalArgumentException("选择项为空");
                String path = checkedPath(entry.getPath(), sep);
                if (path.isEmpty()) throw new IllegalArgumentException("账号根不能作为操作源");
                String name = checkedName(entry.getName(), sep);
                if (!name.equals(NetDiskCodec.name(path, sep))) throw new IllegalArgumentException("名称与路径不一致");
                if (!seen.add(key(path, sep))) throw new IllegalArgumentException("批量选择含重复路径");
            } catch (Exception error) {
                preflightErrors.add((entry == null ? "<空项>" : entry.getName()) + ": " + message(error));
            }
        }
        if (!preflightErrors.isEmpty()) return new Result(Collections.emptyList(), batch, preflightErrors);
        for (int i = 0; i < batch.size(); i++) for (int j = i + 1; j < batch.size(); j++) {
            NetDiskEntry first = batch.get(i), second = batch.get(j);
            if (first == null || second == null) continue;
            String a = checkedPath(first.getPath(), sep), b = checkedPath(second.getPath(), sep);
            if ((first.isDirectory() && descendant(b, a, sep)) || (second.isDirectory() && descendant(a, b, sep)))
                preflightErrors.add(first.getName() + "/" + second.getName() + ": 批量选择含父子重叠路径");
        }
        if (!preflightErrors.isEmpty()) return new Result(Collections.emptyList(), batch, preflightErrors);
        Result total = null;
        for (NetDiskEntry entry : batch) {
            Result first;
            try (NetDiskClient client = factory.open()) {
                first = delete(client, Collections.singletonList(entry), sep);
            } catch (Exception error) {
                first = Result.failure(entry, error, true);
            }
            if (!first.retryable.isEmpty()) {
                Result retry;
                try (NetDiskClient client = factory.open()) {
                    retry = retryDelete(client, Collections.singletonList(entry), sep);
                } catch (Exception error) {
                    retry = Result.failure(entry, error);
                }
                first = merge(first, retry);
            }
            total = total == null ? first : combine(total, first);
        }
        return total == null ? Result.failure(new IllegalArgumentException("选择项为空")) : total;
    }

    /** Retry failed deletes idempotently: an item already absent counts as completed. */
    public static Result retryDelete(NetDiskClient client, List<NetDiskEntry> entries, char sep) {
        List<NetDiskEntry> succeeded = new ArrayList<>();
        List<NetDiskEntry> failed = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        if (client == null || entries == null) return Result.failure(new IllegalArgumentException("客户端或选择项为空"));
        for (NetDiskEntry entry : entries) {
            try {
                if (entry == null) throw new IllegalArgumentException("选择项为空");
                String path = checkedPath(entry.getPath(), sep);
                if (path.isEmpty()) throw new IllegalArgumentException("账号根不能作为操作源");
                String name = checkedName(entry.getName(), sep);
                if (!name.equals(NetDiskCodec.name(path, sep))) throw new IllegalArgumentException("名称与路径不一致");
                String parent = NetDiskCodec.parent(path, sep);
                List<NetDiskEntry> siblings = client.listForMutation(parent);
                if (siblings == null) throw new IllegalStateException("无法检查删除结果");
                boolean exists = false;
                for (NetDiskEntry sibling : siblings) {
                    if (sibling != null && key(sibling.getPath(), sep).equals(key(path, sep))
                            && sibling.isDirectory() == entry.isDirectory()) {
                        exists = true;
                        break;
                    }
                }
                if (exists) client.delete(path, entry.isDirectory());
                succeeded.add(entry);
            } catch (Exception e) {
                if (entry != null) failed.add(entry);
                errors.add((entry == null ? "<空项>" : entry.getName()) + ": " + message(e));
            }
        }
        return new Result(succeeded, failed, errors);
    }

    /** Rename one item within its current parent, refusing to overwrite any existing sibling. */
    public static Result rename(NetDiskClient client, NetDiskEntry entry, String newName, char sep) {
        List<NetDiskEntry> succeeded = new ArrayList<>();
        List<NetDiskEntry> failed = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        try {
            if (client == null || entry == null) throw new IllegalArgumentException("客户端或条目为空");
            String source = checkedPath(entry.getPath(), sep);
            if (source.isEmpty()) throw new IllegalArgumentException("账号根不能重命名");
            String name = checkedName(newName, sep);
            if (!name.equals(entry.getName())) {
                String parent = NetDiskCodec.parent(source, sep);
                String target = parent.isEmpty() ? name : parent + sep + name;
                validateTransfer(source, target, entry.isDirectory(), sep);
                List<NetDiskEntry> siblings = client.listForMutation(parent);
                if (siblings == null) throw new IllegalStateException("无法确认同目录名称冲突");
                for (NetDiskEntry sibling : siblings) {
                    if (sibling == null || key(sibling.getName(), sep).equals(key(name, sep))
                            && !key(sibling.getPath(), sep).equals(key(source, sep)))
                        throw new IllegalStateException("同目录已存在该名称");
                }
                client.move(source, target, entry.isDirectory());
            }
            succeeded.add(entry);
        } catch (Exception e) {
            if (entry != null) failed.add(entry);
            errors.add((entry == null ? "<空项>" : entry.getName()) + ": " + message(e));
        }
        return new Result(succeeded, failed, errors);
    }

    /** Merge a first attempt with its retry; only unresolved failures remain actionable. */
    public static Result merge(Result first, Result retry) {
        List<NetDiskEntry> succeeded = new ArrayList<>(first.succeeded);
        succeeded.addAll(retry.succeeded);
        List<NetDiskEntry> failed = new ArrayList<>(first.failed);
        failed.removeAll(retry.succeeded);
        List<String> errors = new ArrayList<>();
        for (String error : first.errors) {
            boolean resolved = false;
            for (NetDiskEntry entry : retry.succeeded) {
                if (error.startsWith(entry.getName() + ": ")) { resolved = true; break; }
            }
            if (!resolved) errors.add(error);
        }
        errors.addAll(retry.errors);
        return new Result(succeeded, failed, errors);
    }

    /** Combine independent per-item outcomes without treating one as a retry of another. */
    public static Result combine(Result first, Result next) {
        List<NetDiskEntry> succeeded = new ArrayList<>(first.succeeded);
        succeeded.addAll(next.succeeded);
        List<NetDiskEntry> failed = new ArrayList<>(first.failed);
        failed.addAll(next.failed);
        List<String> errors = new ArrayList<>(first.errors);
        errors.addAll(next.errors);
        return new Result(succeeded, failed, errors);
    }

    private static Result run(NetDiskClient client, List<NetDiskEntry> entries, String target,
                              char sep, boolean cut, boolean deleting) {
        List<NetDiskEntry> ok = new ArrayList<>();
        List<NetDiskEntry> failed = new ArrayList<>();
        List<NetDiskEntry> retryable = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        if (entries == null) {
            errors.add("选择项为空");
            return new Result(ok, Collections.emptyList(), errors);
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
                List<NetDiskEntry> existing = client.listForMutation(destination);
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
                if (entry != null) {
                    failed.add(entry);
                    if (deleting && failure == null) retryable.add(entry);
                }
                errors.add((entry == null ? "<空项>" : entry.getName()) + ": " + message(e));
            }
        }
        return new Result(ok, failed, errors, retryable);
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

    private static String message(Throwable e) {
        return e == null ? "操作失败" : e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
