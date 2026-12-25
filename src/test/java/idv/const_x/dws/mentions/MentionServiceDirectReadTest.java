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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MentionServiceDirectReadTest {
    private Path configDir;
    private String previousConfigDir;
    private RecordingMentionService service;

    @Before
    public void setUp() throws Exception {
        previousConfigDir = System.getProperty("config.dir");
        configDir = Files.createTempDirectory("ding-mentions-direct-read-test");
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
    public void directMarkReadRuleSkipsDisplayListsAndMarksConversationReadWhenEmpty() throws Exception {
        writeIgnoreConfig(
                rule("直接已读", "心跳", true)
        );
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new RecordingMentionService(settingProxy, 1);

        JSONArray items = new JSONArray();
        items.add(rawMessage("m1", "conv-1", "心跳 1", 1000L));
        items.add(rawMessage("m2", "conv-1", "心跳 2", 2000L));

        service.acceptQueriedMessages(items, ConsoleIOProxy.getInstance(),
                Collections.singletonList(conversation("conv-1", "测试群")));

        assertTrue(service.messages(false).isEmpty());
        assertTrue(service.messages(true).isEmpty());
        assertTrue("应在后台触发 cli.markRead", service.latch.await(5, TimeUnit.SECONDS));
        assertEquals(Collections.singletonList("conv-1:m2"), service.markedReads);
    }

    @Test
    public void directMarkReadDoesNotMarkConversationReadWhenOtherDisplayedMessageExistsInBatch() throws Exception {
        writeIgnoreConfig(
                rule("直接已读", "心跳", true)
        );
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new RecordingMentionService(settingProxy, 0);

        JSONArray items = new JSONArray();
        items.add(rawMessage("m-direct-before", "conv-1", "心跳", 1000L));
        items.add(rawMessage("m-normal", "conv-1", "请处理一下", 2000L));
        items.add(rawMessage("m-direct-after", "conv-1", "心跳", 3000L));

        service.acceptQueriedMessages(items, ConsoleIOProxy.getInstance(),
                Collections.singletonList(conversation("conv-1", "测试群")));
        waitForBackgroundExecutor();

        assertEquals(1, service.messages(false).size());
        assertEquals("m-normal", service.messages(false).get(0).getMessageId());
        assertTrue(service.messages(true).isEmpty());
        assertTrue(service.markedReads.isEmpty());
    }

    @Test
    public void directMarkReadDoesNotMarkConversationReadWhenNormalIgnoredMessageExists() throws Exception {
        writeIgnoreConfig(
                rule("普通忽略", "普通告警", false),
                rule("直接已读", "心跳", true)
        );
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new RecordingMentionService(settingProxy, 0);

        JSONArray items = new JSONArray();
        items.add(rawMessage("m-direct", "conv-1", "心跳", 1000L));
        items.add(rawMessage("m-ignored", "conv-1", "普通告警", 2000L));

        service.acceptQueriedMessages(items, ConsoleIOProxy.getInstance(),
                Collections.singletonList(conversation("conv-1", "测试群")));
        waitForBackgroundExecutor();

        assertTrue(service.messages(false).isEmpty());
        assertEquals(1, service.messages(true).size());
        assertEquals("m-ignored", service.messages(true).get(0).getMessageId());
        assertTrue(service.markedReads.isEmpty());
    }

    @Test
    public void directMarkReadDoesNotMarkConversationReadWhenEarlierDisplayedMessageExists() throws Exception {
        writeIgnoreConfig(
                rule("直接已读", "心跳", true)
        );
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new RecordingMentionService(settingProxy, 0);

        JSONArray firstBatch = new JSONArray();
        firstBatch.add(rawMessage("m-keep", "conv-1", "待处理消息", 1000L));
        service.acceptQueriedMessages(firstBatch, ConsoleIOProxy.getInstance(),
                Collections.singletonList(conversation("conv-1", "测试群")));

        JSONArray secondBatch = new JSONArray();
        secondBatch.add(rawMessage("m-direct", "conv-1", "心跳", 2000L));
        service.acceptQueriedMessages(secondBatch, ConsoleIOProxy.getInstance(),
                Collections.singletonList(conversation("conv-1", "测试群")));
        waitForBackgroundExecutor();

        assertEquals(1, service.messages(false).size());
        assertEquals("m-keep", service.messages(false).get(0).getMessageId());
        assertTrue(service.messages(true).isEmpty());
        assertTrue(service.markedReads.isEmpty());
    }

    @Test
    public void groupMentionEventDirectMarkReadRespectsOtherDisplayedMessages() throws Exception {
        writeIgnoreConfig(
                rule("直接已读", "心跳", true)
        );
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new RecordingMentionService(settingProxy, 1);

        List<MentionMessage> delivered = new ArrayList<MentionMessage>();
        service.handleGroupMentionEvent(ConsoleIOProxy.getInstance(),
                rawMessage("m-busy-keep", "conv-busy", "正常消息", 1000L), delivered::add);
        service.handleGroupMentionEvent(ConsoleIOProxy.getInstance(),
                rawMessage("m-busy-direct", "conv-busy", "心跳", 2000L), delivered::add);
        service.handleGroupMentionEvent(ConsoleIOProxy.getInstance(),
                rawMessage("m-empty-direct", "conv-empty", "心跳", 3000L), delivered::add);

        assertEquals(1, delivered.size());
        assertEquals("m-busy-keep", delivered.get(0).getMessageId());
        assertEquals(1, service.messages(false).size());
        assertTrue(service.messages(true).isEmpty());
        assertTrue(service.latch.await(5, TimeUnit.SECONDS));
        waitForBackgroundExecutor();
        assertEquals(Collections.singletonList("conv-empty:m-empty-direct"), service.markedReads);
    }

    private void waitForBackgroundExecutor() throws Exception {
        final CountDownLatch sync = new CountDownLatch(1);
        service.markReadInBackground(ConsoleIOProxy.getInstance(), Collections.<MentionMessage>emptyList());
        // Queue a no-op ding message to wait for single-thread markReadExecutor flush.
        MentionMessage barrier = new MentionMessage("barrier", "barrier", "DING", "s", null, "", null, false,
                Boolean.TRUE, false, MentionMessage.SourceType.DING) {
            @Override
            public boolean supportsBackendMarkRead() {
                sync.countDown();
                return false;
            }
        };
        service.markReadInBackground(ConsoleIOProxy.getInstance(), Collections.singletonList(barrier));
        assertTrue(sync.await(5, TimeUnit.SECONDS));
        Thread.sleep(50L);
    }

    private void writeIgnoreConfig(JSONObject... rules) throws Exception {
        JSONObject config = new JSONObject();
        JSONArray ignores = new JSONArray();
        ignores.addAll(Arrays.asList(rules));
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

    private DwsJson.UnreadConversation conversation(String id, String name) {
        return new DwsJson.UnreadConversation(id, name, Boolean.FALSE, 1, 0, 1000L);
    }

    private JSONObject rawMessage(String messageId, String conversationId, String content, long sendTime) {
        JSONObject raw = new JSONObject();
        raw.put("openMessageId", messageId);
        raw.put("openConversationId", conversationId);
        raw.put("title", "会话-" + conversationId);
        raw.put("senderName", "发送者");
        raw.put("content", content);
        raw.put("sendTime", sendTime);
        raw.put("_singleChat", false);
        return raw;
    }

    private static final class RecordingMentionService extends MentionService {
        private final List<String> markedReads = Collections.synchronizedList(new ArrayList<String>());
        private final CountDownLatch latch;

        RecordingMentionService(MentionSettingProxy settingProxy, int expectedCalls) {
            super(settingProxy);
            this.latch = new CountDownLatch(expectedCalls);
        }

        @Override
        void markConversationRead(ConsoleIOProxy console, String conversationId, String messageId) {
            markedReads.add(conversationId + ":" + messageId);
            latch.countDown();
        }
    }
}
