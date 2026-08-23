package com.dshd.blue;

import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 第三信道: 心跳 + token 验证。
 * 连 White 隧道口发 HEART <peer> <token>, 之后 PING/PONG 保活。
 * 30s 无 PONG 判定假死, 回调 onDead() (上层负责重建链路)。
 */
public class HeartbeatClient {

    private static final String TAG = "Heartbeat";
    private static final long PING_INTERVAL_MS = 10 * 1000;
    private static final long HEART_TIMEOUT_MS = 30 * 1000;

    public interface Listener {
        void onRegistered();
        void onDead(String reason); // 判定假死或注册被拒
    }

    private final String whiteHost;
    private final int whiteTunnelPort; // 隧道口 8085
    private final String peerId;
    private final String accessToken;
    private final Listener listener;
    private ExecutorService pool;
    private volatile boolean running = false;

    public HeartbeatClient(String whiteHost, int whiteTunnelPort, String peerId, String accessToken, Listener listener) {
        this.whiteHost = whiteHost;
        this.whiteTunnelPort = whiteTunnelPort;
        this.peerId = peerId;
        this.accessToken = accessToken;
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;
        pool = Executors.newSingleThreadExecutor();
        pool.submit(this::runLoop);
    }

    public void stop() {
        running = false;
        if (pool != null) { pool.shutdownNow(); pool = null; }
    }

    private void runLoop() {
        Socket sock = null;
        try {
            sock = new Socket();
            sock.setTcpNoDelay(true);
            sock.connect(new InetSocketAddress(whiteHost, whiteTunnelPort), 5000);
            InputStream in = sock.getInputStream();
            OutputStream out = sock.getOutputStream();
            long lastRx = System.currentTimeMillis();

            // 注册
            String tokPart = (accessToken != null && !accessToken.isEmpty()) ? " " + accessToken : "";
            out.write(("HEART " + peerId + tokPart + "\r\n").getBytes("UTF-8"));
            out.flush();

            // 读注册响应 (OK\r\n 或 ERR xxx\r\n)
            StringBuilder head = new StringBuilder();
            int c;
            while ((c = in.read()) != -1) {
                head.append((char) c);
                if (head.toString().endsWith("\r\n")) break;
            }
            String resp = head.toString().trim();
            if (!resp.startsWith("OK")) {
                Log.e(TAG, "第三信道注册被拒: " + resp);
                notifyDead("注册被拒: " + resp);
                return;
            }
            Log.d(TAG, "第三信道注册成功, 心跳保活开始");
            if (listener != null) listener.onRegistered();

            // PING/PONG 保活循环: 阻塞读 PONG, setSoTimeout 兜底超时
            // 关键: 用阻塞 read + socket 超时, 不用 available() 轮询 (会漏读 PONG 误判假死)
            sock.setSoTimeout((int) HEART_TIMEOUT_MS);
            byte[] buf = new byte[256];
            while (running) {
                // 发 PING 前先把缓冲里积压的 PONG 读掉
                drain(in, buf);
                out.write("PING\r\n".getBytes("UTF-8"));
                out.flush();
                // 阻塞等 PONG (最多 HEART_TIMEOUT)
                int n;
                try {
                    n = in.read(buf);
                } catch (java.net.SocketTimeoutException ste) {
                    Log.e(TAG, "第三信道 " + HEART_TIMEOUT_MS / 1000 + "s 无 PONG, 判定假死");
                    notifyDead("30s 无 PONG, 判定假死");
                    return;
                }
                if (n > 0) {
                    lastRx = System.currentTimeMillis();
                }
            }
        } catch (Exception e) {
            if (running) {
                Log.e(TAG, "第三信道异常: " + e.getMessage());
                notifyDead("异常: " + e.getMessage());
            }
        } finally {
            try { if (sock != null) sock.close(); } catch (IOException ignored) {}
        }
    }

    // 把当前可读的字节全部读完 (PONG 可能多行, 全部消费)
    private void drain(InputStream in, byte[] buf) throws IOException {
        while (in.available() > 0) {
            int n = in.read(buf);
            if (n <= 0) break;
        }
    }

    private void notifyDead(String reason) {
        if (running && listener != null) {
            running = false;
            listener.onDead(reason);
        }
    }
}
