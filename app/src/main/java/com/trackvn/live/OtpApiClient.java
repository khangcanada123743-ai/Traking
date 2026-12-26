package com.trackvn.live;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class OtpApiClient {
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";

    private static String findFirstString(Object node, String[] keys) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            for (String wanted : keys) {
                Iterator<String> it = obj.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    if (k.equalsIgnoreCase(wanted)) {
                        Object v = obj.opt(k);
                        if (v != null && v != JSONObject.NULL && !(v instanceof JSONObject) && !(v instanceof JSONArray)) {
                            String s = String.valueOf(v).trim();
                            if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
                        }
                    }
                }
            }
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                Object child = obj.opt(it.next());
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    String found = findFirstString(child, keys);
                    if (!found.isEmpty()) return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                String found = findFirstString(arr.opt(i), keys);
                if (!found.isEmpty()) return found;
            }
        }
        return "";
    }

    private static String extractOtpFromSms(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        // Uu tien ma 6 so (Shopee) hoac 4-8 so
        Matcher m6 = Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)").matcher(text);
        if (m6.find()) return m6.group(1);
        Matcher mAny = Pattern.compile("(?<!\\d)(\\d{4,8})(?!\\d)").matcher(text);
        if (mAny.find()) return mAny.group(1);
        return "";
    }

    public static JSONObject executeRequest(String method, String urlStr, String headersJsonStr, String bodyStr) {
        JSONObject out = new JSONObject();
        HttpURLConnection conn = null;
        try {
            String targetUrl = urlStr == null ? "" : urlStr.trim();
            if (targetUrl.isEmpty() || (!targetUrl.startsWith("http://") && !targetUrl.startsWith("https://"))) {
                out.put("ok", false);
                out.put("httpCode", 0);
                out.put("message", "URL API không hợp lệ (phải bắt đầu bằng http:// hoặc https://).");
                return out;
            }

            String httpMethod = (method != null && !method.trim().isEmpty())
                    ? method.trim().toUpperCase(Locale.ROOT)
                    : "GET";

            conn = (HttpURLConnection) new URL(targetUrl).openConnection();
            conn.setRequestMethod(httpMethod);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("User-Agent", USER_AGENT);

            if (headersJsonStr != null && !headersJsonStr.trim().isEmpty() && headersJsonStr.trim().startsWith("{")) {
                JSONObject hObj = new JSONObject(headersJsonStr.trim());
                Iterator<String> keys = hObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    String v = hObj.optString(k, "").trim();
                    if (!k.trim().isEmpty() && !v.isEmpty()) {
                        conn.setRequestProperty(k.trim(), v);
                    }
                }
            }

            if ("POST".equals(httpMethod) || "PUT".equals(httpMethod)) {
                conn.setDoOutput(true);
                String payload = bodyStr == null ? "" : bodyStr;
                if (conn.getRequestProperty("Content-Type") == null) {
                    conn.setRequestProperty("Content-Type",
                            payload.trim().startsWith("{") ? "application/json; charset=UTF-8" : "application/x-www-form-urlencoded; charset=UTF-8");
                }
                byte[] b = payload.getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(b);
                }
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
            }
            String rawBody = sb.toString().trim();

            out.put("ok", code >= 200 && code < 300);
            out.put("httpCode", code);
            out.put("rawBody", rawBody);

            JSONObject extracted = new JSONObject();
            if (rawBody.startsWith("{")) {
                JSONObject json = new JSONObject(rawBody);
                out.put("json", json);

                String balance = findFirstString(json, new String[] { "balance", "money", "credit", "so_du", "sodu", "amount", "wallet" });
                String reqId = findFirstString(json, new String[] { "request_id", "requestId", "order_id", "orderId", "session_id", "id", "Id" });
                String phone = findFirstString(json, new String[] { "re_phone_number", "phone_number", "phoneNumber", "phone", "number", "sdt", "Number", "Phone" });
                String otp = findFirstString(json, new String[] { "Code", "code", "otp", "OTP", "otp_code", "verify_code", "pin" });
                String sms = findFirstString(json, new String[] { "SmsContent", "sms_content", "sms", "Sms", "text", "content", "MessageContent" });
                String msg = findFirstString(json, new String[] { "message", "Message", "msg", "Msg", "error_msg", "description" });
                String statusStr = findFirstString(json, new String[] { "status", "Status", "state", "State" });

                // Tranh nham ma trang thai HTTP/API (VD: "200", "0", "1", "success") thanh ma OTP
                if (!otp.isEmpty() && (otp.length() < 4 || otp.equals("200") || otp.equals("400") || otp.equals("404") || otp.equals("500"))) {
                    otp = "";
                }
                if (otp.isEmpty() && !sms.isEmpty()) {
                    otp = extractOtpFromSms(sms);
                }

                extracted.put("balance", balance);
                extracted.put("requestId", reqId);
                extracted.put("phone", phone);
                extracted.put("otp", otp);
                extracted.put("sms", sms);
                extracted.put("status", statusStr);
                extracted.put("message", msg);
            } else {
                // Ho tro dang plain text (VD: ACCESS_NUMBER:12345:84987654321 hoac STATUS_OK:123456)
                if (rawBody.startsWith("ACCESS_BALANCE:")) {
                    extracted.put("balance", rawBody.substring("ACCESS_BALANCE:".length()).trim());
                } else if (rawBody.startsWith("ACCESS_NUMBER:")) {
                    String[] parts = rawBody.split(":");
                    if (parts.length >= 3) {
                        extracted.put("requestId", parts[1].trim());
                        extracted.put("phone", parts[2].trim());
                    }
                } else if (rawBody.startsWith("STATUS_OK:")) {
                    String c = rawBody.substring("STATUS_OK:".length()).trim();
                    extracted.put("otp", c);
                    extracted.put("sms", rawBody);
                } else {
                    extracted.put("sms", rawBody);
                    extracted.put("otp", extractOtpFromSms(rawBody));
                }
                extracted.put("message", rawBody);
            }

            out.put("extracted", extracted);
            String finalMsg = extracted.optString("message", "");
            out.put("message", !finalMsg.isEmpty() ? finalMsg : ("HTTP " + code));
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("httpCode", 0);
                out.put("message", "Lỗi kết nối API thuê OTP: " + e.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }
}
