# Barkod Terminal: Backend Yapılacaklar Dökümanı

ArmineRFID API'sine eklenecek **Barkod Terminal** servisinin tanımı. Servis, RFID okuyucusu olmayan
barkodlu el terminalleri (Zebra TC21/TC22) içindir ve internet varken çalışır.

**Durum (30.12.2026):** Backend yazıldı, migration `FrogRFID` veritabanına uygulandı. API henüz
yayınlanmadı. Testler yerel veritabanı ve sahte Nebim sunucusuyla yapıldı, gerçek Nebim ve gerçek
terminalle henüz denenmedi. Alan adı veya davranış değişirse bu döküman da güncellenmelidir.

## 1. Kapsam

| İşlem | Bu sürümde | Not |
|---|---|---|
| Toptan Sipariş | Var | Stok kontrolü açılıp kapatılabilir |
| Depo Transferi | Var | Stok kontrolü her zaman açık |
| Ofis Depo Sayım | Yok | Sonra ayrı ele alınacak |

RFID akışından farkı: RFID'de her etiketin tekil bir EPC'si vardır ve adet, EPC sayısıdır. Barkod
terminalinde EPC yoktur, satır **barkod + miktar**dır. RFID endpoint'leri `epcs` beklediği ve aynı
değeri teke düşürdüğü için kullanılamaz.

**Değişmeyecekler:** RFID endpoint'lerinin ve `FrogMobileHandheldOfflineWholesaleOrder` endpoint'lerinin
istek ve yanıtları aynı kalır. Kullanımda olan terminaller var. Offline siparişte bilerek istenen tek
davranış değişikliği 7.3'tedir.

## 2. Endpoint'ler

Yeni controller: `FrogMobileBarcodeTerminalController`, `[Route("api/[controller]")]`

| # | Endpoint | Ne zaman çağrılır |
|---|---|---|
| 1 | `GET /api/FrogMobileBarcodeTerminal/Ping` | Servis ayakta mı kontrolü |
| 2 | `POST /api/FrogMobileBarcodeTerminal/GetProduct` | Listede olmayan bir barkod okutulunca |
| 3 | `POST /api/FrogMobileBarcodeTerminal/WholesaleCreate` | Sipariş tamamlanınca |
| 4 | `POST /api/FrogMobileBarcodeTerminal/WarehouseTransferCreate` | Transfer tamamlanınca |

Yenisi gerekmeyen, aynen kullanılacak mevcut endpoint'ler:

- `FrogMobileHandheld/Login`
- `FrogMobileHandheldCustomer/Search`
- `FrogMobileHandheldWarehouse/GetWarehouses`
- `FrogMobileHandheldWarehouse/SearchWarehouse` (transferde hedef depo araması)

## 3. Ortak kurallar

- **Yetki:** JWT ve `auth_source = FrogMobile`. `FrogMobileHandheldOfflineWholesaleOrderController`
  içindeki `RequireFrogMobileAuth` ve `jti` kontrolüyle aynı.
- **Veritabanı:** İstekteki `databaseName`, `jti` ile bulunan oturumun veritabanıyla karşılaştırılır.
  Farklıysa 409 döner. Offline servis bunu zaten yapıyor, aynı yöntem kullanılır.
- **Zarf:** `ApiResponse<T>`, camelCase: `success`, `message`, `data`.
- **İptal:** 3 ve 4 numaralı endpoint'lerde istemcinin `CancellationToken`'ı servise verilmez.
  Terminal bağlantıyı kesse bile Nebim gönderimi yarıda bırakılmaz.
- Metin alanları işlenmeden önce `Trim` edilir.

| HTTP | Anlamı | Terminal ne yapar |
|---|---|---|
| 200 | İşlendi. Endpoint 3 ve 4'te sonucu `status` belirler | `status`'e göre davranır |
| 400 | Doğrulama hatası | `message` gösterir, taslak düzeltilebilir |
| 401 | Oturum geçersiz | Yeniden giriş ister, taslak kalır |
| 409 | Kayıt şu an işleniyor, veritabanı uyuşmuyor veya GUID başka bir işlemde kullanılmış | `message` gösterir, taslak kalır |
| 500 | Beklenmeyen hata | Taslağın içeriğini kilitler, aynı GUID ile tekrar dener |

