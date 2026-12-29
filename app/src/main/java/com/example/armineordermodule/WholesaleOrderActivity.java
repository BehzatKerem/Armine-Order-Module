package com.example.armineordermodule;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.armineordermodule.rfid.RfidConnectionManager;
import com.example.armineordermodule.rfid.RfidTriggerController;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.textfield.TextInputEditText;

import android.content.Intent;

import androidx.activity.OnBackPressedCallback;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;


/**
 * Toptan siparis urun okutma ekrani (akisin 3. adimi).
 * Depo + aciklama onceki adimda ({@link WholesaleOrderSetupActivity}) secilir.
 *
 * Siparis EPC olarak tutulur ve gonderilir (her satir = tek EPC). Ekranda ise depo
 * transferindeki gibi EPC'ler barkoda (ilk 13 hane) gore gruplanip urun adi + adet olarak
 * gosterilir. Her yeni barkod icin secilen depodaki urun bilgisi bir kez sorgulanir
 * (FrogMobileHandheldWholesaleOrder/GetProductByBarcode); ayni barkodun sonraki okumalari sadece adedi arttirir.
 * Stoksuz urunler burada listeden cikarilmaz; stok kontrolu ozet ekranindadir.
 */
public class WholesaleOrderActivity extends AppCompatActivity {

    public static final String EXTRA_CUSTOMER = "extra_customer";
    public static final String EXTRA_ORDER_LOCAL_ID = "extra_order_local_id";
    public static final String EXTRA_OFFICE_CODE = "extra_office_code";
    public static final String EXTRA_WAREHOUSE_CODE = "extra_warehouse_code";
    public static final String EXTRA_WAREHOUSE_DESCRIPTION = "extra_warehouse_description";
    public static final String EXTRA_DESCRIPTION = "extra_description";
    /** Kurulum ekranindaki Stok Kontrolu secimi (boolean, varsayilan acik). */
    public static final String EXTRA_STOCK_CONTROL = "extra_stock_control";

    private RfidTriggerController rfidTrigger;
    /** Ayni anda coklu cakisan etiket icin tek uyari penceresi. */
    private static final long DUPLICATE_WARNING_THROTTLE_MS = 2500L;

    /** Liste en fazla bu aralikla yeniden cizilir (docs/chainway-rfid.md: 200-500 ms). */
    private static final long RENDER_INTERVAL_MS = 300L;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean renderScheduled = new AtomicBoolean(false);
    private final AtomicBoolean newTagsSinceRender = new AtomicBoolean(false);
    private long lastRenderAtMs;
    private final Runnable renderRunnable = this::runScheduledRender;

    private WholesaleOrder order;
    private WarehouseTransferProductAdapter lineAdapter;
    private RecyclerView rvOrderLines;

    /** Barkod -> urun sorgu durumu. Sadece ana thread'de okunur/yazilir. */
    private final Map<String, ProductLookup> lookups = new HashMap<>();

    private static final class ProductLookup {
        WarehouseTransferProductAdapter.LookupState state;
        WarehouseProductInfo product;
        String errorMessage;

        ProductLookup(WarehouseTransferProductAdapter.LookupState state) {
            this.state = state;
        }
    }

    private TextView tvOrderCustomerName;
    private View dotRfidStatus;
    private TextView tvScanHint;
    private TextView tvLinesSummary;
    private TextView tvLinesEmptyHint;
    private TextView tvOrderError;
    private TextView tvTotalTagCount;
    private FloatingActionButton fabOrderActions;
    private View rowCancelBarcode;

    private final Object scanLock = new Object();
    /** Siparise kabul edilmis tum EPC'ler (tekrar okunamaz; silinince serbest kalir). */
    private final Set<String> acceptedEpcs = new HashSet<>();
    private boolean isScanning = false;
    private boolean fabExpanded = false;
    private long lastDuplicateWarningAtMs = 0L;

