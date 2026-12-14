package com.fongmi.android.tv.netdisk;

/**
 * 目录列举出来的一项。纯数据，不依赖 Android。
 *
 * <p>{@link #path} 一律是「账号内相对路径」且已用 {@link NetDiskType#separator()} 规范化，
 * 这样 SMB 与 WebDAV 共用同一套列表与浏览器逻辑，不必在界面层再区分协议。
 */
public final class NetDiskEntry {

    private final String name;
    private final String path;
    private final boolean directory;
    private final long size;
    private final long modified;

    public NetDiskEntry(String name, String path, boolean directory, long size, long modified) {
        this.name = name == null ? "" : name;
        this.path = path == null ? "" : path;
        this.directory = directory;
        this.size = size;
        this.modified = modified;
    }

    public String getName() {
        return name;
    }

    public String getPath() {
        return path;
    }

    public boolean isDirectory() {
        return directory;
    }

    public long getSize() {
        return size;
    }

    public long getModified() {
        return modified;
    }

    /** 是否应当直接送去播放（视频/音频/字幕）。 */
    public boolean isPlayable() {
        return !directory && NetDiskCodec.isMediaName(name);
    }

    /** 图片项由网盘图片查看页处理。 */
    public boolean isImage() {
        if (directory) return false;
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".bmp");
    }

    /** 目录在前，再按自然数字顺序比较名称；数值段用长度比较避免整型溢出。 */
    public int compareTo(NetDiskEntry other) {
        if (other == null) return -1;
        if (directory != other.directory) return directory ? -1 : 1;
        return compareNatural(name, other.name);
    }

    private static boolean isDigit(char value) {
        return value >= '0' && value <= '9';
    }

    private static int compareNatural(String left, String right) {
        int a = 0;
        int b = 0;
        while (a < left.length() && b < right.length()) {
            char ca = left.charAt(a);
            char cb = right.charAt(b);
            if (isDigit(ca) && isDigit(cb)) {
                int endA = a;
                int endB = b;
                while (endA < left.length() && isDigit(left.charAt(endA))) endA++;
                while (endB < right.length() && isDigit(right.charAt(endB))) endB++;
                int significantA = a;
                int significantB = b;
                while (significantA < endA && left.charAt(significantA) == '0') significantA++;
                while (significantB < endB && right.charAt(significantB) == '0') significantB++;
                int lengthA = endA - significantA;
                int lengthB = endB - significantB;
                if (lengthA != lengthB) return lengthA < lengthB ? -1 : 1;
                for (int i = 0; i < lengthA; i++) {
                    char da = left.charAt(significantA + i);
                    char db = right.charAt(significantB + i);
                    if (da != db) return da < db ? -1 : 1;
                }
                int zerosA = significantA - a;
                int zerosB = significantB - b;
                if (zerosA != zerosB) return zerosA < zerosB ? -1 : 1;
                a = endA;
                b = endB;
                continue;
            }
            char lowerA = Character.toLowerCase(ca);
            char lowerB = Character.toLowerCase(cb);
            if (lowerA != lowerB) return lowerA < lowerB ? -1 : 1;
            a++;
            b++;
        }
        if (a < left.length()) return 1;
        if (b < right.length()) return -1;
        return 0;
    }
}
