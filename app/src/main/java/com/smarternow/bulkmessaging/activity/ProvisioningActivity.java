package com.smarternow.bulkmessaging.activity;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.smarternow.bulkmessaging.R;
import com.smarternow.bulkmessaging.util.ChallengeAwareApiClient;
import com.smarternow.bulkmessaging.util.DeviceBindingManager;
import com.smarternow.bulkmessaging.util.PrefsManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.MediaType;
import okhttp3.Response;

/** First-run provisioning by the platform administrator/developer. */
public class ProvisioningActivity extends AppCompatActivity {
    private EditText username, password;
    private Spinner organisations;
    private MaterialButton signIn, register;
    private TextView status;
    private final List<String> tenantIds = new ArrayList<>();
    private String adminToken = "";
    private PrefsManager prefs;
    private DeviceBindingManager bindingManager;
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_provisioning);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        prefs = new PrefsManager(this);
        bindingManager = new DeviceBindingManager(this);
        username = findViewById(R.id.etPlatformUsername);
        password = findViewById(R.id.etPlatformPassword);
        organisations = findViewById(R.id.spOrganisations);
        signIn = findViewById(R.id.btnPlatformSignIn);
        register = findViewById(R.id.btnProvisionDevice);
        status = findViewById(R.id.tvProvisionStatus);
        organisations.setVisibility(View.GONE);
        register.setVisibility(View.GONE);
        signIn.setOnClickListener(v -> signIn());
        register.setOnClickListener(v -> provision());
    }

    private String api(String endpoint) {
        return prefs.getPwaUrl().replaceAll("/api/?$", "") + "/api/" + endpoint;
    }

    /**
     * Read API responses defensively. cPanel/Passenger rewrite and 404 pages
     * may be HTML; JSONObject must not be given an HTML document.
     */
    private JSONObject readJsonResponse(Response response, String endpoint) throws IOException {
        String raw = response.body() != null ? response.body().string() : "";
        String trimmed = raw.trim();
        String contentType = response.header("Content-Type", "");
        if (!trimmed.startsWith("{")) {
            boolean html = contentType.toLowerCase(java.util.Locale.ROOT).contains("html")
                    || trimmed.regionMatches(true, 0, "<!DOCTYPE", 0, 9)
                    || trimmed.regionMatches(true, 0, "<html", 0, 5);
            throw new IllegalStateException("PWA API error (HTTP " + response.code() + ") at "
                    + endpoint + ": expected JSON but received "
                    + (html ? "HTML" : (contentType.isEmpty() ? "an unknown response format" : contentType))
                    + ". The hosting security challenge may still be active, or /api requests may not be routed to the Node.js application.");
        }
        final JSONObject result;
        try {
            result = new JSONObject(trimmed);
        } catch (org.json.JSONException error) {
            throw new IllegalStateException("PWA returned invalid JSON (HTTP " + response.code()
                    + ") from " + endpoint + ".", error);
        }
        if (!response.isSuccessful()) {
            throw new IllegalStateException("PWA API error (HTTP " + response.code() + "): "
                    + result.optString("error", "Request failed."));
        }
        return result;
    }

    private void signIn() {
        String user = username.getText().toString().trim();
        String pass = password.getText().toString();
        if (user.isEmpty() || pass.isEmpty()) {
            status.setText("Enter the platform administrator username and password.");
            return;
        }
        signIn.setEnabled(false);
        adminToken = "";
        tenantIds.clear();
        organisations.setVisibility(View.GONE);
        register.setVisibility(View.GONE);
        status.setText("Signing in…");
        try {
            JSONObject payload = new JSONObject();
            payload.put("username", user);
            payload.put("password", pass);
            Request request = new Request.Builder().url(api("admin/login"))
                    .post(RequestBody.create(payload.toString(), MediaType.parse("application/json")))
                    .header("Content-Type", "application/json").build();
            ChallengeAwareApiClient.execute(client, request, new Callback() {
                @Override public void onFailure(Call call, IOException error) {
                    runOnUiThread(() -> {
                        signIn.setEnabled(true);
                        status.setText("Could not reach the PWA. Check the internet connection and retry.");
                    });
                }
                @Override public void onResponse(Call call, Response response) throws IOException {
                    try {
                        JSONObject result = readJsonResponse(response, "/api/admin/login");
                        String token = result.optString("token", "");
                        if (token.isEmpty()) throw new IllegalStateException("The server did not return an administrator session.");
                        adminToken = token;
                        loadOrganisations();
                    } catch (Exception error) {
                        runOnUiThread(() -> {
                            signIn.setEnabled(true);
                            status.setText(error.getMessage());
                        });
                    }
                }
            }, (retryNumber, maxRetries) -> status.setText(
                    "Hosting security verification detected. Waiting 5 seconds before retry "
                            + retryNumber + " of " + maxRetries + "…"));
        } catch (Exception error) {
            signIn.setEnabled(true);
            status.setText(error.getMessage());
        }
    }

    private void loadOrganisations() {
        Request request = new Request.Builder().url(api("tenants"))
                .get().header("X-Admin-Token", adminToken).build();
        ChallengeAwareApiClient.execute(client, request, new Callback() {
            @Override public void onFailure(Call call, IOException error) {
                runOnUiThread(() -> {
                    signIn.setEnabled(true);
                    status.setText("Could not load organisations. Check the connection and sign in again.");
                });
            }
            @Override public void onResponse(Call call, Response response) throws IOException {
                try {
                    JSONObject result = readJsonResponse(response, "/api/tenants");
                    JSONArray rows = result.optJSONArray("tenants");
                    if (rows == null || rows.length() == 0) throw new IllegalStateException("No active organisations are available. Create the organisation in the PWA first.");
                    List<String> names = new ArrayList<>();
                    tenantIds.clear();
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject row = rows.getJSONObject(i);
                        if (!"active".equalsIgnoreCase(row.optString("status", "active"))) continue;
                        String id = row.optString("id", "");
                        String name = row.optString("name", "");
                        if (!id.isEmpty() && !name.isEmpty()) { tenantIds.add(id); names.add(name); }
                    }
                    if (names.isEmpty()) throw new IllegalStateException("No active organisations are available.");
                    runOnUiThread(() -> {
                        ArrayAdapter<String> adapter = new ArrayAdapter<>(ProvisioningActivity.this,
                                android.R.layout.simple_spinner_item, names);
                        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                        organisations.setAdapter(adapter);
                        organisations.setVisibility(View.VISIBLE);
                        register.setVisibility(View.VISIBLE);
                        signIn.setEnabled(true);
                        status.setText("Select the welfare organisation for this phone.");
                    });
                } catch (Exception error) {
                    runOnUiThread(() -> {
                        signIn.setEnabled(true);
                        status.setText(error.getMessage());
                    });
                }
            }
        }, (retryNumber, maxRetries) -> status.setText(
                "Hosting security verification detected. Waiting 5 seconds before retry "
                        + retryNumber + " of " + maxRetries + "…"));
    }

    private void provision() {
        int selected = organisations.getSelectedItemPosition();
        if (adminToken.isEmpty() || selected < 0 || selected >= tenantIds.size()) {
            status.setText("Sign in and select an organisation first.");
            return;
        }
        signIn.setEnabled(false);
        register.setEnabled(false);
        status.setText("Registering this phone…");
        bindingManager.registerWithPlatformAdmin(adminToken, tenantIds.get(selected),
                new DeviceBindingManager.BindingCallback() {
            @Override public void onBound(String token, String tenantId, String tenantName) {
                status.setText("This phone is registered to " + tenantName + ".");
                password.setText("");
                adminToken = "";
                startActivity(new Intent(ProvisioningActivity.this, MainActivity.class));
                finish();
            }
            @Override public void onAlreadyBound(boolean canRequestOtp) {
                signIn.setEnabled(true);
                register.setEnabled(true);
                status.setText("This phone already has an organisation binding. Revoke the previous binding before provisioning it again.");
            }
            @Override public void onFailure(String error) {
                signIn.setEnabled(true);
                register.setEnabled(true);
                status.setText(error == null || error.trim().isEmpty()
                        ? "Device registration failed. Please retry." : error);
            }
        });
    }
}
