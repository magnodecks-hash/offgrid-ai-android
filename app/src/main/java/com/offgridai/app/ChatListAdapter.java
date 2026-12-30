package com.offgridai.app;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * WhatsApp/ChatGPT-style Chats list adapter with pin badge, preview, date, and 1-tap delete button.
 */
public class ChatListAdapter extends BaseAdapter {

    public interface OnDeleteListener {
        void onDelete(AppDatabase.ChatThread thread);
    }

    private final LayoutInflater inflater;
    private final List<AppDatabase.ChatThread> threads;
    private final OnDeleteListener deleteListener;
    private final SimpleDateFormat fmt = new SimpleDateFormat("MMM d", Locale.US);

    public ChatListAdapter(Context ctx, List<AppDatabase.ChatThread> threads, OnDeleteListener deleteListener) {
        this.inflater = LayoutInflater.from(ctx);
        this.threads = threads;
        this.deleteListener = deleteListener;
    }

    @Override public int getCount() { return threads.size(); }
    @Override public AppDatabase.ChatThread getItem(int position) { return threads.get(position); }
    @Override public long getItemId(int position) { return threads.get(position).id; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        final AppDatabase.ChatThread t = threads.get(position);
        ViewHolder h;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_chat_thread, parent, false);
            h = new ViewHolder();
            h.title = convertView.findViewById(R.id.tvThreadTitle);
            h.date = convertView.findViewById(R.id.tvThreadDate);
            h.preview = convertView.findViewById(R.id.tvThreadPreview);
            h.btnDelete = convertView.findViewById(R.id.btnDeleteThread);
            convertView.setTag(h);
        } else {
            h = (ViewHolder) convertView.getTag();
        }

        h.title.setText((t.pinned ? "★ " : "") + t.title);
        h.date.setText(t.updatedAt > 0 ? fmt.format(new Date(t.updatedAt)) : "");
        h.preview.setText(t.lastPreview != null && t.lastPreview.length() > 0 ? t.lastPreview : "…");
        h.btnDelete.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (deleteListener != null) deleteListener.onDelete(t);
            }
        });
        return convertView;
    }

    private static class ViewHolder {
        TextView title, date, preview;
        Button btnDelete;
    }
}
