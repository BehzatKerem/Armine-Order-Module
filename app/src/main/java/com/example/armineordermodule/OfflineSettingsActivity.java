package com.example.armineordermodule;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Offline siparis icin gereken verilerin indirildigi ekran. */
public class OfflineSettingsActivity extends AppCompatActivity {

    private TextView tvInfo;
    private TextView tvStatus;
    private View progress;
    private View btnDownload;
    private View btnNewBarcodes;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_offline_settings);
        tvInfo = findViewById(R.id.tvOfflineInfo);
        tvStatus = findViewById(R.id.tvOfflineSyncStatus);
        progress = findViewById(R.id.progressOfflineSync);
        btnDownload = findViewById(R.id.btnOfflineDownload);
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnWarehouses).setOnClickListener(v ->
                startActivity(new Intent(this, WarehousesActivity.class)));
        btnNewBarcodes = findViewById(R.id.btnOfflineNewBarcodes);
        btnDownload.setOnClickListener(v -> OfflineDataSync.start(this));
        btnNewBarcodes.setOnClickListener(v -> OfflineDataSync.startNewBarcodes(this));
    }

    @Override
    protected void onStart() {
        super.onStart();
        OfflineDataSync.setListener(this::onSyncChanged);
        renderRunning(OfflineDataSync.isRunning());
        if (OfflineDataSync.isRunning()) {
            showStatus(OfflineDataSync.getProgress(), R.color.login_title);
        }
        loadInfo();
    }

    @Override
    protected void onStop() {
        OfflineDataSync.setListener(null);
        super.onStop();
    }

    private void onSyncChanged(boolean running, String text, @Nullable String error) {
        renderRunning(running);
        if (running) {
            showStatus(text, R.color.login_title);
        } else if (error != null) {
            showStatus(getString(R.string.offline_sync_error, error), R.color.login_error);
        } else {
            showStatus(text, R.color.rfid_status_connected);
            loadInfo();
        }
    }

    private void renderRunning(boolean running) {
        progress.setVisibility(running ? View.VISIBLE : View.GONE);
        btnDownload.setEnabled(!running);
        btnNewBarcodes.setEnabled(!running);
        // Ekran kapanirsa terminal wifi'yi uyutabilir ve indirme kesilir.
        if (running) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void showStatus(String text, int colorRes) {
        tvStatus.setText(text);
        tvStatus.setTextColor(ContextCompat.getColor(this, colorRes));
    }

    private void loadInfo() {
        OfflineDatabase.io().execute(() -> {
            OfflineDataInfo info = OfflineDatabase.dao(this).getInfo();
            runOnUiThread(() -> {
                if (info == null) {
                    tvInfo.setText(R.string.offline_settings_empty);
                    return;
                }
                SimpleDateFormat format =
                        new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());
                String date = format.format(new Date(info.completedAtMillis));
                String barcodeDate = format.format(new Date(info.barcodesUpdatedAtMillis));
                tvInfo.setText(getString(R.string.offline_settings_info, info.customerCount,
                        info.barcodeCount,
                        WarehousePreferences.get(this).warehouses.size(), info.databaseName, date,
                        barcodeDate));
            });
        });
    }
}
