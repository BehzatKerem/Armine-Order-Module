package com.example.armineordermodule;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * POST /api/FrogMobileHandheldWarehouse/CreateWarehouseTransfer — tek bir parca gonderir.
 * Parcalarin sirasi ve tekrar denemesi {@link WarehouseTransferSender}'dadir.
 *
 * Sunucu sozlesmesi:
 * - Basari (2xx, success=true). Ayni parca tekrar gelirse isDuplicateChunk=true; sonraki parcaya gecilir.
 * - Son parcanin cevabi Nebim sonucunu tasir: isNebimSend veya alreadySent.
 * - 409: chunkCount veya baslik alanlari onceki parcalardan farkli. Tekrar denenmez.
 * - 400 + missingChunkIndexes: son parca geldiginde eksik parca var.
 */
public final class WarehouseTransferCreateApiClient {

    private static final String TAG = "WarehouseTransferApi";
    private static final String CREATE_PATH =
            "/api/FrogMobileHandheldWarehouse/CreateWarehouseTransfer";
    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    private WarehouseTransferCreateApiClient() {
    }

    public static final class CreateResult {
        public final String message;
        public final String transferGuid;
        public final int headerId;
        public final boolean isNebimSend;
        public final boolean alreadySent;

        public CreateResult(String message, String transferGuid, int headerId,
                            boolean isNebimSend, boolean alreadySent) {
            this.message = message != null ? message : "";
            this.transferGuid = transferGuid != null ? transferGuid : "";
            this.headerId = headerId;
            this.isNebimSend = isNebimSend;
            this.alreadySent = alreadySent;
        }

        public boolean isTransferDone() {
            return isNebimSend || alreadySent;
        }
    }

    public enum Outcome {
        /** Parca kabul edildi (tekrar gelen parca dahil). */
        ACCEPTED,
        /** Ag hatasi, zaman asimi veya 5xx: ayni parca tekrar denenebilir. */
        RETRYABLE,
        /** 409: icerik veya baslik onceki parcalarla celisiyor. Tekrar denenmez. */
        CONFLICT,
        /** 400 + missingChunkIndexes: eksik parcalar gonderilip son parca tekrar yollanir. */
        MISSING_CHUNKS,
        /** Diger hatalar (400, 401/403, anlasilamayan yanit). */
        FAILED
    }

    public static final class ChunkResponse {
        public Outcome outcome = Outcome.FAILED;
        public String message = "";
        public boolean isDuplicateChunk;
        /** ACCEPTED'ta dolu; son parcada Nebim sonucunu tasir. */
        public CreateResult result;
        public List<Integer> missingChunkIndexes = Collections.emptyList();
    }

    public interface Callback {
        void onResponse(ChunkResponse response);
    }

    public static void sendChunk(String serverUrl, String token, JSONObject requestJson, Callback callback) {
        Handler mainHandler = new Handler(Looper.getMainLooper());

        if (TextUtils.isEmpty(token)) {
            mainHandler.post(() -> callback.onResponse(
                    failed("Oturum bulunamadi. Tekrar giris yapin.")));
            return;
        }
        if (requestJson == null) {
            mainHandler.post(() -> callback.onResponse(failed("Gonderim verisi eksik.")));
            return;
        }

        Request request;
        try {
            String url = buildUrl(serverUrl);
            String bodyText = requestJson.toString();
            RequestBody body = RequestBody.create(bodyText, JSON_MEDIA_TYPE);
            request = new Request.Builder()
                    .url(url)
                    .post(body)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Authorization", "Bearer " + token)
                    .build();
            Log.d(TAG, "CreateWarehouseTransfer POST " + url
                    + " chunk=" + requestJson.optInt("chunkIndex")
                    + "/" + requestJson.optInt("chunkCount")
                    + " last=" + requestJson.optBoolean("isLastChunk")
                    + " bytes=" + bodyText.length());
        } catch (Exception e) {
            mainHandler.post(() -> callback.onResponse(failed("Sunucu adresi gecersiz.")));
            return;
        }

        ApiHttpClient.getLongRunning().newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.e(TAG, "CreateWarehouseTransfer network fail", e);
                ChunkResponse response = new ChunkResponse();
                response.outcome = Outcome.RETRYABLE;
                response.message =
                        "Sunucuya baglanilamadi. Internet baglantinizi ve sunucu adresini kontrol edin.";
                mainHandler.post(() -> callback.onResponse(response));
            }

