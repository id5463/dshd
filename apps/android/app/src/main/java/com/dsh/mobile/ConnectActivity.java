package com.dsh.mobile;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

public class ConnectActivity extends Activity {

    private EditText codeInput;
    private Button connectButton;
    private Button scanQrButton;
    private TextView statusText;
    private EditText lanHostInput;
    private EditText lanPortInput;
    private Button lanConnectButton;
    private Button autoDiscoverButton;
    private SharedPreferences preferences;
    private P2PConnectionManager p2pManager;
    private MDNSDiscover mdnsDiscover;

    private static final String PREFS_NAME = "dsh_mobile_prefs";
    private static final String KEY_PEER_ID = "peer_id";
    private static final String KEY_HOST = "host";
    private static final String KEY_PORT = "port";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_connect);

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        codeInput = findViewById(R.id.code_input);
        connectButton = findViewById(R.id.connect_button);
        scanQrButton = findViewById(R.id.scan_qr_button);
        statusText = findViewById(R.id.status_text);
        lanHostInput = findViewById(R.id.lan_host_input);
        lanPortInput = findViewById(R.id.lan_port_input);
        lanConnectButton = findViewById(R.id.lan_connect_button);

        // 恢复上次的连接码
        String savedPeerId = preferences.getString(KEY_PEER_ID, "");
        if (!savedPeerId.isEmpty()) {
            codeInput.setText(savedPeerId);
        }

        // 恢复 LAN 设置
        String savedHost = preferences.getString(KEY_HOST, "192.168.1.100");
        int savedPort = preferences.getInt(KEY_PORT, 3080);
        lanHostInput.setText(savedHost);
        lanPortInput.setText(String.valueOf(savedPort));

        // P2P 连接
        connectButton.setOnClickListener(v -> connectViaP2P());

        // 扫码连接
        scanQrButton.setOnClickListener(v -> scanQRCode());

        // LAN 连接
        lanConnectButton.setOnClickListener(v -> connectViaLAN());

        // 自动发现按钮
        autoDiscoverButton = findViewById(R.id.auto_discover_button);
        autoDiscoverButton.setOnClickListener(v -> startAutoDiscovery());

        // 检查是否有保存的 P2P 连接，尝试自动重连
        if (!savedPeerId.isEmpty()) {
            statusText.setText("Auto-connecting to " + savedPeerId + "…");
            connectViaP2P();
        }
    }

    private void startAutoDiscovery() {
        statusText.setText("正在自动发现桌面端…");
        autoDiscoverButton.setEnabled(false);

        if (mdnsDiscover != null) mdnsDiscover.stopDiscovery();
        mdnsDiscover = new MDNSDiscover(this);
        mdnsDiscover.setListener(new MDNSDiscover.DiscoveryListener() {
            @Override
            public void onDesktopFound(String host, int port, String name) {
                statusText.setText("发现: " + name + " (" + host + ":" + port + ")");
                lanHostInput.setText(host);
                lanPortInput.setText(String.valueOf(port));
                autoDiscoverButton.setEnabled(true);
                // 自动连接
                connectViaLAN();
            }

            @Override
            public void onError(String message) {
                statusText.setText("发现失败: " + message);
                autoDiscoverButton.setEnabled(true);
            }
        });
        mdnsDiscover.startDiscovery();

        // 10秒后超时
        new android.os.Handler().postDelayed(() -> {
            if (autoDiscoverButton != null) autoDiscoverButton.setEnabled(true);
            if (statusText.getText().toString().contains("正在自动发现")) {
                statusText.setText("未发现桌面端，请手动输入IP");
            }
        }, 10000);
    }

    private void scanQRCode() {
        Intent intent = new Intent(this, QRScannerActivity.class);
        startActivityForResult(intent, 0x01);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 0x01 && resultCode == RESULT_OK && data != null) {
            String result = data.getStringExtra("SCAN_RESULT");
            if (result != null) {
                codeInput.setText(result);
                connectViaP2P();
            }
        }
    }

    private void connectViaP2P() {
        String code = codeInput.getText().toString().trim();
        if (code.isEmpty()) {
            codeInput.setError("Enter connection code");
            return;
        }

        statusText.setText("Connecting to " + code + "…");
        connectButton.setEnabled(false);

        // 保存连接码
        preferences.edit().putString(KEY_PEER_ID, code).apply();

        // 初始化 P2P 连接
        p2pManager = new P2PConnectionManager(this);
        p2pManager.setListener(new P2PConnectionManager.ConnectionListener() {
            @Override
            public void onConnected(String connectedPeerId) {
                statusText.setText("Connected! Starting proxy…");
            }

            @Override
            public void onDisconnected() {
                statusText.setText("Disconnected");
                connectButton.setEnabled(true);
            }

            @Override
            public void onError(String message) {
                statusText.setText("Error: " + message);
                connectButton.setEnabled(true);
            }

            @Override
            public void onProxyReady(int localPort) {
                String proxyUrl = "http://127.0.0.1:" + localPort;
                statusText.setText("Proxy ready on " + proxyUrl);
                // 打开主界面，传入代理 URL
                Intent intent = new Intent(ConnectActivity.this, MainActivity.class);
                intent.putExtra("proxy_url", proxyUrl);
                intent.putExtra("peer_id", code);
                intent.putExtra("connection_type", "p2p");
                startActivity(intent);
                finish();
            }
        });

        p2pManager.connect(code);
    }

    private void connectViaLAN() {
        String host = lanHostInput.getText().toString().trim();
        String portStr = lanPortInput.getText().toString().trim();

        if (host.isEmpty()) {
            lanHostInput.setError("Enter host IP");
            return;
        }

        int port;
        try {
            port = Integer.parseInt(portStr);
        } catch (NumberFormatException e) {
            lanPortInput.setError("Invalid port");
            return;
        }

        // 保存设置
        preferences.edit()
                .putString(KEY_HOST, host)
                .putInt(KEY_PORT, port)
                .apply();

        // 直接打开主界面
        String url = "http://" + host + ":" + port;
        Intent intent = new Intent(ConnectActivity.this, MainActivity.class);
        intent.putExtra("url", url);
        intent.putExtra("connection_type", "lan");
        startActivity(intent);
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (p2pManager != null) {
            p2pManager.disconnect();
        }
    }
}