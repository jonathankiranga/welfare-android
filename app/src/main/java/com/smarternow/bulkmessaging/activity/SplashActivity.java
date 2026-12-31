package com.smarternow.bulkmessaging.activity;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.splashscreen.SplashScreen;

import com.smarternow.bulkmessaging.R;

/**
 * Branding-only launch screen. Operational work starts from the home dashboard.
 */
public class SplashActivity extends AppCompatActivity {
    private static final long BRANDING_DISPLAY_MS = 900L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable openDashboard = () -> {
        com.smarternow.bulkmessaging.util.PrefsManager prefs =
                new com.smarternow.bulkmessaging.util.PrefsManager(SplashActivity.this);
        Class<?> destination = prefs.hasTenantBinding()
                ? MainActivity.class : ProvisioningActivity.class;
        startActivity(new Intent(SplashActivity.this, destination));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);

        if (getSupportActionBar() != null) {
            getSupportActionBar().hide();
        }

        handler.postDelayed(openDashboard, BRANDING_DISPLAY_MS);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(openDashboard);
        super.onDestroy();
    }
}
