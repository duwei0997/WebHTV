package com.fongmi.android.tv.netdisk;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Plain-Java executable contract tests: run main() with assertions enabled. */
public final class NetDiskFileOperationsTest {
    public static void main(String[] args) throws Exception {
        validatesWholeBatchBeforeWrites();
        continuesAfterPerItemFailureAndKeepsFailedSource();
        rejectsRootAndDescendantDestructiveOperations();
        rejectsExistingTargetWithoutWriting();
        recordsDeleteSuccessAndFailure();
        validatesAndExecutesFileAndDirectoryRename();
        treatsAmbiguousDeleteAsSuccessOnRetry();
        isolatesEachBatchDeleteAndRetriesWithFreshSession();
        rejectsIncompleteMutationListingAndRetainsFailures();
        restoresFocusToPreviousSurvivorAfterDelete();
        sortsNaturalNumbersAndDirectoriesFirst();
        System.out.println("NetDiskFileOperationsTest: PASS");
    }

    private static void validatesWholeBatchBeforeWrites() {
        Fake client = new Fake();
        List<NetDiskEntry> entries = Arrays.asList(file("a", "a"), file("a", "dir/a"));
        NetDiskFileOperations.Result result = NetDiskFileOperations.paste(client, entries, "dst", '/', false);
        check(client.writes.isEmpty(), "duplicate batch must be rejected before any write");
        check(result.succeeded.isEmpty() && result.errors.size() == 2, "each invalid top-level entry has an error");
        check(NetDiskFileOperations.checkedPath("x\\y", '/') .equals("x/y"), "separator normalization");
    }

    private static void continuesAfterPerItemFailureAndKeepsFailedSource() throws Exception {
        Fake client = new Fake();
        client.failMove.add("bad");
        List<NetDiskEntry> entries = Arrays.asList(file("bad", "bad"), file("good", "good"));
        NetDiskFileOperations.Result result = NetDiskFileOperations.paste(client, entries, "dest", '/', true);
        check(result.succeeded.size() == 1 && "good".equals(result.succeeded.get(0).getPath()), "success keeps the original selection for cut-buffer removal");
        check(result.errors.size() == 1 && result.errors.get(0).contains("bad"), "one error is reported");
        check(client.sources.contains("bad"), "failed move preserves source");
        check(!client.sources.contains("good"), "successful move removes source");
    }

    private static void rejectsRootAndDescendantDestructiveOperations() {
        Fake client = new Fake();
        NetDiskFileOperations.Result rootDelete = NetDiskFileOperations.delete(client,
                Collections.singletonList(new NetDiskEntry("", "", true, 0, 0)), '/');
        check(client.writes.isEmpty() && rootDelete.errors.size() == 1, "root delete rejected");
        boolean rejected = false;
        try { NetDiskFileOperations.validateTransfer("folder", "folder/child", true, '/'); }
        catch (IllegalArgumentException expected) { rejected = true; }
        check(rejected, "directory cannot be copied into its descendant");
    }

    private static void rejectsExistingTargetWithoutWriting() {
        Fake client = new Fake();
        client.existing.add(file("movie.mkv", "dest/movie.mkv"));
        NetDiskFileOperations.Result result = NetDiskFileOperations.paste(client,
                Collections.singletonList(file("movie.mkv", "source/movie.mkv")), "dest", '/', false);
        check(client.writes.isEmpty(), "existing destination must be rejected in preflight");
        check(result.succeeded.isEmpty() && result.errors.size() == 1, "conflict gets per-item error");
    }

    private static void recordsDeleteSuccessAndFailure() {
        Fake client = new Fake();
        client.failDelete.add("bad");
        NetDiskFileOperations.Result result = NetDiskFileOperations.delete(client,
                Arrays.asList(file("good", "good"), file("bad", "bad")), '/');
        check(result.succeeded.size() == 1 && "good".equals(result.succeeded.get(0).getPath()), "delete success recorded");
        check(result.errors.size() == 1 && result.failed.size() == 1, "delete failure reported and retry target retained");
    }

