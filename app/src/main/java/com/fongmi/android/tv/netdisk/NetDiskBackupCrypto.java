package com.fongmi.android.tv.netdisk;

import android.util.Base64;

import com.google.gson.JsonObject;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Portable encryption for credentials included in a user-created app backup. */
public final class NetDiskBackupCrypto {

    private static final int VERSION = 1;
    private static final int ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BITS = 256;

    private NetDiskBackupCrypto() { }

    public static JsonObject encrypt(String plainText, char[] password) throws Exception {
        requirePassword(password);
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        SecureRandom random = new SecureRandom();
        random.nextBytes(salt);
        random.nextBytes(iv);
        byte[] key = derive(password, salt);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal((plainText == null ? "" : plainText).getBytes(StandardCharsets.UTF_8));
            JsonObject result = new JsonObject();
            result.addProperty("version", VERSION);
            result.addProperty("iterations", ITERATIONS);
            result.addProperty("salt", Base64.encodeToString(salt, Base64.NO_WRAP));
            result.addProperty("iv", Base64.encodeToString(iv, Base64.NO_WRAP));
            result.addProperty("data", Base64.encodeToString(encrypted, Base64.NO_WRAP));
            return result;
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public static String decrypt(JsonObject encrypted, char[] password) throws Exception {
        requirePassword(password);
        if (encrypted == null || integer(encrypted, "version") != VERSION) throw new IllegalArgumentException("不支持的网盘备份加密格式");
        int iterations = integer(encrypted, "iterations");
        if (iterations < 100_000 || iterations > 1_000_000) throw new IllegalArgumentException("网盘备份加密参数无效");
        byte[] salt = decode(encrypted, "salt");
        byte[] iv = decode(encrypted, "iv");
        byte[] data = decode(encrypted, "data");
        if (salt.length != SALT_BYTES || iv.length != IV_BYTES || data.length < 16) throw new IllegalArgumentException("网盘备份加密内容损坏");
        byte[] key = derive(password, salt, iterations);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(data), StandardCharsets.UTF_8);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private static byte[] derive(char[] password, byte[] salt) throws Exception {
        return derive(password, salt, ITERATIONS);
    }

    private static byte[] derive(char[] password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, KEY_BITS);
        try {
            SecretKeyFactory factory;
            try {
                factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            } catch (NoSuchAlgorithmException e) {
                // Android API 24/25 providers may lack this factory, but support HmacSHA256.
                return deriveWithHmacSha256(password, salt, iterations);
            }
            return factory.generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    /** Standard PBKDF2-HMAC-SHA256; a 256-bit key needs exactly one SHA-256 block. */
    static byte[] deriveWithHmacSha256(char[] password, byte[] salt, int iterations) throws Exception {
        if (iterations <= 0 || salt == null || salt.length == 0) throw new IllegalArgumentException("Invalid PBKDF2 parameters");
        ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
        // An all-zero HMAC key also represents the empty password after HMAC padding.
        byte[] passwordBytes = new byte[Math.max(1, encoded.remaining())];
        encoded.get(passwordBytes, 0, encoded.remaining());
        byte[] block = Arrays.copyOf(salt, salt.length + 4);
        block[block.length - 1] = 1; // salt || INT_32_BE(1)
        byte[] u = new byte[KEY_BITS / 8];
        byte[] key = new byte[KEY_BITS / 8];
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(passwordBytes, "HmacSHA256"));
            mac.update(block);
            mac.doFinal(u, 0);
            System.arraycopy(u, 0, key, 0, key.length);
            for (int round = 1; round < iterations; round++) {
                mac.update(u);
                mac.doFinal(u, 0);
                for (int i = 0; i < key.length; i++) key[i] ^= u[i];
            }
            return key;
        } catch (Exception e) {
            Arrays.fill(key, (byte) 0);
            throw e;
        } finally {
            Arrays.fill(passwordBytes, (byte) 0);
            if (encoded.hasArray()) Arrays.fill(encoded.array(), (byte) 0);
            Arrays.fill(block, (byte) 0);
            Arrays.fill(u, (byte) 0);
        }
    }

    private static void requirePassword(char[] password) {
        if (password == null || password.length < 8) throw new IllegalArgumentException("备份密码至少需要 8 个字符");
    }

    private static byte[] decode(JsonObject object, String key) {
        if (!object.has(key) || !object.get(key).isJsonPrimitive()) throw new IllegalArgumentException("网盘备份加密内容缺少字段: " + key);
        return Base64.decode(object.get(key).getAsString(), Base64.DEFAULT);
    }

    private static int integer(JsonObject object, String key) {
        try {
            return object.has(key) ? object.get(key).getAsInt() : 0;
        } catch (Exception e) {
            return 0;
        }
    }
}
