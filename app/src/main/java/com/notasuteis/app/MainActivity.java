package com.notasuteis.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public class MainActivity extends FragmentActivity {
    private static final int REQUEST_EXPORT = 41;
    private static final int REQUEST_IMPORT = 42;
    private static final int PIN_ITERATIONS = 180_000;
    private static final int BACKUP_ITERATIONS = 250_000;
    private static final int MAX_BACKUP_BYTES = 10 * 1024 * 1024;
    private static final int MAX_DATA_BYTES = 7 * 1024 * 1024;
    private static final String KEY_ALIAS = "notas_uteis_vault_v1";
    private static final String PREFS = "vault";

    private WebView web;
    private boolean filePickerPending;
    private boolean biometricPromptActive;
    private boolean autoBiometricWhenResumed;
    private String pendingBackupText;
    private String pendingBackupPassword;
    private final ExecutorService fileExecutor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF0B0820);
        getWindow().setNavigationBarColor(0xFF120D30);

        web = new WebView(this);
        web.setBackgroundColor(0xFF0B0820);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !"file".equals(request.getUrl().getScheme());
            }
        });
        web.addJavascriptInterface(new VaultBridge(), "Vault");
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
    }

    @Override
    protected void onStop() {
        if (!filePickerPending && !biometricPromptActive && web != null) {
            autoBiometricWhenResumed = true;
            web.evaluateJavascript("window.lockApp&&lockApp(false)", null);
        }
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (autoBiometricWhenResumed && web != null) {
            autoBiometricWhenResumed = false;
            web.postDelayed(() -> web.evaluateJavascript("window.resumeBiometric&&resumeBiometric()", null), 250);
        }
    }

    @Override
    public void onBackPressed() {
        if (web == null) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript("window.handleBack&&handleBack()", result -> {
            if ("false".equals(result) || "null".equals(result)) super.onBackPressed();
        });
    }

    @Override
    protected void onDestroy() {
        fileExecutor.shutdown();
        super.onDestroy();
    }

    private android.content.SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private SecretKey getVaultKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) store.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new android.security.keystore.KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT
                        | android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private String encryptLocal(String plain) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getVaultKey());
        byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(encrypted, Base64.NO_WRAP);
    }

    private String decryptLocal(String encoded) throws Exception {
        String[] parts = encoded.split(":", 2);
        if (parts.length != 2) throw new IllegalStateException("Formato do cofre inválido.");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, getVaultKey(),
                new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    private String currentKdf() {
        return Build.VERSION.SDK_INT >= 26 ? "pbkdf2-sha256" : "pbkdf2-sha1";
    }

    private byte[] deriveKey(String password, byte[] salt, int iterations, String kdf) throws Exception {
        String algorithm;
        if ("pbkdf2-sha256".equals(kdf)) algorithm = "PBKDF2WithHmacSHA256";
        else if ("pbkdf2-sha1".equals(kdf)) algorithm = "PBKDF2WithHmacSHA1";
        else throw new IllegalArgumentException("Algoritmo de derivação não aceito.");
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance(algorithm).generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    private String backupEnvelope(String json, String password) throws Exception {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        String kdf = currentKdf();
        byte[] key = deriveKey(password, salt, BACKUP_ITERATIONS, kdf);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
            byte[] ciphertext = cipher.doFinal(json.getBytes(StandardCharsets.UTF_8));
            JSONObject envelope = new JSONObject();
            envelope.put("app", "notas-uteis");
            envelope.put("version", 1);
            envelope.put("iterations", BACKUP_ITERATIONS);
            envelope.put("kdf", kdf);
            envelope.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP));
            envelope.put("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
            envelope.put("data", Base64.encodeToString(ciphertext, Base64.NO_WRAP));
            return envelope.toString();
        } finally {
            java.util.Arrays.fill(key, (byte) 0);
        }
    }

    private String openBackup(String envelopeText, String password) throws Exception {
        JSONObject envelope = new JSONObject(envelopeText);
        if (!"notas-uteis".equals(envelope.optString("app"))
                || envelope.optInt("version") != 1
                || envelope.optInt("iterations") != BACKUP_ITERATIONS) {
            throw new IllegalArgumentException("Este arquivo não é um backup compatível do Notas Úteis.");
        }
        byte[] salt = Base64.decode(envelope.getString("salt"), Base64.NO_WRAP);
        byte[] iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP);
        byte[] data = Base64.decode(envelope.getString("data"), Base64.NO_WRAP);
        if (salt.length != 16 || iv.length != 12 || data.length > MAX_BACKUP_BYTES) {
            throw new IllegalArgumentException("O arquivo de backup é inválido ou grande demais.");
        }
        byte[] key = deriveKey(password, salt, BACKUP_ITERATIONS, envelope.getString("kdf"));
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(data), StandardCharsets.UTF_8);
        } finally {
            java.util.Arrays.fill(key, (byte) 0);
        }
    }

    private String readLimited(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0, count;
        while ((count = in.read(buffer)) != -1) {
            total += count;
            if (total > MAX_BACKUP_BYTES) throw new IllegalArgumentException("O arquivo ultrapassa 10 MB.");
            out.write(buffer, 0, count);
        }
        return out.toString("UTF-8");
    }

    private void runBiometric() {
        BiometricManager manager = BiometricManager.from(this);
        if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                != BiometricManager.BIOMETRIC_SUCCESS) {
            js("window.onBiometricError&&onBiometricError('Biometria indisponível neste aparelho.')");
            return;
        }
        Executor executor = ContextCompat.getMainExecutor(this);
        BiometricPrompt prompt = new BiometricPrompt(this, executor,
                new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                        biometricPromptActive = false;
                        try {
                            resetPinFailuresInternal();
                        } catch (IllegalStateException e) {
                            js("window.onBiometricError&&onBiometricError('Não foi possível atualizar o bloqueio de tentativas.')");
                            return;
                        }
                        js("window.onBiometric&&onBiometric(true)");
                    }

                    @Override
                    public void onAuthenticationError(int code, CharSequence message) {
                        biometricPromptActive = false;
                        if (code != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                                && code != BiometricPrompt.ERROR_USER_CANCELED
                                && code != BiometricPrompt.ERROR_CANCELED) {
                            js("window.onBiometricError&&onBiometricError("
                                    + JSONObject.quote(message.toString()) + ")");
                        }
                    }
                });
        try {
            biometricPromptActive = true;
            prompt.authenticate(new BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Notas Úteis")
                    .setSubtitle("Confirme sua identidade para desbloquear")
                    .setNegativeButtonText("Usar senha")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                    .build());
        } catch (RuntimeException e) {
            biometricPromptActive = false;
            js("window.onBiometricError&&onBiometricError('Não foi possível iniciar a biometria. Use sua senha.')");
        }
    }

    private void js(String script) {
        if (web != null) web.post(() -> web.evaluateJavascript(script, null));
    }

    private void toast(String message) {
        runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
    }

    private void resetPinFailuresInternal() {
        if (!prefs().edit().putInt("failures", 0).putLong("blocked_until", 0).commit()) {
            throw new IllegalStateException("Não foi possível salvar o estado de tentativas.");
        }
    }

    private final class VaultBridge {
        @JavascriptInterface
        public boolean hasPin() {
            return prefs().contains("pin");
        }

        @JavascriptInterface
        public void setPin(String pin) {
            if (pin == null || !pin.matches("\\d{4}")) {
                throw new IllegalArgumentException("A senha deve ter exatamente 4 dígitos.");
            }
            byte[] hash = null;
            try {
                byte[] salt = new byte[16];
                new SecureRandom().nextBytes(salt);
                String kdf = currentKdf();
                hash = deriveKey(pin, salt, PIN_ITERATIONS, kdf);
                String secret = kdf + ":" + Base64.encodeToString(salt, Base64.NO_WRAP) + ":"
                        + Base64.encodeToString(hash, Base64.NO_WRAP);
                if (!prefs().edit().putString("pin", encryptLocal(secret)).putInt("failures", 0)
                        .putLong("blocked_until", 0).commit()) {
                    throw new IllegalStateException("Não foi possível salvar o PIN.");
                }
            } catch (Exception e) {
                throw new IllegalStateException("Não foi possível configurar o PIN.", e);
            } finally {
                if (hash != null) java.util.Arrays.fill(hash, (byte) 0);
            }
        }

        @JavascriptInterface
        public String verifyPin(String pin) {
            long now = System.currentTimeMillis();
            long blockedUntil = prefs().getLong("blocked_until", 0);
            if (now < blockedUntil) return "locked:" + ((blockedUntil - now + 999) / 1000);
            try {
                String[] saved = decryptLocal(prefs().getString("pin", "")).split(":", 3);
                if (saved.length != 3) throw new IllegalStateException("Formato de PIN inválido.");
                byte[] salt = Base64.decode(saved[1], Base64.NO_WRAP);
                byte[] expected = Base64.decode(saved[2], Base64.NO_WRAP);
                byte[] actual = deriveKey(pin == null ? "" : pin, salt, PIN_ITERATIONS, saved[0]);
                boolean valid;
                try {
                    valid = MessageDigest.isEqual(expected, actual);
                } finally {
                    java.util.Arrays.fill(expected, (byte) 0);
                    java.util.Arrays.fill(actual, (byte) 0);
                }
                if (valid) {
                    resetPinFailuresInternal();
                    return "ok";
                }
                int failures = prefs().getInt("failures", 0) + 1;
                boolean locked = failures >= 5;
                long newBlockedUntil = locked ? now + 30_000 : 0;
                int storedFailures = locked ? 0 : failures;
                if (!prefs().edit().putInt("failures", storedFailures)
                        .putLong("blocked_until", newBlockedUntil).commit()) {
                    throw new IllegalStateException("Não foi possível atualizar o bloqueio de tentativas.");
                }
                return locked ? "locked:30" : "invalid";
            } catch (Exception e) {
                throw new IllegalStateException("Não foi possível verificar o PIN.", e);
            }
        }

        @JavascriptInterface
        public String loadData() {
            String saved = prefs().getString("data", null);
            if (saved == null) return "{\"notes\":[],\"categories\":[]}";
            try {
                return decryptLocal(saved);
            } catch (Exception e) {
                throw new IllegalStateException("Não foi possível abrir o cofre local.", e);
            }
        }

        @JavascriptInterface
        public void saveData(String json) {
            try {
                JSONObject data = new JSONObject(json);
                if (!data.has("notes") || !data.has("categories")) {
                    throw new IllegalArgumentException("Dados de notas incompletos.");
                }
                if (json.getBytes(StandardCharsets.UTF_8).length > MAX_DATA_BYTES) {
                    throw new IllegalArgumentException("O cofre local chegou ao limite de 7 MB.");
                }
                String encrypted = encryptLocal(data.toString());
                if (!prefs().edit().putString("data", encrypted).commit()) {
                    throw new IllegalStateException("Não foi possível salvar as notas.");
                }
            } catch (Exception e) {
                throw new IllegalStateException("Falha ao salvar as notas.", e);
            }
        }

        @JavascriptInterface
        public boolean biometricAvailable() {
            return BiometricManager.from(MainActivity.this)
                    .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                    == BiometricManager.BIOMETRIC_SUCCESS;
        }

        @JavascriptInterface
        public boolean biometricEnabled() {
            return prefs().getBoolean("biometric", false);
        }

        @JavascriptInterface
        public void setBiometricEnabled(boolean enabled) {
            if (enabled && !biometricAvailable()) {
                throw new IllegalStateException("Configure uma biometria no aparelho antes de ativar.");
            }
            if (!prefs().edit().putBoolean("biometric", enabled).commit()) {
                throw new IllegalStateException("Não foi possível salvar esta configuração.");
            }
        }

        @JavascriptInterface
        public String getCloudConfig() {
            String saved = prefs().getString("cloud_config", null);
            if (saved == null) return "{}";
            try {
                return decryptLocal(saved);
            } catch (Exception e) {
                throw new IllegalStateException("Não foi possível abrir as configurações de nuvem.", e);
            }
        }

        @JavascriptInterface
        public void saveCloudConfig(String json) {
            try {
                JSONObject config = new JSONObject(json);
                String token = config.optString("token", "");
                String password = config.optString("password", "");
                String gist = config.optString("gist", "");
                if (token.length() > 500 || gist.length() > 100
                        || (!token.isEmpty() && password.length() < 10)) {
                    throw new IllegalArgumentException("Configuração de nuvem inválida.");
                }
                String encrypted = encryptLocal(config.toString());
                if (!prefs().edit().putString("cloud_config", encrypted).commit()) {
                    throw new IllegalStateException("Não foi possível salvar as configurações de nuvem.");
                }
            } catch (Exception e) {
                throw new IllegalStateException("Não foi possível salvar as configurações de nuvem.", e);
            }
        }

        @JavascriptInterface
        public String encryptCloud(String json, String password) {
            if (password == null || password.length() < 10 || json == null
                    || json.getBytes(StandardCharsets.UTF_8).length > MAX_DATA_BYTES) {
                throw new IllegalArgumentException("Dados ou senha de sincronização inválidos.");
            }
            try {
                return backupEnvelope(json, password);
            } catch (Exception e) {
                throw new IllegalStateException("Não foi possível criptografar os dados para a nuvem.", e);
            }
        }

        @JavascriptInterface
        public String decryptCloud(String envelope, String password) {
            if (password == null || password.length() < 10 || envelope == null
                    || envelope.getBytes(StandardCharsets.UTF_8).length > MAX_BACKUP_BYTES) {
                throw new IllegalArgumentException("Arquivo ou senha de sincronização inválidos.");
            }
            try {
                return openBackup(envelope, password);
            } catch (Exception e) {
                throw new IllegalStateException("Não foi possível desbloquear os dados da nuvem. Confira a senha.", e);
            }
        }

        @JavascriptInterface
        public void biometric() {
            runOnUiThread(MainActivity.this::runBiometric);
        }

        @JavascriptInterface
        public void openTokenPage() {
            runOnUiThread(() -> {
                Intent intent = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/settings/tokens/new?scopes=gist&description=Notas%20Uteis"));
                try {
                    startActivity(intent);
                } catch (android.content.ActivityNotFoundException e) {
                    toast("Não foi possível abrir o GitHub neste aparelho.");
                }
            });
        }

        @JavascriptInterface
        public void exportBackup(String json, String password) {
            if (password == null || password.length() < 10) {
                js("window.onBackupError&&onBackupError('Use uma senha de backup com pelo menos 10 caracteres.')");
                return;
            }
            if (json == null || json.getBytes(StandardCharsets.UTF_8).length > MAX_DATA_BYTES) {
                js("window.onBackupError&&onBackupError('O cofre ultrapassa o limite de 7 MB para criar o backup.')");
                return;
            }
            try {
                pendingBackupText = backupEnvelope(json, password);
                pendingBackupPassword = null;
                runOnUiThread(() -> {
                    filePickerPending = true;
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("application/json");
                    intent.putExtra(Intent.EXTRA_TITLE, "notas-uteis-backup.json");
                    try {
                        startActivityForResult(intent, REQUEST_EXPORT);
                    } catch (Exception e) {
                        filePickerPending = false;
                        pendingBackupText = null;
                        js("window.onBackupError&&onBackupError('Não foi possível abrir o seletor de arquivos.')");
                    }
                });
            } catch (Exception e) {
                js("window.onBackupError&&onBackupError('Não foi possível preparar o backup.')");
            }
        }

        @JavascriptInterface
        public void importBackup(String password) {
            if (password == null || password.length() < 10) {
                js("window.onBackupError&&onBackupError('A senha do backup precisa ter pelo menos 10 caracteres.')");
                return;
            }
            pendingBackupPassword = password;
            runOnUiThread(() -> {
                filePickerPending = true;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/json");
                try {
                    startActivityForResult(intent, REQUEST_IMPORT);
                } catch (Exception e) {
                    pendingBackupPassword = null;
                    filePickerPending = false;
                    js("window.onBackupError&&onBackupError('Não foi possível abrir o seletor de arquivos.')");
                }
            });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_EXPORT && requestCode != REQUEST_IMPORT) return;
        filePickerPending = false;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            pendingBackupText = null;
            pendingBackupPassword = null;
            return;
        }
        Uri uri = data.getData();
        String backupText = pendingBackupText;
        String backupPassword = pendingBackupPassword;
        pendingBackupText = null;
        pendingBackupPassword = null;
        fileExecutor.execute(() -> {
            try {
                if (requestCode == REQUEST_EXPORT) {
                    if (backupText == null) throw new IllegalStateException("Backup não preparado.");
                    try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                        if (out == null) throw new IllegalStateException("Não foi possível gravar o arquivo.");
                        out.write(backupText.getBytes(StandardCharsets.UTF_8));
                    }
                    js("window.onBackupSaved&&onBackupSaved()");
                } else {
                    if (backupPassword == null) throw new IllegalStateException("Senha do backup indisponível.");
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new IllegalStateException("Não foi possível ler o arquivo.");
                        String plain = openBackup(readLimited(in), backupPassword);
                        js("window.onBackupLoaded&&onBackupLoaded(" + JSONObject.quote(plain) + ")");
                    }
                }
            } catch (Exception e) {
                String message = requestCode == REQUEST_IMPORT
                        ? "Não foi possível abrir o backup. Confira a senha e o arquivo."
                        : "Não foi possível salvar o arquivo de backup.";
                js("window.onBackupError&&onBackupError(" + JSONObject.quote(message) + ")");
            }
        });
    }
}
