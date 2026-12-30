package com.offgridai.app;

import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.List;

/**
 * Color-coded MTG card result adapter with left mana-identity stripe.
 */
public class MtgCardAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<MtgDatabase.Card> cards;
    private float textSizeSp = 14f;

    public MtgCardAdapter(Context ctx, List<MtgDatabase.Card> cards) {
        this.inflater = LayoutInflater.from(ctx);
        this.cards = cards;
    }

    public void setTextSizeSp(float sp) {
        this.textSizeSp = sp;
        notifyDataSetChanged();
    }

    @Override public int getCount() { return cards.size(); }
    @Override public MtgDatabase.Card getItem(int position) { return cards.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        MtgDatabase.Card c = cards.get(position);
        ViewHolder h;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_mtg_card, parent, false);
            h = new ViewHolder();
            h.stripe = convertView.findViewById(R.id.viewColorStripe);
            h.name = convertView.findViewById(R.id.tvMtgCardName);
            h.mana = convertView.findViewById(R.id.tvMtgManaCost);
            h.type = convertView.findViewById(R.id.tvMtgTypeLine);
            convertView.setTag(h);
        } else {
            h = (ViewHolder) convertView.getTag();
        }

        h.stripe.setBackgroundColor(colorForIdentity(c.colorIdentity));
        h.name.setText(c.name);
        h.name.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        h.mana.setText(c.manaCost != null ? c.manaCost : "");
        h.type.setText(c.typeLine != null ? c.typeLine : "");
        return convertView;
    }

    public static int colorForIdentity(String ci) {
        if (ci == null || ci.length() == 0) return Color.parseColor("#8A9BA8"); // Colorless
        if (ci.length() > 1) return Color.parseColor("#D4AF37"); // Multicolor Gold
        switch (ci.charAt(0)) {
            case 'W': return Color.parseColor("#F5EED6");
            case 'U': return Color.parseColor("#3B82F6");
            case 'B': return Color.parseColor("#8E6BA8");
            case 'R': return Color.parseColor("#E05A47");
            case 'G': return Color.parseColor("#2ECC71");
            default:  return Color.parseColor("#8A9BA8");
        }
    }

    private static class ViewHolder {
        View stripe;
        TextView name, mana, type;
    }
}
