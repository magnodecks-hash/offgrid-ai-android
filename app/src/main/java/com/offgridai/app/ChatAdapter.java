package com.offgridai.app;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.List;

/**
 * Lightweight ListView adapter with one-tap Copy on every bubble and dynamic font sizing.
 */
public class ChatAdapter extends BaseAdapter {

    public interface OnCopyClickListener {
        void onCopy(String text);
    }

    private final LayoutInflater inflater;
    private final List<ChatMessage> messages;
    private final OnCopyClickListener copyListener;
    private float textSizeSp = 14f;
    private String copyLabel = "Copy";

    public ChatAdapter(Context context, List<ChatMessage> messages, OnCopyClickListener copyListener) {
        this.inflater = LayoutInflater.from(context);
        this.messages = messages;
        this.copyListener = copyListener;
    }

    public void setTextSizeSp(float sp) {
        this.textSizeSp = sp;
        notifyDataSetChanged();
    }

    public void setCopyLabel(String label) {
        this.copyLabel = label;
        notifyDataSetChanged();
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
        final ChatMessage msg = messages.get(position);
        ViewHolder holder;

        if (convertView == null) {
            int layoutId = (msg.role == ChatMessage.ROLE_USER)
                    ? R.layout.item_message_user
                    : R.layout.item_message_assistant;
            convertView = inflater.inflate(layoutId, parent, false);
            holder = new ViewHolder();
            holder.textView = convertView.findViewById(R.id.tvMessage);
            holder.btnCopy = convertView.findViewById(R.id.btnCopyMsg);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        holder.textView.setText(msg.text);
        holder.textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);

        if (holder.btnCopy != null) {
            holder.btnCopy.setText(copyLabel);
            holder.btnCopy.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (copyListener != null) {
                        copyListener.onCopy(msg.text);
                    }
                }
            });
        }
        return convertView;
    }

    private static class ViewHolder {
        TextView textView;
        TextView btnCopy;
    }
}
