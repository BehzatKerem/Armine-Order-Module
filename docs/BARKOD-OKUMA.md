# Zebra TC22: barkodu doğrudan uygulamaya alma

Barkod, klavye taklidi (keystroke) olmadan DataWedge üzerinden Android broadcast'i olarak alınır. Ekranda seçili bir metin kutusu ya da ek SDK gerekmez.

```
Yan tetik / "Okut" düğmesi → DataWedge → broadcast → uygulamadaki BroadcastReceiver
```

Denenen ortam: TC22, Android 14, DataWedge 13.0.325 (29.12.2026).

## 1. DataWedge profili

Uygulama açılışta `SET_CONFIG` komutuyla profili kendisi oluşturur, elle ayar gerekmez.

| Ayar | Değer |
|---|---|
| Profil adı | `ZebraScanTest` |
| Bağlı uygulama | `com.example.zebrascan` (tüm ekranlar) |
| Barcode input | Açık |
| Keystroke output | Kapalı |
| Intent output | Açık |
| Intent action | `com.example.zebrascan.SCAN` |
| Intent delivery | Broadcast (`"2"`) |

Profil yalnızca bağlı uygulama öndeyken geçerlidir, diğer uygulamaları etkilemez.

## 2. Barkodu alma

```kotlin
val filter = IntentFilter().apply {
    addAction("com.example.zebrascan.SCAN")
    addAction("com.symbol.datawedge.api.RESULT_ACTION") // komut sonuçları
    addCategory(Intent.CATEGORY_DEFAULT)                // RESULT_ACTION için gerekli
}
registerReceiver(receiver, filter, RECEIVER_EXPORTED)
```

Yayın başka bir uygulamadan (DataWedge) geldiği için `RECEIVER_EXPORTED` zorunludur.

| Intent extra | İçerik | Örnek |
|---|---|---|
| `com.symbol.datawedge.data_string` | Barkod verisi | `8691381000486` |
| `com.symbol.datawedge.label_type` | Barkod tipi | `LABEL-TYPE-EAN13` |

## 3. Ekrandan okutma (isteğe bağlı)

Yan tetik için kod gerekmez. Ekrandaki düğme DataWedge'e şu komutu gönderir:

```kotlin
sendBroadcast(Intent("com.symbol.datawedge.api.ACTION")
    .setPackage("com.symbol.datawedge")
    .putExtra("com.symbol.datawedge.api.SOFT_SCAN_TRIGGER", "TOGGLE_SCANNING"))
```

## 4. Test sonucu

- Profil kurulumu: `SUCCESS`
- "Okut" düğmesi ve yan tetik: ikisinde de EAN-13 barkod uygulamaya ulaştı. Başka barkod tipi denenmedi.

Günlüğü canlı izlemek için:

```powershell
adb logcat -s ZebraScan
```

## 5. Dikkat edilecekler

- **Tekrarlı okutma:** Aynı barkod yaklaşık 0,2 saniye arayla yeniden gelebiliyor. Test uygulamasında bunu eleyen bir kontrol **yok**. Gerçek uygulamada kısa süre içinde gelen aynı barkod yok sayılmalı.
- **Düğmeye hızlı basma:** Art arda gelen ikinci komut `SCANNER_NOT_ENABLED` hatası verebilir. Okuyucu sonrasında normal çalışır.
- **Kendi projene taşırken:** `DataWedge.kt` dosyasını al, paket adını, `PROFILE` ve `ACTION_SCAN` değerlerini uygulamana özel yap. Manifest'e `com.symbol.datawedge` için `<queries>` kaydını ekle.

## Dosyalar

- [DataWedge.kt](app/src/main/java/com/example/zebrascan/DataWedge.kt): profil ayarı ve okutma komutu
- [MainActivity.kt](app/src/main/java/com/example/zebrascan/MainActivity.kt): barkodu alma ve ekran
- [AndroidManifest.xml](app/src/main/AndroidManifest.xml): `<queries>` kaydı
- [ZebraScanTest.apk](ZebraScanTest.apk): kurulabilir test sürümü (Android 13 ve üzeri)
