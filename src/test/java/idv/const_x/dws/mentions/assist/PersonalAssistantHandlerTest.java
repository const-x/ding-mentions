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
    private static final String TEST_WEBHOOK_URL = "https://oapi.dingtalk.com/robot/send?access_token=test-token";
    private static final String TEST_WEBHOOK_SECRET = "SEC-test-secret";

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
    }

    @Test
    public void skipsPollingWhenPersonalAssistantDisabledEvenWithGroupAndBotConfigured() throws Throwable {
        JSONObject assistantConfig = new JSONObject();
        assistantConfig.put("enabled", false);
        assistantConfig.put("conversationName", "自己的群");
        assistantConfig.put("botName", "广播员");
        assistantConfig.put("webhookUrl", TEST_WEBHOOK_URL);
        assistantConfig.put("webhookSecret", TEST_WEBHOOK_SECRET);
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
    }

    @Test
    public void buildsSignedWebhookUrlWhenSecretPresent() throws Exception {
        String unsigned = DingTalkWebhookClient.buildSignedUrl(TEST_WEBHOOK_URL, "", 1700000000000L);
        assertEquals(TEST_WEBHOOK_URL, unsigned);

        String signed = DingTalkWebhookClient.buildSignedUrl(TEST_WEBHOOK_URL, TEST_WEBHOOK_SECRET, 1700000000000L);
        assertTrue(signed.startsWith(TEST_WEBHOOK_URL + "&timestamp=1700000000000&sign="));
    }

    @Test
    public void pollsConfiguredGroupAndRepliesViaWebhookWithoutDuplication() throws Throwable {
        JSONObject assistantConfig = new JSONObject();
        assistantConfig.put("enabled", true);
        assistantConfig.put("conversationName", "自己的群");
        assistantConfig.put("botName", "广播员");
        assistantConfig.put("webhookUrl", TEST_WEBHOOK_URL);
        assistantConfig.put("webhookSecret", TEST_WEBHOOK_SECRET);
        JSONObject config = new JSONObject();
        config.put("personalAssistant", assistantConfig);
        Files.write(tempDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        assertTrue(settingProxy.isPersonalAssistantEnabled());
        assertEquals("自己的群", settingProxy.getPersonalAssistantConversationName());
        assertEquals("广播员", settingProxy.getPersonalAssistantBotName());
        assertEquals(TEST_WEBHOOK_URL, settingProxy.getPersonalAssistantWebhookUrl());
        assertEquals(TEST_WEBHOOK_SECRET, settingProxy.getPersonalAssistantWebhookSecret());

        StubCli cli = new StubCli();
        JSONObject group = new JSONObject();
        group.put("openConversationId", "cid-own-group");
        group.put("title", "自己的群");
        cli.groupResults.add(group);

        long baseTime = System.currentTimeMillis() - 10_000L;
        cli.conversationMessages.add(rawMessage("msg-history", "cid-own-group", "张三", "sender-1",
                "@广播员 历史消息", baseTime));

        service = new MentionService(settingProxy, cli);
        StubWebhookClient webhookClient = new StubWebhookClient();
        service.getPersonalAssistantService().setWebhookClient(webhookClient);

        // 即使不调用 service.refresh（消息列表暂停轮询），独立轮询仍可正常建立基准并处理新消息
        service.pollPersonalAssistantMessages(ConsoleIOProxy.getInstance());
        assertEquals(Collections.singletonList("cid-own-group"), cli.searchedConversationIds);
        assertTrue(webhookClient.replies.isEmpty());

        // 第二次独立轮询出现普通群消息 + 机器人自身消息 + @广播员 新消息
        webhookClient.replyLatch = new CountDownLatch(1);
        long now = System.currentTimeMillis();
        cli.conversationMessages.add(0, rawMessage("msg-normal", "cid-own-group", "李四", "sender-2",
                "普通聊天消息", now + 100L));
        JSONObject robotSelfMsg = rawMessage("msg-robot-echo", "cid-own-group", "广播员", "bot-id",
                "> 张三: @广播员 hello\n@user-1 你好! 请说口令:", now + 150L);
        robotSelfMsg.put("sendType", "robot");
        robotSelfMsg.put("senderType", "robot");
        cli.conversationMessages.add(0, robotSelfMsg);
        cli.conversationMessages.add(0, rawMessage("msg-bot", "cid-own-group", "王五", "sender-3",
                "@广播员 hello", now + 200L));

        service.pollPersonalAssistantMessages(ConsoleIOProxy.getInstance());
        assertTrue(webhookClient.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(Collections.singletonList(
                TEST_WEBHOOK_URL + "|" + TEST_WEBHOOK_SECRET + "|[user-3]|> 王五: @广播员 hello\n@user-3 你好! 请说口令:"),
                webhookClient.replies);

        // 第三次独立轮询同一批消息不再重复触发，追加用户口令回复完成交互
        webhookClient.replyLatch = new CountDownLatch(1);
        cli.conversationMessages.add(0, rawMessage("msg-bot-passcode", "cid-own-group", "王五", "sender-3",
                "@广播员 天王盖地虎", now + 300L));
        service.pollPersonalAssistantMessages(ConsoleIOProxy.getInstance());
        assertTrue(webhookClient.replyLatch.await(5, TimeUnit.SECONDS));
        assertEquals(2, webhookClient.replies.size());
        String passcodeReply = webhookClient.replies.get(1);
        String passcodePrefix = TEST_WEBHOOK_URL + "|" + TEST_WEBHOOK_SECRET + "|[user-3]|> 王五: @广播员 天王盖地虎\n@user-3 ";
        assertTrue(passcodeReply.startsWith(passcodePrefix));
        String passcodeBody = passcodeReply.substring(passcodePrefix.length());
        assertTrue("unexpected passcodeBody: [" + passcodeBody + "]",
                "口令正确 请继续".equals(passcodeBody)
                        || "口令错误 滚!(开个玩笑 其实没有口令)".equals(passcodeBody));

        // 再次轮询同一批消息不再重复触发，且早于记录时间 - 1 秒的历史消息不会触发
        cli.conversationMessages.add(rawMessage("msg-too-old", "cid-own-group", "张三", "sender-1",
                "@广播员 hello", now - 2_000L));
        service.pollPersonalAssistantMessages(ConsoleIOProxy.getInstance());
        assertEquals(2, webhookClient.replies.size());
    }

    @Test
    public void dispatchesToMatchedHandlerAndFallsBackToDefaultHandler() throws Throwable {
        JSONObject assistantConfig = new JSONObject();
        assistantConfig.put("enabled", true);
        assistantConfig.put("conversationName", "自己的群");
        assistantConfig.put("botName", "广播员");
        assistantConfig.put("webhookUrl", TEST_WEBHOOK_URL);
        JSONObject config = new JSONObject();
        config.put("personalAssistant", assistantConfig);
        Files.write(tempDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, new StubCli());

        StubWebhookClient webhookClient = new StubWebhookClient();
        PersonalAssistantService assistantService = new PersonalAssistantService(
                service, settingProxy, webhookClient, 5_000L);
        try {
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
                public void handle(MentionMessage message, MentionService mentionService, IOProxy console) {
                    console.println("运行正常");
                }
            });

            webhookClient.replyLatch = new CountDownLatch(1);
            MentionMessage statusMsg = new MentionMessage("m1", "cid-own-group", "自己的群",
                    "张三", "sender-1", "@广播员 status", new Date(), false, Boolean.TRUE, true);
            assistantService.handle(statusMsg, service, IOProxy.getInstance());
            assertTrue(webhookClient.replyLatch.await(5, TimeUnit.SECONDS));
            assertEquals(TEST_WEBHOOK_URL + "||[user-1]|> 张三: @广播员 status\n@user-1 运行正常",
                    webhookClient.replies.get(0));

            webhookClient.replyLatch = new CountDownLatch(1);
            MentionMessage unknownMsg = new MentionMessage("m2", "cid-own-group", "自己的群",
                    "李四", "sender-2", "@广播员 未知指令", new Date(), false, Boolean.TRUE, true);
            assistantService.handle(unknownMsg, service, IOProxy.getInstance());
            assertTrue(webhookClient.replyLatch.await(5, TimeUnit.SECONDS));
            String defaultReply = webhookClient.replies.get(1);
            String prefix = TEST_WEBHOOK_URL + "||[user-2]|> 李四: @广播员 未知指令\n@user-2 ";
            assertTrue(defaultReply.startsWith(prefix));
            String body = defaultReply.substring(prefix.length());
            String suffix = "\n\n- hello: 打个招呼\n- status: 查询当前状态";
            assertTrue(body.endsWith(suffix));
            String greeting = body.substring(0, body.length() - suffix.length());
            assertTrue("你有啥事?".equals(greeting)
                    || "啥事说!".equals(greeting)
                    || "别扯犊子说正事!".equals(greeting)
                    || "别废话".equals(greeting));
        } finally {
            assistantService.close();
        }
    }

    @Test
    public void supportsMultiTurnInteractiveConversationViaConsoleProxy() throws Throwable {
        JSONObject assistantConfig = new JSONObject();
        assistantConfig.put("enabled", true);
        assistantConfig.put("conversationName", "自己的群");
        assistantConfig.put("botName", "广播员");
        assistantConfig.put("webhookUrl", TEST_WEBHOOK_URL);
        assistantConfig.put("webhookSecret", TEST_WEBHOOK_SECRET);
        JSONObject config = new JSONObject();
        config.put("personalAssistant", assistantConfig);
        Files.write(tempDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, new StubCli());

        StubWebhookClient webhookClient = new StubWebhookClient();
        PersonalAssistantService assistantService = new PersonalAssistantService(
                service, settingProxy, webhookClient, 5_000L);
        try {
            assistantService.registerHandler(new IAssistantMessageHandler() {
                @Override
                public String getDescription() {
                    return "交互式部署";
                }

                @Override
                public String getKeyword() {
                    return "deploy";
                }

                @Override
                public void handle(MentionMessage message, MentionService mentionService, IOProxy console) {
                    console.println("准备执行发布");
                    if (!console.waittingComfirm("是否确认继续")) {
                        console.println("已取消发布");
                        return;
                    }
                    String env = console.waittingInput("请输入目标环境");
                    console.println("已发布到环境: " + env);
                }
            });

            // 第一轮：触发交互指令，收到“是否确认继续”提示
            webhookClient.replyLatch = new CountDownLatch(1);
            assistantService.handle(new MentionMessage("m1", "cid-own-group", "自己的群",
                    "张三", "sender-1", "@广播员 deploy", new Date(), false, Boolean.TRUE, true),
                    service, IOProxy.getInstance());
            assertTrue(webhookClient.replyLatch.await(5, TimeUnit.SECONDS));
            assertEquals(TEST_WEBHOOK_URL + "|" + TEST_WEBHOOK_SECRET
                    + "|[user-1]|> 张三: @广播员 deploy\n@user-1 准备执行发布\n是否确认继续[Y/N]:", webhookClient.replies.get(0));

            // 第二轮：同一用户回复 Y，收到下一轮“请输入目标环境”提示
            webhookClient.replyLatch = new CountDownLatch(1);
            assistantService.handle(new MentionMessage("m2", "cid-own-group", "自己的群",
                    "张三", "sender-1", "@广播员 Y", new Date(), false, Boolean.TRUE, true),
                    service, IOProxy.getInstance());
            assertTrue(webhookClient.replyLatch.await(5, TimeUnit.SECONDS));
            assertEquals(TEST_WEBHOOK_URL + "|" + TEST_WEBHOOK_SECRET
                    + "|[user-1]|> 张三: @广播员 Y\n@user-1 请输入目标环境:", webhookClient.replies.get(1));

            // 第三轮：同一用户回复 prod，交互结束并输出最终结果
            webhookClient.replyLatch = new CountDownLatch(1);
            assistantService.handle(new MentionMessage("m3", "cid-own-group", "自己的群",
                    "张三", "sender-1", "@广播员 prod", new Date(), false, Boolean.TRUE, true),
                    service, IOProxy.getInstance());
            assertTrue(webhookClient.replyLatch.await(5, TimeUnit.SECONDS));
            assertEquals(TEST_WEBHOOK_URL + "|" + TEST_WEBHOOK_SECRET
                    + "|[user-1]|> 张三: @广播员 prod\n@user-1 已发布到环境: prod", webhookClient.replies.get(2));
        } finally {
            assistantService.close();
        }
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
            public void handle(MentionMessage message, MentionService mentionService, IOProxy console) {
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

    private static class StubWebhookClient extends DingTalkWebhookClient {
        final List<String> replies = Collections.synchronizedList(new ArrayList<String>());
        volatile CountDownLatch replyLatch;

        @Override
        public void sendText(String webhookUrl, String secret, String text, List<String> atUserIds) {
            replies.add(webhookUrl + "|" + (secret == null ? "" : secret) + "|" + atUserIds + "|" + text);
            CountDownLatch latch = replyLatch;
            if (latch != null) {
                latch.countDown();
            }
        }
    }

    private static class StubCli extends DwsCli {
        final JSONArray groupResults = new JSONArray();
        final JSONArray conversationMessages = new JSONArray();
        final List<String> searchedConversationIds = new ArrayList<String>();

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
        protected String resolveUserIdByOpenDingTalkId(ConsoleIOProxy console, String openDingTalkId) {
            if ("sender-1".equals(openDingTalkId)) return "user-1";
            if ("sender-2".equals(openDingTalkId)) return "user-2";
            if ("sender-3".equals(openDingTalkId)) return "user-3";
            return null;
        }
    }
}
