package vn.local.tubepocket.ui;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import vn.local.tubepocket.TubePocketApp;
import vn.local.tubepocket.auth.YouTubeCookieAuth;

public final class YouTubeWebSignInActivity extends AppCompatActivity {
    private static final String SIGN_IN_URL =
            "https://accounts.google.com/ServiceLogin?service=youtube&uilel=3&passive=true"
                    + "&continue=https%3A%2F%2Fm.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue"
                    + "%26app%3Dm%26hl%3Den%26next%3Dhttps%253A%252F%252Fm.youtube.com%252F";
    private static final String[] YOUTUBE_COOKIE_ORIGINS = new String[]{
            "https://www.youtube.com",
            "https://m.youtube.com",
            "https://youtube.com"
    };

    private ProgressBar progressBar;
    @Nullable private WebView webView;
    private boolean completed;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat insetsController =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (insetsController != null) {
            insetsController.setAppearanceLightStatusBars(false);
            insetsController.setAppearanceLightNavigationBars(false);
        }

        float density = getResources().getDisplayMetrics().density;
        int dp12 = Math.round(12 * density);
        int dp8 = Math.round(8 * density);
        int dp56 = Math.round(56 * density);
        int dp3 = Math.max(2, Math.round(3 * density));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0E1015"));
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#141720"));
        topBar.setPadding(dp12, 0, dp12, 0);
        topBar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp56));

        TextView btnClose = new TextView(this);
        btnClose.setText("×");
        btnClose.setTextColor(Color.parseColor("#F3F4F6"));
        btnClose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        btnClose.setGravity(Gravity.CENTER);
        btnClose.setPadding(dp8, dp8, dp8, dp8);
        btnClose.setOnClickListener(v -> finish());
        topBar.addView(btnClose);

        TextView title = new TextView(this);
        title.setText("YouTube Browser Sign-In");
        title.setTextColor(Color.parseColor("#F9FAFB"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(title, titleParams);

        TextView btnDone = new TextView(this);
        btnDone.setText("Done");
        btnDone.setTextColor(Color.parseColor("#EF4444"));
        btnDone.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        btnDone.setTypeface(null, Typeface.BOLD);
        btnDone.setGravity(Gravity.CENTER);
        btnDone.setPadding(dp12, dp8, dp8, dp8);
        btnDone.setOnClickListener(v ->
                tryCaptureCookies(webView != null ? webView.getUrl() : null, true));
        topBar.addView(btnDone);

        root.addView(topBar);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#EF4444")));
        progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#1F2430")));
        progressBar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp3));
        root.addView(progressBar);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0E1015"));
        root.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            return insets;
        });

        setContentView(root);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setSupportMultipleWindows(false);
        String ua = ws.getUserAgentString();
        if (ua != null) {
            String cleanedUa = ua.replace("; wv", "")
                    .replace("Version/4.0 ", "")
                    .replaceAll("\\s{2,}", " ")
                    .trim();
            ws.setUserAgentString(cleanedUa);
        }

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progressBar == null) return;
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (progressBar != null) {
                    progressBar.setVisibility(View.GONE);
                }
                tryCaptureCookies(url, false);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                tryCaptureCookies(url, false);
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    finish();
                }
            }
        });

        cm.removeAllCookies(ignored -> {
            cm.flush();
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && webView != null) {
                    webView.loadUrl(SIGN_IN_URL);
                }
            });
        });
    }

    private void tryCaptureCookies(@Nullable String url, boolean userInitiated) {
        if (completed) return;
        if (!userInitiated) {
            if (url == null || url.isEmpty()) return;
            Uri parsedUri = Uri.parse(url);
            String host = parsedUri.getHost() != null
                    ? parsedUri.getHost().toLowerCase(Locale.ROOT) : "";
            boolean isYouTubeHost = host.equals("youtube.com") || host.endsWith(".youtube.com");
            if (!isYouTubeHost || url.contains("accounts.google.com") || url.contains("ServiceLogin")) {
                return;
            }
        }

        CookieManager cm = CookieManager.getInstance();
        cm.flush();
        Map<String, String> mergedCookies = new LinkedHashMap<>();
        for (String origin : YOUTUBE_COOKIE_ORIGINS) {
            String raw = cm.getCookie(origin);
            if (raw == null || raw.trim().isEmpty()) continue;
            for (String part : raw.split(";")) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String name = part.substring(0, eq).trim();
                String value = part.substring(eq + 1).trim();
                if (!name.isEmpty() && !value.isEmpty()) {
                    mergedCookies.put(name, value);
                }
            }
        }

        if (mergedCookies.isEmpty()) {
            if (userInitiated) {
                Toast.makeText(this, "Finish signing in to YouTube first, then tap Done.",
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }

        StringBuilder header = new StringBuilder();
        for (Map.Entry<String, String> entry : mergedCookies.entrySet()) {
            if (header.length() > 0) header.append("; ");
            header.append(entry.getKey()).append('=').append(entry.getValue());
        }

        try {
            YouTubeCookieAuth.ParsedCookies parsed =
                    YouTubeCookieAuth.parseInput(header.toString());
            ((TubePocketApp) getApplication()).getOAuthStore()
                    .saveCookieSession(parsed.cookieHeader, parsed.sapisid);
            completed = true;
            setResult(RESULT_OK);
            Toast.makeText(this, "Signed in to YouTube!", Toast.LENGTH_SHORT).show();
            finish();
        } catch (IllegalArgumentException e) {
            if (userInitiated) {
                Toast.makeText(this, "Finish signing in to YouTube first, then tap Done.",
                        Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            ViewParent parent = webView.getParent();
            if (parent instanceof ViewGroup) {
                ((ViewGroup) parent).removeView(webView);
            }
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(new WebViewClient());
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