## 4. Barkod ve stok kuralları

Bu kurallar `GetProduct`, sipariş ve transferde **aynı** olmalıdır. Ayrılırsa terminalde görünen ürün
ile Nebim'e giden ürün farklı olabilir.

### 4.1 Barkoddan ürüne

- Filtre: `BarcodeTypeCode = N'ARM' AND ItemTypeCode = 1`
- Aynı barkod birden fazla üründe varsa `ORDER BY ItemCode, ColorCode, ItemDim1Code` sırasındaki **ilk**
  satır alınır.
- Kural `NebimVariantService` içindedir. Üç işlem de, RFID ve offline sipariş de bunu kullanır.
- Transfer servisindeki aynı adlı metotta `ItemTypeCode` filtresi ve sıralama **yoktur**. Oradan
  kopyalanmamalı.

### 4.2 Stok

- Kaynak: `dbo.ItemInventory.AvailableInventoryQty1`, seçilen `OfficeCode` ve `WarehouseCode` için.
- Anahtar: **ürün varyantı**, yani `ItemTypeCode + ItemCode + ColorCode + ItemDim1Code`. Barkod değil:
  bir varyantın birden fazla barkodu olabilir ve hepsi aynı stoğu paylaşır.
- Varyant için birden fazla stok satırı gelirse `SUM` alınır.
- Stok satırı yoksa stok **0** kabul edilir, ürün "bulunamadı" sayılmaz.

```sql
SELECT ItemCode, ColorCode, ItemDim1Code,
       SUM(AvailableInventoryQty1) AS AvailableQty
FROM dbo.ItemInventory WITH (NOLOCK)
WHERE ItemTypeCode = 1
  AND OfficeCode = @OfficeCode
  AND WarehouseCode = @WarehouseCode
  AND ItemCode IN (@ItemCode0, @ItemCode1, ...)
GROUP BY ItemCode, ColorCode, ItemDim1Code
```

SQL Server bir sorguda en fazla 2100 parametre kabul eder. `ItemCode` listesi tekilleştirilip 1000'erli
gruplarla sorgulanmalı.

### 4.3 Kayıt sırasında kontrol

1. Satırlar varyanta çevrilir ve istenen miktarlar varyant bazında toplanır.
2. Her varyantta `istenen <= AvailableQty` olmalıdır.
3. Bir varyant bile yetmezse **hiçbir şey Nebim'e gönderilmez**. Kısmi sipariş veya transfer oluşturulmaz.
4. Sonuç 200 ve `status = Failed`, `failureCode = InsufficientStock` olur. Yetmeyen varyantların **tamamı**
   `stockIssues` içinde döner.

Terminal okutma anında zaten kontrol eder. Sunucudaki kontrol, okutma ile gönderim arasında stoğun
değişmesi içindir. Stok rezerve edilmez: aynı anda gönderen iki terminal kontrolü birlikte geçebilir.
Bu sürümde kabul edilmiştir.

## 5. `POST GetProduct`

İstek:

```json
{
  "databaseName": "V3_ORNEK",
  "barcode": "8684726565948",
  "officeCode": "M01",
  "warehouseCode": "M01"
}
```

| Alan | Kural |
|---|---|
| `databaseName` | Zorunlu, en fazla 128 |
| `barcode` | Zorunlu, en fazla 50 |
| `officeCode`, `warehouseCode` | Zorunlu, en fazla 20. Transferde **çıkış** deposudur |

Yanıt `data`:

```json
{
  "found": true,
  "barcode": "8684726565948",
  "itemCode": "ORNEK01",
  "colorCode": "001",
  "itemDim1Code": "90",
  "productName": "ÖRNEK EŞARP - SİYAH",
  "officeCode": "M01",
  "warehouseCode": "M01",
  "availableQty": 12
}
```

- Barkod kayıtlı değilse **200** ve `found = false` döner, 404 değil. Ürün alanları boş, `availableQty` 0 olur.
- Tek ürün döner, liste dönmez (4.1).
- Stok 0 ise `found = true`, `availableQty = 0`. Terminal "kayıtlı değil" ile "stok yok" uyarılarını bununla ayırır.
- `availableQty` sayı olarak döner, eksi stok varsa olduğu gibi döner.
- `productName`: Türkçe ürün adı ve renk adı, `ItemDescription - ColorDescription`.

