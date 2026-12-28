package idv.const_x.dws.mentions.assist;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.DwsCli;
import idv.const_x.dws.mentions.DwsJson;
import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;
import idv.const_x.dws.mentions.MentionSettingProxy;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PersonalAssistantHandlerTest {
    private Path tempDir;
    private String previousConfigDir;
    private MentionService service;

    @Before
    public void setUp() throws Exception {
        previousConfigDir = System.getProperty("config.dir");
        tempDir = Files.createTempDirectory("ding-mentions-assistant-test");
        Files.createDirectories(tempDir.resolve("config"));
        System.setProperty("config.dir", tempDir.toString());
    }

    @After
    public void tearDown() {
        if (service != null) service.close();
        if (previousConfigDir == null) System.clearProperty("config.dir");
        else System.setProperty("config.dir", previousConfigDir);
    }

    @Test
    public void skipsPollingWhenPersonalAssistantNotConfigured() throws Throwable {
        Files.write(tempDir.resolve("config/dws-mentions.json"), "{}".getBytes(StandardCharsets.UTF_8));
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        StubCli cli = new StubCli();
        service = new MentionService(settingProxy, cli);

        List<MentionMessage> unread = service.refresh(ConsoleIOProxy.getInstance());
        service.startPersonalAssistantPolling(ConsoleIOProxy.getInstance());
        assertFalse(service.isPersonalAssistantPollingRunning());
        service.pollPersonalAssistantMessages(ConsoleIOProxy.getInstance());
        assertTrue(unread.isEmpty());
        assertTrue(cli.searchedConversationIds.isEmpty());
        assertTrue(cli.replies.isEmpty());
    }

    @Test
    public void skipsPollingWhenPersonalAssistantDisabledEvenWithGroupAndBotConfigured() throws Throwable {
        JSONObject assistantConfig = new JSONObject();
        assistantConfig.put("enabled", false);
        assistantConfig.put("conversationName", "自己的群");
        assistantConfig.put("botName", "广播员");
        JSONObject config = new JSONObject();
        config.put("personalAssistant", assistantConfig);
        Files.write(tempDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        assertFalse(settingProxy.isPersonalAssistantEnabled());
        StubCli cli = new StubCli();
        service = new MentionService(settingProxy, cli);

        service.startPersonalAssistantPolling(ConsoleIOProxy.getInstance());
        assertFalse(service.isPersonalAssistantPollingRunning());
        service.pollPersonalAssistantMessages(ConsoleIOProxy.getInstance());
        assertTrue(cli.searchedConversationIds.isEmpty());
        assertTrue(cli.replies.isEmpty());
    }

    @Test
    public void pollsConfiguredGroupAndRepliesOnlyToBotMentionsWithoutDuplication() throws Throwable {
        JSONObject assistantConfig = new JSONObject();
        assistantConfig.put("enabled", true);
        assistantConfig.put("conversationName", "自己的群");
        assistantConfig.put("botName", "广播员");
        JSONObject config = new JSONObject();
        config.put("personalAssistant", assistantConfig);
        Files.write(tempDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        assertTrue(settingProxy.isPersonalAssistantEnabled());
        assertEquals("自己的群", settingProxy.getPersonalAssistantConversationName());
        assertEquals("广播员", settingProxy.getPersonalAssistantBotName());

        StubCli cli = new StubCli();
        JSONObject group = new JSONObject();
        group.put("openConversationId", "cid-own-group");
        group.put("title", "自己的群");
        cli.groupResults.add(group);

        long baseTime = System.currentTimeMillis() - 10_000L;
        cli.conversationMessages.add(rawMessage("msg-history", "cid-own-group", "张三", "sender-1",
                "@广播员 历史消息", baseTime));

        service = new MentionService(settingProxy, cli);

        // 即使不调用 service.refresh（消息列表暂停轮询），独立轮询仍可正常建立基准并处理新消息
        service.pollPersonalAssistantMessages(ConsoleIOProxy.getInstance());
        assertEquals(Collections.singletonList("cid-own-group"), cli.searchedConversationIds);
        assertTrue(cli.replies.isEmpty());

        // 第二次独立轮询出现普通群消息 + @广播员 新消息
        cli.replyLatch = new CountDownLatch(1);
        long now = System.currentTimeMillis();
        cli.conversationMessages.add(0, rawMessage("msg-normal", "cid-own-group", "李四", "sender-2",
                "普通聊天消息", now + 100L));
        cli.conversationMessages.add(0, rawMessage("msg-bot", "cid-own-group", "王五", "sender-3",
                "@广播员 hello", now + 200L));

        service.pollPersonalAssistantMessages(ConsoleIOProxy.getInstance());
        assertTrue(cli.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(Collections.singletonList("true:cid-own-group:[sender-3]:你好 王五!"), cli.replies);

        // 第三次独立轮询同一批消息不再重复触发
        service.pollPersonalAssistantMessages(ConsoleIOProxy.getInstance());
        assertEquals(1, cli.replies.size());
    }

    @Test
    public void dispatchesToMatchedHandlerAndFallsBackToDefaultHandler() throws Throwable {
        Files.write(tempDir.resolve("config/dws-mentions.json"), "{}".getBytes(StandardCharsets.UTF_8));
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        StubCli cli = new StubCli();
        service = new MentionService(settingProxy, cli);

        PersonalAssistantService assistantService = new PersonalAssistantService(service, settingProxy);
        assistantService.registerHandler(new IAssistantMessageHandler() {
            @Override
            public String getDescription() {
                return "查询当前状态";
            }

            @Override
            public String getKeyword() {
                return "status";
            }

            @Override
            public void handle(MentionMessage message, MentionService mentionService, ConsoleIOProxy console) {
                PersonalAssistantService.replyText(message, mentionService, console, "运行正常");
            }
        });

        cli.replyLatch = new CountDownLatch(1);
        MentionMessage statusMsg = new MentionMessage("m1", "cid-own-group", "自己的群",
                "张三", "sender-1", "@广播员 status", new Date(), false, Boolean.TRUE, true);
        assistantService.handle(statusMsg, service, ConsoleIOProxy.getInstance());
        assertTrue(cli.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals("true:cid-own-group:[sender-1]:运行正常", cli.replies.get(0));

        cli.replyLatch = new CountDownLatch(1);
        MentionMessage unknownMsg = new MentionMessage("m2", "cid-own-group", "自己的群",
                "李四", "sender-2", "@广播员 未知指令", new Date(), false, Boolean.TRUE, true);
        assistantService.handle(unknownMsg, service, ConsoleIOProxy.getInstance());
        assertTrue(cli.replyLatch.await(5, TimeUnit.SECONDS));
        String defaultReply = cli.replies.get(1);
        String prefix = "true:cid-own-group:[sender-2]:";
        assertTrue(defaultReply.startsWith(prefix));
        String body = defaultReply.substring(prefix.length());
        String suffix = "\n当前可用指令:\n- hello: 打个招呼\n- status: 查询当前状态";
        assertTrue(body.endsWith(suffix));
        String greeting = body.substring(0, body.length() - suffix.length());
        assertTrue("你有啥事?".equals(greeting)
                || "啥事说!".equals(greeting)
                || "别扯犊子说正事!".equals(greeting)
                || "说".equals(greeting));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNullHandlerRegistration() throws Throwable {
        Files.write(tempDir.resolve("config/dws-mentions.json"), "{}".getBytes(StandardCharsets.UTF_8));
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, new StubCli());

        PersonalAssistantService assistantService = new PersonalAssistantService(service, settingProxy);
        assistantService.registerHandler(null);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsBlankKeywordHandlerRegistration() throws Throwable {
        Files.write(tempDir.resolve("config/dws-mentions.json"), "{}".getBytes(StandardCharsets.UTF_8));
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, new StubCli());

        PersonalAssistantService assistantService = new PersonalAssistantService(service, settingProxy);
        assistantService.registerHandler(new IAssistantMessageHandler() {
            @Override
            public String getDescription() {
                return "空关键字";
            }

            @Override
            public String getKeyword() {
                return "   ";
            }

            @Override
            public void handle(MentionMessage message, MentionService mentionService, ConsoleIOProxy console) {
            }
        });
    }

    @Test
    public void extractsGroupListFromResultGroups() {
        JSONObject group = new JSONObject();
        group.put("openConversationId", "cidTcGCoisnAq4834145UOmhg==");
        group.put("title", "自己的群");
        JSONArray groups = new JSONArray();
        groups.add(group);
        JSONObject result = new JSONObject();
        result.put("groups", groups);
        JSONObject root = new JSONObject();
        root.put("result", result);

        JSONArray extracted = DwsJson.items(root);
        assertEquals(1, extracted.size());
        assertEquals("cidTcGCoisnAq4834145UOmhg==", extracted.getJSONObject(0).getString("openConversationId"));
    }

    private static JSONObject rawMessage(String messageId, String conversationId, String senderName,
                                         String senderOpenDingTalkId, String text, long sendTimeMillis) {
        JSONObject item = new JSONObject();
        item.put("openMessageId", messageId);
        item.put("openConversationId", conversationId);
        item.put("senderName", senderName);
        item.put("senderOpenDingTalkId", senderOpenDingTalkId);
        item.put("content", text);
        item.put("sendTime", sendTimeMillis);
        return item;
    }

    private static class StubCli extends DwsCli {
        final JSONArray groupResults = new JSONArray();
        final JSONArray conversationMessages = new JSONArray();
        final List<String> searchedConversationIds = new ArrayList<String>();
        final List<String> replies = Collections.synchronizedList(new ArrayList<String>());
        volatile CountDownLatch replyLatch;

        StubCli() {
            super("dws");
        }

        @Override
        protected Map<String, DwsJson.UnreadConversation> unreadConversations(ConsoleIOProxy console) {
            return new LinkedHashMap<String, DwsJson.UnreadConversation>();
        }

        @Override
        protected JSONArray searchGroups(ConsoleIOProxy console, String query) {
            return groupResults;
        }

        @Override
        protected JSONObject searchConversationMessages(ConsoleIOProxy console, DwsJson.UnreadConversation conversation,
                                                        Date listEnd, int limit) {
            searchedConversationIds.add(conversation.id);
            JSONObject root = new JSONObject();
            root.put("items", conversationMessages);
            return root;
        }

        @Override
        protected void sendText(ConsoleIOProxy console, boolean group, String target, List<String> atOpenDingTalkIds,
                                String text) {
            replies.add(group + ":" + target + ":" + atOpenDingTalkIds + ":" + text);
            CountDownLatch latch = replyLatch;
            if (latch != null) latch.countDown();
        }
    }
}
