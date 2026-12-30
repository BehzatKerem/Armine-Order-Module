package com.example.armineordermodule;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.armineordermodule.barcode.ZebraBarcodeScanner;
import com.example.armineordermodule.rfid.RfidConnectionManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Offline siparisin 3. adimi: barkod okutma. Her okutma aninda veritabanina yazilir; uygulama
 * kapansa da kaybolmaz. RFID okuyucu kullanilmaz ({@link RfidConnectionManager}'dan sadece
 * ses calinir).
 */
public class OfflineOrderScanActivity extends AppCompatActivity {

    private static final String EXTRA_LOCAL_ID = "extra_local_id";

    private interface TextAction {
        /** @return true ise pencere kapanir. */
        boolean onConfirm(String text);
    }

    private String localId;
    private OfflineOrderLineAdapter adapter;
    private EditText etQty;
    private TextView tvResult;
    private TextView tvTotal;
    private View btnSave;
    private SendingDialog sendingDialog;
    /** Pencere acikken okutulan barkod sessizce eklenmez; kullanici uyarilir. */
    private AlertDialog openDialog;
    private boolean saving;

    static Intent intent(Context context, String localId) {
        return new Intent(context, OfflineOrderScanActivity.class).putExtra(EXTRA_LOCAL_ID, localId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        localId = getIntent().getStringExtra(EXTRA_LOCAL_ID);
        if (localId == null) {
            finish();
            return;
        }
        setContentView(R.layout.activity_offline_order_scan);
        etQty = findViewById(R.id.etScanQty);
        tvResult = findViewById(R.id.tvScanResult);
        tvTotal = findViewById(R.id.tvScanTotal);
        btnSave = findViewById(R.id.btnSaveOrder);
        sendingDialog = new SendingDialog(this);

        adapter = new OfflineOrderLineAdapter(new OfflineOrderLineAdapter.Listener() {
            @Override
            public void onEditQty(OfflineOrderLine line) {
                showQtyDialog(line);
            }

            @Override
            public void onDelete(OfflineOrderLine line) {
                confirmDeleteLine(line);
            }
        });
        RecyclerView list = findViewById(R.id.rvOrderLines);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        findViewById(R.id.btnBack).setOnClickListener(v -> leave());
        findViewById(R.id.btnQtyMinus).setOnClickListener(v -> stepQty(-1));
        findViewById(R.id.btnQtyPlus).setOnClickListener(v -> stepQty(1));
        findViewById(R.id.btnManualBarcode).setOnClickListener(v -> showManualBarcodeDialog());
        btnSave.setOnClickListener(v -> save());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                leave();
            }
        });

        new ZebraBarcodeScanner(this, this::onBarcode);
        reload();
    }

    @Override
    protected void onDestroy() {
        if (openDialog != null) {
            openDialog.dismiss();
        }
        if (sendingDialog != null) {
            sendingDialog.dismiss();
        }
        super.onDestroy();
    }

    // --- Okutma ---

    private void onBarcode(String barcode) {
        if (saving) {
            return;
        }
        if (openDialog != null && openDialog.isShowing()) {
            reject(getString(R.string.offline_scan_dialog_open));
            return;
        }
        addBarcode(barcode);
    }

    private void addBarcode(String barcode) {
        int qty = currentQty();
        if (qty < 1) {
            reject(getString(R.string.offline_scan_qty_invalid, OfflineDao.MAX_QTY));
            return;
        }
        OfflineDatabase.io().execute(() -> {
            OfflineDao dao = OfflineDatabase.dao(this);
            OfflineDao.AddResult result = dao.addScan(localId, barcode, qty);
            OfflineOrder order = dao.getOrder(localId);
            List<OfflineOrderLine> lines = dao.getLines(localId);
            runOnUiThread(() -> {
                render(order, lines);
                showAddResult(result, barcode, qty, lines);
            });
        });
    }

    private void showAddResult(OfflineDao.AddResult result, String barcode, int qty,
                               List<OfflineOrderLine> lines) {
        switch (result) {
            case ADDED:
                RfidConnectionManager.playBeep();
                tvResult.setText(getString(R.string.offline_scan_added, qty,
                        OfflineOrderLineAdapter.name(lines.get(0))));
                tvResult.setBackgroundColor(ContextCompat.getColor(this, R.color.rfid_status_connected));
                tvResult.setTextColor(ContextCompat.getColor(this, R.color.white));
                break;
            case NOT_FOUND:
                reject(getString(R.string.offline_scan_not_found, barcode));
                break;
            case QTY_LIMIT:
                reject(getString(R.string.offline_scan_qty_limit, OfflineDao.MAX_QTY));
                break;
            case LINE_LIMIT:
                reject(getString(R.string.offline_scan_line_limit, OfflineDao.MAX_LINES));
                break;
            case OTHER_DATABASE:
                reject(getString(R.string.offline_scan_other_database));
                break;
            default:
                reject(getString(R.string.offline_scan_locked));
        }
    }

    /** Barkod eklenmedi: kirmizi bant, guclu ses ve titresim. */
    private void reject(String message) {
        RfidConnectionManager.playOutOfStockWarning();
        tvResult.setText(message);
        tvResult.setBackgroundColor(ContextCompat.getColor(this, R.color.login_error));
        tvResult.setTextColor(ContextCompat.getColor(this, R.color.white));
    }

    /** Gecersizse 0. Bos kutu sessizce 1 sayilmaz. */
    private int currentQty() {
        return parseQty(etQty.getText().toString());
    }

    private static int parseQty(String text) {
        try {
            int qty = Integer.parseInt(text.trim());
            return qty >= 1 && qty <= OfflineDao.MAX_QTY ? qty : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void stepQty(int delta) {
        int next = Math.max(1, Math.min(OfflineDao.MAX_QTY, currentQty() + delta));
        etQty.setText(String.valueOf(next));
        etQty.setSelection(etQty.length());
    }

    // --- Liste ---

    private void reload() {
        OfflineDatabase.io().execute(() -> {
            OfflineDao dao = OfflineDatabase.dao(this);
            OfflineOrder order = dao.getOrder(localId);
            List<OfflineOrderLine> lines = order != null
                    ? dao.getLines(localId) : new ArrayList<>();
            runOnUiThread(() -> render(order, lines));
        });
    }

    private void render(OfflineOrder order, List<OfflineOrderLine> lines) {
        if (order == null) {
            finish();
            return;
        }
        ((TextView) findViewById(R.id.tvTitle)).setText(order.customerDescription.isEmpty()
                ? order.customerCode : order.customerDescription);
        ((TextView) findViewById(R.id.tvScanWarehouse)).setText(
                order.warehouseDescription.isEmpty() ? order.warehouseCode : order.warehouseDescription);

        boolean editable = order.isEditable();
        findViewById(R.id.panelScanInput).setVisibility(editable ? View.VISIBLE : View.GONE);
        btnSave.setVisibility(editable ? View.VISIBLE : View.GONE);
        adapter.submitList(lines, editable);

        int total = 0;
        for (OfflineOrderLine line : lines) {
            total += line.qty;
        }
        tvTotal.setText(getString(R.string.offline_scan_total, lines.size(), total));
    }

    private void showManualBarcodeDialog() {
        showInputDialog(R.string.offline_scan_manual, R.string.offline_scan_add, "",
                InputType.TYPE_CLASS_NUMBER, text -> {
                    if (text.isEmpty()) {
                        return false;
                    }
                    addBarcode(text);
                    return true;
                });
    }

    private void showQtyDialog(OfflineOrderLine line) {
        showInputDialog(R.string.offline_scan_edit_qty, R.string.offline_ok,
                String.valueOf(line.qty), InputType.TYPE_CLASS_NUMBER, text -> {
                    int qty = parseQty(text);
                    if (qty < 1) {
                        return false;
                    }
                    OfflineDatabase.io().execute(() ->
                            OfflineDatabase.dao(this).setQty(localId, line, qty));
                    reload();
                    return true;
                });
    }

    private void showInputDialog(int title, int confirm, String value, int inputType,
                                 TextAction action) {
        EditText input = new EditText(this);
        input.setInputType(inputType);
        input.setText(value);
        input.setSelectAllOnFocus(true);
        FrameLayout container = new FrameLayout(this);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        container.setPadding(padding, padding / 2, padding, 0);
        container.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(container)
                .setPositiveButton(confirm, null)
                .setNegativeButton(R.string.offline_cancel, null)
                .create();
        openDialog = dialog;
        dialog.show();
        input.requestFocus();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (action.onConfirm(input.getText().toString().trim())) {
                dialog.dismiss();
            }
        });
    }

    private void confirmDeleteLine(OfflineOrderLine line) {
        openDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.offline_scan_delete_line)
                .setMessage(OfflineOrderLineAdapter.name(line) + "\n" + line.barcode)
                .setPositiveButton(R.string.offline_delete, (dialog, which) -> {
                    OfflineDatabase.io().execute(() ->
                            OfflineDatabase.dao(this).deleteLine(localId, line.id));
                    reload();
                })
                .setNegativeButton(R.string.offline_cancel, null)
                .show();
    }

    // --- Kaydet / cik ---

    /** Once cihaza yazar, internet varsa hemen gonderir. */
    private void save() {
        if (saving) {
            return;
        }
        saving = true;
        btnSave.setEnabled(false);
        OfflineDatabase.io().execute(() -> {
            boolean saved = OfflineDatabase.dao(this).markPending(localId) > 0;
            runOnUiThread(() -> {
                if (!saved) {
                    saving = false;
                    btnSave.setEnabled(true);
                    Toast.makeText(this, R.string.offline_scan_empty, Toast.LENGTH_LONG).show();
                } else if (!NetworkStatus.isOnline(this)) {
                    Toast.makeText(this, R.string.offline_scan_saved_offline, Toast.LENGTH_LONG).show();
                    finish();
                } else {
                    send();
                }
            });
        });
    }

    private void send() {
        sendingDialog.show(R.string.offline_orders_sending);
        OfflineOrderSender.send(this, localId, summary -> {
            if (isDestroyed()) {
                return;
            }
            sendingDialog.dismiss();
            if (summary.sent == 1) {
                Toast.makeText(this, R.string.offline_orders_sent, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            openDialog = new AlertDialog.Builder(this)
                    .setMessage(getString(R.string.offline_scan_saved_not_sent,
                            summary.error != null ? summary.error : ""))
                    .setCancelable(false)
                    .setPositiveButton(R.string.offline_ok, (dialog, which) -> finish())
                    .show();
        });
    }

    private void leave() {
        if (saving) {
            return;
        }
        OfflineDatabase.io().execute(() -> {
            OfflineDao dao = OfflineDatabase.dao(this);
            dao.deleteOrderIfEmptyDraft(localId);
            OfflineOrder order = dao.getOrder(localId);
            boolean draft = order != null && OfflineOrder.STATUS_DRAFT.equals(order.status);
            runOnUiThread(() -> {
                if (draft) {
                    Toast.makeText(this, R.string.offline_scan_draft_saved, Toast.LENGTH_SHORT).show();
                }
                finish();
            });
        });
    }
}
