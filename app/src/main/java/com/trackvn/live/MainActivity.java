package com.trackvn.live;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    // Doi thanh URL server Node.js cua ban neu muon ket noi API truc tiep (VD: "https://trackvn.yourdomain.com")
    // De trong "" de chay giao dien nhung san trong assets/index.html
    private static final String LIVE_WEB_URL = "";

    // Dung channel ID moi de Android ap dung am thanh tuy chinh ngay lap tuc
    public static final String CHANNEL_ALERT_ID = "trackvn_order_alerts_custom_v3";
    private static final int REQ_POST_NOTIFICATIONS = 2001;

    private WebView webView;
    private MediaPlayer mediaPlayer;
    private ValueCallback<Uri[]> filePathCallback;
    private final ExecutorService voucherExecutor = Executors.newFixedThreadPool(2);
    private final ExecutorService qrExecutor = Executors.newFixedThreadPool(2);

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (filePathCallback == null) return;
                Uri[] uris = null;
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    uris = WebChromeClient.FileChooserParams.parseResult(result.getResultCode(), result.getData());
                    if (uris == null && result.getData().getData() != null) {
                        uris = new Uri[] { result.getData().getData() };
                    }
                }
                filePathCallback.onReceiveValue(uris);
                filePathCallback = null;
            });

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        createAlertNotificationChannel();
        requestNotificationPermissionIfNeeded();
        startBackgroundMonitorService();

        webView = new WebView(this);
        webView.setFitsSystemWindows(true);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        // Cau noi JS -> Android Native Notification + Am thanh tuy chinh tu video
        webView.addJavascriptInterface(new AndroidNotificationBridge(this), "AndroidNotify");
        // Cau noi JS -> Android Native Shopee (Auto Voucher + QR Login + ZXing Decoder + Clipboard)
        webView.addJavascriptInterface(new AndroidShopeeBridge(this), "AndroidShopee");

        webView.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public void onReceivedError(android.webkit.WebView view, int errorCode, String description, String failingUrl) {
                if (failingUrl != null && failingUrl.contains("github.io")) {
                    view.loadUrl("file:///android_asset/index.html");
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                    filePathCallback = null;
                }
                filePathCallback = callback;
                try {
                    Intent contentIntent = new Intent(Intent.ACTION_GET_CONTENT);
                    contentIntent.addCategory(Intent.CATEGORY_OPENABLE);
                    contentIntent.setType("image/*");
                    Intent chooser = Intent.createChooser(contentIntent, "Chọn ảnh chứa mã QR Shopee");
                    fileChooserLauncher.launch(chooser);
                    return true;
                } catch (ActivityNotFoundException e) {
                    filePathCallback = null;
                    return false;
                }
            }
        });

        if (LIVE_WEB_URL != null && !LIVE_WEB_URL.isEmpty()) {
            webView.loadUrl(LIVE_WEB_URL);
        } else {
            webView.loadUrl("https://khangcanada123743-ai.github.io/Traking/app/src/main/assets/index.html?v=" + System.currentTimeMillis());
        }

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
    }

    private Uri getCustomAlertSoundUri() {
        return Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.order_alert);
    }

    private void createAlertNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Uri soundUri = getCustomAlertSoundUri();
            AudioAttributes audioAttributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();

            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ALERT_ID,
                    "Cảnh báo đơn hàng TrackVN (Âm thanh tùy chỉnh)",
                    NotificationManager.IMPORTANCE_HIGH
            );
            channel.setDescription("Thông báo kèm âm thanh tùy chỉnh khi đơn hàng sắp giao, bị hủy, giao lỗi, lưu voucher hoặc xác minh QR.");
            channel.setSound(soundUri, audioAttributes);
            channel.enableVibration(true);
            channel.setVibrationPattern(new long[]{0, 250, 150, 250});

            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        REQ_POST_NOTIFICATIONS
                );
            }
        }
    }

    private void startBackgroundMonitorService() {
        Intent serviceIntent = new Intent(this, OrderMonitorService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(this, serviceIntent);
        } else {
            startService(serviceIntent);
        }
    }

    private void playCustomSoundInternal() {
        try {
            if (mediaPlayer != null) {
                mediaPlayer.release();
                mediaPlayer = null;
            }
            mediaPlayer = MediaPlayer.create(this, R.raw.order_alert);
            if (mediaPlayer != null) {
                mediaPlayer.setOnCompletionListener(mp -> {
                    mp.release();
                    if (mediaPlayer == mp) {
                        mediaPlayer = null;
                    }
                });
                mediaPlayer.start();
            }
        } catch (Exception ignored) {}
    }

    @Override
    protected void onDestroy() {
        if (mediaPlayer != null) {
            mediaPlayer.release();
            mediaPlayer = null;
        }
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        voucherExecutor.shutdownNow();
        qrExecutor.shutdownNow();
        super.onDestroy();
    }

    public class AndroidShopeeBridge {
        private final Context context;

        public AndroidShopeeBridge(Context context) {
            this.context = context;
        }

        @JavascriptInterface
        public boolean isAvailable() {
            return true;
        }
    @JavascriptInterface
    public void openQrWebView() {
        runOnUiThread(() -> {
            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            final boolean[] done = {false};
            final android.app.Dialog dlg = new android.app.Dialog(MainActivity.this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            android.widget.LinearLayout root = new android.widget.LinearLayout(MainActivity.this);
            root.setOrientation(android.widget.LinearLayout.VERTICAL);
            android.widget.Button closeBtn = new android.widget.Button(MainActivity.this);
            closeBtn.setText("✕ Đóng cửa sổ QR Shopee");
            final android.webkit.WebView qv = new android.webkit.WebView(MainActivity.this);
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.removeAllCookies(null);
            cm.flush();
            cm.setAcceptThirdPartyCookies(qv, true);
            qv.getSettings().setJavaScriptEnabled(true);
            qv.getSettings().setDomStorageEnabled(true);
            qv.getSettings().setUserAgentString("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36");
            qv.setWebViewClient(new android.webkit.WebViewClient());
            root.addView(closeBtn, new android.widget.LinearLayout.LayoutParams(-1, -2));
            root.addView(qv, new android.widget.LinearLayout.LayoutParams(-1, -1));
            dlg.setContentView(root);
            closeBtn.setOnClickListener(v -> { done[0] = true; dlg.dismiss(); qv.destroy(); });
            dlg.setOnDismissListener(d -> { done[0] = true; });
            dlg.show();
            qv.loadUrl("https://shopee.vn/buyer/login/qr");
            final Runnable[] poll = new Runnable[1];
            poll[0] = () -> {
                if (done[0]) return;
                String ck = cm.getCookie("https://shopee.vn");
                if (ck != null && ck.contains("SPC_ST=")) {
                    done[0] = true;
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("SPC_ST=[^;\\s]+").matcher(ck);
                    String st = m.find() ? m.group() : ck;
                    webView.evaluateJavascript("window.__onQrWebViewCookie && window.__onQrWebViewCookie(" + org.json.JSONObject.quote(st) + ");", null);
                    dlg.dismiss();
                    qv.destroy();
                } else {
                    h.postDelayed(poll[0], 1500);
                }
            };
            h.postDelayed(poll[0], 2000);
        });
    }

        @JavascriptInterface
        public boolean hasQrDecoder() {
            return true;
        }

        @JavascriptInterface
        public String readClipboardText() {
            try {
                ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip()) {
                    ClipData clip = cm.getPrimaryClip();
                    if (clip != null && clip.getItemCount() > 0) {
                        CharSequence cs = clip.getItemAt(0).coerceToText(context);
                        return cs != null ? cs.toString() : "";
                    }
                }
            } catch (Exception ignored) {}
            return "";
        }

        @JavascriptInterface
        public String readClipboardImageBase64() {
            try {
                ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm == null || !cm.hasPrimaryClip()) return "";
                ClipData clip = cm.getPrimaryClip();
                if (clip == null || clip.getItemCount() == 0) return "";
                Uri uri = clip.getItemAt(0).getUri();
                if (uri == null) return "";

                try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                    if (is == null) return "";
                    Bitmap bmp = BitmapFactory.decodeStream(is);
                    if (bmp == null) return "";
                    int maxSide = 1600;
                    int w = bmp.getWidth();
                    int h = bmp.getHeight();
                    if (Math.max(w, h) > maxSide) {
                        float scale = (float) maxSide / Math.max(w, h);
                        Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.round(w * scale), Math.round(h * scale), true);
                        if (scaled != bmp) bmp.recycle();
                        bmp = scaled;
                    }
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.PNG, 95, baos);
                    bmp.recycle();
                    return "data:image/png;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                }
            } catch (Exception ignored) {}
            return "";
        }

        @JavascriptInterface
        public void decodeQrFromBase64(String base64Data, String callbackId) {
            qrExecutor.execute(() -> {
                JSONObject result = ShopeeQrLoginClient.decodeQrFromBase64(base64Data);
                final String jsCall = "window.__onAndroidQrDecodeResult && window.__onAndroidQrDecodeResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + result.toString()
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }

        @JavascriptInterface
        public void readMailboxes(String rawLines, boolean useGraphApi, boolean useOAuth2, boolean includeJunk, int maxMessages, String customEndpoint, String callbackId) {
            qrExecutor.execute(() -> {
                JSONObject result = MailReaderClient.readMailboxes(rawLines, useGraphApi, useOAuth2, includeJunk, maxMessages, customEndpoint);
                String safeJson = result.toString()
                        .replace("\u2028", "\\u2028")
                        .replace("\u2029", "\\u2029");
                final String jsCall = "window.__onAndroidMailReaderResult && window.__onAndroidMailReaderResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + safeJson
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }

        @JavascriptInterface
        public void mailApiRequest(String method, String url, String headersJson, String body, String callbackId) {
            qrExecutor.execute(() -> {
                JSONObject result = MailApiClient.executeRequest(method, url, headersJson, body);
                final String jsCall = "window.__onAndroidMailApiResult && window.__onAndroidMailApiResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + result.toString()
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }

        @JavascriptInterface
        public void otpApiRequest(String method, String url, String headersJson, String body, String callbackId) {
            qrExecutor.execute(() -> {
                JSONObject result = OtpApiClient.executeRequest(method, url, headersJson, body);
                final String jsCall = "window.__onAndroidOtpApiResult && window.__onAndroidOtpApiResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + result.toString()
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }

        @JavascriptInterface
        public void generateLoginQr(String customEndpoint, String callbackId) {
            qrExecutor.execute(() -> {
                JSONObject result = ShopeeQrCookieGetter.generateQr(customEndpoint);
                final String jsCall = "window.__onAndroidGenQrResult && window.__onAndroidGenQrResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + result.toString()
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }

        @JavascriptInterface
        public void checkLoginQrStatus(String qrcodeId, String customEndpoint, String callbackId) {
            qrExecutor.execute(() -> {
                JSONObject result = ShopeeQrCookieGetter.checkQrStatus(qrcodeId, customEndpoint);
                final String jsCall = "window.__onAndroidCheckQrResult && window.__onAndroidCheckQrResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + result.toString()
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }

        @JavascriptInterface
        public void runCookieService(String serviceId, String payloadJson, String customEndpoint, String callbackId) {
        if ("open_event_silent".equals(serviceId)) {
            String ck = "", evUrl = "";
            try {
                org.json.JSONObject obj = new org.json.JSONObject(payloadJson != null ? payloadJson : "{}");
                ck = obj.optString("cookie", "").trim();
                evUrl = obj.optString("url", "").trim();
            } catch (Exception ignored) {}
            if (evUrl.isEmpty()) {
                runOnUiThread(() -> {
                    if (webView != null) webView.evaluateJavascript("window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult(" + org.json.JSONObject.quote(callbackId != null ? callbackId : "") + ", {\"ok\":false,\"message\":\"Chua nhap link su kien\"});", null);
                });
                return;
            }
            if (!ck.isEmpty() && !ck.contains("=")) ck = "SPC_ST=" + ck;
            final String finalCk = ck, finalUrl = evUrl;
            runOnUiThread(() -> {
                final android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                cm.setAcceptCookie(true);
                for (String part : finalCk.split(";")) {
                    String t = part.trim();
                    if (!t.isEmpty()) cm.setCookie("https://shopee.vn", t + "; Domain=.shopee.vn; Path=/");
                }
                cm.flush();
                final android.view.ViewGroup root = findViewById(android.R.id.content);
                if (root == null) return;
                final android.webkit.WebView ev = new android.webkit.WebView(MainActivity.this);
                ev.setAlpha(0f);
                ev.getSettings().setJavaScriptEnabled(true);
                ev.getSettings().setDomStorageEnabled(true);
                String ua = ev.getSettings().getUserAgentString();
                if (ua != null) ev.getSettings().setUserAgentString(ua.replace("; wv", ""));
                cm.setAcceptThirdPartyCookies(ev, true);
                root.addView(ev, new android.widget.FrameLayout.LayoutParams(1, 1));

                final boolean[] done = {false};
                final android.os.Handler hd = new android.os.Handler(android.os.Looper.getMainLooper());
                final Runnable finishTask = () -> {
                    if (done[0]) return;
                    done[0] = true;
                    try { root.removeView(ev); ev.destroy(); } catch (Exception ignored) {}
                    if (webView != null) {
                        webView.evaluateJavascript("window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult(" + org.json.JSONObject.quote(callbackId != null ? callbackId : "") + ", {\"ok\":true,\"message\":\"Da chay ngam xong su kien 80k\"});", null);
                    }
                };
                hd.postDelayed(finishTask, 15000);

                final String autoClickJs = "(function(){if(window.__evAuto)return;window.__evAuto=1;var norm=function(s){return String(s||'').normalize('NFD').replace(/[\u0300-\u036f]/g,'').replace(/\u0111/g,'d').replace(/\u0110/g,'d').trim().toLowerCase();};var kw=['tham gia','nhan ngay','nhan ma','lay ma','san ngay','luu','dong y','xac nhan','bat dau','mo ngay'];var n=0;var t=setInterval(function(){if(++n>14){clearInterval(t);return;}var els=document.querySelectorAll('button,a,div[role=\"button\"],span,div');for(var i=0;i<els.length;i++){var el=els[i];if(el.children&&el.children.length>2)continue;var txt=norm(el.innerText||el.textContent);if(txt.length>0&&txt.length<30&&kw.some(function(k){return txt===k||txt.indexOf(k)>=0;})){el.click();window.__evClicked=txt;break;}}},900);})();";
                ev.setWebViewClient(new android.webkit.WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(android.webkit.WebView view, android.webkit.WebResourceRequest req) {
                        String u = req.getUrl() != null ? req.getUrl().toString() : "";
                        return !u.startsWith("http");
                    }
                    @Override
                    public void onPageFinished(android.webkit.WebView view, String url) {
                        if (url != null && url.contains("shopee.vn")) {
                            view.evaluateJavascript(autoClickJs, null);
                            hd.postDelayed(() -> {
                                if (done[0]) return;
                                view.evaluateJavascript("window.__evClicked || ''", val -> {
                                    if (val != null && val.length() > 4 && !"null".equals(val)) {
                                        if (done[0]) return;
                                        done[0] = true;
                                        try { root.removeView(ev); ev.destroy(); } catch (Exception ignored) {}
                                        if (webView != null) {
                                            webView.evaluateJavascript("window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult(" + org.json.JSONObject.quote(callbackId != null ? callbackId : "") + ", {\"ok\":true,\"message\":\"Da tu bam: \" + " + val + "});", null);
                                        }
                                    }
                                });
                            }, 4500);
                        }
                    }
                });
                ev.loadUrl(finalUrl);
            });
            return;
        }
        if ("scan_new_vouchers".equals(serviceId)) {
            new Thread(() -> {
                org.json.JSONObject out = new org.json.JSONObject();
                try {
                    org.json.JSONObject obj = new org.json.JSONObject(payloadJson != null ? payloadJson : "{}");
                    String ck = obj.optString("cookie", "").trim();
                    if (!ck.isEmpty() && !ck.contains("=")) ck = "SPC_ST=" + ck;
                    String ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(
                            "https://shopee.vn/api/v2/voucher_wallet/get_user_voucher_list?cursor=0&limit=100&voucher_list_type=0").openConnection();
                    conn.setRequestMethod("GET");
                    conn.setRequestProperty("User-Agent", ua);
                    conn.setRequestProperty("Cookie", ck);
                    conn.setRequestProperty("Referer", "https://shopee.vn/user/voucher-wallet");
                    conn.setRequestProperty("X-API-SOURCE", "pc");
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
                    int code = conn.getResponseCode();
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(
                            code >= 400 ? conn.getErrorStream() : conn.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    conn.disconnect();
                    out.put("ok", code < 400);
                    out.put("raw", sb.toString());
                } catch (Exception ex) {
                    try { out.put("ok", false); out.put("message", "Loi quet voucher: " + ex.getMessage()); } catch (Exception ignored) {}
                }
                final String finalJson = out.toString();
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript("window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult("
                                + org.json.JSONObject.quote(callbackId != null ? callbackId : "") + ", " + finalJson + ");", null);
                    }
                });
            }).start();
            return;
        }

        if ("qr_fast_gen".equals(serviceId)) {
            new Thread(() -> {
                org.json.JSONObject out = new org.json.JSONObject();
                try {
                    String ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
                    java.util.Map<String, String> ckMap = new java.util.LinkedHashMap<>();
                    // Buoc 1: Lay csrftoken & SPC_F
                    java.net.HttpURLConnection c0 = (java.net.HttpURLConnection) new java.net.URL("https://shopee.vn/buyer/login/qr").openConnection();
                    c0.setRequestMethod("GET");
                    c0.setRequestProperty("User-Agent", ua);
                    c0.setConnectTimeout(10000);
                    c0.setReadTimeout(10000);
                    c0.getResponseCode();
                    for (java.util.Map.Entry<String, java.util.List<String>> e : c0.getHeaderFields().entrySet()) {
                        if (e.getKey() != null && e.getKey().equalsIgnoreCase("set-cookie") && e.getValue() != null) {
                            for (String sc : e.getValue()) {
                                String kv = sc.split(";")[0].trim();
                                int eq = kv.indexOf('=');
                                if (eq > 0) ckMap.put(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
                            }
                        }
                    }
                    c0.disconnect();
                    String csrf = ckMap.containsKey("csrftoken") ? ckMap.get("csrftoken") : "1234567890abcdef1234567890abcdef";
                    ckMap.put("csrftoken", csrf);
                    StringBuilder ckSb = new StringBuilder();
                    for (java.util.Map.Entry<String, String> e : ckMap.entrySet()) {
                        if (ckSb.length() > 0) ckSb.append("; ");
                        ckSb.append(e.getKey()).append("=").append(e.getValue());
                    }
                    String cookieStr = ckSb.toString();

                    // Buoc 2: Tao ma QR
                    java.net.HttpURLConnection c1 = (java.net.HttpURLConnection) new java.net.URL("https://shopee.vn/api/v2/authentication/gen_qrcode").openConnection();
                    c1.setRequestMethod("GET");
                    c1.setRequestProperty("User-Agent", ua);
                    c1.setRequestProperty("Referer", "https://shopee.vn/buyer/login/qr");
                    c1.setRequestProperty("Cookie", cookieStr);
                    c1.setRequestProperty("X-CSRFToken", csrf);
                    c1.setRequestProperty("X-API-SOURCE", "pc");
                    c1.setConnectTimeout(10000);
                    c1.setReadTimeout(10000);
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(
                            c1.getResponseCode() >= 400 ? c1.getErrorStream() : c1.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    c1.disconnect();

                    org.json.JSONObject res = new org.json.JSONObject(sb.toString());
                    org.json.JSONObject data = res.optJSONObject("data");
                    if (data != null && !data.optString("qrcode_id", "").isEmpty()) {
                        out.put("ok", true);
                        out.put("qrcode_id", data.optString("qrcode_id"));
                        out.put("qrcode_base64", data.optString("qrcode_base64"));
                        out.put("cookie", cookieStr);
                        out.put("csrf", csrf);
                    } else {
                        out.put("ok", false);
                        out.put("message", "Khong tao duoc QR (error: " + res.opt("error") + ")");
                    }
                } catch (Exception ex) {
                    try { out.put("ok", false); out.put("message", "Loi tao QR: " + ex.getMessage()); } catch (Exception ignored) {}
                }
                final String finalJson = out.toString();
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript("window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult("
                                + org.json.JSONObject.quote(callbackId != null ? callbackId : "") + ", " + finalJson + ");", null);
                    }
                });
            }).start();
            return;
        }
        if ("qr_fast_poll".equals(serviceId)) {
            new Thread(() -> {
                org.json.JSONObject out = new org.json.JSONObject();
                try {
                    org.json.JSONObject p = new org.json.JSONObject(payloadJson != null ? payloadJson : "{}");
                    String qrId = p.optString("qrcode_id", "");
                    String cookieStr = p.optString("cookie", "");
                    String csrf = p.optString("csrf", "");
                    String ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

                    // Buoc 3: Kiem tra trang thai quet
                    java.net.HttpURLConnection c1 = (java.net.HttpURLConnection) new java.net.URL(
                            "https://shopee.vn/api/v2/authentication/qrcode_status?qrcode_id=" + java.net.URLEncoder.encode(qrId, "UTF-8")).openConnection();
                    c1.setRequestMethod("GET");
                    c1.setRequestProperty("User-Agent", ua);
                    c1.setRequestProperty("Referer", "https://shopee.vn/buyer/login/qr");
                    c1.setRequestProperty("Cookie", cookieStr);
                    c1.setRequestProperty("X-API-SOURCE", "pc");
                    c1.setConnectTimeout(10000);
                    c1.setReadTimeout(10000);
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(
                            c1.getResponseCode() >= 400 ? c1.getErrorStream() : c1.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();
                    c1.disconnect();

                    org.json.JSONObject res = new org.json.JSONObject(sb.toString());
                    org.json.JSONObject data = res.optJSONObject("data");
                    String st = data != null ? data.optString("status", "") : "";
                    String token = data != null ? data.optString("qrcode_token", "") : "";

                    if ("CONFIRMED".equals(st) && !token.isEmpty()) {
                        // Buoc 4: Doi token lay SPC_ST
                        java.net.HttpURLConnection c2 = (java.net.HttpURLConnection) new java.net.URL("https://shopee.vn/api/v2/authentication/qrcode_login").openConnection();
                        c2.setRequestMethod("POST");
                        c2.setDoOutput(true);
                        c2.setRequestProperty("User-Agent", ua);
                        c2.setRequestProperty("Referer", "https://shopee.vn/buyer/login/qr");
                        c2.setRequestProperty("Content-Type", "application/json");
                        c2.setRequestProperty("Cookie", cookieStr);
                        c2.setRequestProperty("X-CSRFToken", csrf);
                        c2.setRequestProperty("X-API-SOURCE", "pc");
                        c2.setConnectTimeout(10000);
                        c2.setReadTimeout(10000);
                        org.json.JSONObject body = new org.json.JSONObject();
                        body.put("qrcode_token", token);
                        body.put("device_sz_fingerprint", "");
                        body.put("client_identifier", new org.json.JSONObject().put("security_device_fingerprint", ""));
                        java.io.OutputStream os = c2.getOutputStream();
                        os.write(body.toString().getBytes("UTF-8"));
                        os.flush();
                        os.close();

                        int code = c2.getResponseCode();
                        String spcSt = "";
                        StringBuilder fullCk = new StringBuilder();
                        for (java.util.Map.Entry<String, java.util.List<String>> e : c2.getHeaderFields().entrySet()) {
                            if (e.getKey() != null && e.getKey().equalsIgnoreCase("set-cookie") && e.getValue() != null) {
                                for (String sc : e.getValue()) {
                                    String kv = sc.split(";")[0].trim();
                                    if (fullCk.length() > 0) fullCk.append("; ");
                                    fullCk.append(kv);
                                    if (kv.startsWith("SPC_ST=")) spcSt = kv;
                                }
                            }
                        }
                        java.io.BufferedReader br2 = new java.io.BufferedReader(new java.io.InputStreamReader(
                                code >= 400 ? c2.getErrorStream() : c2.getInputStream(), "UTF-8"));
                        StringBuilder sb2 = new StringBuilder();
                        while ((line = br2.readLine()) != null) sb2.append(line);
                        br2.close();
                        c2.disconnect();

                        if (!spcSt.isEmpty()) {
                            out.put("ok", true);
                            out.put("status", "DONE");
                            out.put("spc_st", spcSt);
                            out.put("full_cookie", fullCk.toString());
                        } else {
                            out.put("ok", false);
                            out.put("status", "ERROR");
                            out.put("message", "Shopee tu choi cap SPC_ST: " + sb2.toString());
                        }
                    } else {
                        out.put("ok", true);
                        out.put("status", st.isEmpty() ? "WAIT" : st);
                    }
                } catch (Exception ex) {
                    try { out.put("ok", false); out.put("status", "ERROR"); out.put("message", "Loi poll QR: " + ex.getMessage()); } catch (Exception ignored) {}
                }
                final String finalJson = out.toString();
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript("window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult("
                                + org.json.JSONObject.quote(callbackId != null ? callbackId : "") + ", " + finalJson + ");", null);
                    }
                });
            }).start();
            return;
        }

        if ("open_event".equals(serviceId)) {
            String ck = "", evUrl = "";
            try {
                JSONObject obj = new JSONObject(payloadJson != null ? payloadJson : "{}");
                ck = obj.optString("cookie", "").trim();
                evUrl = obj.optString("url", "").trim();
            } catch (Exception ignored) {}
            if (evUrl.isEmpty()) {
                runOnUiThread(() -> {
                    if (webView != null) webView.evaluateJavascript("window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult(" + JSONObject.quote(callbackId != null ? callbackId : "") + ", {\"ok\":false,\"message\":\"Chua nhap link su kien\"});", null);
                });
                return;
            }
            if (!ck.isEmpty() && !ck.contains("=")) ck = "SPC_ST=" + ck;
            final String finalCk = ck, finalUrl = evUrl;
            runOnUiThread(() -> {
                final android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                cm.setAcceptCookie(true);
                for (String part : finalCk.split(";")) {
                    String t = part.trim();
                    if (!t.isEmpty()) cm.setCookie("https://shopee.vn", t + "; Domain=.shopee.vn; Path=/");
                }
                cm.flush();
                final android.view.ViewGroup root = findViewById(android.R.id.content);
                if (root == null) return;
                final android.widget.LinearLayout box = new android.widget.LinearLayout(MainActivity.this);
                box.setOrientation(android.widget.LinearLayout.VERTICAL);
                box.setBackgroundColor(android.graphics.Color.WHITE);
                final android.widget.LinearLayout bar = new android.widget.LinearLayout(MainActivity.this);
                bar.setBackgroundColor(android.graphics.Color.parseColor("#EE4D2D"));
                bar.setPadding(24, 18, 24, 18);
                bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
                final android.widget.TextView title = new android.widget.TextView(MainActivity.this);
                title.setText("Su kien Shopee (Tu dong bam)");
                title.setTextColor(android.graphics.Color.WHITE);
                title.setTextSize(15);
                title.setLayoutParams(new android.widget.LinearLayout.LayoutParams(0, -2, 1f));
                final android.widget.Button closeBtn = new android.widget.Button(MainActivity.this);
                closeBtn.setText("Dong");
                bar.addView(title);
                bar.addView(closeBtn);
                final android.webkit.WebView ev = new android.webkit.WebView(MainActivity.this);
                ev.getSettings().setJavaScriptEnabled(true);
                ev.getSettings().setDomStorageEnabled(true);
                String ua = ev.getSettings().getUserAgentString();
                if (ua != null) ev.getSettings().setUserAgentString(ua.replace("; wv", ""));
                cm.setAcceptThirdPartyCookies(ev, true);
                box.addView(bar, new android.widget.LinearLayout.LayoutParams(-1, -2));
                box.addView(ev, new android.widget.LinearLayout.LayoutParams(-1, 0, 1f));
                root.addView(box, new android.widget.FrameLayout.LayoutParams(-1, -1));
                closeBtn.setOnClickListener(v -> {
                    try { root.removeView(box); ev.destroy(); } catch (Exception ignored) {}
                    if (webView != null) {
                        webView.evaluateJavascript("window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult(" + JSONObject.quote(callbackId != null ? callbackId : "") + ", {\"ok\":true,\"message\":\"Da dong trang su kien\"});", null);
                    }
                });
                final String autoClickJs = "(function(){if(window.__evAuto)return;window.__evAuto=1;var norm=function(s){return String(s||'').normalize('NFD').replace(/[\\u0300-\\u036f]/g,'').replace(/\\u0111/g,'d').replace(/\\u0110/g,'d').trim().toLowerCase();};var kw=['tham gia','nhan ngay','nhan ma','lay ma','san ngay','luu','dong y','xac nhan','bat dau','mo ngay'];var n=0;var t=setInterval(function(){if(++n>40){clearInterval(t);return;}var els=document.querySelectorAll('button,a,div[role=\"button\"],span,div');for(var i=0;i<els.length;i++){var el=els[i];if(el.children&&el.children.length>2)continue;var txt=norm(el.innerText||el.textContent);if(txt.length>0&&txt.length<30&&kw.some(function(k){return txt===k||txt.indexOf(k)>=0;})){var r=el.getBoundingClientRect();if(r.width>20&&r.height>15&&r.top>=0&&r.top<window.innerHeight){el.click();break;}}}},1000);})();";
                ev.setWebViewClient(new android.webkit.WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(android.webkit.WebView view, android.webkit.WebResourceRequest req) {
                        String u = req.getUrl() != null ? req.getUrl().toString() : "";
                        return !u.startsWith("http");
                    }
                    @Override
                    public void onPageFinished(android.webkit.WebView view, String url) {
                        if (url != null && url.contains("shopee.vn")) view.evaluateJavascript(autoClickJs, null);
                    }
                });
                ev.loadUrl(finalUrl);
            });
            return;
        }
        if ("fetch_orders".equals(serviceId)) {
            String ck = "";
            try { ck = new JSONObject(payloadJson != null ? payloadJson : "{}").optString("cookie", "").trim(); } catch (Exception ignored) {}
            if (!ck.isEmpty() && !ck.contains("=")) ck = "SPC_ST=" + ck;
            final String finalCk = ck;
            runOnUiThread(() -> {
                final android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                cm.setAcceptCookie(true);
                for (String part : finalCk.split(";")) {
                    String t = part.trim();
                    if (!t.isEmpty()) cm.setCookie("https://shopee.vn", t + "; Domain=.shopee.vn; Path=/");
                }
                cm.flush();
                final android.webkit.WebView hv = new android.webkit.WebView(MainActivity.this);
                hv.getSettings().setJavaScriptEnabled(true);
                hv.getSettings().setDomStorageEnabled(true);
                String ua = hv.getSettings().getUserAgentString(); if (ua != null) hv.getSettings().setUserAgentString(ua.replace("; wv", ""));
                cm.setAcceptThirdPartyCookies(hv, true);
                hv.setAlpha(0.01f);
                final android.view.ViewGroup root = findViewById(android.R.id.content);
                if (root != null) root.addView(hv, 0, new android.widget.FrameLayout.LayoutParams(-1, -1));
                final boolean[] done = {false};
                final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                final java.util.function.Consumer<String> finish = (resJson) -> {
                    if (done[0]) return;
                    done[0] = true;
                    h.post(() -> {
                        try { if (root != null) root.removeView(hv); hv.destroy(); } catch (Exception ignored) {}
                        if (webView != null) {
                            String jsCall = "window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult("
                                    + JSONObject.quote(callbackId != null ? callbackId : "") + ", " + resJson + ");";
                            webView.evaluateJavascript(jsCall, null);
                        }
                    });
                };
                hv.addJavascriptInterface(new Object() {
                    @android.webkit.JavascriptInterface
                    public void onDone(String resJson) { finish.accept(resJson); }
                }, "TrackBridge");
                final String hookJs = "(function(){if(window.__tkHook)return;window.__tkHook=1;function handle(txt){try{const j=JSON.parse(txt);const list=(j&&j.data&&(j.data.details_list||(j.data.order_data&&j.data.order_data.details_list)))||[];if(!j||(!list.length&&j.error===undefined))return;const orders=list.map(it=>{const ic=it.info_card||{},sh=it.shipping||{},tr=sh.tracking_info||{},oid=String(ic.order_id||''),its=(ic.order_list_cards&&ic.order_list_cards[0]&&ic.order_list_cards[0].items)||[];return{code:'SP'+oid,name:(its[0]&&its[0].name)||('Don Shopee #'+oid),img:its[0]&&its[0].image?'https://down-vn.img.susercontent.com/file/'+its[0].image:'',cod:Math.round((ic.final_total||0)/100000),desc:tr.description||'Cho cap nhat',status:it.list_type===3?'delivered':'shipping'};});TrackBridge.onDone(JSON.stringify({ok:orders.length>0||j.error===0,orders:orders,message:orders.length?'Da tai '+orders.length+' don Shopee.':'Shopee: '+(j.error||'Khong co don')}));}catch(e){}}const of=window.fetch;if(of){window.fetch=function(...a){const u=String((a[0]&&a[0].url)||a[0]||'');return of.apply(this,a).then(r=>{if((u.includes('get_order_list')||u.includes('get_all_order_and_checkout_list')))r.clone().text().then(handle);return r;});};}const oo=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){this.__u=String(u||'');return oo.apply(this,arguments);};const os=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.send=function(){this.addEventListener('load',function(){if(this.__u&&this.__(u.includes('get_order_list')||u.includes('get_all_order_and_checkout_list')))handle(this.responseText);});return os.apply(this,arguments);};})();";
                hv.setWebViewClient(new android.webkit.WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(android.webkit.WebView view, android.webkit.WebResourceRequest req) {
                        String u = req.getUrl() != null ? req.getUrl().toString() : "";
                        return !u.startsWith("http");
                    }
                    @Override
                    public void onPageStarted(android.webkit.WebView view, String url, android.graphics.Bitmap favicon) {
                        if (done[0] || url == null) return;
                        if (url.contains("/buyer/login")) {
                            finish.accept("{\"ok\":false,\"message\":\"Shopee yeu cau dang nhap lai (Cookie thieu hoac het han)\"}");
                            return;
                        }
                        if (url.contains("/verify/")) {
                            hv.setAlpha(1.0f); hv.bringToFront();
                            return;
                        }
                        view.evaluateJavascript(hookJs, null);
                    }
                    @Override
                    public void onPageFinished(android.webkit.WebView view, String url) {
                        if (!done[0] && url != null && url.contains("/verify/")) { hv.setAlpha(1.0f); hv.bringToFront(); } if (!done[0] && url != null && url.contains("shopee.vn")) view.evaluateJavascript(hookJs, null);
                    }
                });
                hv.loadUrl("https://shopee.vn/user/purchase/");
                h.postDelayed(() -> finish.accept("{\"ok\":false,\"message\":\"Het thoi gian tai don (URL: " + (hv.getUrl() != null ? hv.getUrl() : "") + ")\"}"), 25000);
            });
            return;
        }
            qrExecutor.execute(() -> {
                JSONObject result = ShopeeCookieSuiteClient.runService(serviceId, payloadJson, customEndpoint);
                final String jsCall = "window.__onAndroidCookieServiceResult && window.__onAndroidCookieServiceResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + result.toString()
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }

        @JavascriptInterface
        public void confirmQrLogin(String cookieInput, String qrInput, String customEndpoint, String callbackId) {
            qrExecutor.execute(() -> {
                JSONObject result = ShopeeQrLoginClient.confirmQrLogin(cookieInput, qrInput, customEndpoint);
                final String jsCall = "window.__onAndroidQrLoginResult && window.__onAndroidQrLoginResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + result.toString()
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }

        @JavascriptInterface
        public void scanNewUserVouchers(String cookie, String keywordsCsv, String callbackId) {
            voucherExecutor.execute(() -> {
                JSONObject result = ShopeeVoucherClient.scanNewUserVouchers(cookie, keywordsCsv);
                final String jsCall = "window.__onAndroidVoucherScanResult && window.__onAndroidVoucherScanResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + result.toString()
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }

        @JavascriptInterface
        public void saveVoucher(String cookie, String voucherInput, String callbackId) {
            voucherExecutor.execute(() -> {
                JSONObject result = ShopeeVoucherClient.saveVoucher(cookie, voucherInput);
                final String jsCall = "window.__onAndroidVoucherResult && window.__onAndroidVoucherResult("
                        + JSONObject.quote(callbackId != null ? callbackId : "")
                        + ", "
                        + result.toString()
                        + ");";
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(jsCall, null);
                    }
                });
            });
        }
    }

    public class AndroidNotificationBridge {
        private final Context context;

        public AndroidNotificationBridge(Context context) {
            this.context = context;
        }

        @JavascriptInterface
        public boolean isNotificationEnabled() {
            return NotificationManagerCompat.from(context).areNotificationsEnabled();
        }

        @JavascriptInterface
        public void requestPermission() {
            runOnUiThread(() -> requestNotificationPermissionIfNeeded());
        }

        @JavascriptInterface
        public void playAlertSound() {
            runOnUiThread(() -> playCustomSoundInternal());
        }

        @JavascriptInterface
        public void sendNotification(String title, String body, String tag, boolean isUrgent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) {
                runOnUiThread(() -> requestNotificationPermissionIfNeeded());
                return;
            }

            Intent openIntent = new Intent(context, MainActivity.class);
            openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pendingIntent = PendingIntent.getActivity(
                    context,
                    (tag != null ? tag.hashCode() : 0),
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            int icon = isUrgent ? android.R.drawable.ic_dialog_alert : android.R.drawable.ic_dialog_info;
            Uri soundUri = getCustomAlertSoundUri();

            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ALERT_ID)
                    .setSmallIcon(icon)
                    .setContentTitle(title != null ? title : "TrackVN Live")
                    .setContentText(body != null ? body : "")
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(body != null ? body : ""))
                    .setPriority(isUrgent ? NotificationCompat.PRIORITY_MAX : NotificationCompat.PRIORITY_HIGH)
                    .setSound(soundUri)
                    .setDefaults(NotificationCompat.DEFAULT_VIBRATE | NotificationCompat.DEFAULT_LIGHTS)
                    .setAutoCancel(true)
                    .setContentIntent(pendingIntent);

            int notifyId = (tag != null && !tag.isEmpty())
                    ? Math.abs(tag.hashCode()) + 2000
                    : (int) (System.currentTimeMillis() % 100000) + 2000;

            NotificationManagerCompat.from(context).notify(notifyId, builder.build());
        }
    }
}
