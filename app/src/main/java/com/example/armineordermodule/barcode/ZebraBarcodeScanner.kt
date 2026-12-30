package com.example.armineordermodule.barcode

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Zebra TC21/TC22 barkod okuma. Cihazdaki DataWedge servisi okur, sonucu broadcast ile yollar;
 * ek SDK gerekmez. Bkz. docs/BARKOD-OKUMA.md.
 *
 * Ekran ondeyken dinler, arka plana gecince birakir. DataWedge olmayan cihazda (RFID
 * terminalleri, emulator) komutlar bosa gider, hata olusmaz. RFID siniflarindan bagimsizdir.
 */
class ZebraBarcodeScanner(
    private val activity: ComponentActivity,
    private val listener: Listener,
) : DefaultLifecycleObserver {

    fun interface Listener {
        /** Ana thread'de cagrilir. */
        fun onBarcode(barcode: String)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_SCAN -> {
                    val barcode = intent.getStringExtra(EXTRA_DATA)?.trim().orEmpty()
                    // Tekrar filtresi bilerek yok: ayni urune hizli art arda basista her okuma sayilir.
                    if (barcode.isNotEmpty()) listener.onBarcode(barcode)
                }
                ACTION_RESULT -> Log.i(
                    TAG,
                    "DataWedge ${intent.getStringExtra("COMMAND")}: ${intent.getStringExtra("RESULT")} " +
                        "${intent.getBundleExtra("RESULT_INFO")?.getString("RESULT_CODE").orEmpty()}",
                )
            }
        }
    }

    init {
        activity.lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) = configureProfile()

    override fun onResume(owner: LifecycleOwner) {
        val filter = IntentFilter().apply {
            addAction(ACTION_SCAN)
            addAction(ACTION_RESULT)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        // Yayin baska uygulamadan (DataWedge) gelir; EXPORTED zorunlu.
        ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onPause(owner: LifecycleOwner) {
        activity.unregisterReceiver(receiver)
    }

    /**
     * Uygulamaya ozel profil. Diger uygulamalarin DataWedge ayarina dokunmaz.
     *
     * Profil ilk acilista kurulur. Sonraki acilislarda gunlukte gorulen
     * `APP_ALREADY_ASSOCIATED` normaldir; mevcut profil calismaya devam eder (TC22'de dogrulandi).
     */
    private fun configureProfile() {
        val barcode = plugin("BARCODE", "scanner_selection" to "auto", "scanner_input_enabled" to "true")
        // Klavye ciktisi kapali: barkod, odaktaki "Adet" kutusuna yazilmasin.
        val keystroke = plugin("KEYSTROKE", "keystroke_output_enabled" to "false")
        val output = plugin(
            "INTENT",
            "intent_output_enabled" to "true",
            "intent_action" to ACTION_SCAN,
            "intent_delivery" to "2", // broadcast
        )
        val app = Bundle().apply {
            putString("PACKAGE_NAME", activity.packageName)
            putStringArray("ACTIVITY_LIST", arrayOf("*"))
        }
        val profile = Bundle().apply {
            putString("PROFILE_NAME", PROFILE_NAME)
            putString("PROFILE_ENABLED", "true")
            putString("CONFIG_MODE", "CREATE_IF_NOT_EXIST")
            putParcelableArrayList("PLUGIN_CONFIG", arrayListOf(barcode, keystroke, output))
            putParcelableArray("APP_LIST", arrayOf(app))
        }
        activity.sendBroadcast(
            Intent(ACTION_API)
                .setPackage(DATAWEDGE_PACKAGE)
                .putExtra("com.symbol.datawedge.api.SET_CONFIG", profile)
                .putExtra("SEND_RESULT", "true")
                .putExtra("COMMAND_IDENTIFIER", "armine_profile")
        )
    }

    private fun plugin(name: String, vararg params: Pair<String, String>) = Bundle().apply {
        putString("PLUGIN_NAME", name)
        putString("RESET_CONFIG", "false")
        putBundle("PARAM_LIST", Bundle().apply { params.forEach { putString(it.first, it.second) } })
    }

    private companion object {
        const val TAG = "ZebraBarcodeScanner"
        const val PROFILE_NAME = "ArmineOrderModule"
        const val DATAWEDGE_PACKAGE = "com.symbol.datawedge"
        const val ACTION_API = "com.symbol.datawedge.api.ACTION"
        const val ACTION_RESULT = "com.symbol.datawedge.api.RESULT_ACTION"
        const val ACTION_SCAN = "com.example.armineordermodule.SCAN"
        const val EXTRA_DATA = "com.symbol.datawedge.data_string"
    }
}
