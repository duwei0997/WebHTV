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
        check(result.errors.size() == 1, "delete failure reported and processing continues");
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
        final List<NetDiskEntry> existing = new ArrayList<>();
        @Override public List<NetDiskEntry> list(String path) { return new ArrayList<>(existing); }
        @Override public InputStream open(String path, long start, long end) { return null; }
        @Override public long length(String path) { return 0; }
        @Override public void connect() { }
        @Override public void close() { }
        @Override public void copy(String source, String target, boolean directory) { writes.add("copy:" + source); }
        @Override public void move(String source, String target, boolean directory) {
            writes.add("move:" + source);
            if (failMove.contains(source)) throw new IllegalStateException("simulated move failure");
            sources.remove(source);
        }
        @Override public void delete(String path, boolean directory) {
            writes.add("delete:" + path);
            if (failDelete.contains(path)) throw new IllegalStateException("simulated delete failure");
        }
    }
}
