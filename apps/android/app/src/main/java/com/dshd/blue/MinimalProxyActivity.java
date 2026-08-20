package com.dshd.blue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 最小代理验证程序 + 第二信道:
 * 1. 第一信道: 透明 TCP → White → 电脑 DSH (原有, 保留)
 * 2. 第二信道: 独立连接 White PEER dsh-mobbox → 文件盒 (上传/接收)
 * UI: 底部工具条 + 弹出菜单 (上传文件 / 接收栏 / 状态)
 */
public class MinimalProxyActivity extends Activity {

    private static final String WHITE_HOST = "111.229.224.168";
    private static final int WHITE_PORT = 3209;      // White 公网测试口 (不以 80 结尾)
    private static final int TARGET_PORT = 3080;     // 电脑端 DSH 端口, 手机监听同端口端到端一致
    private static final String PEER_ID = "dsh-mob3080"; // 第一信道: 电脑端 DSH 隧道
    private static final String SECOND_PEER_ID = "dsh-mobbox"; // 第二信道: 文件盒

    private static final int REQ_PICK_FILE = 1001;

    private WebView webView;
    private SecondChannelClient secondChannel;
    private TextView statusText;
    private String currentSessionId = null; // HTML 识别出的当前会话
    private final StringBuilder receiveLog = new StringBuilder();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // ===== 布局: 顶部状态条 + WebView + 底部工具条 =====
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        statusText = new TextView(this);
        statusText.setText("第二信道: 连接中…");
        statusText.setTextSize(13);
        statusText.setPadding(16, 8, 16, 8);
        root.addView(statusText, new LinearLayout.LayoutParams(-1, -2));

        webView = new WebView(this);
        webView.setWebViewClient(new WebViewClient());
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        root.addView(webView, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 底部工具条: 一个按钮打开弹出菜单
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(8, 6, 8, 6);
        Button menuBtn = new Button(this);
        menuBtn.setText("☰ 菜单");
        menuBtn.setOnClickListener(v -> showMenu());
        bar.addView(menuBtn, new LinearLayout.LayoutParams(-2, -2));
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);

        // ===== 第一信道: 透明 TCP → White → 电脑 DSH =====
        LocalProxyServer.startWhite(WHITE_HOST, WHITE_PORT, PEER_ID, TARGET_PORT, new LocalProxyServer.ProxyListener() {
            @Override
            public void onStarted(int localPort) {
                android.util.Log.d("MinimalProxy", "本地代理启动 127.0.0.1:" + localPort + " → " + WHITE_HOST + ":" + WHITE_PORT + " peer=" + PEER_ID);
                runOnUiThread(() -> webView.loadUrl("http://127.0.0.1:" + localPort));
            }

            @Override
            public void onError(String message) {
                android.util.Log.e("MinimalProxy", "代理失败: " + message);
                runOnUiThread(() -> statusText.setText("第一信道失败: " + message));
            }
        });