            @Override
            public void onResponse(Call call, Response response) {
                String bodyString;
                try {
                    bodyString = response.body() != null ? response.body().string() : "";
                } catch (IOException e) {
                    ChunkResponse retry = new ChunkResponse();
                    retry.outcome = Outcome.RETRYABLE;
                    retry.message = "Sunucu yaniti okunamadi.";
                    mainHandler.post(() -> callback.onResponse(retry));
                    return;
                } finally {
                    response.close();
                }

                Log.d(TAG, "CreateWarehouseTransfer HTTP " + response.code()
                        + " body=" + truncate(bodyString, 1500));

                int code = response.code();
                ChunkResponse parsed;
                if (code == 401 || code == 403) {
                    parsed = failed("Bu islem yalnizca el terminali oturumu icindir. Tekrar giris yapin.");
                } else {
                    parsed = parseResponse(code, bodyString);
                }
                mainHandler.post(() -> callback.onResponse(parsed));
            }
        });
    }

    private static String buildUrl(String serverUrl) {
        String base = ServerPreferences.normalizeServerForAndroidClient(serverUrl);
        if (TextUtils.isEmpty(base)) {
            throw new IllegalArgumentException("Empty server url");
        }
        return base + CREATE_PATH;
    }

    static ChunkResponse parseResponse(int httpCode, String body) {
        ChunkResponse parsed = new ChunkResponse();
        boolean httpOk = httpCode >= 200 && httpCode < 300;

        JSONObject json = null;
        if (!TextUtils.isEmpty(body)) {
            try {
                json = new JSONObject(body);
            } catch (JSONException ignored) {
                // Asagida HTTP koduna gore mesaj uretilir.
            }
        }
        JSONObject data = json != null ? optObject(json, "data", "Data") : null;
        String message = json != null ? optString(json, "message", "Message") : "";
        if (TextUtils.isEmpty(message) && json != null && data == null) {
            // Bazi hata yanitlarinda mesaj data alaninda duz metin olarak gelir.
            message = optString(json, "data", "Data");
        }

        if (httpCode == 409) {
            parsed.outcome = Outcome.CONFLICT;
            parsed.message = !TextUtils.isEmpty(message)
                    ? message
                    : "Transfer bilgileri sunucudaki onceki parcalarla uyusmuyor (HTTP 409).";
            return parsed;
        }
        if (httpCode >= 500) {
            parsed.outcome = Outcome.RETRYABLE;
            parsed.message = !TextUtils.isEmpty(message) ? message : "Sunucu hatasi (" + httpCode + ")";
            return parsed;
        }
        if (json == null) {
            parsed.outcome = Outcome.FAILED;
            parsed.message = httpOk ? "Sunucu yaniti anlasilamadi." : defaultHttpError(httpCode);
            return parsed;
        }

        if (httpCode == 400) {
            List<Integer> missing = readMissingChunkIndexes(json, data);
            if (!missing.isEmpty()) {
                parsed.outcome = Outcome.MISSING_CHUNKS;
                parsed.missingChunkIndexes = missing;
                parsed.message = !TextUtils.isEmpty(message) ? message : "Eksik parca var.";
                return parsed;
            }
        }

        boolean flagSuccess = json.optBoolean("success", json.optBoolean("Success", false));
        if (!httpOk || !flagSuccess) {
            parsed.outcome = Outcome.FAILED;
            parsed.message = !TextUtils.isEmpty(message) ? message : defaultHttpError(httpCode);
            return parsed;
        }

        // Alanlar data icinde beklenir; ust seviyede gelirse de okunur.
        JSONObject src = data != null ? data : json;
        parsed.outcome = Outcome.ACCEPTED;
        parsed.message = message;
        parsed.isDuplicateChunk = optBool(src, json, "isDuplicateChunk", "IsDuplicateChunk");
        boolean isNebimSend = optBool(src, json, "isNebimSend", "IsNebimSend");
        boolean alreadySent = optBool(src, json, "alreadySent", "AlreadySent");
        String transferGuid = optString(src, "transferGuid", "TransferGuid");
        int headerId = src.has("headerId") ? src.optInt("headerId", 0) : src.optInt("HeaderId", 0);
        parsed.result = new CreateResult(message, transferGuid, headerId, isNebimSend, alreadySent);
        return parsed;
    }

    private static List<Integer> readMissingChunkIndexes(JSONObject json, JSONObject data) {
        JSONArray array = null;
        if (data != null) {
            array = optArray(data, "missingChunkIndexes", "MissingChunkIndexes");
        }
        if (array == null) {
            array = optArray(json, "missingChunkIndexes", "MissingChunkIndexes");
        }
        if (array == null) {
            return Collections.emptyList();
        }
        List<Integer> result = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            int index = array.optInt(i, 0);
            if (index > 0 && !result.contains(index)) {
                result.add(index);
            }
        }
        Collections.sort(result);
        return result;
    }

    private static ChunkResponse failed(String message) {
        ChunkResponse response = new ChunkResponse();
        response.outcome = Outcome.FAILED;
        response.message = message;
        return response;
    }

    private static String defaultHttpError(int httpCode) {
        if (httpCode == 400) {
            return "Depo transferi gonderilemedi (HTTP 400).";
        }
        if (httpCode >= 500) {
            return "Sunucu hatasi (" + httpCode + ")";
        }
        return "Depo transferi gonderilemedi (HTTP " + httpCode + ").";
    }

    private static JSONObject optObject(JSONObject json, String a, String b) {
        JSONObject value = json.optJSONObject(a);
        return value != null ? value : json.optJSONObject(b);
    }

    private static JSONArray optArray(JSONObject json, String a, String b) {
        JSONArray value = json.optJSONArray(a);
        return value != null ? value : json.optJSONArray(b);
    }

    private static boolean optBool(JSONObject primary, JSONObject fallback, String a, String b) {
        if (primary.has(a) || primary.has(b)) {
            return primary.optBoolean(a, primary.optBoolean(b, false));
        }
        return fallback.optBoolean(a, fallback.optBoolean(b, false));
    }

    private static String optString(JSONObject json, String a, String b) {
        String first = json.optString(a, "");
        if (!TextUtils.isEmpty(first) && !"null".equals(first)) {
            return first.trim();
        }
        String second = json.optString(b, "");
        if (!TextUtils.isEmpty(second) && !"null".equals(second)) {
            return second.trim();
        }
        return "";
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        if (value.length() <= max) {
            return value;
        }
        return value.substring(0, max) + "...";
    }
}
