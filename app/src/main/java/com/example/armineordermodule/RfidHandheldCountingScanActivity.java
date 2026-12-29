package com.example.armineordermodule;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.armineordermodule.WarehouseTransferProductAdapter.LookupState;
import com.example.armineordermodule.rfid.RfidConnectionManager;
import com.example.armineordermodule.rfid.RfidTriggerController;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;


/**
 * RFID sayim lokasyonu okutma.
 *
 * Kayit ve gonderim ham EPC olarak kalir; ekranda ise depo transferindeki gibi EPC'ler barkoda
 * (ilk 13 hane) gore gruplanir ve her urun icin sayimin depo stogu ile okutulan adet yan yana
 * gosterilir. Stok sadece bilgi icindir: stoksuz ya da bulunamayan urun sayimdan cikarilmaz,
 * uyari verilmez.
 * Silme: FAB > Iptal Barkod ile modal; okunanlar modal listesine tikli duser. Yanlislikla okunan
 * urunun tiki kaldirilir; Sil sadece tikli urunlerin okunan EPC'lerini siler.
 */
public class RfidHandheldCountingScanActivity extends AppCompatActivity {

    public static final String EXTRA_COUNTING_CODE = "extra_counting_code";
    public static final String EXTRA_LOCATION_GUID = "extra_location_guid";

    private RfidTriggerController rfidTrigger;

    private RfidHandheldCounting counting;
    private RfidHandheldCountingLocation location;
    private WarehouseTransferProductAdapter productAdapter;
    private RecyclerView rvEpcs;

    /** Barkod -> urun/stok sorgu durumu. Sadece ana thread'de okunur/yazilir. */
    private final Map<String, ProductLookup> lookups = new HashMap<>();

    private static final class ProductLookup {
        LookupState state;
        WarehouseProductInfo product;
        String errorMessage;

        ProductLookup(LookupState state) {
            this.state = state;
        }
    }

    private TextView tvLocationTitle;
    private View dotRfidStatus;
    private TextView tvEpcSummary;
    private TextView tvScanError;
    private TextView tvEpcEmptyHint;
    private TextView tvTotalEpcCount;
    private FloatingActionButton fabScanActions;
    private View rowSave;
    private View rowCancelBarcode;

    private final Object scanLock = new Object();
    private final Set<String> acceptedEpcs = new LinkedHashSet<>();
    /** Tanimsiz etiket uyarisi her okumada degil, en fazla bu aralikta bir gosterilir. */
    private static final long UNDEFINED_TAG_WARNING_THROTTLE_MS = 2000L;
    private long lastUndefinedTagWarningAtMs = 0L;
    private boolean isScanning = false;
    private boolean fabExpanded = false;

    /**
     * Okutma sirasinda otomatik kayit araligi. Uygulama coker / batarya biterse en fazla
     * bu kadar suredeki okumalar kaybolur. Sadece yeni EPC geldiyse yazar.
     */
    private static final long AUTOSAVE_INTERVAL_MS = 5000L;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    /** Son kayittan beri yeni EPC eklendi mi (sadece ana thread). */
    private boolean unsavedChanges = false;
    /**
     * Liste her okumada degil, en fazla bu aralikta bir cizilir (docs/chainway-rfid.md:
     * arayuz 200-500 ms'de bir toplu guncellenir). Dolu rafta saniyede yuzlerce EPC gelebilir.
     */
    private static final long RENDER_BATCH_MS = 300L;
    /** Bekleyen toplu cizim var mi (sadece ana thread). */
    private boolean renderPending = false;
    /** Son cizimden beri yeni EPC eklendi mi; eklendiyse liste basa kaydirilir (sadece ana thread). */
    private boolean newTagsSinceRender = false;
    private final Runnable batchedRenderRunnable = () -> {
        renderPending = false;
        boolean newTags = newTagsSinceRender;
        newTagsSinceRender = false;
        renderEpcs();
        if (newTags) {
            rvEpcs.scrollToPosition(0);
        }
    };
    private final Runnable autosaveRunnable = new Runnable() {
        @Override
        public void run() {
            if (unsavedChanges) {
                persistQuietly();
            }
            uiHandler.postDelayed(this, AUTOSAVE_INTERVAL_MS);
        }
    };

