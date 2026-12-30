package com.example.armineordermodule;

import android.content.Context;

import androidx.annotation.Nullable;

import com.example.armineordermodule.OfflineDao.AddResult;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Online sipariste barkod ekleme ve adet degistirme. Bloklar; arka plan thread'inden cagrilir.
 *
 * Sunucuya yalnizca gerektiginde gidilir: barkod sipariste yoksa veya bilinen stok yetmiyorsa
 * (bu arada stok girisi olmus olabilir).
 */
final class OnlineOrderScan {

    static final class Outcome {
        /** Sunucuya ulasilamadiysa {@code null}; {@link #error} doludur. */
        @Nullable
        AddResult result;
        @Nullable
        String error;
        /** STOCK_LIMIT sonucunda urun ve sipariste simdiki toplam adedi. */
        @Nullable
        OfflineOrderLine product;
        int orderedQty;
    }

    private interface Change {
        AddResult apply(@Nullable OfflineOrderLine product);
    }

    private OnlineOrderScan() {
    }

    /** @param cancelled ekran kapatildiysa true; sorgudan donen barkod siparise yazilmaz. */
    static Outcome add(Context context, String orderId, String barcode, int qty,
                       AtomicBoolean cancelled) {
        OfflineDao dao = OfflineDatabase.dao(context);
        return run(context, dao, orderId, barcode, cancelled,
                product -> dao.addOnlineScan(orderId, barcode, product, qty));
    }

    static Outcome setQty(Context context, String orderId, String barcode, int qty,
                          AtomicBoolean cancelled) {
        OfflineDao dao = OfflineDatabase.dao(context);
        return run(context, dao, orderId, barcode, cancelled, product -> {
            if (product != null) {
                dao.updateStock(orderId, product);
            }
            return dao.setQty(orderId, barcode, qty);
        });
    }

    private static Outcome run(Context context, OfflineDao dao, String orderId, String barcode,
                               AtomicBoolean cancelled, Change change) {
        Outcome outcome = new Outcome();
        outcome.result = change.apply(null);
        if (outcome.result != AddResult.NOT_FOUND && outcome.result != AddResult.STOCK_LIMIT) {
            return outcome;
        }

        OfflineOrder order = dao.getOrder(orderId);
        if (order == null) {
            outcome.result = AddResult.LOCKED;
            return outcome;
        }
        OfflineApiClient.Result response = fetch(context, order, barcode);
        if (cancelled.get()) {
            outcome.result = AddResult.LOCKED;
            return outcome;
        }
        if (response.success) {
            if (!response.data.optBoolean("found", false)) {
                outcome.result = AddResult.NOT_FOUND;
                return outcome;
            }
            OfflineOrderLine product = parseProduct(response.data);
            product.barcode = barcode;
            outcome.product = product;
            outcome.result = change.apply(product);
        } else if (outcome.result == AddResult.STOCK_LIMIT) {
            // Guncel stok ogrenilemedi: bilinen stok gecerli sayilir.
            outcome.product = dao.getLine(orderId, barcode);
        } else {
            outcome.result = null;
            outcome.error = response.message;
            return outcome;
        }
        if (outcome.result == AddResult.STOCK_LIMIT && outcome.product != null) {
            outcome.orderedQty = dao.variantQty(orderId, outcome.product);
        }
        return outcome;
    }

    private static OfflineApiClient.Result fetch(Context context, OfflineOrder order,
                                                 String barcode) {
        if (!NetworkStatus.isOnline(context)) {
            OfflineApiClient.Result result = new OfflineApiClient.Result();
            result.message = context.getString(R.string.offline_error_connection);
            return result;
        }
        try {
            return OfflineApiClient.query(context, OfflineApiClient.ONLINE_PRODUCT, new JSONObject()
                    .put("databaseName", order.databaseName)
                    .put("barcode", barcode)
                    .put("officeCode", order.officeCode)
                    .put("warehouseCode", order.warehouseCode));
        } catch (JSONException e) {
            OfflineApiClient.Result result = new OfflineApiClient.Result();
            result.message = String.valueOf(e.getMessage());
            return result;
        }
    }

    /** GetProduct yaniti veya WholesaleCreate'in {@code stockIssues} satiri. */
    static OfflineOrderLine parseProduct(JSONObject json) {
        OfflineOrderLine product = new OfflineOrderLine();
        product.itemCode = OfflineApiClient.string(json, "itemCode");
        product.itemDescription = OfflineApiClient.string(json, "productName");
        product.colorCode = OfflineApiClient.string(json, "colorCode");
        product.itemDim1Code = OfflineApiClient.string(json, "itemDim1Code");
        product.availableQty = json.optDouble("availableQty", 0);
        return product;
    }
}
