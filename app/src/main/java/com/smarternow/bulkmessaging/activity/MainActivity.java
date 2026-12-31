package com.smarternow.bulkmessaging.activity;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.smarternow.bulkmessaging.R;
import com.smarternow.bulkmessaging.adapter.GroupAdapter;
import com.smarternow.bulkmessaging.model.GroupWithCount;
import com.smarternow.bulkmessaging.repository.GroupRepository;
import com.smarternow.bulkmessaging.repository.SmsRepository;
import com.smarternow.bulkmessaging.service.PwaSyncService;
import com.smarternow.bulkmessaging.util.CrashReportManager;
import com.smarternow.bulkmessaging.util.PrefsManager;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dashboard / Home page shown after the branding splash.
 */
public class MainActivity extends AppCompatActivity {

    private TextView tvTotalContacts;
    private TextView tvTotalGroups;
    private TextView tvPendingMessages;
    private TextView tvTotalSent;
    private TextView tvApiStatus;
    private TextView tvEmptyState;
    private TextView tvLastSync;
    private RecyclerView rvGroups;
    private View loadingView;
    private com.google.android.material.button.MaterialButton btnSyncNow;
    private com.google.android.material.button.MaterialButton btnImportPhoneContacts;
    private static final int REQUEST_READ_PHONE_CONTACTS = 4101;

    private GroupAdapter groupAdapter;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private GroupRepository groupRepo;
    private SmsRepository smsRepo;
    private PrefsManager prefs;
    private PwaSyncService pwaSync;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        if (getSupportActionBar() != null) getSupportActionBar().hide();

        groupRepo = new GroupRepository(this);
        smsRepo = new SmsRepository(this);
        prefs = new PrefsManager(this);
        pwaSync = new PwaSyncService(this);

        bindViews();
        setupRecycler();
        setupButtons();
        refreshDashboard();
        refreshLastSyncLabel();
        showPendingCrashReport();

