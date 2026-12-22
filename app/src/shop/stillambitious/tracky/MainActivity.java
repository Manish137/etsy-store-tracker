package shop.stillambitious.tracky;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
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
 * Back never traps, cached data is used when the network fails.
 */
public class MainActivity extends Activity {

    private static final String HOME = "https://track.stillambitious.shop/";
    private static final String HOST = "track.stillambitious.shop";
    private static final String AUTH_USER = "malik";
    private static final String AUTH_PASS = "YOUR_TRACKER_PASSWORD";

    private WebView webView;
    private ProgressBar progress;
    private TextView loadingText;
    private boolean errorShown = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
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

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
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
                if (u != null && HOST.equals(u.getHost())) return false;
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
        new Handler().postDelayed(() -> {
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
