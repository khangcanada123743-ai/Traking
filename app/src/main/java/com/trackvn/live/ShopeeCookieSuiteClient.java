package com.trackvn.live;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ShopeeCookieSuiteClient {
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";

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

    private static String[] normalizeCookie(String rawInput) {
        String raw = rawInput == null ? "" : rawInput.trim();
        String cookie = raw;
        if (raw.contains("|")) {
            String[] parts = raw.split("\\|");
            StringBuilder sb = new StringBuilder();
            for (String p : parts) {
                String t = p.trim();
                if (t.contains("SPC_") || t.contains("csrftoken=") || t.contains("=") || t.length() > 60) {
                    if (sb.length() > 0 && !sb.toString().endsWith(";")) sb.append("; ");
                    sb.append(t);
                }
            }
            if (sb.length() > 0) cookie = sb.toString();
        }
        if (!cookie.isEmpty() && !cookie.contains("=")) {
            cookie = "SPC_ST=" + cookie;
        }
        String csrf = extractCookieValue(cookie, "csrftoken");
        if (csrf.isEmpty()) {
            csrf = randomCsrfToken();
            if (!cookie.isEmpty()) {
                cookie = cookie + (cookie.endsWith(";") ? " " : "; ") + "csrftoken=" + csrf;
            }
        }
        return new String[] { cookie, csrf };
    }

    private static JSONObject httpRequest(String method, String urlStr, String cookie, String csrf, String jsonBody, boolean isCustom) {
        JSONObject res = new JSONObject();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            if (!isCustom) {
                if (cookie != null && !cookie.isEmpty()) conn.setRequestProperty("Cookie", cookie);
                if (csrf != null && !csrf.isEmpty()) conn.setRequestProperty("x-csrftoken", csrf);
                conn.setRequestProperty("x-api-source", "pc");
                conn.setRequestProperty("x-shopee-language", "vi");
                conn.setRequestProperty("x-requested-with", "XMLHttpRequest");
                conn.setRequestProperty("Origin", "https://shopee.vn");
                conn.setRequestProperty("Referer", "https://shopee.vn/");
            }
            if (jsonBody != null && ("POST".equals(method) || "PUT".equals(method))) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                byte[] b = jsonBody.getBytes(StandardCharsets.UTF_8);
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
            res.put("httpCode", code);
            res.put("body", sb.toString());
        } catch (Exception e) {
            try {
                res.put("httpCode", 0);
                res.put("error", e.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
        return res;
    }

    public static JSONObject runService(String serviceId, String payloadJsonStr, String customEndpoint) {
        JSONObject out = new JSONObject();
        try {
            out.put("serviceId", serviceId);
            JSONObject payload = (payloadJsonStr != null && !payloadJsonStr.trim().isEmpty())
                    ? new JSONObject(payloadJsonStr)
                    : new JSONObject();

            String customEp = customEndpoint == null ? "" : customEndpoint.trim();
            if (!customEp.isEmpty()) {
                JSONObject proxyBody = new JSONObject();
                proxyBody.put("service", serviceId);
                proxyBody.put("payload", payload);
                JSONObject resp = httpRequest("POST", customEp, null, null, proxyBody.toString(), true);
                int code = resp.optInt("httpCode", 0);
                String body = resp.optString("body", "");
                if (body.trim().startsWith("{")) {
                    JSONObject parsed = new JSONObject(body);
                    parsed.put("serviceId", serviceId);
                    parsed.put("httpCode", code);
                    return parsed;
                }
                out.put("ok", code >= 200 && code < 300);
                out.put("httpCode", code);
                out.put("message", code > 0 ? ("Server trung gian trả về HTTP " + code) : ("Lỗi kết nối server: " + resp.optString("error")));
                return out;
            }

            String rawCookie = payload.optString("cookie", "").trim();
            String[] norm = normalizeCookie(rawCookie);
            String cookie = norm[0];
            String csrf = norm[1];

            // 1. Tạo Link Mở Mã 120k (không bắt buộc cookie)
            if ("gen_link_120k".equals(serviceId)) {
                String code = payload.optString("code", "").trim();
                String promoId = payload.optString("promotionId", "").trim();
                String baseUrl = "https://shopee.vn/universal-link/voucher";
                String link;
                if (!promoId.isEmpty()) {
                    link = baseUrl + "?promotionId=" + URLEncoder.encode(promoId, "UTF-8") + "&utm_source=trackvn_120k";
                } else if (!code.isEmpty()) {
                    link = "https://shopee.vn/search?keyword=" + URLEncoder.encode(code, "UTF-8") + "&voucher_code=" + URLEncoder.encode(code, "UTF-8");
                } else {
                    link = "https://shopee.vn/m/ma-giam-gia";
                }
                out.put("ok", true);
                out.put("link", link);
                out.put("message", "Đã tạo link mở mã thành công!");
                return out;
            }

            if (cookie.isEmpty() && !"check_gtc_sll".equals(serviceId)) {
                out.put("ok", false);
                out.put("message", "Vui lòng nhập Cookie Shopee (SPC_ST=... hoặc user|pass|SPC_F=...).");
                return out;
            }

            switch (serviceId) {
                case "check_acc": {
                    JSONObject r = httpRequest("GET", "https://shopee.vn/api/v4/account/basic/get_account_info", cookie, csrf, null, false);
                    int code = r.optInt("httpCode", 0);
                    String body = r.optString("body", "");
                    if (body.trim().startsWith("{")) {
                        JSONObject j = new JSONObject(body);
                        int err = j.optInt("error", -1);
                        JSONObject data = j.optJSONObject("data");
                        if (code >= 200 && code < 300 && err == 0 && data != null) {
                            String user = data.optString("username", "");
                            String phone = data.optString("phone", "");
                            String email = data.optString("email", "");
                            out.put("ok", true);
                            out.put("data", data);
                            out.put("message", "LIVE • Acc: " + (user.isEmpty() ? "(ẩn)" : user)
                                    + (phone.isEmpty() ? "" : " | SĐT: " + phone)
                                    + (email.isEmpty() ? "" : " | Email: " + email));
                        } else {
                            out.put("ok", false);
                            out.put("message", "DIE hoặc bị chặn (HTTP " + code + ", error=" + err + ").");
                        }
                    } else {
                        out.put("ok", false);
                        out.put("message", "Không kiểm tra được tài khoản (HTTP " + code + ").");
                    }
                    return out;
                }

                case "check_coins": {
                    JSONObject r = httpRequest("GET", "https://shopee.vn/api/v4/account/get_user_coin_balance", cookie, csrf, null, false);
                    int code = r.optInt("httpCode", 0);
                    String body = r.optString("body", "");
                    if (body.trim().startsWith("{")) {
                        JSONObject j = new JSONObject(body);
                        JSONObject data = j.optJSONObject("data");
                        if (code >= 200 && code < 300 && j.optInt("error", -1) == 0 && data != null) {
                            long coins = data.optLong("available_coins", data.optLong("coin_balance", 0L));
                            out.put("ok", true);
                            out.put("coins", coins);
                            out.put("message", "Số dư Shopee Xu: " + coins + " Xu");
                        } else {
                            out.put("ok", false);
                            out.put("message", "Không lấy được số dư Xu (HTTP " + code + ").");
                        }
                    } else {
                        out.put("ok", false);
                        out.put("message", "Lỗi đọc số dư Xu (HTTP " + code + ").");
                    }
                    return out;
                }

                case "check_voucher":
                case "check_voucher_group": {
                    JSONObject r = httpRequest("GET", "https://shopee.vn/api/v2/voucher_wallet/get_all_vouchers_by_page?voucher_list_type=1&limit=40&offset=0", cookie, csrf, null, false);
                    int code = r.optInt("httpCode", 0);
                    String body = r.optString("body", "");
                    if (body.trim().startsWith("{")) {
                        JSONObject j = new JSONObject(body);
                        JSONObject data = j.optJSONObject("data");
                        JSONArray arr = data != null ? data.optJSONArray("user_voucher_list") : null;
                        int count = arr != null ? arr.length() : 0;
                        out.put("ok", code >= 200 && code < 300 && j.optInt("error", -1) == 0);
                        out.put("count", count);
                        if (arr != null) out.put("vouchers", arr);
                        out.put("message", out.optBoolean("ok")
                                ? ("Tìm thấy " + count + " voucher trong ví Shopee" + ("check_voucher_group".equals(serviceId) ? " (đã phân nhóm)." : "."))
                                : ("Không thể kiểm tra ví voucher (HTTP " + code + ")."));
                    } else {
                        out.put("ok", false);
                        out.put("message", "Lỗi kiểm tra ví voucher (HTTP " + code + ").");
                    }
                    return out;
                }

        case "fetch_orders": {
            String ck = payload.optString("cookie", "").trim(); if (ck.isEmpty()) ck = rawCookie;
            String[] nc = normalizeCookie(ck);
            JSONObject r = httpRequest("GET", "https://shopee.vn/api/v4/order/get_order_list?limit=15&list_type=6&offset=0", nc[0], nc[1], null, false);
            int code = r.optInt("httpCode", 0); JSONArray orders = new JSONArray();
            try {
                JSONObject jb = new JSONObject(r.optString("body", ""));
                JSONObject data = jb.optJSONObject("data");
                JSONArray list = data != null ? data.optJSONArray("details_list") : null;
                if (list != null) for (int i = 0; i < list.length(); i++) {
                    JSONObject it = list.optJSONObject(i); if (it == null) continue;
                    JSONObject ic = it.optJSONObject("info_card"), sh = it.optJSONObject("shipping");
                    JSONObject tr = sh != null ? sh.optJSONObject("tracking_info") : null;
                    String oid = ic != null ? String.valueOf(ic.optLong("order_id", 0)) : "";
                    long total = ic != null ? ic.optLong("final_total", 0) / 100000L : 0;
                    String pName = "Don Shopee #" + oid, pImg = "";
                    if (ic != null && ic.optJSONArray("order_list_cards") != null && ic.optJSONArray("order_list_cards").length() > 0) {
                        JSONArray its = ic.optJSONArray("order_list_cards").optJSONObject(0).optJSONArray("items");
                        if (its != null && its.length() > 0) {
                            pName = its.optJSONObject(0).optString("name", pName);
                            String h = its.optJSONObject(0).optString("image", "");
                            if (!h.isEmpty()) pImg = "https://down-vn.img.susercontent.com/file/" + h;
                        }
                    }
                    JSONObject o = new JSONObject();
                    o.put("code", "SP" + oid); o.put("name", pName); o.put("img", pImg); o.put("cod", total);
                    o.put("desc", tr != null ? tr.optString("description", "Dang cap nhat") : "Cho cap nhat");
                    o.put("status", it.optInt("list_type", 0) == 3 ? "delivered" : "shipping");
                    orders.put(o);
                }
                out.put("ok", orders.length() > 0 || jb.optInt("error", -1) == 0); out.put("orders", orders);
                out.put("message", orders.length() > 0 ? "Da tai " + orders.length() + " don Shopee." : "Loi Shopee: " + jb.optInt("error", code));
            } catch (Exception ex) { out.put("ok", false); out.put("message", "Loi doc du lieu (" + code + "): " + ex.getMessage()); }
            return out;
        }
                case "check_gtc_sll": {
                    String cookiesRaw = payload.optString("cookies", "").trim();
                    if (cookiesRaw.isEmpty()) cookiesRaw = rawCookie;
                    String[] lines = cookiesRaw.split("\\r?\\n");
                    int okCount = 0;
                    int total = 0;
                    JSONArray details = new JSONArray();
                    for (String line : lines) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty()) continue;
                        total++;
                        String[] nc = normalizeCookie(trimmed);
                        JSONObject r = httpRequest("GET", "https://shopee.vn/api/v4/order/get_order_list?limit=5&list_type=3&offset=0", nc[0], nc[1], null, false);
                        int code = r.optInt("httpCode", 0);
                        boolean alive = (code >= 200 && code < 300 && r.optString("body", "").contains("\"error\":0"));
                        if (alive) okCount++;
                        JSONObject item = new JSONObject();
                        item.put("cookiePreview", trimmed.length() > 20 ? (trimmed.substring(0, 12) + "..." + trimmed.substring(trimmed.length() - 6)) : trimmed);
                        item.put("ok", alive);
                        item.put("httpCode", code);
                        details.put(item);
                    }
                    out.put("ok", okCount > 0);
                    out.put("total", total);
                    out.put("alive", okCount);
                    out.put("details", details);
                    out.put("message", "Đã quét " + total + " cookie — " + okCount + " tài khoản đọc được đơn GTC (hoàn thành).");
                    return out;
                }

                case "refresh_f_to_st": {
                    out.put("ok", false);
                    out.put("status", "need_server");
                    out.put("message", "Shopee yêu cầu chữ ký thiết bị/anti-bot riêng để đổi SPC_F -> SPC_ST. Vui lòng điền URL Server API trung gian ở mục Cấu hình nâng cao.");
                    return out;
                }

                case "change_password": {
                    out.put("ok", false);
                    out.put("status", "need_server");
                    out.put("message", "Đổi mật khẩu Shopee yêu cầu xác minh OTP/anti-bot. Hãy cấu hình Server API trung gian để thực hiện an toàn.");
                    return out;
                }

                case "edit_address": {
                    String name = payload.optString("name", "").trim();
                    String phone = payload.optString("phone", "").trim();
                    String address = payload.optString("address", "").trim();
                    JSONObject bodyObj = new JSONObject();
                    bodyObj.put("name", name);
                    bodyObj.put("phone", phone);
                    bodyObj.put("address", address);
                    JSONObject r = httpRequest("POST", "https://shopee.vn/api/v4/account/address/update_address", cookie, csrf, bodyObj.toString(), false);
                    int code = r.optInt("httpCode", 0);
                    out.put("ok", code >= 200 && code < 300 && r.optString("body", "").contains("\"error\":0"));
                    out.put("httpCode", code);
                    out.put("message", out.optBoolean("ok")
                            ? "Cập nhật địa chỉ nhận hàng thành công!"
                            : ("Shopee từ chối hoặc yêu cầu Server trung gian (HTTP " + code + ")."));
                    return out;
                }

                case "confirm_rate_5": {
                    String orderId = payload.optString("orderId", "").trim();
                    String comment = payload.optString("comment", "Hàng đẹp, giao nhanh, đóng gói cẩn thận 5 sao!").trim();
                    JSONObject bodyObj = new JSONObject();
                    bodyObj.put("orderid", orderId);
                    bodyObj.put("rating_star", 5);
                    bodyObj.put("comment", comment);
                    JSONObject r = httpRequest("POST", "https://shopee.vn/api/v4/order/confirm_received", cookie, csrf, bodyObj.toString(), false);
                    int code = r.optInt("httpCode", 0);
                    out.put("ok", code >= 200 && code < 300 && r.optString("body", "").contains("\"error\":0"));
                    out.put("httpCode", code);
                    out.put("message", out.optBoolean("ok")
                            ? "Đã xác nhận nhận hàng & gửi đánh giá 5*!"
                            : ("Shopee từ chối hoặc cần Server trung gian (HTTP " + code + ")."));
                    return out;
                }

                default:
                    out.put("ok", false);
                    out.put("message", "Dịch vụ không được hỗ trợ: " + serviceId);
                    return out;
            }
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("message", "Lỗi xử lý dịch vụ Cookie: " + e.getMessage());
            } catch (Exception ignored) {}
            return out;
        }
    }
}
