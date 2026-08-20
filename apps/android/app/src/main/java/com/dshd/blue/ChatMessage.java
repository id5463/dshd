package com.dshd.blue;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 一条会话消息（本地渲染用） */
public class ChatMessage {
    public final String role;      // user / assistant / tool
    public final String text;      // 纯文本内容
    public final String toolName;  // tool 类型时
    public final long seq;         // 排序号

    public ChatMessage(String role, String text, String toolName, long seq) {
        this.role = role;
        this.text = text;
        this.toolName = toolName;
        this.seq = seq;
    }

    public boolean isUser() { return "user".equals(role); }
    public boolean isTool() { return "tool".equals(role) || toolName != null; }

    /**
     * 从 DSH session.history 的 messages 数组解析出可渲染的消息列表。
     * 只取 text 块和 tool 摘要，忽略图片等复杂块（保持轻量）。
     */
    public static List<ChatMessage> fromJson(JSONArray messages) {
        List<ChatMessage> out = new ArrayList<>();
        if (messages == null) return out;
        for (int i = 0; i < messages.length(); i++) {
            try {
                JSONObject m = messages.getJSONObject(i);
                String role = m.optString("role", m.optString("type", "?"));
                long seq = m.optLong("seq", i);
                String toolName = null;
                StringBuilder text = new StringBuilder();
                JSONArray content = m.optJSONArray("content");
                if (content != null) {
                    for (int j = 0; j < content.length(); j++) {
                        JSONObject block = content.getJSONObject(j);
                        String type = block.optString("type", "");
                        if ("text".equals(type)) {
                            text.append(block.optString("text", ""));
                        } else if ("tool".equals(type)) {
                            toolName = block.optString("name", "tool");
                            // 取工具输出的简短摘要
                            String outText = block.optString("output", "");
                            if (!outText.isEmpty()) {
                                text.append(outText.length() > 200 ? outText.substring(0, 200) + "…" : outText);
                            }
                        } else if ("thinking".equals(type)) {
                            text.append("[思考] ");
                        }
                    }
                } else if (m.has("text")) {
                    text.append(m.optString("text", ""));
                }
                String t = text.toString();
                if (!t.isEmpty() || toolName != null) {
                    out.add(new ChatMessage(role, t, toolName, seq));
                }
            } catch (Exception ignored) {}
        }
        return out;
    }
}
