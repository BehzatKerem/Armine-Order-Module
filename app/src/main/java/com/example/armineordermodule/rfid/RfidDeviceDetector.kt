package com.example.armineordermodule.rfid

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.example.armineordermodule.BuildConfig
import com.example.armineordermodule.RfidPreferences
import com.example.armineordermodule.rfid.bld.BldRfidReader
import com.example.armineordermodule.rfid.chainway.ChainwayRfidReader

/**
 * Hangi RFID surucusunun kullanilacagina karar verir.
 *
 * Oncelik sirasi:
 * 0. Zebra barkod terminali ise her zaman [RfidReaderType.NONE]; elle secim bunu EZEMEZ.
 *    BLD SDK'sinin olmayan bir seri porta baglanmaya calismasi boylece imkansizdir.
 * 1. Sunucu Ayarlari'nda elle secilmis cihaz tipi ([RfidPreferences.getReaderTypeOverride]).
 * 2. Otomatik tespit ([detect]).
 */
object RfidDeviceDetector {

    /** Chainway Keyboard Emulator paket adi. AndroidManifest'teki `<queries>` ile ayni olmali. */
    const val CHAINWAY_SCANNER_PACKAGE = "com.rscja.scanner"

    @JvmStatic
    fun resolve(context: Context): RfidReaderType = resolve(
        detected = detect(context),
        override = RfidReaderType.fromPrefValue(RfidPreferences.getReaderTypeOverride(context)),
    )

    internal fun resolve(detected: RfidReaderType, override: RfidReaderType?): RfidReaderType =
        if (detected == RfidReaderType.NONE) RfidReaderType.NONE else override ?: detected

    /** `false` ise cihazda RFID yoktur: RFID menuleri gizlenir, baglanti denenmez. */
    @JvmStatic
    fun isRfidSupported(context: Context): Boolean = detect(context) != RfidReaderType.NONE

    /** Barkodu DataWedge ile okuyan Zebra terminali mi? [isRfidSupported]'in tersidir. */
    @JvmStatic
    fun isZebraTerminal(context: Context): Boolean = !isRfidSupported(context)

    @JvmStatic
    fun detect(context: Context): RfidReaderType = detect(
        manufacturer = simulatedVendor(context) ?: Build.MANUFACTURER,
        brand = Build.BRAND,
        chainwayAppInstalled = isChainwayKeyboardEmulatorInstalled(context),
    )

    /**
     * Saf karar fonksiyonu (birim testi icin ayrildi).
     *
     * Zebra sadece uretici/marka adindan taninir. DataWedge'in kurulu olmasi olcut DEGILDIR:
     * RFID terminalinde yanlis tespit okuyucuyu kapatirdi.
     *
     * Chainway isareti varsa Chainway, yoksa BLD secilir. BLD varsayilandir: bu uygulamanin
     * ilk hedef cihazi oydu ve onun SDK'si cihaz kimligini guvenilir bicimde vermiyor
     * (bkz. docs/RFID_SDK_ENTEGRASYON.md Bolum 4).
     */
    internal fun detect(
        manufacturer: String?,
        brand: String?,
        chainwayAppInstalled: Boolean,
    ): RfidReaderType {
        fun vendorMatches(markers: List<String>) = listOf(manufacturer, brand).any { value ->
            value != null && markers.any { value.contains(it, ignoreCase = true) }
        }
        return when {
            vendorMatches(ZEBRA_VENDOR_MARKERS) -> RfidReaderType.NONE
            chainwayAppInstalled || vendorMatches(CHAINWAY_VENDOR_MARKERS) -> RfidReaderType.CHAINWAY
            else -> RfidReaderType.BLD
        }
    }

    /**
     * Sadece debug derlemede: emulatorde Zebra davranisini denemek icin
     * `adb shell settings put global armine_test_vendor Zebra` (kaldirmak icin `settings delete`).
     */
    private fun simulatedVendor(context: Context): String? =
        if (BuildConfig.DEBUG) {
            Settings.Global.getString(context.contentResolver, "armine_test_vendor")
        } else {
            null
        }

    @JvmStatic
    fun isChainwayKeyboardEmulatorInstalled(context: Context): Boolean {
        val pm = context.packageManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(CHAINWAY_SCANNER_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(CHAINWAY_SCANNER_PACKAGE, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    internal fun createReader(context: Context, type: RfidReaderType): RfidReader = when (type) {
        RfidReaderType.BLD -> BldRfidReader(context.applicationContext)
        RfidReaderType.CHAINWAY -> ChainwayRfidReader(context.applicationContext)
        RfidReaderType.NONE -> NoRfidReader
    }

    private val ZEBRA_VENDOR_MARKERS = listOf("zebra")

    /** `rscja` Chainway'in Android paketlerinde kullandigi sirket adi. */
    private val CHAINWAY_VENDOR_MARKERS = listOf("chainway", "rscja")
}
