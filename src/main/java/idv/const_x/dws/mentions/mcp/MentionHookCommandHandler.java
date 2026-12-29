package idv.const_x.dws.mentions.mcp;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;
import idv.const_x.dws.mentions.MentionSettingProxy;
import idv.const_x.dws.mentions.MessageFilterGroup;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 钉钉消息提醒本地命令处理器，为 MCP 工具提供底层业务操作。
 */
public class MentionHookCommandHandler implements IMentionHookCommandHandler {
    private static final long REPLY_WAIT_SECONDS = 30L;

    private final MentionService service;
    private final MentionSettingProxy settingProxy;
    private final ConsoleIOProxy console;
    private final Runnable onMessagesChanged;
    private final Runnable onConfigChanged;

    public MentionHookCommandHandler(MentionService service, MentionSettingProxy settingProxy,
                                     ConsoleIOProxy console, Runnable onMessagesChanged,
                                     Runnable onConfigChanged) {
        if (service == null) {
            throw new IllegalArgumentException("service 不能为空");
        }
        this.service = service;
        this.settingProxy = settingProxy;
        this.console = console == null ? ConsoleIOProxy.getInstance() : console;
        this.onMessagesChanged = onMessagesChanged;
        this.onConfigChanged = onConfigChanged;
    }

    @Override
    public JSONObject snapshot() {
        return buildSnapshotJson(service);
    }

    @Override
    public JSONObject delete(JSONObject request) {
        if (request == null) {
            return errorResponse("请求参数不能为空");
        }
        JSONArray idsArray = request.getJSONArray("messageIds");
        if (idsArray == null || idsArray.isEmpty()) {
            return errorResponse("messageIds 不能为空");
        }
        Set<String> requestedIds = new LinkedHashSet<String>();
        for (int i = 0; i < idsArray.size(); i++) {
            String id = idsArray.getString(i);
            if (id != null && !id.trim().isEmpty()) {
                requestedIds.add(id.trim());
            }
        }
        if (requestedIds.isEmpty()) {
            return errorResponse("messageIds 不能为空");
        }

        List<MentionMessage> deleted = service.dismissByIds(requestedIds);
        List<MentionMessage> markReadTargets = new ArrayList<MentionMessage>();
        Set<String> deletedIds = new LinkedHashSet<String>();
        for (MentionMessage message : deleted) {
            deletedIds.add(message.getMessageId());
            if (message.supportsBackendMarkRead()) {
                markReadTargets.add(message);
            }
        }
        if (!markReadTargets.isEmpty()) {
            service.markReadInBackground(console, markReadTargets);
        }
        if (!deleted.isEmpty()) {
            notifyMessagesChanged();
        }

        JSONArray deletedJson = new JSONArray();
        deletedJson.addAll(deletedIds);
        JSONArray missingJson = new JSONArray();
        for (String id : requestedIds) {
            if (!deletedIds.contains(id)) {
                missingJson.add(id);
            }
        }

        JSONObject result = new JSONObject(true);
        result.put("ok", true);
        result.put("action", "delete");
        result.put("deletedCount", deletedIds.size());
        result.put("deletedIds", deletedJson);
        result.put("missingIds", missingJson);
        return result;
    }

