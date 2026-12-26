package com.trackvn.live;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MailReaderClient {
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";
    private static final String IMAP_HOST = "outlook.office365.com";
    private static final int IMAP_PORT = 993;
    private static final int MAX_LITERAL_BYTES = 512 * 1024;
    private static final int DEFAULT_MAX_MESSAGES = 15;

    public static JSONObject readMailboxes(String rawLines, boolean useGraphApi, boolean useOAuth2, boolean includeJunk, int maxMessages, String customEndpoint) {
        JSONObject out = new JSONObject();
        JSONArray results = new JSONArray();
        try {
            if (rawLines == null || rawLines.trim().isEmpty()) {
                out.put("ok", false);
                out.put("message", "Vui lòng nhập ít nhất 1 dòng email|password|refresh_token|client_id.");
                out.put("accounts", results);
                return out;
            }
            if (!useGraphApi && !useOAuth2) {
                useOAuth2 = true;
            }
            int limit = Math.max(1, Math.min(30, maxMessages > 0 ? maxMessages : DEFAULT_MAX_MESSAGES));
            String[] lines = rawLines.split("\\r?\\n");
            int successCount = 0;
            int totalAccounts = 0;

            for (String line : lines) {
                String trimmed = line == null ? "" : line.trim();
                if (trimmed.isEmpty()) continue;
                totalAccounts++;
                if (totalAccounts > 20) break;

                JSONObject accRes = readSingleAccount(trimmed, useGraphApi, useOAuth2, includeJunk, limit, customEndpoint);
                if (accRes.optBoolean("ok", false)) successCount++;
                results.put(accRes);
            }

            out.put("ok", successCount > 0);
            out.put("total", totalAccounts);
            out.put("successCount", successCount);
            out.put("accounts", results);
            out.put("message", totalAccounts == 0
                    ? "Không có tài khoản hợp lệ để đọc."
                    : ("Đã đọc xong " + successCount + "/" + totalAccounts + " tài khoản mail."));
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("accounts", results);
                out.put("message", "Lỗi đọc hòm thư: " + e.getMessage());
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static JSONObject readSingleAccount(String rawLine, boolean useGraphApi, boolean useOAuth2, boolean includeJunk, int limit, String customEndpoint) {
        JSONObject acc = new JSONObject();
        try {
            String[] parts = rawLine.split("\\|", -1);
            String email = parts.length >= 1 ? parts[0].trim() : "";
            String password = parts.length >= 2 ? parts[1].trim() : "";
            String refreshToken = parts.length >= 3 ? parts[2].trim() : "";
            String clientId = parts.length >= 4 ? parts[3].trim() : "";

            // Ho tro truong hop bo trong password: email|refresh_token|client_id
            if (parts.length == 3 && password.length() > 30) {
                refreshToken = password;
                clientId = parts[2].trim();
                password = "";
            }

            acc.put("email", email);
            acc.put("rawLine", rawLine);
            acc.put("messages", new JSONArray());

            if (email.isEmpty() || !email.contains("@")) {
                acc.put("ok", false);
                acc.put("message", "Định dạng Email không hợp lệ (cần email|password|refresh_token|client_id).");
                return acc;
            }
            if (refreshToken.isEmpty() || clientId.isEmpty()) {
                acc.put("ok", false);
                acc.put("message", "Thiếu refresh_token hoặc client_id. Định dạng chuẩn: email|password|refresh_token|client_id");
                return acc;
            }

            // 1. Custom API trung gian (neu nguoi dung cau hinh)
            String customEp = customEndpoint == null ? "" : customEndpoint.trim();
            if (!customEp.isEmpty()) {
                return readViaCustomEndpoint(acc, email, password, refreshToken, clientId, useGraphApi, useOAuth2, includeJunk, limit, customEp);
            }

            // 2. Goi truc tiep Graph API / OAuth2 IMAP
            List<String> errors = new ArrayList<>();
            if (useGraphApi && !useOAuth2) {
                JSONObject gRes = readViaGraphApi(email, refreshToken, clientId, includeJunk, limit);
                if (gRes.optBoolean("ok", false)) return enrichAccount(acc, gRes, "Graph API");
                errors.add("Graph API: " + gRes.optString("message"));
            } else if (useOAuth2 && !useGraphApi) {
                JSONObject iRes = readViaOAuth2Imap(email, refreshToken, clientId, includeJunk, limit);
                if (iRes.optBoolean("ok", false)) return enrichAccount(acc, iRes, "OAuth2 (IMAP)");
                errors.add("OAuth2: " + iRes.optString("message"));
            } else {
                // Neu bat ca 2: uu tien Graph API truoc (nhanh & sach), fallback sang OAuth2 IMAP
                JSONObject gRes = readViaGraphApi(email, refreshToken, clientId, includeJunk, limit);
                if (gRes.optBoolean("ok", false)) return enrichAccount(acc, gRes, "Graph API");
                errors.add("Graph API: " + gRes.optString("message"));

                JSONObject iRes = readViaOAuth2Imap(email, refreshToken, clientId, includeJunk, limit);
                if (iRes.optBoolean("ok", false)) return enrichAccount(acc, iRes, "OAuth2 (IMAP)");
                errors.add("OAuth2: " + iRes.optString("message"));
            }

            acc.put("ok", false);
            acc.put("modeUsed", useGraphApi && useOAuth2 ? "Graph API + OAuth2" : (useGraphApi ? "Graph API" : "OAuth2"));
            acc.put("message", joinStrings(errors, " | "));
        } catch (Exception e) {
            try {
                acc.put("ok", false);
                acc.put("message", "Lỗi xử lý tài khoản: " + e.getMessage());
            } catch (Exception ignored) {}
        }
        return acc;
    }

    private static JSONObject enrichAccount(JSONObject acc, JSONObject res, String modeUsed) throws Exception {
        acc.put("ok", true);
        acc.put("modeUsed", modeUsed);
        JSONArray msgs = res.optJSONArray("messages");
        if (msgs == null) msgs = new JSONArray();
        acc.put("messages", msgs);
        acc.put("count", msgs.length());
        acc.put("message", "Đọc thành công " + msgs.length() + " thư qua " + modeUsed + ".");
        return acc;
    }

    // ==================== CUSTOM PROXY ENDPOINT ====================
    private static JSONObject readViaCustomEndpoint(JSONObject acc, String email, String password, String refreshToken, String clientId,
                                                    boolean useGraphApi, boolean useOAuth2, boolean includeJunk, int limit, String endpoint) {
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject();
            body.put("email", email);
            body.put("password", password);
            body.put("refresh_token", refreshToken);
            body.put("client_id", clientId);
            body.put("mode", useGraphApi && !useOAuth2 ? "graph_api" : (useOAuth2 && !useGraphApi ? "oauth2" : "auto"));
            body.put("graph_api", useGraphApi);
            body.put("oauth2", useOAuth2);
            body.put("include_junk", includeJunk);
            body.put("limit", limit);

            conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(b);
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            String respText = readAllUtf8(is);
            if (!respText.trim().startsWith("{")) {
                acc.put("ok", false);
                acc.put("message", "API trung gian trả về không phải JSON (HTTP " + code + ").");
                return acc;
            }
            JSONObject json = new JSONObject(respText);
            JSONArray rawMsgs = json.optJSONArray("messages");
            if (rawMsgs == null && json.optJSONObject("data") != null) {
                rawMsgs = json.optJSONObject("data").optJSONArray("messages");
            }
            if (rawMsgs == null) rawMsgs = json.optJSONArray("data");

            if (rawMsgs != null && code >= 200 && code < 300) {
                JSONArray normMsgs = new JSONArray();
                for (int i = 0; i < rawMsgs.length() && i < limit; i++) {
                    JSONObject m = rawMsgs.optJSONObject(i);
                    if (m == null) continue;
                    String subj = m.optString("subject", m.optString("title", "(Không có tiêu đề)"));
                    String from = m.optString("from", m.optString("sender", ""));
                    String date = m.optString("date", m.optString("receivedDateTime", m.optString("time", "")));
                    String html = m.optString("html", m.optString("bodyHtml", ""));
                    String text = m.optString("message", m.optString("body", m.optString("text", "")));
                    if (html.isEmpty() && text.contains("<") && text.contains(">")) {
                        html = text;
                    }
                    String cleanText = htmlToPlainText(!text.isEmpty() ? text : html);
                    String otp = m.optString("code", m.optString("otp", ""));
                    if (otp.isEmpty()) otp = extractOtp(subj + "\n" + cleanText);
                    String link = extractVerifyLink(!html.isEmpty() ? html : cleanText);

                    JSONObject nm = new JSONObject();
                    nm.put("id", m.optString("id", m.optString("uid", "custom_" + i + "_" + subj.hashCode())));
                    nm.put("folder", m.optString("folder", "INBOX"));
                    nm.put("from", from);
                    nm.put("subject", subj);
                    nm.put("date", date);
                    nm.put("preview", shorten(cleanText, 220));
                    nm.put("text", shorten(cleanText, 6000));
                    nm.put("html", shorten(html, 30000));
                    nm.put("otp", otp);
                    nm.put("verifyLink", link);
                    normMsgs.put(nm);
                }
                acc.put("ok", true);
                acc.put("modeUsed", "API trung gian");
                acc.put("messages", normMsgs);
                acc.put("count", normMsgs.length());
                acc.put("message", "Đọc thành công " + normMsgs.length() + " thư qua API trung gian.");
                return acc;
            }
            acc.put("ok", false);
            acc.put("message", json.optString("message", json.optString("error", "API trung gian lỗi HTTP " + code)));
        } catch (Exception e) {
            try {
                acc.put("ok", false);
                acc.put("message", "Lỗi kết nối API trung gian: " + e.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
        return acc;
    }

    // ==================== MICROSOFT OAUTH2 TOKEN EXCHANGE ====================
    private static JSONObject fetchMicrosoftAccessToken(String refreshToken, String clientId, String[] scopes, String[] tenants) {
        JSONObject res = new JSONObject();
        String lastErr = "Không lấy được access_token từ Microsoft.";
        for (String tenant : tenants) {
            String tokenUrl = "https://login.microsoftonline.com/" + tenant + "/oauth2/v2.0/token";
            for (String scope : scopes) {
                HttpURLConnection conn = null;
                try {
                    StringBuilder form = new StringBuilder();
                    form.append("client_id=").append(URLEncoder.encode(clientId, "UTF-8"));
                    form.append("&grant_type=refresh_token");
                    form.append("&refresh_token=").append(URLEncoder.encode(refreshToken, "UTF-8"));
                    if (scope != null && !scope.isEmpty()) {
                        form.append("&scope=").append(URLEncoder.encode(scope, "UTF-8"));
                    }

                    conn = (HttpURLConnection) new URL(tokenUrl).openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(15000);
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                    conn.setRequestProperty("Accept", "application/json");
                    conn.setRequestProperty("User-Agent", USER_AGENT);
                    byte[] payload = form.toString().getBytes(StandardCharsets.UTF_8);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(payload);
                    }

                    int code = conn.getResponseCode();
                    InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
                    String body = readAllUtf8(is);
                    if (body.trim().startsWith("{")) {
                        JSONObject j = new JSONObject(body);
                        String accessToken = j.optString("access_token", "");
                        if (code >= 200 && code < 300 && !accessToken.isEmpty()) {
                            res.put("ok", true);
                            res.put("accessToken", accessToken);
                            res.put("scope", j.optString("scope", ""));
                            res.put("tenant", tenant);
                            return res;
                        }
                        String errDesc = j.optString("error_description", j.optString("error", "HTTP " + code));
                        int nl = errDesc.indexOf('\n');
                        if (nl > 0) errDesc = errDesc.substring(0, nl);
                        lastErr = errDesc;
                    } else {
                        lastErr = "HTTP " + code;
                    }
                } catch (Exception e) {
                    lastErr = e.getMessage();
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }
        try {
            res.put("ok", false);
            res.put("message", lastErr);
        } catch (Exception ignored) {}
        return res;
    }

    // ==================== MODE 1: MICROSOFT GRAPH API ====================
    private static JSONObject readViaGraphApi(String email, String refreshToken, String clientId, boolean includeJunk, int limit) {
        JSONObject out = new JSONObject();
        try {
            String[] scopes = new String[] {
                    "",
                    "https://graph.microsoft.com/Mail.Read offline_access",
                    "https://graph.microsoft.com/.default"
            };
            String[] tenants = new String[] { "consumers", "common" };
            JSONObject tok = fetchMicrosoftAccessToken(refreshToken, clientId, scopes, tenants);
            if (!tok.optBoolean("ok", false)) {
                out.put("ok", false);
                out.put("message", tok.optString("message", "Không lấy được token Graph API."));
                return out;
            }
            String accessToken = tok.optString("accessToken");
            JSONArray messages = new JSONArray();

            String inboxUrl = "https://graph.microsoft.com/v1.0/me/mailFolders/inbox/messages?$top=" + limit
                    + "&$orderby=receivedDateTime%20desc&$select=id,subject,from,receivedDateTime,bodyPreview,body";
            JSONObject inboxRes = fetchGraphFolder(accessToken, inboxUrl, "INBOX", messages);
            if (!inboxRes.optBoolean("ok", false)) {
                out.put("ok", false);
                out.put("message", inboxRes.optString("message", "Graph API không đọc được hộp thư đến."));
                return out;
            }

            if (includeJunk) {
                String junkUrl = "https://graph.microsoft.com/v1.0/me/mailFolders/junkemail/messages?$top=10"
                        + "&$orderby=receivedDateTime%20desc&$select=id,subject,from,receivedDateTime,bodyPreview,body";
                fetchGraphFolder(accessToken, junkUrl, "JUNK", messages);
            }

            out.put("ok", true);
            out.put("messages", messages);
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("message", e.getMessage());
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static JSONObject fetchGraphFolder(String accessToken, String urlStr, String folderName, JSONArray target) {
        JSONObject res = new JSONObject();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Authorization", "Bearer " + accessToken);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", USER_AGENT);

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
            String body = readAllUtf8(is);
            if (code >= 200 && code < 300 && body.trim().startsWith("{")) {
                JSONObject json = new JSONObject(body);
                JSONArray vals = json.optJSONArray("value");
                if (vals != null) {
                    for (int i = 0; i < vals.length(); i++) {
                        JSONObject m = vals.optJSONObject(i);
                        if (m == null) continue;
                        String subj = m.optString("subject", "(Không có tiêu đề)");
                        String fromStr = "";
                        JSONObject fromObj = m.optJSONObject("from");
                        if (fromObj != null) {
                            JSONObject ea = fromObj.optJSONObject("emailAddress");
                            if (ea != null) {
                                String fn = ea.optString("name", "");
                                String addr = ea.optString("address", "");
                                fromStr = !fn.isEmpty() && !fn.equals(addr) ? (fn + " <" + addr + ">") : addr;
                            }
                        }
                        String dateStr = m.optString("receivedDateTime", "");
                        String preview = m.optString("bodyPreview", "");
                        JSONObject bObj = m.optJSONObject("body");
                        String contentType = bObj != null ? bObj.optString("contentType", "text") : "text";
                        String content = bObj != null ? bObj.optString("content", "") : "";
                        String htmlContent = "html".equalsIgnoreCase(contentType) ? content : "";
                        String cleanText = "html".equalsIgnoreCase(contentType) ? htmlToPlainText(content) : content;
                        if (cleanText.isEmpty()) cleanText = preview;

                        String otp = extractOtp(subj + "\n" + preview + "\n" + cleanText);
                        String verifyLink = extractVerifyLink(!htmlContent.isEmpty() ? htmlContent : cleanText);

                        JSONObject item = new JSONObject();
                        item.put("id", m.optString("id", folderName + "_" + i + "_" + subj.hashCode()));
                        item.put("folder", folderName);
                        item.put("from", fromStr);
                        item.put("subject", subj);
                        item.put("date", dateStr);
                        item.put("preview", shorten(!preview.isEmpty() ? preview : cleanText, 240));
                        item.put("text", shorten(cleanText, 6000));
                        item.put("html", shorten(htmlContent, 30000));
                        item.put("otp", otp);
                        item.put("verifyLink", verifyLink);
                        target.put(item);
                    }
                }
                res.put("ok", true);
                return res;
            }
            String errMsg = "HTTP " + code;
            if (body.trim().startsWith("{")) {
                JSONObject ej = new JSONObject(body);
                JSONObject eObj = ej.optJSONObject("error");
                if (eObj != null) errMsg = eObj.optString("message", eObj.optString("code", errMsg));
            }
            res.put("ok", false);
            res.put("message", errMsg);
        } catch (Exception e) {
            try {
                res.put("ok", false);
                res.put("message", e.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (conn != null) conn.disconnect();
        }
        return res;
    }

    // ==================== MODE 2: OAUTH2 + IMAP XOAUTH2 (outlook.office365.com:993) ====================
    private static JSONObject readViaOAuth2Imap(String email, String refreshToken, String clientId, boolean includeJunk, int limit) {
        JSONObject out = new JSONObject();
        SSLSocket socket = null;
        try {
            String[] scopes = new String[] {
                    "https://outlook.office.com/IMAP.AccessAsUser.All offline_access",
                    ""
            };
            String[] tenants = new String[] { "consumers", "common" };
            JSONObject tok = fetchMicrosoftAccessToken(refreshToken, clientId, scopes, tenants);
            if (!tok.optBoolean("ok", false)) {
                out.put("ok", false);
                out.put("message", tok.optString("message", "Không lấy được OAuth2 token."));
                return out;
            }
            String accessToken = tok.optString("accessToken");
            String xoauthRaw = "user=" + email + "\u0001auth=Bearer " + accessToken + "\u0001\u0001";
            String xoauthB64 = Base64.encodeToString(xoauthRaw.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);

            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            socket = (SSLSocket) factory.createSocket(IMAP_HOST, IMAP_PORT);
            socket.setSoTimeout(15000);
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream os = socket.getOutputStream();

            String greeting = readImapLine(in);
            if (greeting == null || !greeting.toUpperCase(Locale.ROOT).startsWith("* OK")) {
                out.put("ok", false);
                out.put("message", "Máy chủ IMAP không phản hồi OK.");
                return out;
            }

            // Authenticate XOAUTH2
            sendImapCmd(os, "A001 AUTHENTICATE XOAUTH2 " + xoauthB64);
            List<String> authResp = readUntilTagged(in, "A001");
            if (!isTaggedOk(authResp, "A001")) {
                // Neu server gui challenge "+" thi gui dong trong
                for (String l : authResp) {
                    if (l.startsWith("+ ")) {
                        sendImapCmd(os, "");
                        authResp = readUntilTagged(in, "A001");
                        break;
                    }
                }
            }
            if (!isTaggedOk(authResp, "A001")) {
                out.put("ok", false);
                out.put("message", "Xác thực OAuth2 IMAP thất bại (" + lastLine(authResp) + ").");
                return out;
            }

            JSONArray allMsgs = new JSONArray();
            fetchImapFolder(in, os, "INBOX", limit, "A01", allMsgs);
            if (includeJunk) {
                fetchImapFolder(in, os, "Junk", Math.min(10, limit), "A02", allMsgs);
            }

            try { sendImapCmd(os, "A099 LOGOUT"); } catch (Exception ignored) {}
            out.put("ok", true);
            out.put("messages", allMsgs);
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("message", e.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (Exception ignored) {}
            }
        }
        return out;
    }

    private static void fetchImapFolder(BufferedInputStream in, OutputStream os, String folder, int limit, String tagPrefix, JSONArray target) throws IOException {
        String selTag = tagPrefix + "S";
        sendImapCmd(os, selTag + " SELECT \"" + folder + "\"");
        List<String> selLines = readUntilTagged(in, selTag);
        if (!isTaggedOk(selLines, selTag)) return;

        int exists = 0;
        Pattern pExists = Pattern.compile("^\\*\\s+(\\d+)\\s+EXISTS", Pattern.CASE_INSENSITIVE);
        for (String l : selLines) {
            Matcher m = pExists.matcher(l);
            if (m.find()) {
                exists = Integer.parseInt(m.group(1));
            }
        }
        if (exists <= 0) return;

        int start = Math.max(1, exists - limit + 1);
        String fetchTag = tagPrefix + "F";
        sendImapCmd(os, fetchTag + " FETCH " + start + ":" + exists
                + " (UID BODY.PEEK[HEADER.FIELDS (FROM SUBJECT DATE CONTENT-TYPE CONTENT-TRANSFER-ENCODING)] BODY.PEEK[TEXT]<0.131072>)");

        List<JSONObject> fetched = new ArrayList<>();
        String currentUid = "";
        byte[] currentHeader = null;
        byte[] currentText = null;
        boolean inMsg = false;

        Pattern pLit = Pattern.compile("\\{(\\d+)\\}$");
        Pattern pUid = Pattern.compile("\\bUID\\s+(\\d+)", Pattern.CASE_INSENSITIVE);

        while (true) {
            String line = readImapLine(in);
            if (line == null) break;
            if (line.startsWith(fetchTag + " ")) break;

            if (line.startsWith("* ") && line.toUpperCase(Locale.ROOT).contains(" FETCH (")) {
                if (inMsg && (currentHeader != null || currentText != null)) {
                    fetched.add(buildImapMessage(folder, currentUid, currentHeader, currentText));
                }
                inMsg = true;
                currentUid = "";
                currentHeader = null;
                currentText = null;
            }

            if (inMsg) {
                Matcher mu = pUid.matcher(line);
                if (mu.find()) currentUid = mu.group(1);

                Matcher ml = pLit.matcher(line.trim());
                if (ml.find()) {
                    int len = Integer.parseInt(ml.group(1));
                    byte[] litBytes = readExactBytes(in, len);
                    String upper = line.toUpperCase(Locale.ROOT);
                    if (upper.contains("HEADER.FIELDS")) {
                        currentHeader = litBytes;
                    } else if (upper.contains("BODY[TEXT]") || upper.contains("BODY.PEEK[TEXT]")) {
                        currentText = litBytes;
                    }
                    continue;
                }

                if (line.trim().equals(")")) {
                    if (currentHeader != null || currentText != null) {
                        fetched.add(buildImapMessage(folder, currentUid, currentHeader, currentText));
                    }
                    inMsg = false;
                    currentHeader = null;
                    currentText = null;
                    currentUid = "";
                }
            }
        }
        if (inMsg && (currentHeader != null || currentText != null)) {
            fetched.add(buildImapMessage(folder, currentUid, currentHeader, currentText));
        }

        // Moi nhat len dau
        Collections.reverse(fetched);
        for (JSONObject obj : fetched) {
            target.put(obj);
        }
    }

    private static JSONObject buildImapMessage(String folder, String uid, byte[] headerBytes, byte[] textBytes) {
        JSONObject item = new JSONObject();
        try {
            String headerRaw = headerBytes != null ? new String(headerBytes, StandardCharsets.ISO_8859_1) : "";
            Map<String, String> headers = parseHeaders(headerRaw);

            String from = decodeMimeWords(headers.getOrDefault("from", ""));
            String subject = decodeMimeWords(headers.getOrDefault("subject", "(Không có tiêu đề)"));
            String date = headers.getOrDefault("date", "");
            String ct = headers.getOrDefault("content-type", "");
            String cte = headers.getOrDefault("content-transfer-encoding", "");

            String bodyRaw = textBytes != null ? new String(textBytes, StandardCharsets.ISO_8859_1) : "";
            String[] parsedBody = extractMimeBody(bodyRaw, ct, cte);
            String plainText = parsedBody[0];
            String htmlText = parsedBody[1];

            if (plainText.isEmpty() && !htmlText.isEmpty()) {
                plainText = htmlToPlainText(htmlText);
            }
            if (plainText.isEmpty()) {
                plainText = htmlToPlainText(bodyRaw);
            }

            String otp = extractOtp(subject + "\n" + plainText);
            String verifyLink = extractVerifyLink(!htmlText.isEmpty() ? htmlText : plainText);

            item.put("id", folder + "_" + (!uid.isEmpty() ? uid : String.valueOf((subject + date).hashCode())));
            item.put("folder", folder.toUpperCase(Locale.ROOT));
            item.put("from", from);
            item.put("subject", subject);
            item.put("date", date);
            item.put("preview", shorten(plainText, 240));
            item.put("text", shorten(plainText, 6000));
            item.put("html", shorten(htmlText, 30000));
            item.put("otp", otp);
            item.put("verifyLink", verifyLink);
        } catch (Exception ignored) {}
        return item;
    }

    // ==================== MIME / HEADER / ENCODING HELPERS ====================
    private static Map<String, String> parseHeaders(String raw) {
        Map<String, String> map = new HashMap<>();
        String unfolded = raw.replaceAll("\\r?\\n[ \\t]+", " ");
        for (String line : unfolded.split("\\r?\\n")) {
            int idx = line.indexOf(':');
            if (idx > 0) {
                String k = line.substring(0, idx).trim().toLowerCase(Locale.ROOT);
                String v = line.substring(idx + 1).trim();
                map.put(k, v);
            }
        }
        return map;
    }

    private static String[] extractMimeBody(String rawBody, String topContentType, String topEncoding) {
        String plainOut = "";
        String htmlOut = "";
        String ctLower = topContentType == null ? "" : topContentType.toLowerCase(Locale.ROOT);

        Matcher mb = Pattern.compile("boundary\\s*=\\s*\"?([^;\"\\s]+)\"?", Pattern.CASE_INSENSITIVE).matcher(topContentType == null ? "" : topContentType);
        if (ctLower.contains("multipart/") && mb.find()) {
            String boundary = "--" + mb.group(1);
            String[] parts = rawBody.split(Pattern.quote(boundary));
            for (String p : parts) {
                String part = p.trim();
                if (part.isEmpty() || "--".equals(part)) continue;
                int sep = part.indexOf("\r\n\r\n");
                int sepLen = 4;
                if (sep < 0) {
                    sep = part.indexOf("\n\n");
                    sepLen = 2;
                }
                if (sep < 0) continue;
                Map<String, String> ph = parseHeaders(part.substring(0, sep));
                String pBody = part.substring(sep + sepLen);
                String pCt = ph.getOrDefault("content-type", "");
                String pCte = ph.getOrDefault("content-transfer-encoding", "");
                String pCtLower = pCt.toLowerCase(Locale.ROOT);

                if (pCtLower.contains("multipart/")) {
                    String[] nested = extractMimeBody(pBody, pCt, pCte);
                    if (plainOut.isEmpty() && !nested[0].isEmpty()) plainOut = nested[0];
                    if (htmlOut.isEmpty() && !nested[1].isEmpty()) htmlOut = nested[1];
                } else if (pCtLower.contains("text/html") && htmlOut.isEmpty()) {
                    htmlOut = decodePartContent(pBody, pCt, pCte);
                } else if ((pCtLower.contains("text/plain") || pCtLower.isEmpty()) && plainOut.isEmpty()) {
                    plainOut = decodePartContent(pBody, pCt, pCte);
                }
            }
        } else {
            String decoded = decodePartContent(rawBody, topContentType, topEncoding);
            if (ctLower.contains("text/html") || (decoded.contains("<html") || decoded.contains("<body") || decoded.contains("<div"))) {
                htmlOut = decoded;
                plainOut = htmlToPlainText(decoded);
            } else {
                plainOut = decoded;
            }
        }
        return new String[] { plainOut.trim(), htmlOut.trim() };
    }

    private static String decodePartContent(String body, String contentType, String encoding) {
        String enc = encoding == null ? "" : encoding.trim().toLowerCase(Locale.ROOT);
        String charsetName = "UTF-8";
        Matcher mc = Pattern.compile("charset\\s*=\\s*\"?([^;\"\\s]+)\"?", Pattern.CASE_INSENSITIVE).matcher(contentType == null ? "" : contentType);
        if (mc.find()) charsetName = mc.group(1).trim();

        byte[] decodedBytes;
        try {
            if (enc.contains("base64")) {
                String clean = body.replaceAll("[^A-Za-z0-9+/=]", "");
                decodedBytes = Base64.decode(clean, Base64.DEFAULT);
            } else if (enc.contains("quoted-printable")) {
                decodedBytes = decodeQuotedPrintable(body);
            } else {
                decodedBytes = body.getBytes(StandardCharsets.ISO_8859_1);
            }
        } catch (Exception e) {
            decodedBytes = body.getBytes(StandardCharsets.ISO_8859_1);
        }

        try {
            return new String(decodedBytes, Charset.forName(charsetName));
        } catch (Exception e) {
            return new String(decodedBytes, StandardCharsets.UTF_8);
        }
    }

    private static byte[] decodeQuotedPrintable(String input) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        String s = input.replace("=\r\n", "").replace("=\n", "");
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '=' && i + 2 < s.length()) {
                int h1 = Character.digit(s.charAt(i + 1), 16);
                int h2 = Character.digit(s.charAt(i + 2), 16);
                if (h1 >= 0 && h2 >= 0) {
                    baos.write((h1 << 4) | h2);
                    i += 3;
                    continue;
                }
            }
            baos.write((byte) c);
            i++;
        }
        return baos.toByteArray();
    }

    private static String decodeMimeWords(String input) {
        if (input == null || !input.contains("=?")) return input == null ? "" : input;
        Matcher m = Pattern.compile("=\\?([^?]+)\\?([BbQq])\\?([^?]+)\\?=").matcher(input);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String cs = m.group(1);
            String enc = m.group(2).toUpperCase(Locale.ROOT);
            String data = m.group(3);
            String replacement = m.group(0);
            try {
                byte[] b = "B".equals(enc)
                        ? Base64.decode(data, Base64.DEFAULT)
                        : decodeQuotedPrintable(data.replace('_', ' '));
                replacement = new String(b, Charset.forName(cs));
            } catch (Exception ignored) {}
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString().replaceAll("\\?=\\s+=\\?", "");
    }

    private static String htmlToPlainText(String html) {
        if (html == null) return "";
        String s = html;
        s = s.replaceAll("(?is)<style[^>]*>.*?</style>", " ");
        s = s.replaceAll("(?is)<script[^>]*>.*?</script>", " ");
        s = s.replaceAll("(?is)<head[^>]*>.*?</head>", " ");
        s = s.replaceAll("(?i)<br\\s*/?>", "\n");
        s = s.replaceAll("(?i)</(p|div|tr|li|h[1-6])>", "\n");
        s = s.replaceAll("(?s)<[^>]+>", " ");
        s = s.replace("&nbsp;", " ")
             .replace("&amp;", "&")
             .replace("&lt;", "<")
             .replace("&gt;", ">")
             .replace("&quot;", "\"")
             .replace("&#39;", "'")
             .replace("&#x27;", "'");
        s = s.replaceAll("[ \\t]+", " ");
        s = s.replaceAll("\\n\\s*\\n+", "\n\n");
        return s.trim();
    }

    private static String extractOtp(String text) {
        if (text == null || text.isEmpty()) return "";
        // 1. Uu tien so dung canh tu khoa OTP / xac nhan / code / Shopee / Facebook
        Pattern kwPattern = Pattern.compile(
                "(?i)(?:mã xác(?:\\s+nhận|\\s+minh|\\s+thực)?|mã bảo mật|mã đăng nhập|mã kích hoạt|otp|verification\\s+code|security\\s+code|verify\\s+code|code|pin)[^0-9\\n]{0,36}\\b(\\d{4,8})\\b"
        );
        Matcher mk = kwPattern.matcher(text);
        while (mk.find()) {
            String candidate = mk.group(1);
            if (!isLikelyYear(candidate)) return candidate;
        }
        // 2. Fallback: ma 6 so dung doc lap
        Matcher m6 = Pattern.compile("(?<![0-9#A-Za-z])(\\d{6})(?![0-9A-Za-z])").matcher(text);
        while (m6.find()) {
            return m6.group(1);
        }
        return "";
    }

    private static boolean isLikelyYear(String s) {
        if (s.length() != 4) return false;
        try {
            int y = Integer.parseInt(s);
            return y >= 2020 && y <= 2032;
        } catch (Exception e) {
            return false;
        }
    }

    private static String extractVerifyLink(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = Pattern.compile("https?://[^\\s\"'<>\\)]+").matcher(text);
        while (m.find()) {
            String url = m.group(0).replaceAll("[.,;]+$", "");
            String lower = url.toLowerCase(Locale.ROOT);
            if (lower.contains("verify") || lower.contains("confirm") || lower.contains("activate")
                    || lower.contains("token=") || lower.contains("reset") || lower.contains("shopee.vn")
                    || lower.contains("otp")) {
                return url;
            }
        }
        return "";
    }

    // ==================== LOW-LEVEL IMAP STREAM HELPERS ====================
    private static void sendImapCmd(OutputStream os, String cmd) throws IOException {
        os.write((cmd + "\r\n").getBytes(StandardCharsets.UTF_8));
        os.flush();
    }

    private static String readImapLine(BufferedInputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        boolean gotAny = false;
        while ((b = in.read()) != -1) {
            gotAny = true;
            if (b == '\n') break;
            if (b != '\r') baos.write(b);
            if (baos.size() > 64 * 1024) break;
        }
        if (!gotAny) return null;
        return new String(baos.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readExactBytes(BufferedInputStream in, int length) throws IOException {
        int toRead = Math.max(0, length);
        int keep = Math.min(toRead, MAX_LITERAL_BYTES);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(keep);
        byte[] buf = new byte[4096];
        int remaining = toRead;
        while (remaining > 0) {
            int chunk = Math.min(buf.length, remaining);
            int n = in.read(buf, 0, chunk);
            if (n < 0) break;
            if (baos.size() < MAX_LITERAL_BYTES) {
                int copyLen = Math.min(n, MAX_LITERAL_BYTES - baos.size());
                baos.write(buf, 0, copyLen);
            }
            remaining -= n;
        }
        return baos.toByteArray();
    }

    private static List<String> readUntilTagged(BufferedInputStream in, String tag) throws IOException {
        List<String> lines = new ArrayList<>();
        while (true) {
            String l = readImapLine(in);
            if (l == null) break;
            lines.add(l);
            if (l.startsWith(tag + " ") || l.startsWith("+ ")) break;
        }
        return lines;
    }

    private static boolean isTaggedOk(List<String> lines, String tag) {
        for (String l : lines) {
            if (l.startsWith(tag + " OK")) return true;
        }
        return false;
    }

    private static String lastLine(List<String> lines) {
        return lines.isEmpty() ? "" : lines.get(lines.size() - 1);
    }

    private static String readAllUtf8(InputStream is) throws IOException {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString().trim();
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String joinStrings(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
