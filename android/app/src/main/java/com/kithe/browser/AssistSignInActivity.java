package com.kithe.browser;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

// Google sign-in for the Bolide Assistant's answers. Shows only Google's sign-in page (no address bar, nothing else) in the
// same private browser data the assistant engine uses, and closes itself as soon as sign-in is done.
public class AssistSignInActivity extends Activity {
    private static boolean suffixSet;
    private WebView web;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!suffixSet) {
            suffixSet = true;
            try { WebView.setDataDirectorySuffix("assist"); } catch (Exception ignored) { }
        }
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.parseColor("#080C1E")));
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSupportMultipleWindows(false);
        s.setAllowFileAccess(false);
        s.setUserAgentString(AssistEngineService.UA);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setDownloadListener((u, ua, cd, mime, len) -> { });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                String h = u.getHost() == null ? "" : u.getHost();
                return !("https".equals(u.getScheme()) && (h.equals("accounts.google.com") || h.endsWith(".google.com") || h.equals("google.com")));
            }
            @Override public void onPageFinished(WebView v, String url) {
                Uri u = Uri.parse(url);
                String h = u.getHost() == null ? "" : u.getHost();
                if (h.equals("accounts.google.com")) return;
                String c = CookieManager.getInstance().getCookie("https://www.google.com");
                if (c != null && (c.contains("SID=") || c.contains("__Secure-1PSID="))) done();
            }
        });
        setContentView(web);
        web.loadUrl("https://accounts.google.com/ServiceLogin?hl=en&continue=https://www.google.com/");
    }

    private void done() {
        CookieManager.getInstance().flush();
        getSharedPreferences("assist", MODE_PRIVATE).edit().putBoolean("signed_in", true).apply();
        setResult(RESULT_OK);
        finish();
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack(); else { setResult(RESULT_CANCELED); finish(); }
    }

    @Override protected void onDestroy() {
        if (web != null) { web.destroy(); web = null; }
        super.onDestroy();
    }
}
