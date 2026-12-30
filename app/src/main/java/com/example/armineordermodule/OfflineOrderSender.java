package com.example.armineordermodule;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Bekleyen siparisleri sunucuya gonderir. Tum gonderimler tek thread'de sirayla calisir; ayni
 * siparis cihazdan ayni anda iki kez gonderilemez. Sonuc, ekran kapansa da veritabanina yazilir.
 */
final class OfflineOrderSender {

    enum Outcome {
        /** Nebim'e aktarildi. */
        SENT,
        /** Sunucu (400) veya Nebim (Failed) reddetti. Siparis duzeltilip tekrar gonderilebilir. */
        REJECTED,
        /** Sunucuda kayitli, Nebim'de olusup olusmadigi bilinmiyor (Unknown). Merkez kontrol eder. */
        REVIEW,
        /** 409: siparis su an isleniyor veya veritabani uyusmuyor. Daha sonra tekrar denenir. */
        CONFLICT,
        /** Sunucu bu istegi islemedi (baglanti yok, oturum gecersiz, endpoint yok). */
        NOT_PROCESSED,
        /** Sunucuya gitti ama sonucu bilinmiyor. Siparis kilitli kalir, tekrar gonderilir. */
        UNKNOWN
    }

    static final class Summary {
        int sent;
        int total;
        /** Son siparis kesin reddedildi: duzeltilip yeniden gonderilebilir. */
        boolean rejected;
        @Nullable
        String error;
    }

    interface Callback {
        /** Ana thread'de cagrilir. */
        void onFinished(Summary summary);
    }

    private static final Executor EXECUTOR = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "offline-send"));

    private OfflineOrderSender() {
    }

    static void send(Context context, String localId, Callback callback) {
        run(context, localId, false, false, callback);
    }

    static void sendAllPending(Context context, boolean online, boolean transfer,
                               Callback callback) {
        run(context, null, online, transfer, callback);
    }

    private static void run(Context context, @Nullable String localId, boolean online,
                            boolean transfer, Callback callback) {
        Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            OfflineDao dao = OfflineDatabase.dao(app);
            List<String> ids = localId != null
                    ? java.util.Collections.singletonList(localId)
                    : dao.getPendingOrderIds(AuthPreferences.getOwnerKey(app), online, transfer);
            Summary summary = new Summary();
            summary.total = ids.size();
            for (String id : ids) {
                Outcome outcome = sendOne(app, dao, id, summary);
                summary.rejected = outcome == Outcome.REJECTED;
                if (outcome == Outcome.SENT) {
                    summary.sent++;
                } else if (outcome == Outcome.NOT_PROCESSED) {
                    break; // Baglanti veya oturum sorunu: kalanlar da ayni hatayi alir.
                }
            }
            new Handler(Looper.getMainLooper()).post(() -> callback.onFinished(summary));
        });
    }

    private static Outcome sendOne(Context app, OfflineDao dao, String localId, Summary summary) {
        OfflineOrder order = dao.beginSend(localId);
        if (order == null) {
            // Bu arada gonderilmis olabilir (ayni siparise iki kez basildi).
            OfflineOrder current = dao.getOrder(localId);
            return current != null && current.isSent() ? Outcome.SENT : Outcome.REJECTED;
        }

        OfflineApiClient.Result result;
        try {
            result = OfflineApiClient.post(app, endpoint(order),
                    order.toApiJson(dao.getLines(localId)));
        } catch (JSONException e) {
            result = new OfflineApiClient.Result();
            result.message = String.valueOf(e.getMessage());
        }

        String nebimStatus = result.success ? OfflineApiClient.string(result.data, "status") : "";
        Outcome outcome = classify(result.httpCode, result.reachedServer, nebimStatus);
        if (outcome == Outcome.SENT) {
            dao.markSent(localId, result.data.optInt("headerId", 0));
            return outcome;
        }
        if (outcome == Outcome.REVIEW) {
            String review = app.getString(order.transfer
                    ? R.string.transfer_error_review : R.string.offline_error_review);
            summary.error = review;
            dao.markReview(localId, result.data.optInt("headerId", 0), review);
            return outcome;
        }
        if (order.online && outcome == Outcome.REJECTED && result.success) {
            saveStockIssues(dao, localId, result.data.optJSONArray("stockIssues"));
        }
        // 200 yanitinda message sabittir; Nebim'in hatasi statusMessage alanindadir.
        String message = result.success
                ? OfflineApiClient.string(result.data, "statusMessage") : result.message;
        if (TextUtils.isEmpty(message)) {
            message = app.getString(order.transfer
                    ? R.string.transfer_error_not_confirmed : R.string.offline_error_not_confirmed);
        }
        summary.error = message;
        dao.updateSendState(localId, uncertainAfter(outcome, order.sendUncertain), message);
        return outcome;
    }

    private static String endpoint(OfflineOrder order) {
        if (order.transfer) {
            return OfflineApiClient.TRANSFER_CREATE;
        }
        return order.online ? OfflineApiClient.ONLINE_ORDER_CREATE : OfflineApiClient.ORDER_CREATE;
    }

    /** Yetmeyen urunlerin guncel stogunu satirlara yazar; okutma ekrani bunlari kirmizi gosterir. */
    private static void saveStockIssues(OfflineDao dao, String localId, @Nullable JSONArray issues) {
        for (int i = 0; issues != null && i < issues.length(); i++) {
            JSONObject issue = issues.optJSONObject(i);
            if (issue != null) {
                dao.updateStock(localId, OnlineOrderScan.parseProduct(issue));
            }
        }
    }

    /** @param nebimStatus basarili yanittaki {@code data.status}; yoksa bos. */
    static Outcome classify(int httpCode, boolean reachedServer, String nebimStatus) {
        if (httpCode >= 200 && httpCode < 300) {
            switch (nebimStatus) {
                case "Sent":
                    return Outcome.SENT;
                case "Failed":
                    return Outcome.REJECTED;
                case "Unknown":
                    return Outcome.REVIEW;
                default:
                    return Outcome.UNKNOWN;
            }
        }
        if (!reachedServer || httpCode == 401 || httpCode == 403 || httpCode == 404) {
            return Outcome.NOT_PROCESSED;
        }
        if (httpCode == 409) {
            return Outcome.CONFLICT;
        }
        return httpCode == 400 ? Outcome.REJECTED : Outcome.UNKNOWN;
    }

    /** Islenmeyen bir deneme, onceki denemeden kalan belirsizligi ortadan kaldirmaz. */
    static boolean uncertainAfter(Outcome outcome, boolean wasUncertain) {
        switch (outcome) {
            case UNKNOWN:
                return true;
            case NOT_PROCESSED:
            case CONFLICT:
                return wasUncertain;
            default:
                return false;
        }
    }
}
