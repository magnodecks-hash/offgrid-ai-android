package com.offgridai.app;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.TextView;

import java.util.List;

/**
 * Deck card list adapter with inline minus/plus stepper buttons.
 */
public class DeckCardAdapter extends BaseAdapter {

    public interface OnQtyChangeListener {
        void onDelta(AppDatabase.DeckEntry entry, int delta);
        void onCardTap(AppDatabase.DeckEntry entry);
    }

    private final LayoutInflater inflater;
    private final List<AppDatabase.DeckEntry> entries;
    private final OnQtyChangeListener listener;
    private float textSizeSp = 14f;

    public DeckCardAdapter(Context ctx, List<AppDatabase.DeckEntry> entries, OnQtyChangeListener listener) {
        this.inflater = LayoutInflater.from(ctx);
        this.entries = entries;
        this.listener = listener;
    }

    public void setTextSizeSp(float sp) {
        this.textSizeSp = sp;
        notifyDataSetChanged();
    }

    @Override public int getCount() { return entries.size(); }
    @Override public AppDatabase.DeckEntry getItem(int position) { return entries.get(position); }
    @Override public long getItemId(int position) { return entries.get(position).id; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        final AppDatabase.DeckEntry e = entries.get(position);
        ViewHolder h;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_deck_card, parent, false);
            h = new ViewHolder();
            h.name = convertView.findViewById(R.id.tvDeckCardName);
            h.qty = convertView.findViewById(R.id.tvDeckCardQty);
            h.btnMinus = convertView.findViewById(R.id.btnDeckMinus);
            h.btnPlus = convertView.findViewById(R.id.btnDeckPlus);
            convertView.setTag(h);
        } else {
            h = (ViewHolder) convertView.getTag();
        }

        h.name.setText(e.cardName);
        h.name.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        h.qty.setText(String.valueOf(e.qty));
        h.name.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onCardTap(e); }
        });
        h.btnMinus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onDelta(e, -1); }
        });
        h.btnPlus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (listener != null) listener.onDelta(e, +1); }
        });
        return convertView;
    }

    private static class ViewHolder {
        TextView name, qty;
        Button btnMinus, btnPlus;
    }
}
