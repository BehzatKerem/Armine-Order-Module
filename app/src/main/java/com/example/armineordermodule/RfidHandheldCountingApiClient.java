package com.example.armineordermodule;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * GET /api/FrogMobileRFIDHandheldCounting/{sayimKodu}: kod gecerli ve sayim acik mi;
 *     ad / ofis / depo bilgisini doner (sadece gosterim).
 * POST /api/FrogMobileRFIDHandheldCounting/Save: okutulan EPC'ler, sayim kodu ile.
 * Authorization: Bearer {token}
 */
public final class RfidHandheldCountingApiClient {

    private static final String PATH_PREFIX = "/api/FrogMobileRFIDHandheldCounting/";
    private static final String SAVE_PATH = "/api/FrogMobileRFIDHandheldCounting/Save";
    private static final MediaType JSON_MEDIA_TYPE = MediaType.get("application/json; charset=utf-8");

    /**
     * Parca gonderimi icin: sunucu ayni sayima gelen istekleri kilitle sirayla isler; diger
     * terminal gonderirken istek sirada bekleyebilir. Sunucudaki kilit beklemesi bundan kisa
     * tutulur ve dolunca 503 doner. Baglanti havuzu ortak istemci ile paylasilir.
     */
    private static final OkHttpClient SEND_CLIENT = ApiHttpClient.get().newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .build();

    private RfidHandheldCountingApiClient() {
    }

    public interface CallbackResult {
        void onSuccess(RfidHandheldCounting counting);

        void onError(String message);
    }

    public interface SendCallback {
        void onSuccess();

        /**
         * @param retryable true: ag/zaman asimi, 5xx (503 kilit dahil) veya JSON olmayan yanit.
         *                  Ayni parca aynen tekrar gonderilebilir (sunucu tekrar parcayi atlar).
         *                  false: 400/401/403/404/409 vb.; tekrar denemek ise yaramaz.
         * @param countingClosed true: 409; sayim kapatilmis ya da Nebim'e gonderilmis.
         *                       Kalan parcalar bu sayima artik gonderilemez.
         */
        void onError(String message, boolean retryable, boolean countingClosed);
    }

    public static void fetchByCode(String serverUrl, String token, String countingCode,
                                   CallbackResult callback) {
        Handler mainHandler = new Handler(Looper.getMainLooper());

        if (TextUtils.isEmpty(token)) {
            mainHandler.post(() -> callback.onError("Oturum bulunamadi. Tekrar giris yapin."));
            return;
        }
        if (TextUtils.isEmpty(countingCode)) {
            mainHandler.post(() -> callback.onError("Sayim kodu gerekli."));
            return;
        }

        String trimmedCode = countingCode.trim();
        Request request;
        try {
            String url = buildUrl(serverUrl, trimmedCode);
            request = new Request.Builder()
                    .url(url)
                    .get()
                    .addHeader("Authorization", "Bearer " + token)
                    .build();
        } catch (Exception e) {
            mainHandler.post(() -> callback.onError("Sunucu adresi gecersiz."));
            return;
        }

        ApiHttpClient.get().newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                mainHandler.post(() -> callback.onError(
                        "Sunucuya baglanilamadi. Internet baglantinizi ve sunucu adresini kontrol edin."));
            }