    private boolean cancelScanMode = false;
    private AlertDialog cancelScanDialog;
    private TextView tvCancelEpcStatus;
    private TextView tvCancelEpcEmpty;
    private WarehouseTransferProductAdapter cancelProductAdapter;
    /** Modalda silinmek uzere okutulan EPC'ler (henuz ana listeden dusmedi). */
    private final LinkedHashSet<String> pendingCancelEpcs = new LinkedHashSet<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_rfid_handheld_counting_scan);
        rfidTrigger = createRfidTrigger();
        if (!loadOrFail()) {
            finish();
            return;
        }

        ImageButton btnBack = findViewById(R.id.btnBack);
        tvLocationTitle = findViewById(R.id.tvLocationTitle);
        dotRfidStatus = findViewById(R.id.dotRfidStatus);
        tvEpcSummary = findViewById(R.id.tvEpcSummary);
        tvScanError = findViewById(R.id.tvScanError);
        tvEpcEmptyHint = findViewById(R.id.tvEpcEmptyHint);
        tvTotalEpcCount = findViewById(R.id.tvTotalEpcCount);
        rvEpcs = findViewById(R.id.rvEpcs);
        fabScanActions = findViewById(R.id.fabScanActions);
        rowSave = findViewById(R.id.rowSave);
        rowCancelBarcode = findViewById(R.id.rowCancelBarcode);
        FloatingActionButton fabSave = findViewById(R.id.fabSave);
        FloatingActionButton fabCancelBarcode = findViewById(R.id.fabCancelBarcode);

        productAdapter = new WarehouseTransferProductAdapter();
        productAdapter.setCountingMode(true);
        rvEpcs.setLayoutManager(new LinearLayoutManager(this));
        rvEpcs.setAdapter(productAdapter);
        productAdapter.setListener(new WarehouseTransferProductAdapter.Listener() {
            @Override
            public void onDeleteClick(WarehouseTransferProductAdapter.Row row) {
                // Satirdaki cop kutusu, FAB menusundeki "Iptal Barkod" ile ayni modali acar.
                if (fabExpanded) {
                    setFabMenuExpanded(false);
                }
                showCancelBarcodeDialog();
            }

            @Override
            public void onRetryClick(WarehouseTransferProductAdapter.Row row) {
                if (row.barcode != null) {
                    requestLookup(row.barcode);
                    renderEpcs();
                }
            }
        });

        btnBack.setOnClickListener(v -> {
            persistQuietly();
            finish();
        });
        fabScanActions.setOnClickListener(v -> setFabMenuExpanded(!fabExpanded));
        fabSave.setOnClickListener(v -> saveAndClose());
        fabCancelBarcode.setOnClickListener(v -> {
            setFabMenuExpanded(false);
            showCancelBarcodeDialog();
        });

        restoreEpcsFromLocation();
        renderEpcs();
        updateRfidUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateRfidUi();
        if (retryFailedLookups()) {
            renderEpcs();
        }
        uiHandler.removeCallbacks(autosaveRunnable);
        uiHandler.postDelayed(autosaveRunnable, AUTOSAVE_INTERVAL_MS);
        if (RfidPreferences.isRfidEnabled(this) && !RfidConnectionManager.isConnected()) {
            RfidConnectionManager.autoReconnectIfNeededAsync(result -> {
                updateRfidUi();
            });
        }
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(autosaveRunnable);
        persistQuietly();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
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
                RfidHandheldCountingScanActivity.this.startScanning();
            }

            @Override
            public void stopScanning() {
                RfidHandheldCountingScanActivity.this.stopScanning();
            }

            @Override
            public boolean isScanLatched() {
                // Iptal Barkod diyalogunda da tetik ana ekrandaki gibi calisir.
                return false;
            }
        });
    }

    private boolean loadOrFail() {
        String code = getIntent() != null
                ? getIntent().getStringExtra(EXTRA_COUNTING_CODE) : null;
        String guid = getIntent() != null
                ? getIntent().getStringExtra(EXTRA_LOCATION_GUID) : null;
        counting = RfidHandheldCountingStore.findByCode(this, code);
        if (counting == null) {
            return false;
        }
        location = counting.findLocationByGuid(guid);
        return location != null;
    }

    private void restoreEpcsFromLocation() {
        synchronized (scanLock) {
            acceptedEpcs.clear();
            for (String epc : location.epcs) {
                if (!TextUtils.isEmpty(epc)) {
                    acceptedEpcs.add(epc.trim());
                }
            }
        }
    }

    /**
     * FAB > Kaydet: lokasyonu cihaza kaydeder ve lokasyon listesine (sayim detayi) doner.
     * Okuma suruyorsa onDestroy durdurur; o arada gelen etiketler onPause'daki kayitla yazilir.
     */
    private void saveAndClose() {
        setFabMenuExpanded(false);
        persistQuietly();
        Toast.makeText(this, R.string.rfid_counting_location_saved, Toast.LENGTH_SHORT).show();
        finish();
    }

    private void setFabMenuExpanded(boolean expanded) {
        fabExpanded = expanded;
        fabScanActions.animate().rotation(expanded ? 45f : 0f).setDuration(150).start();
        animateFabRow(rowSave, expanded);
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
        if (!RfidHandheldCountingLocation.isCountableEpc(normalized)) {
            warnUndefinedTag();
            return false;
        }

        synchronized (scanLock) {
            if (cancelScanMode || acceptedEpcs.contains(normalized)) {
                return false;
            }
            acceptedEpcs.add(normalized);
        }

        runOnUiThread(() -> {
            if (cancelScanMode) {
                synchronized (scanLock) {
                    acceptedEpcs.remove(normalized);
                }
                location.epcs.remove(normalized);
                return;
            }
            RfidConnectionManager.playBeep();
            if (!location.epcs.contains(normalized)) {
                location.epcs.add(normalized);
                unsavedChanges = true;
                newTagsSinceRender = true;
            }
            scheduleRender();
            clearError();
        });
        return false;
    }

    /**
     * Okuyucu thread'inden: tanimsiz etiket (E280... vb.) okundu, sayima alinmadi. Ortamda bu
     * etiketten cok olabilir; sessizdir (bip yok) ve hata satiri seyrek guncellenir.
     */
    private void warnUndefinedTag() {
        long now = System.currentTimeMillis();
        synchronized (scanLock) {
            if (now - lastUndefinedTagWarningAtMs < UNDEFINED_TAG_WARNING_THROTTLE_MS) {
                return;
            }
            lastUndefinedTagWarningAtMs = now;
        }
        runOnUiThread(() -> showError(getString(R.string.rfid_counting_undefined_tag_skipped)));
    }

    /** Iptal modalinda okunan EPC modal listesine eklenir (ana listeden henuz silinmez). */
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
            inMainList = acceptedEpcs.contains(epc) || location.epcs.contains(epc);
        }
        if (!inMainList) {
            showCancelScanStatus(getString(R.string.rfid_counting_delete_not_found));
            return;
        }

        pendingCancelEpcs.add(epc);
        renderCancelList();
        clearCancelScanStatus();
        RfidConnectionManager.playBeep();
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

        View dialogView = getLayoutInflater().inflate(R.layout.dialog_rfid_counting_cancel_epc, null);
        tvCancelEpcStatus = dialogView.findViewById(R.id.tvCancelEpcStatus);
        tvCancelEpcEmpty = dialogView.findViewById(R.id.tvCancelEpcEmpty);
        RecyclerView rvCancelEpcs = dialogView.findViewById(R.id.rvCancelEpcs);

        cancelProductAdapter = new WarehouseTransferProductAdapter();
        cancelProductAdapter.setCountingMode(true);
        cancelProductAdapter.setSelectionListener((row, selected) -> clearCancelScanStatus());
        rvCancelEpcs.setLayoutManager(new LinearLayoutManager(this));
        rvCancelEpcs.setAdapter(cancelProductAdapter);
        renderCancelList();

        cancelScanDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.rfid_counting_cancel_barcode)
                .setView(dialogView)
                .setPositiveButton(R.string.rfid_counting_cancel_barcode_confirm, null)
                .setNegativeButton(R.string.rfid_counting_cancel_barcode_back,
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
        if (!cancelScanMode || cancelProductAdapter == null) {
            return;
        }
        if (pendingCancelEpcs.isEmpty()) {
            showCancelScanStatus(getString(R.string.rfid_counting_cancel_barcode_delete_empty));
            return;
        }

        // Tiki kaldirilan urunler ana listede kalir.
        List<String> selectedEpcs = new ArrayList<>();
        for (String epc : pendingCancelEpcs) {
            if (cancelProductAdapter.isSelected(EpcBarcodeGrouping.extractProductBarcode(epc))) {
                selectedEpcs.add(epc);
            }
        }
        if (selectedEpcs.isEmpty()) {
            showCancelScanStatus(getString(R.string.rfid_counting_cancel_barcode_none_selected));
            return;
        }

        int removedCount = 0;
        synchronized (scanLock) {
            for (String epc : selectedEpcs) {
                if (acceptedEpcs.remove(epc)) {
                    location.removeEpc(epc);
                    removedCount++;
                }
            }
        }

        if (removedCount <= 0) {
            showCancelScanStatus(getString(R.string.rfid_counting_delete_not_found));
            return;
        }

        pendingCancelEpcs.clear();
        renderEpcs();
        persistQuietly();
        Toast.makeText(this,
                getString(R.string.rfid_counting_delete_success) + " (" + removedCount + ")",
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
        if (cancelProductAdapter == null) {
            return;
        }
        cancelProductAdapter.submitList(buildRows(new ArrayList<>(pendingCancelEpcs)));
        if (tvCancelEpcEmpty != null) {
            tvCancelEpcEmpty.setVisibility(pendingCancelEpcs.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void dismissCancelScanDialog(boolean cancelled) {
        cancelScanMode = false;
        pendingCancelEpcs.clear();
        tvCancelEpcStatus = null;
        tvCancelEpcEmpty = null;
        cancelProductAdapter = null;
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
            Toast.makeText(this, R.string.rfid_counting_delete_cancelled, Toast.LENGTH_SHORT).show();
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

    private void stopScanning() {
        RfidConnectionManager.stopInventoryAsync(() -> {
            isScanning = false;
        });
    }

    private void renderEpcs() {
        String locName = !TextUtils.isEmpty(location.locationName)
                ? location.locationName
                : getString(R.string.rfid_counting_detail_title);
        if (!TextUtils.isEmpty(counting.batchName)) {
            tvLocationTitle.setText(counting.batchName + " · " + locName);
        } else {
            tvLocationTitle.setText(locName);
        }

        // location.epcs eskiden yeniye siralidir; en son okunan urun ustte gorunsun diye ters cevrilir.
        List<String> newestFirst = new ArrayList<>(location.epcs);
        Collections.reverse(newestFirst);
        List<WarehouseTransferProductAdapter.Row> rows = buildRows(newestFirst);
        Set<String> barcodes = new LinkedHashSet<>();
        for (WarehouseTransferProductAdapter.Row row : rows) {
            barcodes.add(row.barcode);
        }
        // Yeni sorgu baslatildiysa satir durumu degismis olabilir (ör. oturum yok -> hata); tazele.
        if (ensureLookups(barcodes)) {
            rows = buildRows(newestFirst);
        }
        productAdapter.submitList(rows);

        int epcCount = location.epcs.size();
        tvEpcEmptyHint.setVisibility(epcCount == 0 ? View.VISIBLE : View.GONE);
        tvEpcSummary.setText(getString(R.string.rfid_counting_epc_summary, epcCount));
        tvTotalEpcCount.setText(getString(R.string.rfid_counting_total_epc_footer, epcCount, rows.size()));
    }

    /** EPC listesini verilen sirayla barkoda gore satirlara cevirir (ilk gorulen barkod ustte). */
    private List<WarehouseTransferProductAdapter.Row> buildRows(List<String> epcList) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String epc : epcList) {
            // Listeye sadece isCountableEpc'den gecen etiketler girer; barkod her zaman vardir.
            String barcode = EpcBarcodeGrouping.extractProductBarcode(epc);
            if (barcode == null) {
                continue;
            }
            Integer current = counts.get(barcode);
            counts.put(barcode, current == null ? 1 : current + 1);
        }
        List<WarehouseTransferProductAdapter.Row> rows = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            ProductLookup lookup = lookups.get(entry.getKey());
            LookupState state = lookup != null ? lookup.state : LookupState.LOADING;
            rows.add(new WarehouseTransferProductAdapter.Row(entry.getKey(), entry.getValue(), state,
                    lookup != null ? lookup.product : null,
                    lookup != null ? lookup.errorMessage : null));
        }
        return rows;
    }

    // --- Urun / stok sorgusu (ana thread) ---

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
            if (entry.getValue().state == LookupState.ERROR) {
                failed.add(entry.getKey());
            }
        }
        for (String barcode : failed) {
            requestLookup(barcode);
        }
        return !failed.isEmpty();
    }

    /**
     * Sayimin ofis/deposundaki urun ve stok bilgisi (depo transferiyle ayni endpoint).
     * Sonuc sadece gosterilir: stoksuz ya da bulunamayan urun sayimdan cikarilmaz.
     */
    private void requestLookup(String barcode) {
        ProductLookup existing = lookups.get(barcode);
        if (existing != null && existing.state != LookupState.ERROR) {
            return;
        }
        ProductLookup lookup = new ProductLookup(LookupState.LOADING);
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

        WarehouseProductApiClient.getProductByBarcode(serverUrl, token, databaseName, barcode,
                counting.officeCode, counting.warehouseCode, new WarehouseProductApiClient.Callback() {
                    @Override
                    public void onSuccess(WarehouseProductInfo product) {
                        if (isDestroyed() || lookups.get(barcode) != lookup) {
                            return;
                        }
                        lookup.state = LookupState.LOADED;
                        lookup.product = product;
                        lookup.errorMessage = null;
                        // Cok farkli urun okutulunca sonuclar sik gelir; cizim toplanir.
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
        lookup.state = LookupState.ERROR;
        lookup.product = null;
        lookup.errorMessage = message;
    }

    /** Okuma sirasinda listeyi toplu ciz; ilk EPC'den en gec RENDER_BATCH_MS sonra gorunur. */
    private void scheduleRender() {
        if (renderPending) {
            return;
        }
        renderPending = true;
        uiHandler.postDelayed(batchedRenderRunnable, RENDER_BATCH_MS);
    }

    private void persistQuietly() {
        if (counting == null || location == null) {
            return;
        }
        synchronized (scanLock) {
            location.epcs.clear();
            location.epcs.addAll(acceptedEpcs);
        }
        counting.refreshStatusAfterScanChange();
        RfidHandheldCountingStore.upsert(this, counting);
        unsavedChanges = false;
    }

    private void updateRfidUi() {
        boolean connected = RfidConnectionManager.isConnected();
        dotRfidStatus.setBackgroundResource(connected ? R.drawable.bg_dot_green : R.drawable.bg_dot_red);
    }

    private void showError(String message) {
        tvScanError.setText(message);
        tvScanError.setVisibility(View.VISIBLE);
    }

    private void clearError() {
        tvScanError.setVisibility(View.GONE);
        tvScanError.setText("");
    }
}
