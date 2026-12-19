package com.agy.apiserver;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import com.agy.util.AtomicFileWriter;
import com.agy.util.IoUtil;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypted credential vault backed by AndroidKeyStore AES-256-GCM.
 *
 * Security invariants:
 * - Stored under Context#getNoBackupFilesDir() so keys are excluded from Android Backup,
 *   BackupManager exports, and AgyDocumentsProvider.
 * - Raw secrets are never logged, never included in error messages, and never exposed to JS.
 * - Deleting a server removes its encrypted entry immediately.
 */
public final class CredentialVault {

    private static final String TAG = "CredentialVault";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEY_ALIAS = "com.agy.apiserver.vault.aes256gcm.v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_IV_BYTES = 12;
    private static final String VAULT_FILE = "apiserver_vault.json";

    private final File vaultFile;
    private final SecretKey fallbackTestKey;
    private final Object lock = new Object();
    private final Map<String, String> cache = new HashMap<>();
    private boolean loaded = false;

    public CredentialVault(Context context) {
        this(resolveVaultFile(context), null);
    }

    /** Package-private constructor for deterministic JVM unit tests without AndroidKeyStore. */
    CredentialVault(File vaultFile, byte[] testAesKeyBytes) {
        this.vaultFile = vaultFile;
        this.fallbackTestKey = testAesKeyBytes != null
                ? new SecretKeySpec(testAesKeyBytes, "AES")
                : null;
    }

    private static File resolveVaultFile(Context context) {
        File dir = context.getNoBackupFilesDir();
        if (dir == null) {
            dir = context.getFilesDir();
        }
        File sub = new File(dir, ".agy_apiserver_vault");
        return new File(sub, VAULT_FILE);
    }

    public void putKey(String serverId, String apiKey) throws IOException {
        if (serverId == null || serverId.trim().isEmpty()) {
            throw new IllegalArgumentException("serverId required");
        }
        synchronized (lock) {
            ensureLoadedLocked();
            if (apiKey == null || apiKey.trim().isEmpty()) {
                cache.remove(serverId);
            } else {
                cache.put(serverId, apiKey.trim());
            }
            persistLocked();
        }
    }

    public String getKey(String serverId) {
        if (serverId == null || serverId.isEmpty()) return "";
        synchronized (lock) {
            ensureLoadedLocked();
            String val = cache.get(serverId);
            return val != null ? val : "";
        }
    }

    public boolean hasKey(String serverId) {
        return !getKey(serverId).isEmpty();
    }

    public String getMaskedKey(String serverId) {
        return maskSecret(getKey(serverId));
    }

    public void removeKey(String serverId) {
        if (serverId == null || serverId.isEmpty()) return;
        synchronized (lock) {
            ensureLoadedLocked();
            if (cache.remove(serverId) != null) {
                try {
                    persistLocked();
                } catch (IOException e) {
                    Log.w(TAG, "failed to persist vault removal");
                }
            }
        }
    }

    /** Scrubs all known API keys and bearer tokens from any error or log text. */
    public String redactSecrets(String text) {
        if (text == null || text.isEmpty()) return "";
        String out = text;
        synchronized (lock) {
            ensureLoadedLocked();
            Collection<String> secrets = cache.values();
            for (String secret : secrets) {
                if (secret != null && secret.length() >= 6) {
                    out = out.replace(secret, "[REDACTED]");
                }
            }
        }
        out = out.replaceAll("(?i)(Bearer\\s+)[A-Za-z0-9._\\-]{8,}", "$1[REDACTED]");
        out = out.replaceAll("(?i)([?&](?:key|api_key|apikey|token)=)[^&\\s]+", "$1[REDACTED]");
        return out;
    }

    public static String maskSecret(String secret) {
        if (secret == null || secret.isEmpty()) return "";
        int len = secret.length();
        if (len <= 8) return "••••••••";
        String prefix = secret.substring(0, Math.min(4, len));
        String suffix = secret.substring(len - 4);
        return prefix + "••••" + suffix;
    }

