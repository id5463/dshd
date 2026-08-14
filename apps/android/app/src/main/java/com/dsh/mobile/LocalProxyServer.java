package com.dsh.mobile;

import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 手机端本地代理：监听手机 127.0.0.1:3080，把流量透明转发到桌面端。
 * WebView 加载 http://127.0.0.1:3080 时，Host/Origin 头天然是 127.0.0.1，
 * 桌面端只做哑转发，DSH 信任检查通过，UUID 问题消失。
 */
public class LocalProxyServer {

    public interface ProxyListener {
        /** @param localPort 代理监听的本地端口（通常 3080） */
        void onStarted(int localPort);
        void onError(String message);
    }

    private static final String TAG = "LocalProxy";
    private static final int LISTEN_PORT = 3080;

    private static LocalProxyServer active;

    /** 启动一个新的代理（会先停掉旧的） */
    public static LocalProxyServer startNew(String targetHost, int targetPort, ProxyListener listener) {
        if (active != null) active.stop();
        active = new LocalProxyServer(targetHost, targetPort);
        active.setListener(listener);
        active.start();
        return active;
    }

    /** 停止当前代理（App 退出或重新连接时调用） */
    public static void stopActive() {
        if (active != null) active.stop();
        active = null;
    }

    private final String targetHost;
    private final int targetPort;
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private volatile boolean running = false;
    private ProxyListener listener;

    private LocalProxyServer(String targetHost, int targetPort) {
        this.targetHost = targetHost;
        this.targetPort = targetPort;
    }

    private void setListener(ProxyListener listener) {
        this.listener = listener;
    }

    private void start() {
        if (running) return;
        running = true;
        pool = Executors.newCachedThreadPool();
        pool.submit(this::acceptLoop);
    }

    private void acceptLoop() {
        try {
            serverSocket = new ServerSocket();
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress("127.0.0.1", LISTEN_PORT));
            int port = serverSocket.getLocalPort();
            Log.d(TAG, "代理监听 127.0.0.1:" + port + " -> " + targetHost + ":" + targetPort);
            if (listener != null) listener.onStarted(port);

            while (running) {
                try {
                    Socket client = serverSocket.accept();
                    pool.submit(() -> handleClient(client));
                } catch (IOException e) {
                    if (running) Log.e(TAG, "accept error: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "代理启动失败: " + e.getMessage());
            running = false;
            if (listener != null) listener.onError("代理启动失败: " + e.getMessage());
        }
    }

    private void handleClient(Socket client) {
        Socket upstream = null;
        try {
            client.setTcpNoDelay(true);
            upstream = new Socket();
            upstream.setTcpNoDelay(true);
            upstream.connect(new InetSocketAddress(targetHost, targetPort), 5000);
            pipe(client, upstream);
        } catch (IOException e) {
            Log.e(TAG, "转发失败: " + e.getMessage());
        } finally {
            closeQuietly(client);
            closeQuietly(upstream);
        }
    }

    private void pipe(Socket a, Socket b) {
        // a -> b 放到线程池
        pool.submit(() -> copyStream(a, b));
        // b -> a 当前线程阻塞复制
        copyStream(b, a);
    }

    private void copyStream(Socket from, Socket to) {
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while (running && (n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
            // 连接断开是正常情况
        }
    }

    private void stop() {
        running = false;
        closeQuietly(serverSocket);
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
    }

    private void closeQuietly(Object o) {
        try {
            if (o instanceof Socket) ((Socket) o).close();
            else if (o instanceof ServerSocket) ((ServerSocket) o).close();
        } catch (IOException ignored) {
        }
    }
}