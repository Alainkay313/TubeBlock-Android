package com.tubeblock.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import java.util.concurrent.atomic.AtomicBoolean;

/** Run on a disposable, offline emulator. No account or remote media required. */
public final class BrowserInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            ConnectivityManager network = getTargetContext().getSystemService(ConnectivityManager.class);
            long disconnectBy = SystemClock.elapsedRealtime() + 20000;
            while (network.getActiveNetwork() != null && SystemClock.elapsedRealtime() < disconnectBy) {
                SystemClock.sleep(200);
            }
            if (network.getActiveNetwork() != null) throw new AssertionError("Emulator is still connected");
            Intent intent = new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Activity activity = startActivitySync(intent);
            AtomicBoolean ready = new AtomicBoolean();
            long deadline = SystemClock.elapsedRealtime() + 30000;
            while (!ready.get() && SystemClock.elapsedRealtime() < deadline) {
                runOnMainSync(() -> ready.set(activity.findViewById(R.id.offline_panel).isShown()));
                if (!ready.get()) SystemClock.sleep(200);
            }
            if (!ready.get()) throw new AssertionError("Offline panel did not appear");
            // Report assertions to the test process without crashing the UI thread.
            StringBuilder errors = new StringBuilder();
            runOnMainSync(() -> {
                WebView web = activity.findViewById(R.id.web_view);
                WebSettings settings = web.getSettings();
                if (settings.getAllowFileAccess() || settings.getAllowContentAccess()
                        || CookieManager.getInstance().acceptThirdPartyCookies(web)) {
                    errors.append("Unexpected WebView permissions. ");
                }
                View downloads = activity.findViewById(R.id.offline_downloads);
                View retry = activity.findViewById(R.id.offline_retry);
                if (!downloads.isShown() || !retry.isShown() || !downloads.hasOnClickListeners()
                        || !retry.hasOnClickListeners()) errors.append("Missing offline controls. ");
                View panel = activity.findViewById(R.id.tools_panel);
                activity.findViewById(R.id.tools_button).performClick();
                if (!panel.isShown()) errors.append("Tools did not open. ");
                activity.findViewById(R.id.tools_close).performClick();
                if (panel.isShown()) errors.append("Tools did not close. ");
                activity.finish();
            });
            if (errors.length() != 0) throw new AssertionError(errors.toString());
            result.putString("stream", "PASS: Offline controls, browser settings and floating tools");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("stream", "FAIL: " + failure);
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
