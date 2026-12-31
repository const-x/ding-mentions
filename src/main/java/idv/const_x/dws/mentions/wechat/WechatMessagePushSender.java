package idv.const_x.dws.mentions.wechat;

import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionSettingProxy;
import idv.const_x.dws.mentions.push.MessagePushSender;

import java.io.IOException;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class WechatMessagePushSender implements MessagePushSender {
    private static final String APP_ID = MentionSettingProxy.WECHAT_APP_ID_KEY;
    private static final String APP_SECRET = MentionSettingProxy.WECHAT_APP_SECRET_KEY;
    private static final String OPEN_ID = MentionSettingProxy.OPEN_ID_KEY;
    private static final String TEMPLATE_ID = MentionSettingProxy.WECHAT_TEMPLATE_ID_KEY;
    private static final String ENV_ID = MentionSettingProxy.WECHAT_ENV_ID_KEY;
    private final MentionSettingProxy settingProxy;
    private final WechatCloudFunctionClient cloudFunctionClient;
    private volatile ConsoleIOProxy console;


    public WechatMessagePushSender(MentionSettingProxy settingProxy, ConsoleIOProxy console) {
        this(settingProxy, console, new WechatCloudFunctionClient(settingProxy, console));
    }

    public WechatMessagePushSender(MentionSettingProxy settingProxy, ConsoleIOProxy console,
                                   WechatCloudFunctionClient cloudFunctionClient) {
        this.settingProxy = settingProxy;
        this.console = console;
        this.cloudFunctionClient = cloudFunctionClient;
    }

    public void setConsole(ConsoleIOProxy console) {
        if (console != null) {
            this.console = console;
            this.cloudFunctionClient.setConsole(console);
        }
    }

    @Override
    public void send(MentionMessage message, String label) throws Exception {
        JSONObject config = settingProxy.read();
        String appId = value(config, APP_ID);
        String secret = value(config, APP_SECRET);
        String openId = value(config, OPEN_ID);
        String templateId = value(config, TEMPLATE_ID);
        String envId = value(config, ENV_ID);
        if (blank(appId) || blank(secret) || blank(openId) || blank(templateId) ) {
            console.debug("微信小程序推送配置不完整，跳过消息: " + message.getMessageId());
            return;
        }
        String token = cloudFunctionClient.accessToken();
        if (blank(token)) return;
        console.debug("推送微信消息:"+message.getText());
        JSONObject result = send(token, openId, message.getText(), message.getSenderName(), message.getSendTime(),
                message.getConversationName(), label, templateId,envId);
        if (result.getIntValue("errcode") != 0) {
            console.warning("微信小程序推送返回错误: " + result.toJSONString());
        }
        console.info("微信小程序推送成功: " + message.getMessageId());
    }

    public JSONObject send(String accessToken, String openId, String text, String senderName, Date sendTime,
                     String conversationName, String label, String templateId,String envId) throws Exception {
        if (blank(templateId)) throw new IllegalArgumentException("消息模板 id 不能为空");
        JSONObject body = new JSONObject(true);
        body.put("touser", openId);
        body.put("template_id", templateId);
        body.put("page", "/pages/index/index");
        JSONObject data = new JSONObject(true);
        data.put("thing12", dataField(templateDataValue("thing12", text, "无内容")));
        data.put("name1", dataField(templateDataValue("name1", senderName, "未知发送人")));
        data.put("date5", dataField(formatTime(sendTime)));
        data.put("thing10", dataField(templateDataValue("thing10", conversationName, "未知会话")));
        data.put("thing26", dataField(templateDataValue("thing26", label, "重要")));
        body.put("data", data);
        String sendUrl = "https://api.weixin.qq.com/cgi-bin/message/subscribe/send";
        String url = sendUrl + "?access_token=" + URLEncoder.encode(accessToken, "UTF-8");
        JSONObject requested = cloudFunctionClient.request("POST", url, body.toJSONString());
        if (requested.getIntValue("errcode") == 0) {
            data.put("thing10", dataField(conversationName));
            data.put("thing12", dataField(text));
            cloudFunctionClient.archiveMessage(openId, accessToken, templateId, conversationName,
                    data, text, envId);
        }
        return requested;
    }

    public String exchangeCodeForOpenId(String code) throws Exception {
        JSONObject config = settingProxy.read();
        String appId = value(config, APP_ID);
        String secret = value(config, APP_SECRET);
        return exchangeCodeForOpenId(appId, secret, code);
    }

    public String exchangeCodeForOpenId(String appId, String secret, String code) throws Exception {
        if (blank(appId) && blank(secret)) throw new IllegalArgumentException("请先填写小程序 appId 和 secret");
        if (blank(appId)) throw new IllegalArgumentException("请先填写小程序 appId");
        if (blank(secret)) throw new IllegalArgumentException("请先填写小程序 secret");
        if (blank(code)) throw new IllegalArgumentException("用户身份 code 不能为空");

        String url = "https://api.weixin.qq.com/sns/jscode2session?appid="
                + URLEncoder.encode(appId.trim(), "UTF-8") + "&secret=" + URLEncoder.encode(secret.trim(), "UTF-8")
                + "&js_code=" + URLEncoder.encode(code.trim(), "UTF-8")
                + "&grant_type=authorization_code";
        JSONObject result;
        try {
            result = cloudFunctionClient.request("GET", url, null);
        } catch (Exception e) {
            console.warning("调用微信 jscode2session 失败: " + e.getMessage());
            throw e;
        }
        String openId = value(result, "openid");
        console.debug("换取openId结果:"+result.toJSONString());
        if (result.getIntValue("errcode") != 0 || blank(openId)) {
            throw new IOException("微信身份 code 转换失败: " + result.toJSONString());
        }
        return openId;
    }

    private static String formatTime(Date time) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(time == null ? new Date() : time);
    }

    private static String field(String value, String fallback) { return blank(value) ? fallback : value; }

    static String templateDataValue(String key, String value, String fallback) {
        int maxLength = "name1".equals(key) ? 10
                : key != null && key.startsWith("thing") ? 20 : Integer.MAX_VALUE;
        return truncate(field(value, fallback), maxLength);
    }

    static String truncate(String value, int maxLength) {
        if (value == null || maxLength < 1 || value.codePointCount(0, value.length()) <= maxLength) return value;
        return value.substring(0, value.offsetByCodePoints(0, maxLength));
    }

    private static JSONObject dataField(String value) {
        JSONObject field = new JSONObject(true);
        field.put("value", value);
        return field;
    }
    private static String value(JSONObject object, String key) { return object == null ? null : object.getString(key); }
    private static boolean blank(String value) { return value == null || value.trim().isEmpty(); }

    public static void main(String[] args) throws Exception {
        ConsoleIOProxy console = ConsoleIOProxy.getInstance();
        console.setLevel(ConsoleIOProxy.INFO_LEVEL_DEBUG);
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        WechatMessagePushSender sender = new WechatMessagePushSender(settingProxy, console);
        MentionMessage message = new MentionMessage(
                "test-" + System.currentTimeMillis(),
                "test-conversation",
                "本地测试会话",
                "本地测试",
                "",
                "这是一条本地测试推送消息",
                new Date(),
                false,
                Boolean.TRUE,
                true
        );
        sender.send(message, "测试");
    }
}
