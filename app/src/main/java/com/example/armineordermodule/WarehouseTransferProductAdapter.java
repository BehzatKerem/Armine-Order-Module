package com.example.armineordermodule;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Depo transferi okutma listesi: EPC'ler barkoda gore gruplanmis tek satir
 * (urun adi, beden, okutulan adet, kaynak depodaki stok).
 */
public class WarehouseTransferProductAdapter
        extends RecyclerView.Adapter<WarehouseTransferProductAdapter.ViewHolder> {

    public enum LookupState {
        LOADING,
        LOADED,
        ERROR,
        /** Stok Hatalari listesi: urun listeden cikarildi, sebep errorMessage'da. */
        REMOVED,
        /** Urun barkodu icermeyen etiketler (ör. E280...): tek satirda toplanir, sorgulanmaz. */
        UNDEFINED
    }

    /** Bir barkodun ekrandaki satiri. */
    public static final class Row {
        public final String barcode;
        public final int qty;
        public final LookupState state;
        @Nullable
        public final WarehouseProductInfo product;
        @Nullable
        public final String errorMessage;

        public Row(String barcode, int qty, LookupState state,
                   @Nullable WarehouseProductInfo product, @Nullable String errorMessage) {
            this.barcode = barcode;
            this.qty = qty;
            this.state = state;
            this.product = product;
            this.errorMessage = errorMessage;
        }
    }

    public interface Listener {
        /** Cop kutusu: Iptal Barkod modalini acar. */
        void onDeleteClick(Row row);

        /** Stok bilgisi alinamamis satira dokunuldu: tekrar sorgula. */
        void onRetryClick(Row row);
    }

    /** Satirdaki tik degisti (bkz. setSelectionListener). */
    public interface SelectionListener {
        void onSelectionChanged(Row row, boolean selected);
    }

    /** Durum metni ile okutulan adet arasina konur (bkz. buildMeta). */
    private static final String SEPARATOR = "  •  ";

    private final List<Row> rows = new ArrayList<>();
    @Nullable
    private Listener listener;
    @Nullable
    private SelectionListener selectionListener;
    /** Tiki kaldirilmis barkodlar. Burada olmayan her satir secilidir; yeni satir tikli gelir. */
    private final Set<String> uncheckedBarcodes = new HashSet<>();
    private boolean showStock = true;
    private boolean countingMode = false;

    /**
     * RFID sayim: stok sadece bilgi icindir, stok hatasi gosterilmez. Okutulan adet sagda degil,
     * depo stogunun yaninda yazilir ("Depo stogu: 5  •  Okutulan: 3").
     */
    public void setCountingMode(boolean countingMode) {
        this.countingMode = countingMode;
        notifyDataSetChanged();
    }

    /**
     * false: bulunan urunlerde depo stogu satiri gizlenir (ör. stok kontrolu kapali siparis).
     * Yukleniyor / hata / bulunamadi durumlari yine gosterilir.
     */
    public void setShowStock(boolean showStock) {
        this.showStock = showStock;
        notifyDataSetChanged();
    }

    /** Verilmezse (Iptal Barkod modali) cop kutusu gizlenir, satir dokunusu bos kalir. */
    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
        notifyDataSetChanged();
    }

    /** Verilirse her satirda tik kutusu gorunur; satirin herhangi bir yerine dokunmak tiki degistirir. */
    public void setSelectionListener(@Nullable SelectionListener selectionListener) {
        this.selectionListener = selectionListener;
        notifyDataSetChanged();
    }

    /** Satir listesi yenilense de tik durumu barkoda gore korunur. */
    public boolean isSelected(@Nullable String barcode) {
        return !uncheckedBarcodes.contains(barcode);
    }

    private void toggleSelection(ViewHolder holder, Row row) {
        boolean selected = !isSelected(row.barcode);
        if (selected) {
            uncheckedBarcodes.remove(row.barcode);
        } else {
            uncheckedBarcodes.add(row.barcode);
        }
        holder.cbSelected.setChecked(selected);
        if (selectionListener != null) {
            selectionListener.onSelectionChanged(row, selected);
        }
    }

    public void submitList(List<Row> newRows) {
        rows.clear();
        if (newRows != null) {
            rows.addAll(newRows);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_warehouse_transfer_product, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Row row = rows.get(position);
        holder.bind(row, showStock, countingMode);
        if (listener != null) {
            holder.btnDelete.setVisibility(View.VISIBLE);
            holder.btnDelete.setOnClickListener(v -> {
                if (listener != null) {
                    listener.onDeleteClick(row);
                }
            });
            if (row.state == LookupState.ERROR) {
                holder.itemView.setOnClickListener(v -> {
                    if (listener != null) {
                        listener.onRetryClick(row);
                    }
                });
            } else {
                holder.itemView.setOnClickListener(null);
                holder.itemView.setClickable(false);
            }
        } else {
            holder.btnDelete.setVisibility(View.GONE);
            holder.btnDelete.setOnClickListener(null);
            holder.itemView.setOnClickListener(null);
            holder.itemView.setClickable(false);
        }
        if (selectionListener != null) {
            holder.cbSelected.setVisibility(View.VISIBLE);
            holder.cbSelected.setChecked(isSelected(row.barcode));
            holder.itemView.setOnClickListener(v -> toggleSelection(holder, row));
        } else {
            holder.cbSelected.setVisibility(View.GONE);
        }
    }

    @Override
    public int getItemCount() {
        return rows.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final ImageButton btnDelete;
        final CheckBox cbSelected;
        private final TextView tvName;
        private final TextView tvQty;
        private final TextView tvMeta;
        private final TextView tvStock;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            btnDelete = itemView.findViewById(R.id.btnLineDelete);
            cbSelected = itemView.findViewById(R.id.cbProductSelected);
            tvName = itemView.findViewById(R.id.tvProductName);
            tvQty = itemView.findViewById(R.id.tvProductQty);
            tvMeta = itemView.findViewById(R.id.tvProductMeta);
            tvStock = itemView.findViewById(R.id.tvProductStock);
        }

        void bind(Row row, boolean showStock, boolean countingMode) {
            Context context = itemView.getContext();
            tvQty.setText(context.getString(R.string.warehouse_transfer_row_qty, row.qty));
            tvQty.setVisibility(countingMode ? View.GONE : View.VISIBLE);

            int subtitleColor = ContextCompat.getColor(context, R.color.login_subtitle);
            int errorColor = ContextCompat.getColor(context, R.color.login_error);
            int okColor = ContextCompat.getColor(context, R.color.login_primary);

            if (row.state == LookupState.UNDEFINED) {
                tvName.setText(R.string.product_row_undefined_tag);
                tvMeta.setText(R.string.product_row_undefined_tag_meta);
                tvStock.setVisibility(View.GONE);
                return;
            }

            WarehouseProductInfo product = row.product;
            tvName.setText(product != null && product.found ? product.displayName() : row.barcode);
            tvMeta.setText(buildMeta(context, row.barcode, product));
            tvStock.setVisibility(View.VISIBLE);

            if (countingMode) {
                bindCountingStock(context, row, product, subtitleColor, errorColor, okColor);
                return;
            }

            switch (row.state) {
                case LOADING:
                    tvStock.setText(R.string.warehouse_transfer_row_stock_loading);
                    tvStock.setTextColor(subtitleColor);
                    break;
                case REMOVED:
                    tvStock.setText(row.errorMessage != null ? row.errorMessage : "");
                    tvStock.setTextColor(errorColor);
                    break;
                case ERROR:
                    tvStock.setText(context.getString(R.string.warehouse_transfer_row_stock_error,
                            row.errorMessage != null ? row.errorMessage : ""));
                    tvStock.setTextColor(errorColor);
                    break;
                case LOADED:
                default:
                    if (product == null || !product.found) {
                        tvStock.setText(R.string.warehouse_transfer_row_not_found);
                        tvStock.setTextColor(errorColor);
                    } else if (!showStock) {
                        tvStock.setVisibility(View.GONE);
                    } else if (row.qty > product.availableQty) {
                        tvStock.setText(context.getString(R.string.warehouse_transfer_row_stock_short,
                                product.formattedAvailableQty()));
                        tvStock.setTextColor(errorColor);
                    } else {
                        tvStock.setText(context.getString(R.string.warehouse_transfer_row_stock,
                                product.formattedAvailableQty()));
                        tvStock.setTextColor(okColor);
                    }
                    break;
            }
        }

        /**
         * RFID sayim satiri: "Depo stogu: X  •  Okutulan: Y". Okutulan adet stoktan fazla ya da
         * stok sifir olsa da kirmizi gosterilmez. Kirmizi sadece urun bulunamazsa ve stok bilgisi
         * alinamazsa (dokunarak tekrar sorgulanir).
         */
        private void bindCountingStock(Context context, Row row, @Nullable WarehouseProductInfo product,
                                       int subtitleColor, int errorColor, int okColor) {
            String scanned = SEPARATOR + context.getString(R.string.rfid_counting_row_scanned, row.qty);
            switch (row.state) {
                case LOADING:
                    tvStock.setText(context.getString(R.string.rfid_counting_row_stock_loading) + scanned);
                    tvStock.setTextColor(subtitleColor);
                    break;
                case ERROR:
                    tvStock.setText(context.getString(R.string.rfid_counting_row_stock_unknown) + scanned
                            + "\n" + context.getString(R.string.warehouse_transfer_row_stock_error,
                            row.errorMessage != null ? row.errorMessage : ""));
                    tvStock.setTextColor(errorColor);
                    break;
                case LOADED:
                default:
                    if (product == null || !product.found) {
                        tvStock.setText(context.getString(R.string.warehouse_transfer_row_not_found) + scanned);
                        tvStock.setTextColor(errorColor);
                    } else {
                        tvStock.setText(context.getString(R.string.warehouse_transfer_row_stock,
                                product.formattedAvailableQty()) + scanned);
                        tvStock.setTextColor(okColor);
                    }
                    break;
            }
        }

        private static String buildMeta(Context context, String barcode, WarehouseProductInfo product) {
            StringBuilder meta = new StringBuilder(barcode != null ? barcode : "");
            if (product != null && product.found && !TextUtils.isEmpty(product.itemMeasure)) {
                meta.append("  •  ").append(context.getString(
                        R.string.warehouse_transfer_row_size, product.itemMeasure));
            }
            return meta.toString();
        }
    }
}
