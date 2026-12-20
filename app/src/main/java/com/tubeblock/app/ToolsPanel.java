package com.tubeblock.app;

import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;

/** In-app floating tools; never a system overlay and never an owner of media playback. */
final class ToolsPanel {
    private final Activity activity;
    private final View root, layer, panel, browser;
    private final ImageButton button;
    private final EditText address;
    private final Runnable refreshNavigation;
    private boolean available = true;

    ToolsPanel(Activity activity, Runnable refreshNavigation) {
        this.activity = activity;
        this.refreshNavigation = refreshNavigation;
        root = activity.findViewById(R.id.root);
        layer = activity.findViewById(R.id.tools_layer);
        panel = activity.findViewById(R.id.tools_panel);
        panel.setClipToOutline(true);
        browser = activity.findViewById(R.id.browser_container);
        button = activity.findViewById(R.id.tools_button);
        address = activity.findViewById(R.id.address_bar);
        button.setTooltipText(activity.getString(R.string.tools_open));
        button.setOnClickListener(view -> { if (isOpen()) close(); else open(); });
        layer.setOnClickListener(view -> close());
        activity.findViewById(R.id.tools_close).setOnClickListener(view -> close());
        layer.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> resize());
        if (Build.VERSION.SDK_INT >= 28) panel.setAccessibilityPaneTitle(activity.getString(R.string.tools_title));
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
    private void resize() {
        int width = root.getWidth() - root.getPaddingLeft() - root.getPaddingRight();
        int height = root.getHeight() - root.getPaddingTop() - root.getPaddingBottom();
        if (width <= 0 || height <= 0) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        // A short landscape/keyboard viewport needs the space normally reserved for the bubble.
        boolean compact = height < dp(320);
        int bottomMargin = dp(compact ? 8 : 84);
        int panelWidth = Math.max(1, Math.min(dp(360), width - dp(32)));
        int panelHeight = Math.max(1, Math.min(dp(600), height - bottomMargin - dp(16)));
        if (params.width != panelWidth || params.height != panelHeight || params.bottomMargin != bottomMargin) {
            params.width = panelWidth;
            params.height = panelHeight;
            params.bottomMargin = bottomMargin;
            panel.setLayoutParams(params);
        }
        button.setVisibility(available && !(compact && isOpen()) ? View.VISIBLE : View.GONE);
    }
    boolean isOpen() { return layer.getVisibility() == View.VISIBLE; }
    private void open() {
        if (!available || isOpen()) return;
        refreshNavigation.run();
        resize();
        panel.animate().cancel();
        panel.setAlpha(0f);
        panel.setTranslationY(dp(12));
        layer.setVisibility(View.VISIBLE);
        resize();
        browser.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        activity.findViewById(R.id.tools_heading).requestFocus();
        button.setImageResource(R.drawable.ic_tools_close);
        button.setContentDescription(activity.getString(R.string.tools_close));
        button.setTooltipText(activity.getString(R.string.tools_close));
        panel.animate().alpha(1f).translationY(0f).setDuration(160).start();
    }
    void close() {
        if (!isOpen()) return;
        if (address.hasFocus()) {
            activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(address.getWindowToken(), 0);
            address.clearFocus();
        }
        panel.animate().cancel();
        layer.setVisibility(View.GONE);
        button.setVisibility(available ? View.VISIBLE : View.GONE);
        browser.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        button.setImageResource(R.drawable.ic_tools_tools);
        button.setContentDescription(activity.getString(R.string.tools_open));
        button.setTooltipText(activity.getString(R.string.tools_open));
    }
    void setAvailable(boolean value) {
        available = value;
        if (!value) close();
        button.setVisibility(value ? View.VISIBLE : View.GONE);
    }
    void destroy() { close(); panel.animate().cancel(); }
}
