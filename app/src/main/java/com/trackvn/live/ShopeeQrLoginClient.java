package com.trackvn.live;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Base64;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ShopeeQrLoginClient {
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";

    // Endpoint mac dinh (Shopee co the thay doi tuy phien ban hoac bat buoc chu ky anti-bot).
    // Nguoi dung co the tu dien Custom Endpoint / Server Node.js trung gian trong giao dien.
    private static final String[] DEFAULT_QR_CONFIRM_ENDPOINTS = new String[] {
            "https://shopee.vn/api/v2/authentication/qrcode_login_confirm",
            "https://shopee.vn/api/v2/authentication/qrcode_scan"
    };

    private static String randomCsrfToken() {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        SecureRandom rng = new SecureRandom();
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < 32; i++) {
            sb.append(chars.charAt(rng.nextInt(chars.length())));
        }
        return sb.toString();
    }

    private static String extractCookieValue(String cookie, String name) {
        if (cookie == null || name == null) return "";
        Matcher m = Pattern.compile("(?:^|;\\s*)" + Pattern.quote(name) + "=([^;\\s]+)").matcher(cookie);
        return m.find() ? m.group(1) : "";
    }

    public static JSONObject parseCookieInput(String rawInput) {
        JSONObject info = new JSONObject();
        try {
            String raw = rawInput == null ? "" : rawInput.trim();
            String cookie = raw;
            String usernameHint = "";
            String formatType = "unknown";

            if (raw.contains("|")) {
                String[] parts = raw.split("\\|");
                StringBuilder cookieBuilder = new StringBuilder();
                for (int i = 0; i < parts.length; i++) {
                    String p = parts[i].trim();
                    if (p.isEmpty()) continue;
                    if (p.contains("SPC_") || p.contains("csrftoken=") || p.contains("=") || p.length() > 60) {
                        if (cookieBuilder.length() > 0 && !cookieBuilder.toString().endsWith(";")) {
                            cookieBuilder.append("; ");
                        }
                        cookieBuilder.append(p);
                    } else if (i == 0 && usernameHint.isEmpty()) {
                        usernameHint = p;
                    }
                }
                if (cookieBuilder.length() > 0) {
                    cookie = cookieBuilder.toString();
                }
                formatType = "user_pass_cookie";
            }

            if (!cookie.isEmpty() && !cookie.contains("=")) {
                cookie = "SPC_ST=" + cookie;
                formatType = "bare_spc_st";
            }

            String spcSt = extractCookieValue(cookie, "SPC_ST");
            String spcF = extractCookieValue(cookie, "SPC_F");
            String csrfToken = extractCookieValue(cookie, "csrftoken");
            if (csrfToken.isEmpty()) {
                csrfToken = randomCsrfToken();
                if (!cookie.isEmpty()) {
                    cookie = cookie + (cookie.endsWith(";") ? " " : "; ") + "csrftoken=" + csrfToken;
                }
            }

            if (!spcSt.isEmpty()) {
                formatType = raw.contains("|") ? "user_pass_spc_st" : "spc_st";
            } else if (!spcF.isEmpty()) {
                formatType = raw.contains("|") ? "user_pass_spc_f" : "spc_f_only";
            }

            info.put("cookie", cookie);
            info.put("spcSt", spcSt);
            info.put("spcF", spcF);
            info.put("csrfToken", csrfToken);
            info.put("usernameHint", usernameHint);
            info.put("format", formatType);
            info.put("hasSpcSt", !spcSt.isEmpty());
            info.put("hasSpcF", !spcF.isEmpty());
        } catch (Exception ignored) {}
        return info;
    }

    public static JSONObject parseQrPayload(String rawQr) {
        JSONObject info = new JSONObject();
        try {
            String text = rawQr == null ? "" : rawQr.trim();
            String qrcodeId = "";
            String token = "";
            String code = "";
            String type = "raw";

            if (text.startsWith("http://") || text.startsWith("https://")) {
                type = "url";
                Uri uri = Uri.parse(text);
                String[] idKeys = new String[] { "qrcode_id", "id", "qr_id", "qrId", "session_id" };
                for (String k : idKeys) {
                    String val = uri.getQueryParameter(k);
                    if (val != null && !val.trim().isEmpty()) {
                        qrcodeId = val.trim();
                        break;
                    }
                }
                String[] tokenKeys = new String[] { "token", "key", "signature", "sig" };
                for (String k : tokenKeys) {
                    String val = uri.getQueryParameter(k);
                    if (val != null && !val.trim().isEmpty()) {
                        token = val.trim();
                        break;
                    }
                }
                String c = uri.getQueryParameter("code");
                if (c != null && !c.trim().isEmpty()) {
                    code = c.trim();
                }
                if (qrcodeId.isEmpty() && uri.getLastPathSegment() != null && text.toLowerCase().contains("qr")) {
                    String lastSeg = uri.getLastPathSegment();
                    if (lastSeg != null && !lastSeg.contains("qrcode-verification") && lastSeg.length() >= 8) {
                        qrcodeId = lastSeg;
                    }
                }
            } else if (text.startsWith("{")) {
                type = "json";
                JSONObject obj = new JSONObject(text);
                qrcodeId = obj.optString("qrcode_id", obj.optString("id", obj.optString("qr_id", "")));
                token = obj.optString("token", obj.optString("key", ""));
                code = obj.optString("code", "");
            } else {
                qrcodeId = text;
            }

            info.put("rawUrl", text);
            info.put("type", type);
            info.put("qrcodeId", qrcodeId);
            info.put("token", token);
            info.put("code", code);
            info.put("valid", !qrcodeId.isEmpty() || !token.isEmpty() || !code.isEmpty());
        } catch (Exception ignored) {}
        return info;
    }

    // ==================== MULTI-PASS NATIVE QR DECODER (ZXING) ====================
    public static JSONObject decodeQrFromBase64(String base64Input) {
        JSONObject out = new JSONObject();
        Bitmap original = null;
        try {
            if (base64Input == null || base64Input.trim().isEmpty()) {
                out.put("ok", false);
                out.put("message", "Không có dữ liệu ảnh để quét mã QR.");
                return out;
            }
            String cleanB64 = base64Input.trim();
            int commaIdx = cleanB64.indexOf(',');
            if (cleanB64.startsWith("data:") && commaIdx > 0) {
                cleanB64 = cleanB64.substring(commaIdx + 1);
            }
            byte[] bytes = Base64.decode(cleanB64, Base64.DEFAULT);

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);

            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            int sampleSize = 1;
            while (maxDim / sampleSize > 1800) {
                sampleSize *= 2;
            }

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sampleSize;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            original = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);

            if (original == null) {
                out.put("ok", false);
                out.put("message", "Không thể đọc tệp ảnh. Vui lòng chọn ảnh PNG/JPG hợp lệ.");
                return out;
            }

            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
            hints.put(DecodeHintType.ALSO_INVERTED, Boolean.TRUE);
            hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));

            MultiFormatReader reader = new MultiFormatReader();
            reader.setHints(hints);

            String decodedText = null;
            String matchedPass = "";

            // Pass 1: Full image (Hybrid + GlobalHistogram)
            decodedText = tryDecodeBitmap(reader, original, false);
            if (decodedText != null) matchedPass = "full_original";

            // Pass 2: Full image with high-contrast enhancement
            if (decodedText == null) {
                decodedText = tryDecodeBitmap(reader, original, true);
                if (decodedText != null) matchedPass = "full_enhanced_contrast";
            }

            // Pass 3: Multi-layer crops (phone screenshots often contain bars & padding around QR)
            if (decodedText == null) {
                float[][] crops = new float[][] {
                        { 0.10f, 0.10f, 0.80f, 0.80f },
                        { 0.15f, 0.18f, 0.70f, 0.64f },
                        { 0.20f, 0.22f, 0.60f, 0.56f },
                        { 0.05f, 0.20f, 0.90f, 0.55f },
                        { 0.15f, 0.30f, 0.70f, 0.55f },
                        { 0.15f, 0.05f, 0.70f, 0.50f }
                };
                int w = original.getWidth();
                int h = original.getHeight();
                for (int i = 0; i < crops.length && decodedText == null; i++) {
                    int cx = Math.max(0, Math.round(w * crops[i][0]));
                    int cy = Math.max(0, Math.round(h * crops[i][1]));
                    int cw = Math.min(w - cx, Math.round(w * crops[i][2]));
                    int ch = Math.min(h - cy, Math.round(h * crops[i][3]));
                    if (cw < 40 || ch < 40) continue;

                    Bitmap cropped = Bitmap.createBitmap(original, cx, cy, cw, ch);
                    try {
                        decodedText = tryDecodeBitmap(reader, cropped, false);
                        if (decodedText != null) {
                            matchedPass = "crop_" + (i + 1) + "_raw";
                            break;
                        }
                        decodedText = tryDecodeBitmap(reader, cropped, true);
                        if (decodedText != null) {
                            matchedPass = "crop_" + (i + 1) + "_enhanced";
                            break;
                        }
                    } finally {
                        if (cropped != original) cropped.recycle();
                    }
                }
            }

            // Pass 4: Retry with any barcode format (in case QR variant wasn't caught)
            if (decodedText == null) {
                Map<DecodeHintType, Object> allHints = new EnumMap<>(DecodeHintType.class);
                allHints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
                allHints.put(DecodeHintType.ALSO_INVERTED, Boolean.TRUE);
                reader.setHints(allHints);
                decodedText = tryDecodeBitmap(reader, original, true);
                if (decodedText != null) matchedPass = "all_formats_enhanced";
            }

            if (decodedText != null && !decodedText.trim().isEmpty()) {
                out.put("ok", true);
                out.put("text", decodedText.trim());
                out.put("pass", matchedPass);
                out.put("width", original.getWidth());
                out.put("height", original.getHeight());
                out.put("parsed", parseQrPayload(decodedText));
                out.put("message", "Đã giải mã QR thành công (" + matchedPass + ")!");
            } else {
                out.put("ok", false);
                out.put("width", original.getWidth());
                out.put("height", original.getHeight());
                out.put("message", "Không tìm thấy mã QR rõ nét trong ảnh. Hãy cắt sát vùng mã QR hoặc dán trực tiếp đường link Universal QR.");
            }
        } catch (Throwable t) {
            try {
                out.put("ok", false);
                out.put("message", "Lỗi giải mã ảnh QR: " + t.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (original != null) original.recycle();
        }
        return out;
    }

    private static String tryDecodeBitmap(MultiFormatReader reader, Bitmap bmp, boolean enhanceContrast) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);

        if (enhanceContrast) {
            long sum = 0;
            int step = Math.max(1, pixels.length / 10000);
            int sampled = 0;
            for (int i = 0; i < pixels.length; i += step) {
                int p = pixels[i];
                int lum = (((p >> 16) & 0xFF) * 299 + ((p >> 8) & 0xFF) * 587 + (p & 0xFF) * 114) / 1000;
                sum += lum;
                sampled++;
            }
            int mean = sampled > 0 ? (int) (sum / sampled) : 128;
            int threshold = Math.max(60, Math.min(200, mean - 8));
            for (int i = 0; i < pixels.length; i++) {
                int p = pixels[i];
                int lum = (((p >> 16) & 0xFF) * 299 + ((p >> 8) & 0xFF) * 587 + (p & 0xFF) * 114) / 1000;
                pixels[i] = lum < threshold ? 0xFF000000 : 0xFFFFFFFF;
            }
        }

        LuminanceSource source = new RGBLuminanceSource(w, h, pixels);
        try {
            BinaryBitmap hybrid = new BinaryBitmap(new HybridBinarizer(source));
            Result r = reader.decodeWithState(hybrid);
            reader.reset();
            return r.getText();
        } catch (NotFoundException ignored) {
            reader.reset();
        }
        try {
            BinaryBitmap global = new BinaryBitmap(new GlobalHistogramBinarizer(source));
            Result r = reader.decodeWithState(global);
            reader.reset();
            return r.getText();
        } catch (NotFoundException ignored) {
            reader.reset();
        }
        return null;
    }

    // ==================== QR LOGIN CONFIRMATION REQUEST ====================
    public static JSONObject confirmQrLogin(String rawCookieInput, String rawQrInput, String customEndpointUrl) {
        JSONObject out = new JSONObject();
        try {
            JSONObject cookieInfo = parseCookieInput(rawCookieInput);
            JSONObject qrInfo = parseQrPayload(rawQrInput);

            String cookie = cookieInfo.optString("cookie", "");
            String spcSt = cookieInfo.optString("spcSt", "");
            String spcF = cookieInfo.optString("spcF", "");
            String csrfToken = cookieInfo.optString("csrfToken", "");
            String qrId = qrInfo.optString("qrcodeId", "");
            String qrToken = qrInfo.optString("token", "");
            String qrCode = qrInfo.optString("code", "");
            String qrUrl = qrInfo.optString("rawUrl", "");

            out.put("cookieFormat", cookieInfo.optString("format", "unknown"));
            out.put("qrcodeId", qrId);
            out.put("qrType", qrInfo.optString("type", "raw"));

            if (cookie.isEmpty()) {
                out.put("ok", false);
                out.put("status", "invalid_input");
                out.put("message", "Vui lòng nhập Cookie Shopee (SPC_ST=... hoặc user|pass|SPC_F=...).");
                return out;
            }
            if (qrUrl.isEmpty()) {
                out.put("ok", false);
                out.put("status", "invalid_input");
                out.put("message", "Vui lòng tải ảnh mã QR hoặc dán link Universal QR.");
                return out;
            }

            String customEp = customEndpointUrl == null ? "" : customEndpointUrl.trim();
            String[] endpoints = (!customEp.isEmpty()) ? new String[] { customEp } : DEFAULT_QR_CONFIRM_ENDPOINTS;

            if (spcSt.isEmpty() && !spcF.isEmpty() && customEp.isEmpty()) {
                out.put("ok", false);
                out.put("status", "need_spc_st");
                out.put("message", "Đã nhận SPC_F nhưng Shopee thường yêu cầu phiên SPC_ST để xác nhận QR trực tiếp. Hãy nhập SPC_ST=... hoặc cấu hình Server API trung gian (hỗ trợ F -> ST) ở mục Cấu hình nâng cao.");
                return out;
            }

            int lastHttpCode = 0;
            String lastRespMsg = "";
            String usedEndpoint = "";

            for (String endpoint : endpoints) {
                HttpURLConnection conn = null;
                try {
                    usedEndpoint = endpoint;
                    JSONObject payload = new JSONObject();
                    if (!qrId.isEmpty()) payload.put("qrcode_id", qrId);
                    if (!qrToken.isEmpty()) payload.put("token", qrToken);
                    if (!qrCode.isEmpty()) payload.put("code", qrCode);
                    payload.put("qr_url", qrUrl);
                    payload.put("source", "trackvn_apk");
                    if (!customEp.isEmpty()) {
                        payload.put("cookie", cookie);
                        payload.put("spc_st", spcSt);
                        payload.put("spc_f", spcF);
                        payload.put("raw_cookie_input", rawCookieInput == null ? "" : rawCookieInput.trim());
                    }

                    conn = (HttpURLConnection) new URL(endpoint).openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(15000);
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.setRequestProperty("Accept", "application/json");
                    conn.setRequestProperty("User-Agent", USER_AGENT);
                    if (customEp.isEmpty()) {
                        conn.setRequestProperty("Cookie", cookie);
                        conn.setRequestProperty("x-csrftoken", csrfToken);
                        conn.setRequestProperty("x-api-source", "pc");
                        conn.setRequestProperty("x-shopee-language", "vi");
                        conn.setRequestProperty("x-requested-with", "XMLHttpRequest");
                        conn.setRequestProperty("Origin", "https://shopee.vn");
                        conn.setRequestProperty("Referer", "https://shopee.vn/buyer/login/qr");
                    }

                    byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(bodyBytes);
                    }

                    lastHttpCode = conn.getResponseCode();
                    InputStream is = (lastHttpCode >= 200 && lastHttpCode < 400) ? conn.getInputStream() : conn.getErrorStream();
                    StringBuilder respSb = new StringBuilder();
                    if (is != null) {
                        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                            String line;
                            while ((line = br.readLine()) != null) {
                                respSb.append(line);
                            }
                        }
                    }

                    String respText = respSb.toString().trim();
                    if (respText.startsWith("{")) {
                        JSONObject json = new JSONObject(respText);
                        int err = json.has("error") ? json.optInt("error", -1) : (json.optBoolean("ok", false) ? 0 : -1);
                        String msg = json.optString("error_msg", json.optString("message", ""));
                        if (lastHttpCode >= 200 && lastHttpCode < 300 && (err == 0 || json.optBoolean("ok", false))) {
                            out.put("ok", true);
                            out.put("status", "confirmed");
                            out.put("httpCode", lastHttpCode);
                            out.put("endpoint", endpoint);
                            out.put("raw", json);
                            out.put("message", (msg != null && !msg.isEmpty() && !"null".equalsIgnoreCase(msg))
                                    ? msg
                                    : "Xác nhận đăng nhập bằng mã QR thành công!");
                            return out;
                        }
                        lastRespMsg = (msg != null && !msg.isEmpty() && !"null".equalsIgnoreCase(msg))
                                ? msg
                                : ("Mã lỗi " + err + " (HTTP " + lastHttpCode + ")");
                        out.put("raw", json);
                        if (lastHttpCode == 403) {
                            lastRespMsg = "Shopee chặn yêu cầu trực tiếp (HTTP 403 / Anti-bot). Kiểm tra Cookie SPC_ST hoặc dùng Server API trung gian ở Cấu hình nâng cao.";
                        }
                        // Nếu dùng custom endpoint thì trả về luôn
                        if (!customEp.isEmpty()) break;
                    } else {
                        lastRespMsg = "Phản hồi không phải JSON từ " + endpoint + " (HTTP " + lastHttpCode + ").";
                    }
                } catch (Exception e) {
                    lastRespMsg = "Lỗi kết nối: " + e.getMessage();
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }

            out.put("ok", false);
            out.put("status", lastHttpCode == 403 ? "blocked" : (lastHttpCode == 404 ? "endpoint_changed" : "failed"));
            out.put("httpCode", lastHttpCode);
            out.put("endpoint", usedEndpoint);
            out.put("message", lastRespMsg.isEmpty()
                    ? "Không thể xác nhận đăng nhập QR. Vui lòng kiểm tra mã QR (còn hạn hay không) và Cookie."
                    : lastRespMsg);
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("status", "error");
                out.put("message", "Lỗi xử lý yêu cầu QR Login: " + e.getMessage());
            } catch (Exception ignored) {}
        }
        return out;
    }
}
