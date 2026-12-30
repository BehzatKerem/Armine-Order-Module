package com.example.armineordermodule;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.armineordermodule.rfid.RfidConnectionManager;
import com.example.armineordermodule.rfid.RfidDeviceDetector;
import com.example.armineordermodule.rfid.RfidReaderType;
import com.example.armineordermodule.rfid.RfidScanActivity;
import com.google.android.material.button.MaterialButton;


public class MainActivity extends AppCompatActivity {

    /** RFID baglantisi arka planda (baska ekrandan) degisirse ekranda yansitmak icin. */
    private static final long RFID_STATUS_POLL_INTERVAL_MS = 2000L;

    private final Handler statusHandler = new Handler(Looper.getMainLooper());
    private final Runnable statusPoller = new Runnable() {
        @Override
        public void run() {
            refreshRfidStatusUi();
            statusHandler.postDelayed(this, RFID_STATUS_POLL_INTERVAL_MS);
        }
    };

    private View dotRfidStatus;
    private TextView tvRfidStatus;
    private MaterialButton btnAppUpdate;
    private boolean rfidSupported;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        ImageButton btnProfile = findViewById(R.id.btnProfile);
        MaterialButton btnWholesaleOrder = findViewById(R.id.btnWholesaleOrder);
        MaterialButton btnWarehouseTransfer = findViewById(R.id.btnWarehouseTransfer);
        MaterialButton btnRfidCounting = findViewById(R.id.btnRfidCounting);
        MaterialButton btnRfidScan = findViewById(R.id.btnRfidScan);
        dotRfidStatus = findViewById(R.id.dotRfidStatus);
        tvRfidStatus = findViewById(R.id.tvRfidStatus);
        btnAppUpdate = findViewById(R.id.btnAppUpdate);

        btnProfile.setOnClickListener(v ->
                startActivity(new Intent(this, ProfileActivity.class)));

        btnWholesaleOrder.setOnClickListener(v ->
                startActivity(new Intent(this, WholesaleOrderListActivity.class)));
        btnWarehouseTransfer.setOnClickListener(v ->
                startActivity(new Intent(this, WarehouseTransferListActivity.class)));
        btnRfidCounting.setOnClickListener(v ->
                startActivity(new Intent(this, RfidHandheldCountingStartActivity.class)));
        btnRfidScan.setOnClickListener(v ->
                startActivity(new Intent(this, RfidScanActivity.class)));
        findViewById(R.id.btnOfflineOrder).setOnClickListener(v ->
                startActivity(OfflineOrderListActivity.intent(this, false)));
        findViewById(R.id.btnOfflineSettings).setOnClickListener(v ->
                startActivity(new Intent(this, OfflineSettingsActivity.class)));

        findViewById(R.id.btnOnlineOrder).setOnClickListener(v ->
                openOnline(OfflineOrderListActivity.intent(this, true)));
        findViewById(R.id.btnOnlineTransfer).setOnClickListener(v ->
                openOnline(OfflineOrderListActivity.transferIntent(this)));
        // Ekrani henuz yok; hazir olunca openOnline(...) ile acilacak.
        findViewById(R.id.btnOnlineCounting).setOnClickListener(v -> openOnline(null));

        rfidSupported = RfidDeviceDetector.isRfidSupported(this);
        if (!rfidSupported) {
            hideRfidMenu();
            findViewById(R.id.groupOnlineMenu).setVisibility(View.VISIBLE);
        }
    }

    /**
     * Internet isteyen menu: baglanti dokunuldugu anda kontrol edilir, yoksa ekran acilmaz.
     *
     * @param screen null ise ekran henuz hazir degildir.
     */
    private void openOnline(@Nullable Intent screen) {
        if (!NetworkStatus.isOnline(this)) {
            new AlertDialog.Builder(this)
                    .setMessage(R.string.main_menu_no_network)
                    .setPositiveButton(R.string.offline_ok, null)
                    .show();
        } else if (screen == null) {
            Toast.makeText(this, R.string.main_menu_not_ready, Toast.LENGTH_SHORT).show();
        } else {
            startActivity(screen);
        }
    }

    /** Zebra: RFID ile calisan menuler ve baglanti durumu gosterilmez. */
    private void hideRfidMenu() {
        findViewById(R.id.rowRfidMenu).setVisibility(View.GONE);
        findViewById(R.id.btnRfidCounting).setVisibility(View.GONE);
        findViewById(R.id.btnRfidScan).setVisibility(View.GONE);
        findViewById(R.id.chipRfidStatus).setVisibility(View.GONE);
    }

    @Override
    protected void onStart() {
        super.onStart();
        AppUpdateButton.attach(this, btnAppUpdate);
    }

    @Override
    protected void onStop() {
        AppUpdateButton.detach(btnAppUpdate);
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // RFID terminallerinde offline menu gizlidir; denemek icin gelistirici modu acilir.
        findViewById(R.id.rowOfflineMenu).setVisibility(
                !rfidSupported || DeveloperModePreferences.isEnabled(this)
                        ? View.VISIBLE : View.GONE);
        if (!rfidSupported) {
            return;
        }
        refreshRfidStatusUi();
        maybeAutoReconnectRfid();
        statusHandler.post(statusPoller);
    }

    @Override
    protected void onPause() {
        super.onPause();
        statusHandler.removeCallbacks(statusPoller);
    }

    /**
     * Uygulama yeniden acildiginda, cikis yapip tekrar giris yapildiginda ya da bu ekrana
     * baska bir yerden geri donuldugunde RFID anahtari acik olmasina ragmen baglanti
     * kopmus olabilir (bkz. ArmineApplication - Application.onCreate() sadece process
     * basina bir kez calisir). Bu yuzden ekran her on plana geldiginde kontrol edilir.
     */
    private void maybeAutoReconnectRfid() {
        if (RfidPreferences.isRfidEnabled(this) && !RfidConnectionManager.isConnected()) {
            RfidConnectionManager.autoReconnectIfNeededAsync(result -> {
                refreshRfidStatusUi();
            });
        }
    }

    private void refreshRfidStatusUi() {
        boolean connected = RfidConnectionManager.isConnected();
        dotRfidStatus.setBackgroundResource(connected ? R.drawable.bg_dot_green : R.drawable.bg_dot_red);
        if (connected) {
            tvRfidStatus.setText(getString(R.string.main_rfid_status_connected_with_type,
                    getString(RfidConnectionManager.getReaderType() == RfidReaderType.CHAINWAY
                            ? R.string.rfid_reader_type_chainway_short
                            : R.string.rfid_reader_type_bld_short)));
        } else {
            tvRfidStatus.setText(R.string.main_rfid_status_disconnected);
        }
    }
}
