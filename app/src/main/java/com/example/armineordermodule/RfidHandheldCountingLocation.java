package com.example.armineordermodule;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** RFID el terminali sayiminda, terminalde olusturulan lokasyon. */
public class RfidHandheldCountingLocation {

    /** Kodlanmamis (fabrika cikisi) etiketlerin EPC oneki. Bu etiketler sayima alinmaz. */
    private static final String UNDEFINED_TAG_PREFIX = "E280";

    /** Terminalde uretilen UUID. Sunucu lokasyonu bununla tanir. */
    public String localGuid = "";
    public String locationName = "";
    /** El terminalinde okutulan ham EPC listesi (parse / miktar yok). */
    public final List<String> epcs = new ArrayList<>();
    /** Bu lokasyonda API'ye basariyla gonderilmis EPC'ler. */
    public final Set<String> sentEpcs = new LinkedHashSet<>();

    public RfidHandheldCountingLocation() {
    }

    /** Kullanicinin ekledigi yeni lokasyon. */
    public static RfidHandheldCountingLocation createLocal(String locationName) {
        RfidHandheldCountingLocation location = new RfidHandheldCountingLocation();
        location.localGuid = UUID.randomUUID().toString();
        location.locationName = locationName != null ? locationName.trim() : "";
        return location;
    }

    /** E280... ile baslayan kodlanmamis etiket mi (sayima alinmaz, gonderilmez). */
    public static boolean isUndefinedTag(String epc) {
        return epc != null
                && epc.trim().toUpperCase(Locale.ROOT).startsWith(UNDEFINED_TAG_PREFIX);
    }

    public int scannedEpcCount() {
        return epcs.size();
    }

    public List<String> unsentEpcs() {
        List<String> unsent = new ArrayList<>();
        for (String epc : epcs) {
            if (!TextUtils.isEmpty(epc) && !sentEpcs.contains(epc)) {
                unsent.add(epc);
            }
        }
        return unsent;
    }

    public int unsentEpcCount() {
        return unsentEpcs().size();
    }

    public void markEpcsSent(Collection<String> toMark) {
        if (toMark == null) {
            return;
        }
        for (String epc : toMark) {
            if (!TextUtils.isEmpty(epc)) {
                sentEpcs.add(epc);
            }
        }
    }

    public void removeEpc(String epc) {
        if (TextUtils.isEmpty(epc)) {
            return;
        }
        epcs.remove(epc);
        sentEpcs.remove(epc);
    }

    static RfidHandheldCountingLocation fromJson(JSONObject locJson) throws JSONException {
        RfidHandheldCountingLocation location = new RfidHandheldCountingLocation();
        location.localGuid = locJson.optString("localGuid", "");
        location.locationName = locJson.optString("locationName", "");
        if (TextUtils.isEmpty(location.localGuid)) {
            location.localGuid = UUID.randomUUID().toString();
        }

        // Eski kayitlarda kalmis E280... etiketleri burada elenir; sayima ve gonderime girmez.
        JSONArray epcsJson = locJson.optJSONArray("epcs");
        if (epcsJson != null) {
            for (int e = 0; e < epcsJson.length(); e++) {
                String epc = epcsJson.optString(e, "");
                if (!TextUtils.isEmpty(epc) && !isUndefinedTag(epc)
                        && !location.epcs.contains(epc)) {
                    location.epcs.add(epc);
                }
            }
        }

        JSONArray sentEpcsJson = locJson.optJSONArray("sentEpcs");
        if (sentEpcsJson != null) {
            for (int e = 0; e < sentEpcsJson.length(); e++) {
                String epc = sentEpcsJson.optString(e, "");
                if (!TextUtils.isEmpty(epc) && !isUndefinedTag(epc)) {
                    location.sentEpcs.add(epc);
                }
            }
        }
        return location;
    }

    JSONObject toJson() throws JSONException {
        JSONObject locJson = new JSONObject();
        locJson.put("localGuid", localGuid != null ? localGuid : "");
        locJson.put("locationName", locationName != null ? locationName : "");

        JSONArray epcsJson = new JSONArray();
        for (String epc : epcs) {
            if (epc != null && !epc.isEmpty()) {
                epcsJson.put(epc);
            }
        }
        locJson.put("epcs", epcsJson);

        JSONArray sentEpcsJson = new JSONArray();
        for (String epc : sentEpcs) {
            if (epc != null && !epc.isEmpty()) {
                sentEpcsJson.put(epc);
            }
        }
        locJson.put("sentEpcs", sentEpcsJson);
        return locJson;
    }
}
