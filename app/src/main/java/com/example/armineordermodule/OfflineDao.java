package com.example.armineordermodule;

import androidx.annotation.Nullable;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Transaction;

import java.util.List;

/** Offline veritabani erisimi. Ana thread'den cagrilmaz; bkz. {@link OfflineDatabase#io()}. */
@Dao
public abstract class OfflineDao {

    /** Cihaz sinirlari, API sinirlarindan dusuktur; bkz. docs/OFFLINE_SIPARIS_API.md Bolum 5. */
    static final int MAX_QTY = 9999;
    static final int MAX_LINES = 500;

    // --- Indirilen veriler ---

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract void insertCustomers(List<OfflineCustomer> customers);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract void insertBarcodes(List<OfflineBarcode> barcodes);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract void insertWarehouses(List<OfflineWarehouse> warehouses);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract void insertInfo(OfflineDataInfo info);

    @Query("DELETE FROM customers")
    abstract void clearCustomers();

    @Query("DELETE FROM barcodes")
    abstract void clearBarcodes();

    @Query("DELETE FROM warehouses")
    abstract void clearWarehouses();

    /** Hepsi ya da hicbiri: yarida kalirsa eski veri aynen durur. Siparislere dokunmaz. */
    @Transaction
    void replaceData(List<OfflineCustomer> customers, List<OfflineBarcode> barcodes,
                     List<OfflineWarehouse> warehouses, OfflineDataInfo info) {
        clearCustomers();
        clearBarcodes();
        clearWarehouses();
        insertCustomers(customers);
        insertBarcodes(barcodes);
        insertWarehouses(warehouses);
        // Sunucu ayni kodu iki kez yollarsa liste boyu yaniltir; tablodaki sayi yazilir.
        info.customerCount = countCustomers();
        info.barcodeCount = countBarcodes();
        info.warehouseCount = warehouses.size();
        insertInfo(info);
    }

    /**
     * Yeni ve degisen barkodlari mevcut listeye isler; listede olmayanlara dokunmaz.
     *
     * @return listeye yeni eklenen barkod sayisi (degisenler haric).
     */
    @Transaction
    int mergeBarcodes(List<OfflineBarcode> barcodes, OfflineDataInfo info) {
        int before = countBarcodes();
        insertBarcodes(barcodes);
        info.barcodeCount = countBarcodes();
        insertInfo(info);
        return info.barcodeCount - before;
    }

    @Query("SELECT COUNT(*) FROM customers")
    abstract int countCustomers();

    @Query("SELECT COUNT(*) FROM barcodes")
    abstract int countBarcodes();

    @Nullable
    @Query("SELECT * FROM data_info LIMIT 1")
    abstract OfflineDataInfo getInfo();

    @Nullable
    @Query("SELECT * FROM barcodes WHERE barcode = :barcode")
    abstract OfflineBarcode findBarcode(String barcode);

    /** Kaliplar {@link OfflineSearchText#likePatterns} ile uretilir. */
    @Query("SELECT * FROM customers WHERE searchText LIKE :a ESCAPE '\\'"
            + " AND searchText LIKE :b ESCAPE '\\' AND searchText LIKE :c ESCAPE '\\'"
            + " ORDER BY searchText LIMIT :limit")
    abstract List<OfflineCustomer> searchCustomers(String a, String b, String c, int limit);

    // --- Siparisler ---

    @Insert
    abstract void insertOrder(OfflineOrder order);

    @Nullable
    @Query("SELECT * FROM orders WHERE localId = :localId")
    abstract OfflineOrder getOrder(String localId);

    @Query("SELECT o.*, (SELECT COUNT(*) FROM order_lines l WHERE l.orderId = o.localId) AS lineCount,"
            + " (SELECT COALESCE(SUM(l.qty), 0) FROM order_lines l WHERE l.orderId = o.localId) AS totalQty"
            + " FROM orders o WHERE o.ownerKey = :ownerKey AND o.online = :online"
            + " AND o.transfer = :transfer"
            + " ORDER BY o.status = 'SENT', o.createdAtMillis DESC")
    abstract List<OfflineOrderSummary> getOrders(String ownerKey, boolean online,
                                                    boolean transfer);

