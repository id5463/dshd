package com.dsh.mobile;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;

public class SettingsActivity extends AppCompatActivity {

    private TextInputEditText hostInput;
    private TextInputEditText portInput;
    private MaterialButton saveButton;
    private MaterialButton scanQrButton;
    private SharedPreferences preferences;

    private static final String PREFS_NAME = "dsh_mobile_prefs";
    private static final String KEY_HOST = "host";
    private static final String KEY_PORT = "port";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.settings);
        }

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        hostInput = findViewById(R.id.host_input);
        portInput = findViewById(R.id.port_input);
        saveButton = findViewById(R.id.save_button);
        scanQrButton = findViewById(R.id.scan_qr_button);

        // Load saved values
        String savedHost = preferences.getString(KEY_HOST, "127.0.0.1");
        int savedPort = preferences.getInt(KEY_PORT, 3080);
        hostInput.setText(savedHost);
        portInput.setText(String.valueOf(savedPort));

        saveButton.setOnClickListener(v -> saveSettings());

        scanQrButton.setOnClickListener(v -> {
            Toast.makeText(this, "QR Code scanning requires camera permission.\nPlease enter the connection details manually.",
                    Toast.LENGTH_LONG).show();
        });
    }

    private void saveSettings() {
        String host = hostInput.getText().toString().trim();
        String portStr = portInput.getText().toString().trim();

        if (host.isEmpty()) {
            hostInput.setError("Host cannot be empty");
            return;
        }

        int port;
        try {
            port = Integer.parseInt(portStr);
            if (port < 1 || port > 65535) {
                portInput.setError("Port must be between 1 and 65535");
                return;
            }
        } catch (NumberFormatException e) {
            portInput.setError("Invalid port number");
            return;
        }

        preferences.edit()
                .putString(KEY_HOST, host)
                .putInt(KEY_PORT, port)
                .apply();

        Toast.makeText(this, "Settings saved. Please reconnect from the main menu.", Toast.LENGTH_SHORT).show();
        finish();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}