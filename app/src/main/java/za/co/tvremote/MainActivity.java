package za.co.tvremote;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;
import java.net.Inet4Address;
import java.util.ArrayList;
import java.util.List;

import za.co.tvremote.core.Hub;
import za.co.tvremote.core.Store;

public class MainActivity extends Activity {
    private static final String HOME = "https://app.local/index.html";
    private WebView web;
    private Hub hub;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences p = getSharedPreferences("remote", MODE_PRIVATE);
        hub = new Hub(new Store() {
            @Override public String get(String k) { return p.getString(k, null); }
            @Override public void put(String k, String v) { if (v == null) p.edit().remove(k).apply(); else p.edit().putString(k, v).apply(); }
        }, this::myAddresses, json -> runOnUiThread(() -> { if (web != null) web.evaluateJavascript("window.onTv&&onTv(" + json + ")", null); }));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(13, 27, 32));
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(13, 27, 32));
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setTextZoom(100);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new WebViewClient() {
            // The screen is a page inside the app. Nothing is ever loaded from the internet.
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (HOME.equals(r.getUrl().toString())) try { return new WebResourceResponse("text/html", "utf-8", getAssets().open("index.html")); } catch (IOException ignored) { }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, new java.io.ByteArrayInputStream(new byte[0]));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
        });
        root.addView(web);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in;
        });
        web.loadUrl(HOME);
    }

    /** This phone's addresses on Wi-Fi. Also keeps traffic on Wi-Fi when mobile data is on too. */
    @SuppressWarnings("deprecation")
    private List<String> myAddresses() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        List<String> mine = new ArrayList<>();
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            LinkProperties l = cm.getLinkProperties(n);
            if (c == null || l == null || c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || !(c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) continue;
            for (LinkAddress a : l.getLinkAddresses())
                if (a.getAddress() instanceof Inet4Address && !a.getAddress().isLoopbackAddress()) mine.add(a.getAddress().getHostAddress());
            if (!mine.isEmpty()) { cm.bindProcessToNetwork(n); break; }
        }
        if (mine.isEmpty()) cm.bindProcessToNetwork(null);
        return mine;
    }

    @Override protected void onStart() {
        super.onStart();
        new Thread(() -> { myAddresses(); hub.wake(); }).start();
    }

    @Override protected void onStop() { super.onStop(); hub.sleep(); }

    @Override protected void onDestroy() {
        WebView w = web;
        web = null;
        if (w != null) { ((FrameLayout) w.getParent()).removeView(w); w.destroy(); }
        super.onDestroy();
    }

    /** The phone's volume buttons change the TV's volume while the remote is open. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if ((k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN) && !hub.saved().isEmpty()) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() % 2 == 0) hub.key(k == KeyEvent.KEYCODE_VOLUME_UP ? "VOLUP" : "VOLDOWN", 0);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        web.evaluateJavascript("back()", r -> { if (!"true".equals(r)) moveTaskToBack(true); });
    }

    private final class Bridge {
        @JavascriptInterface public void call(String json) {
            try {
                JSONArray a = new JSONArray(json);
                switch (a.getString(0)) {
                    case "key": hub.key(a.getString(1), a.getInt(2)); break;
                    case "text": hub.text(a.getString(1)); break;
                    case "launch": hub.launch(a.getString(1)); break;
                    case "askApp": hub.askApp(); break;
                    case "code": hub.code(a.getString(1)); break;
                    case "scan": hub.scan(); break;
                    case "open": hub.open(a.getString(1), a.getString(2), a.getString(3)); break;
                    case "openIp": hub.openIp(a.getString(1)); break;
                    case "wake": hub.wake(); break;
                    case "halt": hub.sleepNow(); break;
                    default: runOnUiThread(() -> { try { screen(a); } catch (JSONException ignored) { } });
                }
            } catch (JSONException ignored) { }
        }
    }

    private void screen(JSONArray a) throws JSONException {
        if (web == null) return;
        switch (a.getString(0)) {
            case "buzz": web.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); break;
            case "kb":
                web.requestFocus();
                web.postDelayed(() -> { if (web != null) ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(web, 0); }, 150);
                break;
            case "copy":
                ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("TV", a.getString(1)));
                break;
            case "web":
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(a.getString(1)))); } catch (android.content.ActivityNotFoundException ignored) { }
                break;
            case "loaded":
                String s = hub.saved();
                web.evaluateJavascript("begin(" + (s.isEmpty() ? "null" : s) + ")", null);
                break;
            default:
        }
    }
}
