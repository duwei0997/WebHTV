#!/usr/bin/env python3
"""Offline regression for the *working-tree* backup implementation (JDK 17+).

Run from any directory: python3 scripts/verify_backup_restore_jvm.py
Requires javac/java and cached Gson 2.14.0; never invokes Gradle or downloads jars.
All Java scaffolding, fixtures, classes and runtime files live in TemporaryDirectory.
Eight production sources and existing JUnit test sources are compiled unchanged.

STUB BOUNDARY:
* Android Context/SharedPreferences are synchronous in-memory maps; commit failure,
  Android XML persistence/concurrency and process death are outside this harness.
* AndroidKeyStore builder types only compile; no provider is installed. Real
  NetDiskCrypto executes its local-key fallback and real JCE AES-GCM operations.
* Base64 and Os.rename delegate to JDK Base64 / atomic Files.move.
* Path performs real temporary filesystem IO. It observes the destination lookup
  immediately preceding restoreStagedAppFiles (not a replacement of that method).
* Backup validates a minimal synthetic config and records database restore calls;
  Room/database/preferences internals are not executed. SyncFiles/LoginStateSync
  record calls and inspect the app-file sentinel; their nested ZIP logic is stubbed.
* App/config loaders/events/session/network URL model are minimal no-op dependencies.
* A small @Test/Assert shim runs every current NetDiskBackupFormatTest method and
  AppBackupTest method; it is deliberately not a general-purpose JUnit substitute.

Not covered: device keystore/provider branches, Android UI/cloud transport, actual
Room/shared/login restoration, legacy gzip backup, disk/commit fault injection.
"""
from __future__ import annotations

import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import textwrap
import warnings
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com/fongmi/android/tv"
MAIN = ROOT / "app/src/main/java"
TEST = ROOT / "app/src/test/java"
REAL = [f"{PACKAGE}/utils/AppBackup.java"] + [
    f"{PACKAGE}/netdisk/{name}.java" for name in (
        "NetDiskBackupFormat", "NetDiskCredentialStore", "NetDiskBackupCrypto",
        "NetDiskAccount", "NetDiskType", "NetDiskStore", "NetDiskCrypto",
    )
]
TESTS = [f"{PACKAGE}/netdisk/NetDiskBackupFormatTest.java",
         f"{PACKAGE}/utils/AppBackupTest.java"]
JAVA_PACKAGE = "com.fongmi.android.tv.netdisk"
H = JAVA_PACKAGE + ".BackupJvmHarness"

