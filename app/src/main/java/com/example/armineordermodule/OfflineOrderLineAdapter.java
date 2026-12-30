package com.example.armineordermodule;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

class OfflineOrderLineAdapter extends RecyclerView.Adapter<OfflineOrderLineAdapter.ViewHolder> {

    interface Listener {
        void onEditQty(OfflineOrderLine line);

        void onDelete(OfflineOrderLine line);
    }

    private final List<OfflineOrderLine> items = new ArrayList<>();
    private final Listener listener;
    private boolean editable;

    OfflineOrderLineAdapter(Listener listener) {
        this.listener = listener;
    }

    void submitList(List<OfflineOrderLine> lines, boolean editable) {
        this.editable = editable;
        items.clear();
        items.addAll(lines);
        notifyDataSetChanged();
    }

    static String name(OfflineOrderLine line) {
        return !TextUtils.isEmpty(line.itemDescription) ? line.itemDescription
                : !TextUtils.isEmpty(line.itemCode) ? line.itemCode : line.barcode;
    }

    private static String detail(OfflineOrderLine line) {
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
        holder.detail.setText(detail(line));
        holder.qty.setText(String.valueOf(line.qty));
        holder.qty.setOnClickListener(editable ? v -> listener.onEditQty(line) : null);
        holder.qty.setClickable(editable);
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
