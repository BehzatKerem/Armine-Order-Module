package com.example.armineordermodule;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Depo transferini Nebim'e gonderir ve sonucu cihazdaki kayda yazar.
 * Okutma ekranindaki "Kaydet ve Gonder" ile listedeki "Tekrar Aktar" ayni yolu kullanir.
 *
 * EPC listesi {@link WarehouseTransferRequest#CHUNK_SIZE}'lik parcalara bolunup sirayla
 * gonderilir; butun parcalar ayni transferGuid'i tasir. Her basarili parcadan sonra ilerleme
 * cihaza yazilir ({@link WarehouseTransfer#sendNextChunkIndex}), kopan gonderim kaldigi
 * parcadan devam eder. Sunucu son parca gelince parcalari birlestirip Nebim'e aktarir.
 *
 * - Ag hatasi / zaman asimi / 5xx: ayni parca {@link #MAX_CHUNK_RETRIES} kez tekrar denenir.
 * - Ayni parca tekrar giderse sunucu isDuplicateChunk doner; sonraki parcaya gecilir.
 * - 409: tekrar denenmez, kullaniciya hata gosterilir.
 * - Son parcada 400 + missingChunkIndexes: eksik parcalar gonderilir, son parca tekrar yollanir.
 * - Son parcada Nebim hatasi: ilerleme son parcada kalir; "Tekrar Aktar" son parcayi
 *   ayni icerikle yeniden gonderir.
 *
 * Hata olursa kayit silinmez; mesaj {@link WarehouseTransfer#lastSendError} alanina yazilir.
 */
public final class WarehouseTransferSender {

    private static final String TAG = "WarehouseTransferSend";
    private static final int MAX_CHUNK_RETRIES = 3;
    private static final long RETRY_BASE_DELAY_MS = 2000L;

    public interface Callback {
        void onSuccess(WarehouseTransferCreateApiClient.CreateResult result, WarehouseTransfer saved);

        void onError(String message, WarehouseTransfer saved);

        /** Bir parca gonderilmeden once cagrilir (ana thread). retryAttempt 0 ise ilk deneme. */
        default void onProgress(int chunkIndex, int chunkCount, int retryAttempt) {
        }
    }

    private WarehouseTransferSender() {
    }

    public static void send(Context context, WarehouseTransfer transfer, Callback callback) {
        Context app = context.getApplicationContext();
        if (transfer == null || TextUtils.isEmpty(transfer.transferGuid)) {
            callback.onError(app.getString(R.string.warehouse_transfer_send_failed), transfer);
            return;
        }
        final String guid = transfer.transferGuid;

        if (transfer.isNebimSend) {
            callback.onError(app.getString(R.string.warehouse_transfer_sent_locked), transfer);
            return;
        }
        if (transfer.epcs.isEmpty()) {
            fail(app, guid, app.getString(R.string.warehouse_transfer_products_required), callback);
            return;
        }

        String serverUrl = ServerPreferences.getServerUrl(app);
        if (TextUtils.isEmpty(serverUrl)) {
            fail(app, guid, app.getString(R.string.server_url_missing), callback);
            return;
        }
        String token = AuthPreferences.getToken(app);
        if (TextUtils.isEmpty(token) || !AuthPreferences.hasValidSession(app)) {
            fail(app, guid, app.getString(R.string.warehouses_session_required), callback);
            return;
        }
        String databaseName = AuthPreferences.getDefaultDatabase(app);
        if (TextUtils.isEmpty(databaseName)) {
            fail(app, guid, app.getString(R.string.warehouses_database_missing), callback);
            return;
        }
        String companyCode = AuthPreferences.getCompanyCode(app);
        if (TextUtils.isEmpty(companyCode)) {
            fail(app, guid, app.getString(R.string.warehouse_transfer_company_missing), callback);
            return;
        }

        new Session(app, transfer, serverUrl, token, databaseName, companyCode, callback).start();
    }

    private static void fail(Context app, String guid, String message, Callback callback) {
        WarehouseTransfer saved = WarehouseTransferStore.findByGuid(app, guid);
        if (saved != null && !saved.isNebimSend) {
            saved.lastSendError = message;
            saved.lastSendAttemptMillis = System.currentTimeMillis();
            WarehouseTransferStore.upsert(app, saved);
        }
        callback.onError(message, saved);
    }

    /** Tek bir gonderim denemesi: parcalari sirayla yollar. Ana thread'de calisir. */
    private static final class Session {
        private final Context app;
        private final String guid;
        private final List<String> epcs;
        private final WarehouseTransfer header;
        private final String serverUrl;
        private final String token;
        private final String databaseName;
        private final String companyCode;
        private final Callback callback;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final int chunkCount;

        /** Son parcadan once gonderilecek eksik parcalar (sunucunun missingChunkIndexes listesi). */
        private final Deque<Integer> missingQueue = new ArrayDeque<>();
        private boolean missingRecoveryUsed;
        private int retryAttempt;

        Session(Context app, WarehouseTransfer transfer, String serverUrl, String token,
                String databaseName, String companyCode, Callback callback) {
            this.app = app;
            this.guid = transfer.transferGuid;
            // Gonderim sirasinda liste degismesin diye kopya alinir.
            this.epcs = new ArrayList<>(transfer.epcs);
            this.header = transfer;
            this.serverUrl = serverUrl;
            this.token = token;
            this.databaseName = databaseName;
            this.companyCode = companyCode;
            this.callback = callback;
            this.chunkCount = WarehouseTransferRequest.chunkCountFor(epcs.size());
        }

        void start() {
            WarehouseTransfer saved = WarehouseTransferStore.findByGuid(app, guid);
            int next = 1;
            if (saved != null && saved.sendChunkCount == chunkCount
                    && saved.sendNextChunkIndex >= 1 && saved.sendNextChunkIndex <= chunkCount) {
                next = saved.sendNextChunkIndex;
            }
            // Gonderim basladi: kayit duzenlemeye kapanir (WarehouseTransfer#isEditLocked).
            saveProgress(next);
            sendChunk(next);
        }

        private void sendChunk(int chunkIndex) {
            boolean last = chunkIndex == chunkCount;
            JSONObject json;
            try {
                json = WarehouseTransferRequest.toApiJson(
                        guid,
                        companyCode,
                        header.description,
                        header.officeCode,
                        header.warehouseCode,
                        header.toOfficeCode,
                        header.toWarehouseCode,
                        databaseName,
                        WarehouseTransferRequest.chunkEpcs(epcs, chunkIndex),
                        chunkIndex,
                        chunkCount,
                        last);
            } catch (JSONException e) {
                fail(app, guid, app.getString(R.string.warehouse_transfer_json_failed), callback);
                return;
            }

            callback.onProgress(chunkIndex, chunkCount, retryAttempt);
            WarehouseTransferCreateApiClient.sendChunk(serverUrl, token, json,
                    response -> handleResponse(chunkIndex, last, response));
        }

        private void handleResponse(int chunkIndex, boolean last,
                                    WarehouseTransferCreateApiClient.ChunkResponse response) {
            switch (response.outcome) {
                case ACCEPTED:
                    retryAttempt = 0;
                    onAccepted(chunkIndex, last, response);
                    return;
                case RETRYABLE:
                    if (retryAttempt < MAX_CHUNK_RETRIES) {
                        retryAttempt++;
                        long delay = RETRY_BASE_DELAY_MS << (retryAttempt - 1);
                        Log.w(TAG, "Parca " + chunkIndex + "/" + chunkCount + " tekrar denenecek ("
                                + retryAttempt + "/" + MAX_CHUNK_RETRIES + "): " + response.message);
                        handler.postDelayed(() -> sendChunk(chunkIndex), delay);
                        return;
                    }
                    failWith(response.message);
                    return;
                case MISSING_CHUNKS:
                    if (last && !missingRecoveryUsed) {
                        missingRecoveryUsed = true;
                        for (int index : response.missingChunkIndexes) {
                            if (index >= 1 && index < chunkCount) {
                                missingQueue.add(index);
                            }
                        }
                        Log.w(TAG, "Eksik parcalar: " + missingQueue + "; ardindan son parca tekrar");
                        retryAttempt = 0;
                        sendChunk(missingQueue.isEmpty() ? chunkCount : missingQueue.poll());
                        return;
                    }
                    failWith(response.message);
                    return;
                case CONFLICT:
                case FAILED:
                default:
                    failWith(response.message);
            }
        }

        private void onAccepted(int chunkIndex, boolean last,
                                WarehouseTransferCreateApiClient.ChunkResponse response) {
            WarehouseTransferCreateApiClient.CreateResult result = response.result;
            if (result != null && result.isTransferDone()) {
                if (!last && result.isNebimSend && !result.alreadySent && !response.isDuplicateChunk) {
                    // Sunucu ara parcayi tek basina Nebim'e aktardi: parcali gonderimi bilmeyen eski API.
                    // Kalan parcalar gonderilmez; aksi halde her parca ayri transfer olur.
                    failWith(app.getString(R.string.warehouse_transfer_chunk_unsupported));
                    return;
                }
                finishSuccess(result);
                return;
            }
            if (last) {
                // Son parca alindi ama Nebim aktarimi olmadi. Ilerleme son parcada kalir;
                // tekrar gonderimde son parca ayni icerikle yollanir.
                String message = result != null && !TextUtils.isEmpty(result.message)
                        ? result.message
                        : app.getString(R.string.warehouse_transfer_nebim_failed);
                failWith(message);
                return;
            }

            if (!missingQueue.isEmpty()) {
                sendChunk(missingQueue.poll());
                return;
            }
            if (missingRecoveryUsed) {
                // Eksik parcalar tamamlandi; son parca tekrar gonderilir.
                sendChunk(chunkCount);
                return;
            }
            int next = chunkIndex + 1;
            saveProgress(next);
            sendChunk(next);
        }

        private void saveProgress(int nextChunkIndex) {
            WarehouseTransfer saved = WarehouseTransferStore.findByGuid(app, guid);
            if (saved == null || saved.isNebimSend) {
                return;
            }
            saved.sendChunkCount = chunkCount;
            saved.sendNextChunkIndex = nextChunkIndex;
            WarehouseTransferStore.upsert(app, saved);
        }

        private void finishSuccess(WarehouseTransferCreateApiClient.CreateResult result) {
            WarehouseTransfer saved = WarehouseTransferStore.findByGuid(app, guid);
            if (saved != null) {
                saved.isNebimSend = true;
                saved.lastSendError = "";
                saved.lastSendAttemptMillis = System.currentTimeMillis();
                saved.sendChunkCount = 0;
                saved.sendNextChunkIndex = 0;
                if (result.headerId > 0) {
                    saved.headerId = result.headerId;
                }
                WarehouseTransferStore.upsert(app, saved);
            }
            callback.onSuccess(result, saved);
        }

        private void failWith(String message) {
            fail(app, guid, !TextUtils.isEmpty(message)
                    ? message
                    : app.getString(R.string.warehouse_transfer_send_failed), callback);
        }
    }
}
