package shop.stillambitious.tracky;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.webkit.HttpAuthHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Tracky — Etsy Store Tracker. Thin WebView wrapper over the hosted tracker
 * page (https://track.stillambitious.shop/).
 *
 * - Credentials come from SharedPreferences (seeded at build time from
 *   AuthConfig, never committed to git). If the server ever rotates its
 *   password and returns 401, a login dialog pops up instead of looping.
 * - Requests to data.json are intercepted with an explicit Authorization
 *   header and no-cache headers so Refresh always fetches fresh data while
 *   keeping a local disk copy for offline fallback.
 * - Offers a 1-tap "Pin icon to Home Screen" banner via ShortcutManager so
 *   sideloaded installs are immediately visible on the home screen.
 */
public class MainActivity extends Activity {

    private static final String HOME = "https://track.stillambitious.shop/";
    private static final String HOST = "track.stillambitious.shop";
    private static final String PREFS = "tracky_prefs";
    private static final String KEY_USER = "auth_user";
    private static final String KEY_PASS = "auth_pass";
    private static final String KEY_PIN_DISMISSED = "pin_banner_dismissed";
    private static final String SHORTCUT_ID = "tracky_home_shortcut";

    private WebView webView;
    private ProgressBar progress;
    private TextView loadingText;
    private LinearLayout pinBanner;
    private boolean errorShown = false;
    private int authAttempts = 0;
    private boolean authDialogOpen = false;

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private String getAuthUser() {
        String u = prefs().getString(KEY_USER, null);
        return (u != null && !u.isEmpty()) ? u : AuthConfig.USER;
    }

    private String getAuthPass() {
        String p = prefs().getString(KEY_PASS, null);
        return (p != null && !p.isEmpty()) ? p : AuthConfig.PASS;
    }

    private String basicAuthHeader() {
        String raw = getAuthUser() + ":" + getAuthPass();
        String b64 = Base64.encodeToString(raw.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        return "Basic " + b64;
    }

    private boolean isOnline() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return true;
        Network net = cm.getActiveNetwork();
        if (net == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(net);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private void syncCacheMode() {
        if (webView == null) return;
        webView.getSettings().setCacheMode(
                isOnline() ? WebSettings.LOAD_DEFAULT : WebSettings.LOAD_CACHE_ELSE_NETWORK
        );
    }

    private void loadHomeWithAuth() {
        syncCacheMode();
        authAttempts = 0;
        Map<String, String> headers = new HashMap<>();
        String user = getAuthUser();
        String pass = getAuthPass();
        if (!user.isEmpty() && !pass.isEmpty()) {
            headers.put("Authorization", basicAuthHeader());
        }
        headers.put("Cache-Control", "no-cache");
        webView.loadUrl(HOME, headers);
    }

    private void showLoginDialog(final HttpAuthHandler pendingHandler) {
        if (authDialogOpen) {
            if (pendingHandler != null) pendingHandler.cancel();
            return;
        }
        authDialogOpen = true;
        runOnUiThread(() -> {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            int pad = (int) (20 * getResources().getDisplayMetrics().density);
            box.setPadding(pad, pad / 2, pad, 0);

            EditText userInput = new EditText(this);
            userInput.setHint("Username");
            userInput.setSingleLine(true);
            userInput.setText(getAuthUser());
            box.addView(userInput);

            EditText passInput = new EditText(this);
            passInput.setHint("Password");
            passInput.setSingleLine(true);
            passInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            box.addView(passInput);

            new AlertDialog.Builder(this)
                    .setTitle("Tracker Login")
                    .setMessage("Enter login for track.stillambitious.shop")
                    .setView(box)
                    .setCancelable(false)
                    .setPositiveButton("Save & Open", (d, w) -> {
                        String u = userInput.getText().toString().trim();
                        String p = passInput.getText().toString();
                        prefs().edit().putString(KEY_USER, u).putString(KEY_PASS, p).apply();
                        authDialogOpen = false;
                        authAttempts = 0;
                        if (pendingHandler != null) {
                            pendingHandler.proceed(u, p);
                        } else {
                            loadHomeWithAuth();
                        }
                    })
                    .setNegativeButton("Cancel", (d, w) -> {
                        authDialogOpen = false;
                        if (pendingHandler != null) pendingHandler.cancel();
                    })
                    .show();
        });
    }

    private WebResourceResponse fetchDataJsonWithAuth(String urlStr) {
        File cacheFile = new File(getFilesDir(), "last_data.json");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Authorization", basicAuthHeader());
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code == 200) {
                byte[] bytes = readAllBytes(conn.getInputStream());
                writeFileQuietly(cacheFile, bytes);
                return jsonResponse(bytes);
            }
            if (code == 401) {
                showLoginDialog(null);
            }
        } catch (Exception ignored) {
            // Fall through to offline cache if available.
        } finally {
            if (conn != null) conn.disconnect();
        }
        if (cacheFile.exists()) {
            try {
                byte[] cached = readAllBytes(new FileInputStream(cacheFile));
                return jsonResponse(cached);
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static byte[] readAllBytes(InputStream in) throws Exception {
        try (InputStream s = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = s.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static void writeFileQuietly(File f, byte[] data) {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
        } catch (Exception ignored) {}
    }

    private static WebResourceResponse jsonResponse(byte[] bytes) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("Access-Control-Allow-Origin", "*");
        return new WebResourceResponse(
                "application/json",
                "utf-8",
                200,
                "OK",
                headers,
                new ByteArrayInputStream(bytes)
        );
    }

    private boolean isShortcutAlreadyPinned() {
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        if (sm == null) return true;
        for (ShortcutInfo info : sm.getPinnedShortcuts()) {
            if (SHORTCUT_ID.equals(info.getId())) return true;
        }
        return false;
    }

    private void maybeShowPinBanner(FrameLayout root) {
        if (prefs().getBoolean(KEY_PIN_DISMISSED, false)) return;
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported() || isShortcutAlreadyPinned()) return;

        float d = getResources().getDisplayMetrics().density;
        pinBanner = new LinearLayout(this);
        pinBanner.setOrientation(LinearLayout.HORIZONTAL);
        pinBanner.setGravity(Gravity.CENTER_VERTICAL);
        pinBanner.setBackgroundColor(Color.parseColor("#1D1A16"));
        int p = (int) (12 * d);
        pinBanner.setPadding(p, (int) (8 * d), p, (int) (8 * d));

        TextView msg = new TextView(this);
        msg.setText("Add app icon to Home screen?");
        msg.setTextColor(Color.parseColor("#F6F4EF"));
        msg.setTextSize(14);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pinBanner.addView(msg, mp);

        Button pinBtn = new Button(this);
        pinBtn.setText("Pin");
        pinBtn.setTextColor(Color.WHITE);
        pinBtn.setBackgroundColor(Color.parseColor("#B4552D"));
        pinBtn.setOnClickListener(v -> {
            Intent launch = new Intent(this, MainActivity.class);
            launch.setAction(Intent.ACTION_MAIN);
            ShortcutInfo shortcut = new ShortcutInfo.Builder(this, SHORTCUT_ID)
                    .setShortLabel("Etsy Tracker")
                    .setLongLabel("Etsy Store Tracker")
                    .setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                    .setIntent(launch)
                    .build();
            sm.requestPinShortcut(shortcut, null);
            prefs().edit().putBoolean(KEY_PIN_DISMISSED, true).apply();
            pinBanner.setVisibility(View.GONE);
            Toast.makeText(this, "Pinning Etsy Store Tracker to Home screen", Toast.LENGTH_SHORT).show();
        });
        pinBanner.addView(pinBtn);

        Button closeBtn = new Button(this);
        closeBtn.setText("✕");
        closeBtn.setTextColor(Color.parseColor("#A89F8D"));
        closeBtn.setBackgroundColor(Color.TRANSPARENT);
        closeBtn.setOnClickListener(v -> {
            prefs().edit().putBoolean(KEY_PIN_DISMISSED, true).apply();
            pinBanner.setVisibility(View.GONE);
        });
        pinBanner.addView(closeBtn);

        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.gravity = Gravity.BOTTOM;
        root.addView(pinBanner, bp);
    }

    @SuppressWarnings("deprecation")
    private void applySystemBarTheme(FrameLayout root) {
        boolean dark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int bg = dark ? Color.parseColor("#171512") : Color.parseColor("#f6f4ef");
        int fg = dark ? Color.parseColor("#f0ead9") : Color.parseColor("#1d1a16");
        root.setBackgroundColor(bg);
        if (loadingText != null) {
            loadingText.setTextColor(fg);
            loadingText.setBackgroundColor(bg);
        }
        Window w = getWindow();
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(bg);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(dark ? 0 : mask, mask);
            }
        } else {
            int flags = w.getDecorView().getSystemUiVisibility();
            if (dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            w.getDecorView().setSystemUiVisibility(flags);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setFitsSystemWindows(true);
        webView = new WebView(this);
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 10);
        pp.gravity = Gravity.TOP;
        root.addView(progress, pp);

        loadingText = new TextView(this);
        loadingText.setText("Etsy Store Tracker\nload ho raha hai…");
        loadingText.setTextSize(17);
        loadingText.setGravity(Gravity.CENTER);
        root.addView(loadingText, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        applySystemBarTheme(root);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        syncCacheMode();
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setTextZoom(100);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) {
                progress.setProgress(p);
                if (p >= 100) {
                    progress.setVisibility(View.GONE);
                    loadingText.setVisibility(View.GONE);
                }
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onReceivedHttpAuthRequest(WebView v, HttpAuthHandler h, String host, String realm) {
                if (!HOST.equals(host)) {
                    h.cancel();
                    return;
                }
                String u = getAuthUser();
                String p = getAuthPass();
                if (!u.isEmpty() && !p.isEmpty() && authAttempts < 1) {
                    authAttempts++;
                    h.proceed(u, p);
                } else {
                    showLoginDialog(h);
                }
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (u != null && HOST.equals(u.getHost()) && "/data.json".equals(u.getPath())) {
                    WebResourceResponse resp = fetchDataJsonWithAuth(u.toString());
                    if (resp != null) return resp;
                }
                return super.shouldInterceptRequest(v, req);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (u != null && HOST.equals(u.getHost())) {
                    syncCacheMode();
                    return false;
                }
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true;
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError e) {
                if (req.isForMainFrame() && !errorShown) {
                    errorShown = true;
                    v.loadUrl("file:///android_asset/error.html");
                }
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (url != null && url.contains("android_asset")) return;
                errorShown = false;
                authAttempts = 0;
            }
        });

        maybeShowPinBanner(root);
        setContentView(root);

        // Slow-load honesty: if still loading after 10s, say so.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (progress.getVisibility() == View.VISIBLE) {
                loadingText.setText("Etsy Store Tracker\nabhi bhi load ho raha hai…");
                loadingText.setVisibility(View.VISIBLE);
            }
        }, 10000);

        if (savedInstanceState == null) {
            loadHomeWithAuth();
        } else {
            webView.restoreState(savedInstanceState);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncCacheMode();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && webView.canGoBack()) {
            webView.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
