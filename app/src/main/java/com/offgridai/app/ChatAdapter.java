package com.offgridai.app;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.List;

/**
 * Lightweight ListView adapter compatible with Android 4.0 (API 14) through Android 15+.
 */
public class ChatAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<ChatMessage> messages;

    public ChatAdapter(Context context, List<ChatMessage> messages) {
        this.inflater = LayoutInflater.from(context);
        this.messages = messages;
    }

    @Override
    public int getCount() {
        return messages.size();
    }

    @Override
    public ChatMessage getItem(int position) {
        return messages.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public int getViewTypeCount() {
        return 2;
    }

    @Override
    public int getItemViewType(int position) {
        return messages.get(position).role;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ChatMessage msg = messages.get(position);
        ViewHolder holder;

        if (convertView == null) {
            int layoutId = (msg.role == ChatMessage.ROLE_USER)
                    ? R.layout.item_message_user
                    : R.layout.item_message_assistant;
            convertView = inflater.inflate(layoutId, parent, false);
            holder = new ViewHolder();
            holder.textView = convertView.findViewById(R.id.tvMessage);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        holder.textView.setText(msg.text);
        return convertView;
    }

    private static class ViewHolder {
        TextView textView;
    }
}
