package com.kithe.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Google accounts for Kithe. Sign in once per account in a normal tab; Kithe
// keeps that account's Google cookies, and the one marked active is what is
// put into the browser, so Gmail, Drive, Docs, Sheets, Slides, Forms and the
// other Google sites open already signed in.
//
// The sign-in is only present while the page being loaded is one of Google's
// account sites. For Google Search, YouTube and everything else it is taken
// off, so that browsing is never tied to the account or added to its history.
public class GoogleAccounts {
    public interface Listener { void changed(String email); }

    private static final String[] SITES = {
        "accounts.google.com", "mail.google.com", "drive.google.com", "docs.google.com", "sheets.google.com",
        "slides.google.com", "forms.google.com", "calendar.google.com", "contacts.google.com", "meet.google.com",
        "keep.google.com", "sites.google.com", "script.google.com", "chat.google.com", "classroom.google.com",
        "myaccount.google.com", "admin.google.com", "photos.google.com", "ogs.google.com", "apis.google.com",
        "accounts.youtube.com"
    };
    private static final String[] COOKIE_URLS = {
        "https://accounts.google.com", "https://mail.google.com", "https://docs.google.com", "https://drive.google.com",
        "https://calendar.google.com", "https://www.google.com", "https://google.com", "https://myaccount.google.com"
    };
    private static final Set<String> KEEP = new HashSet<>(Arrays.asList("NID", "AEC", "CONSENT", "SOCS", "__Secure-ENID", "1P_JAR"));

    private final SharedPreferences prefs;
    private final Listener listener;
    private boolean installed;      // whether the active account's cookies are in the browser right now
    private boolean started;
    private boolean adding;

    public GoogleAccounts(Context c, Listener l) {
        prefs = c.getSharedPreferences("kithe_google", Context.MODE_PRIVATE);
        listener = l;
    }

    public static boolean isAccountSite(String host, String path) {
        if (host == null) return false;
        for (String s : SITES) if (host.equals(s)) return true;
        if (host.endsWith(".googleusercontent.com") || host.endsWith(".clients6.google.com")) return true;
        if (host.equals("www.google.com") && path != null) return path.matches("^/(accounts|recaptcha|gsi|drive|a/).*");
        return false;
    }

    private JSONObject load() {
        try { return new JSONObject(prefs.getString("data", "{\"active\":null,\"accounts\":[]}")); }
        catch (Exception e) { return new JSONObject(); }
    }
    private void save(JSONObject d) { prefs.edit().putString("data", d.toString()).apply(); }

    private JSONObject find(JSONObject d, String id) {
        JSONArray arr = d.optJSONArray("accounts");
        if (arr == null || id == null) return null;
        for (int i = 0; i < arr.length(); i++) if (id.equals(arr.optJSONObject(i).optString("id"))) return arr.optJSONObject(i);
        return null;
    }

