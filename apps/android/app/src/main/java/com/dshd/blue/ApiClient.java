package com.dshd.blue;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Blue v2 — DSH JSON-RPC API 客户端（经 White 隧道直连，本地渲染）
 * 手机不再加载 WebView，改为原生界面直接调 DSH API:
 *   session.list / session.history / session.prompt / workspace.list
 * 轮询 history 获取实时更新（替代 WS 长连接，移动端更稳）。
 */
public class ApiClient {

    public interface Callback {
        void onResult(JSONObject result); // result.value 或 error
        void onError(String message);
    }

    private static final ExecutorService POOL = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private final String baseUrl; // http://White:3080
    private final String peerId;  // dsh-xxxx (小写)
    private final String token;   // 动态访问令牌 (可选)

    public ApiClient(String baseUrl, String peerId, String token) {
        this.baseUrl = baseUrl;
        this.peerId = peerId;
        this.token = token;
    }

    /** 调一个 DSH JSON-RPC 方法（unary），在后台线程执行 */
    public void call(String method, JSONObject payload, Callback cb) {
        POOL.execute(() -> {
            try {
                JSONObject envelope = new JSONObject();
                envelope.put("type", "client-request");
                envelope.put("rpcId", "blue-" + System.currentTimeMillis());
                envelope.put("method", method);
                envelope.put("payload", payload == null ? new JSONObject() : payload);

                // 去掉 baseUrl 尾斜杠, 避免 //api/ 双斜杠导致 405
                String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
                URL url = new URL(base + "/api/" + method + "?peer=" + peerId + (token.isEmpty() ? "" : "&token=" + token));
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "application/json");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(30000);
                conn.setDoOutput(true);

                byte[] body = envelope.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body);
                }

                int code = conn.getResponseCode();
                InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                String resp = readAll(is);
                conn.disconnect();

                JSONObject rpc = new JSONObject(resp);
                final JSONObject result = rpc.optJSONObject("result");
                MAIN.post(() -> {
                    if (result != null && result.optBoolean("ok", false)) {
                        cb.onResult(result);
                    } else {
                        JSONObject err = result != null ? result.optJSONObject("error") : null;
                        cb.onError(err != null ? err.optString("message", "unknown") : "HTTP " + code);
                    }
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                MAIN.post(() -> cb.onError(msg));
            }
        });
    }

    /** 会话列表 */
    public void listSessions(Callback cb) {
        call("session.list", new JSONObject(), cb);
    }

    /** 工作区列表 */
    public void listWorkspaces(Callback cb) {
        call("workspace.list", new JSONObject(), cb);
    }

    /** 会话历史（对话内容，轮询用） */
    public void sessionHistory(String sessionId, int maxMessages, Callback cb) {
        try {
            JSONObject p = new JSONObject();
            p.put("sessionId", sessionId);
            p.put("maxMessages", maxMessages);
            call("session.history", p, cb);
        } catch (Exception e) {
            cb.onError(e.getMessage());
        }
    }

    /** 发消息（mode=queue 接受即返回，回复靠轮询 history） */
    public void sendMessage(String sessionId, String text, Callback cb) {
        try {
            JSONObject p = new JSONObject();
            p.put("sessionId", sessionId);
            p.put("mode", "queue");
            JSONArray content = new JSONArray();
            JSONObject block = new JSONObject();
            block.put("type", "text");
            block.put("text", text);
            content.put(block);
            p.put("content", content);
            call("session.prompt", p, cb);
        } catch (Exception e) {
            cb.onError(e.getMessage());
        }
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "{}";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
        return bos.toString("UTF-8");
    }
}