STUBS = {
    "android/content/SharedPreferences.java": r"""
        package android.content;
        import java.util.Map;
        public interface SharedPreferences {
            Map<String, ?> getAll(); String getString(String key, String fallback);
            Editor edit();
            interface Editor {
                Editor putString(String key, String value); Editor remove(String key);
                boolean commit(); void apply();
            }
        }
    """,
    "android/content/Context.java": r"""
        package android.content;
        public class Context {
            public static final int MODE_PRIVATE = 0;
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return com.fongmi.android.tv.App.preferences(name);
            }
        }
    """,
    "android/util/Base64.java": r"""
        package android.util;
        public class Base64 {
            public static final int DEFAULT=0, NO_WRAP=2;
            public static String encodeToString(byte[] value,int flags) {
                return java.util.Base64.getEncoder().encodeToString(value);
            }
            public static byte[] decode(String value,int flags) {
                return java.util.Base64.getDecoder().decode(value.replaceAll("\\s", ""));
            }
        }
    """,
    "android/security/keystore/KeyProperties.java": r"""
        package android.security.keystore;
        public class KeyProperties {
            public static final String KEY_ALGORITHM_AES="AES", BLOCK_MODE_GCM="GCM",
                ENCRYPTION_PADDING_NONE="NoPadding";
            public static final int PURPOSE_ENCRYPT=1, PURPOSE_DECRYPT=2;
        }
    """,
    "android/security/keystore/KeyGenParameterSpec.java": r"""
        package android.security.keystore;
        public class KeyGenParameterSpec implements java.security.spec.AlgorithmParameterSpec {
            public static class Builder {
                public Builder(String alias,int purpose) {}
                public Builder setBlockModes(String... modes) { return this; }
                public Builder setEncryptionPaddings(String... pads) { return this; }
                public Builder setKeySize(int size) { return this; }
                public KeyGenParameterSpec build() { return new KeyGenParameterSpec(); }
            }
        }
    """,
    "android/system/Os.java": r"""
        package android.system;
        public class Os {
            public static void rename(String from,String to) throws java.io.IOException {
                java.nio.file.Files.move(java.nio.file.Paths.get(from),java.nio.file.Paths.get(to),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            }
        }
    """,
    "com/github/catvod/utils/Path.java": r"""
        package com.github.catvod.utils;
        import java.io.*;
        import java.nio.file.Files;
        import com.fongmi.android.tv.netdisk.BackupJvmHarness;
        public class Path {
            public static File base;
            public static File cache() { File f=new File(base,"cache"); f.mkdirs(); return f; }
            public static File cache(String name) { return new File(cache(),name); }
            public static File files() {
                // The real AppBackup calls Path.files() as restoreStagedAppFiles' destination.
                for (StackTraceElement e:Thread.currentThread().getStackTrace())
                    if (e.getClassName().endsWith(".AppBackup") && e.getMethodName().equals("restoreInternal")) {
                        BackupJvmHarness.events.add("staged-destination"); break;
                    }
                File f=new File(base,"files"); f.mkdirs(); return f;
            }
            public static File files(String name) { return new File(files(),name); }
            public static File create(File f) throws IOException {
                Files.createDirectories(f.toPath().getParent()); return f;
            }
            public static byte[] readToByte(File f) throws IOException { return Files.readAllBytes(f.toPath()); }
            public static String read(File f) {
                try { return Files.readString(f.toPath()); } catch(IOException e) { return ""; }
            }
            public static void write(File f,byte[] bytes) throws IOException { Files.write(create(f).toPath(),bytes); }
            public static void clear(File f) {
                if(f==null || !f.exists()) return;
                if(f.isDirectory()) { File[] children=f.listFiles(); if(children!=null) for(File c:children) clear(c); }
                if(!f.delete()) throw new IllegalStateException("temporary cleanup failed: "+f);
            }
        }
    """,
    f"{PACKAGE}/App.java": r"""
        package com.fongmi.android.tv;
        import android.content.*;
        import java.io.File;
        import java.util.*;
        public class App extends Context {
            private static final App INSTANCE=new App();
            private static final Map<String,MemoryPreferences> PREFS=new TreeMap<>();
            public static App get() { return INSTANCE; }
            public static com.google.gson.Gson gson() { return new com.google.gson.Gson(); }
            public static MemoryPreferences preferences(String name) {
                return PREFS.computeIfAbsent(name,k->new MemoryPreferences());
            }
            public static String snapshot() {
                Map<String,Object> result=new TreeMap<>();
                PREFS.forEach((k,v)->result.put(k,new TreeMap<>(v.values)));
                return result.toString();
            }
            public File getNoBackupFilesDir() {
                File f=new File(com.github.catvod.utils.Path.base,"no-backup");f.mkdirs();return f;
            }
            public static class MemoryPreferences implements SharedPreferences {
                private final Map<String,String> values=new TreeMap<>();
                public Map<String,?> getAll() { return new TreeMap<>(values); }
                public String getString(String k,String fallback) { return values.getOrDefault(k,fallback); }
                public Editor edit() {
                    return new Editor() {
                        final Map<String,String> puts=new HashMap<>(); final Set<String> removes=new HashSet<>();
                        public Editor putString(String k,String v) { puts.put(k,v);return this; }
                        public Editor remove(String k) { removes.add(k);return this; }
                        public boolean commit() { removes.forEach(values::remove);values.putAll(puts);return true; }
                        public void apply() { commit(); }
                    };
                }
            }
        }
    """,
    f"{PACKAGE}/bean/Backup.java": r"""
        package com.fongmi.android.tv.bean;
        import com.google.gson.*;
        import com.fongmi.android.tv.netdisk.BackupJvmHarness;
        public class Backup {
            private final JsonObject data;
            private Backup(JsonObject o) { data=o; }
            public static Backup create() { return objectFrom("{\"config\":{\"fixture\":true}}"); }
            public static Backup objectFrom(String text) {
                return new Backup(JsonParser.parseString(text).getAsJsonObject());
            }
            public JsonObject getConfig() {
                return data.has("config") ? data.getAsJsonObject("config") : new JsonObject();
            }
            public int getWebHomeExtensionPreferenceCount() { return 0; }
            public int getWebHomeExtensionSourceCount() { return 0; }
            public String toString() { return data.toString(); }
            public void restore(boolean includeSettings) { BackupJvmHarness.writeEvent("database"); }
            public void restore() { BackupJvmHarness.writeEvent("database"); }
            public static void refreshWebHomeExtensions() {}
        }
    """,
    f"{PACKAGE}/utils/SyncFiles.java": r"""
        package com.fongmi.android.tv.utils;
        import java.io.*;
        import com.fongmi.android.tv.netdisk.BackupJvmHarness;
        public class SyncFiles {
            public static final String CUSTOM_CSP_PATH="fixture-csp";
            public static final String[] DEFAULT_PATHS={};
            public static String[] getPaths(String[] paths) { return paths; }
            public static int countFiles(String path) { return 0; }
            public static Archive createArchive(String[] paths) { return null; }
            public static int countArchiveFiles(File file,String path) { BackupJvmHarness.validations++;return 0; }
            public static int restoreArchive(File file) { BackupJvmHarness.writeEvent("shared");return 1; }
            public static class Archive {
                public File getFile() { return null; } public long getZipSize() { return 0; }
                public int getCount() { return 0; } public void delete() {}
            }
        }
    """,
    f"{PACKAGE}/utils/LoginStateSync.java": r"""
        package com.fongmi.android.tv.utils;
        import java.io.File;
        import com.fongmi.android.tv.netdisk.BackupJvmHarness;
        public class LoginStateSync {
            public static Archive createArchive() { return null; }
            public static int restoreArchive(File file) { BackupJvmHarness.writeEvent("login");return 1; }
            public static class Archive {
                public File getFile() { return null; } public long getZipSize() { return 0; }
                public int getCount() { return 0; } public void delete() {}
            }
        }
    """,
    f"{PACKAGE}/utils/FileUtil.java": r"""
        package com.fongmi.android.tv.utils;
        public class FileUtil {
            public static void gzipDecompress(java.io.File a,java.io.File b) throws java.io.IOException {
                throw new java.io.IOException("gzip restoration is outside this harness");
            }
        }
    """,
    f"{PACKAGE}/netdisk/NetDiskSession.java": r"""
        package com.fongmi.android.tv.netdisk;
        public class NetDiskSession {
            public static NetDiskSession get() { return new NetDiskSession(); }
            public void close() { BackupJvmHarness.events.add("session-close"); }
        }
    """,
    f"{PACKAGE}/netdisk/NetDiskUrl.java": r"""
        package com.fongmi.android.tv.netdisk;
        public class NetDiskUrl {
            public static class Remote {
                public String getHost() { return ""; } public String getShare() { return ""; }
                public String getUsername() { return ""; } public NetDiskType getType() { return NetDiskType.SMB; }
            }
        }
    """,
    "com/github/catvod/crawler/SpiderDebug.java": r"""
        package com.github.catvod.crawler;
        public class SpiderDebug { public static void log(String a,String b,Object...args) {} }
    """,
    f"{PACKAGE}/impl/Callback.java": "package com.fongmi.android.tv.impl; public class Callback {}",
    f"{PACKAGE}/api/loader/BaseLoader.java": r"""
        package com.fongmi.android.tv.api.loader;
        public class BaseLoader { public static BaseLoader get() { return new BaseLoader(); } public void clear() {} }
    """,
    f"{PACKAGE}/event/ConfigEvent.java": "package com.fongmi.android.tv.event; public class ConfigEvent {public static void common(){}}",
    f"{PACKAGE}/event/RefreshEvent.java": r"""
        package com.fongmi.android.tv.event;
        public class RefreshEvent { public static void keep(){} public static void history(){} public static void home(){} }
    """,
    "org/junit/Test.java": r"""
        package org.junit;
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        @java.lang.annotation.Target(java.lang.annotation.ElementType.METHOD)
        public @interface Test {}
    """,
    "org/junit/Assert.java": r"""
        package org.junit;
        public class Assert {
            public interface ThrowingRunnable { void run() throws Throwable; }
            public static void fail(String message) { throw new AssertionError(message); }
            public static void assertTrue(boolean b) { if(!b) fail("expected true"); }
            public static void assertFalse(boolean b) { if(b) fail("expected false"); }
            public static void assertEquals(Object a,Object b) {
                if(!java.util.Objects.equals(a,b)) fail("expected "+a+", got "+b);
            }
            public static void assertEquals(String message,Object a,Object b) {
                try { assertEquals(a,b); } catch(AssertionError e) { fail(message+": "+e.getMessage()); }
            }
            public static <T extends Throwable> T assertThrows(Class<T> type,ThrowingRunnable r) {
                return assertThrows("",type,r);
            }
            public static <T extends Throwable> T assertThrows(String label,Class<T> type,ThrowingRunnable r) {
                try { r.run(); } catch(Throwable t) {
                    if(type.isInstance(t)) return type.cast(t);
                    throw new AssertionError(label+": expected "+type+", got "+t,t);
                }
                throw new AssertionError(label+": expected "+type);
            }
        }
    """,
}

