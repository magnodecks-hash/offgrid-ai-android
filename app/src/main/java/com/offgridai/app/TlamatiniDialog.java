package com.offgridai.app;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Unified custom Obsidian + Aztec Gold + Jade dialog used everywhere in Tlamatini.
 * Completely replaces stock Android AlertDialog so popups look modern and identical
 * from Android 4.0 (API 14) through Android 15+.
 */
public class TlamatiniDialog {

    public interface OnClick {
        void onClick(Dialog dialog);
    }

    public interface OnItemClick {
        void onItemClick(Dialog dialog, int index);
    }

    private final Context ctx;
    private String title;
    private String message;
    private View customView;
    private String[] items;
    private OnItemClick itemListener;

    private String posText;
    private OnClick posListener;
    private boolean posDestructive = false;

    private String neuText;
    private OnClick neuListener;

    private String negText;
    private OnClick negListener;

    public TlamatiniDialog(Context ctx) {
        this.ctx = ctx;
    }

    public TlamatiniDialog setTitle(String title) {
        this.title = title;
        return this;
    }

    public TlamatiniDialog setMessage(String message) {
        this.message = message;
        return this;
    }

    public TlamatiniDialog setView(View v) {
        this.customView = v;
        return this;
    }

    public TlamatiniDialog setItems(String[] items, OnItemClick listener) {
        this.items = items;
        this.itemListener = listener;
        return this;
    }

    public TlamatiniDialog setPositive(String text, OnClick listener) {
        this.posText = text;
        this.posListener = listener;
        this.posDestructive = false;
        return this;
    }

    public TlamatiniDialog setDestructive(String text, OnClick listener) {
        this.posText = text;
        this.posListener = listener;
        this.posDestructive = true;
        return this;
    }

    public TlamatiniDialog setNeutral(String text, OnClick listener) {
        this.neuText = text;
        this.neuListener = listener;
        return this;
    }

    public TlamatiniDialog setNegative(String text, OnClick listener) {
        this.negText = text;
        this.negListener = listener;
        return this;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    public Dialog show() {
        final Dialog dialog = new Dialog(ctx, R.style.TlamatiniDialogTheme);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundResource(R.drawable.bg_dialog);
        int pad = dp(18);
        outer.setPadding(pad, dp(16), pad, dp(14));

        if (title != null && title.length() > 0) {
            TextView tvTitle = new TextView(ctx);
            tvTitle.setText(title);
            tvTitle.setTextColor(Color.parseColor("#D4AF37"));
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            tvTitle.setTypeface(null, android.graphics.Typeface.BOLD);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.bottomMargin = dp(10);
            tvTitle.setLayoutParams(tlp);
            outer.addView(tvTitle);
        }

        if (message != null && message.length() > 0) {
            final int maxMsgHeight = Math.round(ctx.getResources().getDisplayMetrics().heightPixels * 0.52f);
            ScrollView sv = new ScrollView(ctx) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    int cappedHeight = MeasureSpec.makeMeasureSpec(maxMsgHeight, MeasureSpec.AT_MOST);
                    super.onMeasure(widthMeasureSpec, cappedHeight);
                }
            };
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.bottomMargin = dp(12);
            sv.setLayoutParams(slp);

            TextView tvMsg = new TextView(ctx);
            tvMsg.setText(message);
            tvMsg.setTextColor(Color.parseColor("#E6EDF3"));
            tvMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvMsg.setLineSpacing(dp(2), 1.0f);
            sv.addView(tvMsg);
            outer.addView(sv);
        }

        if (customView != null) {
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.bottomMargin = dp(12);
            customView.setLayoutParams(vlp);
            outer.addView(customView);
        }

        if (items != null && items.length > 0) {
            ListView lv = new ListView(ctx);
            lv.setDivider(new ColorDrawable(Color.parseColor("#26323D")));
            lv.setDividerHeight(1);
            ArrayAdapter<String> adapter = new ArrayAdapter<String>(ctx, android.R.layout.simple_list_item_1, items) {
                @Override
                public View getView(int position, View convertView, ViewGroup parent) {
                    TextView tv = (TextView) super.getView(position, convertView, parent);
                    tv.setTextColor(Color.parseColor("#F2F5F8"));
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                    tv.setPadding(dp(8), dp(11), dp(8), dp(11));
                    return tv;
                }
            };
            lv.setAdapter(adapter);
            int maxHeight = dp(Math.min(items.length * 48 + 10, 310));
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, maxHeight);
            llp.bottomMargin = dp(10);
            lv.setLayoutParams(llp);
            lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                @Override
                public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                    dialog.dismiss();
                    if (itemListener != null) {
                        itemListener.onItemClick(dialog, position);
                    }
                }
            });
            outer.addView(lv);
        }

        if (posText != null || neuText != null || negText != null) {
            LinearLayout btnRow = new LinearLayout(ctx);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.END);

            if (negText != null) {
                btnRow.addView(makeButton(dialog, negText, R.drawable.bg_chip, "#9AAAB8", negListener));
            }
            if (neuText != null) {
                btnRow.addView(makeButton(dialog, neuText, R.drawable.bg_chip_gold, "#D4AF37", neuListener));
            }
            if (posText != null) {
                int bg = posDestructive ? R.drawable.bg_btn_red : R.drawable.bg_btn_jade;
                btnRow.addView(makeButton(dialog, posText, bg, "#F2F5F8", posListener));
            }
            outer.addView(btnRow);
        }

        dialog.setContentView(outer);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = (int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.90f);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        return dialog;
    }

    private Button makeButton(final Dialog dialog, String text, int bgRes, String colorHex, final OnClick listener) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor(colorHex));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        b.setBackgroundResource(bgRes);
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        lp.leftMargin = dp(8);
        b.setLayoutParams(lp);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                if (listener != null) {
                    listener.onClick(dialog);
                }
            }
        });
        return b;
    }
}
