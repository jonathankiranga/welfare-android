package com.smarternow.bulkmessaging.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import java.util.HashSet;
import java.util.Set;

/**
 * Stores Africa's Talking gateway credentials and app preferences
 * in encrypted-friendly SharedPreferences.
 */
public class PrefsManager {

    private static final String PREFS_NAME = "smarternow_prefs";
    // Deliberately excluded from Android Auto Backup and device-to-device restore.
    private static final String BINDING_PREFS_NAME = "welfare_device_binding";

    private static final String KEY_API_KEY = "at_api_key";
    private static final String KEY_USERNAME = "at_username";
    private static final String KEY_SENDER_ID = "at_sender_id";
    private static final String KEY_IS_SETUP = "is_setup_done";
    private static final String KEY_BLOCKED_WORD_LIST = "blocked_words";
    private static final String KEY_AUTO_SEND_ON_START = "auto_send_on_start";
    private static final String KEY_USE_SANDBOX = "use_sandbox";
    private static final String KEY_CONNECTION_VALIDATED = "connection_validated";
    private static final String KEY_PWA_URL = "pwa_url";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_DEVICE_TOKEN = "device_token";
    private static final String KEY_LAST_PWA_SYNC = "last_pwa_sync";
    private static final String KEY_DEVICE_BOUND = "device_bound";
    private static final String KEY_TENANT_ID = "tenant_id";
    private static final String KEY_TENANT_NAME = "tenant_name";
    private static final String KEY_LEGACY_TENANT_BINDING = "legacy_tenant_binding";

    private final SharedPreferences prefs;
    private final SharedPreferences bindingPrefs;

    public PrefsManager(Context context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        bindingPrefs = context.getSharedPreferences(BINDING_PREFS_NAME, Context.MODE_PRIVATE);
        migrateDeviceBindingPreferences(context);
    }

    private void migrateDeviceBindingPreferences(Context context) {
        String oldDeviceId = prefs.getString(KEY_DEVICE_ID, "");
        if (oldDeviceId == null || oldDeviceId.isEmpty()) return;

        String androidId;
        try { androidId = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID); }
        catch (Exception e) { androidId = null; }

        // Keep the old values untouched unless the legacy device ID proves that
        // they belong to this physical installation.
        if (androidId == null || !oldDeviceId.endsWith("-" + androidId)) return;

        String currentDeviceId = bindingPrefs.getString(KEY_DEVICE_ID, "");
        // A different new ID may already have been generated. Do not overwrite
        // it or destroy the legacy values; retain both for safe recovery.
        if (currentDeviceId != null && !currentDeviceId.isEmpty()
                && !currentDeviceId.equals(oldDeviceId)) return;

        SharedPreferences.Editor editor = bindingPrefs.edit();
        editor.putString(KEY_DEVICE_ID, oldDeviceId);
        if (!bindingPrefs.contains(KEY_DEVICE_TOKEN) && prefs.contains(KEY_DEVICE_TOKEN))
            editor.putString(KEY_DEVICE_TOKEN, prefs.getString(KEY_DEVICE_TOKEN, ""));
        if (!bindingPrefs.contains(KEY_DEVICE_BOUND) && prefs.contains(KEY_DEVICE_BOUND))
            editor.putBoolean(KEY_DEVICE_BOUND, prefs.getBoolean(KEY_DEVICE_BOUND, false));
        if (!bindingPrefs.contains(KEY_TENANT_ID) && prefs.contains(KEY_TENANT_ID))
            editor.putString(KEY_TENANT_ID, prefs.getString(KEY_TENANT_ID, ""));
        if (!bindingPrefs.contains(KEY_TENANT_NAME) && prefs.contains(KEY_TENANT_NAME))
            editor.putString(KEY_TENANT_NAME, prefs.getString(KEY_TENANT_NAME, ""));
        if (!bindingPrefs.contains(KEY_LEGACY_TENANT_BINDING) && prefs.contains(KEY_LEGACY_TENANT_BINDING))
            editor.putBoolean(KEY_LEGACY_TENANT_BINDING, prefs.getBoolean(KEY_LEGACY_TENANT_BINDING, false));