HARNESS = r'''
package com.fongmi.android.tv.netdisk;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.utils.AppBackup;
import com.github.catvod.utils.Path;
import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

public class BackupJvmHarness {
    public static final List<String> events=new ArrayList<>();
    public static int validations;
    private static final String FIELD=__SECRET_FIELD__;
    private static final String DATA="{\"config\":{\"fixture\":true}}";
    private static final String EMPTY="{\"accounts\":[]}";
    private static final String OLD="old secret 密码 ";
    private static final String NEW="new secret 密码 ";
    private static File work;
    private static int checks, cases;
    private static boolean enforceWrites;

    static void check(boolean b,String message) {
        checks++; if(!b) throw new AssertionError(message+"; events="+events);
    }
    static char[] phrase(boolean right) {
        return (right ? "fixture independent phrase" : "incorrect fixture phrase").toCharArray();
    }
    static File live() { return new File(Path.base,"files"); }
    static File sentinel() { return new File(live(),"mpv/probe.conf"); }
    public static void writeEvent(String name) {
        if(enforceWrites) {
            check(events.contains("before"),name+" ran before hook");
            check(Path.read(sentinel()).equals("incoming"),name+" ran before real staged-file restore");
        }
        events.add(name);
    }
    static void resetObservations() { events.clear(); validations=0; enforceWrites=false; }
    static void seed() throws Exception {
        NetDiskCredentialStore.restoreFromBackup(accounts("old",OLD));
        NetDiskCredentialStore.putPassword("orphan","stale orphan secret");
        App.preferences("net_disk_credentials").edit().putString("unrelated","keep me").commit();
        Files.createDirectories(sentinel().toPath().getParent());
        Files.writeString(sentinel().toPath(),"original");
        resetObservations();
    }
    static String accounts(String id,String secret) {
        JsonArray list=new JsonArray();
        for(NetDiskType type:NetDiskType.values()) {
            NetDiskAccount a=NetDiskAccount.create(type);a.setId(id+"-"+type.id());
            a.setHost("nas.fixture");a.setShare("media");a.setUsername("viewer");
            a.setRoot("/fixture");a.setSecure(type==NetDiskType.WEBDAV);
            JsonObject item=a.toJson(); item.addProperty(FIELD,secret);list.add(item);
        }
        JsonObject root=new JsonObject();root.add("accounts",list);return root.toString();
    }
    static String manifest(int count,boolean included) {
        JsonObject m=new JsonObject();NetDiskBackupFormat.addManifestFields(m,count,included);return m.toString();
    }
    static Map<String,String> payload(String manifest,String plain,String encrypted) {
        Map<String,String> e=new LinkedHashMap<>();
        // App files come first to ensure invalid later entries cannot cause early live writes.
        e.put("app-files/mpv/probe.conf","incoming");e.put("app-files/new-file.txt","incoming");
        e.put("shared-files.zip","shared stub fixture");e.put("login-state.zip","login stub fixture");
        e.put("backup.json",DATA);
        if(manifest!=null)e.put("manifest.json",manifest);
        if(plain!=null)e.put(NetDiskBackupFormat.PLAIN_ENTRY,plain);
        if(encrypted!=null)e.put(NetDiskBackupFormat.ENCRYPTED_ENTRY,encrypted);
        return e;
    }
    static File zip(String name,Map<String,String> entries) throws Exception {
        File f=new File(work,name);
        try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(f))) {
            for(Map.Entry<String,String> e:entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue().getBytes(StandardCharsets.UTF_8));z.closeEntry();
            }
        }
        return f;
    }
    static String entry(File f,String name) throws Exception {
        try(ZipFile z=new ZipFile(f)) {
            ZipEntry e=z.getEntry(name);
            return e==null ? null : new String(z.getInputStream(e).readAllBytes(),StandardCharsets.UTF_8);
        }
    }
    static Map<String,String> tree(File dir) throws Exception {
        Map<String,String> result=new TreeMap<>();
        if(dir.isDirectory())try(var files=Files.walk(dir.toPath())) {
            for(java.nio.file.Path p:files.filter(Files::isRegularFile).toList())
                result.put(dir.toPath().relativize(p).toString(),Base64.getEncoder().encodeToString(Files.readAllBytes(p)));
        }
        return result;
    }
    static Map<String,String> treeUnchecked(File dir) {
        try { return tree(dir); } catch(Exception e) { throw new RuntimeException(e); }
    }
    static void assertLocal(String id,String secret) throws Exception {
        check(NetDiskCredentialStore.get().size()==3,"three protocols missing");
        NetDiskCredentialStore.reload();
        for(NetDiskType type:NetDiskType.values()) {
            String key=id+"-"+type.id();
            check(NetDiskCredentialStore.get().get(key).getPassword().isEmpty(),"account object contains secret");
            check(NetDiskCredentialStore.getPassword(key).equals(secret),"real local decrypt mismatch "+key);
            String stored=App.preferences("net_disk_credentials").getString("webhtv_net_disk_"+key,"");
            check(stored.startsWith("local-v1:") && !stored.contains(secret),"fallback encryption missing");
            check(NetDiskCrypto.decrypt(stored).equals(secret),"direct real NetDiskCrypto round trip");
        }
        String raw=Path.read(Path.files("net_disk_accounts.json"));
        check(!raw.contains(secret) && !raw.contains("\""+FIELD+"\""),"account JSON leaked secret");
        check(Files.size(new File(App.get().getNoBackupFilesDir(),"net_disk.key").toPath())==32,"local key size");
        check(NetDiskCredentialStore.getPassword("orphan").isEmpty(),"orphan secret was not removed");
        check(App.preferences("net_disk_credentials").getString("unrelated","").equals("keep me"),"unrelated preference cleared");
    }
    static void success(File f,char[] phrase,boolean hasManifest) throws Exception {
        resetObservations();enforceWrites=true;
        Map<String,String> filesBefore=tree(live());
        String prefsBefore=App.snapshot();String accountsBefore=NetDiskCredentialStore.get().toJson();
        AppBackup.RestoreResult result=AppBackup.restore(f,null,phrase,()->{
            check(events.isEmpty(),"hook was not first restore action");
            check(!hasManifest || validations>0,"hook preceded manifest validation");
            check(treeUnchecked(live()).equals(filesBefore),"hook saw already modified app files");
            check(App.snapshot().equals(prefsBefore),"hook saw already modified preferences");
            check(NetDiskCredentialStore.get().toJson().equals(accountsBefore),"hook saw modified account cache");
            check(new File(Path.cache(),"unused").getParentFile().isDirectory(),"cache unavailable");
            events.add("before");
        });
        enforceWrites=false;
        check(events.indexOf("before")==0 && events.indexOf("staged-destination")==1,"staging invocation preceded hook");
        check(events.indexOf("shared")>1 && events.indexOf("login")>events.indexOf("shared") &&
              events.indexOf("database")>events.indexOf("login"),"restore ordering");
        check(result.appFiles==2 && result.sharedFiles==1 && result.loginFiles==1,"restore result counters");
        check(Path.read(sentinel()).equals("incoming"),"staged data missing");
        if(phrase!=null) for(char c:phrase)check(c==0,"restore phrase was not wiped");
    }
    static void reject(File f,char[] phrase,String label) throws Exception {
        seed();
        Map<String,String> files=tree(live()),keys=tree(App.get().getNoBackupFilesDir());
        String prefs=App.snapshot(), cache=NetDiskCredentialStore.get().toJson();
        byte[] source=Files.readAllBytes(f.toPath());
        boolean failed=false;
        try { AppBackup.restore(f,null,phrase,()->events.add("before")); }
        catch(IOException expected) { failed=true; }
        check(failed,label+" was accepted");
        check(events.isEmpty(),label+" invoked hook/staged/database/shared/login/session: "+events);
        check(tree(live()).equals(files),label+" changed live file bytes");
        check(tree(App.get().getNoBackupFilesDir()).equals(keys),label+" changed local key bytes");
        check(App.snapshot().equals(prefs),label+" changed preferences");
        check(NetDiskCredentialStore.get().toJson().equals(cache),label+" changed cache");
        check(Arrays.equals(source,Files.readAllBytes(f.toPath())),label+" changed input archive");
        check(tree(Path.cache()).isEmpty(),label+" leaked temporary staged files");
        if(phrase!=null)for(char c:phrase)check(c==0,label+" phrase not wiped");
        cases++;System.out.println("PASS reject: "+label);
    }
    static void creationAndPlainRestore() throws Exception {
        seed();File manual=new File(work,"manual.zip");
        char[] obsolete=phrase(true);AppBackup.create(manual,null,obsolete);
        for(char c:obsolete)check(c==0,"create phrase not wiped");
        String plain=entry(manual,NetDiskBackupFormat.PLAIN_ENTRY);
        check(plain!=null && plain.contains(OLD),"manual plaintext secret missing");
        check(entry(manual,NetDiskBackupFormat.ENCRYPTED_ENTRY)==null,"manual has enc entry");
        NetDiskBackupFormat.validateEntries(entry(manual,"manifest.json"),true,false);
        NetDiskBackupFormat.validateAccountCount(entry(manual,"manifest.json"),plain);
        check(entry(manual,"app-files/net_disk_accounts.json")==null,"raw account file copied");
        check(!AppBackup.requiresNetDiskPassword(manual),"manual asks for legacy phrase");
        File auto=new File(work,"automatic.zip");AppBackup.createAutomatic(auto);
        check(entry(auto,NetDiskBackupFormat.PLAIN_ENTRY)==null && entry(auto,NetDiskBackupFormat.ENCRYPTED_ENTRY)==null,"automatic includes netdisk entry");
        NetDiskBackupFormat.validateEntries(entry(auto,"manifest.json"),false,false);
        try(ZipFile z=new ZipFile(auto)) {
            for(ZipEntry e:Collections.list(z.entries())) {
                String bytes=new String(z.getInputStream(e).readAllBytes(),StandardCharsets.UTF_8);
                check(!bytes.contains(OLD),"automatic entry leaked fixture secret: "+e.getName());
            }
        }
        // Automatic restore must preserve target accounts and encrypted preferences.
        String originalPrefs=App.snapshot();String originalAccounts=NetDiskCredentialStore.get().toJson();
        resetObservations();AppBackup.restore(auto);
        check(App.snapshot().equals(originalPrefs) && NetDiskCredentialStore.get().toJson().equals(originalAccounts),"automatic restore replaced target credentials");
        File incoming=zip("plain.zip",payload(manifest(3,true),accounts("new",NEW),null));
        seed();success(incoming,null,true);assertLocal("new",NEW);
        check(NetDiskCredentialStore.getPassword("old-smb").isEmpty(),"old secret survived replacement");
        // Empty list produced by actual create(), not only a synthetic ZIP.
        NetDiskCredentialStore.restoreFromBackup(EMPTY);File empty=new File(work,"empty-manual.zip");
        AppBackup.create(empty);
        check(EMPTY.equals(entry(empty,NetDiskBackupFormat.PLAIN_ENTRY)),"empty manual list omitted");
        check(entry(empty,NetDiskBackupFormat.ENCRYPTED_ENTRY)==null,"empty manual enc entry");
        seed();resetObservations();AppBackup.restore(empty,null,null,()->events.add("before"));
        check(NetDiskCredentialStore.get().isEmpty(),"empty restore retained accounts");
        check(App.preferences("net_disk_credentials").getAll().keySet().stream().noneMatch(k->k.startsWith("webhtv_net_disk_")),"empty restore retained encrypted secrets");
        cases++;System.out.println("PASS create/plain/empty/automatic + real local AES-GCM");
    }
    static void oldEncryption() throws Exception {
        String plain=accounts("legacy",NEW);JsonObject encrypted=NetDiskBackupCrypto.encrypt(plain,phrase(true));
        check(NetDiskBackupCrypto.decrypt(encrypted,phrase(true)).equals(plain),"legacy real crypto fixture mismatch");
        String oldManifest="{\"version\":4,\"netDiskCredentialsEncrypted\":true}";
        File old=zip("old.zip",payload(oldManifest,null,encrypted.toString()));
        check(AppBackup.requiresNetDiskPassword(old),"legacy detection failed");
        seed();success(old,phrase(true),true);assertLocal("legacy",NEW);
        seed();success(zip("old-no-manifest.zip",payload(null,null,encrypted.toString())),phrase(true),false);
        reject(old,phrase(false),"legacy wrong phrase");reject(old,null,"legacy missing phrase");
        JsonObject tampered=encrypted.deepCopy();byte[] bytes=Base64.getDecoder().decode(tampered.get("data").getAsString());
        bytes[bytes.length-1]^=1;tampered.addProperty("data",Base64.getEncoder().encodeToString(bytes));
        reject(zip("tampered.zip",payload(oldManifest,null,tampered.toString())),phrase(true),"legacy GCM tag corrupted");
        reject(zip("broken-envelope.zip",payload(oldManifest,null,"{}")),phrase(true),"legacy damaged envelope");
        JsonObject invalid=NetDiskBackupCrypto.encrypt("{\"accounts\":[{}]}",phrase(true));
        reject(zip("bad-decrypted.zip",payload(oldManifest,null,invalid.toString())),phrase(true),"legacy authenticated but malformed account");
        cases++;System.out.println("PASS legacy correct phrase incl. absent manifest");
    }
    static void malformedArchives() throws Exception {
        reject(zip("mixed.zip",payload(manifest(3,true),accounts("new",NEW),"{}")),null,"plain plus encrypted entry");
        reject(zip("count.zip",payload(manifest(2,true),accounts("new",NEW),null)),null,"account count mismatch");
        reject(zip("missing.zip",payload(manifest(3,true),null,null)),null,"missing credential entry");
        reject(zip("missing-empty.zip",payload(manifest(0,true),null,null)),null,"missing empty manual list");
        reject(zip("included.zip",payload(manifest(0,false),EMPTY,null)),null,"included flag conflict");
        JsonObject encryptedFlag=JsonParser.parseString(manifest(0,true)).getAsJsonObject();
        encryptedFlag.addProperty("netDiskCredentialsEncrypted",true);
        reject(zip("flag.zip",payload(encryptedFlag.toString(),EMPTY,null)),null,"encrypted flag conflict");
        reject(zip("no-manifest.zip",payload(null,EMPTY,null)),null,"plain missing manifest");
        reject(zip("invalid-account.zip",payload(manifest(1,true),"{\"accounts\":[{}]}",null)),null,"damaged plaintext account");
        reject(zip("invalid-db.zip",replace(payload(manifest(0,true),EMPTY,null),"backup.json","{}")),null,"missing database config");
        for(String duplicate:new String[]{"duplicate-data.zip","duplicate-plain.zip","duplicate-manifest.zip","duplicate-normalized.zip"})
            reject(new File(work,duplicate),null,duplicate);
        // A throwing snapshot hook must abort before real staging and all downstream writes.
        seed();Map<String,String> before=tree(live());String prefs=App.snapshot();
        File valid=zip("hook-abort.zip",payload(manifest(0,true),EMPTY,null));boolean failed=false;
        try {AppBackup.restore(valid,null,null,()->{events.add("before");throw new IOException("fixture snapshot failed");});}
        catch(IOException expected){failed=true;}
        check(failed && events.equals(List.of("before")),"throwing hook failed to block writes");
        check(tree(live()).equals(before) && App.snapshot().equals(prefs),"throwing hook changed state");
        cases++;System.out.println("PASS throwing BeforeRestore aborts all live writes");
    }
    static Map<String,String> replace(Map<String,String> input,String k,String v) {input.put(k,v);return input;}
    static void archiveNames() throws Exception {
        for(String name:new String[]{"webhtv-webdav-restore-123.zip","webhtv-git-restore-456.zip","download-789.tmp"}) {
            File f=zip(name,Map.of("backup.json",DATA));
            check(!AppBackup.isBackup(f),"temporary name unexpectedly matched name filter");
            check(AppBackup.isBackupArchive(f),"cloud temporary archive not recognized: "+name);
        }
        check(!AppBackup.isBackupArchive(zip("not-backup.zip",Map.of("other.txt","x"))),"unrelated ZIP accepted");
        File text=new File(work,"text.tmp");Files.writeString(text.toPath(),"not a ZIP");
        check(!AppBackup.isBackupArchive(text) && !AppBackup.isBackupArchive(null),"non ZIP accepted");
        cases++;System.out.println("PASS cloud temporary archive names/content detection");
    }
    static void junit(String name) throws Exception {
        Class<?> c=Class.forName(name);int count=0;
        java.lang.reflect.Method[] methods=c.getDeclaredMethods();
        Arrays.sort(methods,Comparator.comparing(java.lang.reflect.Method::getName));
        for(var m:methods)if(m.isAnnotationPresent(org.junit.Test.class)) {
            try {m.invoke(c.getDeclaredConstructor().newInstance());}
            catch(java.lang.reflect.InvocationTargetException e){throw new AssertionError(name+"."+m.getName(),e.getCause());}
            count++;System.out.println("PASS JUnit: "+c.getSimpleName()+"."+m.getName());
        }
        check(count>0,"no tests discovered");
        System.out.println("PASS JUnit total: "+name+" = "+count);
    }
    public static void main(String[] args) throws Exception {
        work=new File(args[0]);Path.base=new File(work,"device");Path.base.mkdirs();
        check(java.security.Security.getProvider("AndroidKeyStore")==null,"requires unmodified desktop JCE providers");
        junit("com.fongmi.android.tv.netdisk.NetDiskBackupFormatTest");
        junit("com.fongmi.android.tv.utils.AppBackupTest");
        creationAndPlainRestore();oldEncryption();malformedArchives();archiveNames();
        System.out.println("PASS integration total: "+cases+" scenario groups, "+checks+" assertions");
    }
}
'''