    private static void validatesAndExecutesFileAndDirectoryRename() {
        Fake client = new Fake();
        NetDiskEntry file = file("old.mkv", "folder/old.mkv");
        NetDiskFileOperations.Result renamed = NetDiskFileOperations.rename(client, file, "new.mkv", '/');
        check(renamed.succeeded.size() == 1 && client.moveTarget.equals("folder/new.mkv"), "file renamed within same parent");
        check(!client.lastDirectory, "file rename preserves file type");

        NetDiskEntry directory = new NetDiskEntry("old-dir", "old-dir", true, 0, 0);
        NetDiskFileOperations.Result directoryResult = NetDiskFileOperations.rename(client, directory, "new-dir", '/');
        check(directoryResult.succeeded.size() == 1 && client.lastDirectory, "directory rename preserves directory type");

        client.existing.add(file("occupied", "folder/occupied"));
        NetDiskFileOperations.Result conflict = NetDiskFileOperations.rename(client, file, "occupied", '/');
        check(conflict.succeeded.isEmpty() && conflict.failed.size() == 1, "rename refuses existing sibling");
        NetDiskFileOperations.Result invalid = NetDiskFileOperations.rename(client, file, "../escape", '/');
        check(invalid.succeeded.isEmpty() && invalid.failed.size() == 1, "rename rejects traversal name");
    }

    private static void treatsAmbiguousDeleteAsSuccessOnRetry() {
        Fake client = new Fake();
        NetDiskEntry entry = file("gone.txt", "gone.txt");
        client.existing.add(entry);
        client.failDeleteAfterRemove.add(entry.getPath());
        NetDiskFileOperations.Result first = NetDiskFileOperations.delete(client, Collections.singletonList(entry), '/');
        check(first.succeeded.isEmpty() && first.failed.size() == 1, "ambiguous response is retained for retry");
        NetDiskFileOperations.Result retry = NetDiskFileOperations.retryDelete(client, first.failed, '/');
        check(retry.succeeded.size() == 1 && retry.failed.isEmpty(), "already-removed target is completed idempotently");
    }

    private static void isolatesEachBatchDeleteAndRetriesWithFreshSession() {
        List<NetDiskEntry> remoteEntries = new ArrayList<>();
        List<String> lostResponses = new ArrayList<>();
        NetDiskEntry ambiguous = file("lost.txt", "lost.txt");
        NetDiskEntry normal = file("normal.txt", "normal.txt");
        remoteEntries.add(ambiguous);
        remoteEntries.add(normal);
        lostResponses.add(ambiguous.getPath());
        final int[] opens = {0};
        NetDiskFileOperations.Result result = NetDiskFileOperations.deleteRecovering(() -> {
            opens[0]++;
            return new Fake(remoteEntries, lostResponses);
        }, Arrays.asList(ambiguous, normal), '/');
        check(opens[0] == 3, "ambiguous delete gets a fresh verification session and next item gets its own session");
        check(result.succeeded.size() == 2 && result.failed.isEmpty() && result.errors.isEmpty(), "batch resolves lost response and completes all entries");
    }

    private static void rejectsIncompleteMutationListingAndRetainsFailures() {
        Fake client = new Fake();
        NetDiskEntry entry = file("retained.txt", "retained.txt");
        client.existing.add(entry);
        client.failDelete.add(entry.getPath());
        client.incompleteListing = true;
        NetDiskFileOperations.Result result = NetDiskFileOperations.deleteRecovering(() -> client,
                Collections.singletonList(entry), '/');
        check(result.succeeded.isEmpty() && result.failed.size() == 1,
                "incomplete listing must never turn deletion failure into success");
        check(result.errors.size() == 2 && result.errors.get(1).contains("incomplete listing"),
                "both initial and verification errors remain visible");
        final int[] opened = {0};
        NetDiskFileOperations.Result rejected = NetDiskFileOperations.deleteRecovering(() -> {
            opened[0]++;
            return client;
        }, Arrays.asList(entry, entry), '/');
        check(opened[0] == 0 && !rejected.errors.isEmpty(), "invalid batch rejected before any network write");
    }