Mevcut `GetProductByBarcode` sorgusu kopyalanırken iki yer düzeltilmeli:

- `cdItemDesc` yalnızca `ItemCode` ile bağlanıyor. `ItemTypeCode` da eklenmeli, yoksa satır çoğalabilir.
- Açıklama tabloları `INNER JOIN` ile bağlı. `LEFT JOIN` olmalı (dil filtresi `ON` içinde), yoksa
  Türkçe açıklaması olmayan ürün "kayıtlı değil" görünür.

## 6. `POST WholesaleCreate`

### 6.1 İstek

```json
{
  "orderGuid": "a1b2c3d4-e5f6-7890-abcd-ef1234567890",
  "databaseName": "V3_ORNEK",
  "customerCode": "120.01.0001",
  "companyCode": "1",
  "officeCode": "M01",
  "wareHouseCode": "M01",
  "orderDate": "2026-12-30",
  "description": "",
  "stockControl": true,
  "lines": [
    { "barcode": "8684726565948", "quantity": 5 }
  ]
}
```

| Alan | Kural |
|---|---|
| `orderGuid` | Zorunlu, boş GUID olamaz. Terminalde bir kez üretilir, her denemede aynı gelir |
| `databaseName` | Zorunlu, en fazla 128 |
| `customerCode` | Zorunlu, en fazla 50 |
| `companyCode`, `officeCode`, `wareHouseCode` | Zorunlu, en fazla 20. Yazım offline endpoint ile aynı: `wareHouseCode` |
| `orderDate` | Zorunlu, `yyyy-MM-dd` |
| `description` | İsteğe bağlı, en fazla 500 |
| `stockControl` | Zorunlu (`bool?` + `[Required]`). Gönderilmezse 400 döner, sessizce `false` sayılmaz |
| `lines` | 1–2000 satır. `barcode` zorunlu, en fazla 50; `quantity` 1–100000 |

- Aynı barkod birden fazla satırda gelirse miktarlar toplanır.
- `isCompleted = true` ve `isReturn = false` sunucuda sabittir, istekte yer almaz.

### 6.2 Yanıt

```json
{
  "headerId": 1520,
  "orderGuid": "a1b2c3d4-e5f6-7890-abcd-ef1234567890",
  "status": "Failed",
  "statusMessage": "1 üründe stok yetersiz.",
  "failureCode": "InsufficientStock",
  "lineCount": 1,
  "totalQuantity": 5,
  "stockIssues": [
    {
      "barcodes": ["8684726565948"],
      "itemCode": "ORNEK01",
      "colorCode": "001",
      "itemDim1Code": "90",
      "requestedQty": 5,
      "availableQty": 3
    }
  ],
  "missingBarcodes": []
}
```

`stockIssues` ve `missingBarcodes` her zaman dizidir, boş olabilir, `null` olmaz. `barcodes`, bu varyant için
istekte gelen barkodların tamamıdır.

| `status` | Anlamı | Terminal |
|---|---|---|
| `Sent` | Nebim'de oluştu, veya bu GUID daha önce gönderilmişti | Tamamlandı, kilitlenir |
| `Failed` | Nebim'de oluşmadığı **kesin** | Düzeltilir, **aynı** GUID ile yeniden gönderilir |
| `Unknown` | Oluşmuş olabilir | Kilitlenir, terminalden gönderilmez. Merkez sonuçlandırır |

| `failureCode` | Ne zaman |
|---|---|
| `InsufficientStock` | 4.3 kontrolü geçilemedi |
| `BarcodeNotFound` | Ürüne çevrilemeyen barkod var. Tamamı `missingBarcodes` içinde |
| `NebimRejected` | Nebim hata döndü, sade mesajı `statusMessage` içinde (7.3, Ret mesajı) |
| `NebimUnavailable` | Nebim oturumu açılamadı, sipariş hiç gönderilmedi |
| `null` | `Sent` veya `Unknown` |

### 6.3 Uygulama yöntemi

