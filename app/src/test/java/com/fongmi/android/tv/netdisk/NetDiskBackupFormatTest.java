package com.fongmi.android.tv.netdisk;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertThrows;

public class NetDiskBackupFormatTest {

    private static JsonObject account(String id, NetDiskType type) {
        NetDiskAccount account = NetDiskAccount.create(type);
        account.setId(id);
        account.setHost("nas.local");
        account.setShare("media");
        account.setUsername("viewer");
        JsonObject object = account.toJson();
        object.addProperty("password", "空格 secret 密码 ");
        return object;
    }

    private static String accounts(JsonElement... elements) {
        JsonObject root = new JsonObject();
        JsonArray array = new JsonArray();
        for (JsonElement element : elements) array.add(element);
        root.add("accounts", array);
        return root.toString();
    }

    private static String manifest(int count, boolean included) {
        JsonObject root = new JsonObject();
        NetDiskBackupFormat.addManifestFields(root, count, included);
        return root.toString();
    }

    @Test
    public void manualManifestIsVersionFiveAndNeverEncrypted() {
        JsonObject root = new JsonObject();
        NetDiskBackupFormat.addManifestFields(root, 2, true);
        assertEquals(5, root.get("version").getAsInt());
        assertFalse(root.get("netDiskCredentialsEncrypted").getAsBoolean());
        assertTrue(root.get("netDiskCredentialsIncluded").getAsBoolean());
        assertEquals(2, root.get("netDiskAccounts").getAsInt());
        assertEquals("netdisk-accounts.json", NetDiskBackupFormat.PLAIN_ENTRY);
    }

    @Test
    public void cleartextRoundTripPreservesAllProtocolsAndPasswords() {
        String text = accounts(account("smb", NetDiskType.SMB), account("dav", NetDiskType.WEBDAV), account("ftp", NetDiskType.FTP));
        JsonArray restored = NetDiskBackupFormat.parseAccounts(text).getAsJsonArray("accounts");
        assertEquals(3, restored.size());
        assertEquals("空格 secret 密码 ", restored.get(0).getAsJsonObject().get("password").getAsString());
        NetDiskBackupFormat.validateEntries(manifest(3, true), true, false);
        NetDiskBackupFormat.validateAccountCount(manifest(3, true), text);
    }