    /** Iptal Barkod diyaloğu açıkken RFID okuması ana listeye eklemek yerine pending'e gider. */
    private boolean cancelScanMode = false;
    private AlertDialog cancelScanDialog;
    private TextView tvCancelEpcStatus;
    private TextView tvCancelEpcEmpty;
    private WarehouseTransferProductAdapter cancelEpcAdapter;
    private final LinkedHashSet<String> pendingCancelEpcs = new LinkedHashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_wholesale_order);
        rfidTrigger = createRfidTrigger();

        if (!loadOrFail()) {
            finish();
            return;
        }

        bindViews();
        renderOrder();
        updateRfidUi();
        updateTotalTagCountUi();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                requestLeaveScanScreen();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateRfidUi();
        if (retryFailedLookups()) {
            renderLines();
        }
        if (RfidPreferences.isRfidEnabled(this) && !RfidConnectionManager.isConnected()) {
            RfidConnectionManager.autoReconnectIfNeededAsync(result -> {
                updateRfidUi();
            });
        }
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(renderRunnable);
        dismissCancelScanDialog(false);
        if (isScanning) {
            RfidConnectionManager.stopInventoryAsync(null);
        }
        super.onDestroy();
    }

    // --- Fiziksel tetik (cihaza gore davranis RfidTriggerController icinde) ---
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        return rfidTrigger.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        return rfidTrigger.onKeyUp(keyCode, event) || super.onKeyUp(keyCode, event);
    }

    private RfidTriggerController createRfidTrigger() {
        return new RfidTriggerController(this, new RfidTriggerController.Host() {
            @Override
            public boolean isScanning() {
                return isScanning;
            }

            @Override
            public void startScanning() {
                WholesaleOrderActivity.this.startScanning();
            }

            @Override
            public void stopScanning() {
                WholesaleOrderActivity.this.stopScanning();
            }

            @Override
            public boolean isScanLatched() {
                // Iptal Barkod diyalogunda da tetik ana ekrandaki gibi calisir.
                return false;
            }
        });
    }

    private boolean loadOrFail() {
        String existingId = getIntent() != null ? getIntent().getStringExtra(EXTRA_ORDER_LOCAL_ID) : null;
        if (!TextUtils.isEmpty(existingId)) {
            order = WholesaleOrderStore.findById(this, existingId);
            if (order == null) {
                return false;
            }
            if (order.isTransferred()) {
                Toast.makeText(this, R.string.wholesale_order_sent_locked, Toast.LENGTH_LONG).show();
                return false;
            }
            normalizeOrderLinesToEpcs();
            restoreAcceptedEpcsFromOrder();
            return true;
        }

        Object customerExtra = getIntent() != null ? getIntent().getSerializableExtra(EXTRA_CUSTOMER) : null;
        if (!(customerExtra instanceof CustomerItem)) {
            return false;
        }
        CustomerItem customer = (CustomerItem) customerExtra;

        String officeCode = getIntent().getStringExtra(EXTRA_OFFICE_CODE);
        String warehouseCode = getIntent().getStringExtra(EXTRA_WAREHOUSE_CODE);
        String warehouseDescription = getIntent().getStringExtra(EXTRA_WAREHOUSE_DESCRIPTION);
        String description = getIntent().getStringExtra(EXTRA_DESCRIPTION);
        if (TextUtils.isEmpty(officeCode) || TextUtils.isEmpty(warehouseCode)) {
            return false;
        }

        order = WholesaleOrder.createNew();
        order.customerCode = customer.currAccCode;
        order.customerDescription = customer.displayName();
        order.companyCode = AuthPreferences.getCompanyCode(this);
        order.orderDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date());
        order.officeCode = officeCode;
        order.warehouseCode = warehouseCode;
        order.warehouseDescription = warehouseDescription != null ? warehouseDescription : "";
        order.description = description != null ? description : "";
        order.stockControlEnabled = getIntent().getBooleanExtra(EXTRA_STOCK_CONTROL, true);
        return true;
    }

    /**
     * Eski barkod+miktar satırlarını ham EPC satırlarına açar (geriye uyumluluk).
     * Her satir = tek EPC; {@code line.barcode} alaninda ham EPC tutulur.
     */
    private void normalizeOrderLinesToEpcs() {
        if (order == null || order.lines.isEmpty()) {
            return;
        }
        ArrayList<WholesaleOrderLine> expanded = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (WholesaleOrderLine line : order.lines) {
            if (line.epcs != null && !line.epcs.isEmpty()) {
                for (String epcRaw : line.epcs) {
                    String epc = epcRaw != null ? epcRaw.trim() : "";
                    if (TextUtils.isEmpty(epc) || !seen.add(epc)) {
                        continue;
                    }
                    WholesaleOrderLine created = new WholesaleOrderLine(epc, 1);
                    created.epcs.add(epc);
                    expanded.add(created);
                }
            } else if (!TextUtils.isEmpty(line.barcode) && seen.add(line.barcode.trim())) {
                String epc = line.barcode.trim();
                WholesaleOrderLine created = new WholesaleOrderLine(epc, 1);
                created.epcs.add(epc);
                expanded.add(created);
            }
        }
        order.lines.clear();
        order.lines.addAll(expanded);
    }

    private void restoreAcceptedEpcsFromOrder() {
        synchronized (scanLock) {
            acceptedEpcs.clear();
            for (WholesaleOrderLine line : order.lines) {
                String epc = !TextUtils.isEmpty(line.barcode) ? line.barcode.trim() : "";
                if (!TextUtils.isEmpty(epc)) {
                    acceptedEpcs.add(epc);
                }
                for (String stored : line.epcs) {
                    if (!TextUtils.isEmpty(stored)) {
                        acceptedEpcs.add(stored.trim());
                    }
                }
            }
        }
    }

    private void bindViews() {
        ImageButton btnBack = findViewById(R.id.btnBack);
        tvOrderCustomerName = findViewById(R.id.tvOrderCustomerName);
        dotRfidStatus = findViewById(R.id.dotRfidStatus);
        tvScanHint = findViewById(R.id.tvScanHint);
        tvLinesSummary = findViewById(R.id.tvLinesSummary);
        MaterialButton btnAddManualLine = findViewById(R.id.btnAddManualLine);
        tvOrderError = findViewById(R.id.tvOrderError);
        tvLinesEmptyHint = findViewById(R.id.tvLinesEmptyHint);
        tvTotalTagCount = findViewById(R.id.tvTotalTagCount);
        rvOrderLines = findViewById(R.id.rvOrderLines);
        fabOrderActions = findViewById(R.id.fabOrderActions);
        rowCancelBarcode = findViewById(R.id.rowCancelBarcode);
        FloatingActionButton fabCancelBarcode = findViewById(R.id.fabCancelBarcode);
        MaterialButton btnGoToSummary = findViewById(R.id.btnGoToSummary);

        lineAdapter = new WarehouseTransferProductAdapter();
        lineAdapter.setShowStock(order.stockControlEnabled);
        rvOrderLines.setLayoutManager(new LinearLayoutManager(this));
        rvOrderLines.setAdapter(lineAdapter);
        lineAdapter.setListener(new WarehouseTransferProductAdapter.Listener() {
            @Override
            public void onDeleteClick(WarehouseTransferProductAdapter.Row row) {
                // Satirdaki cop kutusu, FAB menusundeki "Iptal Barkod" ile ayni modali acar.
                openCancelBarcodeFromLine();
            }

            @Override
            public void onRetryClick(WarehouseTransferProductAdapter.Row row) {
                if (row.barcode != null) {
                    requestLookup(row.barcode);
                    renderLines();
                }
            }
        });

        btnBack.setOnClickListener(v -> requestLeaveScanScreen());
        btnAddManualLine.setOnClickListener(v -> showAddManualLineDialog());
        fabOrderActions.setOnClickListener(v -> setFabMenuExpanded(!fabExpanded));
        fabCancelBarcode.setOnClickListener(v -> {
            setFabMenuExpanded(false);
            showCancelBarcodeDialog();
        });
        btnGoToSummary.setOnClickListener(v -> goToSummary());
    }

    private void renderOrder() {
        tvOrderCustomerName.setText(TextUtils.isEmpty(order.customerDescription)
                ? order.customerCode : order.customerDescription);
        renderLines();
    }

    // --- RFID tarama (yalnizca fiziksel tetik) ---

    private void startScanning() {
        RfidConnectionManager.startInventoryAsync(
                tag -> {
                    if (cancelScanMode) {
                        handleCancelScanTag(tag.getEpcId());
                        return;
                    }
                    handleLiveTagRead(tag.getEpcId());
                },
                started -> {
                    if (started) {
                        isScanning = true;
                    } else if (cancelScanMode) {
                        showCancelScanStatus(getString(R.string.rfid_start_failed));
                    } else {
                        showError(getString(R.string.rfid_start_failed));
                    }
                });
    }

    /**
     * Okunan her yeni EPC aninda listeye yansir (parse / miktar yok).
     * Okuyucu thread'inden cagrilir. Donus degeri kullanilmiyor (eski SDK ses bayragi).
     */
    private boolean handleLiveTagRead(String epc) {
        if (cancelScanMode) {
            return false;
        }
        if (TextUtils.isEmpty(epc)) {
            return false;
        }
        final String normalized = epc.trim();
        if (normalized.isEmpty()) {
            return false;
        }

        synchronized (scanLock) {
            if (cancelScanMode || acceptedEpcs.contains(normalized)) {
                return false;
            }
        }

        WholesaleOrder otherOrder = WholesaleOrderStore.findOtherOrderContainingEpc(
                this, normalized, order != null ? order.localId : null);
        if (otherOrder != null) {
            warnEpcAlreadyInOtherOrder(otherOrder);
            return false;
        }

        synchronized (scanLock) {
            if (acceptedEpcs.contains(normalized)) {
                return false;
            }
            acceptedEpcs.add(normalized);
        }

        runOnUiThread(() -> {
            if (cancelScanMode) {
                synchronized (scanLock) {
                    acceptedEpcs.remove(normalized);
                }
                return;
            }
            RfidConnectionManager.playBeep();
            addEpcLine(normalized);
            // Ekran her etikette degil, RENDER_INTERVAL_MS'de bir toplu cizilir.
            newTagsSinceRender.set(true);
            scheduleRender();
        });
        return false;
    }

    /**
     * Ana thread. Bekleyen cizim varsa yenisi eklenmez; son cizimden RENDER_INTERVAL_MS
     * gecmisse hemen, gecmemisse kalan sure sonunda cizilir.
     */
    private void scheduleRender() {
        if (!renderScheduled.compareAndSet(false, true)) {
            return;
        }
        long wait = lastRenderAtMs + RENDER_INTERVAL_MS - SystemClock.uptimeMillis();
        mainHandler.postDelayed(renderRunnable, Math.max(0L, wait));
    }

    private void runScheduledRender() {
        renderScheduled.set(false);
        boolean newTags = newTagsSinceRender.getAndSet(false);
        if (isFinishing() || isDestroyed()) {
            return;
        }
        renderLines();
        if (newTags) {
            rvOrderLines.scrollToPosition(0);
            clearError();
        }
    }

    // --- Urun sorgusu (ana thread) ---

    /** Listede olup sorgusu hic baslatilmamis barkodlar icin sorgu acar. Actiysa true. */
    private boolean ensureLookups(Set<String> barcodes) {
        boolean started = false;
        for (String barcode : barcodes) {
            if (!lookups.containsKey(barcode)) {
                requestLookup(barcode);
                started = true;
            }
        }
        return started;
    }

    /** Hata almis sorgulari tekrar baslatir. Tekrar baslatilan varsa true. */
    private boolean retryFailedLookups() {
        List<String> failed = new ArrayList<>();
        for (Map.Entry<String, ProductLookup> entry : lookups.entrySet()) {
            if (entry.getValue().state == WarehouseTransferProductAdapter.LookupState.ERROR) {
                failed.add(entry.getKey());
            }
        }
        for (String barcode : failed) {
            requestLookup(barcode);
        }
        return !failed.isEmpty();
    }

    /** Barkod basina tek istek: sorgu yukleniyor ya da yuklendiyse tekrar istenmez. */
    private void requestLookup(String barcode) {
        ProductLookup existing = lookups.get(barcode);
        if (existing != null && existing.state != WarehouseTransferProductAdapter.LookupState.ERROR) {
            return;
        }
        ProductLookup lookup = new ProductLookup(WarehouseTransferProductAdapter.LookupState.LOADING);
        lookups.put(barcode, lookup);

        String serverUrl = ServerPreferences.getServerUrl(this);
        String token = AuthPreferences.getToken(this);
        String databaseName = AuthPreferences.getDefaultDatabase(this);
        if (TextUtils.isEmpty(serverUrl)) {
            failLookup(lookup, getString(R.string.server_url_missing));
            return;
        }
        if (TextUtils.isEmpty(token) || !AuthPreferences.hasValidSession(this)) {
            failLookup(lookup, getString(R.string.warehouses_session_required));
            return;
        }
        if (TextUtils.isEmpty(databaseName)) {
            failLookup(lookup, getString(R.string.warehouses_database_missing));
            return;
        }

        // Urun adi ve stok, siparisin cikacagi depoda sorgulanir.
        WarehouseProductApiClient.getProductByBarcodeForOrder(serverUrl, token, databaseName, barcode,
                order.officeCode, order.warehouseCode, new WarehouseProductApiClient.Callback() {
                    @Override
                    public void onSuccess(WarehouseProductInfo product) {
                        if (isDestroyed() || lookups.get(barcode) != lookup) {
                            return;
                        }
                        lookup.state = WarehouseTransferProductAdapter.LookupState.LOADED;
                        lookup.product = product;
                        lookup.errorMessage = null;
                        scheduleRender();
                    }

                    @Override
                    public void onError(String message) {
                        if (isDestroyed() || lookups.get(barcode) != lookup) {
                            return;
                        }
                        failLookup(lookup, message);
                        scheduleRender();
                    }
                });
    }

    private static void failLookup(ProductLookup lookup, String message) {
        lookup.state = WarehouseTransferProductAdapter.LookupState.ERROR;
        lookup.product = null;
        lookup.errorMessage = message;
    }

    /**
     * EPC listesini barkoda gore satirlara cevirir. Siparis satirlari okunma sirasiyla
     * tutuldugu icin tersten gezilir: en son okunan urun ustte. Urun barkodu icermeyen
     * etiketler en altta tek "Tanimsiz etiket" satirinda toplanir ve sorgulanmaz.
     */
    private List<WarehouseTransferProductAdapter.Row> buildRows(List<String> epcList) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int undefinedCount = 0;
        for (int i = epcList.size() - 1; i >= 0; i--) {
            String barcode = EpcBarcodeGrouping.extractBarcode(epcList.get(i));
            if (barcode == null) {
                undefinedCount++;
                continue;
            }
            Integer current = counts.get(barcode);
            counts.put(barcode, current == null ? 1 : current + 1);
        }
        List<WarehouseTransferProductAdapter.Row> rows = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            ProductLookup lookup = lookups.get(entry.getKey());
            WarehouseTransferProductAdapter.LookupState state = lookup != null
                    ? lookup.state
                    : WarehouseTransferProductAdapter.LookupState.LOADING;
            rows.add(new WarehouseTransferProductAdapter.Row(entry.getKey(), entry.getValue(), state,
                    lookup != null ? lookup.product : null,
                    lookup != null ? lookup.errorMessage : null));
        }
        if (undefinedCount > 0) {
            rows.add(new WarehouseTransferProductAdapter.Row(null, undefinedCount,
                    WarehouseTransferProductAdapter.LookupState.UNDEFINED, null, null));
        }
        return rows;
    }

    /** Siparis satirlarindaki EPC'ler, okunma sirasiyla (her satir = tek EPC). */
    private List<String> orderEpcs() {
        List<String> list = new ArrayList<>(order.lines.size());
        for (WholesaleOrderLine line : order.lines) {
            if (!TextUtils.isEmpty(line.barcode)) {
                list.add(line.barcode);
            }
        }
        return list;
    }

    /**
     * Etiketin kayitli oldugu siparisi anlatan uyari. Siparis baska bir kullaniciya aitse
     * o siparisin musterisi gosterilmez.
     */
    private String otherOrderEpcMessage(WholesaleOrder otherOrder) {
        if (!WholesaleOrderStore.isOwnedByCurrentUser(this, otherOrder)) {
            return getString(R.string.wholesale_order_epc_in_other_user_order);
        }
        String customer = !TextUtils.isEmpty(otherOrder.customerDescription)
                ? otherOrder.customerDescription
                : otherOrder.customerCode;
        if (TextUtils.isEmpty(customer)) {
            customer = "-";
        }
        return getString(R.string.wholesale_order_epc_in_other_order, customer);
    }

    private void warnEpcAlreadyInOtherOrder(WholesaleOrder otherOrder) {
        long now = System.currentTimeMillis();
        boolean shouldAlert;
        synchronized (scanLock) {
            shouldAlert = (now - lastDuplicateWarningAtMs) >= DUPLICATE_WARNING_THROTTLE_MS;
            if (shouldAlert) {
                lastDuplicateWarningAtMs = now;
            }
        }
        if (!shouldAlert) {
            return;
        }

        RfidConnectionManager.playDuplicateWarning();

        final String message = otherOrderEpcMessage(otherOrder);
        runOnUiThread(() -> {
            showError(message);
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        });
    }

    private void stopScanning() {
        RfidConnectionManager.stopInventoryAsync(() -> {
            isScanning = false;
            runOnUiThread(() -> tvScanHint.setText(R.string.wholesale_order_scan_hint));
        });
    }

    private void addEpcLine(String epc) {
        if (TextUtils.isEmpty(epc) || order == null) {
            return;
        }
        for (WholesaleOrderLine line : order.lines) {
            if (epc.equals(line.barcode)) {
                return;
            }
        }
        WholesaleOrderLine created = new WholesaleOrderLine(epc, 1);
        created.epcs.add(epc);
        order.lines.add(created);
    }

    private void removeEpcLine(String epc) {
        if (TextUtils.isEmpty(epc) || order == null) {
            return;
        }
        for (int i = 0; i < order.lines.size(); i++) {
            WholesaleOrderLine line = order.lines.get(i);
            if (epc.equals(line.barcode) || line.epcs.contains(epc)) {
                order.lines.remove(i);
                return;
            }
        }
    }

    private void showAddManualLineDialog() {
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_add_order_line, null);
        TextInputEditText etEpc = dialogView.findViewById(R.id.etManualEpc);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.wholesale_order_add_manual_line)
                .setView(dialogView)
                .setPositiveButton(R.string.wholesale_order_manual_add_confirm, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();

        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String epc = etEpc.getText() != null ? etEpc.getText().toString().trim() : "";
                if (TextUtils.isEmpty(epc)) {
                    etEpc.setError(getString(R.string.wholesale_order_manual_epc_empty));
                    etEpc.requestFocus();
                    return;
                }

                boolean alreadyInThisOrder;
                synchronized (scanLock) {
                    alreadyInThisOrder = acceptedEpcs.contains(epc);
                }
                if (alreadyInThisOrder) {
                    RfidConnectionManager.playDuplicateWarning();
                    showError(getString(R.string.wholesale_order_manual_epc_duplicate));
                    Toast.makeText(this, R.string.wholesale_order_manual_epc_duplicate, Toast.LENGTH_LONG).show();
                    etEpc.setError(getString(R.string.wholesale_order_manual_epc_duplicate));
                    etEpc.requestFocus();
                    etEpc.selectAll();
                    return;
                }

                WholesaleOrder otherOrder = WholesaleOrderStore.findOtherOrderContainingEpc(
                        this, epc, order != null ? order.localId : null);
                if (otherOrder != null) {
                    warnEpcAlreadyInOtherOrder(otherOrder);
                    etEpc.setError(otherOrderEpcMessage(otherOrder));
                    etEpc.requestFocus();
                    etEpc.selectAll();
                    return;
                }

                synchronized (scanLock) {
                    acceptedEpcs.add(epc);
                }

                addEpcLine(epc);
                renderLines();
                updateTotalTagCountUi();
                clearError();
                dialog.dismiss();
            });
        });

        dialog.show();
        etEpc.requestFocus();
    }

    // --- Iptal Barkod (RFID sayim ile ayni mantik) ---

    private boolean handleCancelScanTag(String epc) {
        runOnUiThread(() -> addToPendingCancelList(epc));
        return false;
    }

    private void addToPendingCancelList(String epcRaw) {
        if (!cancelScanMode) {
            return;
        }
        String epc = epcRaw != null ? epcRaw.trim() : "";
        if (TextUtils.isEmpty(epc)) {
            return;
        }

        if (pendingCancelEpcs.contains(epc)) {
            return;
        }

        boolean inMainList;
        synchronized (scanLock) {
            inMainList = acceptedEpcs.contains(epc);
        }
        if (!inMainList) {
            for (WholesaleOrderLine line : order.lines) {
                if (epc.equals(line.barcode) || line.epcs.contains(epc)) {
                    inMainList = true;
                    break;
                }
            }
        }
        if (!inMainList) {
            showCancelScanStatus(getString(R.string.wholesale_order_delete_not_found));
            return;
        }

        pendingCancelEpcs.add(epc);
        renderCancelList();
        clearCancelScanStatus();
        RfidConnectionManager.playBeep();
    }

    /** Satir sonundaki cop kutusu: hangi satir olursa olsun ayni Iptal Barkod modali. */
    private void openCancelBarcodeFromLine() {
        if (fabExpanded) {
            setFabMenuExpanded(false);
        }
        showCancelBarcodeDialog();
    }

    private void showCancelBarcodeDialog() {
        if (cancelScanDialog != null && cancelScanDialog.isShowing()) {
            return;
        }
        cancelScanMode = true;
        pendingCancelEpcs.clear();
        if (isScanning) {
            RfidConnectionManager.stopInventoryAsync(() -> {
                isScanning = false;
                openCancelScanDialog();
            });
            return;
        }
        openCancelScanDialog();
    }

    private void openCancelScanDialog() {
        cancelScanMode = true;
        pendingCancelEpcs.clear();

        View dialogView = getLayoutInflater().inflate(R.layout.dialog_wholesale_order_cancel_epc, null);
        tvCancelEpcStatus = dialogView.findViewById(R.id.tvCancelEpcStatus);
        tvCancelEpcEmpty = dialogView.findViewById(R.id.tvCancelEpcEmpty);
        RecyclerView rvCancelEpcs = dialogView.findViewById(R.id.rvCancelEpcs);

        cancelEpcAdapter = new WarehouseTransferProductAdapter();
        cancelEpcAdapter.setShowStock(order.stockControlEnabled);
        cancelEpcAdapter.setSelectionListener((row, selected) -> clearCancelScanStatus());
        rvCancelEpcs.setLayoutManager(new LinearLayoutManager(this));
        rvCancelEpcs.setAdapter(cancelEpcAdapter);
        renderCancelList();

        cancelScanDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.wholesale_order_cancel_barcode)
                .setView(dialogView)
                .setPositiveButton(R.string.wholesale_order_cancel_barcode_confirm, null)
                .setNegativeButton(R.string.wholesale_order_cancel_barcode_back,
                        (dialog, which) -> dismissCancelScanDialog(true))
                .setOnCancelListener(dialog -> dismissCancelScanDialog(true))
                .setCancelable(true)
                .create();
        cancelScanDialog.setCanceledOnTouchOutside(false);
        // Depo transferindeki gibi: diyalog acikken tus olaylari Activity'ye degil diyalog
        // penceresine gelir. BLD'de tetik KeyEvent oldugu icin buradan tetik denetleyicisine
        // aktarilir. Okuma diyalog acilinca kendiliginden baslamaz; sadece tetikle baslar.
        cancelScanDialog.setOnKeyListener((dialog, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                return rfidTrigger.onKeyDown(keyCode, event);
            }
            if (event.getAction() == KeyEvent.ACTION_UP) {
                return rfidTrigger.onKeyUp(keyCode, event);
            }
            return false;
        });
        cancelScanDialog.setOnShowListener(dialog ->
                cancelScanDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                        v -> confirmCancelDeletes()));
        cancelScanDialog.show();
    }

    private void confirmCancelDeletes() {
        if (!cancelScanMode || cancelEpcAdapter == null) {
            return;
        }
        if (pendingCancelEpcs.isEmpty()) {
            showCancelScanStatus(getString(R.string.wholesale_order_cancel_barcode_delete_empty));
            return;
        }

        // Tiki kaldirilan urunler ana listede kalir. Tanimsiz etiketler tek satirdir (barkod null).
        List<String> selectedEpcs = new ArrayList<>();
        for (String epc : pendingCancelEpcs) {
            if (cancelEpcAdapter.isSelected(EpcBarcodeGrouping.extractBarcode(epc))) {
                selectedEpcs.add(epc);
            }
        }
        if (selectedEpcs.isEmpty()) {
            showCancelScanStatus(getString(R.string.wholesale_order_cancel_barcode_none_selected));
            return;
        }

        int removedCount = 0;
        synchronized (scanLock) {
            for (String epc : selectedEpcs) {
                if (acceptedEpcs.remove(epc)) {
                    removeEpcLine(epc);
                    removedCount++;
                } else {
                    // accepted set'te yoksa yine satirdan dusurmeyi dene
                    int before = order.lines.size();
                    removeEpcLine(epc);
                    if (order.lines.size() < before) {
                        removedCount++;
                    }
                }
            }
        }

        if (removedCount <= 0) {
            showCancelScanStatus(getString(R.string.wholesale_order_delete_not_found));
            return;
        }

        pendingCancelEpcs.clear();
        renderLines();
        updateTotalTagCountUi();
        Toast.makeText(this,
                getString(R.string.wholesale_order_delete_success) + " (" + removedCount + ")",
                Toast.LENGTH_SHORT).show();

        if (isScanning) {
            RfidConnectionManager.stopInventoryAsync(() -> {
                isScanning = false;
                dismissCancelScanDialog(false);
            });
        } else {
            dismissCancelScanDialog(false);
        }
    }

    private void renderCancelList() {
        if (cancelEpcAdapter == null) {
            return;
        }
        cancelEpcAdapter.submitList(buildRows(new ArrayList<>(pendingCancelEpcs)));
        if (tvCancelEpcEmpty != null) {
            tvCancelEpcEmpty.setVisibility(pendingCancelEpcs.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void dismissCancelScanDialog(boolean cancelled) {
        cancelScanMode = false;
        pendingCancelEpcs.clear();
        tvCancelEpcStatus = null;
        tvCancelEpcEmpty = null;
        cancelEpcAdapter = null;
        if (cancelScanDialog != null) {
            if (cancelScanDialog.isShowing()) {
                cancelScanDialog.dismiss();
            }
            cancelScanDialog = null;
        }
        if (isScanning) {
            RfidConnectionManager.stopInventoryAsync(() -> {
                isScanning = false;
            });
        }
        if (cancelled) {
            Toast.makeText(this, R.string.wholesale_order_delete_cancelled, Toast.LENGTH_SHORT).show();
        }
    }

    private void showCancelScanStatus(String message) {
        if (tvCancelEpcStatus == null) {
            return;
        }
        tvCancelEpcStatus.setText(message);
        tvCancelEpcStatus.setVisibility(View.VISIBLE);
    }

    private void clearCancelScanStatus() {
        if (tvCancelEpcStatus != null) {
            tvCancelEpcStatus.setVisibility(View.GONE);
            tvCancelEpcStatus.setText("");
        }
    }

    /** Kaydetmeden once her satirin EPC listesini kimlikle senkronlar. */
    private void syncEpcsIntoOrderLines() {
        for (WholesaleOrderLine line : order.lines) {
            line.epcs.clear();
            if (!TextUtils.isEmpty(line.barcode)) {
                line.epcs.add(line.barcode);
            }
            line.qty = 1;
        }
    }

    /** Ana thread. Okuma sirasinda dogrudan degil {@link #scheduleRender} uzerinden cagrilir. */
    private void renderLines() {
        lastRenderAtMs = SystemClock.uptimeMillis();
        List<String> epcList = orderEpcs();
        List<WarehouseTransferProductAdapter.Row> rows = buildRows(epcList);
        Set<String> barcodes = new LinkedHashSet<>();
        for (WarehouseTransferProductAdapter.Row row : rows) {
            if (row.barcode != null) {
                barcodes.add(row.barcode);
            }
        }
        // Yeni sorgu baslatildiysa satir durumu degismis olabilir (ör. oturum yok -> hata); tazele.
        if (ensureLookups(barcodes)) {
            rows = buildRows(epcList);
        }
        lineAdapter.submitList(rows);
        tvLinesEmptyHint.setVisibility(order.lines.isEmpty() ? View.VISIBLE : View.GONE);
        tvLinesSummary.setText(getString(R.string.wholesale_order_lines_summary, rows.size()));
        updateTotalTagCountUi();
        if (cancelScanMode) {
            // Iptal modalindaki satirlar da urun adini gostersin.
            renderCancelList();
        }
    }

    private void updateTotalTagCountUi() {
        int total;
        synchronized (scanLock) {
            total = acceptedEpcs.size();
        }
        int display = Math.max(total, order != null ? order.totalLineCount() : 0);
        tvTotalTagCount.setText(getString(R.string.wholesale_order_total_tags_footer, display));
    }

    private void updateRfidUi() {
        boolean connected = RfidConnectionManager.isConnected();
        dotRfidStatus.setBackgroundResource(connected ? R.drawable.bg_dot_green : R.drawable.bg_dot_red);
        dotRfidStatus.setContentDescription(getString(
                connected ? R.string.main_rfid_status_connected : R.string.main_rfid_status_disconnected));
    }

    // --- FAB (Iptal Barkod) ---

    private void setFabMenuExpanded(boolean expanded) {
        fabExpanded = expanded;
        fabOrderActions.animate().rotation(expanded ? 45f : 0f).setDuration(150).start();
        animateFabRow(rowCancelBarcode, expanded);
    }

    private void animateFabRow(View row, boolean expanded) {
        if (expanded) {
            row.setVisibility(View.VISIBLE);
            row.setAlpha(0f);
            row.setTranslationY(24f);
            row.animate().alpha(1f).translationY(0f).setDuration(150).start();
        } else {
            row.animate().alpha(0f).translationY(24f).setDuration(120)
                    .withEndAction(() -> row.setVisibility(View.GONE)).start();
        }
    }

    /** Okutulan EPC'leri kaydeder ve urun ozet ekranina gider. */
    private void goToSummary() {
        setFabMenuExpanded(false);
        clearError();
        if (TextUtils.isEmpty(order.warehouseCode) || TextUtils.isEmpty(order.officeCode)) {
            showError(getString(R.string.wholesale_order_warehouse_required));
            return;
        }
        if (order.lines.isEmpty()) {
            showError(getString(R.string.wholesale_order_lines_required));
            return;
        }
        if (isScanning) {
            RfidConnectionManager.stopInventoryAsync(() -> {
                isScanning = false;
                runOnUiThread(this::persistAndOpenSummary);
            });
            return;
        }
        persistAndOpenSummary();
    }

    /**
     * Okutulmus EPC varken geri cikis: kaydetmeden ayrilmayi onaylatir.
     * (Kaydet ozet ekranindadir; burada yalnizca uyarilir.)
     */
    private void requestLeaveScanScreen() {
        if (hasScannedEpcs()) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.wholesale_order_unsaved_title)
                    .setMessage(R.string.wholesale_order_unsaved_message)
                    .setPositiveButton(R.string.wholesale_order_unsaved_stay, null)
                    .setNegativeButton(R.string.wholesale_order_unsaved_leave,
                            (dialog, which) -> leaveScanScreen())
                    .show();
            return;
        }
        leaveScanScreen();
    }

    private boolean hasScannedEpcs() {
        return order != null && !order.lines.isEmpty();
    }

    private void leaveScanScreen() {
        if (isScanning) {
            RfidConnectionManager.stopInventoryAsync(() -> {
                isScanning = false;
                runOnUiThread(this::finish);
            });
            return;
        }
        finish();
    }

    private void persistAndOpenSummary() {
        syncEpcsIntoOrderLines();
        order.status = WholesaleOrder.STATUS_DRAFT;
        WholesaleOrderStore.upsert(this, order);

        Intent intent = new Intent(this, WholesaleOrderSummaryActivity.class);
        intent.putExtra(WholesaleOrderSummaryActivity.EXTRA_ORDER_LOCAL_ID, order.localId);
        startActivity(intent);
    }

    private void showError(String message) {
        tvOrderError.setText(message);
        tvOrderError.setVisibility(View.VISIBLE);
    }

    private void clearError() {
        tvOrderError.setVisibility(View.GONE);
        tvOrderError.setText("");
    }
}
