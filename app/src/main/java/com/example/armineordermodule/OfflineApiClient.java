package com.example.armineordermodule;

import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Barkodlu terminalin sunucu cagrilari. Bloklar; arka plan thread'inden cagrilir.
 * Bkz. docs/OFFLINE_SIPARIS_API.md ve docs/BARKOD_TERMINAL_API.md.
 */
final class OfflineApiClient {

    static final String CUSTOMERS = "/api/FrogMobileHandheldOfflineWholesaleOrder/Customers";
    static final String BARCODES = "/api/FrogMobileHandheldOfflineWholesaleOrder/Barcodes";
    static final String ORDER_CREATE = "/api/FrogMobileHandheldOfflineWholesaleOrder/WholesaleCreate";
    static final String ONLINE_PRODUCT = "/api/FrogMobileBarcodeTerminal/GetProduct";
    static final String ONLINE_ORDER_CREATE = "/api/FrogMobileBarcodeTerminal/WholesaleCreate";

    static final String TRANSFER_CREATE = "/api/FrogMobileBarcodeTerminal/WarehouseTransferCreate";

    /** Kullanici okutma ekraninda beklerken yapilan sorgunun en uzun suresi. */
    private static final int QUICK_TIMEOUT_SECONDS = 15;
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private OfflineApiClient() {
    }

    static final class Result {
        /** 0: HTTP yaniti alinamadi. */
        int httpCode;
        /** Istek sunucuya ulasmis olabilir mi? false ise kesin ulasmadi. */
        boolean reachedServer;
        boolean success;
        String message = "";
        JSONObject data;
    }

    /**
     * Liste parcasi indirir. {@code after} ve {@code since} oldugu gibi gider, URL icin burada
     * kodlanir. {@code since} bos ise tam liste istenir.
     */
    static Result getPage(Context context, String endpoint, String after, int pageSize,
                          String since) {
        return call(context, endpoint, after, pageSize, since, null, false);
    }

    static Result post(Context context, String endpoint, JSONObject body) {
        return call(context, endpoint, null, 0, "", body, false);
    }

    /** Kisa sureli sorgu; kayit olusturan isteklerde kullanilmaz. */
    static Result query(Context context, String endpoint, JSONObject body) {
        return call(context, endpoint, null, 0, "", body, true);
    }

    static HttpUrl pageUrl(String url, String after, int pageSize, String since) {
        HttpUrl.Builder builder = HttpUrl.get(url).newBuilder()
                .addQueryParameter("after", after)
                .addQueryParameter("pageSize", String.valueOf(pageSize));
        if (!since.isEmpty()) {
            builder.addQueryParameter("since", since);
        }
        return builder.build();
    }

    /** {@code body} null ise GET. */
    private static Result call(Context context, String endpoint, @Nullable String after,
                               int pageSize, String since, @Nullable JSONObject body,
                               boolean quick) {
        Result result = new Result();
        Request request;
        try {
            String base = ServerPreferences.normalizeServerForAndroidClient(
                    ServerPreferences.getServerUrl(context));
            if (TextUtils.isEmpty(base)) {
                throw new IllegalArgumentException("Empty server url");
            }
            String url = base + endpoint;
            Request.Builder builder = new Request.Builder()
                    .addHeader("Authorization", "Bearer " + AuthPreferences.getToken(context));
            if (body == null) {
                builder.url(pageUrl(url, after, pageSize, since));
            } else {
                builder.url(url).post(RequestBody.create(body.toString(), JSON));
            }
            request = builder.build();
        } catch (Exception e) {
            result.message = context.getString(R.string.offline_error_server_url);
            return result;
        }

        // Ag onleyicisi yalnizca baglanti kurulduktan sonra calisir: burasi hic isaretlenmediyse
        // istek sunucuya gitmemistir.
        AtomicBoolean connected = new AtomicBoolean(false);
        OkHttpClient client = ApiHttpClient.getLongRunning().newBuilder()
                .callTimeout(quick ? QUICK_TIMEOUT_SECONDS : 0, TimeUnit.SECONDS)
                .addNetworkInterceptor(chain -> {
                    connected.set(true);
                    return chain.proceed(chain.request());
                })
                .build();

        String text;
        try (Response response = client.newCall(request).execute()) {
            result.httpCode = response.code();
            text = response.body().string();
        } catch (IOException e) {
            result.httpCode = 0;
            result.reachedServer = connected.get();
            result.message = context.getString(result.reachedServer
                    ? R.string.offline_error_no_response : R.string.offline_error_connection);
            return result;
        }
        result.reachedServer = true;

        try {
            JSONObject json = new JSONObject(text);
            result.message = string(json, "message");
            result.data = json.optJSONObject("data");
            result.success = result.httpCode >= 200 && result.httpCode < 300
                    && json.optBoolean("success", false) && result.data != null;
        } catch (JSONException e) {
            result.success = false;
        }
        if (result.httpCode == 401 || result.httpCode == 403) {
            result.message = context.getString(R.string.offline_error_session);
        } else if (!result.success && TextUtils.isEmpty(result.message)) {
            result.message = context.getString(result.httpCode == 404
                    ? R.string.offline_error_endpoint_missing
                    : R.string.offline_error_server, result.httpCode);
        }
        return result;
    }

    /** JSON null degeri "null" metnine donusmesin. */
    static String string(JSONObject json, String key) {
        return json.isNull(key) ? "" : json.optString(key, "");
    }
}
