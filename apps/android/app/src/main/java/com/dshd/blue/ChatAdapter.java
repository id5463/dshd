package com.dshd.blue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 聊天消息列表适配器（原生渲染，Android SDK 自带组件，零外部依赖） */
public class ChatAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<ChatMessage> items = new ArrayList<>();

    public ChatAdapter(Context ctx) {
        this.inflater = LayoutInflater.from(ctx);
    }

    public void setMessages(List<ChatMessage> messages) {
        items.clear();
        items.addAll(messages);
        notifyDataSetChanged();
    }

    /** 增量追加：只刷新尾部（延续 DSH 的增量渲染思路） */
    public void appendMessages(List<ChatMessage> messages) {
        items.addAll(messages);
        notifyDataSetChanged();
    }

    public int size() { return items.size(); }

    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int i) { return items.get(i); }
    @Override public long getItemId(int i) { return i; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View v = convertView;
        if (v == null) {
            v = inflater.inflate(R.layout.item_chat_message, parent, false);
        }
        ChatMessage m = items.get(position);
        TextView roleView = v.findViewById(R.id.msg_role);
        TextView textView = v.findViewById(R.id.msg_text);

        if (m.isTool()) {
            roleView.setText("工具 " + (m.toolName != null ? m.toolName : ""));
        } else if (m.isUser()) {
            roleView.setText("你");
        } else {
            roleView.setText("DSH");
        }
        textView.setText(m.text);
        return v;
    }
}