Yeni bir sipariş akışı yazılmamalı. `FrogMobileHandheldWholesaleOrderService.Offline.cs` içindeki çekirdek
(kilit, durumlar, Nebim gönderimi, `Unknown` çözümü) ortak kullanılmalı. Tablolar da aynı kalır:
`FrogMobileHandheldWholesaleCreateHeaders` ve `FrogMobileHandheldOfflineWholesaleLines`.

`FrogMobileHandheldWholesaleCreateHeaders` tablosuna iki kolon eklenir:

| Kolon | Tip | Açıklama |
|---|---|---|
| `Source` | `nvarchar(20) NULL` | `Offline` veya `BarcodeTerminal`. Bundan sonra offline endpoint de `Offline` yazar |
| `StockControl` | `bit NOT NULL DEFAULT 0` | İstekteki değer. Offline'da her zaman 0 |

Eski kayıtlarda `Source` boş kalır. `Source` boş ve `OfflineNebimStatus` doluysa kayıt offline,
ikisi de boşsa RFID'dir.

İşlem sırası:

1. İstek doğrulanır, oturum ve veritabanı kontrol edilir.
2. `OrderGuid` kilidi alınır (`WithOfflineOrderLockAsync`). Alınamazsa 409.
3. Aynı GUID ile kayıt varsa:
   - Önce kaynağa bakılır. Kaydın kaynağı `BarcodeTerminal` değilse → 409, **sipariş gönderilmiş olsa
     bile**. `Sent` dönseydi terminal kendi siparişinin gittiğini sanırdı. Aynı şekilde offline endpoint
     de `BarcodeTerminal` kaydına 409 döner.
   - `IsNebimSend = true` → `Sent` döner, Nebim'e gidilmez.
   - `Unknown` → `Unknown` döner, Nebim'e gidilmez.
   - `Sending` → önceki gönderim yarıda kalmıştır. `Unknown` yapılıp döner.
   - `Pending` veya `Failed` → başlık ve satırlar yeni istekle değiştirilir, devam edilir.
4. Başlık ve satırlar `Pending` olarak kaydedilir.
5. Barkodlar ürüne çevrilir. Eksik varsa `Failed` / `BarcodeNotFound`.
6. Nebim oturumu açılır. Açılamazsa `Failed` / `NebimUnavailable`.
7. `StockControl = true` ise stok kontrol edilir. Yetmiyorsa `Failed` / `InsufficientStock`.
   Oturum açmak uzun sürebildiği için stok kontrolü oturumdan **sonra** yapılır.
8. Durum `Sending` olarak **kaydedilir**, sonra Nebim'e gönderilir.
9. Sonuç `Sent`, `Failed` veya `Unknown` olarak kaydedilir ve döner (7.3).

Stok sorgusu SQL hatası verirse istek 500 döner ve kayıt `Pending` kalır. Nebim'e gidilmediği için aynı
GUID ile tekrar denenmesi güvenlidir.

**Dikkat, yönetim ekranından tekrar gönderim:** `ResendOfflineAsync` isteği başlıktan yeniden kuruyor.
`Source` ve `StockControl` da taşınmalı. Taşınmazsa tekrar gönderimde stok kontrolü sessizce kapanır.

## 7. `POST WarehouseTransferCreate`

### 7.1 İstek

```json
{
  "transferGuid": "0f8fad5b-d9cb-469f-a165-70867728950e",
  "databaseName": "V3_ORNEK",
  "companyCode": "1",
  "officeCode": "M01",
  "warehouseCode": "M01",
  "toOfficeCode": "M02",
  "toWarehouseCode": "M02",
  "description": "",
  "lines": [
    { "barcode": "8684726565948", "quantity": 5 }
  ]
}
```

| Alan | Kural |
|---|---|
| `transferGuid` | Zorunlu, boş GUID olamaz. Her denemede aynı gelir |
| `databaseName` | Zorunlu, en fazla 128 |
| `companyCode`, `officeCode`, `warehouseCode`, `toOfficeCode`, `toWarehouseCode` | Zorunlu, en fazla 20 |
| `description` | İsteğe bağlı, en fazla 500 |
| `lines` | 6.1 ile aynı |

- Çıkış ve hedef depo aynıysa 400 döner. Ofis ve depo kodu **birlikte** karşılaştırılır: depo kodu aynı,
  ofis kodu farklıysa transfer kabul edilir.