        // ===== 第二信道: 文件盒 =====
        secondChannel = new SecondChannelClient(WHITE_HOST, WHITE_PORT, SECOND_PEER_ID, new SecondChannelClient.Listener() {
            @Override
            public void onConnected() {
                runOnUiThread(() -> {
                    statusText.setText("第二信道: 已连接 (文件盒)");
                    secondChannel.ping();
                    if (currentSessionId != null) secondChannel.getCwd(currentSessionId);
                });
            }

            @Override
            public void onDisconnected(String reason) {
                runOnUiThread(() -> statusText.setText("第二信道: 断开, 重连中…"));
            }

            @Override
            public void onEvent(JSONObject msg) {
                // agent 下发新文件 → 接收栏
                String name = msg.optString("name", "?");
                String cwd = msg.optString("cwd", "?");
                String ts = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
                appendReceive("收到 [" + cwd + "] " + name + " (" + ts + ")");
                runOnUiThread(() -> Toast.makeText(MinimalProxyActivity.this, "文件盒新文件: " + name, Toast.LENGTH_SHORT).show());
            }

            @Override
            public void onResponse(JSONObject msg) {
                if (msg.optBoolean("ok")) {
                    if (msg.has("sessionId")) {
                        // identify 结果: 按标题匹配到会话
                        currentSessionId = msg.optString("sessionId");
                        String cwd = msg.optString("cwd", "?");
                        String title = msg.optString("title", "");
                        appendReceive("匹配到会话: " + title + " (" + currentSessionId + ")");
                        appendReceive("工作区: " + cwd);
                        runOnUiThread(() -> statusText.setText("第二信道: " + cwd));
                    } else if (msg.has("cwd")) {
                        String cwd = msg.optString("cwd");
                        appendReceive("当前会话工作区: " + cwd);
                        runOnUiThread(() -> statusText.setText("第二信道: " + cwd));
                    } else if (msg.has("items")) {
                        appendReceive("文件盒列表: " + msg.optString("items"));
                    } else if (msg.has("name")) {
                        appendReceive("上传成功: " + msg.optString("name") + " (" + msg.optLong("size") + "B)");
                        runOnUiThread(() -> Toast.makeText(MinimalProxyActivity.this, "上传成功: " + msg.optString("name"), Toast.LENGTH_SHORT).show());
                    }
                } else {
                    appendReceive("第二信道错误: " + msg.optString("err", "?"));
                }
            }
        });
        secondChannel.start();
    }

    private void appendReceive(String line) {
        synchronized (receiveLog) {
            if (receiveLog.length() > 4000) receiveLog.setLength(0);
            receiveLog.append(line).append('\n');
        }
    }

    // ===== 弹出菜单: 上传 / 接收栏 / 状态 =====
    private void showMenu() {
        String[] items = {
                "上传文件到当前会话",
                "接收栏 (agent 下发的文件)",
                "当前会话 ID",
                "第二信道状态",
        };
        new AlertDialog.Builder(this)
                .setTitle("dshd 菜单")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: pickFile(); break;
                        case 1: showReceiveBar(); break;
                        case 2: showCurrentSession(); break;
                        case 3: showChannelStatus(); break;
                    }
                })
                .show();
    }

    /** 选择手机文件并上传到当前会话 .filebox/ */
    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "选择要上传的文件"), REQ_PICK_FILE);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开文件选择器: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri == null) return;
            String name = queryName(uri);
            if (currentSessionId == null) {
                Toast.makeText(this, "尚未识别当前会话, 无法上传", Toast.LENGTH_LONG).show();
                return;
            }
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
                in.close();
                byte[] dataBytes = bos.toByteArray();
                appendReceive("上传中: " + name + " (" + dataBytes.length + "B) → " + currentSessionId);
                secondChannel.upload(currentSessionId, name, dataBytes);
                Toast.makeText(this, "上传中: " + name, Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "读取文件失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    private String queryName(Uri uri) {
        String name = "file_" + System.currentTimeMillis();
        try {
            android.database.Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
                c.close();
            }
        } catch (Exception ignored) {}
        return name == null ? "file_" + System.currentTimeMillis() : name;
    }

    /** 接收栏: 显示 agent 下发的文件记录 */
    private void showReceiveBar() {
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setTextSize(14);
        tv.setPadding(24, 16, 24, 16);
        synchronized (receiveLog) {
            tv.setText(receiveLog.length() == 0 ? "(暂无记录)" : receiveLog.toString());
        }
        sv.addView(tv);
        new AlertDialog.Builder(this).setTitle("接收栏 / 活动日志").setView(sv)
                .setPositiveButton("关闭", null)
                .setNeutralButton("刷新", (d, w) -> {
                    synchronized (receiveLog) {
                        tv.setText(receiveLog.length() == 0 ? "(暂无记录)" : receiveLog.toString());
                    }
                })
                .show();
    }

    private void showCurrentSession() {
        // 从 WebView 注入 JS 读 DOM: 优先 crumbCurrent 直读 sessionId, 否则取面包屑最后一个标题
        webView.evaluateJavascript(
                "(function(){" +
                        "var el=document.querySelector('[class*=crumbCurrent]');" +
                        "var t=el?el.textContent:'';" +
                        "var m=t.match(/session-[a-z0-9-]+/);" +
                        "if(m)return m[0];" +
                        "var crumbs=document.querySelectorAll('[class*=crumb]');" +
                        "var last=crumbs[crumbs.length-1];" +
                        "return last?last.textContent.trim():'';" +
                        "})();",
                value -> {
                    String v = value != null ? value.replace("\"", "").trim() : "";
                    android.util.Log.d("MinimalProxy", "DOM 识别结果: [" + v + "]");
                    if (v.startsWith("session-")) {
                        currentSessionId = v;
                        runOnUiThread(() -> {
                            Toast.makeText(this, "当前会话: " + currentSessionId, Toast.LENGTH_LONG).show();
                            appendReceive("当前会话: " + currentSessionId);
                            secondChannel.getCwd(currentSessionId);
                        });
                    } else if (!v.isEmpty()) {
                        // 标题 → 第二信道按标题匹配 sessionId (电脑端本机查 session.list)
                        appendReceive("DOM 为标题, 请求电脑端匹配: " + v);
                        secondChannel.identifyByTitle(v);
                    } else {
                        runOnUiThread(() -> {
                            Toast.makeText(this, "未识别到会话(可能不在会话页)", Toast.LENGTH_LONG).show();
                            appendReceive("未识别到会话");
                        });
                    }
                });
    }

    private void showChannelStatus() {
        String status = "第一信道: White:" + WHITE_PORT + " peer=" + PEER_ID + " → 电脑 :" + TARGET_PORT + "\n"
                + "第二信道: peer=" + SECOND_PEER_ID + "\n"
                + "当前会话: " + currentSessionId;
        new AlertDialog.Builder(this).setTitle("信道状态").setMessage(status).setPositiveButton("确定", null).show();
    }

    @Override
    protected void onDestroy() {
        LocalProxyServer.stopActive();
        if (secondChannel != null) secondChannel.stop();
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
