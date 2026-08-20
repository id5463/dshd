package com.dshd.blue;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

public class ConnectActivity extends Activity {

    private static final int REQ_CAMERA = 100;
    private static final int REQ_SCAN = 1;

    private EditText codeInput, hostInput, portInput, whiteHostInput;
    private Button remoteBtn, lanBtn, scanBtn, discoverBtn, speedBtn, whiteBtn;
    private TextView statusText;
    private SharedPreferences prefs;
    private P2PBridgeManager bridgeManager;
    private MDNSDiscover mdnsDiscover;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_connect);

        prefs = getSharedPreferences("dsh_mobile_prefs", MODE_PRIVATE);

        codeInput = findViewById(R.id.code_input);
        hostInput = findViewById(R.id.lan_host_input);
        portInput = findViewById(R.id.lan_port_input);
        whiteHostInput = findViewById(R.id.white_host_input);
        remoteBtn = findViewById(R.id.remote_connect_button);
        lanBtn = findViewById(R.id.lan_connect_button);
        whiteBtn = findViewById(R.id.white_connect_button);
        scanBtn = findViewById(R.id.scan_qr_button);
        discoverBtn = findViewById(R.id.auto_discover_button);
        speedBtn = findViewById(R.id.speed_test_button);
        statusText = findViewById(R.id.status_text);

        // 调试模式: 支持 adb 命令行直接传参, 绕开键盘输入
        // 用法: adb shell am start -n com.dshd.blue/.ConnectActivity \
        //       --es host 192.168.0.104 --ei port 3080 --es code 5V3A \
        //       --es token xxx --ez autoConnect true --ez lan true
        Intent dbg = getIntent();
        String dbgHost = dbg.getStringExtra("host");
        int dbgPort = dbg.getIntExtra("port", 0);
        String dbgCode = dbg.getStringExtra("code");
        String dbgToken = dbg.getStringExtra("token");
        boolean dbgAuto = dbg.getBooleanExtra("autoConnect", false);
        boolean dbgLan = dbg.getBooleanExtra("lan", true);
        if (dbgHost != null || dbgPort > 0 || dbgCode != null) {
            android.util.Log.d("DSHMobile", "调试模式: 命令行参数 host=" + dbgHost + " port=" + dbgPort
                    + " code=" + dbgCode + " token=" + (dbgToken != null ? "(有)" : "(无)")
                    + " auto=" + dbgAuto + " lan=" + dbgLan);
            if (dbgToken != null && !dbgToken.isEmpty()) {
                prefs.edit().putString("last_token", dbgToken).apply();
                android.util.Log.d("DSHMobile", "调试模式: 已保存 token");
            }
            if (dbgCode != null) {
                codeInput.setText(dbgCode.replace("dsh-", ""));
                if (dbgAuto) {
                    connectRemote();
                    return;
                }
            }
            if (dbgHost != null) {
                hostInput.setText(dbgHost);
                if (dbgPort > 0) portInput.setText(String.valueOf(dbgPort));
                if (dbgAuto) {
                    connectLan();
                    return;
                }
            }
        }

        codeInput.setText(prefs.getString("last_code", ""));
        hostInput.setText(prefs.getString("host", "192.168.0.112"));
        portInput.setText(String.valueOf(prefs.getInt("port", 3080)));
        whiteHostInput.setText(prefs.getString("white_host", "http://111.229.224.168:3080"));

        remoteBtn.setOnClickListener(v -> connectRemote());
        lanBtn.setOnClickListener(v -> connectLan());
        whiteBtn.setOnClickListener(v -> connectWhite());
        scanBtn.setOnClickListener(v -> openScanner());
        discoverBtn.setOnClickListener(v -> startAutoDiscovery());
        speedBtn.setOnClickListener(v -> speedTestConnect());

        // 自动重连: 上次成功连接过则打开 App 自动重连（README 承诺）
        // 调试模式传入参数时跳过（避免覆盖命令行连接）
        if (dbgHost == null && dbgCode == null) {
            autoReconnectIfSaved();
        }
    }

    /** 自动重连: 按上次成功的模式（White 隧道 / 远程码 / 局域网）自动连接 */
    private void autoReconnectIfSaved() {
        String mode = prefs.getString("last_mode", "");
        if (mode.equals("white")) {
            // White 隧道: White 地址 + 连接码，凭记忆直接连（扫码/输入一次后随时连）
            String host = prefs.getString("white_host", "").trim();
            String code = prefs.getString("last_code", "").trim();
            if (!host.isEmpty() && !code.isEmpty()) {
                String peerId = normalizePeerId(code);
                android.util.Log.d("DSHMobile", "自动重连: White 隧道 " + host + " peer=" + peerId);
                statusText.setText("自动重连 " + peerId + " …");
                openWhite(host, peerId);
            } else if (!host.isEmpty()) {
                android.util.Log.d("DSHMobile", "自动重连: White 隧道（无连接码）" + host);
                openWhite(host, "");
            }
        } else if (mode.equals("remote")) {
            String code = prefs.getString("last_code", "").trim();
            if (!code.isEmpty()) {
                android.util.Log.d("DSHMobile", "自动重连: 远程模式 code=" + normalizePeerId(code));
                statusText.setText("自动重连 " + normalizePeerId(code) + " …");
                connectRemote();
            }
        } else if (mode.equals("lan")) {
            String host = prefs.getString("host", "").trim();
            int port = prefs.getInt("port", 0);
            if (!host.isEmpty() && port > 0) {
                android.util.Log.d("DSHMobile", "自动重连: 局域网模式 " + host + ":" + port);
                statusText.setText("自动重连 " + host + ":" + port + " …");
                connectLan();
            }
        }
    }

    /** 已保存的访问令牌 → URL 查询串（桌面端鉴权门用）；无则返回空串 */
    private String tokenQuery() {
        String t = prefs.getString("last_token", "");
        return t.isEmpty() ? "" : "?token=" + t;
    }

    /** 保存令牌（二维码 / mDNS / UPnP offer / 测速来源） */
    private void saveToken(String token) {
        if (token != null && !token.isEmpty()) {
            prefs.edit().putString("last_token", token).apply();
        }
    }

    // ===== 测速自动选择（多服务器，参考 dsh-Remote, MIT） =====

    private void speedTestConnect() {
        statusText.setText("正在测速…");
        speedBtn.setEnabled(false);
        new Thread(() -> {
            final String[] bestHost = { null };
            final int[] bestPort = { 0 };
            final long[] bestMs = { Long.MAX_VALUE };
            final String[] bestToken = { "" };
            try {
                org.json.JSONArray arr = new org.json.JSONArray(prefs.getString("servers", "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject s = arr.getJSONObject(i);
                    String host = s.optString("host", "");
                    int port = s.optInt("port", 3080);
                    if (host.isEmpty()) continue;
                    long t0 = System.currentTimeMillis();
                    boolean ok = pingHost(host, port);
                    long ms = System.currentTimeMillis() - t0;
                    android.util.Log.d("SpeedTest", host + ":" + port + " = " + (ok ? ms + "ms" : "不可达"));
                    if (ok && ms < bestMs[0]) {
                        bestMs[0] = ms; bestHost[0] = host; bestPort[0] = port;
                        bestToken[0] = s.optString("token", "");
                    }
                }
            } catch (Exception e) {
                android.util.Log.e("SpeedTest", "测速失败: " + e.getMessage());
            }
            runOnUiThread(() -> {
                speedBtn.setEnabled(true);
                if (bestHost[0] == null) {
                    statusText.setText("测速完成：没有可用服务器（先在设置里添加）");
                } else {
                    statusText.setText("测速完成，选择最快: " + bestHost[0] + ":" + bestPort[0] + "（" + bestMs[0] + "ms）");
                    hostInput.setText(bestHost[0]);
                    portInput.setText(String.valueOf(bestPort[0]));
                    saveToken(bestToken[0]);
                    connectLan();
                }
            });
        }).start();
    }

    private boolean pingHost(String host, int port) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(host, port), 2000);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ===== 局域网自动发现（mDNS） =====

    private void startAutoDiscovery() {
        statusText.setText("正在自动发现桌面端…");
        discoverBtn.setEnabled(false);
        if (mdnsDiscover != null) mdnsDiscover.stopDiscovery();
        mdnsDiscover = new MDNSDiscover(this);
        mdnsDiscover.setListener(new MDNSDiscover.DiscoveryListener() {
            @Override
            public void onDesktopFound(String host, int port, String name, String token) {
                runOnUiThread(() -> {
                    statusText.setText("发现: " + name + " (" + host + ":" + port + ")");
                    hostInput.setText(host);
                    portInput.setText(String.valueOf(port));
                    discoverBtn.setEnabled(true);
                    saveToken(token);
                    // 自动连接
                    connectLan();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    statusText.setText("自动发现失败: " + message);
                    discoverBtn.setEnabled(true);
                });
            }
        });
        mdnsDiscover.startDiscovery();

        // 10 秒超时
        new android.os.Handler().postDelayed(() -> {
            if (discoverBtn != null) discoverBtn.setEnabled(true);
            if (statusText.getText().toString().contains("正在自动发现")) {
                statusText.setText("未发现桌面端，请手动输入 IP");
            }
        }, 10000);
    }

    // ===== 远程连接（连接码）→ 优先走 White 隧道（新架构） =====

    private void connectRemote() {
        String input = codeInput.getText().toString().trim();
        if (input.isEmpty()) { codeInput.setError("请输入连接码"); return; }
        String peerId = normalizePeerId(input);
        prefs.edit().putString("last_code", input).apply();

        // 新架构: 有 White 地址 → 经 White 隧道连（连接码即 peerId，不区分大小写）
        String whiteHost = whiteHostInput.getText().toString().trim();
        if (!whiteHost.isEmpty()) {
            android.util.Log.d("DSHMobile", "connectRemote: White 隧道 peerId=" + peerId + " host=" + whiteHost);
            statusText.setText("White 连接 " + peerId + " …");
            openWhite(whiteHost, peerId);
            return;
        }

        remoteBtn.setEnabled(false);
        statusText.setText("连接远程 " + peerId + " …");

        bridgeManager = new P2PBridgeManager(this);
        android.util.Log.d("DSHMobile", "connectRemote: peerId=" + peerId + " 开始 P2P 桥接");
        bridgeManager.connect(peerId, new P2PBridgeManager.Listener() {
            @Override
            public void onDirectConnect(String publicIp, int port, String token) {
                // 桌面端 UPnP 已开公网端口 → 直接连，免 WebRTC
                saveToken(token);
                prefs.edit().putString("last_mode", "remote").apply();
                android.util.Log.d("DSHMobile", "connectRemote: UPnP 直连 " + publicIp + ":" + port);
                runOnUiThread(() -> {
                    statusText.setText("UPnP 直连: " + publicIp + ":" + port + " …");
                    connectDirect(publicIp, port);
                });
            }

            @Override
            public void onConnected() {
                prefs.edit().putString("last_mode", "remote").apply();
                android.util.Log.d("DSHMobile", "connectRemote: P2P 已连接，启动代理");
                runOnUiThread(() -> {
                    statusText.setText("P2P 已连接，启动代理…");
                    LocalProxyServer.startRemote(bridgeManager, new LocalProxyServer.ProxyListener() {
                        @Override
                        public void onStarted(int localPort) {
                            android.util.Log.d("DSHMobile", "connectRemote: 远程代理启动 localPort=" + localPort);
                            runOnUiThread(() -> openMain("http://127.0.0.1:" + localPort));
                        }

                        @Override
                        public void onError(String message) {
                            android.util.Log.e("DSHMobile", "connectRemote: 代理失败: " + message);
                            runOnUiThread(() -> { statusText.setText("代理失败: " + message); remoteBtn.setEnabled(true); });
                        }
                    });
                });
            }

            @Override
            public void onError(String message) {
                android.util.Log.e("DSHMobile", "connectRemote: 失败: " + message);
                runOnUiThread(() -> { statusText.setText("远程连接失败: " + message); remoteBtn.setEnabled(true); });
            }
        });
    }

    /** UPnP 直连：走手机代理 → 公网 IP（和局域网一样的流程，带令牌过鉴权门） */
    private void connectDirect(String publicIp, int port) {
        LocalProxyServer.startLan(publicIp, port, new LocalProxyServer.ProxyListener() {
            @Override
            public void onStarted(int localPort) {
                runOnUiThread(() -> openMain("http://127.0.0.1:" + localPort + tokenQuery()));
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> { statusText.setText("直连失败: " + message); remoteBtn.setEnabled(true); });
            }
        });
    }

    // ===== White 隧道连接（新架构）：White 地址 + 连接码(peerId)，扫码一键填 =====

    private void connectWhite() {
        String host = whiteHostInput.getText().toString().trim();
        if (host.isEmpty()) { whiteHostInput.setError("输入 White 服务器地址"); return; }
        // 连接码可选：没有就打开 White 根路径（DSH 主页）
        String code = codeInput.getText().toString().trim();
        String peerId = code.isEmpty() ? "" : normalizePeerId(code);
        openWhite(host, peerId);
    }

    /** 打开 White 隧道: 原生 MainActivity 直连 White 的 DSH JSON-RPC API
     *  ApiClient 经 White 隧道调 session.list/history/prompt (HTTP, 手机原生渲染)
     */
    private void openWhite(String host, String peerId) {
        String h = host.trim();
        if (!h.startsWith("http://") && !h.startsWith("https://")) {
            h = "http://" + h;
        }
        prefs.edit().putString("white_host", h).apply();
        prefs.edit().putString("last_mode", "white").apply();
        if (peerId != null && !peerId.isEmpty()) {
            prefs.edit().putString("last_code", peerId.replace("dsh-", "")).apply();
        }
        // 原生 MainActivity 从 URL 解析 peer/token, 用 ApiClient 直连
        String url = h + "/?peer=" + (peerId.isEmpty() ? "xp645bz8" : peerId);
        android.util.Log.d("DSHMobile", "openWhite: " + url);
        statusText.setText("White 连接 " + (peerId.isEmpty() ? h : peerId) + " …");
        openMain(url);
    }

    // ===== 局域网连接（IP） =====

    private void connectLan() {
        String host = hostInput.getText().toString().trim();
        if (host.isEmpty()) { hostInput.setError("输入IP"); return; }
        String portStr = portInput.getText().toString().trim();
        int port;
        try { port = Integer.parseInt(portStr); } catch (Exception e) { portInput.setError("无效端口"); return; }
        prefs.edit().putString("host", host).putInt("port", port).apply();
        android.util.Log.d("DSHMobile", "connectLan: host=" + host + " port=" + port + " token=" + (tokenQuery().isEmpty() ? "(无)" : "(有)"));

        lanBtn.setEnabled(false);
        statusText.setText("启动局域网代理…");
        LocalProxyServer.startLan(host, port, new LocalProxyServer.ProxyListener() {
            @Override
            public void onStarted(int localPort) {
                prefs.edit().putString("last_mode", "lan").apply();
                android.util.Log.d("DSHMobile", "connectLan: 代理启动成功 localPort=" + localPort + " -> " + host + ":" + port);
                runOnUiThread(() -> openMain("http://127.0.0.1:" + localPort + tokenQuery()));
            }

            @Override
            public void onError(String message) {
                android.util.Log.e("DSHMobile", "connectLan: 代理启动失败: " + message);
                runOnUiThread(() -> { statusText.setText("连接失败: " + message); lanBtn.setEnabled(true); });
            }
        });
    }

    // ===== 扫码（带运行时权限申请） =====

    private void openScanner() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                statusText.setText("需要相机权限才能扫码");
                requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
                return;
            }
        }
        startActivityForResult(new Intent(this, QRScannerActivity.class), REQ_SCAN);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startActivityForResult(new Intent(this, QRScannerActivity.class), REQ_SCAN);
            } else {
                statusText.setText("未授予相机权限，无法扫码");
            }
        }
    }

    /** 统一连接码：接受 5v3a / 5V3A / dsh-5V3A，内部补全 + 小写归一（不区分大小写） */
    private static String normalizePeerId(String input) {
        String s = input.trim().toLowerCase();
        if (s.startsWith("dsh-")) return s;
        return "dsh-" + s;
    }

    private void openMain(String url) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra("url", url);
        startActivity(intent);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SCAN && resultCode == RESULT_OK && data != null) {
            String result = data.getStringExtra("SCAN_RESULT");
            if (result != null) {
                // 二维码可能是 http://IP:PORT、dsh-XXXX 或 {"url":"...","peerId":"...","token":"..."}
                if (result.startsWith("http://") || result.startsWith("https://")) {
                    try {
                        java.net.URL url = new java.net.URL(result);
                        hostInput.setText(url.getHost());
                        portInput.setText(String.valueOf(url.getPort() > 0 ? url.getPort() : 3080));
                        // 提取 ?token=（桌面端 LAN 地址可携带令牌）
                        String q = url.getQuery();
                        if (q != null) {
                            for (String pair : q.split("&")) {
                                String[] kv = pair.split("=", 2);
                                if (kv.length == 2 && kv[0].equals("token")) saveToken(kv[1]);
                            }
                        }
                        statusText.setText("扫码成功，填入局域网: " + url.getHost());
                    } catch (Exception e) {
                        hostInput.setText(result);
                    }
                } else if (result.contains("peerId") || result.contains("dsh")) {
                    try {
                        org.json.JSONObject json = new org.json.JSONObject(result);
                        String peerId = json.optString("peerId", "");
                        String lanUrl = json.optString("url", "");
                        String token = json.optString("token", "");
                        boolean isWhite = json.optBoolean("white", false);
                        if (isWhite && !lanUrl.isEmpty()) {
                            // dshd White 隧道: 填 White 地址 + 连接码，自动连（记住，下次直接连）
                            whiteHostInput.setText(lanUrl);
                            prefs.edit().putString("white_host", lanUrl).apply();
                            if (!token.isEmpty()) {
                                prefs.edit().putString("white_token", token).apply();
                            }
                            if (!peerId.isEmpty()) {
                                codeInput.setText(peerId.replace("dsh-", ""));
                            }
                            statusText.setText("扫码成功，White 连接: " + lanUrl + " …");
                            openWhite(lanUrl, peerId);
                            return;
                        }
                        if (!lanUrl.isEmpty()) {
                            // 桌面端二维码带局域网地址 + 令牌 → 直接填入并自动连接（扫码即连）
                            try {
                                java.net.URL u = new java.net.URL(lanUrl);
                                hostInput.setText(u.getHost());
                                portInput.setText(String.valueOf(u.getPort() > 0 ? u.getPort() : 3080));
                                saveToken(token);
                                statusText.setText("扫码成功，自动连接: " + u.getHost() + (token.isEmpty() ? "（无令牌，可能需输入连接码）" : ""));
                                connectLan();
                                return;
                            } catch (Exception e2) {
                                hostInput.setText(lanUrl);
                            }
                        }
                        if (!peerId.isEmpty()) {
                            codeInput.setText(peerId.replace("dsh-", ""));
                            statusText.setText("扫码成功，填入连接码: " + peerId.replace("dsh-", ""));
                        }
                    } catch (Exception ignored) {
                        codeInput.setText(result.replace("dsh-", ""));
                        statusText.setText("扫码成功: " + result.replace("dsh-", ""));
                    }
                } else {
                    codeInput.setText(result.replace("dsh-", ""));
                    statusText.setText("扫码成功: " + result.replace("dsh-", ""));
                }
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        LocalProxyServer.stopActive();
        if (bridgeManager != null) bridgeManager.disconnect();
    }
}