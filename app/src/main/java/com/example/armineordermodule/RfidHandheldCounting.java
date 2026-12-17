package com.example.armineordermodule;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Web panelden acilan RFID sayimina bu terminalin katilimi.
 * Sunucudan sadece sayim bilgisi (ad, ofis, depo) alinir ve gosterilir; lokasyonlar ve
 * EPC'ler terminalde olusur ve sunucuya sayim kodu ile gonderilir.
 */
public class RfidHandheldCounting {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PENDING_SEND = "PENDING_SEND";
    public static final String STATUS_SENT = "SENT";

    public String countingCode = "";
    /** Sadece gosterim icin (GET yanitindan). Sunucuya geri gonderilmez. */
    public String batchName = "";
    public String officeCode = "";
    public String warehouseCode = "";
    public String status = STATUS_DRAFT;
    public long fetchedAtMillis;
    /** Ayni aktarim oturumundaki parcalari sunucuda birlestirmek icin. */
    public String sendTransferGuid = "";
    public int sendChunkCount;
    /** 1 tabanli; 0 = oturum baslamadi. */
    public int sendNextChunkIndex;
    /** Oturumda kalan (gonderilmemis) EPC iceriginin ozeti; bos = bilinmiyor. */
    public String sendRemainingHash = "";
    public final List<RfidHandheldCountingLocation> locations = new ArrayList<>();

    public RfidHandheldCounting() {
    }

    public RfidHandheldCountingLocation findLocationByGuid(String localGuid) {
        if (TextUtils.isEmpty(localGuid)) {
            return null;
        }
        for (RfidHandheldCountingLocation location : locations) {
            if (localGuid.equals(location.localGuid)) {
                return location;
            }
        }
        return null;
    }

    public int totalScannedEpcCount() {
        int total = 0;
        for (RfidHandheldCountingLocation location : locations) {
            total += location.scannedEpcCount();
        }
        return total;
    }

    public int unsentEpcCount() {
        int total = 0;
        for (RfidHandheldCountingLocation location : locations) {
            total += location.unsentEpcCount();
        }
        return total;
    }

    public int sentEpcCount() {
        int total = 0;
        for (RfidHandheldCountingLocation location : locations) {
            total += location.sentEpcs.size();
        }
        return total;
    }

    public void beginSendSessionIfNeeded() {
        if (!TextUtils.isEmpty(sendTransferGuid)
                && !TextUtils.isEmpty(sendRemainingHash)
                && !sendRemainingHash.equals(computeUnsentHash())) {
            // Yarim kalan oturumdan sonra EPC/lokasyon degisti. Ayni TransferGuid ile
            // farkli ChunkCount sunucuda 409 alir; ayni ChunkIndex farkli icerikle giderse
            // sunucu "tekrar parca" sayip atlar ve EPC'ler kaybolur. Bu yuzden yeni
            // TransferGuid ile her seyi bastan gonder; sunucu kayitli EPC'leri atlar.
            clearSendSession();
            for (RfidHandheldCountingLocation location : locations) {
                location.sentEpcs.clear();
            }
        }
        int unsent = unsentEpcCount();
        if (unsent <= 0) {
            return;
        }
        if (TextUtils.isEmpty(sendTransferGuid)) {
            sendTransferGuid = UUID.randomUUID().toString();
            sendNextChunkIndex = 1;
        }
        if (TextUtils.isEmpty(sendRemainingHash)) {
            sendRemainingHash = computeUnsentHash();
        }
        if (sendNextChunkIndex <= 0) {
            sendNextChunkIndex = 1;
        }
        int alreadySentChunks = Math.max(0, sendNextChunkIndex - 1);
        int remainingChunks = (unsent + RfidHandheldCountingSendChunker.CHUNK_SIZE - 1)
                / RfidHandheldCountingSendChunker.CHUNK_SIZE;
        sendChunkCount = alreadySentChunks + remainingChunks;
    }

    public void markChunkSent(Map<String, List<String>> epcsByLocationGuid) {
        if (epcsByLocationGuid != null) {
            for (Map.Entry<String, List<String>> entry : epcsByLocationGuid.entrySet()) {
                RfidHandheldCountingLocation location = findLocationByGuid(entry.getKey());
                if (location != null) {
                    location.markEpcsSent(entry.getValue());
                }
            }
        }
        sendNextChunkIndex++;
        sendRemainingHash = computeUnsentHash();
    }

