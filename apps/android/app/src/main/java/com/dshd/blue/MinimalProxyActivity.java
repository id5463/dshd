package com.dshd.blue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.util.Log;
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

    // 默认连接参数: Intent extras (white_host/white_port/peer_id/access_token/target_port/second_peer_id) 未提供时兜底
    private static final String DEFAULT_WHITE_HOST = "111.229.224.168";
    private static final int DEFAULT_WHITE_PORT = 3209;      // White 公网测试口 (不以 80 结尾)
    private static final int DEFAULT_TARGET_PORT = 3080;     // 电脑端 DSH 端口, 手机监听同端口端到端一致
    private static final String DEFAULT_PEER_ID = "dsh-mob3080"; // 第一信道: 电脑端 DSH 隧道
    private static final String DEFAULT_SECOND_PEER_ID = "dsh-mobbox"; // 第二信道: 文件盒

    // 实际连接参数: 从 Intent extras 读取, 缺省用上面默认值
    private String whiteHost;
    private int whitePort;
    private int targetPort;
    private String peerId;
    private String secondPeerId;
    private String accessToken; // 可空: White 入口令牌

    private static final int REQ_PICK_FILE = 1001;

    private WebView webView;
    private SecondChannelClient secondChannel;
    private TextView statusText;
    private String currentSessionId = null; // HTML 识别出的当前会话
    private final StringBuilder receiveLog = new StringBuilder();
    private HeartbeatClient heartbeat; // 第三信道: 心跳 + token
    private boolean heartbeatRebuilding = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // ===== 从 Intent extras 读取连接参数, 缺省用默认值兜底 (保留原有行为) =====
        Intent it = getIntent();
        String host = it.getStringExtra("white_host");
        whiteHost = (host != null && !host.trim().isEmpty()) ? host : DEFAULT_WHITE_HOST;
        int wp = it.getIntExtra("white_port", DEFAULT_WHITE_PORT);
        whitePort = wp > 0 ? wp : DEFAULT_WHITE_PORT;
        String pid = it.getStringExtra("peer_id");
        peerId = (pid != null && !pid.trim().isEmpty()) ? pid : DEFAULT_PEER_ID;
        String tok = it.getStringExtra("access_token");
        accessToken = (tok != null && !tok.isEmpty()) ? tok : null;
        int tp = it.getIntExtra("target_port", DEFAULT_TARGET_PORT);
        targetPort = tp > 0 ? tp : DEFAULT_TARGET_PORT;
        String spid = it.getStringExtra("second_peer_id");
        secondPeerId = (spid != null && !spid.trim().isEmpty()) ? spid : DEFAULT_SECOND_PEER_ID;

        // ===== 布局: 顶部状态条 + WebView + 底部工具条 =====
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        statusText = new TextView(this);
        statusText.setText("连接 White:" + whiteHost + ":" + whitePort + " peer=" + peerId);
        statusText.setTextSize(13);
        statusText.setPadding(16, 8, 16, 8);
        root.addView(statusText, new LinearLayout.LayoutParams(-1, -2));

        webView = new WebView(this);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(android.webkit.WebView view, String url, android.graphics.Bitmap favicon) {
                android.util.Log.d("WV", "页面开始: " + url);
            }
            @Override
            public void onPageFinished(android.webkit.WebView view, String url) {
                android.util.Log.d("WV", "页面完成: " + url);
            }
            @Override
            public void onReceivedError(android.webkit.WebView view, android.webkit.WebResourceRequest request, android.webkit.WebResourceError error) {
                android.util.Log.e("WV", "加载错误: " + request.getUrl() + " code=" + error.getErrorCode() + " " + error.getDescription());
            }
        });
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        root.addView(webView, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 底部工具条: 上传文件 / 接收栏 两个独立按钮 + "更多"折叠菜单
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(8, 6, 8, 6);
        Button uploadBtn = new Button(this);
        uploadBtn.setText("⇧ 上传文件");
        uploadBtn.setOnClickListener(v -> pickFile());
        bar.addView(uploadBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        Button receiveBtn = new Button(this);
        receiveBtn.setText("⇩ 接收栏");
        receiveBtn.setOnClickListener(v -> showReceiveBar());
        bar.addView(receiveBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        Button moreBtn = new Button(this);
        moreBtn.setText("⋯");
        moreBtn.setOnClickListener(v -> showMenu());
        bar.addView(moreBtn, new LinearLayout.LayoutParams(-2, -2));
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);

        // ===== 第三信道: 心跳 + token 验证 (独立于数据信道, 保活 + 假死自愈) =====
        startHeartbeat();

        // ===== 第一信道: 透明 TCP → White → 电脑 DSH (带 accessToken) =====
        LocalProxyServer.startWhite(whiteHost, whitePort, peerId, accessToken, targetPort, new LocalProxyServer.ProxyListener() {
            @Override
            public void onStarted(int localPort) {
                android.util.Log.d("MinimalProxy", "本地代理启动 127.0.0.1:" + localPort + " → " + whiteHost + ":" + whitePort + " peer=" + peerId);
                runOnUiThread(() -> webView.loadUrl("http://127.0.0.1:" + localPort));
            }

            @Override
            public void onError(String message) {
                android.util.Log.e("MinimalProxy", "代理失败: " + message);
                runOnUiThread(() -> statusText.setText("第一信道失败: " + message));
            }
        });

        // ===== 第二信道: 文件盒 (独立端口 3210) =====
        secondChannel = new SecondChannelClient(whiteHost, 3210, secondPeerId, accessToken, new SecondChannelClient.Listener() {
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
                        // 文件盒列表 → 弹窗展示, 点文件名可下载
                        String itemsStr = msg.optString("items");
                        appendReceive("文件盒列表: " + itemsStr);
                        runOnUiThread(() -> showFileboxList(itemsStr));
                    } else if (msg.has("name") && msg.has("size") && !msg.has("data")) {
                        appendReceive("上传成功: " + msg.optString("name") + " (" + msg.optLong("size") + "B)");
                        runOnUiThread(() -> Toast.makeText(MinimalProxyActivity.this, "上传成功: " + msg.optString("name"), Toast.LENGTH_SHORT).show());
                    } else if (msg.has("data")) {
                        // get 响应: 下载的文件内容 → 保存到手机
                        saveReceivedFile(msg);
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

    // ===== "更多"折叠菜单: 次要操作 =====
    private void showMenu() {
        String[] items = {
                "识别当前会话",
                "文件盒列表",
                "信道状态",
        };
        new AlertDialog.Builder(this)
                .setTitle("更多")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: showCurrentSession(); break;
                        case 1: listFilebox(); break;
                        case 2: showChannelStatus(); break;
                    }
                })
                .show();
    }

    /** 列出当前会话 .filebox/ 的文件 */
    private void listFilebox() {
        if (currentSessionId == null) {
            // 先识别再列出
            showCurrentSession();
            new android.os.Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (currentSessionId != null) secondChannel.list(currentSessionId);
                else Toast.makeText(this, "尚未识别当前会话", Toast.LENGTH_SHORT).show();
            }, 3000);
            return;
        }
        secondChannel.list(currentSessionId);
    }

    /** 文件盒列表弹窗: 显示文件名, 点击可下载到手机 */
    private void showFileboxList(String itemsStr) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(itemsStr);
            if (arr.length() == 0) {
                Toast.makeText(this, "文件盒为空", Toast.LENGTH_SHORT).show();
                return;
            }
            String[] names = new String[arr.length()];
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject it = arr.getJSONObject(i);
                names[i] = it.optString("name") + "  (" + (it.optLong("size") / 1024) + "KB)";
            }
            new AlertDialog.Builder(this)
                    .setTitle("文件盒 (点击下载到手机)")
                    .setItems(names, (d, which) -> {
                        try {
                            org.json.JSONObject it = arr.getJSONObject(which);
                            String name = it.optString("name");
                            appendReceive("下载中: " + name);
                            secondChannel.get(currentSessionId, name);
                        } catch (Exception e) {
                            Toast.makeText(this, "下载失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setPositiveButton("关闭", null)
                    .show();
        } catch (Exception e) {
            Toast.makeText(this, "解析文件盒列表失败: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 保存 agent 下发的文件到手机公共"下载"目录 (文件管理器可见) */
    private void saveReceivedFile(org.json.JSONObject msg) {
        try {
            String name = msg.optString("name", "file_" + System.currentTimeMillis());
            byte[] data = android.util.Base64.decode(msg.optString("data", ""), android.util.Base64.DEFAULT);
            String savedPath;
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                // Android 10+: 用 MediaStore 写公共 Downloads, 无需权限, 文件管理器可见
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, guessMime(name));
                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_DOWNLOADS + "/dshd");
                android.net.Uri uri = getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new Exception("MediaStore insert 返回 null");
                java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) throw new Exception("无法打开输出流");
                os.write(data);
                os.close();
                savedPath = "下载/dshd/" + name;
            } else {
                // Android 9 及以下: 直接写公共 Downloads 目录 (需要 WRITE_EXTERNAL_STORAGE 权限)
                File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS), "dshd");
                if (!dir.exists()) dir.mkdirs();
                File out = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(out);
                fos.write(data);
                fos.close();
                savedPath = out.getAbsolutePath();
            }
            appendReceive("已保存到手机: " + savedPath + " (" + data.length + "B)");
            runOnUiThread(() -> Toast.makeText(this, "已下载: " + name + " → " + savedPath, Toast.LENGTH_LONG).show());
        } catch (Exception e) {
            runOnUiThread(() -> Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_LONG).show());
        }
    }

    /** 根据扩展名猜 MIME (下载目录显示图标用) */
    private static String guessMime(String name) {
        String n = name.toLowerCase();
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".txt")) return "text/plain";
        if (n.endsWith(".md")) return "text/markdown";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".json")) return "application/json";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html";
        return "application/octet-stream";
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
        String status = "第一信道: White:" + whiteHost + ":" + whitePort + " peer=" + peerId + " → 电脑 :" + targetPort + "\n"
                + "第二信道: peer=" + secondPeerId + "\n"
                + "账号校验: " + (accessToken != null ? "已启用账号校验" : "无令牌(旧模式)") + "\n"
                + "当前会话: " + currentSessionId;
        new AlertDialog.Builder(this).setTitle("信道状态").setMessage(status).setPositiveButton("确定", null).show();
    }

    // ===== 第三信道: 心跳启动 + 假死自愈 =====
    private void startHeartbeat() {
        // 防重入: 同一时刻只允许一个心跳实例 (异常/重建竞态会造成多实例互踢)
        if (heartbeat != null) {
            heartbeat.stop();
            heartbeat = null;
        }
        heartbeat = new HeartbeatClient(whiteHost, 3211, peerId, accessToken, new HeartbeatClient.Listener() {
            @Override
            public void onRegistered() {
                runOnUiThread(() -> statusText.setText("第三信道: 心跳保活中"));
            }

            @Override
            public void onDead(String reason) {
                if (heartbeatRebuilding) return;
                heartbeatRebuilding = true;
                Log.e("MinimalProxy", "第三信道假死: " + reason + ", 只重建心跳 (不动第一信道)");
                // 三端口后信道独立: 心跳断开不杀第一信道 (否则正在转发的数据被 stopActive 打断 → 白屏)
                runOnUiThread(() -> {
                    statusText.setText("心跳断开(" + reason + "), 5s 后重建心跳...");
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                        heartbeatRebuilding = false;
                        startHeartbeat(); // 只重建第三信道
                    }, 5000);
                });
            }
        });
        heartbeat.start();
    }

    @Override
    protected void onDestroy() {
        LocalProxyServer.stopActive();
        if (heartbeat != null) heartbeat.stop();
        if (secondChannel != null) secondChannel.stop();
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
