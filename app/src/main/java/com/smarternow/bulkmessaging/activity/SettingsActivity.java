package com.smarternow.bulkmessaging.activity;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Switch;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.smarternow.bulkmessaging.R;
import com.smarternow.bulkmessaging.service.AfricaTalkingService;
import com.smarternow.bulkmessaging.service.PwaSyncService;
import com.smarternow.bulkmessaging.util.DeviceBindingManager;
import com.smarternow.bulkmessaging.util.PrefsManager;

/**
 * Gateway + PWA + single-tenant device configuration.
 * The PWA owns shared contacts and groups; this installation is bound to one
 * organisation and validates that identity before synchronisation.
 */
public class SettingsActivity extends AppCompatActivity {

    private EditText etUsername, etApiKey, etSenderId;
    private EditText etPwaUrl, etOtp, etRegistrationCode;
    private Switch swSandbox, swAutoSend;
    private MaterialButton btnSave, btnTest, btnEdit;
    private MaterialButton btnSyncNow, btnPushToPwa;
    private MaterialButton btnDeviceRegister, btnDeviceRequestOtp, btnDeviceTransfer;
    private TextView tvLockStatus, tvLastSync, tvDeviceStatus, tvTenantStatus;

    private PrefsManager prefs;
    private DeviceBindingManager deviceBinding;
    private PwaSyncService pwaSync;
    private boolean isLocked;
    private boolean suppressWatcher;
    private boolean activityResumed;

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        super.onPause();
    }

    /**
     * Async network callbacks may arrive after this screen has been left or
     * destroyed. Never touch its views or show a dialog unless it is resumed.
     */
    private boolean canPresentUi() {
        return activityResumed && !isFinishing() && !isDestroyed()
                && getWindow() != null
                && getWindow().getDecorView().isAttachedToWindow();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        prefs = new PrefsManager(this);
        deviceBinding = new DeviceBindingManager(this);
        pwaSync = new PwaSyncService(this);

        etUsername = findViewById(R.id.etUsername);
        etApiKey = findViewById(R.id.etApiKey);
        etSenderId = findViewById(R.id.etSenderId);
        etPwaUrl = findViewById(R.id.etPwaUrl);
        etOtp = findViewById(R.id.etOtp);
        etRegistrationCode = findViewById(R.id.etRegistrationCode);
        swSandbox = findViewById(R.id.swSandbox);
        swAutoSend = findViewById(R.id.swAutoSend);
        btnSave = findViewById(R.id.btnSaveSettings);
        btnTest = findViewById(R.id.btnTestConnection);
        btnEdit = findViewById(R.id.btnEditSettings);
        btnSyncNow = findViewById(R.id.btnSyncNow);
        btnPushToPwa = findViewById(R.id.btnPushToPwa);
        btnDeviceRegister = findViewById(R.id.btnDeviceRegister);
        btnDeviceRequestOtp = findViewById(R.id.btnDeviceRequestOtp);
        btnDeviceTransfer = findViewById(R.id.btnDeviceTransfer);
        tvLockStatus = findViewById(R.id.tvLockStatus);
        tvLastSync = findViewById(R.id.tvLastSync);
        tvDeviceStatus = findViewById(R.id.tvDeviceStatus);
        tvTenantStatus = findViewById(R.id.tvTenantStatus);

        loadCurrentValues();
        setupCredentialWatchers();
        applyLockState();
        refreshLastSyncLabel();
        refreshDeviceStatus();

        btnTest.setOnClickListener(v -> testConnection());
        btnSyncNow.setOnClickListener(v -> doSyncNow());
        btnPushToPwa.setOnClickListener(v -> doPushToPwa());
        btnDeviceRegister.setOnClickListener(v -> doDeviceRegister());
        btnDeviceRequestOtp.setOnClickListener(v -> doRequestOtp());
        // Device recovery is completed from the OTP confirmation dialog below.

        btnEdit.setOnClickListener(v ->
            new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle(getString(R.string.dialog_edit_credentials))
                    .setMessage(getString(R.string.dialog_edit_credentials_msg))
                    .setPositiveButton(getString(R.string.dialog_positive_unlock), (d, w) -> unlockForEdit())
                    .setNegativeButton(getString(R.string.dialog_negative_cancel), null)
                    .show()
        );

        btnSave.setOnClickListener(v -> {
            String username = etUsername.getText().toString().trim();
            String apiKey   = etApiKey.getText().toString().trim();
            String senderId = etSenderId.getText().toString().trim();
            String pwaUrl   = etPwaUrl.getText().toString().trim();
            if (!pwaUrl.isEmpty() && !isValidPwaUrl(pwaUrl)) {
                etPwaUrl.setError("Enter a complete server address beginning with https://");
                return;
            }
            prefs.setPwaUrl(pwaUrl.isEmpty() ? "https://welfare-pwa.smarternowhosting.co.ke/api" : normalisePwaUrl(pwaUrl));

            boolean hasApiKey = !apiKey.isEmpty();
            // PrefsManager supplies "sandbox" as the legacy default username.
            // Treat that default as blank when no API key has ever been saved.
            boolean hasUsername = !username.isEmpty()
                    && !(apiKey.isEmpty() && "sandbox".equals(username)
                    && prefs.getApiKey().isEmpty());
            if (hasUsername != hasApiKey) {
                android.widget.Toast.makeText(this, "Enter both the messaging username and API key, or leave both blank.", android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            if (hasUsername) {
                prefs.saveUsername(username);
                prefs.saveApiKey(apiKey);
                prefs.saveSenderId(senderId);
                prefs.setUseSandbox(swSandbox.isChecked());
                prefs.setSetupDone(true);
                if (!prefs.isConnectionValidated()) {
                    android.widget.Toast.makeText(this, "Messaging details saved. Tap Test connection to verify them.", android.widget.Toast.LENGTH_LONG).show();
                }
            }
            prefs.setAutoSendOnStart(swAutoSend.isChecked());
            applyLockState();
            refreshDeviceStatus();
            android.widget.Toast.makeText(this, "Settings saved.", android.widget.Toast.LENGTH_SHORT).show();
            finish();
        });
    }

    private void loadCurrentValues() {
        suppressWatcher = true;
        etUsername.setText(prefs.getUsername());
        etApiKey.setText(prefs.getApiKey());
        etSenderId.setText(prefs.getSenderId());
        etPwaUrl.setText(prefs.getPwaUrl());
        swSandbox.setChecked(prefs.isUseSandbox());
        swAutoSend.setChecked(prefs.isAutoSendOnStart());
        suppressWatcher = false;
    }

    private void setupCredentialWatchers() {
        TextWatcher invalidateWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (suppressWatcher || isLocked) return;
                if (prefs.isConnectionValidated()) prefs.setConnectionValidated(false);
            }
        };
        etUsername.addTextChangedListener(invalidateWatcher);
        etApiKey.addTextChangedListener(invalidateWatcher);
        etSenderId.addTextChangedListener(invalidateWatcher);
        // Changing the organisation server does not invalidate SMS gateway credentials.
        swSandbox.setOnCheckedChangeListener((btn, checked) -> {
            if (suppressWatcher || isLocked) return;
            if (prefs.isConnectionValidated()) prefs.setConnectionValidated(false);
        });
    }

    private void applyLockState() {
        isLocked = prefs.isLocked();
        etUsername.setEnabled(!isLocked);
        etApiKey.setEnabled(!isLocked);
        etSenderId.setEnabled(!isLocked);
        // Organisation connection is independent of messaging credentials.
        // A welfare can change its PWA server without unlocking the SMS account.
        etPwaUrl.setEnabled(true);
        swSandbox.setEnabled(!isLocked);
        btnSave.setEnabled(true);
        btnTest.setEnabled(!isLocked);
        tvLockStatus.setVisibility(isLocked ? android.view.View.VISIBLE : android.view.View.GONE);
        btnEdit.setVisibility(isLocked ? android.view.View.VISIBLE : android.view.View.GONE);
        if (isLocked) tvLockStatus.setText(getString(R.string.locked_validated));
    }

    private void unlockForEdit() {
        prefs.setConnectionValidated(false);
        applyLockState();
        android.widget.Toast.makeText(this, getString(R.string.unlocked_edit), android.widget.Toast.LENGTH_SHORT).show();
    }

    private void refreshLastSyncLabel() {
        long ts = prefs.getLastPwaSync();
        if (ts == 0) tvLastSync.setText(getString(R.string.last_sync_never));
        else {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("dd MMM yyyy HH:mm", java.util.Locale.getDefault());
            tvLastSync.setText(getString(R.string.last_sync_prefix, fmt.format(new java.util.Date(ts))));
        }
    }

    private void refreshDeviceStatus() {
        boolean bound = prefs.hasTenantBinding() && prefs.isDeviceBound();
        tvTenantStatus.setText(bound ? "Connected organisation: " + prefs.getTenantName()
                : "Organisation: not connected");
        // Organisation selection and provisioning happen only during first-run setup.
        // Settings must never offer an alternate path that bypasses that workflow.
        etRegistrationCode.setVisibility(android.view.View.GONE);
        btnDeviceRegister.setVisibility(android.view.View.GONE);
        if (bound) {
            tvDeviceStatus.setText(getString(R.string.device_status_bound));
            tvDeviceStatus.setTextColor(getColor(R.color.validation_green));
        } else if (!prefs.getDeviceId().isEmpty()) {
            tvDeviceStatus.setText(getString(R.string.device_status_already_bound));
            tvDeviceStatus.setTextColor(getColor(R.color.validation_amber));
        } else {
            tvDeviceStatus.setText(getString(R.string.device_status_unbound));
            tvDeviceStatus.setTextColor(getColor(R.color.validation_red));
        }
    }

    private void doSyncNow() {
        if (!saveOrganisationUrlFromField()) return;
        btnSyncNow.setEnabled(false);
        btnSyncNow.setText(getString(R.string.drive_backing));
        pwaSync.pull(new PwaSyncService.SyncCallback() {
            @Override public void onSuccess(String msg) {
                if (!canPresentUi()) return;
                btnSyncNow.setEnabled(true);
                btnSyncNow.setText(getString(R.string.sync_now));
                refreshLastSyncLabel();
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(getString(R.string.dialog_connection_ok))
                        .setMessage(msg)
                        .setPositiveButton(getString(R.string.dialog_positive_ok), null).show();
            }
            @Override public void onFailure(String err) {
                if (!canPresentUi()) return;
                btnSyncNow.setEnabled(true);
                btnSyncNow.setText(getString(R.string.sync_now));
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(getString(R.string.dialog_connection_failed))
                        .setMessage(getString(R.string.sync_failed, err)
                                + "\n\nYour local data is unchanged. You can retry the download or close this message.")
                        .setPositiveButton("Retry sync", (dialog, which) -> doSyncNow())
                        .setNegativeButton("Close", null).show();
            }
        });
    }

    private void doPushToPwa() {
        if (!saveOrganisationUrlFromField()) return;
        btnPushToPwa.setEnabled(false);
        btnPushToPwa.setText(getString(R.string.drive_backing));
        pwaSync.pushAll(new PwaSyncService.SyncCallback() {
            @Override public void onSuccess(String msg) {
                if (!canPresentUi()) return;
                btnPushToPwa.setEnabled(true);
                btnPushToPwa.setText(getString(R.string.push_to_pwa));
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(getString(R.string.dialog_connection_ok))
                        .setMessage(msg)
                        .setPositiveButton(getString(R.string.dialog_positive_ok), null).show();
            }
            @Override public void onFailure(String err) {
                if (!canPresentUi()) return;
                btnPushToPwa.setEnabled(true);
                btnPushToPwa.setText(getString(R.string.push_to_pwa));
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(getString(R.string.dialog_connection_failed))
                        .setMessage(getString(R.string.push_failed, err)
                                + "\n\nYour local data is unchanged. You can retry sending the changes to the PWA or close this message.")
                        .setPositiveButton("Retry push", (dialog, which) -> doPushToPwa())
                        .setNegativeButton("Close", null).show();
            }
        });
    }

    private void doDeviceRegister() {
        if (!saveOrganisationUrlFromField()) return;
        String registrationCode = etRegistrationCode.getText().toString().trim();
        if (registrationCode.isEmpty() && !prefs.hasTenantBinding()) {
            new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("Registration code required")
                    .setMessage("Ask your organisation administrator for a registration code, then enter it here. This prevents the phone from joining the wrong organisation.")
                    .setPositiveButton(getString(R.string.dialog_positive_ok), null)
                    .show();
            return;
        }
        btnDeviceRegister.setEnabled(false);
        deviceBinding.register(registrationCode, new DeviceBindingManager.BindingCallback() {
            @Override public void onBound(String t, String tenantId, String tenantName) {
                etRegistrationCode.setText("");
                btnDeviceRegister.setEnabled(true);
                refreshDeviceStatus();
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle("Organisation registered: " + tenantName)
                        .setMessage(getString(R.string.device_transferred))
                        .setPositiveButton(getString(R.string.dialog_positive_ok), null).show();
            }
            @Override public void onAlreadyBound(boolean canRequestOtp) {
                btnDeviceRegister.setEnabled(true);
                refreshDeviceStatus();
                androidx.appcompat.app.AlertDialog.Builder dialog = new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(getString(R.string.device_status_already_bound))
                        .setMessage(canRequestOtp
                                ? "This installation is already bound to Kiriiti. You can use the existing OTP recovery process."
                                : "This installation is already bound to this organisation. If its token has been lost, ask the organisation administrator to revoke the binding, then clear app data before registering again.")
                        .setNegativeButton(getString(R.string.dialog_positive_ok), null);
                if (canRequestOtp) dialog.setPositiveButton(getString(R.string.device_request_otp), (d, w) -> doRequestOtp());
                dialog.show();
            }
            @Override public void onFailure(String e) {
                btnDeviceRegister.setEnabled(true);
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(getString(R.string.dialog_connection_failed))
                        .setMessage(e)
                        .setPositiveButton(getString(R.string.dialog_positive_ok), null).show();
            }
        });
    }

    private void doRequestOtp() {
        btnDeviceRequestOtp.setEnabled(false);
        deviceBinding.requestOtp(new DeviceBindingManager.OtpCallback() {
            @Override public void onSent() {
                btnDeviceRequestOtp.setEnabled(true);
                android.widget.EditText otpInput = new android.widget.EditText(SettingsActivity.this);
                otpInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
                otpInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(6)});
                otpInput.setHint("6-digit code sent by your administrator");
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle("Confirm device recovery")
                        .setMessage("Enter the one-time code. It is used only to transfer this existing device binding.")
                        .setView(otpInput)
                        .setPositiveButton("Continue", (dialog, which) -> doTransfer(otpInput.getText().toString().trim()))
                        .setNegativeButton("Cancel", null)
                        .show();
            }
            @Override public void onFailure(String e) {
                btnDeviceRequestOtp.setEnabled(true);
                android.widget.Toast.makeText(SettingsActivity.this, e, android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    private void doTransfer(String otp) {
        if (otp == null || otp.trim().length() != 6) {
            android.widget.Toast.makeText(this, getString(R.string.otp_invalid), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        btnDeviceTransfer.setEnabled(false);
        deviceBinding.transfer(otp, new DeviceBindingManager.TransferCallback() {
            @Override public void onTransferred(String t) {
                btnDeviceTransfer.setEnabled(true);
                refreshDeviceStatus();
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(getString(R.string.device_status_bound))
                        .setMessage(getString(R.string.device_transferred))
                        .setPositiveButton(getString(R.string.dialog_positive_ok), null).show();
            }
            @Override public void onFailure(String e) {
                btnDeviceTransfer.setEnabled(true);
                android.widget.Toast.makeText(SettingsActivity.this,
                        getString(R.string.otp_invalid) + ": " + e, android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    private boolean saveOrganisationUrlFromField() {
        String value = etPwaUrl.getText().toString().trim();
        if (value.isEmpty()) value = "https://welfare-pwa.onrender.com/api";
        if (!isValidPwaUrl(value)) {
            etPwaUrl.setError("Enter a secure server address beginning with https://");
            etPwaUrl.requestFocus();
            return false;
        }
        prefs.setPwaUrl(normalisePwaUrl(value));
        return true;
    }

    private boolean isValidPwaUrl(String value) {
        try {
            java.net.URI uri = new java.net.URI(value.trim());
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null && !uri.getHost().trim().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private String normalisePwaUrl(String value) {
        String result = value.trim();
        while (result.endsWith("/")) result = result.substring(0, result.length() - 1);
        return result;
    }

    private void testConnection() {
        String username = etUsername.getText().toString().trim();
        String apiKey   = etApiKey.getText().toString().trim();
        if (username.isEmpty() || apiKey.isEmpty()) {
            android.widget.Toast.makeText(this, getString(R.string.enter_username_api), android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        btnTest.setEnabled(false);
        btnTest.setText(getString(R.string.testing_connection));
        AfricaTalkingService service = new AfricaTalkingService();
        service.useSandbox(swSandbox.isChecked());
        service.testConnection(apiKey, username, new AfricaTalkingService.ConnectionCallback() {
            @Override public void onSuccess(String accountMessage) {
                prefs.setConnectionValidated(true);
                btnTest.setEnabled(true);
                btnTest.setText(getString(R.string.settings_test));
                applyLockState();
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(getString(R.string.dialog_connection_ok_locked))
                        .setMessage(accountMessage + "\n\nCredentials are now locked. Tap Edit to change again.")
                        .setPositiveButton(getString(R.string.dialog_positive_ok), null).show();
            }
            @Override public void onFailure(String errorMessage) {
                prefs.setConnectionValidated(false);
                btnTest.setEnabled(true);
                btnTest.setText(getString(R.string.settings_test));
                applyLockState();
                new androidx.appcompat.app.AlertDialog.Builder(SettingsActivity.this)
                        .setTitle(getString(R.string.dialog_connection_failed))
                        .setMessage(errorMessage)
                        .setPositiveButton(getString(R.string.dialog_positive_ok), null).show();
            }
        });
    }
}
