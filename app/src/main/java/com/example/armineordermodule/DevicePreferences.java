package com.example.armineordermodule;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;

/**
 * Bu el terminalinin sunucuya gonderilen kimligi.
 *
 * DeviceId = Settings.Secure.ANDROID_ID. Normal bir uygulamanin okuyabildigi tek kalici
 * benzersiz deger budur (seri no / IMEI Android 10'dan beri kapali). Fabrika ayarlarina
 * donuste ve uygulamayi imzalayan anahtar degisince (debug / release) degisir.
 *
 * DeviceName = ayarlardan girilen "Terminal adi"; bos ise cihaz modeli.
 */
public final class DevicePreferences {

    private static final String PREFS_NAME = "device_prefs";
    private static final String KEY_DEVICE_NAME = "device_name";

    private DevicePreferences() {
    }

    @SuppressLint("HardwareIds")
    public static String getDeviceId(Context context) {
        String id = Settings.Secure.getString(
                context.getApplicationContext().getContentResolver(), Settings.Secure.ANDROID_ID);
        return id != null ? id.trim() : "";
    }

    /** Ayarlarda girilen ad; girilmemisse bos. */
    public static String getCustomDeviceName(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String name = prefs.getString(KEY_DEVICE_NAME, "");
        return name != null ? name.trim() : "";
    }

    public static void setCustomDeviceName(Context context, String name) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_DEVICE_NAME, name != null ? name.trim() : "")
                .apply();
    }

    /** Sunucuya giden ad: ayarlardaki ad, yoksa cihaz modeli. */
    public static String getDeviceName(Context context) {
        String custom = getCustomDeviceName(context);
        if (!TextUtils.isEmpty(custom)) {
            return custom;
        }
        return Build.MODEL != null ? Build.MODEL.trim() : "";
    }
}
