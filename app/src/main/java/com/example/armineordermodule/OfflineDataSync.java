package com.example.armineordermodule;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.MainThread;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Tam indirme ({@link #start}): depo, musteri ve barkodlar indikten sonra tek islemde eskisiyle
 * degistirilir. Yeni barkodlar ({@link #startNewBarcodes}): son guncellemeden sonra eklenen ve
 * degisenler listeye islenir. Yarida kalan indirme cihazdaki veriyi bozmaz. Ekran donse veya kapansa da surer.
 */
final class OfflineDataSync {

    interface Listener {
        /**
         * Ana thread'de cagrilir. {@code running} false ise {@code error} null = basarili ve
         * {@code text} sonuc mesajidir.
         */
        void onSyncChanged(boolean running, String text, @Nullable String error);
    }

    private interface PageParser {
        void parse(JSONObject data) throws JSONException;
    }

    private interface SyncTask {
        /** @return ekranda gosterilecek sonuc mesaji. */
        String run() throws SyncException, JSONException;
    }

    private static final class SyncException extends Exception {
        SyncException(String message) {
            super(message);
        }
    }

    private static final int CUSTOMER_PAGE = 2000;
    private static final int BARCODE_PAGE = 5000;

    private static final Executor EXECUTOR = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "offline-sync"));
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    // Asagidakiler yalnizca ana thread'de okunur/yazilir.
    private static boolean running;
    private static String progress = "";
    @Nullable
    private static Listener listener;

    private OfflineDataSync() {
    }

    @MainThread
    static void setListener(@Nullable Listener newListener) {
        listener = newListener;
    }

    @MainThread
    static boolean isRunning() {
        return running;
    }

    @MainThread
    static String getProgress() {
        return progress;
    }

    @MainThread
    static void start(Context context) {
        if (running) {
            return;
        }
        Context app = context.getApplicationContext();
        running = true;
        publish(app.getString(R.string.offline_sync_warehouses));
        WarehouseSync.refresh(app, new WarehouseSync.Callback() {
            @Override
            public void onSuccess(WarehousesResult result) {
                EXECUTOR.execute(() -> download(app, result));
            }

            @Override
            public void onError(String message) {
                finish("", message);
            }
        });
    }

    @MainThread
    static void startNewBarcodes(Context context) {
        if (running) {
            return;
        }
        Context app = context.getApplicationContext();
        running = true;
        publish(app.getString(R.string.offline_sync_new_barcodes));
        EXECUTOR.execute(() -> run(app, () -> downloadNewBarcodes(app)));
    }

    private static void download(Context app, WarehousesResult warehousesResult) {
        run(app, () -> downloadAll(app, warehousesResult));
    }

    private static void run(Context app, SyncTask task) {
        String error = null;
        String done = "";
        try {
            done = task.run();
        } catch (SyncException e) {
            error = e.getMessage();
        } catch (Exception e) {
            Log.e("OfflineDataSync", "Indirme basarisiz", e);
            error = app.getString(R.string.offline_sync_failed);
        }
        String finalDone = done;
        String finalError = error;
        MAIN.post(() -> finish(finalDone, finalError));
    }

    private static String downloadNewBarcodes(Context app) throws SyncException, JSONException {
        String database = AuthPreferences.getDefaultDatabase(app).trim();
        OfflineDao dao = OfflineDatabase.dao(app);
        OfflineDataInfo info = dao.getInfo();
        if (info == null || info.barcodeSince.isEmpty()
                || !info.databaseName.equalsIgnoreCase(database)) {
            throw new SyncException(app.getString(R.string.offline_sync_full_required));
        }
        List<OfflineBarcode> barcodes = new ArrayList<>();
        String serverTime = downloadPages(app, OfflineApiClient.BARCODES, BARCODE_PAGE, database,
                info.barcodeSince, barcodes, R.string.offline_sync_barcodes,
                data -> parseBarcodes(data, barcodes));
        if (!serverTime.isEmpty()) {
            info.barcodeSince = serverTime;
        }
        info.barcodesUpdatedAtMillis = System.currentTimeMillis();
        int added = dao.mergeBarcodes(barcodes, info);
        return added > 0 ? app.getString(R.string.offline_sync_new_barcodes_added, added)
                : app.getString(R.string.offline_sync_new_barcodes_none);
    }

    private static String downloadAll(Context app, WarehousesResult warehousesResult)
            throws SyncException, JSONException {
        String database = AuthPreferences.getDefaultDatabase(app).trim();

        List<OfflineWarehouse> warehouses = new ArrayList<>();
        for (WarehouseItem item : warehousesResult.warehouses) {
            OfflineWarehouse warehouse = new OfflineWarehouse();
            warehouse.officeCode = item.officeCode;
            warehouse.warehouseCode = item.warehouseCode;
            warehouse.description = item.warehouseDescription;
            warehouse.isDefault = item.isDefault;
            warehouses.add(warehouse);
        }
        requireNotEmpty(app, warehouses);

        List<OfflineCustomer> customers = new ArrayList<>();
        downloadPages(app, OfflineApiClient.CUSTOMERS, CUSTOMER_PAGE, database, "",
                customers, R.string.offline_sync_customers,
                data -> parseCustomers(data, customers));
        requireNotEmpty(app, customers);

        List<OfflineBarcode> barcodes = new ArrayList<>();
        String serverTime = downloadPages(app, OfflineApiClient.BARCODES, BARCODE_PAGE,
                database, "", barcodes, R.string.offline_sync_barcodes,
                data -> parseBarcodes(data, barcodes));
        requireNotEmpty(app, barcodes);

        MAIN.post(() -> publish(app.getString(R.string.offline_sync_saving)));
        OfflineDataInfo info = new OfflineDataInfo();
        info.databaseName = database;
        info.completedAtMillis = System.currentTimeMillis();
        info.barcodeSince = serverTime;
        info.barcodesUpdatedAtMillis = info.completedAtMillis;
        OfflineDatabase.dao(app).replaceData(customers, barcodes, warehouses, info);
        return app.getString(R.string.offline_sync_done);
    }

    /** @return ilk parcadaki {@code serverTime}; sunucu gondermiyorsa bos. */
    private static String downloadPages(Context app, String endpoint, int pageSize, String database,
                                      String since, List<?> target, int progressRes, PageParser parser)
            throws SyncException, JSONException {
        String after = "";
        String serverTime = "";
        int total = 0;
        while (true) {
            int shownTotal = Math.max(total, target.size());
            int shownCount = target.size();
            MAIN.post(() -> publish(app.getString(progressRes, shownCount, shownTotal)));

            OfflineApiClient.Result result = OfflineApiClient.getPage(
                    app, endpoint, after, pageSize, since);
            if (!result.success) {
                throw new SyncException(result.message);
            }
            String serverDatabase = OfflineApiClient.string(result.data, "databaseName").trim();
            if (!serverDatabase.equalsIgnoreCase(database)) {
                throw new SyncException(app.getString(
                        R.string.offline_sync_database_changed, serverDatabase, database));
            }
            if (after.isEmpty()) {
                total = result.data.optInt("totalCount", 0);
                serverTime = OfflineApiClient.string(result.data, "serverTime");
            }
            parser.parse(result.data);
            if (!result.data.optBoolean("hasMore", false)) {
                break;
            }
            // Kirpilmaz: sunucu veritabanindaki haliyle karsilastirir.
            String next = OfflineApiClient.string(result.data, "nextCursor");
            if (next.isEmpty() || next.equals(after)) {
                throw new SyncException(app.getString(R.string.offline_sync_paging_error, endpoint));
            }
            after = next;
        }
        return serverTime;
    }

    /** Bos liste eski veriyi silmesin; sunucu tarafinda bir sorun vardir. */
    private static void requireNotEmpty(Context app, List<?> list) throws SyncException {
        if (list.isEmpty()) {
            throw new SyncException(app.getString(R.string.offline_sync_empty));
        }
    }

    private static void parseCustomers(JSONObject data, List<OfflineCustomer> out)
            throws JSONException {
        JSONArray array = data.getJSONArray("items");
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.getJSONObject(i);
            OfflineCustomer customer = new OfflineCustomer();
            customer.currAccCode = OfflineApiClient.string(json, "currAccCode").trim();
            if (customer.currAccCode.isEmpty()) {
                continue;
            }
            customer.description = OfflineApiClient.string(json, "currAccDescription").trim();
            customer.district = OfflineApiClient.string(json, "districtDescription").trim();
            customer.city = OfflineApiClient.string(json, "cityDescription").trim();
            customer.identityNum = OfflineApiClient.string(json, "identityNum").trim();
            customer.taxNumber = OfflineApiClient.string(json, "taxNumber").trim();
            // Unvan basta: sonuclar unvana gore siralanir.
            customer.searchText = OfflineSearchText.fold(customer.description + " "
                    + customer.currAccCode + " " + customer.district + " " + customer.city + " "
                    + customer.taxNumber + " " + customer.identityNum);
            out.add(customer);
        }
    }

    private static void parseBarcodes(JSONObject data, List<OfflineBarcode> out)
            throws JSONException {
        JSONArray array = data.getJSONArray("items");
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.getJSONObject(i);
            OfflineBarcode barcode = new OfflineBarcode();
            barcode.barcode = OfflineApiClient.string(json, "barcode").trim();
            if (barcode.barcode.isEmpty()) {
                continue;
            }
            barcode.itemCode = OfflineApiClient.string(json, "itemCode").trim();
            barcode.itemDescription = OfflineApiClient.string(json, "itemDescription").trim();
            barcode.colorCode = OfflineApiClient.string(json, "colorCode").trim();
            barcode.colorDescription = OfflineApiClient.string(json, "colorDescription").trim();
            barcode.itemDim1Code = OfflineApiClient.string(json, "itemDim1Code").trim();
            out.add(barcode);
        }
    }

    @MainThread
    private static void publish(String text) {
        progress = text;
        if (listener != null) {
            listener.onSyncChanged(true, text, null);
        }
    }

    @MainThread
    private static void finish(String done, @Nullable String error) {
        running = false;
        progress = "";
        if (listener != null) {
            listener.onSyncChanged(false, done, error);
        }
    }
}