    private static void restoresFocusToPreviousSurvivorAfterDelete() {
        List<NetDiskEntry> visible = Arrays.asList(file("a", "a"), file("b", "b"), file("c", "c"));
        check("a".equals(NetDiskFileOperations.focusAfterDelete(visible, Collections.singletonList(visible.get(1)))),
                "middle delete focuses previous survivor");
        check("b".equals(NetDiskFileOperations.focusAfterDelete(visible, Collections.singletonList(visible.get(0)))),
                "first delete focuses new first survivor");
        check("c".equals(NetDiskFileOperations.focusAfterDelete(visible, Arrays.asList(visible.get(0), visible.get(1)))),
                "multiple deletes beginning at first item focus new first survivor");
        check("a".equals(NetDiskFileOperations.focusAfterDelete(visible, Arrays.asList(visible.get(1), visible.get(2)))),
                "multiple deletes focus item before first removed when available");
        check(NetDiskFileOperations.focusAfterDelete(visible, visible) == null, "deleting all entries leaves no stale focus target");
    }

    private static void sortsNaturalNumbersAndDirectoriesFirst() {
        List<NetDiskEntry> values = new ArrayList<>(Arrays.asList(
                file("t10.mp4", "t10.mp4"), file("t2.mp4", "t2.mp4"),
                file("t1.mp4", "t1.mp4"), new NetDiskEntry("folder10", "folder10", true, 0, 0),
                new NetDiskEntry("folder2", "folder2", true, 0, 0)));
        values.sort(NetDiskEntry::compareTo);
        List<String> actual = new ArrayList<>();
        for (NetDiskEntry value : values) actual.add(value.getName());
        check(actual.equals(Arrays.asList("folder2", "folder10", "t1.mp4", "t2.mp4", "t10.mp4")),
                "directories first and natural numeric order");
    }

    private static NetDiskEntry file(String name, String path) { return new NetDiskEntry(name, path, false, 1, 0); }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }

    private static final class Fake implements NetDiskClient {
        final List<String> writes = new ArrayList<>();
        final List<String> sources = new ArrayList<>(Arrays.asList("bad", "good", "a", "b"));
        final List<String> failMove = new ArrayList<>();
        final List<String> failDelete = new ArrayList<>();
        final List<String> failDeleteAfterRemove;
        final List<NetDiskEntry> existing;
        String moveTarget = "";
        boolean lastDirectory;
        boolean incompleteListing;

        Fake() {
            this(new ArrayList<>(), new ArrayList<>());
        }

        Fake(List<NetDiskEntry> existing, List<String> failDeleteAfterRemove) {
            this.existing = existing;
            this.failDeleteAfterRemove = failDeleteAfterRemove;
        }
        @Override public List<NetDiskEntry> list(String path) {
            List<NetDiskEntry> result = new ArrayList<>();
            for (NetDiskEntry entry : existing) if (NetDiskCodec.parent(entry.getPath(), '/') .equals(path)) result.add(entry);
            return result;
        }
        @Override public List<NetDiskEntry> listForMutation(String path) {
            if (incompleteListing) throw new IllegalStateException("incomplete listing");
            return list(path);
        }
        @Override public InputStream open(String path, long start, long end) { return null; }
        @Override public long length(String path) { return 0; }
        @Override public void connect() { }
        @Override public void close() { }
        @Override public void copy(String source, String target, boolean directory) { writes.add("copy:" + source); }
        @Override public void move(String source, String target, boolean directory) {
            writes.add("move:" + source);
            moveTarget = target;
            lastDirectory = directory;
            if (failMove.contains(source)) throw new IllegalStateException("simulated move failure");
            sources.remove(source);
        }
        @Override public void delete(String path, boolean directory) {
            writes.add("delete:" + path);
            if (failDeleteAfterRemove.contains(path)) {
                existing.removeIf(entry -> path.equals(entry.getPath()));
                throw new IllegalStateException("simulated lost response after delete");
            }
            if (failDelete.contains(path)) throw new IllegalStateException("simulated delete failure");
            existing.removeIf(entry -> path.equals(entry.getPath()));
        }
    }
}
