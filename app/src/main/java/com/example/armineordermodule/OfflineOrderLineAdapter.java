package com.example.armineordermodule;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

class OfflineOrderLineAdapter extends RecyclerView.Adapter<OfflineOrderLineAdapter.ViewHolder> {

    interface Listener {
        void onEditQty(OfflineOrderLine line);

        void onDelete(OfflineOrderLine line);
    }

    private final List<OfflineOrderLine> items = new ArrayList<>();
    private final Listener listener;
    private boolean editable;
    /** Siparisteki adedi bilinen stogunu asan urunler. */
    private final Set<String> overStock = new HashSet<>();
    private boolean showStock;

    OfflineOrderLineAdapter(Listener listener) {
        this.listener = listener;
    }

    /** @param stockControl true ise satirda stok yazar, stogu asanlar kirmizi olur. */
    void submitList(List<OfflineOrderLine> lines, boolean editable, boolean stockControl) {
        this.editable = editable;
        // Gonderilmis sipariste eski stok bilgisi yaniltir.
        showStock = stockControl && editable;
        overStock.clear();
        overStock.addAll(findOverStock(lines));
        items.clear();
        items.addAll(lines);
        notifyDataSetChanged();
    }

    static Set<String> findOverStock(List<OfflineOrderLine> lines) {
        Map<String, Integer> totals = new HashMap<>();
        for (OfflineOrderLine line : lines) {
            totals.merge(line.variantKey(), line.qty, Integer::sum);
        }
        Set<String> over = new HashSet<>();
        for (OfflineOrderLine line : lines) {
            if (line.availableQty != null && totals.get(line.variantKey()) > line.availableQty) {
                over.add(line.variantKey());
            }
        }
        return over;
    }

    /** 12.0 yerine 12 yazar. */
    static String formatStock(double stock) {
        return stock == Math.rint(stock) ? String.valueOf((long) stock) : String.valueOf(stock);
    }

    static String name(OfflineOrderLine line) {
        return !TextUtils.isEmpty(line.itemDescription) ? line.itemDescription
                : !TextUtils.isEmpty(line.itemCode) ? line.itemCode : line.barcode;
    }

    static String detail(OfflineOrderLine line) {
        List<String> parts = new ArrayList<>();
        for (String part : new String[]{line.itemCode,
                TextUtils.isEmpty(line.colorDescription) ? line.colorCode : line.colorDescription,
                line.itemDim1Code}) {
            if (!TextUtils.isEmpty(part)) {
                parts.add(part);
            }
        }
        return TextUtils.join(" • ", parts) + "\n" + line.barcode;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_offline_order_line, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        OfflineOrderLine line = items.get(position);
        holder.name.setText(name(line));
        boolean over = showStock && overStock.contains(line.variantKey());
        String detail = detail(line);
        if (showStock && line.availableQty != null) {
            detail += "\n" + holder.itemView.getContext().getString(
                    over ? R.string.online_line_stock_short : R.string.online_line_stock,
                    formatStock(line.availableQty));
        }
        holder.detail.setText(detail);
        int detailColor = over ? R.color.login_error : R.color.login_subtitle;
        holder.detail.setTextColor(ContextCompat.getColor(holder.itemView.getContext(), detailColor));
        holder.qty.setText(String.valueOf(line.qty));
        holder.itemView.setOnClickListener(editable ? v -> listener.onEditQty(line) : null);
        holder.itemView.setClickable(editable);
        holder.delete.setVisibility(editable ? View.VISIBLE : View.GONE);
        holder.delete.setOnClickListener(v -> listener.onDelete(line));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView detail;
        final TextView qty;
        final View delete;

        ViewHolder(View view) {
            super(view);
            name = view.findViewById(R.id.tvLineName);
            detail = view.findViewById(R.id.tvLineDetail);
            qty = view.findViewById(R.id.tvLineQty);
            delete = view.findViewById(R.id.btnLineDelete);
        }
    }
}