- `stockControl` alanı **yoktur**. Çıkış deposunun stoğu her zaman kontrol edilir.
- RFID'deki parça (`chunkIndex`, `chunkCount`) yapısı gerekmez, transfer tek istekte gelir.
- `modelType`, `applicationCode`, `innerProcessType`, `isCompleted` ve mağaza kodları sunucuda sabittir, istenmez.

Yanıt 6.2 ile aynıdır; `orderGuid` yerine `transferGuid` döner. `status` ve `failureCode` anlamları da aynıdır.

### 7.2 Tablolar

RFID transfer tablolarına dokunulmaz, yeni tablolar açılır.

**`FrogMobileBarcodeTerminalTransferHeaders`**

| Kolon | Tip |
|---|---|
| `Id` | `int`, PK |
| `TransferGuid` | `uniqueidentifier`, **unique index** |
| `CompanyCode`, `OfficeCode`, `WarehouseCode`, `ToOfficeCode`, `ToWarehouseCode` | `nvarchar(20) NOT NULL` |
| `Description` | `nvarchar(500) NULL` |
| `DatabaseName` | `nvarchar(128) NOT NULL` |
| `NebimStatus` | `nvarchar(20) NOT NULL` (`Pending`, `Sending`, `Sent`, `Failed`, `Unknown`) |
| `NebimMessage` | `nvarchar(1000) NULL` |
| `CreatedAtUtc` | `datetime2 NOT NULL`, index |

**`FrogMobileBarcodeTerminalTransferLines`**

| Kolon | Tip |
|---|---|
| `Id` | `int`, PK |
| `HeaderId` | `int`, FK, cascade delete |
| `LineIndex` | `int` (0 tabanlı) |
| `Barcode` | `nvarchar(50) NOT NULL` |
| `Quantity` | `int NOT NULL` |

### 7.3 Uygulama yöntemi

İşlem sırası 6.3 ile aynıdır: kilit → mevcut kayıt kontrolü → `Pending` → barkod çevirme → Nebim oturumu →
stok → `Sending` → gönderim → sonuç.

Mevcut RFID transfer servisi **örnek alınmamalı**: Nebim çağrısını SQL transaction'ı içinde yapıyor ve
`Unknown` durumu yok. Bunun yerine offline siparişteki oturum kilidi yöntemi kullanılır.
Kilit adı: `BarcodeTerminalTransfer:{transferGuid}`.

Nebim'e giden JSON, RFID transferiyle aynıdır (`FrogMobileHandheldWarehouseTransferNebimPayload` yeniden
kullanılabilir):

```json
{
  "ModelType": 109,
  "ApplicationCode": "Inner",
  "CompanyCode": 1,
  "Description": "",
  "InnerProcessType": 4,
  "IsCompleted": true,
  "OfficeCode": "M01",
  "StoreCode": "",
  "WarehouseCode": "M01",
  "ToOfficeCode": "M02",
  "ToStoreCode": "",
  "ToWarehouseCode": "M02",
  "Lines": [
    { "ItemTypeCode": 1, "ItemCode": "ORNEK01", "ColorCode": "001", "ItemDim1Code": "90", "Qty1": 5 }
  ]
}
```

- `CompanyCode` sayısal ise JSON'da sayı yazılır (`NebimNumericStringJsonConverter`).
- `Description`, `TurkishAsciiHelper.ToAscii` ile çevrilir.
- Aynı varyanta giden barkodlar tek satırda toplanır.

**Nebim sonucunun sınıflandırılması (sipariş ve transfer için ortak):**

| Durum | `status` |
|---|---|
| Nebim başarılı yanıt verdi | `Sent` |
| Nebim JSON içinde hata döndü | `Failed` |
| HTTP 4xx | `Failed` |
| HTTP 5xx | `Unknown` |
| Zaman aşımı veya bağlantı kopması | `Unknown` |
| Yanıt okunamadı veya JSON nesnesi değil | `Unknown` |
| JSON nesnesi, ama `ModelType` de hata mesajı da yok | `Unknown` |

Son satır offline siparişte de geçerlidir. Böyle bir yanıt kaydın oluşmadığını kanıtlamaz, `Failed`
sayılırsa tekrar gönderim ikinci kaydı açabilir.

