package com.fongmi.android.tv.utils;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppBackupTest {

    @Test
    public void newBackupsUseShortPrefix() {
        String name = AppBackup.fileName();
        assertTrue(name.matches("bak-\\d{8}-\\d{4}\\.zip"));
    }

    @Test
    public void recognizesCurrentAndLegacyBackupNames() {
        assertTrue(AppBackup.isBackupZipName("bak-20260718-2226.zip"));
        assertTrue(AppBackup.isBackupZipName("webhtv-backup-20260718-2226.zip"));
        assertTrue(AppBackup.isBackupManifestName("bak-20260718-2226.json"));
        assertTrue(AppBackup.isBackupManifestName("webhtv-backup-20260718-2226.json"));
        assertFalse(AppBackup.isBackupZipName("backup-20260718-2226.zip"));
    }

    @Test
    public void validatesDownloadedArchiveByContentNotTemporaryName() throws Exception {
        File archive = File.createTempFile("webhtv-webdav-restore-", ".zip");
        try {
            try (ZipOutputStream output = new ZipOutputStream(new FileOutputStream(archive))) {
                output.putNextEntry(new ZipEntry("backup.json"));
                output.write("{}".getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
            assertFalse(AppBackup.isBackup(archive));
            assertTrue(AppBackup.isBackupArchive(archive));
            File invalid = File.createTempFile("webhtv-git-restore-", ".zip");
            try {
                try (ZipOutputStream output = new ZipOutputStream(new FileOutputStream(invalid))) {
                    output.putNextEntry(new ZipEntry("not-backup.txt"));
                    output.write("x".getBytes(StandardCharsets.UTF_8));
                    output.closeEntry();
                }
                assertFalse(AppBackup.isBackupArchive(invalid));
            } finally {
                assertTrue(invalid.delete());
            }
        } finally {
            assertTrue(archive.delete());
        }
    }

    @Test
    public void sortsCurrentAndLegacyNamesByTimestamp() {
        assertEquals("20260718-2226", AppBackup.backupSortKey("bak-20260718-2226.zip"));
        assertEquals("20260718-2225", AppBackup.backupSortKey("webhtv-backup-20260718-2225.zip"));
    }
}