def scaffold(source_dir: Path) -> list[Path]:
    """Generate only dependency stubs; compile production Java files in place, unmodified."""
    sources = dict(STUBS)
    for name in ("VodConfig", "LiveConfig", "WallConfig"):
        load_arg = "com.fongmi.android.tv.impl.Callback cb" if name == "VodConfig" else ""
        sources[f"{PACKAGE}/api/config/{name}.java"] = f"""
            package com.fongmi.android.tv.api.config;
            public class {name} {{
                public static {name} get() {{ return new {name}(); }}
                public {name} clear() {{ return this; }} public {name} init() {{ return this; }}
                public void load({load_arg}) {{}}
            }}
        """
    # Read the actual required secret-field name rather than transcribing a sensitive
    # identifier (the host may substitute token-like strings in file-tool arguments).
    format_source = (MAIN / f"{PACKAGE}/netdisk/NetDiskBackupFormat.java").read_text(encoding="utf-8")
    match = re.search(r'new String\[\]\s*\{\s*"id"\s*,\s*"type"\s*,\s*"host"\s*,\s*("[^"]+")\s*\}', format_source)
    if not match:
        raise RuntimeError("Required credential schema changed; review harness FIELD extraction")
    sources[f"{PACKAGE}/netdisk/BackupJvmHarness.java"] = HARNESS.replace("__SECRET_FIELD__", match.group(1))
    result = []
    for relative, content in sources.items():
        target = source_dir / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text("// JVM TEST STUB/SCAFFOLD ONLY; not production code.\n" + textwrap.dedent(content), encoding="utf-8")
        result.append(target)
    return result