    public Map<String, String> snapshotForTestingOnly() {
        synchronized (lock) {
            ensureLoadedLocked();
            return Collections.unmodifiableMap(new HashMap<>(cache));
        }
    }

    private void ensureLoadedLocked() {
        if (loaded) return;
        loaded = true;
        if (!vaultFile.isFile() || vaultFile.length() == 0) return;
        try (FileInputStream fis = new FileInputStream(vaultFile)) {
            String raw = IoUtil.readAll(fis, "UTF-8").trim();
            if (raw.isEmpty()) return;
            JSONObject root = new JSONObject(raw);
            JSONObject entries = root.optJSONObject("entries");
            if (entries == null) return;
            SecretKey key = getOrCreateKey();
            Iterator<String> it = entries.keys();
            while (it.hasNext()) {
                String serverId = it.next();
                JSONObject item = entries.optJSONObject(serverId);
                if (item == null) continue;
                String ivB64 = item.optString("iv", "");
                String ctB64 = item.optString("ct", "");
                if (!ivB64.isEmpty() && !ctB64.isEmpty()) {
                    String plain = decrypt(key, ivB64, ctB64);
                    if (plain != null && !plain.isEmpty()) {
                        cache.put(serverId, plain);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "unable to load credential vault: " + e.getClass().getSimpleName());
        }
    }

    private void persistLocked() throws IOException {
        try {
            File parent = vaultFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            SecretKey key = getOrCreateKey();
            JSONObject entries = new JSONObject();
            for (Map.Entry<String, String> e : cache.entrySet()) {
                EncryptedBlob blob = encrypt(key, e.getValue());
                JSONObject item = new JSONObject();
                item.put("iv", blob.ivB64);
                item.put("ct", blob.ctB64);
                entries.put(e.getKey(), item);
            }
            JSONObject root = new JSONObject();
            root.put("schema", 1);
            root.put("alg", TRANSFORMATION);
            root.put("entries", entries);
            AtomicFileWriter.writeText(vaultFile, root.toString(2) + "\n");
            try {
                android.system.Os.chmod(vaultFile.getAbsolutePath(), 0600);
            } catch (Throwable ignored) {
            }
        } catch (IOException ioe) {
            throw ioe;
        } catch (Exception e) {
            throw new IOException("failed to encrypt credential vault", e);
        }
    }

    private SecretKey getOrCreateKey() throws Exception {
        if (fallbackTestKey != null) {
            return fallbackTestKey;
        }
        KeyStore ks = KeyStore.getInstance(KEYSTORE_PROVIDER);
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    private static EncryptedBlob encrypt(SecretKey key, String plaintext) throws Exception {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        if (key instanceof SecretKeySpec) {
            byte[] iv = new byte[GCM_IV_BYTES];
            new SecureRandom().nextBytes(iv);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return new EncryptedBlob(encodeB64(iv), encodeB64(ct));
        }
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return new EncryptedBlob(encodeB64(iv), encodeB64(ct));
    }

    private static String decrypt(SecretKey key, String ivB64, String ctB64) throws Exception {
        byte[] iv = decodeB64(ivB64);
        byte[] ct = decodeB64(ctB64);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] plain = cipher.doFinal(ct);
        return new String(plain, StandardCharsets.UTF_8);
    }

    private static String encodeB64(byte[] data) {
        return Base64.encodeToString(data, Base64.NO_WRAP);
    }

    private static byte[] decodeB64(String b64) {
        return Base64.decode(b64, Base64.NO_WRAP);
    }

    private static final class EncryptedBlob {
        final String ivB64;
        final String ctB64;

        EncryptedBlob(String ivB64, String ctB64) {
            this.ivB64 = ivB64;
            this.ctB64 = ctB64;
        }
    }
}