    public void clearSendSession() {
        sendTransferGuid = "";
        sendChunkCount = 0;
        sendNextChunkIndex = 0;
        sendRemainingHash = "";
    }

    /**
     * Gonderilmemis EPC'lerin, parcalara bolunecekleri sirayla (lokasyon, EPC) ozeti.
     * Oturum ortasinda icerik degisti mi anlamak icin kullanilir.
     */
    String computeUnsentHash() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (RfidHandheldCountingLocation location : locations) {
                String guid = location.localGuid != null ? location.localGuid : "";
                if (TextUtils.isEmpty(guid)) {
                    continue;
                }
                List<String> unsent = location.unsentEpcs();
                if (unsent.isEmpty()) {
                    continue;
                }
                digest.update(("L:" + guid + "\n").getBytes(StandardCharsets.UTF_8));
                for (String epc : unsent) {
                    digest.update((epc + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            return "";
        }
    }

    public void refreshStatusAfterScanChange() {
        if (STATUS_SENT.equals(status) && unsentEpcCount() > 0) {
            status = STATUS_DRAFT;
            clearSendSession();
        }
    }

    /**
     * GET /api/FrogMobileRFIDHandheldCounting/{kod} yanitindaki "data" ile yeni, bos
     * (lokasyonsuz) bir lokal sayim olusturur.
     */
    public static RfidHandheldCounting fromApiInfo(JSONObject data, String countingCode) {
        RfidHandheldCounting counting = new RfidHandheldCounting();
        String code = countingCode != null ? countingCode.trim() : "";
        if (data != null) {
            String apiCode = data.optString("countingCode", "").trim();
            if (!TextUtils.isEmpty(apiCode)) {
                code = apiCode;
            }
            counting.batchName = data.optString("batchName", "").trim();
            counting.officeCode = data.optString("officeCode", "").trim();
            counting.warehouseCode = data.optString("warehouseCode", "").trim();
        }
        counting.countingCode = code;
        if (TextUtils.isEmpty(counting.batchName)) {
            counting.batchName = code;
        }
        counting.status = STATUS_DRAFT;
        counting.fetchedAtMillis = System.currentTimeMillis();
        return counting;
    }

    public JSONObject toStorageJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("countingCode", countingCode);
        json.put("batchName", batchName);
        json.put("officeCode", officeCode);
        json.put("warehouseCode", warehouseCode);
        json.put("status", status != null ? status : STATUS_DRAFT);
        json.put("fetchedAtMillis", fetchedAtMillis);
        json.put("sendTransferGuid", sendTransferGuid != null ? sendTransferGuid : "");
        json.put("sendChunkCount", sendChunkCount);
        json.put("sendNextChunkIndex", sendNextChunkIndex);
        json.put("sendRemainingHash", sendRemainingHash != null ? sendRemainingHash : "");

        JSONArray locationsJson = new JSONArray();
        for (RfidHandheldCountingLocation location : locations) {
            locationsJson.put(location.toJson());
        }
        json.put("locations", locationsJson);
        return json;
    }

    static RfidHandheldCounting fromStorageJson(JSONObject json) throws JSONException {
        RfidHandheldCounting counting = new RfidHandheldCounting();
        String code = json.optString("countingCode", "");
        if (TextUtils.isEmpty(code)) {
            code = String.valueOf(json.optInt("id", 0));
        }
        counting.countingCode = code;
        counting.batchName = json.optString("batchName", "");
        counting.officeCode = json.optString("officeCode", "");
        counting.warehouseCode = json.optString("warehouseCode", "");
        counting.status = json.optString("status", STATUS_DRAFT);
        counting.fetchedAtMillis = json.optLong("fetchedAtMillis", 0L);
        counting.sendTransferGuid = json.optString("sendTransferGuid", "");
        counting.sendChunkCount = json.optInt("sendChunkCount", 0);
        counting.sendNextChunkIndex = json.optInt("sendNextChunkIndex", 0);
        counting.sendRemainingHash = json.optString("sendRemainingHash", "");

        JSONArray locationsJson = json.optJSONArray("locations");
        if (locationsJson != null) {
            for (int i = 0; i < locationsJson.length(); i++) {
                JSONObject locJson = locationsJson.optJSONObject(i);
                if (locJson != null) {
                    counting.locations.add(RfidHandheldCountingLocation.fromJson(locJson));
                }
            }
        }
        return counting;
    }
}
