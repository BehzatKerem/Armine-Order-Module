package com.example.armineordermodule;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * POST /api/FrogMobileHandheldWarehouse/CreateWarehouseTransfer govdesi.
 * Alan adlari swagger camelCase.
 *
 * Parcali gonderim: EPC listesi {@link #CHUNK_SIZE}'lik parcalara bolunur. Butun parcalarda
 * transferGuid ve baslik alanlari aynidir; chunkIndex 1'den baslar, son parcada isLastChunk
 * true olur. isCompleted her parcada true gider (bugunku anlami degismedi). Sunucu son parca
 * gelince parcalari birlestirip Nebim'e aktarir.
 */
public final class WarehouseTransferRequest {

    public static final int MODEL_TYPE = 109;
    public static final String APPLICATION_CODE = "Inner";
    public static final int INNER_PROCESS_TYPE = 4;
    /** Parca basina EPC. Sunucu sinirinin (2000) altinda tutulur. */
    public static final int CHUNK_SIZE = 1000;

    private WarehouseTransferRequest() {
    }

    public static JSONObject toApiJson(String transferGuid,
                                        String companyCode,
                                        String description,
                                        String officeCode,
                                        String warehouseCode,
                                        String toOfficeCode,
                                        String toWarehouseCode,
                                        String database,
                                        List<String> epcs,
                                        int chunkIndex,
                                        int chunkCount,
                                        boolean isLastChunk) throws JSONException {
        JSONObject json = new JSONObject();
        json.put("modelType", MODEL_TYPE);
        json.put("transferGuid", transferGuid != null ? transferGuid : "");
        json.put("applicationCode", APPLICATION_CODE);
        json.put("companyCode", companyCode != null ? companyCode : "");
        json.put("description", description != null ? description : "");
        json.put("innerProcessType", INNER_PROCESS_TYPE);
        json.put("isCompleted", true);
        json.put("chunkIndex", chunkIndex);
        json.put("chunkCount", chunkCount);
        json.put("isLastChunk", isLastChunk);

        JSONArray epcsJson = new JSONArray();
        if (epcs != null) {
            for (String epc : epcs) {
                if (epc != null && !epc.isEmpty()) {
                    epcsJson.put(epc);
                }
            }
        }
        json.put("epcs", epcsJson);

        json.put("officeCode", officeCode != null ? officeCode : "");
        json.put("storeCode", "");
        json.put("toOfficeCode", toOfficeCode != null ? toOfficeCode : "");
        json.put("toStoreCode", "");
        json.put("toWarehouseCode", toWarehouseCode != null ? toWarehouseCode : "");
        json.put("warehouseCode", warehouseCode != null ? warehouseCode : "");
        json.put("database", database != null ? database : "");
        return json;
    }

    public static int chunkCountFor(int epcCount) {
        return Math.max(1, (epcCount + CHUNK_SIZE - 1) / CHUNK_SIZE);
    }

    /** chunkIndex 1'den baslar. Liste ayni kaldikca ayni parca ayni icerigi uretir. */
    public static List<String> chunkEpcs(List<String> epcs, int chunkIndex) {
        int from = (chunkIndex - 1) * CHUNK_SIZE;
        int to = Math.min(epcs.size(), from + CHUNK_SIZE);
        if (from < 0 || from >= to) {
            return java.util.Collections.emptyList();
        }
        return epcs.subList(from, to);
    }
}
