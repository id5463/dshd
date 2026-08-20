package com.dshd.blue;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 第二信道客户端 (独立于 DSH 对话隧道):
 * 连 White 公网入口 → PEER dsh-mobbox → 电脑端 filebox-server
 * 协议: JSON 行 (UTF-8, 每行一个 JSON 对象)
 *   上行: {op:'ping'} / {op:'session.cwd', sessionId} / {op:'put', sessionId, name, data(base64)} / {op:'list', sessionId} / {op:'get', sessionId, name}
 *   下行: {ok:true,...} / {err:...} / {event:'filebox.new', sessionId, cwd, name, ts}
 * 用于: 手机上传文件到当前会话 .filebox/, 接收 agent 下发文件
 */
public class SecondChannelClient {

    public interface Listener {
        void onConnected();
        void onDisconnected(String reason);
        void onEvent(JSONObject msg);   // 服务端推送事件 (filebox.new 等)
        void onResponse(JSONObject msg); // 请求响应
    }

    private static final String TAG = "SecondCh";

    private final String whiteHost;
    private final int whitePort;
    private final String peerId;
    private final String accessToken;
    private final Listener listener;

    private Socket socket;
    private OutputStream out;
    private volatile boolean running = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService sendExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(); // 网络写必须在后台线程 (主线程会 NetworkOnMainThreadException)
    private int rpcSeq = 0;

    public SecondChannelClient(String whiteHost, int whitePort, String peerId, Listener listener) {
        this(whiteHost, whitePort, peerId, null, listener);
    }

    public SecondChannelClient(String whiteHost, int whitePort, String peerId, String accessToken, Listener listener) {
        this.whiteHost = whiteHost;
        this.whitePort = whitePort;
        this.peerId = peerId;
        this.accessToken = accessToken;
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;
        Thread t = new Thread(this::runLoop, "second-channel");
        t.setDaemon(true);
        t.start();
    }

    public void stop() {
        running = false;
        try { if (socket != null) socket.close(); } catch (IOException ignored) {}
        sendExecutor.shutdownNow();
    }

    private void runLoop() {
        // 断线 3s 重连
        while (running) {
            try {
                connectOnce();
            } catch (Exception e) {
                Log.e(TAG, "连接异常: " + e.getMessage());
            }
            if (!running) break;
            try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
        }
    }

    private void connectOnce() throws IOException {
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.connect(new InetSocketAddress(whiteHost, whitePort), 8000);
        socket = s;
        out = s.getOutputStream();
        // 发送 PEER 路由行 (带 accessToken 时 "PEER <peerId> <token>\r\n", 服务器账号校验)
        String peerLine = (accessToken != null && !accessToken.isEmpty())
                ? "PEER " + peerId + " " + accessToken + "\r\n"
                : "PEER " + peerId + "\r\n";
        out.write(peerLine.getBytes("UTF-8"));
        out.flush();
        handler.post(() -> { if (listener != null) listener.onConnected(); });
        Log.d(TAG, "第二信道已连接 " + whiteHost + ":" + whitePort + " peer=" + peerId);

        InputStream in = s.getInputStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[4096];
        int n;
        while (running && (n = in.read(tmp)) != -1) {
            for (int i = 0; i < n; i++) {
                byte b = tmp[i];
                if (b == '\n') {
                    String line = buf.toString("UTF-8").trim();
                    buf.reset();
                    if (!line.isEmpty()) dispatch(line);
                } else {
                    buf.write(b);
                }
            }
        }
        handler.post(() -> { if (listener != null) listener.onDisconnected("连接关闭"); });
    }

    private void dispatch(String line) {
        try {
            JSONObject msg = new JSONObject(line);
            handler.post(() -> {
                if (listener == null) return;
                if (msg.has("event")) listener.onEvent(msg);
                else listener.onResponse(msg);
            });
        } catch (Exception e) {
            Log.e(TAG, "解析失败: " + line);
        }
    }

    /** 发 JSON 行: 提交到后台发送线程 (主线程直接写会 NetworkOnMainThreadException) */
    private void send(JSONObject msg) {
        sendExecutor.execute(() -> {
            try {
                if (out == null) { Log.e(TAG, "发送失败: out 为空 " + msg.optString("op")); return; }
                byte[] bytes = (msg.toString() + "\n").getBytes("UTF-8");
                synchronized (this) { out.write(bytes); out.flush(); }
                Log.d(TAG, "发送 op=" + msg.optString("op"));
            } catch (Throwable e) {
                Log.e(TAG, "发送异常 " + msg.optString("op") + ": " + e, e);
            }
        });
    }

    public void ping() {
        JSONObject o = new JSONObject();
        try { o.put("op", "ping"); send(o); } catch (Exception ignored) {}
    }

    public void getCwd(String sessionId) {
        JSONObject o = new JSONObject();
        try { o.put("op", "session.cwd"); o.put("sessionId", sessionId); send(o); } catch (Exception ignored) {}
    }

    /** 按标题匹配会话 (电脑端本机查 session.list) */
    public void identifyByTitle(String title) {
        JSONObject o = new JSONObject();
        try { o.put("op", "session.identify"); o.put("title", title); send(o); } catch (Exception ignored) {}
    }

    /** 上传文件到当前会话 .filebox/ */
    public void upload(String sessionId, String fileName, byte[] data) {
        JSONObject o = new JSONObject();
        try {
            o.put("op", "put");
            o.put("sessionId", sessionId);
            o.put("name", fileName);
            o.put("data", android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP));
            send(o);
        } catch (Exception e) {
            Log.e(TAG, "上传构造失败: " + e.getMessage());
        }
    }

    public void list(String sessionId) {
        JSONObject o = new JSONObject();
        try { o.put("op", "list"); o.put("sessionId", sessionId); send(o); } catch (Exception ignored) {}
    }

    public void get(String sessionId, String name) {
        JSONObject o = new JSONObject();
        try { o.put("op", "get"); o.put("sessionId", sessionId); o.put("name", name); send(o); } catch (Exception ignored) {}
    }
}
