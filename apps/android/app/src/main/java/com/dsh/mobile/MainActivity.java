package com.dsh.mobile;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private WebView webView;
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
        connectionBar = findViewById(R.id.connection_bar);
        connectionStatusText = findViewById(R.id.connection_status_text);
        ImageButton menuButton = findViewById(R.id.menu_button);

        // Setup menu button
        menuButton.setOnClickListener(v -> showMenu(v));

        // Setup WebView
        setupWebView();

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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            settings.setForceDark(WebSettings.FORCE_DARK_AUTO);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                showConnectionStatus("Loading...", "#00BFA5");
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                showConnectionStatus("Connected", "#00BFA5");
                hideConnectionBarAfterDelay(2000);
            }

            @Override
            public void onReceivedError(WebView view, int errorCode,
                    String description, String failingUrl) {
                super.onReceivedError(view, errorCode, description, failingUrl);
                showConnectionStatus("Error: " + description, "#B3261E");
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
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
                    showConnectionStatus("Loading " + newProgress + "%", "#00BFA5");
                }
            }
        });

        webView.addJavascriptInterface(
                new WebAppInterface(this), "DSHMobile");
    }

    private void showMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, "Connect");
        popup.getMenu().add(0, 2, 0, "Disconnect");
        popup.getMenu().add(0, 3, 0, "Refresh");
        popup.getMenu().add(0, 4, 0, "Settings");
        popup.getMenu().add(0, 5, 0, "Open in Browser");

        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    String host = preferences.getString(KEY_HOST, DEFAULT_HOST);
                    int port = preferences.getInt(KEY_PORT, Integer.parseInt(DEFAULT_PORT));
                    connectToServer(host, port);
                    return true;
                case 2:
                    disconnect();
                    return true;
                case 3:
                    webView.reload();
                    return true;
                case 4:
                    Intent intent = new Intent(this, SettingsActivity.class);
                    startActivity(intent);
                    return true;
                case 5:
                    String url = webView.getUrl();
                    if (url != null && !url.equals("about:blank")) {
                        Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        startActivity(browserIntent);
                    } else {
                        Toast.makeText(this, "Not connected", Toast.LENGTH_SHORT).show();
                    }
                    return true;
                default:
                    return false;
            }
        });
        popup.show();
    }

    private void connectToServer(String host, int port) {
        connectionManager.setHost(host);
        connectionManager.setPort(port);

        String url = "http://" + host + ":" + port;
        showConnectionStatus("Connecting to " + url, "#00BFA5");
        connectionBar.setVisibility(View.VISIBLE);

        webView.loadUrl(url);
    }

    private void disconnect() {
        webView.stopLoading();
        webView.loadUrl("about:blank");
        connectionManager.setConnected(false);
        showConnectionStatus("Disconnected", "#B3261E");
        connectionBar.setVisibility(View.VISIBLE);
    }

    private void showConnectionStatus(String text, String colorHex) {
        connectionStatusText.setText(text);
        connectionBar.setBackgroundColor(android.graphics.Color.parseColor(colorHex));
        connectionBar.setVisibility(View.VISIBLE);
    }

    private void hideConnectionBarAfterDelay(long delayMs) {
        webView.postDelayed(() -> {
            connectionBar.setVisibility(View.GONE);
        }, delayMs);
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