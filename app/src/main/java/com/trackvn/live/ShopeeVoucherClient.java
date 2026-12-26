package com.trackvn.live;

import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ShopeeVoucherClient {
    private static final String URL_SAVE_BY_CODE = "https://shopee.vn/api/v2/voucher_wallet/save_platform_voucher_by_voucher_code";
    private static final String URL_SAVE_BY_PROMO = "https://shopee.vn/api/v2/voucher_wallet/save_voucher";
    private static final String[] SCAN_ENDPOINTS = new String[] {
        "https://shopee.vn/api/v2/voucher_wallet/get_recommend_vouchers?limit=40&offset=0",
        "https://shopee.vn/api/v2/voucher_wallet/get_all_vouchers_by_page?voucher_list_type=1&limit=40&offset=0"
    };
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

    private static String extractCsrfToken(String cookie) {
        Matcher m = Pattern.compile("(?:^|;\\s*)csrftoken=([^;\\s]+)").matcher(cookie);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    private static String normalizeText(String s) {
        if (s == null) return "";
        String lower = s.toLowerCase(Locale.ROOT);
        String norm = Normalizer.normalize(lower, Normalizer.Form.NFD);
        return norm.replaceAll("\\p{InCombiningDiacriticalMarks}+", "").replace('đ', 'd');
    }

    private static String prepareCookie(String rawCookie, String[] outCsrf) {
        String cookie = rawCookie == null ? "" : rawCookie.trim();
        if (!cookie.isEmpty() && !cookie.contains("=")) {
            cookie = "SPC_ST=" + cookie;
        }
        String csrfToken = extractCsrfToken(cookie);
        if (csrfToken == null || csrfToken.isEmpty()) {
            csrfToken = randomCsrfToken();
            if (!cookie.isEmpty()) {
                cookie = cookie + (cookie.endsWith(";") ? " " : "; ") + "csrftoken=" + csrfToken;
            } else {
                cookie = "csrftoken=" + csrfToken;
            }
        }
        outCsrf[0] = csrfToken;
        return cookie;
    }

    public static JSONObject saveVoucher(String rawCookie, String rawVoucherInput) {
        JSONObject out = new JSONObject();
        try {
            String rawC = rawCookie == null ? "" : rawCookie.trim();
            String voucherInput = rawVoucherInput == null ? "" : rawVoucherInput.trim();

            if (rawC.isEmpty()) {
                out.put("ok", false);
                out.put("status", "invalid_input");
                out.put("message", "Vui lòng nhập Cookie Shopee (SPC_ST=...).");
                return out;
            }
            if (voucherInput.isEmpty()) {
                out.put("ok", false);
                out.put("status", "invalid_input");
                out.put("message", "Vui lòng nhập mã voucher hoặc promotionId|signature.");
                return out;
            }

            String[] csrfHolder = new String[1];
            String cookie = prepareCookie(rawC, csrfHolder);
            String csrfToken = csrfHolder[0];

            String endpoint;
            JSONObject payload = new JSONObject();
            String mode;

            long promoId = -1L;
            String signature = null;

            if (voucherInput.startsWith("http://") || voucherInput.startsWith("https://")) {
                Uri uri = Uri.parse(voucherInput);
                String pIdStr = uri.getQueryParameter("promotionId");
                if (pIdStr == null) pIdStr = uri.getQueryParameter("promotion_id");
                if (pIdStr == null) pIdStr = uri.getQueryParameter("voucher_promotionid");
                String sigStr = uri.getQueryParameter("signature");
                String codeStr = uri.getQueryParameter("voucher_code");
                if (codeStr == null) codeStr = uri.getQueryParameter("code");

                if (pIdStr != null && sigStr != null) {
                    try {
                        promoId = Long.parseLong(pIdStr.trim());
                        signature = sigStr.trim();
                    } catch (NumberFormatException ignored) {}
                } else if (codeStr != null && !codeStr.trim().isEmpty()) {
                    voucherInput = codeStr.trim();
                }
            } else if (voucherInput.contains("|")) {
                String[] parts = voucherInput.split("\\|");
                if (parts.length >= 2) {
                    try {
                        promoId = Long.parseLong(parts[0].trim());
                        signature = parts[1].trim();
                    } catch (NumberFormatException ignored) {}
                }
            }

            if (promoId > 0 && signature != null && !signature.isEmpty()) {
                endpoint = URL_SAVE_BY_PROMO;
                mode = "promotion_signature";
                payload.put("voucher_promotionid", promoId);
                payload.put("signature", signature);
                payload.put("signature_source", "0");
            } else {
                endpoint = URL_SAVE_BY_CODE;
                mode = "voucher_code";
                payload.put("voucher_code", voucherInput);
                payload.put("need_user_voucher_status", true);
            }

            HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Cookie", cookie);
            conn.setRequestProperty("x-csrftoken", csrfToken);
            conn.setRequestProperty("x-api-source", "pc");
            conn.setRequestProperty("x-shopee-language", "vi");
            conn.setRequestProperty("x-requested-with", "XMLHttpRequest");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Origin", "https://shopee.vn");
            conn.setRequestProperty("Referer", "https://shopee.vn/voucher");
            conn.setRequestProperty("User-Agent", USER_AGENT);

            byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bodyBytes);
            }

            int httpCode = conn.getResponseCode();
            InputStream is = (httpCode >= 200 && httpCode < 400) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder respSb = new StringBuilder();
            if (is != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        respSb.append(line);
                    }
                }
            }
            conn.disconnect();

            String respText = respSb.toString();
            out.put("httpCode", httpCode);
            out.put("mode", mode);
            out.put("voucher", voucherInput);

            if (respText.startsWith("{")) {
                JSONObject respJson = new JSONObject(respText);
                int err = respJson.optInt("error", -1);
                String errMsg = respJson.optString("error_msg", "");

                if (httpCode >= 200 && httpCode < 300 && err == 0) {
                    out.put("ok", true);
                    out.put("status", "saved");
                    out.put("message", "Đã lưu voucher thành công vào tài khoản Shopee!");
                } else {
                    out.put("ok", false);
                    out.put("status", err == 5 ? "already_saved" : "rejected");
                    out.put("errorCode", err);
                    if (errMsg != null && !errMsg.isEmpty() && !"null".equalsIgnoreCase(errMsg)) {
                        out.put("message", errMsg);
                    } else if (httpCode == 403) {
                        out.put("message", "Shopee chặn phiên truy cập (HTTP 403) — kiểm tra lại Cookie SPC_ST.");
                    } else {
                        out.put("message", "Không thể lưu voucher (mã lỗi " + err + " — có thể đã lưu, hết lượt hoặc sai mã).");
                    }
                }
                out.put("raw", respJson);
            } else {
                out.put("ok", false);
                out.put("status", "http_error");
                out.put("message", "Phản hồi không hợp lệ từ Shopee (HTTP " + httpCode + ").");
            }
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("status", "network_error");
                out.put("message", "Lỗi kết nối tới Shopee: " + e.getMessage());
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static void collectVoucherObjects(Object node, List<JSONObject> outList) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            if (obj.has("voucher_code") || obj.has("promotionid") || obj.has("promotion_id") || obj.has("voucher_identifier")) {
                if (obj.has("voucher_identifier") && obj.optJSONObject("voucher_identifier") != null) {
                    outList.add(obj);
                } else if (obj.has("voucher_code") || obj.has("signature") || obj.has("title") || obj.has("label")) {
                    outList.add(obj);
                }
            }
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object child = obj.opt(k);
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    collectVoucherObjects(child, outList);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectVoucherObjects(arr.opt(i), outList);
            }
        }
    }

    public static JSONObject scanNewUserVouchers(String rawCookie, String rawKeywordsCsv) {
        JSONObject out = new JSONObject();
        JSONArray matchedArr = new JSONArray();
        Set<String> seenIds = new HashSet<>();
        int totalScanned = 0;
        int lastHttpCode = 0;

        try {
            String[] csrfHolder = new String[1];
            String cookie = prepareCookie(rawCookie, csrfHolder);
            String csrfToken = csrfHolder[0];

            List<String> keywords = new ArrayList<>();
            String kwSource = (rawKeywordsCsv != null && !rawKeywordsCsv.trim().isEmpty())
                    ? rawKeywordsCsv
                    : "người mới, new, khách hàng mới, chào bạn mới, đơn đầu tiên, bạn mới, new user, newbuyer, lần đầu";
            for (String kw : kwSource.split("[,\n]+")) {
                String n = normalizeText(kw.trim());
                if (!n.isEmpty()) keywords.add(n);
            }

            for (String endpoint : SCAN_ENDPOINTS) {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(endpoint).openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(15000);
                    conn.setRequestProperty("Cookie", cookie);
                    conn.setRequestProperty("x-csrftoken", csrfToken);
                    conn.setRequestProperty("x-api-source", "pc");
                    conn.setRequestProperty("x-shopee-language", "vi");
                    conn.setRequestProperty("x-requested-with", "XMLHttpRequest");
                    conn.setRequestProperty("Accept", "application/json");
                    conn.setRequestProperty("Referer", "https://shopee.vn/voucher");
                    conn.setRequestProperty("User-Agent", USER_AGENT);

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
                    String text = respSb.toString();
                    if (!text.startsWith("{")) continue;

                    JSONObject root = new JSONObject(text);
                    List<JSONObject> found = new ArrayList<>();
                    collectVoucherObjects(root, found);
                    totalScanned += found.size();

                    for (JSONObject v : found) {
                        JSONObject ident = v.optJSONObject("voucher_identifier");
                        String promoId = "";
                        String signature = "";
                        String code = "";

                        if (ident != null) {
                            promoId = ident.optString("promotion_id", "");
                            signature = ident.optString("signature", "");
                            code = ident.optString("voucher_code", "");
                        }
                        if (promoId.isEmpty()) promoId = v.optString("promotionid", v.optString("promotion_id", ""));
                        if (signature.isEmpty()) signature = v.optString("signature", "");
                        if (code.isEmpty()) code = v.optString("voucher_code", "");

                        String dedupeKey = !promoId.isEmpty() ? promoId : code;
                        if (dedupeKey.isEmpty() || seenIds.contains(dedupeKey)) continue;

                        String title = v.optString("title", v.optString("voucher_name", v.optString("label", "")));
                        String desc = v.optString("description", v.optString("usage_term_text", ""));
                        String iconText = v.optString("icon_text", "");
                        String combinedRaw = title + " " + desc + " " + iconText + " " + code + " " + v.optString("customised_labels", "");
                        String combinedNorm = normalizeText(combinedRaw);

                        boolean isNewUserFlag = v.optBoolean("new_user_only", false)
                                || v.optBoolean("is_new_user_voucher", false)
                                || v.optInt("user_scope", 0) == 1;

                        boolean keywordMatched = false;
                        String matchedKw = isNewUserFlag ? "new_user_flag" : "";
                        if (!isNewUserFlag) {
                            for (String kw : keywords) {
                                if (combinedNorm.contains(kw)) {
                                    keywordMatched = true;
                                    matchedKw = kw;
                                    break;
                                }
                            }
                        }

                        if (isNewUserFlag || keywordMatched) {
                            seenIds.add(dedupeKey);
                            JSONObject item = new JSONObject();
                            item.put("id", dedupeKey);
                            item.put("promotionId", promoId);
                            item.put("signature", signature);
                            item.put("voucherCode", code);
                            item.put("saveToken", (!promoId.isEmpty() && !signature.isEmpty()) ? (promoId + "|" + signature) : code);
                            item.put("title", !title.isEmpty() ? title : ("Voucher Người Mới " + code));
                            item.put("description", desc);
                            item.put("matchedBy", matchedKw);
                            long minSpend = v.optLong("min_spend", 0L);
                            if (minSpend > 100000L) minSpend = minSpend / 100000L;
                            item.put("minSpend", minSpend);
                            long discountVal = v.optLong("discount_value", 0L);
                            if (discountVal > 100000L) discountVal = discountVal / 100000L;
                            item.put("discountValue", discountVal);
                            item.put("discountPercent", v.optInt("reward_percentage", v.optInt("discount_percentage", 0)));
                            item.put("endTime", v.optLong("end_time", 0L));
                            matchedArr.put(item);
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }

            out.put("ok", true);
            out.put("httpCode", lastHttpCode);
            out.put("scannedCount", totalScanned);
            out.put("vouchers", matchedArr);
            out.put("message", matchedArr.length() > 0
                    ? ("Phát hiện " + matchedArr.length() + " voucher người mới (NEW) trong " + totalScanned + " voucher quét được.")
                    : ("Đã quét " + totalScanned + " voucher từ Shopee — chưa thấy mã người mới (NEW) mới."));
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("scannedCount", totalScanned);
                out.put("vouchers", matchedArr);
                out.put("message", "Lỗi quét voucher Shopee: " + e.getMessage());
            } catch (Exception ignored) {}
        }
        return out;
    }
}