    @Query("SELECT localId FROM orders WHERE ownerKey = :ownerKey AND online = :online"
            + " AND transfer = :transfer AND status = 'PENDING'"
            + " ORDER BY createdAtMillis")
    abstract List<String> getPendingOrderIds(String ownerKey, boolean online, boolean transfer);

    @Query("DELETE FROM orders WHERE localId = :localId")
    abstract void deleteOrder(String localId);

    @Query("DELETE FROM orders WHERE localId = :localId AND status = 'DRAFT'"
            + " AND NOT EXISTS (SELECT 1 FROM order_lines WHERE orderId = :localId)")
    abstract void deleteOrderIfEmptyDraft(String localId);

    @Query("SELECT * FROM order_lines WHERE orderId = :orderId ORDER BY scanOrder DESC")
    abstract List<OfflineOrderLine> getLines(String orderId);

    @Nullable
    @Query("SELECT * FROM order_lines WHERE orderId = :orderId AND barcode = :barcode")
    abstract OfflineOrderLine getLine(String orderId, String barcode);

    @Query("SELECT COUNT(*) FROM order_lines WHERE orderId = :orderId")
    abstract int countLines(String orderId);

    @Query("SELECT COALESCE(MAX(scanOrder), 0) + 1 FROM order_lines WHERE orderId = :orderId")
    abstract long nextScanOrder(String orderId);

    @Insert
    abstract void insertLine(OfflineOrderLine line);

    @Query("UPDATE order_lines SET qty = :qty, scanOrder = :scanOrder WHERE id = :lineId")
    abstract void updateLine(long lineId, int qty, long scanOrder);

    @Query("DELETE FROM order_lines WHERE id = :lineId")
    abstract void deleteLineById(long lineId);

    enum AddResult { ADDED, NOT_FOUND, QTY_LIMIT, LINE_LIMIT, STOCK_LIMIT, OTHER_DATABASE, LOCKED }

    /** Okutulan barkodu ekler; siparis varsa adedi {@code qty} kadar artirir. */
    @Transaction
    AddResult addScan(String orderId, String barcode, int qty) {
        OfflineOrder order = getOrder(orderId);
        if (order == null || !order.isEditable()) {
            return AddResult.LOCKED;
        }
        OfflineDataInfo info = getInfo();
        if (info == null || !info.databaseName.equalsIgnoreCase(order.databaseName)) {
            return AddResult.OTHER_DATABASE;
        }
        OfflineBarcode product = findBarcode(barcode);
        if (product == null) {
            return AddResult.NOT_FOUND;
        }
        OfflineOrderLine line = new OfflineOrderLine();
        line.barcode = product.barcode;
        line.itemCode = product.itemCode;
        line.itemDescription = product.itemDescription;
        line.colorCode = product.colorCode;
        line.colorDescription = product.colorDescription;
        line.itemDim1Code = product.itemDim1Code;
        return addToOrder(order, getLine(orderId, product.barcode), line, qty);
    }

    /**
     * Online sipariste okutulan barkodu ekler. Ekleme yapilirsa stok sinirinin ustune cikilmaz.
     *
     * @param product sunucudan gelen urun; {@code null} ise yalnizca sipariste olan satir artirilir.
     * @return {@code product} yokken NOT_FOUND veya STOCK_LIMIT: urun sunucudan sorgulanmali.
     */
    @Transaction
    AddResult addOnlineScan(String orderId, String barcode, @Nullable OfflineOrderLine product,
                            int qty) {
        OfflineOrder order = getOrder(orderId);
        if (order == null || !order.isEditable()) {
            return AddResult.LOCKED;
        }
        if (product != null) {
            updateStock(orderId, product);
        }
        OfflineOrderLine existing = getLine(orderId, barcode);
        OfflineOrderLine source = product != null ? product : existing;
        if (source == null) {
            return AddResult.NOT_FOUND;
        }
        return addToOrder(order, existing, source, qty);
    }

    private AddResult addToOrder(OfflineOrder order, @Nullable OfflineOrderLine existing,
                                 OfflineOrderLine product, int qty) {
        String orderId = order.localId;
        int total = (existing != null ? existing.qty : 0) + qty;
        if (qty < 1 || total > MAX_QTY) {
            return AddResult.QTY_LIMIT;
        }
        if (exceedsStock(order, product, variantQty(orderId, product) + qty)) {
            return AddResult.STOCK_LIMIT;
        }
        long scanOrder = nextScanOrder(orderId);
        if (existing != null) {
            updateLine(existing.id, total, scanOrder);
            return AddResult.ADDED;
        }
        if (countLines(orderId) >= MAX_LINES) {
            return AddResult.LINE_LIMIT;
        }
        product.orderId = orderId;
        product.qty = qty;
        product.scanOrder = scanOrder;
        insertLine(product);
        return AddResult.ADDED;
    }

