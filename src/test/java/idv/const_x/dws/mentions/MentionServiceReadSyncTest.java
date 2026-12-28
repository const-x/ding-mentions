package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MentionServiceReadSyncTest {
    private Path configDir;
    private String previousConfigDir;
    private MentionService service;

    @Before
    public void setUp() throws Exception {
        previousConfigDir = System.getProperty("config.dir");
        configDir = Files.createTempDirectory("ding-mentions-read-sync-test");
        Files.createDirectories(configDir.resolve("config"));
        System.setProperty("config.dir", configDir.toString());
    }

    @After
    public void tearDown() {
        if (service != null) service.close();
        if (previousConfigDir == null) System.clearProperty("config.dir");
        else System.setProperty("config.dir", previousConfigDir);
    }

    @Test
    public void marksDisplayedMessagesAsReadWhenConversationDisappearsInNextRefresh() throws Throwable {
        writeConfig(rule("普通忽略", "忽略关键字", false));
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();

        StubDwsCli cli = new StubDwsCli();
        service = new MentionService(settingProxy, cli);

        long now = System.currentTimeMillis();
        cli.unreadConversations.put("conv-1", conversation("conv-1", "群1", now));
        cli.unreadConversations.put("conv-2", conversation("conv-2", "群2", now));
        cli.queriedItems.add(rawChatMessage("m1", "conv-1", "正常消息", now));
        cli.queriedItems.add(rawChatMessage("m2", "conv-2", "忽略关键字 消息", now));

        List<MentionMessage> first = service.refresh(ConsoleIOProxy.getInstance());
        assertEquals(1, first.size());
        assertEquals(1, service.messages(true).size());
        assertFalse(first.get(0).isViewed());
        assertFalse(service.messages(true).get(0).isViewed());

        // 下一轮刷新：conv-1 仍在未读会话中（未有新消息，被 latestQueriedMessageTimes 跳过），conv-2 已在其他地方已读
        cli.unreadConversations.clear();
        cli.unreadConversations.put("conv-1", conversation("conv-1", "群1", now));
        cli.queriedItems.clear();

        List<MentionMessage> second = service.refresh(ConsoleIOProxy.getInstance());
        assertEquals(1, second.size());
        assertFalse(second.get(0).isViewed());
        assertFalse(second.get(0).isRead());

        assertEquals(1, service.messages(true).size());
        MentionMessage ignored = service.messages(true).get(0);
        assertTrue(ignored.isViewed());
        assertTrue(ignored.isRead());
        assertEquals("已读", ignored.getDisplayStatus());

        // 再下一轮：所有会话都已读
        cli.unreadConversations.clear();
        List<MentionMessage> third = service.refresh(ConsoleIOProxy.getInstance());
        assertEquals(1, third.size());
        assertTrue(third.get(0).isViewed());
        assertTrue(third.get(0).isRead());
        assertEquals("已读", third.get(0).getDisplayStatus());
    }

    @Test
    public void marksDisplayedDingMessageAsReadWhenMissingFromNextDingRefresh() throws Throwable {
        writeConfig();
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();

        StubDwsCli cli = new StubDwsCli();
        service = new MentionService(settingProxy, cli);

        cli.unreadConversations.put("conv-1", conversation("conv-1", "群1", 1000L));
        cli.dingItems.add(rawDingMessage("ding-1", "请查收DING", 1000L));
        cli.dingItems.add(rawDingMessage("ding-2", "另一个DING", 1000L));

        List<MentionMessage> first = service.refresh(ConsoleIOProxy.getInstance());
        assertEquals(2, first.size());
        assertFalse(first.get(0).isViewed());
        assertFalse(first.get(1).isViewed());

        // 下一轮：会话都已读，且 ding-1 已在其他地方已读，仅剩 ding-2 未读
        cli.unreadConversations.clear();
        cli.dingItems.clear();
        cli.dingItems.add(rawDingMessage("ding-2", "另一个DING", 1000L));

        List<MentionMessage> second = service.refresh(ConsoleIOProxy.getInstance());
        assertEquals(2, second.size());

        MentionMessage ding1 = findById(second, "ding-1");
        MentionMessage ding2 = findById(second, "ding-2");
        assertTrue(ding1.isViewed());
        assertTrue(ding1.isRead());
        assertFalse(ding2.isViewed());
        assertFalse(ding2.isRead());
    }

    private MentionMessage findById(List<MentionMessage> messages, String id) {
        for (MentionMessage message : messages) {
            if (id.equals(message.getMessageId())) return message;
        }
        throw new AssertionError("Missing message: " + id);
    }

    private void writeConfig(JSONObject... ignoreRules) throws Exception {
        JSONObject config = new JSONObject();
        config.put("lookbackMinutes", 0);
        JSONArray ignores = new JSONArray();
        Collections.addAll(ignores, ignoreRules);
        config.put("ignores", ignores);
        Files.write(configDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));
    }

    private JSONObject rule(String name, String keyword, boolean directMarkRead) {
        JSONObject rule = new JSONObject();
        rule.put("name", name);
        rule.put("includeKeywords", Collections.singletonList(keyword));
        rule.put("directMarkRead", directMarkRead);
        return rule;
    }

    private DwsJson.UnreadConversation conversation(String id, String name, long lastMsgCreateAt) {
        return new DwsJson.UnreadConversation(id, name, Boolean.FALSE, 1, 0, lastMsgCreateAt);
    }

    private JSONObject rawChatMessage(String messageId, String conversationId, String text, long createTime) {
        JSONObject message = new JSONObject();
        message.put("messageId", messageId);
        message.put("openConversationId", conversationId);
        message.put("title", conversationId);
        message.put("senderName", "张三");
        message.put("senderId", "sender-1");
        message.put("content", text);
        message.put("createAt", createTime);
        message.put("unread", true);
        return message;
    }

    private JSONObject rawDingMessage(String messageId, String text, long createTime) {
        JSONObject message = new JSONObject();
        message.put("openDingId", messageId);
        message.put("senderName", "李四");
        message.put("senderId", "sender-2");
        message.put("content", text);
        message.put("createTime", createTime);
        return message;
    }

    private static class StubDwsCli extends DwsCli {
        final Map<String, DwsJson.UnreadConversation> unreadConversations =
                new LinkedHashMap<String, DwsJson.UnreadConversation>();
        final JSONArray queriedItems = new JSONArray();
        final JSONArray dingItems = new JSONArray();

        StubDwsCli() {
            super("dws");
        }

        @Override
        protected Map<String, DwsJson.UnreadConversation> unreadConversations(ConsoleIOProxy console) {
            return new LinkedHashMap<String, DwsJson.UnreadConversation>(unreadConversations);
        }

        @Override
        JSONObject listUnreadConversationMessages(ConsoleIOProxy console,
                                                  List<DwsJson.UnreadConversation> conversations,
                                                  Date listStart, Date listEnd, boolean lookback) {
            JSONObject root = new JSONObject();
            root.put("items", new JSONArray(queriedItems));
            return root;
        }

        @Override
        protected JSONObject searchConversationMessages(ConsoleIOProxy console, DwsJson.UnreadConversation conversation,
                                                        Date listEnd, int limit) {
            JSONObject root = new JSONObject();
            root.put("items", new JSONArray());
            return root;
        }

        @Override
        JSONObject listDingMessages(ConsoleIOProxy console) {
            JSONObject root = new JSONObject();
            root.put("items", new JSONArray(dingItems));
            return root;
        }
    }
}