**Ret mesajı:** `Failed` / `NebimRejected` sonucunda `statusMessage` yalnızca Nebim'in asıl mesajını taşır, ham
yanıt ve `StackTrace` terminale gitmez. Offline siparişte de aynıdır.

- Satır hatasında ürün kodu eklenir: `Ürün Seri Numarası Boş Olamaz (E27YA9726D02 - 1242)`.
- Birden fazla hata ` / ` ile ayrılır.
- Yanıtta mesaj yoksa `Nebim istegi reddetti (HTTP 400).` yazılır.
- Ham yanıtın ilk 2000 karakteri ve gönderilen JSON, `SystemLogs.Detail` alanındadır (toplam en fazla 4000 karakter).

**5xx kuralı:** Bütün 5xx kodları `Unknown` sayılır. Nebim kaydı oluşturduktan sonra 500 dönerse, `Failed`
demek tekrar gönderimde ikinci siparişi açar. Kural ortak kodda (`NebimRecordSender`) olduğu için offline
siparişi de kapsar.

Nebim'in olağan retleri 500 ile döndürüp döndürmediği 30.12.2026'da `SystemLogs` kayıtlarından kontrol edildi
(24.09.2026 sonrası):

- Nebim'in kaydedilmiş 6 reddinin hepsi **HTTP 400** ve `ModelType: 0` ile gelmiş ("Barcode not found!",
  "Ürün Seri Numarası Boş Olamaz" gibi). Bunlar `Failed` olur.
- Kayıtlarda Nebim'den gelen 5xx yanıtı yok.

Örnek küçük olduğu için yayından sonra `Unknown` kayıtlarının mesajlarına bakılmalı. İçinde olağan bir ret
mesajı bulunan `StatusCode: 500` görülürse kural yeniden değerlendirilir.

## 8. Yönetim ekranı

**Sipariş:** Mevcut `HandheldWholesaleOrders` ekranı barkod terminali siparişlerini de listeler. Kaynak
(`RFID`, `Offline`, `Barkod Terminal`) ve stok kontrolü görünmeli. `Unknown` çözümü ve tekrar gönderim
bu siparişlerde de çalışmalı.

**Transfer:** Yeni bir liste ekranı gerekir. Terminal `Unknown` transferi kilitlediği için ekran olmadan
kayıt sonuçlandırılamaz.

- Kolonlar: tarih, çıkış ve hedef depo, toplam miktar, durum, mesaj. Satır detayı: barkod ve miktar.
- `Unknown` için "Nebim'de oluştu" (→ `Sent`) ve "Nebim'de oluşmadı" (→ `Failed`) işlemleri.
- `Failed` için tekrar gönder. Stok yeniden kontrol edilir.
- Sonuçlandırma aynı kilit altında yapılır. Kilit alınabildiği halde durum `Sending` ise kayıt yarıda
  kalmıştır ve `Unknown` gibi çözülebilir.

Merkezde sonuçlandırılan kayıt için terminal aynı GUID'i tekrar gönderirse 6.3'teki 3. adım doğru sonucu döner.

## 9. Terminalin davranışı

Backend'de iş gerektirmez, sözleşmenin nedenini anlatır.

- Yeni barkodda `GetProduct` çağrılır. Aynı barkodun sonraki okutmaları sunucuya gitmeden miktarı artırır.
- Stok karşılaştırması varyant bazında yapılır (`itemCode + colorCode + itemDim1Code`).
- Siparişte stok kontrolü açıkken, transferde her zaman: stok yetmiyorsa uyarı sesi çalar, ürün eklenmez
  veya miktar artmaz.
- Siparişte stok kontrolü kapalıyken stok sınırı uygulanmaz. Kayıtlı olmayan barkod yine eklenmez.
- Bağlantı koparsa okutulanlar taslak olarak cihazda kalır, bağlantı gelince devam edilir.
- `InsufficientStock` gelirse `stockIssues` içindeki ürünler işaretlenir, kullanıcı miktarı düzeltip
  yeniden gönderir.
- Uygulamanın yanıt bekleme süresi 120 saniyedir. Nebim oturumu ve gönderimi birlikte bundan uzun sürebilir.
  Bu durumda uygulama aynı GUID ile tekrar sorar; işlem sürüyorsa 409, bittiyse gerçek sonuç gelir.