    // ── what the settings page sees ───────────────────────────────────────
    public JSONObject list() {
        JSONObject d = load();
        JSONObject out = new JSONObject();
        JSONArray accounts = new JSONArray();
        try {
            JSONArray arr = d.optJSONArray("accounts");
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject a = arr.getJSONObject(i);
                accounts.put(new JSONObject().put("id", a.optString("id")).put("email", a.optString("email")).put("name", a.optString("name")));
            }
            out.put("accounts", accounts).put("active", d.isNull("active") ? JSONObject.NULL : d.optString("active"));
        } catch (Exception ignored) { }
        return out;
    }

    // ── cookies ────────────────────────────────────────────────────────────
    private Map<String, String> currentCookies() {
        Map<String, String> m = new LinkedHashMap<>();
        CookieManager cm = CookieManager.getInstance();
        for (String u : COOKIE_URLS) {
            String s = cm.getCookie(u);
            if (s == null) continue;
            for (String part : s.split(";\\s*")) {
                int eq = part.indexOf('=');
                if (eq > 0) m.put(part.substring(0, eq), part.substring(eq + 1));
            }
        }
        return m;
    }
    private static boolean hasLogin(Map<String, String> m) {
        return m.containsKey("SID") || m.containsKey("__Secure-1PSID") || m.containsKey("__Secure-3PSID");
    }

    private void clearCookies(Map<String, String> names) {
        CookieManager cm = CookieManager.getInstance();
        for (String name : names.keySet()) {
            if (KEEP.contains(name)) continue;
            for (String u : COOKIE_URLS) {
                String host = u.replace("https://", "");
                cm.setCookie(u, name + "=; Max-Age=0; Path=/; Secure");
                cm.setCookie(u, name + "=; Max-Age=0; Path=/; Domain=.google.com; Secure");
                if (host.startsWith("www.")) cm.setCookie(u, name + "=; Max-Age=0; Path=/; Domain=" + host.substring(3) + "; Secure");
            }
        }
        cm.flush();
    }

    private void putCookies(JSONArray list) {
        CookieManager cm = CookieManager.getInstance();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject c = list.optJSONObject(i);
            if (c == null) continue;
            String name = c.optString("n"), value = c.optString("v");
            String attrs = "; Path=/; Secure; HttpOnly; Max-Age=63072000" + (name.startsWith("__Host-") ? "" : "; Domain=.google.com");
            cm.setCookie("https://accounts.google.com", name + "=" + value + attrs);
        }
        cm.flush();
    }

    private JSONArray snapshot(Map<String, String> m) {
        JSONArray arr = new JSONArray();
        try { for (Map.Entry<String, String> e : m.entrySet()) arr.put(new JSONObject().put("n", e.getKey()).put("v", e.getValue())); }
        catch (Exception ignored) { }
        return arr;
    }

    // Cookies rotate while signed in, so the active account's copy is kept fresh.
    public void refresh() {
        start();
        try {
            JSONObject d = load();
            JSONObject acct = find(d, d.isNull("active") ? null : d.optString("active"));
            Map<String, String> cur = currentCookies();
            if (acct != null && installed && hasLogin(cur)) { acct.put("cookies", snapshot(cur)); save(d); }
        } catch (Exception ignored) { }
    }

    private void start() {
        if (started) return;
        started = true;
        installed = hasLogin(currentCookies());
    }

    private void signIn() {
        start();
        if (installed) return;
        try {
            JSONObject d = load();
            JSONObject acct = find(d, d.isNull("active") ? null : d.optString("active"));
            if (acct != null && !hasLogin(currentCookies())) putCookies(acct.optJSONArray("cookies"));
            installed = acct != null;
        } catch (Exception ignored) { }
    }
    private void signOut() {
        start();
        if (!installed) return;
        refresh();
        clearCookies(currentCookies());
        installed = false;
    }

    // Called before every page load: the account is only present on Google's account sites.
    public void scope(String url) {
        if (adding) return;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            if (isAccountSite(u.getHost(), u.getPath())) signIn();
            else if (u.getHost() != null && (u.getHost().endsWith("google.com") || u.getHost().endsWith("youtube.com"))) signOut();
        } catch (Exception ignored) { }
    }

    // ── actions ────────────────────────────────────────────────────────────
    public void beginAdd() {
        start();
        refresh();
        clearCookies(currentCookies());
        installed = false;
        adding = true;
    }
    public static final String SIGN_IN_URL = "https://accounts.google.com/ServiceLogin?service=mail&continue=https%3A%2F%2Fmail.google.com%2F";

    // Called when a page finishes loading while adding: once the sign-in is there, the account is saved.
    public void pageFinished() {
        if (!adding || !hasLogin(currentCookies())) return;
        final Map<String, String> cookies = currentCookies();
        final String header = joinHeader(cookies);
        new Thread(() -> {
            String[] who = whoAmI(header);
            if (who == null) return;
            try {
                JSONObject d = load();
                JSONArray arr = d.optJSONArray("accounts");
                if (arr == null) { arr = new JSONArray(); d.put("accounts", arr); }
                JSONObject acct = null;
                for (int i = 0; i < arr.length(); i++) if (who[0].equals(arr.getJSONObject(i).optString("email"))) acct = arr.getJSONObject(i);
                if (acct == null) { acct = new JSONObject().put("id", String.valueOf(System.currentTimeMillis())).put("email", who[0]); arr.put(acct); }
                acct.put("name", who[1]).put("cookies", snapshot(cookies));
                d.put("active", acct.getString("id"));
                save(d);
                adding = false;
                installed = true;
                if (listener != null) listener.changed(who[0]);
            } catch (Exception ignored) { }
        }).start();
    }
    private static String joinHeader(Map<String, String> m) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) { if (sb.length() > 0) sb.append("; "); sb.append(e.getKey()).append('=').append(e.getValue()); }
        return sb.toString();
    }
    // Asks Google who is signed in (the same call Chrome makes) to label the account.
    private static String[] whoAmI(String cookieHeader) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://accounts.google.com/ListAccounts?gpsia=1&source=ChromiumBrowser&json=standard").openConnection();
            c.setRequestProperty("Cookie", cookieHeader);
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            Matcher m = Pattern.compile("\"([^\"@\\s]+@[^\"\\s]+)\"").matcher(sb);
            if (!m.find()) return null;
            Matcher n = Pattern.compile("\\[\"gaia\\.l\\.a\\.id\"\\s*,\\s*\"[^\"]*\"\\s*,\\s*\"([^\"]*)\"").matcher(sb);
            return new String[] { m.group(1), n.find() ? n.group(1) : "" };
        } catch (Exception e) { return null; }
    }

    public void switchTo(String id) {
        refresh();
        JSONObject d = load();
        JSONObject acct = find(d, id);
        clearCookies(currentCookies());
        installed = false;
        try {
            if (acct != null) { putCookies(acct.optJSONArray("cookies")); installed = true; d.put("active", acct.getString("id")); }
            else d.put("active", JSONObject.NULL);
        } catch (Exception ignored) { }
        save(d);
    }

    public void remove(String id) {
        try {
            JSONObject d = load();
            JSONArray arr = d.optJSONArray("accounts"), keep = new JSONArray();
            for (int i = 0; arr != null && i < arr.length(); i++) if (!id.equals(arr.getJSONObject(i).optString("id"))) keep.put(arr.getJSONObject(i));
            d.put("accounts", keep);
            if (id.equals(d.isNull("active") ? null : d.optString("active"))) { clearCookies(currentCookies()); installed = false; d.put("active", JSONObject.NULL); }
            save(d);
        } catch (Exception ignored) { }
    }
}
