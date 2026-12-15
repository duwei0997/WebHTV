package com.fongmi.android.tv.netdisk;

import com.google.gson.JsonObject;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
public class NetDiskBackupCryptoTest {

    @Test
    public void encryptsAndDecryptsAcrossDevicesWithBackupPassword() throws Exception {
        String source = "{\"accounts\":[{\"host\":\"nas.example\",\"password\":\"secret-value\"}]}";
        JsonObject encrypted = NetDiskBackupCrypto.encrypt(source, "portable-passphrase".toCharArray());
        assertEquals(source, NetDiskBackupCrypto.decrypt(encrypted, "portable-passphrase".toCharArray()));
        try {
            NetDiskBackupCrypto.decrypt(encrypted, "wrong-passphrase".toCharArray());
            fail("wrong password must fail authenticated decryption");
        } catch (javax.crypto.AEADBadTagException expected) {
            // Expected: GCM authentication rejects a password mismatch.
        }
    }

    @Test
    public void rejectsTamperedCiphertext() throws Exception {
        JsonObject encrypted = NetDiskBackupCrypto.encrypt("{}", "portable-passphrase".toCharArray());
        String data = encrypted.get("data").getAsString();
        encrypted.addProperty("data", data.substring(0, 4) + (data.charAt(4) == 'A' ? 'B' : 'A') + data.substring(5));
        try {
            NetDiskBackupCrypto.decrypt(encrypted, "portable-passphrase".toCharArray());
            fail("tampered ciphertext must fail authenticated decryption");
        } catch (javax.crypto.AEADBadTagException expected) {
            // GCM authentication protects the complete encrypted credential payload.
        }
    }

    @Test
    public void hmacSha256FallbackMatchesJdkPbkdf2ForUtf8PasswordsAndParameters() throws Exception {
        String[] phrases = {"portable-passphrase", "中文备份口令-雪", "中文🔐portable-passphrase-中文🔐portable-passphrase-中文🔐portable-passphrase", ""};
        byte[][] salts = {new byte[]{0}, new byte[16], new byte[]{0, -1, 2, -128, 4, 5, 6, 7, 8}};
        for (String phrase : phrases) {
            for (byte[] salt : salts) {
                for (int iterations : new int[]{1, 2, 4096, 210_000}) {
                    assertFallbackMatchesJdk(phrase.toCharArray(), salt, iterations);
                }
            }
        }
    }

    private static void assertFallbackMatchesJdk(char[] password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        byte[] expected;
        try {
            expected = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
        assertArrayEquals(expected, NetDiskBackupCrypto.deriveWithHmacSha256(password, salt, iterations));
        Arrays.fill(expected, (byte) 0);
    }

    @Test
    public void rejectsShortPasswords() throws Exception {
        try {
            NetDiskBackupCrypto.encrypt("{}", "short".toCharArray());
            fail("short password must be rejected");
        } catch (IllegalArgumentException expected) {
            assertEquals("备份密码至少需要 8 个字符", expected.getMessage());
        }
    }
}