## 10. Yapılacaklar

1. [x] Barkod çevirme kuralını ortak hale getir (4.1) ve stok kontrol metodunu yaz (4.2, 4.3)
2. [x] `IFrogMobileBarcodeTerminalService`, implementasyonu ve `Program.cs` kaydı
3. [x] Controller: `Ping`, `GetProduct`, `WholesaleCreate`, `WarehouseTransferCreate`
4. [x] Sipariş başlığına `Source` ve `StockControl`, ortak çekirdeğe stok adımı ve `failureCode`
5. [x] `ResendOfflineAsync` içinde `Source` ve `StockControl` taşınması
6. [x] Transfer tabloları ve servisi
7. [x] 5xx yanıtlarının `Unknown` sayılması
8. [x] EF migration (`20261230092315_AddBarcodeTerminal`). 30.12.2026'da `FrogRFID` veritabanına uygulandı.
   API başka bir veritabanıyla yayınlanırsa oraya da **önce** uygulanmalı, yoksa mevcut sipariş
   endpoint'leri de yeni kolonları bulamayıp hata verir
9. [x] Yönetim ekranları
10. [x] Nebim ret mesajlarının sadeleştirilmesi
11. [ ] API'nin yayınlanması
12. [ ] Gerçek Nebim ve gerçek terminalle deneme

## 11. Test listesi

İşaretli maddeler yerel veritabanı ve sahte Nebim sunucusuyla geçti. Gerçek Nebim ile ayrıca denenmeli.

**GetProduct**

- [x] Stoklu ürün → `found = true`, doğru `availableQty`
- [x] Stok kaydı olmayan ürün → `found = true`, `availableQty = 0`
- [x] Kayıtlı olmayan barkod → 200, `found = false`
- [x] Türkçe açıklaması olmayan ürün → `found = true`
- [x] Birden fazla üründe olan barkod → `GetProduct` ile Nebim'e giden ürün aynı
- [x] Oturumdakinden farklı `databaseName` → 409
- [x] FrogMobile olmayan token → 401

**Sipariş**

- [x] 1 barkod, `quantity = 5` → Nebim'de tek satır, adet 5
- [x] `stockControl = true`, stok 3, istenen 5 → `InsufficientStock`, Nebim'de sipariş yok
- [x] Aynı istek miktar 3 yapılıp aynı GUID ile gönderilir → `Sent`
- [x] `stockControl = false`, stok 3, istenen 5 → stok kontrolüne takılmaz
- [x] `stockControl` gönderilmez → 400
- [x] Aynı varyantın iki barkodu, 2 + 2 adet, stok 3 → `InsufficientStock`, `requestedQty = 4`
- [x] `Failed` sipariş yönetim ekranından tekrar gönderilir → stok yine kontrol edilir
- [x] Offline siparişin GUID'i bu endpoint'e gelir → 409

**Transfer**

- [x] Stok yeterli → Nebim'de çıkış ve hedef depo doğru, adet doğru
- [x] Stok yetersiz → `InsufficientStock`, Nebim'de transfer yok
- [x] Çıkış ve hedef depo aynı → 400
- [x] `Unknown` transfer yönetim ekranından her iki yönde sonuçlandırılabilir

**İkisi için ortak**

- [x] Gönderilmiş GUID tekrar gelir → `Sent`, Nebim'de ikinci kayıt yok
- [x] Aynı GUID ile aynı anda iki istek → Nebim'de tek kayıt
- [x] Nebim yanıt vermez veya 500 döner → `Unknown`, aynı GUID Nebim'e tekrar gitmez
- [x] Nebim oturumu açılamaz → `Failed` / `NebimUnavailable`, tekrar gönderilebilir
- [x] Nebim 400 döner → `Failed` / `NebimRejected`, `statusMessage` içinde yalnızca asıl mesaj, ham yanıt logda
- [x] Nebim `ModelType` ve hata mesajı olmayan bir JSON döner → `Unknown`
- [x] 2000 satırlık istek hatasız işlenir

**Eski akışlar**

- [x] RFID sipariş ve RFID transfer eskisi gibi çalışır
- [x] Offline sipariş eskisi gibi çalışır, stok kontrolü uygulanmaz
