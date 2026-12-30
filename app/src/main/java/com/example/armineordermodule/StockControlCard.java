package com.example.armineordermodule;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.switchmaterial.SwitchMaterial;

/** activity_wholesale_order_setup icindeki stok kontrolu anahtari. Son secim hatirlanir. */
final class StockControlCard {

    private final Activity activity;
    private final SwitchMaterial toggle;

    StockControlCard(Activity activity) {
        this.activity = activity;
        toggle = activity.findViewById(R.id.switchStockControl);
        toggle.setChecked(WholesaleOrderPreferences.isStockControlEnabled(activity));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            WholesaleOrderPreferences.setStockControlEnabled(activity, checked);
            render();
        });
        // Kartin tamamina dokunmak da anahtari cevirir (el terminalinde kucuk hedef olmasin).
        activity.findViewById(R.id.cardStockControl).setOnClickListener(v -> toggle.toggle());
        render();
    }

    boolean isEnabled() {
        return toggle.isChecked();
    }

    /** Acik = yesil, kapali = kirmizi. */
    private void render() {
        boolean on = toggle.isChecked();
        int accent = ContextCompat.getColor(activity,
                on ? R.color.stock_control_on : R.color.stock_control_off);
        MaterialCardView card = activity.findViewById(R.id.cardStockControl);
        card.setStrokeColor(accent);
        card.setCardBackgroundColor(ContextCompat.getColor(activity,
                on ? R.color.stock_control_on_bg : R.color.stock_control_off_bg));
        View dot = activity.findViewById(R.id.dotStockControl);
        dot.setBackgroundResource(on ? R.drawable.bg_dot_green : R.drawable.bg_dot_red);
        TextView state = activity.findViewById(R.id.tvStockControlState);
        state.setText(on ? R.string.wholesale_order_stock_control_on
                : R.string.wholesale_order_stock_control_off);
        state.setTextColor(accent);
        toggle.setThumbTintList(ColorStateList.valueOf(accent));
        toggle.setTrackTintList(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 0x66)));
    }
}
