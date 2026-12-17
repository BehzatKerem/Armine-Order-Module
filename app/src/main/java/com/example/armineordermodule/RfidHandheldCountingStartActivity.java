package com.example.armineordermodule;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;

/**
 * RFID Sayim baslangic: sayim kodunu okut / gir.
 * Bu kodla cihazda kayit varsa direk acar. Yoksa kodu sunucuda dogrular (GET); sayim acik ise
 * ad / ofis / depo bilgisiyle bos bir lokal sayim olusturur, degilse sunucunun mesajini gosterir.
 */
public class RfidHandheldCountingStartActivity extends AppCompatActivity {

    private static final long AUTO_START_DELAY_MS = 450L;

    private final Handler autoStartHandler = new Handler(Looper.getMainLooper());
    private final Runnable autoStartRunnable = this::openOrCreate;

    private TextInputEditText etCountingCode;
    private TextView tvCountingError;
    private MaterialButton btnStartCounting;
    private View progressCounting;
    private boolean isVerifying = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_rfid_handheld_counting_start);

        ImageButton btnBack = findViewById(R.id.btnBack);
        etCountingCode = findViewById(R.id.etCountingCode);
        tvCountingError = findViewById(R.id.tvCountingError);
        btnStartCounting = findViewById(R.id.btnStartCounting);

        progressCounting = findViewById(R.id.progressCounting);
        progressCounting.setVisibility(View.GONE);

        btnBack.setOnClickListener(v -> finish());
        btnStartCounting.setOnClickListener(v -> openOrCreate());

        etCountingCode.setOnEditorActionListener((v, actionId, event) -> {
            boolean isDone = actionId == EditorInfo.IME_ACTION_DONE;
            boolean isEnter = event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (isDone || isEnter) {
                cancelAutoStart();
                openOrCreate();
                return true;
            }
            return false;
        });

        etCountingCode.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                cancelAutoStart();
                String code = s != null ? s.toString() : "";
                if (code.contains("\n") || code.contains("\r")) {
                    code = code.replace("\r", "").replace("\n", "").trim();
                    etCountingCode.removeTextChangedListener(this);
                    etCountingCode.setText(code);
                    etCountingCode.setSelection(code.length());
                    etCountingCode.addTextChangedListener(this);
                    if (!TextUtils.isEmpty(code)) {
                        openOrCreate();
                    }
                    return;
                }
                if (!TextUtils.isEmpty(code.trim())) {
                    autoStartHandler.postDelayed(autoStartRunnable, AUTO_START_DELAY_MS);
                }
            }
        });

        etCountingCode.requestFocus();
    }

    @Override
    protected void onDestroy() {
        cancelAutoStart();
        super.onDestroy();
    }

    private void cancelAutoStart() {
        autoStartHandler.removeCallbacks(autoStartRunnable);
    }

    private void openOrCreate() {
        cancelAutoStart();
        clearError();

        String code = etCountingCode.getText() != null
                ? etCountingCode.getText().toString().replace("\r", "").replace("\n", "").trim()
                : "";

        if (TextUtils.isEmpty(code)) {
            showError(getString(R.string.rfid_counting_code_required));
            etCountingCode.requestFocus();
            return;
        }

        if (isVerifying) {
            return;
        }

        // Bu kodla cihazda yarim kalmis sayim varsa sunucuya sormadan ac (okutulan veri kaybolmasin;
        // gonderim sirasinda sunucu kapali/gecersiz sayimi zaten reddeder).
        RfidHandheldCounting existing = RfidHandheldCountingStore.findByCode(this, code);
        if (existing != null) {
            openDetail(existing.countingCode);
            return;
        }

        String serverUrl = ServerPreferences.getServerUrl(this);
        if (TextUtils.isEmpty(serverUrl)) {
            showError(getString(R.string.server_url_required));
            return;
        }
        String token = AuthPreferences.getToken(this);
        if (TextUtils.isEmpty(token) || !AuthPreferences.hasValidSession(this)) {
            showError(getString(R.string.rfid_counting_session_required));
            return;
        }

        setVerifying(true);
        RfidHandheldCountingApiClient.fetchByCode(serverUrl, token, code,
                new RfidHandheldCountingApiClient.CallbackResult() {
                    @Override
                    public void onSuccess(RfidHandheldCounting counting) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        setVerifying(false);
                        // Sunucu kodu farkli yazimla donebilir; ayni sayim cihazda varsa onu ac.
                        RfidHandheldCounting local = RfidHandheldCountingStore.findByCode(
                                RfidHandheldCountingStartActivity.this, counting.countingCode);
                        if (local == null) {
                            RfidHandheldCountingStore.upsert(
                                    RfidHandheldCountingStartActivity.this, counting);
                            Toast.makeText(RfidHandheldCountingStartActivity.this,
                                    R.string.rfid_counting_joined, Toast.LENGTH_SHORT).show();
                        }
                        openDetail(counting.countingCode);
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        setVerifying(false);
                        showError(TextUtils.isEmpty(message)
                                ? getString(R.string.rfid_counting_fetch_failed) : message);
                        etCountingCode.requestFocus();
                        etCountingCode.selectAll();
                    }
                });
    }

    private void setVerifying(boolean verifying) {
        isVerifying = verifying;
        progressCounting.setVisibility(verifying ? View.VISIBLE : View.GONE);
        btnStartCounting.setEnabled(!verifying);
        etCountingCode.setEnabled(!verifying);
    }

    private void openDetail(String countingCode) {
        Intent intent = new Intent(this, RfidHandheldCountingDetailActivity.class);
        intent.putExtra(RfidHandheldCountingDetailActivity.EXTRA_COUNTING_CODE, countingCode);
        startActivity(intent);
        finish();
    }

    private void showError(String message) {
        tvCountingError.setText(message);
        tvCountingError.setVisibility(View.VISIBLE);
    }

    private void clearError() {
        tvCountingError.setVisibility(View.GONE);
        tvCountingError.setText("");
    }
}
