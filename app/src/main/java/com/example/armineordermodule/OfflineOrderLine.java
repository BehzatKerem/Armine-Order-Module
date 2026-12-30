package com.example.armineordermodule;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

import java.util.Locale;

/**
 * Siparis satiri. Urun bilgisi okutma anindaki haliyle kopyalanir; veriler yeniden
 * indirildiginde eski siparisin gorunumu bozulmaz.
 */
@Entity(tableName = "order_lines",
        foreignKeys = @ForeignKey(entity = OfflineOrder.class, parentColumns = "localId",
                childColumns = "orderId", onDelete = ForeignKey.CASCADE),
        indices = {@Index(value = {"orderId", "barcode"}, unique = true)})
public class OfflineOrderLine {
    @PrimaryKey(autoGenerate = true)
    public long id;
    @NonNull
    public String orderId = "";
    @NonNull
    public String barcode = "";
    @NonNull
    public String itemCode = "";
    @NonNull
    public String itemDescription = "";
    @NonNull
    public String colorCode = "";
    @NonNull
    public String colorDescription = "";
    @NonNull
    public String itemDim1Code = "";
    public int qty;
    /** Online sipariste urunun sunucudan en son ogrenilen stogu; offline sipariste {@code null}. */
    @Nullable
    public Double availableQty;
    /** Buyuk olan son okutulandir; listede ustte durur. */
    public long scanOrder;

    /** Stok barkoda degil urune aittir: ayni urunun iki barkodu ayni stogu paylasir. */
    String variantKey() {
        return (itemCode + '|' + colorCode + '|' + itemDim1Code).toUpperCase(Locale.ROOT);
    }
}