        // Commit before removing the source. If persistence fails, legacy values
        // remain available for a later retry.
        if (editor.commit()) removeLegacyBindingKeys();
    }

    private void removeLegacyBindingKeys() {
        prefs.edit().remove(KEY_DEVICE_ID).remove(KEY_DEVICE_TOKEN).remove(KEY_DEVICE_BOUND)
                .remove(KEY_TENANT_ID).remove(KEY_TENANT_NAME).remove(KEY_LEGACY_TENANT_BINDING).apply();
    }

    public void saveApiKey(String key) {
        prefs.edit().putString(KEY_API_KEY, key.trim()).apply();
    }

    public String getApiKey() {
        return prefs.getString(KEY_API_KEY, "");
    }

    public void saveUsername(String username) {
        prefs.edit().putString(KEY_USERNAME, username.trim()).apply();
    }

    public String getUsername() {
        return prefs.getString(KEY_USERNAME, "sandbox");
    }

    public void saveSenderId(String senderId) {
        prefs.edit().putString(KEY_SENDER_ID, senderId.trim()).apply();
    }

    public String getSenderId() {
        return prefs.getString(KEY_SENDER_ID, "");
    }

    public void setSetupDone(boolean done) {
        prefs.edit().putBoolean(KEY_IS_SETUP, done).apply();
    }

    public boolean isSetupDone() {
        return prefs.getBoolean(KEY_IS_SETUP, false);
    }

    public void saveBlockedWords(Set<String> words) {
        prefs.edit().putStringSet(KEY_BLOCKED_WORD_LIST, words).apply();
    }

    public Set<String> getBlockedWords() {
        return prefs.getStringSet(KEY_BLOCKED_WORD_LIST, new HashSet<>());
    }

    public void setAutoSendOnStart(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_SEND_ON_START, enabled).apply();
    }

    public boolean isAutoSendOnStart() {
        return prefs.getBoolean(KEY_AUTO_SEND_ON_START, false);
    }

    public void setUseSandbox(boolean sandbox) {
        prefs.edit().putBoolean(KEY_USE_SANDBOX, sandbox).apply();
    }

    public boolean isUseSandbox() {
        return prefs.getBoolean(KEY_USE_SANDBOX, false);
    }

    public void setConnectionValidated(boolean validated) {
        prefs.edit().putBoolean(KEY_CONNECTION_VALIDATED, validated).apply();
    }

    public boolean isConnectionValidated() {
        return prefs.getBoolean(KEY_CONNECTION_VALIDATED, false);
    }

    public boolean isLocked() {
        return isSetupDone() && isConnectionValidated();
    }

    // PWA + Device binding (JWT only, no PWA_API_KEY)
    public void setPwaUrl(String url) { prefs.edit().putString(KEY_PWA_URL, url.trim()).apply(); }
    public String getPwaUrl() {
        String url = prefs.getString(KEY_PWA_URL, "https://welfare-pwa.smarternowhosting.co.ke/api");
        // Migrate only the former Render default. Preserve any custom organisation server address.
        if ("https://welfare-pwa.onrender.com/api".equalsIgnoreCase(url == null ? "" : url.trim())) {
            url = "https://welfare-pwa.smarternowhosting.co.ke/api";
            prefs.edit().putString(KEY_PWA_URL, url).apply();
        }
        return url;
    }

    public void setDeviceId(String id) { bindingPrefs.edit().putString(KEY_DEVICE_ID, id).apply(); }
    public String getDeviceId() { return bindingPrefs.getString(KEY_DEVICE_ID, ""); }

    public void setDeviceToken(String token) { bindingPrefs.edit().putString(KEY_DEVICE_TOKEN, token).apply(); }
    public String getDeviceToken() { return bindingPrefs.getString(KEY_DEVICE_TOKEN, ""); }

    public void setDeviceBound(boolean bound) { bindingPrefs.edit().putBoolean(KEY_DEVICE_BOUND, bound).apply(); }
    public boolean isDeviceBound() { return bindingPrefs.getBoolean(KEY_DEVICE_BOUND, false); }

    public void saveTenantIdentity(String tenantId, String tenantName) {
        bindingPrefs.edit().putString(KEY_TENANT_ID, tenantId).putString(KEY_TENANT_NAME, tenantName).apply();
    }
    public String getTenantId() { return bindingPrefs.getString(KEY_TENANT_ID, ""); }
    public String getTenantName() { return bindingPrefs.getString(KEY_TENANT_NAME, ""); }
    public boolean hasTenantBinding() { return !getTenantId().trim().isEmpty() && !getDeviceToken().trim().isEmpty(); }
    public void setLegacyTenantBinding(boolean legacy) { bindingPrefs.edit().putBoolean(KEY_LEGACY_TENANT_BINDING, legacy).apply(); }
    public boolean isLegacyTenantBinding() { return bindingPrefs.getBoolean(KEY_LEGACY_TENANT_BINDING, false); }

    public void setLastPwaSync(long ts) { prefs.edit().putLong(KEY_LAST_PWA_SYNC, ts).apply(); }
    public long getLastPwaSync() { return prefs.getLong(KEY_LAST_PWA_SYNC, 0); }
}