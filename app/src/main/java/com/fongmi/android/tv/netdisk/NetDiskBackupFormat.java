package com.fongmi.android.tv.netdisk;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;

/** 备份格式校验：无 Android 依赖、无应用状态读写。 */
public final class NetDiskBackupFormat {

    public static final int VERSION = 5;
    public static final String PLAIN_ENTRY = "netdisk-accounts.json";
    public static final String ENCRYPTED_ENTRY = "netdisk-accounts.enc";

    private NetDiskBackupFormat() {
    }

    public static void addManifestFields(JsonObject manifest, int accounts, boolean included) {
        manifest.addProperty("version", VERSION);
        manifest.addProperty("netDiskAccounts", accounts);
        manifest.addProperty("netDiskCredentialsEncrypted", false);
        // Distinguish an intentionally absent automatic snapshot from a lost empty manual list.
        manifest.addProperty("netDiskCredentialsIncluded", included);
    }

    /** 严格解析，避免宽松模型解析生成 ID、回退协议或吞掉损坏字段。 */
    public static JsonObject parseAccounts(String text) {
        JsonObject root = parseObject(text);
        JsonElement list = root.get("accounts");
        if (list == null || !list.isJsonArray()) throw new IllegalArgumentException("网盘备份缺少账号数组");
        Set<String> ids = new HashSet<>();
        for (JsonElement element : list.getAsJsonArray()) {
            if (!element.isJsonObject()) throw new IllegalArgumentException("网盘备份账号格式无效");
            JsonObject object = element.getAsJsonObject();
            for (String key : new String[]{"id", "type", "host", "password"}) requireString(object, key, true);
            for (String key : new String[]{"name", "share", "root", "username", "domain"}) requireString(object, key, false);
            String id = object.get("id").getAsString();
            if (id.trim().isEmpty() || !ids.add(id)) throw new IllegalArgumentException("网盘备份账号 ID 无效或重复");
            if (NetDiskType.of(object.get("type").getAsString()) == null) throw new IllegalArgumentException("网盘备份协议无效");
            if (object.get("host").getAsString().trim().isEmpty()) throw new IllegalArgumentException("网盘备份主机为空");
            if (object.has("port")) integer(object, "port", 0, 65535);
            if (object.has("secure")) bool(object, "secure");
            NetDiskAccount account = NetDiskAccount.fromJson(object);
            if (!account.isUsable() || (account.getType() == NetDiskType.SMB && account.getShare().trim().isEmpty())) {
                throw new IllegalArgumentException("网盘备份账号不可用");
            }
        }
        return root;
    }

    /** 旧清单继续允许缺席/损坏警告；新明文格式必须有一致的 v5 清单。 */
    public static void validateEntries(String text, boolean hasPlain, boolean hasEncrypted) {
        if (hasPlain && hasEncrypted) throw new IllegalArgumentException("备份同时包含新旧网盘账号条目");
        JsonObject manifest;
        try {
            manifest = parseObject(text);
        } catch (IllegalArgumentException error) {
            if (hasPlain) throw error;
            return;
        }
        int version;
        try {
            version = integer(manifest, "version", 0, Integer.MAX_VALUE);
        } catch (IllegalArgumentException error) {
            if (hasPlain) throw error;
            return;
        }
        if (!hasPlain && version < VERSION) return;
        if (version != VERSION || hasEncrypted || bool(manifest, "netDiskCredentialsEncrypted")) {
            throw new IllegalArgumentException("网盘备份版本或加密标记无效");
        }
        int count = integer(manifest, "netDiskAccounts", 0, Integer.MAX_VALUE);
        if (!hasPlain && count > 0) throw new IllegalArgumentException("网盘账号条目缺失");
        if (manifest.has("netDiskCredentialsIncluded") && bool(manifest, "netDiskCredentialsIncluded") != hasPlain) {
            throw new IllegalArgumentException("网盘账号条目与清单不一致");
        }
    }

    public static void validateAccountCount(String manifest, String accounts) {
        int expected = integer(parseObject(manifest), "netDiskAccounts", 0, Integer.MAX_VALUE);
        if (expected != parseAccounts(accounts).getAsJsonArray("accounts").size()) {
            throw new IllegalArgumentException("网盘账号数量与清单不一致");
        }
    }

    private static void requireString(JsonObject object, String key, boolean required) {
        if (!required && !object.has(key)) return;
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("网盘备份字段必须是字符串: " + key);
        }
    }

    private static int integer(JsonObject object, String key, int min, int max) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("备份字段必须是整数: " + key);
        }
        try {
            int number = value.getAsBigDecimal().intValueExact();
            if (number < min || number > max) throw new IllegalArgumentException("备份字段超出范围: " + key);
            return number;
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException("备份字段不是有效整数: " + key, error);
        }
    }

    private static boolean bool(JsonObject object, String key) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("备份字段必须是布尔值: " + key);
        }
        return value.getAsBoolean();
    }

    private static JsonObject parseObject(String text) {
        try (JsonReader reader = new JsonReader(new StringReader(text == null ? "" : text))) {
            reader.setStrictness(Strictness.STRICT);
            JsonElement value = readValue(reader);
            if (!value.isJsonObject() || reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException("备份必须是单个 JSON 对象");
            return value.getAsJsonObject();
        } catch (IOException | IllegalStateException error) {
            throw new IllegalArgumentException("备份 JSON 损坏", error);
        }
    }

    // Gson's tree parser replaces duplicate keys; explicitly reject them instead.
    private static JsonElement readValue(JsonReader reader) throws IOException {
        switch (reader.peek()) {
            case BEGIN_OBJECT:
                JsonObject object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (object.has(key)) throw new IllegalArgumentException("备份 JSON 字段重复: " + key);
                    object.add(key, readValue(reader));
                }
                reader.endObject();
                return object;
            case BEGIN_ARRAY:
                JsonArray array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) array.add(readValue(reader));
                reader.endArray();
                return array;
            case STRING:
                return new JsonPrimitive(reader.nextString());
            case NUMBER:
                return new JsonPrimitive(new BigDecimal(reader.nextString()));
            case BOOLEAN:
                return new JsonPrimitive(reader.nextBoolean());
            case NULL:
                reader.nextNull();
                return JsonNull.INSTANCE;
            default:
                throw new IllegalArgumentException("备份 JSON 值无效");
        }
    }
}
