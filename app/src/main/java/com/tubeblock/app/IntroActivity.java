package com.tubeblock.app;

import android.annotation.SuppressLint;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Local launch artwork is isolated from the YouTube browser and any playback service. */
public final class IntroActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView intro;
    private boolean resumed, ready, navigating;
    private long remaining = 2000, resumedAt;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!resumed || navigating) return;
            // A native skip button and visible-time fallback still work if the HTML fails.
            if (ready || SystemClock.elapsedRealtime() - resumedAt >= remaining) { enterApp(); return; }
            if (intro != null) intro.evaluateJavascript("window.__tubeIntroDone === true", value -> {
                if ("true".equals(value)) requestEntry();
            });
            handler.postDelayed(this, 100);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent = getIntent();
        if (!isTaskRoot() && Intent.ACTION_MAIN.equals(intent.getAction())
                && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) { finish(); return; }
        // Notification/deep-link intents continue to target MainActivity directly.
        // Reopening ongoing media must never hide the controls behind the introduction.
        if (state != null || PlaybackStore.current.active || DownloadStore.active(this)
                || !ValueAnimator.areAnimatorsEnabled()) { ready = true; return; }
        try { createIntro(); }
        catch (RuntimeException | IOException unavailable) { ready = true; }
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::requestEntry);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void createIntro() throws IOException {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(9, 21, 46));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
            root.requestApplyInsets();
        }
        intro = new WebView(this);
        intro.setBackgroundColor(Color.rgb(9, 21, 46));
        WebSettings settings = intro.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setSupportMultipleWindows(false);
        intro.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) requestEntry();
            }
            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                destroyIntro();
                requestEntry();
                return true;
            }
        });
        root.addView(intro, new LinearLayout.LayoutParams(-1, 0, 1));
        Button skip = new Button(this, null, android.R.attr.borderlessButtonStyle);
        skip.setText(R.string.intro_enter);
        skip.setTextColor(Color.rgb(121, 223, 213));
        skip.setAllCaps(false);
        skip.setMinHeight((int) (48 * getResources().getDisplayMetrics().density));
        skip.setOnClickListener(view -> requestEntry());
        root.addView(skip, new LinearLayout.LayoutParams(-1, -2));
        String html = readAsset("intro.html");
        String hook = readAsset("intro.js");
        html = html.replace("</body>", "<script>" + hook + "</script></body>");
        // All graphics are inline, with no network, local file access or JavaScript bridge.
        intro.loadDataWithBaseURL("https://intro.tubeblock.invalid/", html, "text/html", "UTF-8", null);
    }

    private String readAsset(String name) throws IOException {
        try (InputStream input = getAssets().open(name); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }
    private void requestEntry() { ready = true; if (resumed) enterApp(); }
    private void enterApp() {
        if (navigating || isFinishing()) return;
        navigating = true;
        handler.removeCallbacksAndMessages(null);
        destroyIntro();
        startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        resumedAt = SystemClock.elapsedRealtime();
        if (ready) { enterApp(); return; }
        if (intro != null) intro.onResume();
        handler.removeCallbacks(poll);
        handler.post(poll);
    }
    @Override protected void onPause() {
        remaining = Math.max(0, remaining - (SystemClock.elapsedRealtime() - resumedAt));
        resumed = false;
        handler.removeCallbacksAndMessages(null);
        if (intro != null) intro.onPause();
        super.onPause();
    }
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { requestEntry(); }
    private void destroyIntro() {
        WebView old = intro;
        intro = null;
        if (old == null) return;
        if (old.getParent() instanceof ViewGroup) ((ViewGroup) old.getParent()).removeView(old);
        old.destroy();
    }
    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        destroyIntro();
        super.onDestroy();
    }
}
