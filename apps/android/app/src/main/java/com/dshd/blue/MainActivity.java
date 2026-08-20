package com.dshd.blue;

import android.app.Activity;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SimpleAdapter;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Blue v2 — 原生聊天界面（不再加载 WebView）
 * 直连 DSH JSON-RPC API（经 White 隧道），轮询 session.history 获取实时更新。
 * 架构：本地渲染（ListView）+ API 客户端（ApiClient）+ 轮询引擎 + 侧边栏。
 */
public class MainActivity extends Activity {

    private ListView messageList;
    private ChatAdapter chatAdapter;
    private EditText inputText;
    private LinearLayout sessionsPanel;
    private ListView sessionsList;
    private TextView titleText;
    private String currentUrl;

    // 连接参数（从 ConnectActivity 传入）
    private ApiClient api;
    private String sessionId = null;
    private String sessionTitle = "DSH Mobile";

    // 轮询引擎
    private final android.os.Handler pollHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (api != null && sessionId != null) {
                fetchHistory(false);
            }
            pollHandler.postDelayed(this, 3000);
        }
    };
    private long lastSeq = 0;

    // 保活 + 网络监听（保留）
    private ConnectivityManager.NetworkCallback networkCallback;
    private boolean lastConnected = false;
    private final android.os.Handler heartbeatHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable heartbeatTask = new Runnable() {
        @Override
        public void run() {
            // 心跳：无操作，仅保证进程活跃
            heartbeatHandler.postDelayed(this, 20000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        messageList = findViewById(R.id.message_list);
        inputText = findViewById(R.id.input_text);
        sessionsPanel = findViewById(R.id.sessions_panel);
        sessionsList = findViewById(R.id.sessions_list);
        titleText = findViewById(R.id.title_text);
        Button sendButton = findViewById(R.id.send_button);
        ImageButton menuButton = findViewById(R.id.menu_button);
        ImageButton sessionsButton = findViewById(R.id.sessions_button);

        // 连接参数
        Intent intent = getIntent();
        String url = intent.getStringExtra("url");
        String proxyUrl = intent.getStringExtra("proxy_url");
        String peerId = intent.getStringExtra("peer_id");
        String token = intent.getStringExtra("token");
        if (url != null) currentUrl = url;
        else if (proxyUrl != null) currentUrl = proxyUrl;
        else currentUrl = "http://127.0.0.1:3080";

        // 从 URL 解析 peer/token（兼容扫码/自动重连传入）
        if (peerId == null && currentUrl != null) {
            try {
                java.net.URL u = new java.net.URL(currentUrl);
                String q = u.getQuery();
                if (q != null) {
                    for (String pair : q.split("&")) {
                        String[] kv = pair.split("=", 2);
                        if (kv.length == 2) {
                            if (kv[0].equals("peer") && peerId == null) peerId = kv[1];
                            if (kv[0].equals("token") && token == null) token = kv[1];
                        }
                    }
                }
                // 去掉 query 得到 baseUrl
                currentUrl = currentUrl.split("\\?")[0];
            } catch (Exception e) {}
        }
        if (peerId == null) peerId = "dsh-xp645bz8";
        if (token == null) token = "";

        api = new ApiClient(currentUrl, peerId, token);

        // 消息列表
        chatAdapter = new ChatAdapter(this);
        messageList.setAdapter(chatAdapter);

        // 发送消息
        sendButton.setOnClickListener(v -> sendMessage());
        inputText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.isShiftPressed() == false)) {
                sendMessage();
                return true;
            }
            return false;
        });

        // 侧边栏开关
        sessionsButton.setOnClickListener(v -> {
            sessionsPanel.setVisibility(sessionsPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            if (sessionsPanel.getVisibility() == View.VISIBLE) loadSessions();
        });
        menuButton.setOnClickListener(v -> showMenu(v));

        // 保活 + 心跳
        startForegroundKeepAlive();
        startHeartbeat();

        // 加载会话列表 + 第一个会话
        loadSessions();
    }

    // ===== 侧边栏：会话列表 =====

    private void loadSessions() {
        android.util.Log.d("DSHMobile", "loadSessions: 请求会话列表");
        api.listSessions(new ApiClient.Callback() {
            @Override
            public void onResult(JSONObject result) {
                try {
                    JSONObject value = result.optJSONObject("value");
                    JSONArray items = value != null ? value.optJSONArray("items") : null;
                    android.util.Log.d("DSHMobile", "loadSessions: 会话数=" + (items != null ? items.length() : 0));
                    final List<Map<String, String>> rows = new ArrayList<>();
                    final List<String> ids = new ArrayList<>();
                    if (items != null) {
                        for (int i = 0; i < items.length(); i++) {
                            JSONObject s = items.getJSONObject(i);
                            String id = s.optString("sessionId", "");
                            String title = s.optString("title", "");
                            if (title.isEmpty()) title = s.optString("cwd", "会话");
                            boolean running = s.optBoolean("running", false);
                            String label = (running ? "▶ " : "") + title;
                            if (label.length() > 30) label = label.substring(0, 30) + "…";
                            Map<String, String> row = new HashMap<>();
                            row.put("title", label);
                            rows.add(row);
                            ids.add(id);
                        }
                    }
                    runOnUiThread(() -> {
                        SimpleAdapter adapter = new SimpleAdapter(MainActivity.this, rows,
                                android.R.layout.simple_list_item_1,
                                new String[]{"title"}, new int[]{android.R.id.text1});
                        sessionsList.setAdapter(adapter);
                        sessionsList.setOnItemClickListener((parent, view, pos, id2) -> {
                            if (pos < ids.size()) {
                                sessionId = ids.get(pos);
                                lastSeq = 0;
                                chatAdapter.setMessages(new ArrayList<>());
                                fetchHistory(true);
                                titleText.setText("会话 " + (pos + 1));
                                sessionsPanel.setVisibility(View.GONE);
                            }
                        });
                        // 自动打开第一个会话
                        if (sessionId == null && !ids.isEmpty()) {
                            sessionId = ids.get(0);
                            lastSeq = 0;
                            fetchHistory(true);
                        }
                    });
                } catch (Exception e) {
                    showError("解析会话失败: " + e.getMessage());
                }
            }

            @Override
            public void onError(String message) {
                showError("加载会话失败: " + message);
            }
        });
    }

    // ===== 对话内容 + 轮询 =====

    private void fetchHistory(final boolean initial) {
        if (sessionId == null) { android.util.Log.d("DSHMobile", "fetchHistory: sessionId 为空"); return; }
        android.util.Log.d("DSHMobile", "fetchHistory: " + (initial ? "初始" : "轮询") + " session=" + sessionId);
        api.sessionHistory(sessionId, initial ? 50 : 20, new ApiClient.Callback() {
            @Override
            public void onResult(JSONObject result) {
                try {
                    JSONObject value = result.optJSONObject("value");
                    JSONArray messages = value != null ? value.optJSONArray("messages") : null;
                    android.util.Log.d("DSHMobile", "fetchHistory: 消息数=" + (messages != null ? messages.length() : -1));
                    List<ChatMessage> parsed = ChatMessage.fromJson(messages);
                    if (initial) {
                        chatAdapter.setMessages(parsed);
                        if (!parsed.isEmpty()) lastSeq = parsed.get(parsed.size() - 1).seq;
                    } else {
                        // 增量：只追加 seq 大于 lastSeq 的新消息
                        List<ChatMessage> fresh = new ArrayList<>();
                        for (ChatMessage m : parsed) {
                            if (m.seq > lastSeq) fresh.add(m);
                        }
                        if (!fresh.isEmpty()) {
                            chatAdapter.appendMessages(fresh);
                            lastSeq = fresh.get(fresh.size() - 1).seq;
                            scrollToBottom();
                        }
                    }
                } catch (Exception e) {
                    android.util.Log.e("DSHMobile", "fetchHistory 解析异常: " + e.getMessage());
                }
            }

            @Override
            public void onError(String message) {
                android.util.Log.e("DSHMobile", "fetchHistory 错误: " + message);
            }
        });
    }

    private void scrollToBottom() {
        messageList.post(() -> messageList.setSelection(chatAdapter.getCount() - 1));
    }

    private void sendMessage() {
        String text = inputText.getText().toString().trim();
        if (text.isEmpty() || sessionId == null) {
            if (sessionId == null) Toast.makeText(this, "无会话", Toast.LENGTH_SHORT).show();
            return;
        }
        inputText.setText("");
        // 立即本地显示用户消息
        List<ChatMessage> mine = new ArrayList<>();
        mine.add(new ChatMessage("user", text, null, Long.MAX_VALUE - System.currentTimeMillis()));
        chatAdapter.appendMessages(mine);
        scrollToBottom();

        api.sendMessage(sessionId, text, new ApiClient.Callback() {
            @Override
            public void onResult(JSONObject result) {
                // accepted — 回复靠轮询
            }
            @Override
            public void onError(String message) {
                showError("发送失败: " + message);
            }
        });
    }

    // ===== 菜单 =====

    private void showMenu(View anchor) {
        android.widget.PopupMenu popup = new android.widget.PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, "新建连接");
        popup.getMenu().add(0, 2, 0, "重新加载");
        popup.getMenu().add(0, 3, 0, "刷新会话");
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    startActivity(new Intent(this, ConnectActivity.class));
                    finish();
                    return true;
                case 2:
                    lastSeq = 0;
                    chatAdapter.setMessages(new ArrayList<>());
                    fetchHistory(true);
                    return true;
                case 3:
                    loadSessions();
                    return true;
                default: return false;
            }
        });
        popup.show();
    }

    private void showError(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
    }

    // ===== 保活 + 心跳（保留 v1 机制） =====

    private void startForegroundKeepAlive() {
        try {
            startService(new Intent(this, KeepAliveService.class));
        } catch (Exception e) {}
    }

    private void startHeartbeat() {
        pollHandler.postDelayed(pollTask, 3000);
        heartbeatHandler.postDelayed(heartbeatTask, 20000);
    }

    @Override
    protected void onDestroy() {
        pollHandler.removeCallbacks(pollTask);
        heartbeatHandler.removeCallbacks(heartbeatTask);
        try {
            if (networkCallback != null) {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(networkCallback);
            }
        } catch (Exception e) {}
        super.onDestroy();
    }

    @Override
    protected void onResume() { super.onResume(); }
    @Override
    protected void onPause() { super.onPause(); }
}