def duplicate_fixtures(work: Path) -> None:
    """Python permits real duplicate ZIP names; Java ZipOutputStream forbids creation."""
    base = [("app-files/mpv/probe.conf", "incoming"), ("backup.json", '{"config":{"fixture":true}}')]
    manifest = '{"version":5,"netDiskAccounts":0,"netDiskCredentialsEncrypted":false,"netDiskCredentialsIncluded":true}'
    base += [("manifest.json", manifest), ("netdisk-accounts.json", '{"accounts":[]}'),
             ("shared-files.zip", "shared stub"), ("login-state.zip", "login stub")]
    for name, duplicate in (
        ("duplicate-data.zip", ("backup.json", base[1][1])),
        ("duplicate-plain.zip", ("netdisk-accounts.json", '{"accounts":[]}')),
        ("duplicate-manifest.zip", ("manifest.json", manifest)),
        ("duplicate-normalized.zip", ("/backup.json", base[1][1])),
    ):
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            with zipfile.ZipFile(work / name, "w", zipfile.ZIP_DEFLATED) as archive:
                for key, value in base + [duplicate]:
                    archive.writestr(key, value)


def run(command: list[str]) -> None:
    print("+", " ".join(command[:6]), "..." if len(command) > 6 else "", flush=True)
    subprocess.run(command, check=True, cwd=ROOT, timeout=180)


