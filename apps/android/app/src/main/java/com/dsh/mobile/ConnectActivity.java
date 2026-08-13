package com.dsh.mobile;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

public class ConnectActivity extends Activity {

    private EditText hostInput, portInput;
    private Button connectBtn, scanBtn;
    private TextView statusText;
    private SharedPreferences prefs;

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
        String host = hostInput.getText().toString().trim();
        String portStr = portInput.getText().toString().trim();
        if (host.isEmpty()) { hostInput.setError("输入IP"); return; }
        int port;
        try { port = Integer.parseInt(portStr); } catch (Exception e) { portInput.setError("无效端口"); return; }

        prefs.edit().putString("host", host).putInt("port", port).apply();

        Intent intent = new Intent(this, MainActivity.class);
        intent.putExtra("url", "http://" + host + ":" + port);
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
                // 二维码内容可能是 {"peerId":"dsh-XXXX","url":"http://192.168.0.112:3080"}
                // 或者直接是 http://192.168.0.112:3080
                if (result.startsWith("http://") || result.startsWith("https://")) {
                    try {
                        java.net.URL url = new java.net.URL(result);
                        hostInput.setText(url.getHost());
                        portInput.setText(String.valueOf(url.getPort() > 0 ? url.getPort() : 3080));
                    } catch (Exception e) {
                        hostInput.setText(result);
                    }
                } else if (result.contains("url")) {
                    try {
                        org.json.JSONObject json = new org.json.JSONObject(result);
                        String url = json.optString("url", "");
                        if (!url.isEmpty()) {
                            java.net.URL u = new java.net.URL(url);
                            hostInput.setText(u.getHost());
                            portInput.setText(String.valueOf(u.getPort() > 0 ? u.getPort() : 3080));
                        }
                    } catch (Exception ignored) {}
                } else {
                    hostInput.setText(result);
                }
                statusText.setText("扫码成功: " + hostInput.getText());
            }
        }
    }
}