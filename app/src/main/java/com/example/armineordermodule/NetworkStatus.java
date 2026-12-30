package com.example.armineordermodule;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Cihaz bir aga bagli mi? Sunucuya gercekten ulasilip ulasilmadigini garanti etmez. */
final class NetworkStatus {

    private NetworkStatus() {
    }

    static boolean isOnline(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        Network network = manager != null ? manager.getActiveNetwork() : null;
        NetworkCapabilities capabilities =
                network != null ? manager.getNetworkCapabilities(network) : null;
        // VALIDATED aranmaz: sunucu, internete cikisi olmayan yerel agda da olabilir.
        return capabilities != null
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }
}
