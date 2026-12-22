package shop.stillambitious.tracky;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Tracky — Etsy Store Tracker. Thin WebView wrapper over the hosted tracker
 * page (https://track.stillambitious.shop/). The page sits behind HTTP basic
 * auth; the handler below answers it so the owner is never asked daily.
 * UXy rules honoured: never a blank white screen (name + loading line +
 * progress, slow-load note at 10s), external links open in the browser,
 * Back never traps, fresh data is loaded when online and cached data is used
 * only when offline.
 */
public class MainActivity extends Activity {

    private static final String HOME = "https://track.stillambitious.shop/";
    private static final String HOST = "track.stillambitious.shop";
    private static final String AUTH_USER = "malik";
    private static final String AUTH_PASS = "Gvit2hJ8K7a7ZdyT";

    private WebView webView;
    private ProgressBar progress;
    private TextView loadingText;
    private boolean errorShown = false;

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
                if (HOST.equals(host)) {
                    h.proceed(AUTH_USER, AUTH_PASS);
                } else {
                    h.cancel();
                }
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
            }
        });
        setContentView(root);

        // Slow-load honesty: if still loading after 10s, say so.
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (progress.getVisibility() == View.VISIBLE) {
                loadingText.setText("Etsy Store Tracker\nabhi bhi load ho raha hai…");
                loadingText.setVisibility(View.VISIBLE);
            }
        }, 10000);

        if (savedInstanceState == null) {
            webView.loadUrl(HOME);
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