    @Override
    public JSONObject reply(JSONObject request) {
        if (request == null) {
            return errorResponse("请求参数不能为空");
        }
        String messageId = request.getString("messageId");
        String text = request.getString("text");
        if (messageId == null || messageId.trim().isEmpty()) {
            return errorResponse("messageId 不能为空");
        }
        if (text == null || text.trim().isEmpty()) {
            return errorResponse("回复内容 text 不能为空");
        }
        MentionMessage target = service.findMessage(messageId.trim());
        if (target == null) {
            return errorResponse("未找到指定消息: " + messageId);
        }
        if (!target.supportsReply()) {
            return errorResponse("该消息不支持回复: " + messageId);
        }

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Exception> failureRef = new AtomicReference<Exception>();
        try {
            service.replyInBackground(console, target, text.trim(), error -> {
                failureRef.set(error);
                latch.countDown();
            });
            if (!latch.await(REPLY_WAIT_SECONDS, TimeUnit.SECONDS)) {
                return errorResponse("回复超时: " + messageId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return errorResponse("回复被中断: " + e.getMessage());
        } catch (RuntimeException e) {
            return errorResponse("回复失败: " + e.getMessage());
        }
        if (failureRef.get() != null) {
            return errorResponse("回复失败: " + failureRef.get().getMessage());
        }
        target.markReplied();
        notifyMessagesChanged();

        JSONObject result = new JSONObject(true);
        result.put("ok", true);
        result.put("action", "reply");
        result.put("messageId", target.getMessageId());
        return result;
    }

    @Override
    public JSONObject sendMessage(JSONObject request) {
        if (request == null) {
            return errorResponse("请求参数不能为空");
        }
        String content = request.getString("content");
        String groupName = trimToEmpty(request.getString("groupName"));
        String userName = trimToEmpty(request.getString("userName"));
        String title = trimToEmpty(request.getString("title"));
        if (trimToEmpty(content).isEmpty()) {
            return errorResponse("消息内容 content 不能为空");
        }
        if (groupName.isEmpty() && userName.isEmpty()) {
            return errorResponse("未指定 groupName 时，私发消息必须提供 userName");
        }

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<MentionService.SendMessageResult> successRef =
                new AtomicReference<MentionService.SendMessageResult>();
        AtomicReference<Exception> failureRef = new AtomicReference<Exception>();
        try {
            service.sendMessageToTargetInBackground(console, content, groupName, userName, title,
                    res -> {
                        successRef.set(res);
                        latch.countDown();
                    },
                    error -> {
                        failureRef.set(error);
                        latch.countDown();
                    });
            if (!latch.await(REPLY_WAIT_SECONDS, TimeUnit.SECONDS)) {
                return errorResponse("发送消息超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return errorResponse("发送消息被中断: " + e.getMessage());
        } catch (RuntimeException e) {
            return errorResponse("发送消息失败: " + e.getMessage());
        }
        if (failureRef.get() != null) {
            return errorResponse("发送消息失败: " + failureRef.get().getMessage());
        }

        MentionService.SendMessageResult sendResult = successRef.get();
        JSONObject result = new JSONObject(true);
        result.put("ok", true);
        result.put("action", "sendMessage");
        result.put("mode", sendResult.groupMode ? "group" : "direct");
        if (!sendResult.groupName.isEmpty()) {
            result.put("groupName", sendResult.groupName);
        }
        if (!sendResult.conversationId.isEmpty()) {
            result.put("conversationId", sendResult.conversationId);
        }
        if (!sendResult.userName.isEmpty()) {
            result.put("userName", sendResult.userName);
        }
        if (!sendResult.openDingTalkId.isEmpty()) {
            result.put("openDingTalkId", sendResult.openDingTalkId);
        }
        if (!sendResult.userId.isEmpty()) {
            result.put("userId", sendResult.userId);
        }
        if (!sendResult.title.isEmpty()) {
            result.put("title", sendResult.title);
        }
        return result;
    }

    @Override
    public JSONObject clear(JSONObject request) {
        if (request == null) {
            return errorResponse("请求参数不能为空");
        }
        String list = request.getString("list");
        if (list == null || list.trim().isEmpty()) {
            return errorResponse("list 不能为空（支持 focused / ignored / all）");
        }
        String normalized = list.trim().toLowerCase(Locale.ROOT);
        List<MentionMessage> drained = new ArrayList<MentionMessage>();
        if ("focused".equals(normalized)) {
            drained.addAll(service.drainMessages(service.messages(false)));
        } else if ("ignored".equals(normalized)) {
            drained.addAll(service.drainMessages(service.messages(true)));
        } else if ("all".equals(normalized)) {
            drained.addAll(service.drainMessages(service.messages(false)));
            drained.addAll(service.drainMessages(service.messages(true)));
        } else {
            return errorResponse("不支持的列表类型: " + list + "（仅支持 focused / ignored / all）");
        }
        if (!drained.isEmpty()) {
            service.markReadInBackground(console, drained);
            notifyMessagesChanged();
        }
        JSONObject result = new JSONObject(true);
        result.put("ok", true);
        result.put("action", "clear");
        result.put("list", normalized);
        result.put("clearedCount", drained.size());
        return result;
    }

    @Override
    public JSONObject getRules() {
        if (settingProxy == null) {
            return errorResponse("配置代理不可用，无法读取规则");
        }
        try {
            JSONObject config = settingProxy.read();
            JSONObject result = new JSONObject(true);
            result.put("ok", true);
            result.put("action", "getRules");
            result.put("importent", normalizeRuleArray(config.getJSONArray("importent")));
            result.put("ignores", normalizeRuleArray(config.getJSONArray("ignores")));
            JSONArray atUserName = config.getJSONArray("atUserName");
            result.put("atUserName", atUserName == null ? new JSONArray() : atUserName);
            result.put("messagePushEnabled", config.getBooleanValue(MentionSettingProxy.MESSAGE_PUSH_ENABLED));
            return result;
        } catch (IOException e) {
            return errorResponse("读取规则配置失败: " + e.getMessage());
        }
    }

    @Override
    public JSONObject addRule(JSONObject request) {
        if (request == null) {
            return errorResponse("请求参数不能为空");
        }
        if (settingProxy == null) {
            return errorResponse("配置代理不可用，无法新增规则");
        }
        String ruleType = normalizeRuleType(request.getString("type"));
        if (ruleType == null) {
            return errorResponse("type 不能为空，仅支持 importent 或 ignores");
        }
        JSONObject rawRule = request.getJSONObject("rule");
        if (rawRule == null) {
            return errorResponse("rule 不能为空且必须为 JSON 对象");
        }
        String ruleName = trimToEmpty(rawRule.getString("name"));
        if (ruleName.isEmpty()) {
            return errorResponse("新增规则必须指定非空名称 name");
        }
        try {
            JSONObject config = settingProxy.read();
            JSONArray rules = normalizeRuleArray(config.getJSONArray(ruleType));
            if (findRuleIndexByName(rules, ruleName) >= 0) {
                return errorResponse("规则已存在，请使用 mentionRuleUpdate 更新: " + ruleName);
            }
            JSONObject normalizedRule = MessageFilterGroup.fromJson(rawRule).toJson();
            rules.add(normalizedRule);
            config.put(ruleType, rules);
            settingProxy.write(config);
            notifyConfigChanged();

            JSONObject result = new JSONObject(true);
            result.put("ok", true);
            result.put("action", "addRule");
            result.put("type", ruleType);
            result.put("rule", normalizedRule);
            result.put("totalCount", rules.size());
            return result;
        } catch (IOException e) {
            return errorResponse("保存新增规则失败: " + e.getMessage());
        }
    }

    @Override
    public JSONObject updateRule(JSONObject request) {
        if (request == null) {
            return errorResponse("请求参数不能为空");
        }
        if (settingProxy == null) {
            return errorResponse("配置代理不可用，无法更新规则");
        }
        String ruleType = normalizeRuleType(request.getString("type"));
        if (ruleType == null) {
            return errorResponse("type 不能为空，仅支持 importent 或 ignores");
        }
        JSONObject rawRule = request.getJSONObject("rule");
        if (rawRule == null) {
            return errorResponse("rule 不能为空且必须为 JSON 对象");
        }
        String targetName = trimToEmpty(request.getString("targetName"));
        if (targetName.isEmpty()) {
            targetName = trimToEmpty(rawRule.getString("name"));
        }
        if (targetName.isEmpty()) {
            return errorResponse("请提供要更新的规则名称（targetName 或 rule.name）");
        }
        try {
            JSONObject config = settingProxy.read();
            JSONArray rules = normalizeRuleArray(config.getJSONArray(ruleType));
            int index = findRuleIndexByName(rules, targetName);
            if (index < 0) {
                return errorResponse("未找到指定名称的规则: " + targetName);
            }
            JSONObject mergedInput = JSON.parseObject(rawRule.toJSONString());
            if (trimToEmpty(mergedInput.getString("name")).isEmpty()) {
                mergedInput.put("name", targetName);
            }
            String newName = trimToEmpty(mergedInput.getString("name"));
            if (!newName.equals(targetName) && findRuleIndexByName(rules, newName) >= 0) {
                return errorResponse("目标规则名称已存在: " + newName);
            }
            JSONObject normalizedRule = MessageFilterGroup.fromJson(mergedInput).toJson();
            rules.set(index, normalizedRule);
            config.put(ruleType, rules);
            settingProxy.write(config);
            notifyConfigChanged();

            JSONObject result = new JSONObject(true);
            result.put("ok", true);
            result.put("action", "updateRule");
            result.put("type", ruleType);
            result.put("rule", normalizedRule);
            result.put("totalCount", rules.size());
            return result;
        } catch (IOException e) {
            return errorResponse("更新规则配置失败: " + e.getMessage());
        }
    }

    @Override
    public JSONObject setMessagePushEnabled(JSONObject request) {
        if (request == null) {
            return errorResponse("请求参数不能为空");
        }
        if (settingProxy == null) {
            return errorResponse("配置代理不可用，无法更新推送开关");
        }
        Boolean enabled = request.getBoolean("enabled");
        if (enabled == null) {
            return errorResponse("enabled 不能为空，必须为布尔值 true 或 false");
        }
        try {
            JSONObject config = settingProxy.read();
            config.put(MentionSettingProxy.MESSAGE_PUSH_ENABLED, enabled);
            settingProxy.write(config);
            notifyConfigChanged();

            JSONObject result = new JSONObject(true);
            result.put("ok", true);
            result.put("action", "setMessagePushEnabled");
            result.put("enabled", enabled);
            return result;
        } catch (IOException e) {
            return errorResponse("更新重要消息后台推送开关失败: " + e.getMessage());
        }
    }

    public static JSONObject buildSnapshotJson(MentionService service) {
        List<MentionMessage> focused = service.messages(false);
        List<MentionMessage> ignored = service.messages(true);
        JSONObject snapshot = new JSONObject(true);
        snapshot.put("ok", true);
        snapshot.put("timestamp", System.currentTimeMillis());
        snapshot.put("focusedCount", focused.size());
        snapshot.put("ignoredCount", ignored.size());
        snapshot.put("focusedMessages", toJsonArray(focused));
        snapshot.put("ignoredMessages", toJsonArray(ignored));
        return snapshot;
    }

    private static JSONArray toJsonArray(List<MentionMessage> messages) {
        JSONArray array = new JSONArray(messages.size());
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        for (MentionMessage message : messages) {
            array.add(toJson(message, format));
        }
        return array;
    }

    private static JSONObject toJson(MentionMessage message, SimpleDateFormat format) {
        JSONObject item = new JSONObject(true);
        Date sendTime = message.getSendTime();
        item.put("messageId", message.getMessageId());
        item.put("conversationId", message.getConversationId());
        item.put("conversationName", message.getConversationName());
        item.put("senderName", message.getSenderName());
        item.put("senderOpenDingTalkId", message.getSenderOpenDingTalkId());
        item.put("text", message.getText());
        item.put("sendTime", sendTime == null ? null : sendTime.getTime());
        item.put("sendTimeText", sendTime == null ? null : format.format(sendTime));
        item.put("singleChat", message.isSingleChat());
        item.put("atMeOrAll", message.isAtMeOrAll());
        item.put("unread", message.getUnread());
        item.put("read", message.isRead());
        item.put("sourceType", message.getSourceType().name());
        item.put("important", message.isImportant());
        item.put("matchedRuleName", message.getMatchedRuleName());
        item.put("pinned", message.isPinned());
        item.put("viewed", message.isViewed());
        item.put("replied", message.isReplied());
        item.put("displayStatus", message.getDisplayStatus());
        return item;
    }

    private static String normalizeRuleType(String type) {
        String value = trimToEmpty(type);
        if ("importent".equalsIgnoreCase(value) || "important".equalsIgnoreCase(value)) {
            return "importent";
        }
        if ("ignores".equalsIgnoreCase(value) || "ignore".equalsIgnoreCase(value)) {
            return "ignores";
        }
        return null;
    }

    private static JSONArray normalizeRuleArray(JSONArray source) {
        JSONArray result = new JSONArray();
        if (source == null) {
            return result;
        }
        for (int i = 0; i < source.size(); i++) {
            JSONObject item = source.getJSONObject(i);
            if (item != null) {
                result.add(MessageFilterGroup.fromJson(item).toJson());
            }
        }
        return result;
    }

    private static int findRuleIndexByName(JSONArray rules, String name) {
        for (int i = 0; i < rules.size(); i++) {
            JSONObject item = rules.getJSONObject(i);
            if (item != null && name.equals(trimToEmpty(item.getString("name")))) {
                return i;
            }
        }
        return -1;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private void notifyMessagesChanged() {
        if (onMessagesChanged != null) {
            onMessagesChanged.run();
        }
    }

    private void notifyConfigChanged() {
        if (onConfigChanged != null) {
            onConfigChanged.run();
        }
    }

    private static JSONObject errorResponse(String message) {
        JSONObject error = new JSONObject(true);
        error.put("ok", false);
        error.put("error", message);
        return error;
    }
}
