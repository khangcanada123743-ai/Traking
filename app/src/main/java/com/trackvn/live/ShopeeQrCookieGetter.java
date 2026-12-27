package com.trackvn.live;

import android.graphics.Bitmap;
import android.util.Base64;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class ShopeeQrCookieGetter {
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";
    private static final String URL_GEN_QR = "https://shopee.vn/api/v2/authentication/gen_qrcode";
    private static final String URL_CHECK_QR = "https://shopee.vn/api/v2/authentication/qrcode_status?qrcode_id=";

    private static String renderQrPngDataUrl(String content, int size) {
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.MARGIN, 1);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(content, BarcodeFormat.QR_CODE, size, size, hints);
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    bmp.setPixel(x, y, matrix.get(x, y) ? 0xFF0F172A : 0xFFFFFFFF);
                }
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos);
            bmp.recycle();
            return "data:image/png;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    private static String extractSetCookies(HttpURLConnection conn) {
        StringBuilder sb = new StringBuilder();
        Map<String, List<String>> headers = conn.getHeaderFields();
        if (headers == null) return "";
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            String key = entry.getKey();
            if (key != null && key.equalsIgnoreCase("Set-Cookie") && entry.getValue() != null) {
                for (String val : entry.getValue()) {
                    if (val == null) continue;
                    String pair = val.split(";")[0].trim();
                    if (!pair.isEmpty()) {
                        if (sb.length() > 0) sb.append("; ");
                        sb.append(pair);
                    }
                }
            }
        }
        return sb.toString();
    }

    public static JSONObject generateQr(String customEndpoint) {
        JSONObject out = new JSONObject();
        HttpURLConnection conn = null;
        try {
            String ep = (customEndpoint != null && !customEndpoint.trim().isEmpty())
                    ? customEndpoint.trim() + (customEndpoint.contains("?") ? "&action=gen" : "?action=gen")
                    : URL_GEN_QR;

            conn = (HttpURLConnection) new URL(ep).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Referer", "https://shopee.vn/buyer/login/qr");

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
            }
            String body = sb.toString().trim();
            if (body.startsWith("{")) {
                JSONObject json = new JSONObject(body);
                JSONObject data = json.optJSONObject("data");
                String qrcodeId = data != null ? data.optString("qrcode_id", "") : json.optString("qrcode_id", "");
                String qrcodeBase64 = data != null ? data.optString("qrcode_base64", "") : json.optString("qrcode_base64", "");

                if (!qrcodeId.isEmpty()) {
                    String imgDataUrl;
                    if (!qrcodeBase64.isEmpty()) {
                        imgDataUrl = qrcodeBase64.startsWith("data:") ? qrcodeBase64 : ("data:image/png;base64," + qrcodeBase64);
                    } else {
                        String qrLink = "https://shopee.vn/universal-link/qrcode-verification?id=" + URLEncoder.encode(qrcodeId, "UTF-8");
                        imgDataUrl = renderQrPngDataUrl(qrLink, 420);
                    }
                    out.put("ok", true);
                    out.put("qrcodeId", qrcodeId);
                    out.put("qrImage", imgDataUrl);
                    out.put("qrLink", "https://shopee.vn/universal-link/qrcode-verification?id=" + qrcodeId);
                    out.put("message", "Đã tạo mã QR! Hãy mở app Shopee quét mã để lấy Cookie.");
                    return out;
                }
                out.put("ok", false);
                out.put("httpCode", code);
                out.put("message", json.optString("error_msg", "Không tạo được mã QR từ Shopee (HTTP " + code + ")."));
                return out;
            }
            out.put("ok", false);
            out.put("httpCode", code);
            out.put("message", "Shopee phản hồi không hợp lệ (HTTP " + code + "). Có thể cần Server API trung gian.");
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("message", "Lỗi kết nối tạo QR: " + e.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }

    public static JSONObject checkQrStatus(String qrcodeId, String customEndpoint) {
        JSONObject out = new JSONObject();
        HttpURLConnection conn = null;
        try {
            if (qrcodeId == null || qrcodeId.trim().isEmpty()) {
                out.put("ok", false);
                out.put("status", "INVALID");
                out.put("message", "Thiếu qrcode_id.");
                return out;
            }
            String ep = (customEndpoint != null && !customEndpoint.trim().isEmpty())
                    ? customEndpoint.trim() + (customEndpoint.contains("?") ? "&action=status&qrcode_id=" : "?action=status&qrcode_id=") + URLEncoder.encode(qrcodeId.trim(), "UTF-8")
                    : URL_CHECK_QR + URLEncoder.encode(qrcodeId.trim(), "UTF-8");

            conn = (HttpURLConnection) new URL(ep).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Referer", "https://shopee.vn/buyer/login/qr");

            int code = conn.getResponseCode();
            String setCookies = extractSetCookies(conn);
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
            }
            String body = sb.toString().trim();
            if (body.startsWith("{")) {
                JSONObject json = new JSONObject(body);
                JSONObject data = json.optJSONObject("data");
                String status = data != null ? data.optString("status", "WAITING") : json.optString("status", "WAITING");
                String cookieStr = data != null ? data.optString("cookie", "") : json.optString("cookie", "");
                if (cookieStr.isEmpty()) cookieStr = setCookies;
                    if ("CONFIRMED".equalsIgnoreCase(status)) {
                        String qrToken = data != null ? data.optString("qrcode_token", "") : json.optString("qrcode_token", "");
                        if (!qrToken.isEmpty()) {
                            java.net.HttpURLConnection lc = null;
                            try {
                                lc = (java.net.HttpURLConnection) new java.net.URL("https://shopee.vn/api/v2/authentication/qrcode_login").openConnection();
                                lc.setRequestMethod("POST");
                                lc.setDoOutput(true);
                                lc.setConnectTimeout(15000);
                                lc.setReadTimeout(15000);
                                lc.setRequestProperty("Content-Type", "application/json");
                                lc.setRequestProperty("Accept", "application/json");
                                lc.setRequestProperty("User-Agent", USER_AGENT);
                                lc.setRequestProperty("Referer", "https://shopee.vn/buyer/login/qr");
                                lc.setRequestProperty("Origin", "https://shopee.vn");
                                if (setCookies != null && !setCookies.isEmpty()) lc.setRequestProperty("Cookie", setCookies);
                                String payload = "{\"qrcode_token\":\"" + qrToken + "\",\"device_sz_fingerprint\":\"\",\"client_identifier\":{\"security_device_fingerprint\":\"\"}}";
                                try (java.io.OutputStream os = lc.getOutputStream()) {
                                    os.write(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                                }
                                lc.getResponseCode();
                                String loginCk = extractSetCookies(lc);
                                if (loginCk != null && !loginCk.isEmpty()) cookieStr = loginCk;
                            } catch (Exception ignored) {
                            } finally {
                                if (lc != null) lc.disconnect();
                            }
                        }
                        java.util.regex.Matcher mSt = java.util.regex.Pattern.compile("SPC_ST=[^;\\s]+").matcher(cookieStr);
                        if (mSt.find()) cookieStr = mSt.group();
                    }

                out.put("ok", true);
                out.put("status", status);
                out.put("cookie", cookieStr);
                out.put("httpCode", code);
                if ("CONFIRMED".equalsIgnoreCase(status)) {
                    out.put("message", !cookieStr.isEmpty()
                            ? "Quét QR thành công! Đã lấy được Cookie Shopee."
                            : "Đã xác nhận trên Shopee nhưng phản hồi không kèm Set-Cookie (dùng Server trung gian để lấy SPC_ST).");
                } else if ("SCANNED".equalsIgnoreCase(status)) {
                    out.put("message", "Đã quét mã! Vui lòng bấm Xác nhận trên app Shopee...");
                } else if ("EXPIRED".equalsIgnoreCase(status)) {
                    out.put("message", "Mã QR đã hết hạn. Hãy bấm Tạo mã QR mới.");
                } else if ("CANCELED".equalsIgnoreCase(status)) {
                    out.put("message", "Bạn đã hủy đăng nhập trên app Shopee.");
                } else {
                    out.put("message", "Đang chờ quét mã QR...");
                }
                return out;
            }
            out.put("ok", false);
            out.put("status", "ERROR");
            out.put("httpCode", code);
            out.put("message", "Phản hồi kiểm tra QR không hợp lệ (HTTP " + code + ").");
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("status", "ERROR");
                out.put("message", "Lỗi kiểm tra trạng thái QR: " + e.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }
}
