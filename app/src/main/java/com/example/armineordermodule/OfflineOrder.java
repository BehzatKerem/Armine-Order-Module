package com.example.armineordermodule;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Barkodla alinan toptan siparis; {@link #online} ise urun ve stok sunucudan sorgulanir, degilse
 * cihaza indirilmis listeden. {@link #transfer} ise siparis degil depo transferidir (her zaman online). RFID siparisinden ({@link WholesaleOrder}) bagimsizdir.
 */
@Entity(tableName = "orders", indices = {@Index(value = "orderGuid", unique = true)})
public class OfflineOrder {

    /** Okutma suruyor. */
    static final String STATUS_DRAFT = "DRAFT";
    /** Kaydedildi, gonderim bekliyor. */
    static final String STATUS_PENDING = "PENDING";
    /** Nebim'e aktarildi, degistirilemez. */
    static final String STATUS_SENT = "SENT";
    /**
     * Sunucuda kayitli ama Nebim'de olusup olusmadigi bilinmiyor. Merkez kontrol eder;
     * cihazdan tekrar gonderilmez ve degistirilemez.
     */
    static final String STATUS_REVIEW = "REVIEW";

    @PrimaryKey
    @NonNull
    public String localId = UUID.randomUUID().toString();
    /** Her denemede ayni gider; sunucu cift siparisi bununla onler. */
    @NonNull
    public String orderGuid = UUID.randomUUID().toString();
    @NonNull
    public String ownerKey = "";
    /** Barkod Terminal siparisi. Bkz. docs/BARKOD_TERMINAL_API.md. */
    public boolean online;
    /** Yalnizca online kayitta: stoktan fazlasi eklenmez. Transferde her zaman aciktir. */
    public boolean stockControl;
    /** Musteri yerine hedef depo vardir; {@link #orderGuid}, transferGuid olarak gider. */
    public boolean transfer;
    @NonNull
    public String toOfficeCode = "";
    @NonNull
    public String toWarehouseCode = "";
    @NonNull
    public String toWarehouseDescription = "";
    @NonNull
    public String databaseName = "";
    @NonNull
    public String companyCode = "";
    @NonNull
    public String customerCode = "";
    @NonNull
    public String customerDescription = "";
    @NonNull
    public String officeCode = "";
    @NonNull
    public String warehouseCode = "";
    @NonNull
    public String warehouseDescription = "";
    /** Siparisin alindigi gun (yyyy-MM-dd); gonderim gunu degildir. */
    @NonNull
    public String orderDate = "";
    @NonNull
    public String description = "";
    @NonNull
    public String status = STATUS_DRAFT;
    /**
     * Istek sunucuya gitti ama sonucu bilinmiyor (baglanti koptu). Siparis Nebim'de olusmus
     * olabilir; sonuc netlesene kadar icerik degistirilemez, sadece tekrar gonderilebilir.
     */
    public boolean sendUncertain;
    @Nullable
    public String lastError;
    public int headerId;
    public long createdAtMillis;

    static OfflineOrder create(long nowMillis) {
        OfflineOrder order = new OfflineOrder();
        order.createdAtMillis = nowMillis;
        order.orderDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(nowMillis));
        return order;
    }

    boolean isSent() {
        return STATUS_SENT.equals(status);
    }

    boolean isInReview() {
        return STATUS_REVIEW.equals(status);
    }

    boolean isEditable() {
        return !isSent() && !isInReview() && !sendUncertain;
    }

    String warehouseLabel() {
        return warehouseDescription.isEmpty() ? warehouseCode : warehouseDescription;
    }

    String toWarehouseLabel() {
        return toWarehouseDescription.isEmpty() ? toWarehouseCode : toWarehouseDescription;
    }

    /**
     * WholesaleCreate veya (transferde) WarehouseTransferCreate govdesi. Bkz. docs/OFFLINE_SIPARIS_API.md Bolum 5 ve
     * docs/BARKOD_TERMINAL_API.md Bolum 6-7.
     */
    JSONObject toApiJson(List<OfflineOrderLine> lines) throws JSONException {
        JSONArray linesJson = new JSONArray();
        // Liste son okutulan ustte gelir; Nebim'e okutma sirasiyla gider.
        for (int i = lines.size() - 1; i >= 0; i--) {
            OfflineOrderLine line = lines.get(i);
            linesJson.put(new JSONObject().put("barcode", line.barcode).put("quantity", line.qty));
        }
        if (transfer) {
            return new JSONObject()
                    .put("transferGuid", orderGuid)
                    .put("databaseName", databaseName)
                    .put("companyCode", companyCode)
                    .put("officeCode", officeCode)
                    .put("warehouseCode", warehouseCode)
                    .put("toOfficeCode", toOfficeCode)
                    .put("toWarehouseCode", toWarehouseCode)
                    .put("description", description)
                    .put("lines", linesJson);
        }
        JSONObject json = new JSONObject()
                .put("orderGuid", orderGuid)
                .put("customerCode", customerCode)
                .put("companyCode", companyCode)
                .put("officeCode", officeCode)
                .put("wareHouseCode", warehouseCode)
                .put("orderDate", orderDate)
                .put("description", description)
                .put("databaseName", databaseName)
                .put("lines", linesJson);
        if (online) {
            json.put("stockControl", stockControl);
        }
        return json;
    }
}
