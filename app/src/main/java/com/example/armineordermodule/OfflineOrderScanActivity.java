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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Barkodla alinan siparisin 3. adimi (transferde 2. adim): okutma. Her okutma aninda veritabanina yazilir; uygulama
 * kapansa da kaybolmaz. Online sipariste urun ve stok sunucudan gelir ({@link OnlineOrderScan}). RFID okuyucu kullanilmaz ({@link RfidConnectionManager}'dan sadece
 * ses calinir).
 */
public class OfflineOrderScanActivity extends AppCompatActivity {

    private static final String EXTRA_LOCAL_ID = "extra_local_id";
    private static final String EXTRA_ONLINE = "extra_online";
    private static final String EXTRA_TRANSFER = "extra_transfer";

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
    private boolean online;
    private boolean transfer;
    /** Online okutmalar sirayla sorgulanir; veritabani thread'i agi beklemesin diye ayridir. */
    private final ExecutorService onlineScans = Executors.newSingleThreadExecutor();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    /** Sunucu yaniti beklenen okutma sayisi. */
    private int waitingScans;

    static Intent intent(Context context, OfflineOrder order) {
        return new Intent(context, OfflineOrderScanActivity.class)
                .putExtra(EXTRA_LOCAL_ID, order.localId)
                .putExtra(EXTRA_ONLINE, order.online)
                .putExtra(EXTRA_TRANSFER, order.transfer);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        localId = getIntent().getStringExtra(EXTRA_LOCAL_ID);
        if (localId == null) {
            finish();
            return;
        }
        online = getIntent().getBooleanExtra(EXTRA_ONLINE, false);
        transfer = getIntent().getBooleanExtra(EXTRA_TRANSFER, false);
        setContentView(R.layout.activity_offline_order_scan);
        etQty = findViewById(R.id.etScanQty);
        tvResult = findViewById(R.id.tvScanResult);
        tvTotal = findViewById(R.id.tvScanTotal);
        btnSave = findViewById(R.id.btnSaveOrder);
        if (online) {
            ((TextView) btnSave).setText(R.string.offline_orders_send);
        }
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
        closed.set(true);
        onlineScans.shutdownNow();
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
        if (online) {
            addOnline(barcode, qty);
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

    private void addOnline(String barcode, int qty) {
        waitingScans++;
        tvResult.setText(getString(R.string.online_scan_checking, barcode));
        tvResult.setBackgroundColor(ContextCompat.getColor(this, R.color.menu_card_stroke));
        tvResult.setTextColor(ContextCompat.getColor(this, R.color.login_title));
        onlineScans.execute(() -> {
            if (closed.get()) {
                return;
            }
            OnlineOrderScan.Outcome outcome =
                    OnlineOrderScan.add(this, localId, barcode, qty, closed);
            OfflineDao dao = OfflineDatabase.dao(this);
            OfflineOrder order = dao.getOrder(localId);
            List<OfflineOrderLine> lines = dao.getLines(localId);
            runOnUiThread(() -> {
                waitingScans--;
                if (closed.get()) {
                    return;
                }
                render(order, lines);
                if (outcome.result == OfflineDao.AddResult.ADDED) {
                    showAddResult(outcome.result, barcode, qty, lines);
                } else {
                    reject(onlineError(outcome, barcode));
                }
            });
        });
    }

    private String onlineError(OnlineOrderScan.Outcome outcome, String barcode) {
        if (outcome.result == null) {
            return getString(R.string.online_scan_not_checked, barcode, outcome.error);
        }
        if (outcome.result == OfflineDao.AddResult.STOCK_LIMIT && outcome.product != null) {
            String name = OfflineOrderLineAdapter.name(outcome.product);
            double stock = outcome.product.availableQty != null ? outcome.product.availableQty : 0;
            return stock <= 0 ? getString(R.string.online_scan_no_stock, name)
                    : getString(R.string.online_scan_stock_limit, name,
                            OfflineOrderLineAdapter.formatStock(stock), outcome.orderedQty);
        }
        return addError(outcome.result, barcode);
    }

    private void showAddResult(OfflineDao.AddResult result, String barcode, int qty,
                               List<OfflineOrderLine> lines) {
        if (result != OfflineDao.AddResult.ADDED) {
            reject(addError(result, barcode));
            return;
        }
        RfidConnectionManager.playBeep();
        tvResult.setText(getString(R.string.offline_scan_added, qty,
                OfflineOrderLineAdapter.name(lines.get(0))));
        tvResult.setBackgroundColor(ContextCompat.getColor(this, R.color.rfid_status_connected));
        tvResult.setTextColor(ContextCompat.getColor(this, R.color.white));
    }

    private String addError(OfflineDao.AddResult result, String barcode) {
        switch (result) {
            case NOT_FOUND:
                return getString(R.string.offline_scan_not_found, barcode);
            case QTY_LIMIT:
                return getString(R.string.offline_scan_qty_limit, OfflineDao.MAX_QTY);
            case LINE_LIMIT:
                return getString(R.string.offline_scan_line_limit, OfflineDao.MAX_LINES);
            case OTHER_DATABASE:
                return getString(R.string.offline_scan_other_database);
            default:
                return getString(R.string.offline_scan_locked);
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
        stepQty(etQty, delta);
    }

    private static void stepQty(EditText input, int delta) {
        int current = parseQty(input.getText().toString());
        int next = Math.max(1, Math.min(OfflineDao.MAX_QTY, current + delta));
        input.setError(null);
        input.setText(String.valueOf(next));
        input.setSelection(input.length());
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
        TextView title = findViewById(R.id.tvTitle);
        TextView warehouse = findViewById(R.id.tvScanWarehouse);
        if (transfer) {
            title.setText(R.string.menu_warehouse_transfer);
            warehouse.setText(getString(R.string.warehouse_transfer_scan_route,
                    order.warehouseLabel(), order.toWarehouseLabel()));
        } else {
            title.setText(order.customerDescription.isEmpty()
                    ? order.customerCode : order.customerDescription);
            warehouse.setText(order.warehouseLabel());
        }

        boolean editable = order.isEditable();
        findViewById(R.id.panelScanInput).setVisibility(editable ? View.VISIBLE : View.GONE);
        btnSave.setVisibility(editable ? View.VISIBLE : View.GONE);
        adapter.submitList(lines, editable, order.stockControl);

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
        if (saving || (openDialog != null && openDialog.isShowing())) {
            return; // Satira iki kez hizli dokunuldu.
        }
        View view = getLayoutInflater().inflate(R.layout.dialog_offline_qty, null);
        ((TextView) view.findViewById(R.id.tvQtyProduct))
                .setText(OfflineOrderLineAdapter.detail(line));
        EditText input = view.findViewById(R.id.etDialogQty);
        input.setText(String.valueOf(line.qty));
        view.findViewById(R.id.btnDialogQtyMinus).setOnClickListener(v -> stepQty(input, -1));
        view.findViewById(R.id.btnDialogQtyPlus).setOnClickListener(v -> stepQty(input, 1));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(OfflineOrderLineAdapter.name(line))
                .setView(view)
                .setPositiveButton(R.string.offline_ok, null)
                .setNegativeButton(R.string.offline_cancel, null)
                .create();
        openDialog = dialog;
        dialog.show();
        input.requestFocus();
        View ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        ok.setOnClickListener(v -> {
            int qty = parseQty(input.getText().toString());
            if (qty < 1) {
                input.setError(getString(R.string.offline_scan_edit_qty_invalid, OfflineDao.MAX_QTY));
                return;
            }
            if (online) {
                setOnlineQty(dialog, input, ok, line, qty);
                return;
            }
            OfflineDatabase.io().execute(() ->
                    OfflineDatabase.dao(this).setQty(localId, line.barcode, qty));
            reload();
            dialog.dismiss();
        });
        input.setOnEditorActionListener((v, actionId, event) -> ok.performClick());
    }

    /** Stok yetmezse adet degismez ve pencere acik kalir. */
    private void setOnlineQty(AlertDialog dialog, EditText input, View ok, OfflineOrderLine line,
                              int qty) {
        ok.setEnabled(false);
        onlineScans.execute(() -> {
            OnlineOrderScan.Outcome outcome =
                    OnlineOrderScan.setQty(this, localId, line.barcode, qty, closed);
            runOnUiThread(() -> {
                if (closed.get()) {
                    return;
                }
                reload();
                if (outcome.result == OfflineDao.AddResult.ADDED) {
                    dialog.dismiss();
                    return;
                }
                ok.setEnabled(true);
                String error = onlineError(outcome, line.barcode);
                reject(error);
                input.setError(error);
                input.requestFocus();
            });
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
        if (waitingScans > 0) {
            Toast.makeText(this, R.string.online_scan_wait, Toast.LENGTH_SHORT).show();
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
                    Toast.makeText(this, transfer ? R.string.transfer_saved_offline
                            : R.string.offline_scan_saved_offline, Toast.LENGTH_LONG).show();
                    finish();
                } else {
                    send();
                }
            });
        });
    }

    private void send() {
        sendingDialog.show(transfer
                ? R.string.warehouse_transfer_sending : R.string.offline_orders_sending);
        OfflineOrderSender.send(this, localId, summary -> {
            if (isDestroyed()) {
                return;
            }
            sendingDialog.dismiss();
            if (summary.sent == 1) {
                Toast.makeText(this, transfer ? R.string.transfer_sent : R.string.offline_orders_sent, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            openDialog = new AlertDialog.Builder(this)
                    .setMessage(getString(transfer
                                    ? R.string.transfer_saved_not_sent : R.string.offline_scan_saved_not_sent,
                            summary.error != null ? summary.error : ""))
                    .setCancelable(false)
                    .setPositiveButton(R.string.offline_ok, (dialog, which) -> {
                        if (online && summary.rejected) {
                            // Kesin red: siparis burada duzeltilip yeniden gonderilir.
                            saving = false;
                            btnSave.setEnabled(true);
                            reload();
                        } else {
                            finish();
                        }
                    })
                    .show();
        });
    }

    private void leave() {
        if (saving) {
            return;
        }
        closed.set(true);
        if (waitingScans > 0) {
            Toast.makeText(this, getString(R.string.online_scan_left_waiting, waitingScans),
                    Toast.LENGTH_LONG).show();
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
