package com.tubeblock.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.graphics.Insets;
import android.util.Rational;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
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
import android.widget.ProgressBar;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {
    private static final String HOME_URL = "https://m.youtube.com/";

    private static final Set<String> BLOCKED_HOSTS = new HashSet<>(Arrays.asList(
            "doubleclick.net",
            "googleadservices.com",
            "googlesyndication.com",
            "adservice.google.com",
            "adservice.google.co.uk",
            "ads.youtube.com"
    ));

    private WebView webView;
    private EditText addressBar;
    private ProgressBar progressBar;
    private ToolsPanel tools;
    private DownloadController downloads;
    private AudioController audio;
    private FrameLayout fullscreenContainer;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private String filterScript = "";
    private AlertDialog externalPrompt;
    private View offlinePanel;
    private String retryUrl;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        webView = findViewById(R.id.web_view);
        addressBar = findViewById(R.id.address_bar);
        progressBar = findViewById(R.id.progress_bar);
        offlinePanel = findViewById(R.id.offline_panel);
        fullscreenContainer = findViewById(R.id.fullscreen_container);

        // Android 15 enforces edge-to-edge: keep buttons above system bars and the keyboard.
        if (Build.VERSION.SDK_INT >= 30) {
            View root = findViewById(R.id.root);
            root.setOnApplyWindowInsetsListener((view, windowInsets) -> {
                Insets insets = windowInsets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
                return windowInsets;
            });
            root.requestApplyInsets();
        }

        filterScript = readAsset("filter.js");
        configureWebView();
        tools = new ToolsPanel(this, this::refreshNavigation);
        configureControls();
        audio = new AudioController(this, webView, readAsset("playback.js"), tools::close);
        downloads = new DownloadController(this, webView, audio, tools::close);
        findViewById(R.id.offline_retry).setOnClickListener(view -> retryPage());
        findViewById(R.id.offline_downloads).setOnClickListener(view -> downloads.showDownloads());
        findViewById(R.id.audio_controls_button).setOnClickListener(view -> audio.showControls());
        downloads.restore(savedInstanceState);

        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            if (!loadIncomingIntent(getIntent())) openPage(HOME_URL);
        }
        downloads.handleIntent(getIntent());
        audio.handleIntent(getIntent());
    }

    private void openPage(String url) {
        ConnectivityManager connectivity = getSystemService(ConnectivityManager.class);
        if (connectivity != null && connectivity.getActiveNetwork() == null) {
            showUnavailable(url);
            return;
        }
        webView.loadUrl(url);
    }

    private void showUnavailable(String url) {
        retryUrl = url;
        if (!addressBar.hasFocus()) addressBar.setText(url);
        progressBar.setVisibility(View.GONE);
        webView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        offlinePanel.setVisibility(View.VISIBLE);
    }

    private void retryPage() {
        audio.navigating();
        if (retryUrl != null) openPage(retryUrl);
        else webView.reload();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setSupportMultipleWindows(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSafeBrowsingEnabled(true);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, false);

        webView.setBackgroundColor(Color.BLACK);
        webView.setWebViewClient(new TubeBlockWebViewClient());
        webView.setWebChromeClient(new TubeBlockChromeClient());
    }

    private void configureControls() {
        View backButton = findViewById(R.id.back_button);
        View forwardButton = findViewById(R.id.forward_button);
        View homeButton = findViewById(R.id.home_button);
        View refreshButton = findViewById(R.id.refresh_button);
        Button pipButton = findViewById(R.id.pip_button);

        backButton.setOnClickListener(v -> {
            tools.close();
            if (webView.canGoBack()) { audio.navigating(); webView.goBack(); }
        });
        forwardButton.setOnClickListener(v -> {
            tools.close();
            if (webView.canGoForward()) { audio.navigating(); webView.goForward(); }
        });
        homeButton.setOnClickListener(v -> { tools.close(); audio.navigating(); openPage(HOME_URL); });
        refreshButton.setOnClickListener(v -> { tools.close(); retryPage(); });
        pipButton.setOnClickListener(v -> { tools.close(); enterVideoPictureInPicture(); });
        findViewById(R.id.address_go).setOnClickListener(v -> navigateFromAddressBar());

        addressBar.setOnEditorActionListener((v, actionId, event) -> {
            boolean goPressed = actionId == EditorInfo.IME_ACTION_GO;
            boolean enterPressed = event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (goPressed || enterPressed) {
                navigateFromAddressBar();
                return true;
            }
            return false;
        });
    }

    private void refreshNavigation() {
        View back = findViewById(R.id.back_button), forward = findViewById(R.id.forward_button);
        back.setEnabled(webView.canGoBack()); forward.setEnabled(webView.canGoForward());
        back.setAlpha(back.isEnabled() ? 1f : .35f); forward.setAlpha(forward.isEnabled() ? 1f : .35f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        if (downloads != null) downloads.resume();
        if (audio != null) audio.resume();
    }

    @Override
    protected void onPause() {
        if (tools != null) tools.close();
        if (downloads != null) downloads.pause();
        if (audio != null) audio.pause();
        super.onPause();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (downloads != null) downloads.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onStop() {
        // The native service owns background audio; only the WebView pauses here.
        if (audio != null) audio.stopped();
        super.onStop();
    }

    private void navigateFromAddressBar() {
        String input = addressBar.getText().toString().trim();
        if (input.isEmpty()) return;
        tools.close();

        String scheme = Uri.parse(input).getScheme();
        String url;
        if (scheme != null) {
            url = input;
        } else if (input.contains(".") && !input.contains(" ")) {
            url = "https://" + input;
        } else {
            url = "https://m.youtube.com/results?search_query=" + Uri.encode(input);
        }
        if (BrowserPolicy.inBrowser(url)) {
            audio.navigating();
            openPage(url);
        } else if (BrowserPolicy.offerExternal(url, true, true, false)) {
            confirmExternal(url);
        } else {
            Toast.makeText(this, R.string.invalid_link, Toast.LENGTH_SHORT).show();
        }
        addressBar.clearFocus();
    }

    private boolean loadIncomingIntent(Intent intent) {
        Uri data = intent == null ? null : intent.getData();
        if (data != null && Intent.ACTION_VIEW.equals(intent.getAction())
                && BrowserPolicy.youtubePage(data.toString())) {
            audio.navigating();
            openPage(data.toString());
            return true;
        }
        return false;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (tools != null) tools.close();
        setIntent(intent);
        if (intent != null && intent.getData() != null) loadIncomingIntent(intent);
        if (downloads != null) downloads.handleIntent(intent);
        if (audio != null) audio.handleIntent(intent);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        webView.saveState(outState);
        if (downloads != null) downloads.save(outState);
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onBackPressed() {
        if (tools != null && tools.isOpen()) {
            tools.close();
        } else if (customView != null) {
            hideCustomView();
        } else if (webView.canGoBack()) {
            audio.navigating();
            webView.goBack();
        } else {
            audio.beforeExit(() -> super.onBackPressed());
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode,
                                               Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (tools != null) tools.setAvailable(!isInPictureInPictureMode && customView == null);
        if (isInPictureInPictureMode) findViewById(R.id.download_status).setVisibility(View.GONE);
        progressBar.setVisibility(View.GONE);
        if (audio != null) audio.pipChanged(isInPictureInPictureMode);
    }

    @Override
    protected void onDestroy() {
        if (externalPrompt != null) externalPrompt.dismiss();
        hideCustomView();
        if (tools != null) tools.destroy();
        if (downloads != null) downloads.destroy();
        if (audio != null) audio.destroy();
        if (webView != null) {
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            if (webView.getParent() instanceof ViewGroup) ((ViewGroup) webView.getParent()).removeView(webView);
            webView.destroy();
        }
        super.onDestroy();
    }

    private void enterVideoPictureInPicture() {
        if (PlaybackStore.current.active) {
            audio.showControls();
            Toast.makeText(this, R.string.audio_pip_hint, Toast.LENGTH_LONG).show();
            return;
        }
        String url = webView.getUrl();
        if (!BrowserPolicy.youtubePage(url) || YouTubeLinks.canonicalVideoUrl(url) == null
                || offlinePanel.getVisibility() == View.VISIBLE) {
            Toast.makeText(this, R.string.no_video_for_pip, Toast.LENGTH_SHORT).show();
            return;
        }

        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(this, R.string.pip_not_supported, Toast.LENGTH_SHORT).show();
            return;
        }

        PictureInPictureParams params = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(16, 9))
                .build();
        try {
            audio.enteringPip();
            if (!enterPictureInPictureMode(params)) {
                audio.pipChanged(false);
                Toast.makeText(this, R.string.pip_not_supported, Toast.LENGTH_SHORT).show();
            }
        } catch (IllegalStateException ignored) {
            audio.pipChanged(false);
            Toast.makeText(this, R.string.pip_not_supported, Toast.LENGTH_SHORT).show();
        }
    }

    private boolean shouldBlock(Uri uri) {
        if (uri == null) return false;
        String host = uri.getHost();
        String path = uri.getPath();
        if (host == null) return false;

        String normalizedHost = host.toLowerCase(Locale.ROOT);
        for (String blocked : BLOCKED_HOSTS) {
            if (normalizedHost.equals(blocked) || normalizedHost.endsWith("." + blocked)) {
                return true;
            }
        }

        boolean youtubeHost = normalizedHost.equals("youtube.com")
                || normalizedHost.endsWith(".youtube.com");
        if (youtubeHost && path != null) {
            return path.startsWith("/api/stats/ads")
                    || path.startsWith("/pagead/")
                    || path.startsWith("/ptracking")
                    || path.startsWith("/get_midroll_info");
        }
        return false;
    }

    private WebResourceResponse emptyResponse() {
        return new WebResourceResponse(
                "text/plain",
                "utf-8",
                new ByteArrayInputStream(new byte[0])
        );
    }

    private void confirmExternal(String url) {
        if (isFinishing() || isDestroyed() || isInPictureInPictureMode()
                || externalPrompt != null && externalPrompt.isShowing()) return;
        externalPrompt = new AlertDialog.Builder(this)
                .setTitle(R.string.external_title)
                .setMessage(getString(R.string.external_message, BrowserPolicy.httpsHost(url)))
                .setPositiveButton(R.string.external_open, (dialog, which) ->
                        openExternal(Uri.parse(url).normalizeScheme()))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void openExternal(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException | SecurityException ignored) {
            Toast.makeText(this, R.string.external_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    private String readAsset(String fileName) {
        try (InputStream input = getAssets().open(fileName);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        } catch (IOException ignored) {
            return "";
        }
    }

    private void showCustomView(View view, WebChromeClient.CustomViewCallback callback) {
        if (customView != null) {
            callback.onCustomViewHidden();
            return;
        }

        customView = view;
        if (tools != null) tools.setAvailable(false);
        customViewCallback = callback;
        fullscreenContainer.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        fullscreenContainer.setVisibility(View.VISIBLE);
        findViewById(R.id.browser_container).setVisibility(View.GONE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
    }

    private void hideCustomView() {
        if (customView == null) return;

        fullscreenContainer.removeView(customView);
        fullscreenContainer.setVisibility(View.GONE);
        findViewById(R.id.browser_container).setVisibility(View.VISIBLE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

        customView = null;
        if (tools != null) tools.setAvailable(!isInPictureInPictureMode());
        if (customViewCallback != null) customViewCallback.onCustomViewHidden();
        customViewCallback = null;
    }

    private class TubeBlockWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String url = uri.toString();
            if (!request.isForMainFrame()) return !"https".equalsIgnoreCase(uri.getScheme());
            if (!BrowserPolicy.inBrowser(url)) {
                if (BrowserPolicy.offerExternal(url, true, request.hasGesture(), request.isRedirect())) {
                    confirmExternal(url);
                }
                return true;
            }
            if (request.hasGesture() && !request.isRedirect()) audio.navigating();
            return false;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            if (request.isForMainFrame() && !BrowserPolicy.inBrowser(request.getUrl().toString())) {
                return emptyResponse();
            }
            return shouldBlock(request.getUrl()) ? emptyResponse() : null;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            if (!BrowserPolicy.inBrowser(url)) {
                view.stopLoading();
                Toast.makeText(MainActivity.this, R.string.invalid_link, Toast.LENGTH_SHORT).show();
                return;
            }
            retryUrl = null;
            offlinePanel.setVisibility(View.GONE);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            if (!addressBar.hasFocus()) addressBar.setText(url);
            refreshNavigation();
            progressBar.setVisibility(View.VISIBLE);
            if (audio != null) audio.pageStarted();
        }

        @Override public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            // YouTube often changes videos without a full page load.
            if (!addressBar.hasFocus() && BrowserPolicy.inBrowser(url)) addressBar.setText(url);
            refreshNavigation();
        }

        @Override public void onPageCommitVisible(WebView view, String url) {
            if (audio != null) audio.pageReady();
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (!BrowserPolicy.inBrowser(url)) return;
            if (!addressBar.hasFocus()) addressBar.setText(url);
            refreshNavigation();
            if (!filterScript.isEmpty() && BrowserPolicy.youtubePage(view.getUrl())) {
                view.evaluateJavascript(filterScript, null);
            }
            if (audio != null) audio.pageReady();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame() && BrowserPolicy.inBrowser(request.getUrl().toString())) {
                showUnavailable(request.getUrl().toString());
            }
        }

    }

    private class TubeBlockChromeClient extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            progressBar.setProgress(newProgress);
            progressBar.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            showCustomView(view, callback);
        }

        @Override
        public void onHideCustomView() {
            hideCustomView();
        }
    }
}
