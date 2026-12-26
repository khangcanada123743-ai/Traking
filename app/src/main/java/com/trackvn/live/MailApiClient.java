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

public class MailApiClient {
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

    private static String extractEmailAddress(String text) {
        if (text == null) return "";
        Matcher m = Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}").matcher(text);
        return m.find() ? m.group(0) : "";
    }

    private static String extractOtpCode(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        Matcher m6 = Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)").matcher(text);
        if (m6.find()) return m6.group(1);
        Matcher mAny = Pattern.compile("(?<!\\d)(\\d{4,8})(?!\\d)").matcher(text);
        if (mAny.find()) return mAny.group(1);
        return "";
    }

    private static String extractVerifyLink(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        Matcher m = Pattern.compile("https?://[^\\s\"'<>]+").matcher(text);
        while (m.find()) {
            String link = m.group(0);
            String lower = link.toLowerCase(Locale.ROOT);
            if (lower.contains("verify") || lower.contains("confirm") || lower.contains("activate") || lower.contains("token") || lower.contains("shopee")) {
                return link;
            }
        }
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
                out.put("message", "URL API thuê Mail không hợp lệ (phải bắt đầu bằng http:// hoặc https://).");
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
            Object parsedRoot = null;
            if (rawBody.startsWith("{")) {
                parsedRoot = new JSONObject(rawBody);
                out.put("json", parsedRoot);
            } else if (rawBody.startsWith("[")) {
                parsedRoot = new JSONArray(rawBody);
                out.put("jsonArray", parsedRoot);
            }

            if (parsedRoot != null) {
                String balance = findFirstString(parsedRoot, new String[] { "balance", "money", "credit", "so_du", "sodu", "amount" });
                String reqId = findFirstString(parsedRoot, new String[] { "request_id", "requestId", "id", "order_id", "orderId", "mail_id" });
                String email = findFirstString(parsedRoot, new String[] { "email", "mail", "address", "account", "username" });
                String password = findFirstString(parsedRoot, new String[] { "password", "pass", "pwd" });
                String subject = findFirstString(parsedRoot, new String[] { "subject", "title", "header" });
                String from = findFirstString(parsedRoot, new String[] { "from", "sender", "from_email" });
                String body = findFirstString(parsedRoot, new String[] { "textBody", "text", "body", "content", "htmlBody", "html", "fullmessage", "message_body" });
                String otp = findFirstString(parsedRoot, new String[] { "code", "otp", "value", "verify_code", "pin" });
                String msg = findFirstString(parsedRoot, new String[] { "message", "msg", "error_msg", "status" });

                // Neu email chua dang "email|password" (VD DongVanFB)
                if (email.contains("|")) {
                    String[] parts = email.split("\\|");
                    email = parts[0].trim();
                    if (password.isEmpty() && parts.length > 1) password = parts[1].trim();
                }
                if (email.isEmpty()) {
                    email = extractEmailAddress(rawBody);
                }

                if (!otp.isEmpty() && (otp.length() < 4 || otp.equals("200") || otp.equals("400") || otp.equals("404") || otp.equals("500"))) {
                    otp = "";
                }
                if (otp.isEmpty()) {
                    otp = extractOtpCode(subject + " " + body);
                }
                String verifyLink = extractVerifyLink(body);

                extracted.put("balance", balance);
                extracted.put("requestId", reqId);
                extracted.put("email", email);
                extracted.put("password", password);
                extracted.put("subject", subject);
                extracted.put("from", from);
                extracted.put("body", body);
                extracted.put("otp", otp);
                extracted.put("verifyLink", verifyLink);
                extracted.put("message", msg);
            } else {
                String email = extractEmailAddress(rawBody);
                String password = "";
                if (rawBody.contains("|") && !email.isEmpty()) {
                    String[] parts = rawBody.split("\\|");
                    if (parts.length >= 2) password = parts[1].trim();
                }
                extracted.put("email", email);
                extracted.put("password", password);
                extracted.put("body", rawBody);
                extracted.put("otp", extractOtpCode(rawBody));
                extracted.put("verifyLink", extractVerifyLink(rawBody));
                extracted.put("message", rawBody);
            }

            out.put("extracted", extracted);
            String finalMsg = extracted.optString("message", "");
            out.put("message", !finalMsg.isEmpty() ? finalMsg : ("HTTP " + code));
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("httpCode", 0);
                out.put("message", "Lỗi kết nối API thuê Mail: " + e.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }
}
