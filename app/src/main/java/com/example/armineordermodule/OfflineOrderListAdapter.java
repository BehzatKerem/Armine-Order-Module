package com.example.armineordermodule;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

class OfflineOrderListAdapter extends RecyclerView.Adapter<OfflineOrderListAdapter.ViewHolder> {

    interface Listener {
        void onOpen(OfflineOrder order);

        void onSend(OfflineOrder order);

        void onDelete(OfflineOrder order);
    }

    private final List<OfflineOrderSummary> items = new ArrayList<>();
    private final Listener listener;
    private final SimpleDateFormat dateFormat =
            new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());

    OfflineOrderListAdapter(Listener listener) {
        this.listener = listener;
    }

    void submitList(List<OfflineOrderSummary> orders) {
        items.clear();
        items.addAll(orders);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_wholesale_order, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        OfflineOrderSummary summary = items.get(position);
        OfflineOrder order = summary.order;
        Context context = holder.itemView.getContext();

        holder.customer.setText(TextUtils.isEmpty(order.customerDescription)
                ? order.customerCode : order.customerDescription);

        String date = dateFormat.format(new Date(order.createdAtMillis));
        String meta;
        if (order.transfer) {
            holder.customer.setText(context.getString(R.string.warehouse_transfer_scan_route,
                    order.warehouseLabel(), order.toWarehouseLabel()));
            meta = context.getString(R.string.transfers_meta, summary.lineCount, summary.totalQty, date);
        } else {
            meta = context.getString(R.string.offline_orders_meta, summary.lineCount,
                    summary.totalQty, order.warehouseLabel(), date);
        }
        if (!order.isSent() && !TextUtils.isEmpty(order.lastError)) {
            meta += context.getString(R.string.offline_orders_error_line, order.lastError);
        }
        if (order.sendUncertain) {
            meta += context.getString(R.string.offline_orders_uncertain_line);
        }
        holder.meta.setText(meta);

        boolean pending = OfflineOrder.STATUS_PENDING.equals(order.status);
        holder.badge.setText(order.isSent() ? R.string.offline_status_sent
                : order.isInReview() ? R.string.offline_status_review
                : pending ? R.string.offline_status_pending : R.string.offline_status_draft);
        holder.badge.setBackgroundColor(ContextCompat.getColor(context,
                order.isSent() ? R.color.rfid_status_connected
                        : order.isInReview() ? R.color.menu_icon_bg_transfer
                        : pending ? R.color.menu_icon_bg_order : R.color.login_subtitle));

        holder.open.setText(order.isEditable()
                ? R.string.offline_orders_open : R.string.offline_orders_view);
        holder.send.setText(R.string.offline_orders_send);
        holder.send.setVisibility(pending ? View.VISIBLE : View.GONE);

        View.OnClickListener open = v -> listener.onOpen(order);
        holder.customer.setOnClickListener(open);
        holder.open.setOnClickListener(open);
        holder.send.setOnClickListener(v -> listener.onSend(order));
        holder.delete.setOnClickListener(v -> listener.onDelete(order));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView customer;
        final TextView meta;
        final TextView badge;
        final Button open;
        final Button send;
        final View delete;

        ViewHolder(View view) {
            super(view);
            customer = view.findViewById(R.id.tvOrderCustomer);
            meta = view.findViewById(R.id.tvOrderMeta);
            badge = view.findViewById(R.id.tvOrderStatusBadge);
            open = view.findViewById(R.id.btnOpenOrder);
            send = view.findViewById(R.id.btnTransferOrder);
            delete = view.findViewById(R.id.btnDeleteOrder);
        }
    }
}