        // Queue validation and optional auto-send belong to the operational
        // home screen, not the branding-only splash screen.
        new StartupQueueProcessor(this, () -> {
            if (!isFinishing() && !isDestroyed()) refreshDashboard();
        }).process();
    }

    private void showPendingCrashReport() {
        String report = CrashReportManager.readPendingReport(this);
        if (report == null || report.trim().isEmpty()) return;

        String preview = report.length() > 1800
                ? report.substring(0, 1800) + "\n\n[Full report is attached to the email.]"
                : report;

        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("The app recovered from a crash")
                .setMessage("A crash report was saved on this device. You can email it to support.\n\n" + preview)
                .setPositiveButton("Email crash report", (dialog, which) -> emailCrashReport())
                .setNegativeButton("Later", null)
                .setNeutralButton("Clear report", (dialog, which) ->
                        new androidx.appcompat.app.AlertDialog.Builder(this)
                                .setTitle("Clear crash report?")
                                .setMessage("This permanently deletes the saved report from this device.")
                                .setPositiveButton("Clear", (d, w) -> {
                                    CrashReportManager.clearPendingReport(this);
                                    android.widget.Toast.makeText(this, "Crash report cleared.", android.widget.Toast.LENGTH_SHORT).show();
                                })
                                .setNegativeButton("Cancel", null)
                                .show())
                .show();
    }

    private void emailCrashReport() {
        File reportFile = new File(getFilesDir(), "pending-crash-report.txt");
        try {
            Uri reportUri = FileProvider.getUriForFile(
                    this, getPackageName() + ".crashreports", reportFile);

            Intent email = new Intent(Intent.ACTION_SEND);
            email.setType("text/plain");
            email.putExtra(Intent.EXTRA_EMAIL,
                    new String[]{"jonathankiranga@smarternowhosting.co.ke"});
            email.putExtra(Intent.EXTRA_SUBJECT, "Welfare Messaging App crash report");
            email.putExtra(Intent.EXTRA_TEXT, "The crash report is attached.\n\n"
                    + "Please review the attached diagnostic report.");
            email.putExtra(Intent.EXTRA_STREAM, reportUri);
            email.setClipData(ClipData.newUri(getContentResolver(), "Crash report", reportUri));
            email.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(email, "Email crash report"));
        } catch (android.content.ActivityNotFoundException e) {
            android.widget.Toast.makeText(this,
                    "No email application is available. The crash report remains saved on this device.",
                    android.widget.Toast.LENGTH_LONG).show();
        } catch (IllegalArgumentException e) {
            android.widget.Toast.makeText(this,
                    "The saved crash report could not be attached. It remains on this device.",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void bindViews() {
        tvTotalContacts = findViewById(R.id.tvTotalContacts);
        tvTotalGroups = findViewById(R.id.tvTotalGroups);
        tvPendingMessages = findViewById(R.id.tvPendingMessages);
        tvTotalSent = findViewById(R.id.tvTotalSent);
        tvApiStatus = findViewById(R.id.tvApiStatus);
        tvEmptyState = findViewById(R.id.tvEmptyState);
        tvLastSync = findViewById(R.id.tvLastSync);
        btnSyncNow = findViewById(R.id.btnSyncNow);
        btnImportPhoneContacts = findViewById(R.id.btnImportPhoneContacts);
        rvGroups = findViewById(R.id.rvGroups);
        loadingView = findViewById(R.id.loadingView);
    }

    private void setupRecycler() {
        groupAdapter = new GroupAdapter();
        rvGroups.setLayoutManager(new LinearLayoutManager(this));
        rvGroups.setAdapter(groupAdapter);
        groupAdapter.setOnGroupClickListener(group -> openGroup(group.getId()));
    }

    private void setupButtons() {
        CardView cvCompose = findViewById(R.id.cvCompose);
        CardView cvManageGroups = findViewById(R.id.cvManageGroups);
        CardView cvHistory = findViewById(R.id.cvHistory);
        CardView cvSettings = findViewById(R.id.cvSettings);

        cvCompose.setOnClickListener(v -> startActivity(new Intent(this, ComposeMessageActivity.class)));
        cvManageGroups.setOnClickListener(v -> startActivity(new Intent(this, GroupActivity.class)));
        cvHistory.setOnClickListener(v -> startActivity(new Intent(this, MessageHistoryActivity.class)));
        cvSettings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        if (btnSyncNow != null) {
            btnSyncNow.setOnClickListener(v -> doSyncNow());
        }
        if (btnImportPhoneContacts != null) {
            btnImportPhoneContacts.setOnClickListener(v -> confirmPhoneContactImport());
        }
    }


    private void confirmPhoneContactImport() {
        if (!prefs.hasTenantBinding()) {
            new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("Register this phone first")
                    .setMessage("Phone contacts can only be uploaded after this installation is registered to a welfare organisation.")
                    .setPositiveButton("Close", null).show();
            return;
        }
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Import phone contacts")
                .setMessage("The app will read contact names and phone numbers from this phone and upload them to "
                        + prefs.getTenantName() + ". Existing contacts are matched by phone number; their group and archive status are preserved.")
                .setPositiveButton("Continue", (dialog, which) -> {
                    if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQUEST_READ_PHONE_CONTACTS);
                    } else {
                        runPhoneContactImport();
                    }
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void runPhoneContactImport() {
        if (btnImportPhoneContacts != null) {
            btnImportPhoneContacts.setEnabled(false);
            btnImportPhoneContacts.setText("Importing…");
        }
        pwaSync.importPhoneContacts(new PwaSyncService.SyncCallback() {
            @Override public void onSuccess(String message) {
                restorePhoneImportButton();
                refreshDashboard();
                android.widget.Toast.makeText(MainActivity.this, message, android.widget.Toast.LENGTH_LONG).show();
            }
            @Override public void onFailure(String error) {
                restorePhoneImportButton();
                new androidx.appcompat.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("Phone contact import failed")
                        .setMessage(error + "\n\nYour existing app contacts have not been removed. You can retry the import.")
                        .setPositiveButton("Retry", (dialog, which) -> confirmPhoneContactImport())
                        .setNegativeButton("Close", null).show();
            }
        });
    }

    private void restorePhoneImportButton() {
        if (btnImportPhoneContacts != null) {
            btnImportPhoneContacts.setEnabled(true);
            btnImportPhoneContacts.setText("Import Phone");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_READ_PHONE_CONTACTS) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                runPhoneContactImport();
            } else {
                android.widget.Toast.makeText(this,
                        "Contacts permission was not granted. No phone contacts were uploaded.",
                        android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }

    private void doSyncNow() {
        if (prefs.getPwaUrl().isEmpty()) {
            android.widget.Toast.makeText(this, getString(R.string.pwa_url_hint), android.widget.Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }
        btnSyncNow.setEnabled(false);
        btnSyncNow.setText(getString(R.string.drive_backing));
        pwaSync.pull(new PwaSyncService.SyncCallback() {
            @Override public void onSuccess(String msg) {
                btnSyncNow.setEnabled(true);
                btnSyncNow.setText(getString(R.string.sync_now));
                refreshLastSyncLabel();
                refreshDashboard();
                android.widget.Toast.makeText(MainActivity.this, msg, android.widget.Toast.LENGTH_LONG).show();
            }
            @Override public void onFailure(String err) {
                btnSyncNow.setEnabled(true);
                btnSyncNow.setText(getString(R.string.sync_now));
                new androidx.appcompat.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle(getString(R.string.dialog_connection_failed))
                        .setMessage(getString(R.string.sync_failed, err)
                                + "\n\nYour local data remains available. Retry sync, update the PWA connection, or close this message.")
                        .setPositiveButton("Retry sync", (dialog, which) -> doSyncNow())
                        .setNeutralButton("Settings", (dialog, which) ->
                                startActivity(new Intent(MainActivity.this, SettingsActivity.class)))
                        .setNegativeButton("Close", null).show();
            }
        });
    }

    private void refreshLastSyncLabel() {
        if (tvLastSync == null) return;
        long ts = prefs.getLastPwaSync();
        if (ts == 0) tvLastSync.setText(getString(R.string.last_sync_never));
        else {
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("dd MMM yyyy HH:mm", java.util.Locale.getDefault());
            tvLastSync.setText(getString(R.string.last_sync_prefix, fmt.format(new java.util.Date(ts))));
        }
    }

    private void refreshDashboard() {
        loadingView.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            final int contacts = groupRepo.getTotalContacts();
            final int groups = groupRepo.getGroupCount();
            final int pending = smsRepo.getPendingCount();
            final int totalSent = smsRepo.getTotalMessageCount() - pending;
            final List<GroupWithCount> groupList = groupRepo.getGroupsWithContactCount();
            final boolean hasApi = !prefs.getApiKey().isEmpty();

            mainHandler.post(() -> {
                loadingView.setVisibility(View.GONE);
                tvTotalContacts.setText(String.valueOf(contacts));
                tvTotalGroups.setText(String.valueOf(groups));
                tvPendingMessages.setText(String.valueOf(pending));
                tvTotalSent.setText(String.valueOf(Math.max(0, totalSent)));
                tvApiStatus.setText(hasApi ? "Africa's Talking — connected"
                        : "Set up your Africa's Talking API key in Settings");
                tvApiStatus.setTextColor(getColor(
                        hasApi ? R.color.validation_green : R.color.validation_red));

                groupAdapter.submitGroups(groupList);
                if (groupList == null || groupList.isEmpty()) {
                    tvEmptyState.setVisibility(View.VISIBLE);
                    rvGroups.setVisibility(View.GONE);
                } else {
                    tvEmptyState.setVisibility(View.GONE);
                    rvGroups.setVisibility(View.VISIBLE);
                }
            });
        });
    }

    private void openGroup(long groupId) {
        Intent intent = new Intent(this, GroupDetailActivity.class);
        intent.putExtra("GROUP_ID", groupId);
        startActivity(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (groupRepo != null) {
            refreshDashboard();
            refreshLastSyncLabel();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdown();
    }
}