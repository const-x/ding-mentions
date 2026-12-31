package idv.const_x.dws.mentions.assist;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.List;

/**
 * 钉钉自定义机器人 Webhook 客户端（支持加签）。
 */
public class DingTalkWebhookClient {
    private static final int CONNECT_TIMEOUT_MILLIS = 10_000;
    private static final int READ_TIMEOUT_MILLIS = 15_000;

    public void sendText(String webhookUrl, String secret, String text, List<String> atUserIds) throws IOException {
        if (isBlank(webhookUrl)) {
            throw new IOException("机器人 Webhook 地址未配置");
        }
        if (isBlank(text)) {
            return;
        }
        String targetUrl = buildSignedUrl(webhookUrl.trim(), secret, System.currentTimeMillis());

        String content = text;
        JSONArray userIds = new JSONArray();
        if (atUserIds != null && !atUserIds.isEmpty()) {
            StringBuilder mentionSuffix = new StringBuilder();
            for (String userId : atUserIds) {
                if (!isBlank(userId)) {
                    String trimmed = userId.trim();
                    userIds.add(trimmed);
                    String mentionToken = "@" + trimmed;
                    if (!content.contains(mentionToken)) {
                        if (mentionSuffix.length() > 0) {
                            mentionSuffix.append(' ');
                        }
                        mentionSuffix.append(mentionToken);
                    }
                }
            }
            if (mentionSuffix.length() > 0) {
                content = content + "\n" + mentionSuffix;
            }
        }

        JSONObject body = new JSONObject(true);
        body.put("msgtype", "text");
        JSONObject textObj = new JSONObject(true);
        textObj.put("content", content);
        body.put("text", textObj);
        if (!userIds.isEmpty()) {
            JSONObject atObj = new JSONObject(true);
            atObj.put("atUserIds", userIds);
            body.put("at", atObj);
        }

        HttpURLConnection connection = (HttpURLConnection) new URL(targetUrl).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
        connection.setReadTimeout(READ_TIMEOUT_MILLIS);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

        byte[] payload = body.toJSONString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(payload);
        }

        int statusCode = connection.getResponseCode();
        InputStream stream = statusCode >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String responseText = readAll(stream);
        if (statusCode < 200 || statusCode >= 300) {
            throw new IOException("钉钉机器人 Webhook 请求失败(" + statusCode + "): " + responseText);
        }
        if (!isBlank(responseText)) {
            JSONObject result = JSON.parseObject(responseText);
            if (result != null && result.getIntValue("errcode") != 0) {
                throw new IOException("钉钉机器人 Webhook 返回错误("
                        + result.getIntValue("errcode") + "): " + result.getString("errmsg"));
            }
        }
    }

    public static String buildSignedUrl(String webhookUrl, String secret, long timestampMillis) throws IOException {
        if (isBlank(secret)) {
            return webhookUrl;
        }
        try {
            String stringToSign = timestampMillis + "\n" + secret.trim();
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signData = mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8));
            String sign = URLEncoder.encode(Base64.getEncoder().encodeToString(signData), "UTF-8");
            String separator = webhookUrl.contains("?") ? "&" : "?";
            return webhookUrl + separator + "timestamp=" + timestampMillis + "&sign=" + sign;
        } catch (GeneralSecurityException e) {
            throw new IOException("计算钉钉机器人加签签名失败", e);
        }
    }

    private static String readAll(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (builder.length() > 0) {
                    builder.append('\n');
                }
                builder.append(line);
            }
        }
        return builder.toString();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