            @Override
            public void onResponse(Call call, Response response) {
                String bodyString;
                try {
                    bodyString = response.body() != null ? response.body().string() : "";
                } catch (IOException e) {
                    mainHandler.post(() -> callback.onError("Sunucu yaniti okunamadi."));
                    return;
                } finally {
                    response.close();
                }

                if (response.code() == 401 || response.code() == 403) {
                    mainHandler.post(() -> callback.onError("Oturum gecersiz. Tekrar giris yapin."));
                    return;
                }

                ParsedResponse parsed = parseResponse(response.code(), bodyString, trimmedCode);
                mainHandler.post(() -> {
                    if (parsed.success && parsed.counting != null) {
                        callback.onSuccess(parsed.counting);
                    } else {
                        callback.onError(parsed.message);
                    }
                });
            }
        });
    }

    public static void sendChunk(String serverUrl, String token, String countingCode,
                                 JSONObject chunkJson, SendCallback callback) {
        Handler mainHandler = new Handler(Looper.getMainLooper());

        if (TextUtils.isEmpty(token)) {
            mainHandler.post(() -> callback.onError("Oturum bulunamadi. Tekrar giris yapin.", false, false));
            return;
        }
        if (TextUtils.isEmpty(countingCode) || chunkJson == null) {
            mainHandler.post(() -> callback.onError("Gonderim verisi eksik.", false, false));
            return;
        }

        String trimmedCode = countingCode.trim();
        Request request;
        try {
            String url = buildSaveUrl(serverUrl);
            RequestBody body = RequestBody.create(chunkJson.toString(), JSON_MEDIA_TYPE);
            request = new Request.Builder()
                    .url(url)
                    .post(body)
                    .addHeader("Authorization", "Bearer " + token)
                    .addHeader("Content-Type", "application/json")
                    .build();
        } catch (Exception e) {
            mainHandler.post(() -> callback.onError("Sunucu adresi gecersiz.", false, false));
            return;
        }

        SEND_CLIENT.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                mainHandler.post(() -> callback.onError(
                        "Sunucuya baglanilamadi. Internet baglantinizi ve sunucu adresini kontrol edin.",
                        true, false));
            }

            @Override
            public void onResponse(Call call, Response response) {
                String bodyString;
                try {
                    bodyString = response.body() != null ? response.body().string() : "";
                } catch (IOException e) {
                    mainHandler.post(() -> callback.onError("Sunucu yaniti okunamadi.", true, false));
                    return;
                } finally {
                    response.close();
                }

                SendResult result = parseSendResponse(response.code(), bodyString);
                mainHandler.post(() -> {
                    if (result == null) {
                        callback.onSuccess();
                    } else {
                        callback.onError(result.message, result.retryable, result.countingClosed);
                    }
                });
            }
        });
    }

    private static String buildUrl(String serverUrl, String countingCode) {
        String base = ServerPreferences.normalizeServerForAndroidClient(serverUrl);
        if (TextUtils.isEmpty(base)) {
            throw new IllegalArgumentException("Empty server url");
        }
        return base + PATH_PREFIX + Uri.encode(countingCode);
    }

    private static String buildSaveUrl(String serverUrl) {
        String base = ServerPreferences.normalizeServerForAndroidClient(serverUrl);
        if (TextUtils.isEmpty(base)) {
            throw new IllegalArgumentException("Empty server url");
        }
        return base + SAVE_PATH;
    }

    /**
     * Sozlesme: 200 + {"success": true, "data": {countingCode, batchName, officeCode,
     * warehouseCode}} -> sayim acik. 404 (bulunamadi) / 409 (kapali) + "message" -> hata,
     * mesaj kullaniciya aynen gosterilir. Sayim ancak 2xx + success:true + data ile gecerli.
     */
    private static ParsedResponse parseResponse(int httpCode, String body, String countingCode) {
        ParsedResponse parsed = new ParsedResponse();
        boolean httpOk = httpCode >= 200 && httpCode < 300;

        JSONObject json = null;
        if (!TextUtils.isEmpty(body)) {
            try {
                json = new JSONObject(body);
            } catch (JSONException ignored) {
                // JSON degil (proxy/HTML sayfasi vb.)
            }
        }

        String message = json != null ? json.optString("message", "").trim() : "";
        JSONObject data = json != null ? json.optJSONObject("data") : null;

        if (httpOk && json != null && json.optBoolean("success", false) && data != null) {
            parsed.success = true;
            parsed.counting = RfidHandheldCounting.fromApiInfo(data, countingCode);
            return parsed;
        }

        parsed.success = false;
        if (!TextUtils.isEmpty(message)) {
            parsed.message = message;
        } else if (httpCode == 404) {
            parsed.message = "Sayim bulunamadi. Kodu kontrol edin.";
        } else if (httpCode == 409) {
            parsed.message = "Bu sayim kapatilmis.";
        } else if (httpOk) {
            parsed.message = json == null
                    ? "Sunucu yaniti anlasilamadi."
                    : "Sayim bilgisi alinamadi.";
        } else {
            parsed.message = "Sunucu hatasi (" + httpCode + ")";
        }
        return parsed;
    }

    private static final class SendResult {
        final String message;
        final boolean retryable;
        final boolean countingClosed;

        SendResult(String message, boolean retryable) {
            this(message, retryable, false);
        }

        SendResult(String message, boolean retryable, boolean countingClosed) {
            this.message = message;
            this.retryable = retryable;
            this.countingClosed = countingClosed;
        }
    }

    /**
     * Basariliysa null, degilse hata.
     * Parca ancak 2xx + JSON + "success": true ile basarili sayilir. Aksi halde
     * (bos yanit, HTML sayfasi, success alani yok) parca gonderilmemis kabul edilir;
     * boylece yanlis sunucu/proxy yanitinda lokal sayim silinmez.
     * Sunucu sozlesmesi: 5xx (503 kilit dahil) ve JSON olmayan yanit -> ayni parca tekrar
     * gonderilebilir; 400/401/403/404/409 -> tekrar denemek ise yaramaz.
     */
    private static SendResult parseSendResponse(int httpCode, String body) {
        boolean httpOk = httpCode >= 200 && httpCode < 300;
        boolean authError = httpCode == 401 || httpCode == 403;
        boolean serverError = httpCode >= 500;

        JSONObject json = null;
        if (!TextUtils.isEmpty(body)) {
            try {
                json = new JSONObject(body);
            } catch (JSONException ignored) {
                // JSON degil (proxy/HTML sayfasi vb.)
            }
        }

        if (json != null && httpOk && json.optBoolean("success", false)) {
            return null;
        }

        String message = json != null ? json.optString("message", "").trim() : "";
        if (authError) {
            return new SendResult(TextUtils.isEmpty(message)
                    ? "Oturum gecersiz. Tekrar giris yapin." : message, false);
        }
        if (json == null) {
            // Bos/JSON olmayan yanit: ag veya proxy sorunu; ayni parca guvenle tekrar gonderilir.
            String fallback = TextUtils.isEmpty(body)
                    ? (httpOk ? "Sunucudan bos yanit alindi." : "Sunucu hatasi (" + httpCode + ")")
                    : (httpOk ? "Sunucu yaniti anlasilamadi." : "Sunucu hatasi (" + httpCode + ")");
            return new SendResult(fallback, true);
        }
        if (httpCode == 409) {
            return new SendResult(TextUtils.isEmpty(message) ? "Sayim kapatilmis." : message,
                    false, true);
        }
        if (TextUtils.isEmpty(message)) {
            message = httpOk ? "Parca gonderilemedi." : "Sunucu hatasi (" + httpCode + ")";
        }
        return new SendResult(message, serverError);
    }

    private static class ParsedResponse {
        boolean success;
        String message = "";
        RfidHandheldCounting counting;
    }
}
