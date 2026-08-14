package com.dsh.mobile;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

public class ConnectActivity extends Activity {

    private EditText hostInput, portInput;
    private Button connectBtn, scanBtn;
    private TextView statusText;
    private SharedPreferences prefs;
    private P2PBridgeManager bridgeManager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_connect);

        prefs = getSharedPreferences("dsh_mobile_prefs", MODE_PRIVATE);

        hostInput = findViewById(R.id.lan_host_input);
        portInput = findViewById(R.id.lan_port_input);
        connectBtn = findViewById(R.id.lan_connect_button);
        scanBtn = findViewById(R.id.scan_qr_button);
        statusText = findViewById(R.id.status_text);

        hostInput.setText(prefs.getString("host", "192.168.0.112"));
        portInput.setText(String.valueOf(prefs.getInt("port", 3080)));

        connectBtn.setOnClickListener(v -> connect());
        scanBtn.setOnClickListener(v -> scanQR());
    }

    private void connect() {
        String input = hostInput.getText().toString().trim();
        if (input.isEmpty()) { hostInput.setError("输入IP或连接码"); return; }

        connectBtn.setEnabled(false);

        // 含 . 或 : 的是 IP/主机 → 局域网；否则是连接码（可带或不带 dsh- 前缀）→ 远程
        if (input.contains(".") || input.contains(":")) {
            connectLan(input);
        } else {
            connectRemote(normalizePeerId(input));
        }
    }

    /** 统一连接码：接受 HREW / dsh-HREW / DSH-HREW，内部一律补全为 dsh-XXX */
    private static String normalizePeerId(String input) {
        String s = input.trim().toLowerCase();
        if (s.startsWith("dsh-")) return s;
        return "dsh-" + s;
    }

    /** 局域网模式：手机代理 → 桌面 IP */
    private void connectLan(String host) {
        String portStr = portInput.getText().toString().trim();
        int port;
        try { port = Integer.parseInt(portStr); } catch (Exception e) { portInput.setError("无效端口"); connectBtn.setEnabled(true); return; }
        prefs.edit().putString("host", host).putInt("port", port).apply();

        statusText.setText("启动局域网代理…");
        LocalProxyServer.startLan(host, port, new LocalProxyServer.ProxyListener() {
            @Override
            public void onStarted(int localPort) {
                runOnUiThread(() -> openMain("http://127.0.0.1:" + localPort));
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> { statusText.setText("连接失败: " + message); connectBtn.setEnabled(true); });
            }
        });
    }

    /** 远程模式：MQTT 信令 + WebRTC 桥接 */
    private void connectRemote(String peerId) {
        prefs.edit().putString("host", peerId).apply();
        statusText.setText("连接远程 " + peerId + " …");

        bridgeManager = new P2PBridgeManager(this);
        bridgeManager.connect(peerId, new P2PBridgeManager.Listener() {
            @Override
            public void onConnected() {
                runOnUiThread(() -> {
                    statusText.setText("P2P 已连接，启动代理…");
                    LocalProxyServer.startRemote(bridgeManager, new LocalProxyServer.ProxyListener() {
                        @Override
                        public void onStarted(int localPort) {
                            runOnUiThread(() -> openMain("http://127.0.0.1:" + localPort));
                        }

                        @Override
                        public void onError(String message) {
                            runOnUiThread(() -> { statusText.setText("代理失败: " + message); connectBtn.setEnabled(true); });
                        }
                    });
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> { statusText.setText("远程连接失败: " + message); connectBtn.setEnabled(true); });
            }
        });
    }

    private void openMain(String url) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra("url", url);
        startActivity(intent);
    }

    private void scanQR() {
        Intent intent = new Intent(this, QRScannerActivity.class);
        startActivityForResult(intent, 1);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 1 && resultCode == RESULT_OK && data != null) {
            String result = data.getStringExtra("SCAN_RESULT");
            if (result != null) {
                // 二维码可能是 http://IP:PORT、dsh-XXXX 或 {"url":"...","peerId":"..."}
                if (result.startsWith("http://") || result.startsWith("https://")) {
                    try {
                        java.net.URL url = new java.net.URL(result);
                        hostInput.setText(url.getHost());
                        portInput.setText(String.valueOf(url.getPort() > 0 ? url.getPort() : 3080));
                    } catch (Exception e) {
                        hostInput.setText(result);
                    }
                } else if (result.contains("peerId")) {
                    try {
                        org.json.JSONObject json = new org.json.JSONObject(result);
                        hostInput.setText(json.optString("peerId", result));
                    } catch (Exception ignored) {
                        hostInput.setText(result);
                    }
                } else {
                    hostInput.setText(result);
                }
                statusText.setText("扫码成功: " + hostInput.getText());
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