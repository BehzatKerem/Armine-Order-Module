# Offline Toptan Sipariş: API Dökümanı

Zebra barkodlu el terminallerinde internet olmadan toptan sipariş alabilmek için ArmineRFID
API'sindeki endpoint'leri ve uygulamanın bunları nasıl kullandığını anlatır.

**Durum:** Üç endpoint de yazıldı, uygulama bunlara göre uyarlandı. Gerçek Nebim ile deneme henüz yapılmadı.

Servisin ayrıntılı dökümanı:
[Offline toptan sipariş: veri indirme API'si](https://claude.ai/artifact/CUypAyuWYotRSsxsp4sZPt)

## 1. Özet

| # | Endpoint | Ne zaman çağrılır |
|---|---|---|
| 1 | `GET /api/FrogMobileHandheldOfflineWholesaleOrder/Customers` | Offline Ayarlar → verileri indir |
| 2 | `GET /api/FrogMobileHandheldOfflineWholesaleOrder/Barcodes` | Offline Ayarlar → verileri indir |
| 3 | `POST /api/FrogMobileHandheldOfflineWholesaleOrder/WholesaleCreate` | Sipariş gönderilirken |

Depolar için yeni endpoint gerekmez. Mevcut `FrogMobileHandheldWarehouse/GetWarehouses` kullanılır.

**Mevcut endpoint'ler neden yetmiyor?**

- `FrogMobileHandheldCustomer/Search` en az 2 karakter ister, tüm müşterileri döndürmez.
- `GetProductByBarcode` tek barkod, `WholeSaleSummaryCheckInfo` en fazla 500 barkod sorgular. İkisi de
  tüm barkodları listelemez.
- `FrogMobileHandheldWholesaleOrder/WholesaleCreate` yalnızca `epcs` alır. Aynı EPC'leri teke düşürdüğü
  için barkod + adet bu alanla gönderilemez: aynı barkoddan 5 adet, 1 adet sayılır.

## 2. Ortak kurallar

- **Yetki:** Diğer FrogMobile endpoint'leriyle aynı. JWT ve `auth_source = FrogMobile` kontrolü.
- **Yanıt zarfı:** Mevcut `ApiResponse<T>`, camelCase JSON: `success`, `message`, `data`.

| HTTP | Anlamı | Uygulama ne yapar |
|---|---|---|
| 200 | Başarılı | Devam eder. Siparişte sonucu `status` belirler (5. bölüm) |
| 400 | Doğrulama hatası | `message` gösterilir, sipariş cihazda kalır |
| 401 | Oturum geçersiz | Yeniden giriş ister, sipariş cihazda kalır |
| 409 | Sipariş şu an işleniyor, veritabanı uyuşmuyor veya GUID başka bir işlemde kullanılmış (yalnızca endpoint 3) | Sipariş "Bekliyor" kalır, sonra tekrar denenir |
| 500 | Sunucu hatası | Sipariş cihazda kalır, tekrar denenebilir |

## 3. Müşteri ve barkod indirme

```http
GET /api/FrogMobileHandheldOfflineWholesaleOrder/Barcodes?after=&pageSize=5000
GET /api/FrogMobileHandheldOfflineWholesaleOrder/Customers?after=&pageSize=2000
```

Yanıttaki `data`: `databaseName`, `totalCount` ve `serverTime` (yalnızca ilk parçada), `nextCursor`, `hasMore`, `items`.

Uygulamanın davranışı:

- `hasMore = false` olana kadar `after = nextCursor` ile devam eder. Cursor kırpılmaz, URL için kodlanır.
- `databaseName`, oturumdaki veritabanından farklıysa indirmeyi durdurur.
- Parçaları bellekte toplar, hepsi inince tek işlemde eskisiyle değiştirir. Yarıda kalan indirme
  eski veriyi bozmaz. Cursor saklanmaz, yeniden denemede baştan başlar.
- Boş liste gelirse hata verir ve eski veriyi silmez.
- `barcodeTypeCode`, `brand`, `mainGroup` ve `subGroup` alanlarını kullanmaz.

### Yalnızca yeni barkodlar

`Barcodes` isteğine `since` eklenirse, o andan sonra barkodu veya ürünü eklenen ya da değişen kayıtlar gelir:

```http
GET /api/FrogMobileHandheldOfflineWholesaleOrder/Barcodes?after=&pageSize=5000&since=2026-12-30T09:15:00.123
```

- `since`, önceki yanıttaki `serverTime` değeridir ve aynen gönderilir. Her parçada aynı değer kullanılır.
- Sunucu 10 dakika geriden başlar. Tekrar gelen barkodun üzerine yazılır.
- Boş liste normaldir, yeni barkod yok demektir.
- Silinen barkodlar, yalnızca ürün/renk adı değişen kayıtlar ve müşteriler bu yolla güncellenmez; tam indirme gerekir.

Offline Ayarlar'da **Yeni Barkodları Al** bunu, **Tümünü Yeniden İndir** tam indirmeyi yapar.

## 4. Barkod kapsamı

Sunucu yalnızca ARMİNE markasının belirli eşarp ve şal alt gruplarını döner. Listede olmayan barkod
okutulunca uygulama "Kayıtlı değil" uyarısı verir ve siparişe eklemez.

Aynı barkod birden fazla üründeyse sunucu `ItemCode, ColorCode, ItemDim1Code` sırasındaki ilk satırı
döner. Sipariş gönderilirken barkod aynı kuralla ürüne çevrilmelidir.

## 5. Sipariş gönderme

`POST /api/FrogMobileHandheldOfflineWholesaleOrder/WholesaleCreate`

```json
{
  "orderGuid": "a1b2c3d4-e5f6-7890-abcd-ef1234567890",
  "databaseName": "Armine",
  "customerCode": "120.01.0001",
  "companyCode": "1",
  "officeCode": "M01",
  "wareHouseCode": "M01",
  "orderDate": "2026-12-29",
  "description": "",
  "lines": [
    { "barcode": "8684726565948", "quantity": 5 }
  ]
}
```

- `orderGuid` cihazda bir kez üretilir, her denemede aynı gider.
- `orderDate` siparişin cihazda alındığı gündür (`yyyy-MM-dd`).
- Sunucu 2000 satır ve satırda 100000 adede izin verir. Uygulama 500 satır ve 9999 adetle sınırlar.
- `isCompleted` ve `isReturn` gönderilmez, sunucu varsayılanları (`true`, `false`) geçerlidir.

Yanıttaki `data`: `headerId`, `orderGuid`, `status`, `statusMessage`, `lineCount`, `totalQuantity`.
Sonucu `success` değil `status` belirler:

| Yanıt | Uygulamadaki durum | Sonrası |
|---|---|---|
| 200 `Sent` | Gönderildi | Kilitli |
| 200 `Failed` | Bekliyor | `statusMessage` gösterilir. Düzeltilip tekrar gönderilebilir |
| 200 `Unknown` | Kontrolde | Kilitli, cihazdan tekrar gönderilmez. Merkez yönetim ekranından sonuçlandırır |
| 400 | Bekliyor | `message` gösterilir, düzeltilebilir |
| 401, 403, 404 veya bağlantı kurulamadı | Bekliyor | Toplu gönderim durur |
| 409 | Bekliyor | `message` gösterilir, sonra tekrar denenir |
| 500, yanıt gelmedi veya `status` tanınmıyor | Bekliyor, içerik kilitli | Aynı `orderGuid` ile tekrar gönderilir |

**30.12.2026 değişiklikleri** (API yayınlanınca geçerli olur, istek ve yanıt alanları aynı kalır). Sipariş gönderimi
Barkod Terminal ile ortak kodu kullanır, ayrıntılar [BARKOD_TERMINAL_API.md](BARKOD_TERMINAL_API.md) 7.3'tedir:

- Nebim'den gelen bütün HTTP 5xx yanıtları `Unknown` olur. Önceden yalnızca 502, 503 ve 504 böyleydi, 500 `Failed` oluyordu.
- Nebim'in `ModelType` ve hata mesajı içermeyen JSON yanıtı da `Unknown` olur.
- Nebim siparişi reddederse `statusMessage` yalnızca asıl mesajı taşır, ham yanıt sistem loglarında kalır.
- Barkod Terminal siparişinin GUID'i bu endpoint'e gelirse 409 döner.

## 6. İlk sürümün kapsamı

| Konu | Karar |
|---|---|
| Fiyat | İndirilmez, siparişte gösterilmez |
| Stok | İndirilmez. Cihazdaki stok indirildiği anda eskimeye başlar |
| Güncelleme | Barkodda yalnızca yeniler alınabilir (3. bölüm). Müşteride her seferinde tam indirme |
| Yönetim ekranı | Mevcut toptan sipariş ekranı offline siparişleri de listeler ve `Unknown` olanları sonuçlandırır |

## 7. Test listesi

**Müşteri ve barkod**

- [ ] Tüm sayfalar gezildiğinde toplam satır, ilk sayfadaki `totalCount` ile aynı
- [ ] Son sayfada `hasMore = false`
- [ ] FrogMobile olmayan token ile 401
- [ ] Nebim'e yeni barkod eklenince "Yeni Barkodları Al" onu getirir, diğer barkodlar cihazda kalır
- [ ] Hatalı `since` → 400

**Sipariş**

- [ ] 1 barkod, `quantity = 5` → Nebim'de tek satır, adet 5
- [ ] Aynı barkod iki satırda gelirse adetler toplanır
- [ ] Olmayan barkod → 200 `Failed`, mesajda barkod yazar, Nebim'de sipariş oluşmaz
- [ ] Nebim hatasından sonra aynı `orderGuid` tekrar gönderilebilir
- [ ] Gönderilmiş `orderGuid` tekrar gelirse 200 döner, Nebim'de ikinci sipariş oluşmaz
- [ ] Nebim yanıt vermezse 200 `Unknown` → uygulamada "Kontrolde", tekrar gönderilemez
- [ ] Aynı `orderGuid` ile aynı anda iki istek → Nebim'de tek sipariş
- [ ] Mevcut RFID `WholesaleCreate` akışı eskisi gibi çalışır
