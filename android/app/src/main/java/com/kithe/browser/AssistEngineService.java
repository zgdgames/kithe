package com.kithe.browser;

import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.Map;

public class AssistEngineService extends Service {
    static final int MSG_ASK = 1;
    static final int MSG_RESULT = 2;
    static final int MSG_PARTIAL = 6;
    static final int MSG_CLOSE = 3;
    static final int MSG_WARM = 4;
    static final int MSG_SIGNOUT = 5;
    static final String UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";
    static final String AI_URL = "https://www.google.com/search?hl=en&udm=50";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Session> sessions = new HashMap<>();
    private WebView spare;
    private boolean spareLoaded;
    private static boolean suffixSet;

    private final Messenger messenger = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(Message m) {
            if (!trusted(m.sendingUid)) return;
            String sid = m.getData().getString("sid", "default");
            if (m.what == MSG_WARM) {
                warm();
            } else if (m.what == MSG_ASK && m.replyTo != null) {
                Session s = sessions.get(sid);
                if (m.getData().getBoolean("fresh") && s != null) { s.destroy(); sessions.remove(sid); s = null; }
                if (s == null || !s.alive()) { s = new Session(); sessions.put(sid, s); }
                s.ask(m.getData().getString("q", ""), m.getData().getString("shot"), m.getData().getString("mode", ""), m.getData().getString("model", ""), m.replyTo, m.arg1);
            } else if (m.what == MSG_SIGNOUT) {
                signOut();
            } else if (m.what == MSG_CLOSE) {
                Session s = sessions.remove(sid);
                if (s != null) s.destroy();
            }
        }
    });

    private boolean trusted(int uid) {
        String[] pk = getPackageManager().getPackagesForUid(uid);
        if (pk == null) return false;
        for (String p : pk) if (p.equals("com.subatomic.assistant") || p.equals("com.bolide.assistant") || p.equals("com.igx.assistant")) return true;
        return false;
    }

    @Override
    public IBinder onBind(Intent intent) {
        warm();
        return messenger.getBinder();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!suffixSet) {
            suffixSet = true;
            try { WebView.setDataDirectorySuffix("assist"); } catch (Exception ignored) { }
        }
        if (!signedIn(this)) {
            CookieManager.getInstance().removeAllCookies(null);
            WebStorage.getInstance().deleteAllData();
        }
    }

    static boolean signedIn(android.content.Context c) {
        return c.getSharedPreferences("assist", MODE_PRIVATE).getBoolean("signed_in", false);
    }

    private void signOut() {
        getSharedPreferences("assist", MODE_PRIVATE).edit().putBoolean("signed_in", false).apply();
        for (Session s : sessions.values()) s.destroy();
        sessions.clear();
        if (spare != null) { spare.destroy(); spare = null; }
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        WebStorage.getInstance().deleteAllData();
    }

    @Override
    public void onDestroy() {
        for (Session s : sessions.values()) s.destroy();
        sessions.clear();
        if (spare != null) { spare.destroy(); spare = null; }
        super.onDestroy();
    }

    static boolean googleHost(String h) {
        return h != null && (h.equals("google.com") || h.equals("www.google.com") || h.equals("consent.google.com"));
    }

    static boolean pageAllowed(Uri u) {
        if (u == null || !"https".equals(u.getScheme()) || !googleHost(u.getHost())) return false;
        String p = u.getPath() == null ? "" : u.getPath();
        if (u.getHost().equals("consent.google.com")) return true;
        return p.equals("/search") || p.startsWith("/async/") || p.startsWith("/complete/") || p.startsWith("/_/") || p.equals("/gen_204") || p.equals("/generate_204");
    }

    static boolean resourceAllowed(Uri u) {
        if (u == null) return false;
        String s = u.getScheme();
        if ("data".equals(s) || "blob".equals(s)) return true;
        if (!"https".equals(s)) return false;
        String h = u.getHost();
        if (h == null) return false;
        return h.equals("google.com") || h.endsWith(".google.com") || h.endsWith(".gstatic.com") || h.equals("gstatic.com")
            || h.endsWith(".googleapis.com") || h.endsWith(".googleusercontent.com") || h.endsWith(".ggpht.com");
    }

    private WebView build() {
        WebView w = new WebView(getApplicationContext());
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSaveFormData(false);
        s.setUserAgentString(UA);
        s.setBlockNetworkImage(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setGeolocationEnabled(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        w.setDownloadListener((url, ua, cd, mime, len) -> { });
        w.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onCreateWindow(WebView v, boolean d, boolean g, Message r) { return false; }
            @Override public boolean onShowFileChooser(WebView v, android.webkit.ValueCallback<Uri[]> cb, FileChooserParams p) { cb.onReceiveValue(null); return true; }
            @Override public void onPermissionRequest(android.webkit.PermissionRequest r) { r.deny(); }
            @Override public void onGeolocationPermissionsShowPrompt(String o, android.webkit.GeolocationPermissions.Callback c) { c.invoke(o, false, false); }
        });
        w.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !pageAllowed(r.getUrl());
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                boolean ok = r.isForMainFrame() ? pageAllowed(u) : resourceAllowed(u);
                if (ok) return null;
                return new WebResourceResponse("text/plain", "utf-8", 403, "Blocked", new HashMap<>(), new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (!signedIn(AssistEngineService.this)) v.evaluateJavascript(FAST_JS, null);
                if (v == spare) spareLoaded = true;
            }
        });
        float d = getResources().getDisplayMetrics().density;
        w.layout(0, 0, Math.round(412 * d), Math.round(915 * d));
        return w;
    }

    private void warm() {
        if (spare != null) return;
        spare = build();
        spareLoaded = false;
        spare.loadUrl(AI_URL);
    }

    private static final String FAST_JS =
        "(function(){var vis=function(x){return x.offsetParent!==null;};"
        + "function txt(x){return ((x.getAttribute('aria-label')||'')+' '+(x.innerText||'')).trim();}"
        + "var q='button,[role=button],[role=menuitem],[role=option],[role=radio],[role=menuitemradio]';"
        + "var els=[].slice.call(document.querySelectorAll(q)).filter(vis);"
        + "var fast=els.filter(function(x){return /^fast\\b/i.test(txt(x));})[0];"
        + "if(fast){fast.click();return 'fast';}"
        + "var picker=els.filter(function(x){return /(model|thinking|mode).*(pro|fast|thinking)|^(pro|thinking)$/i.test(txt(x));})[0];"
        + "if(picker){picker.click();setTimeout(function(){var o=[].slice.call(document.querySelectorAll(q)).filter(vis).filter(function(x){return /^fast\\b/i.test(txt(x));})[0];if(o)o.click();},250);return 'picker';}"
        + "return 'none';})()";

    // Opens the model picker (signed in only) and lists what it offers.
    private static final String PICKER_OPEN_JS =
        "(function(){var vis=function(x){return x.offsetParent!==null;};var b=[].slice.call(document.querySelectorAll('button,[role=button]')).filter(vis).filter(function(x){return /select a model|choose a model|model/i.test(x.getAttribute('aria-label')||'');})[0];if(!b)return 'none';b.click();return 'ok';})()";

    private static final String PICKER_LIST_JS =
        "(function(){var vis=function(x){return x.offsetParent!==null;};return JSON.stringify([].slice.call(document.querySelectorAll('[role=menuitem],[role=menuitemradio],[role=option],[role=radio],[role=menu] button,[role=listbox] *[role]')).filter(vis).map(function(x,i){x.setAttribute('data-bpick',i);return {i:i,t:((x.getAttribute('aria-label')||'')+' '+(x.innerText||'')).replace(/\\s+/g,' ').trim()};}).filter(function(o){return o.t&&!/add files|upload|tools|image/i.test(o.t);}));})()";

    private static String pick(String mode, String model, org.json.JSONArray opts) {
        try {
            int n = opts.length();
            String[] t = new String[n];
            int[] idx = new int[n];
            for (int k = 0; k < n; k++) { t[k] = opts.getJSONObject(k).getString("t"); idx[k] = opts.getJSONObject(k).getInt("i"); }
            java.util.List<Integer> modes = new java.util.ArrayList<>(), models = new java.util.ArrayList<>();
            for (int k = 0; k < n; k++) (t[k].toLowerCase().matches(".*\\b(fast|thinking|think|smart|auto|reasoning)\\b.*") ? modes : models).add(k);
            final java.util.regex.Pattern low = java.util.regex.Pattern.compile("lite|mini|nano|flash|small|basic");
            final java.util.regex.Pattern high = java.util.regex.Pattern.compile("pro|ultra|max|large|advanced|deep");
            java.util.Comparator<Integer> byPower = (a, b) -> power(t[a], low, high) - power(t[b], low, high);
            java.util.Collections.sort(models, byPower);
            int mi = -1;
            for (int k : modes) {
                String x = t[k].toLowerCase();
                if ("fast".equals(mode) && x.matches(".*\\bfast\\b.*")) mi = k;
                if ("smart".equals(mode) && x.matches(".*\\b(thinking|think|smart|reasoning)\\b.*")) mi = k;
            }
            int di = -1;
            if (!models.isEmpty()) {
                if ("good".equals(model)) di = models.get(models.size() - 1);
                else if ("low".equals(model)) di = models.get(0);
                else if ("decent".equals(model)) di = models.get(models.size() / 2);
            }
            JSONObject r = new JSONObject();
            r.put("mode", mi < 0 ? -1 : idx[mi]);
            r.put("model", di < 0 ? -1 : idx[di]);
            return r.toString();
        } catch (Exception e) { return "{}"; }
    }

    private static int power(String s, java.util.regex.Pattern low, java.util.regex.Pattern high) {
        String x = s.toLowerCase();
        int p = 0;
        if (high.matcher(x).find()) p += 2;
        if (low.matcher(x).find()) p -= 2;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(x);
        if (m.find()) { try { p = p * 10 + (int) Math.round(Double.parseDouble(m.group(1))); } catch (Exception ignored) { } }
        return p;
    }

    private static final String ATTACH_JS =
        "(function(b64){var inp=document.querySelector('input[type=file]');if(!inp)return 'noinput';"
        + "var bin=atob(b64),arr=new Uint8Array(bin.length);for(var i=0;i<bin.length;i++)arr[i]=bin.charCodeAt(i);"
        + "var f=new File([arr],'screen.jpg',{type:'image/jpeg'});var dt=new DataTransfer();dt.items.add(f);inp.files=dt.files;"
        + "inp.dispatchEvent(new Event('change',{bubbles:true}));inp.dispatchEvent(new Event('input',{bubbles:true}));return 'ok';})";

    private static final String LINES_JS =
        "(function(){(function(){var w=document.createTreeWalker(document.body,4),n,l=[];while((n=w.nextNode())){if(/^\\s*(\\[Highlight (start|end)\\]|\\uE000|\\uE001)\\s*$/i.test(n.nodeValue))l.push(n);}l.forEach(function(n){var c=/start|\\uE000/i.test(n.nodeValue)?'\\uE000':'\\uE001',p=n.parentElement;if(n.nodeValue!==c)n.nodeValue=c;while(p&&p.tagName!=='MARK'&&p.textContent.trim()===c){p.style.setProperty('display','inline','important');p.style.setProperty('position','static','important');p.style.setProperty('width','auto','important');p.style.setProperty('height','auto','important');p=p.parentElement;}});})();return JSON.stringify((document.body?document.body.innerText:'').replace(/\\[Highlight start\\]/gi,'\\uE000').replace(/\\[Highlight end\\]/gi,'\\uE001').split('\\n').map(function(x){return x.trim();}).filter(Boolean));})()";

    private static final String SEND_JS =
        "(function(q){var vis=function(x){return x.offsetParent!==null;};var ta=[].slice.call(document.querySelectorAll('textarea')).filter(vis)[0];"
        + "if(!ta){var c=[].slice.call(document.querySelectorAll('[contenteditable=true]')).filter(vis)[0];if(!c)return 'noinput';c.focus();document.execCommand('insertText',false,q);}"
        + "else{ta.focus();var set=Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set;set.call(ta,q);ta.dispatchEvent(new Event('input',{bubbles:true}));ta.dispatchEvent(new Event('change',{bubbles:true}));}"
        + "var tries=0;(function go(){var b=[].slice.call(document.querySelectorAll('button,[role=button]')).filter(function(x){return /^(send|submit)/i.test((x.getAttribute('aria-label')||x.innerText||'').trim())&&vis(x)&&!x.disabled;})[0];"
        + "if(b){b.click();return;}if(++tries<6){setTimeout(go,40);return;}var t=ta||document.activeElement;"
        + "['keydown','keypress','keyup'].forEach(function(nm){t.dispatchEvent(new KeyboardEvent(nm,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));});})();return 'ok';})";

    private static final String ANSWER_JS =
        "(function(q,base){(function(){var w=document.createTreeWalker(document.body,4),n,l=[];while((n=w.nextNode())){if(/^\\s*(\\[Highlight (start|end)\\]|\\uE000|\\uE001)\\s*$/i.test(n.nodeValue))l.push(n);}l.forEach(function(n){var c=/start|\\uE000/i.test(n.nodeValue)?'\\uE000':'\\uE001',p=n.parentElement;if(n.nodeValue!==c)n.nodeValue=c;while(p&&p.tagName!=='MARK'&&p.textContent.trim()===c){p.style.setProperty('display','inline','important');p.style.setProperty('position','static','important');p.style.setProperty('width','auto','important');p.style.setProperty('height','auto','important');p=p.parentElement;}});})();function n(x){return (x||'').toLowerCase().replace(/[\\s?!.,]+$/,'').replace(/\\s+/g,' ').trim();}"
        + "var lines=(document.body?document.body.innerText:'').replace(/\\[Highlight start\\]/gi,'\\uE000').replace(/\\[Highlight end\\]/gi,'\\uE001').split('\\n').map(function(x){return x.trim();}).filter(Boolean);"
        + "var end=/^(Add files and tools|Ask about|Ask anything|Ask a follow|Follow-up|AI can make mistakes|AI Mode response is ready|Microphone|Transcribing\\.\\.\\.|Upload image|My Ad Center)/i;"
        + "var skip=/^(Show all|Show more|Show less|Copy|Share|Shared|Good response|Bad response|Sources?|Retry|Send|Stop|Thinking.*|Searching.*|Looking.*|Working.*|Generating.*|AI Mode is thinking.*|AI Mode reply for.*|AI Mode Conversation.*|\\d+ files?|AI Mode|Sign in|Feedback|Dive deeper.*|AI responses may include mistakes.*|[A-Za-z0-9 .&|\\u00b7'-]+ \\+\\d+)$/i;"
        + "var idx=-1;for(var i=0;i<lines.length;i++){if(n(lines[i])===n(q))idx=i;}"
        + "var out=[];"
        + "if(idx>=0){for(var j=idx+1;j<lines.length;j++){if(end.test(lines[j]))break;if(skip.test(lines[j]))continue;out.push(lines[j]);}}"
        + "if(!out.length&&base){var seen={};base.forEach(function(b){seen[b]=1;});"
        + "for(var k=0;k<lines.length;k++){var l=lines[k];if(seen[l]||end.test(l)||skip.test(l)||n(l)===n(q))continue;out.push(l);}}"
        + "return out.join(' ').replace(/\\uE000\\s+/g,'\\uE000').replace(/\\s+\\uE001/g,'\\uE001');})";

    private static final String BUSY_JS =
        "(function(){var vis=function(x){return x.offsetParent!==null;};"
        + "if(/is thinking about your query/i.test(document.body?document.body.innerText:''))return true;return [].slice.call(document.querySelectorAll('button,[role=button]')).some(function(x){return vis(x)&&/^stop\\b/i.test((x.getAttribute('aria-label')||x.innerText||'').trim());});})()";

    private static int sentences(String t) {
        int n = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[.!?]\\uE001?(?=\\s+[A-Z0-9\"'\\uE000])").matcher(t);
        while (m.find()) n++;
        return n;
    }

    final class Session {
        private WebView web;
        private boolean started, destroyed, sent, partialSent;
        private String q = "", prevText = "", baseline = "null", prevAnswer = "";
        private int stable;
        private long deadline;
        private Messenger replyTo;
        private int reqId;
        private final Handler sh = new Handler(Looper.getMainLooper());
        private final Runnable expire = this::destroy;

        boolean alive() { return !destroyed; }

        void destroy() {
            destroyed = true;
            sh.removeCallbacksAndMessages(null);
            if (web != null) { web.stopLoading(); web.destroy(); web = null; }
        }

        private String mode = "", model = "", applied = "";

        void ask(String query, String shot, String mode, String model, Messenger to, int id) {
            this.mode = mode == null ? "" : mode;
            this.model = model == null ? "" : model;
            sh.removeCallbacks(expire);
            replyTo = to;
            reqId = id;
            q = query;
            stable = 0;
            prevText = "";
            partialSent = false;
            sent = false;
            deadline = System.currentTimeMillis() + 40000;
            if (web == null) {
                if (spare == null) warm();
                web = spare;
                boolean ready = spareLoaded;
                spare = null;
                main.postDelayed(AssistEngineService.this::warm, 300);
                if (!ready) { waitReady(shot, 0); return; }
            }
            started = true;
            go(shot);
        }

        private void waitReady(String shot, int n) {
            if (destroyed || web == null) return;
            web.evaluateJavascript("document.readyState==='complete'&&!!document.querySelector('textarea,[contenteditable=true]')", v -> {
                if ("true".equals(v) || n > 100) { started = true; go(shot); }
                else sh.postDelayed(() -> waitReady(shot, n + 1), 80);
            });
        }

        private void applyStep(final String which, final Runnable then) {
            web.evaluateJavascript(PICKER_OPEN_JS, r -> {
                if (r == null || r.contains("none")) { then.run(); return; }
                sh.postDelayed(() -> web.evaluateJavascript(PICKER_LIST_JS, lv -> {
                    try {
                        org.json.JSONArray opts = new org.json.JSONArray(new JSONTokener(lv).nextValue().toString());
                        JSONObject ch = new JSONObject(pick(mode, model, opts));
                        final int i = ch.optInt(which, -1);
                        if (i < 0) { web.evaluateJavascript("document.body.click()", null); sh.postDelayed(then, 200); return; }
                        web.evaluateJavascript("(function(){var e=document.querySelector('[data-bpick=\"" + i + "\"]');if(e){e.click();return 'ok'}return 'no'})()", v -> sh.postDelayed(then, 300));
                    } catch (Exception e) { then.run(); }
                }), 350);
            });
        }

        private void applyPrefs(final Runnable then) {
            String key = mode + "|" + model;
            if (!signedIn(AssistEngineService.this) || key.equals("|") || key.equals(applied)) { then.run(); return; }
            applied = key;
            applyStep("mode", () -> applyStep("model", then));
        }

        private void go(final String shot) {
            if (destroyed || web == null) return;
            applyPrefs(() -> goAfter(shot));
        }

        private void goAfter(String shot) {
            if (destroyed || web == null) return;
            if (shot != null && !shot.isEmpty()) {
                web.evaluateJavascript(ATTACH_JS + "(" + JSONObject.quote(shot) + ")", r -> sh.postDelayed(this::send, 500));
            } else send();
        }

        private void send() {
            if (destroyed || web == null) return;
            web.evaluateJavascript(LINES_JS, v -> {
                try { baseline = new JSONTokener(v).nextValue().toString(); } catch (Exception e) { baseline = "null"; }
                web.evaluateJavascript(SEND_JS + "(" + JSONObject.quote(q) + ")", r -> {
                    if (r != null && r.contains("noinput")) { reply("", "noinput", false); return; }
                    sent = true;
                    sh.postDelayed(this::poll, 120);
                });
            });
        }

        private void poll() {
            if (destroyed || web == null || !sent) return;
            String js = "(function(){return JSON.stringify({t:" + ANSWER_JS + "(" + JSONObject.quote(q) + "," + baseline + "),b:" + BUSY_JS + "});})()";
            web.evaluateJavascript(js, value -> {
                if (destroyed) return;
                String text = "";
                boolean busy = false;
                try {
                    Object o = new JSONTokener(value).nextValue();
                    JSONObject j = new JSONObject(o.toString());
                    text = j.optString("t", "").trim();
                    busy = j.optBoolean("b", false);
                } catch (Exception ignored) { }
                boolean fresh = text.length() > 25 && !text.equals(prevAnswer);
                if (fresh) {
                    if (text.equals(prevText)) stable++; else { stable = 0; prevText = text; }
                    if (!partialSent && text.matches("(?s)^.{20,}?[.!?]\\uE001?\\s+\\S.*")) { partialSent = true; reply(text, null, true); }
                    boolean enough = (text.length() >= 90 && text.matches("(?s).*[.!?]\\uE001?\\s*$") && stable >= 2) || sentences(text) >= 3 || (text.length() >= 320 && text.matches("(?s).*[.!?]\\uE001?\\s*$"));
                    boolean whole = text.matches("(?s).*[.!?:)\"”]\\uE001?\\s*$");
                    if (enough || (whole && ((!busy && stable >= 3) || stable >= 7)) || stable >= 25) { prevAnswer = text; reply(text, null, false); return; }
                }
                if (System.currentTimeMillis() > deadline) {
                    if (fresh) { prevAnswer = text; reply(text, null, false); } else reply("", "none", false);
                    return;
                }
                sh.postDelayed(this::poll, 100);
            });
        }

        private void reply(String text, String error, boolean partial) {
            try {
                Message m = Message.obtain(null, partial ? MSG_PARTIAL : MSG_RESULT);
                m.arg1 = reqId;
                Bundle b = new Bundle();
                b.putString("text", text);
                if (error != null) b.putString("error", error);
                m.setData(b);
                replyTo.send(m);
            } catch (Exception ignored) { }
            if (partial) return;
            sh.removeCallbacks(expire);
            sh.postDelayed(expire, 10 * 60 * 1000L);
        }
    }
}
