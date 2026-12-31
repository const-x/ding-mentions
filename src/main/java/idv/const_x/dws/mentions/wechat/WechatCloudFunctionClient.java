package idv.const_x.dws.mentions.wechat;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.MentionSettingProxy;
import idv.const_x.dws.mentions.config.RemoteConfigException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class WechatCloudFunctionClient {
    private static final String APP_ID = MentionSettingProxy.WECHAT_APP_ID_KEY;
    private static final String APP_SECRET = MentionSettingProxy.WECHAT_APP_SECRET_KEY;
    private static final String TOKEN = MentionSettingProxy.WECHAT_TOKEN_KEY;
    private static final String EXPIRES = MentionSettingProxy.WECHAT_EXPIRES_KEY;
    private static final String ENV_ID = MentionSettingProxy.WECHAT_ENV_ID_KEY;
    private static final String OPEN_ID = MentionSettingProxy.OPEN_ID_KEY;
    private static final String ADD_MESSAGE_FUNCTION = "addMessage";
    private static final long TOKEN_REFRESH_GRACE_MILLIS = 60L * 1000L;

    private final MentionSettingProxy settingProxy;
    private volatile ConsoleIOProxy console;

    public WechatCloudFunctionClient(MentionSettingProxy settingProxy, ConsoleIOProxy console) {
        this.settingProxy = settingProxy;
        this.console = console;
    }

    public void setConsole(ConsoleIOProxy console) {
        if (console != null) this.console = console;
    }

    public JSONObject invoke(String functionName, JSONObject payload) throws IOException {
        if (settingProxy == null) throw new IOException("微信云函数配置不可用");
        JSONObject config = settingProxy.read();
        String envId = value(config, ENV_ID);
        if (blank(envId)) throw new IOException("微信云环境 ID 未配置");
        return invoke(functionName, payload, accessToken(config), envId, value(config, OPEN_ID));
    }

    public String accessToken() throws IOException {
        if (settingProxy == null) throw new IOException("微信云函数配置不可用");
        return accessToken(settingProxy.read());
    }

    public JSONObject invoke(String functionName, JSONObject payload, String accessToken, String envId,
                             String openId) throws IOException {
        if (blank(functionName)) throw new IllegalArgumentException("微信云函数名称不能为空");
        if (blank(accessToken)) throw new IOException("微信 access token 不可用");
        if (blank(envId)) throw new IOException("微信云环境 ID 未配置");
        if (blank(openId)) throw new IOException("微信 openId 未配置");
        String url = "https://api.weixin.qq.com/tcb/invokecloudfunction?access_token="
                + URLEncoder.encode(accessToken, "UTF-8")
                + "&env=" + URLEncoder.encode(envId, "UTF-8")
                + "&name=" + URLEncoder.encode(functionName, "UTF-8");

        JSONObject requestPayload = payload == null
                ? new JSONObject(true) : JSON.parseObject(payload.toJSONString());
        requestPayload.put("openid", openId);
        String s = requestPayload.toJSONString();
        console.debug("发起云函数调用:" + url +" " + s);
        JSONObject outer = request("POST", url, s);
        console.debug("云函数调用返回:" + outer.toJSONString());
        if (outer.getIntValue("errcode") != 0) {
            throw new RemoteConfigException(String.valueOf(outer.getIntValue("errcode")),
                    "微信云函数 " + functionName + " 调用失败: " + outer.getString("errmsg"));
        }
        Object response = outer.get("resp_data");
        if (response == null) return outer;
        if (response instanceof JSONObject) return (JSONObject) response;
        try {
            JSONObject parsed = JSON.parseObject(String.valueOf(response));
            if (parsed == null) throw new IOException("微信云函数 " + functionName + " 返回空数据");
            return parsed;
        } catch (RuntimeException e) {
            throw new IOException("微信云函数 " + functionName + " 返回格式错误", e);
        }
    }

    public void archiveMessage(String openId, String accessToken, String templateId, String title,
                               JSONObject data, String content, String envId) throws IOException {
        if (blank(envId)) return;
        JSONObject body = new JSONObject(true);
        body.put("openid", openId);
        body.put("tmplId", templateId);
        body.put("title", fallback(title, "消息通知"));
        body.put("content", fallback(content, "无内容"));
        body.put("data", data);
        JSONObject result = invoke(ADD_MESSAGE_FUNCTION, body, accessToken, envId, openId);
        if (console != null) console.debug("调用微信云函数 addMessage 结果: " + result.toJSONString());
    }

    public JSONObject request(String method, String urlText, String body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(urlText).openConnection();
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (body != null) {
                connection.setDoOutput(true);
                OutputStream output = connection.getOutputStream();
                try {
                    output.write(body.getBytes(StandardCharsets.UTF_8));
                } finally {
                    output.close();
                }
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 400
                    ? connection.getInputStream() : connection.getErrorStream();
            String response = read(stream);
            if (status < 200 || status >= 400) throw new IOException("微信接口 HTTP " + status + ": " + response);
            JSONObject parsed = JSON.parseObject(response);
            if (parsed == null) throw new IOException("微信接口返回空数据");
            return parsed;
        } finally {
            connection.disconnect();
        }
    }

    private synchronized String accessToken(JSONObject config) throws IOException {
        String appId = value(config, APP_ID);
        String secret = value(config, APP_SECRET);
        if (blank(appId) || blank(secret)) throw new IOException("微信小程序 appId 或 secret 未配置");
        String token = value(config, TOKEN);
        long expires = config.getLongValue(EXPIRES);
        if (!blank(token) && expires >= System.currentTimeMillis() + TOKEN_REFRESH_GRACE_MILLIS) return token;

        String url = "https://api.weixin.qq.com/cgi-bin/token?grant_type=client_credential&appid="
                + URLEncoder.encode(appId, "UTF-8") + "&secret=" + URLEncoder.encode(secret, "UTF-8");
        JSONObject result = request("GET", url, null);
        String newToken = value(result, "access_token");
        int expiresIn = result.getIntValue("expires_in");
        if (blank(newToken) || expiresIn <= 0) throw new IOException("微信 token 获取失败: " + result.toJSONString());
        JSONObject tokenUpdate = new JSONObject(true);
        tokenUpdate.put(TOKEN, newToken);
        tokenUpdate.put(EXPIRES, System.currentTimeMillis() + expiresIn * 1000L);
        settingProxy.updateInternal(tokenUpdate);
        if (console != null) console.debug("微信 access token 已刷新");
        return newToken;
    }

    private static String read(InputStream stream) throws IOException {
        if (stream == null) return "";
        BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
        try {
            StringBuilder result = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) result.append(line);
            return result.toString();
        } finally {
            reader.close();
        }
    }

    private static String value(JSONObject object, String key) {
        return object == null ? null : object.getString(key);
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String fallback(String value, String fallback) {
        return blank(value) ? fallback : value;
    }
}
