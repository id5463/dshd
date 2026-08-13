package com.dsh.mobile;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.navigation.NavigationView;

public class MainActivity extends AppCompatActivity {

    private WebView webView;
    private DrawerLayout drawerLayout;
    private NavigationView navigationView;
    private MaterialToolbar toolbar;
    private LinearLayout connectionBar;
    private TextView connectionStatusText;
    private ConnectionManager connectionManager;
    private SharedPreferences preferences;

    private static final String PREFS_NAME = "dsh_mobile_prefs";
    private static final String KEY_HOST = "host";
    private static final String KEY_PORT = "port";
    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final String DEFAULT_PORT = "3080";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        connectionManager = new ConnectionManager();

        // Initialize views
        webView = findViewById(R.id.webview);
        drawerLayout = findViewById(R.id.drawer_layout);
        navigationView = findViewById(R.id.nav_view);
        toolbar = findViewById(R.id.toolbar);
        connectionBar = findViewById(R.id.connection_bar);
        connectionStatusText = findViewById(R.id.connection_status_text);

        // Setup toolbar
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            toolbar.setNavigationOnClickListener(v -> drawerLayout.open());
        }

        // Setup WebView
        setupWebView();

        // Setup navigation drawer
        navigationView.setNavigationItemSelectedListener(this::onNavigationItemSelected);

        // Auto-connect
        String host = preferences.getString(KEY_HOST, DEFAULT_HOST);
        int port = preferences.getInt(KEY_PORT, Integer.parseInt(DEFAULT_PORT));
        connectToServer(host, port);
    }

    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);

        // Enable dark mode support
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            settings.setForceDark(WebSettings.FORCE_DARK_AUTO);
        }

        // Enable modern WebView features
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                showConnectionStatus("Loading…", R.color.accent);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                showConnectionStatus("Connected", R.color.accent);
                hideConnectionBarAfterDelay(2000);
            }

            @Override
            public void onReceivedError(WebView view, int errorCode,
                    String description, String failingUrl) {
                super.onReceivedError(view, errorCode, description, failingUrl);
                showConnectionStatus("Error: " + description, R.color.error);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                // Open external links in browser
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    if (!url.contains(connectionManager.getHost())) {
                        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        startActivity(intent);
                        return true;
                    }
                }
                return false;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress < 100) {
                    showConnectionStatus("Loading " + newProgress + "%", R.color.accent);
                }
            }
        });

        // Add JavaScript interface
        webView.addJavascriptInterface(
                new WebAppInterface(this), "DSHMobile");
    }

    private void connectToServer(String host, int port) {
        connectionManager.setHost(host);
        connectionManager.setPort(port);

        String url = "http://" + host + ":" + port;
        showConnectionStatus("Connecting to " + url, R.color.accent);
        connectionBar.setVisibility(View.VISIBLE);

        webView.loadUrl(url);
    }

    private void disconnect() {
        webView.stopLoading();
        webView.loadUrl("about:blank");
        connectionManager.setConnected(false);
        showConnectionStatus("Disconnected", R.color.error);
        connectionBar.setVisibility(View.VISIBLE);
    }

    private void showConnectionStatus(String text, int colorRes) {
        connectionStatusText.setText(text);
        connectionBar.setBackgroundColor(getColor(colorRes));
        connectionBar.setVisibility(View.VISIBLE);
    }

    private void hideConnectionBarAfterDelay(long delayMs) {
        webView.postDelayed(() -> {
            connectionBar.setVisibility(View.GONE);
        }, delayMs);
    }

    private boolean onNavigationItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();

        if (id == R.id.nav_connect) {
            String host = preferences.getString(KEY_HOST, DEFAULT_HOST);
            int port = preferences.getInt(KEY_PORT, Integer.parseInt(DEFAULT_PORT));
            connectToServer(host, port);
        } else if (id == R.id.nav_disconnect) {
            disconnect();
        } else if (id == R.id.nav_refresh) {
            webView.reload();
        } else if (id == R.id.nav_settings) {
            Intent intent = new Intent(this, SettingsActivity.class);
            startActivity(intent);
        } else if (id == R.id.nav_open_browser) {
            String url = webView.getUrl();
            if (url != null && !url.equals("about:blank")) {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                startActivity(intent);
            } else {
                Toast.makeText(this, "Not connected", Toast.LENGTH_SHORT).show();
            }
        }

        drawerLayout.close();
        return true;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && webView.canGoBack()) {
            webView.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        webView.onResume();
    }

    @Override
    protected void onPause() {
        webView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        webView.destroy();
        super.onDestroy();
    }
}