package com.example.armineordermodule;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Cihazda saklanan depo transferi. transferGuid API'ye gider ve tekrar
 * gonderimde ayni kalir.
 */
public class WarehouseTransfer {

    public String transferGuid = "";
    public String officeCode = "";
    public String warehouseCode = "";
    public String sourceDescription = "";
    public String toOfficeCode = "";
    public String toWarehouseCode = "";
    public String targetDescription = "";
    /**
     * Nebim'e giden aciklama. Kayitla saklanir: sunucu ayni transferGuid'in parcalarinda
     * aciklama degisirse 409 doner.
     */
    public String description = "";
    public long createdAtMillis;
    public int headerId;
    /** Nebim aktarimi tamamlandi. alreadySent yaniti da bunu true yapar. */
    public boolean isNebimSend;
    /**
     * Son gonderim denemesinin hata mesaji. Bos degilse ve isNebimSend false ise transfer
     * "gonderilemedi" durumundadir; listeden ayni transferGuid ile tekrar aktarilir.
     */
    public String lastSendError = "";
    public long lastSendAttemptMillis;
    /**
     * Parcali gonderim ilerlemesi. 0 ise gonderim hic baslamadi. Baslayinca EPC listesi
     * kilitlenir: sunucu ayni transferGuid'in parcalarini birlestirir ve icerik degisirse 409 doner.
     */
    public int sendChunkCount;
    /** Siradaki gonderilecek parca (1'den baslar). Kopan gonderim buradan devam eder. */
    public int sendNextChunkIndex;
    /** Transferi olusturan kullanici ({@link AuthPreferences#getOwnerKey}). Store doldurur. */
    public String ownerUserId = "";
    public final List<String> epcs = new ArrayList<>();

    public boolean hasSendFailed() {
        return !isNebimSend && lastSendError != null && !lastSendError.isEmpty();
    }

    /** Parcali gonderim basladi; EPC listesi artik degistirilmemeli. */
    public boolean isSendStarted() {
        return !isNebimSend && sendChunkCount > 0;
    }

    /** Gonderim basarisiz oldu ya da yarida kaldi: okutma ekraninda duzenlenemez. */
    public boolean isEditLocked() {
        return hasSendFailed() || isSendStarted();
    }

    public int productCount() {
        return epcs.size();
    }

    JSONObject toStorageJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("transferGuid", transferGuid != null ? transferGuid : "");
        json.put("officeCode", officeCode != null ? officeCode : "");
        json.put("warehouseCode", warehouseCode != null ? warehouseCode : "");
        json.put("sourceDescription", sourceDescription != null ? sourceDescription : "");
        json.put("toOfficeCode", toOfficeCode != null ? toOfficeCode : "");
        json.put("toWarehouseCode", toWarehouseCode != null ? toWarehouseCode : "");
        json.put("targetDescription", targetDescription != null ? targetDescription : "");
        json.put("description", description != null ? description : "");
        json.put("createdAtMillis", createdAtMillis);
        json.put("headerId", headerId);
        json.put("isNebimSend", isNebimSend);
        json.put("ownerUserId", ownerUserId != null ? ownerUserId : "");
        json.put("lastSendError", lastSendError != null ? lastSendError : "");
        json.put("lastSendAttemptMillis", lastSendAttemptMillis);
        json.put("sendChunkCount", sendChunkCount);
        json.put("sendNextChunkIndex", sendNextChunkIndex);

        JSONArray epcsJson = new JSONArray();
        for (String epc : epcs) {
            if (epc != null && !epc.isEmpty()) {
                epcsJson.put(epc);
            }
        }
        json.put("epcs", epcsJson);
        return json;
    }

    static WarehouseTransfer fromStorageJson(JSONObject json) {
        WarehouseTransfer transfer = new WarehouseTransfer();
        if (json == null) {
            return transfer;
        }
        transfer.transferGuid = json.optString("transferGuid", "");
        transfer.officeCode = json.optString("officeCode", "");
        transfer.warehouseCode = json.optString("warehouseCode", "");
        transfer.sourceDescription = json.optString("sourceDescription", "");
        transfer.toOfficeCode = json.optString("toOfficeCode", "");
        transfer.toWarehouseCode = json.optString("toWarehouseCode", "");
        transfer.targetDescription = json.optString("targetDescription", "");
        transfer.description = json.optString("description", "");
        transfer.createdAtMillis = json.optLong("createdAtMillis", 0L);
        transfer.headerId = json.optInt("headerId", 0);
        transfer.isNebimSend = json.optBoolean("isNebimSend", false);
        transfer.ownerUserId = json.optString("ownerUserId", "");
        transfer.lastSendError = json.optString("lastSendError", "");
        transfer.lastSendAttemptMillis = json.optLong("lastSendAttemptMillis", 0L);
        transfer.sendChunkCount = json.optInt("sendChunkCount", 0);
        transfer.sendNextChunkIndex = json.optInt("sendNextChunkIndex", 0);

        JSONArray epcsJson = json.optJSONArray("epcs");
        if (epcsJson != null) {
            for (int i = 0; i < epcsJson.length(); i++) {
                String epc = epcsJson.optString(i, "");
                if (!epc.isEmpty()) {
                    transfer.epcs.add(epc);
                }
            }
        }
        return transfer;
    }
}