    private static boolean exceedsStock(OfflineOrder order, OfflineOrderLine product, int wanted) {
        return order.stockControl && product.availableQty != null && wanted > product.availableQty;
    }

    /** Urunun sipariste toplam adedi; barkodu farkli satirlar dahil. */
    int variantQty(String orderId, OfflineOrderLine product) {
        int total = 0;
        for (OfflineOrderLine line : getLines(orderId)) {
            if (line.variantKey().equals(product.variantKey())) {
                total += line.qty;
            }
        }
        return total;
    }

    @Query("UPDATE order_lines SET availableQty = :availableQty WHERE id = :lineId")
    abstract void updateLineStock(long lineId, @Nullable Double availableQty);

    /** Urunun yeni ogrenilen stogunu, siparisteki butun satirlarina yazar. */
    @Transaction
    void updateStock(String orderId, OfflineOrderLine product) {
        for (OfflineOrderLine line : getLines(orderId)) {
            if (line.variantKey().equals(product.variantKey())) {
                updateLineStock(line.id, product.availableQty);
            }
        }
    }

    /**
     * Satirin adedini elle degistirir. Azaltmak her zaman serbesttir; artirirken stok siniri uygulanir.
     *
     * @return ADDED, QTY_LIMIT, STOCK_LIMIT veya (gonderilmis, kilitli, silinmis satir) LOCKED.
     */
    @Transaction
    AddResult setQty(String orderId, String barcode, int qty) {
        OfflineOrder order = getOrder(orderId);
        OfflineOrderLine line = getLine(orderId, barcode);
        if (order == null || !order.isEditable() || line == null) {
            return AddResult.LOCKED;
        }
        if (qty < 1 || qty > MAX_QTY) {
            return AddResult.QTY_LIMIT;
        }
        if (qty > line.qty && exceedsStock(order, line, variantQty(orderId, line) - line.qty + qty)) {
            return AddResult.STOCK_LIMIT;
        }
        updateLine(line.id, qty, line.scanOrder);
        return AddResult.ADDED;
    }

    @Transaction
    boolean deleteLine(String orderId, long lineId) {
        OfflineOrder order = getOrder(orderId);
        if (order == null || !order.isEditable()) {
            return false;
        }
        deleteLineById(lineId);
        return true;
    }

    // --- Gonderim ---

    /** "Kaydet": taslagi gonderim bekleyen yapar. Bos siparis kaydedilmez. */
    @Query("UPDATE orders SET status = 'PENDING' WHERE localId = :localId AND status IN ('DRAFT', 'PENDING')"
            + " AND EXISTS (SELECT 1 FROM order_lines WHERE orderId = :localId)")
    abstract int markPending(String localId);

    @Query("UPDATE orders SET sendUncertain = :uncertain, lastError = :error WHERE localId = :localId")
    abstract void updateSendState(String localId, boolean uncertain, @Nullable String error);

    @Query("UPDATE orders SET status = 'SENT', sendUncertain = 0, lastError = NULL,"
            + " headerId = :headerId WHERE localId = :localId")
    abstract void markSent(String localId, int headerId);

    @Query("UPDATE orders SET status = 'REVIEW', sendUncertain = 0, lastError = :message,"
            + " headerId = :headerId WHERE localId = :localId")
    abstract void markReview(String localId, int headerId, String message);

    /**
     * Istek yola cikmadan ONCE siparisi kilitler. Uygulama gonderim sirasinda kapansa bile
     * siparis "sonucu belirsiz" kalir ve icerigi degistirilemez.
     *
     * @return kilitlemeden onceki hali; gonderilecek bir sey yoksa {@code null}.
     */
    @Nullable
    @Transaction
    OfflineOrder beginSend(String localId) {
        OfflineOrder order = getOrder(localId);
        if (order == null || !OfflineOrder.STATUS_PENDING.equals(order.status)) {
            return null;
        }
        updateSendState(localId, true, order.lastError);
        return order;
    }
}