def main() -> int:
    for binary in ("javac", "java"):
        if not shutil.which(binary):
            raise SystemExit(f"Missing {binary}; install/use JDK 17+ (no automatic install)")
    cache = Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle")))
    jars = sorted(cache.glob("caches/modules-2/files-2.1/com.google.code.gson/gson/2.14.0/*/gson-2.14.0.jar"))
    if not jars:
        raise SystemExit("Gson 2.14.0 absent from Gradle cache; no network/download attempted")
    actual = [MAIN / p for p in REAL] + [TEST / p for p in TESTS]
    for path in actual:
        if not path.is_file():
            raise SystemExit(f"Required real source missing: {path}")
    hashes = {p: hashlib.sha256(p.read_bytes()).hexdigest() for p in actual}
    print("Gson:", jars[0], "sha256=" + hashlib.sha256(jars[0].read_bytes()).hexdigest(), flush=True)
    for p, digest in hashes.items():
        print("REAL", p.relative_to(ROOT), "sha256=" + digest, flush=True)
    with tempfile.TemporaryDirectory(prefix="webhtv-backup-jvm-") as temp:
        work = Path(temp)
        classes = work / "classes"
        classes.mkdir()
        generated = scaffold(work / "src")
        duplicate_fixtures(work)
        run(["javac", "-encoding", "UTF-8", "--release", "17", "-cp", str(jars[0]),
             "-d", str(classes), "-sourcepath", str(work / "src"),
             *map(str, generated + actual)])
        run(["java", "-ea", "-Djava.io.tmpdir=" + str(work), "-cp",
             str(classes) + os.pathsep + str(jars[0]), H, str(work)])
    for path, digest in hashes.items():
        if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
            raise RuntimeError(f"Source changed while test ran: {path}")
    print("PASS: real source hashes unchanged; all generated files cleaned up", flush=True)
    print("BOUNDARY: desktop local-key crypto only; database/shared/login/Android lifecycle are stubbed", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
