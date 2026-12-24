package io.github.davidggjg.patchwork.hook;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A popup its author wrote as a web page. The page covers the screen and is transparent, so where the
 * popup stands, how big it is and what it looks like is all up to the code. What it can do goes through
 * the object {@code Popup}, whose methods are what a button of any other popup can do.
 */
final class CodePage {
    /** What the page asks for. Called on the main thread. */
    interface Host {
        void act(String action, String value);

        void broken();

        boolean isDark();

        /** The image that was picked for the popup, or null. */
        InputStream image();
    }

    /** No such site exists, so nothing of the page is ever mistaken for that of another one. */
    private static final String HOME = "https://popup.patchwork.invalid/";

    private CodePage() {
    }

    /** @throws RuntimeException If the device has no WebView. */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    static WebView create(Context context, String html, Handler handler, Host host) {
        final WebView view = new WebView(context);
        view.setBackgroundColor(Color.TRANSPARENT);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setUseWideViewPort(true);
        // Sizes are to be what the code says, whatever font size the phone is set to
        settings.setTextZoom(100);
        settings.setSupportZoom(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setGeolocationEnabled(false);
        if (Build.VERSION.SDK_INT >= 29 && Build.VERSION.SDK_INT < 33) settings.setForceDark(WebSettings.FORCE_DARK_OFF);
        // The one Android 10 came with loses parts of a page when the graphics chip draws it
        if (engineVersion(settings.getUserAgentString()) < 80) view.setLayerType(WebView.LAYER_TYPE_SOFTWARE, null);
        view.setWebViewClient(new Client(host));
        view.addJavascriptInterface(new Bridge(handler, host), "Popup");
        // Shown once it is drawn, so that it does not come in pieces. What cannot be seen at all is not drawn
        view.setAlpha(0.01f);
        view.loadDataWithBaseURL(HOME, html, "text/html", "utf-8", null);
        // A page that waits on something that never arrives must still become visible. An invisible
        // popup that covers the screen is worse than one that comes in pieces.
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (view.getAlpha() < 1f) Client.show(view);
            }
        }, 1500);
        return view;
    }

    /** The number behind "Chrome/", or that of a recent one if there is none. */
    private static int engineVersion(String userAgent) {
        Matcher version = Pattern.compile("Chrome/(\\d{1,4})").matcher(userAgent == null ? "" : userAgent);
        return version.find() ? Integer.parseInt(version.group(1)) : Integer.MAX_VALUE;
    }

    private static final class Client extends WebViewClient {
        private final Host host;

        Client(Host host) {
            this.host = host;
        }

        @Override
        public void onPageFinished(final WebView view, String url) {
            if (Build.VERSION.SDK_INT < 23) {
                show(view);
                return;
            }
            view.postVisualStateCallback(0, new WebView.VisualStateCallback() {
                @Override
                public void onComplete(long ignored) {
                    show(view);
                }
            });
        }

        private static void show(WebView view) {
            view.animate().alpha(1).setStartDelay(50).setDuration(120).start();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
            // Whatever did load is better than a screen that stays invisible
            show(view);
        }

        /** A link leaves for the browser, and the popup stays what it is. */
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            if (!url.startsWith(HOME)) host.act("url", url);
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (!uri.toString().startsWith(HOME)) return null;
            InputStream image = "/image".equals(uri.getPath()) ? host.image() : null;
            return new WebResourceResponse(image == null ? "text/plain" : "image/*", null,
                    image == null ? new ByteArrayInputStream(new byte[0]) : image);
        }

        /** Left alone, this would take the whole app down with it. */
        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            host.broken();
            return true;
        }
    }

    /** What the code of a popup calls {@code Popup}. */
    private static final class Bridge {
        private final Handler handler;
        private final Host host;

        Bridge(Handler handler, Host host) {
            this.handler = handler;
            this.host = host;
        }

        private void act(final String action, final String value) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    host.act(action, value == null ? "" : value);
                }
            });
        }

        @JavascriptInterface
        public void close() {
            act("dismiss", "");
        }

        @JavascriptInterface
        public void open(String address) {
            act("url", address);
        }

        @JavascriptInterface
        public void copy(String text) {
            act("copy", text);
        }

        @JavascriptInterface
        public void share(String text) {
            act("share", text);
        }

        @JavascriptInterface
        public void never() {
            act("never", "");
        }

        @JavascriptInterface
        public void exit() {
            act("exit", "");
        }

        @JavascriptInterface
        public boolean dark() {
            return host.isDark();
        }
    }
}