    @Test
    public void emptyManualListRemainsPresentAndValid() {
        NetDiskBackupFormat.validateEntries(manifest(0, true), true, false);
        NetDiskBackupFormat.validateAccountCount(manifest(0, true), accounts());
        assertEquals(0, NetDiskBackupFormat.parseAccounts(accounts()).getAsJsonArray("accounts").size());
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.validateEntries(manifest(0, true), false, false));
    }

    @Test
    public void automaticSnapshotHasNoCredentialEntry() {
        NetDiskBackupFormat.validateEntries(manifest(0, false), false, false);
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.validateEntries(manifest(0, false), true, false));
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.validateEntries(manifest(1, false), false, false));
    }

    @Test
    public void mixedEntriesAreRejectedEvenWithOldOrMissingManifest() {
        for (String text : new String[]{"", "{}", "{\"version\":4}", manifest(1, true)}) {
            assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.validateEntries(text, true, true));
        }
    }

    @Test
    public void oldEncryptedPayloadAndMissingManifestRemainCompatible() {
        NetDiskBackupFormat.validateEntries("", false, true);
        NetDiskBackupFormat.validateEntries("{\"version\":4,\"netDiskCredentialsEncrypted\":true}", false, true);
        NetDiskBackupFormat.validateEntries("broken old manifest", false, false);
        // Old encrypted payloads contain the same accounts array, without version metadata.
        assertEquals(1, NetDiskBackupFormat.parseAccounts(accounts(account("old", NetDiskType.SMB))).getAsJsonArray("accounts").size());
    }

    @Test
    public void plaintextRequiresConsistentManifest() {
        for (String text : new String[]{"", "{}", "[]", "null", "{", "{\"version\":4}",
                manifest(1, true).replace("false", "true"),
                manifest(1, true).replace("\"version\":5", "\"version\":5.5"),
                manifest(1, true).replace("\"version\":5", "\"version\":6")}) {
            assertThrows(text, IllegalArgumentException.class, () -> NetDiskBackupFormat.validateEntries(text, true, false));
        }
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.validateEntries(manifest(1, true), false, true));
    }

    @Test
    public void incorrectManifestCountRejectsBeforeRestore() {
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.validateAccountCount(manifest(2, true), accounts(account("one", NetDiskType.SMB))));
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.validateAccountCount(manifest(1, true), accounts()));
    }

    @Test
    public void malformedRootAndAccountEntriesAreRejected() {
        for (String text : new String[]{null, "", "null", "[]", "{}", "{\"accounts\":null}", "{\"accounts\":{}}",
                "{\"accounts\":[null]}", "{\"accounts\":[42]}", "{\"accounts\":[{}]}", "{\"accounts\":[]} trailing",
                "{accounts:[]}", "{\"accounts\":[],}", "{\"accounts\":[] // comment\n}"}) {
            assertThrows(String.valueOf(text), IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(text));
        }
    }

    @Test
    public void mixedValidAndInvalidListNeverSilentlyDropsInvalidAccount() {
        JsonArray array = new JsonArray();
        array.add(account("valid", NetDiskType.SMB));
        array.add(new JsonObject());
        JsonObject root = new JsonObject();
        root.add("accounts", array);
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(root.toString()));
    }

    @Test
    public void duplicateAndMissingIdsAreRejectedRatherThanGenerated() {
        JsonObject first = account("duplicate", NetDiskType.SMB);
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(first, first)));
        for (String id : new String[]{"", "   "}) {
            JsonObject object = account(id, NetDiskType.SMB);
            assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(object)));
        }
        first.remove("id");
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(first)));
    }

    @Test
    public void unavailableHostShareAndUnknownProtocolAreRejected() {
        for (String key : new String[]{"host", "share", "type"}) {
            for (String value : new String[]{"", "   "}) {
                JsonObject object = account("one", NetDiskType.SMB);
                object.addProperty(key, value);
                assertThrows(key, IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(object)));
            }
        }
        JsonObject object = account("one", NetDiskType.SMB);
        object.addProperty("type", "unknown");
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(object)));
    }

    @Test
    public void guestPasswordsAndSharelessDavFtpAreValid() {
        for (NetDiskType type : new NetDiskType[]{NetDiskType.WEBDAV, NetDiskType.FTP}) {
            JsonObject object = account("one", type);
            object.addProperty("password", "");
            object.remove("share");
            NetDiskBackupFormat.parseAccounts(accounts(object));
        }
    }

    @Test
    public void missingNullAndWrongTypePasswordsAreRejected() {
        JsonObject object = account("one", NetDiskType.SMB);
        object.remove("password");
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(object)));
        object.addProperty("password", (String) null);
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(object)));
        object.addProperty("password", 123);
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(object)));
        object.add("password", new JsonObject());
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(object)));
    }

    @Test
    public void malformedOptionalFieldsCannotBeSilentlyDefaulted() {
        for (String key : new String[]{"name", "share", "root", "username", "domain", "port", "secure"}) {
            JsonObject object = account("one", NetDiskType.SMB);
            object.add(key, new JsonObject());
            assertThrows(key, IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(object)));
        }
        for (Number value : new Number[]{-1, 65536, 1.5, 4294967296L}) {
            JsonObject object = account("one", NetDiskType.SMB);
            object.addProperty("port", value);
            assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(accounts(object)));
        }
    }

    @Test
    public void duplicateJsonFieldsAreRejectedInsteadOfLastValueWinning() {
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts("{\"accounts\":[],\"accounts\":[]}"));
        String text = accounts(account("one", NetDiskType.SMB)).replace("\"id\":\"one\"", "\"id\":\"one\",\"id\":\"two\"");
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.parseAccounts(text));
        String manifest = manifest(0, true).replace("\"version\":5", "\"version\":4,\"version\":5");
        assertThrows(IllegalArgumentException.class, () -> NetDiskBackupFormat.validateEntries(manifest, true, false));
    }
}
