package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MentionServiceReplyTest {
    private Path tempDir;
    private String previousConfigDir;
    private MentionService service;

    @Before
    public void setUp() throws Exception {
        previousConfigDir = System.getProperty("config.dir");
        tempDir = Files.createTempDirectory("ding-mentions-reply-test");
        Files.createDirectories(tempDir.resolve("config"));
        Files.write(tempDir.resolve("config/dws-mentions.json"), "{}".getBytes(StandardCharsets.UTF_8));
        System.setProperty("config.dir", tempDir.toString());
    }

    @After
    public void tearDown() {
        if (service != null) service.close();
        if (previousConfigDir == null) System.clearProperty("config.dir");
        else System.setProperty("config.dir", previousConfigDir);
    }

    @Test
    public void replyWithTextAndAttachmentsSendsBothAndCleansTempFiles() throws Exception {
        RecordingCli cli = new RecordingCli();
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, cli);

        File normalFile = Files.write(tempDir.resolve("report.txt"), "hello".getBytes(StandardCharsets.UTF_8)).toFile();
        File pastedImage = Files.write(tempDir.resolve("paste.png"), new byte[]{1, 2, 3}).toFile();
        MentionMessage msg = new MentionMessage("m1", "conv-1", "测试群", "张三", "sender-1",
                "hi", null, false, Boolean.TRUE, false);

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Exception> errorRef = new AtomicReference<Exception>();
        service.replyInBackground(ConsoleIOProxy.getInstance(), msg, "收到，请查收",
                Arrays.asList(normalFile, pastedImage), Collections.singleton(pastedImage), error -> {
                    errorRef.set(error);
                    latch.countDown();
                });

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(errorRef.get());
        assertEquals(Arrays.asList(
                "markdown:true:conv-1:[sender-1]:收到，请查收:[paste.png]",
                "file:false:conv-1:sender-1:report.txt"
        ), cli.calls);
        assertTrue(normalFile.exists());
        assertFalse(pastedImage.exists());
    }

    @Test
    public void replyWithImageAttachmentsOnlyUsesMarkdownWithoutTextReply() throws Exception {
        RecordingCli cli = new RecordingCli();
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, cli);

        File imageFile = Files.write(tempDir.resolve("shot.png"), new byte[]{1, 2}).toFile();
        MentionMessage msg = new MentionMessage("m2", "conv-2", "单聊", "李四", "sender-2",
                "hi", null, true, Boolean.TRUE, false);

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Exception> errorRef = new AtomicReference<Exception>();
        service.replyInBackground(ConsoleIOProxy.getInstance(), msg, "   ",
                Collections.singletonList(imageFile), Collections.<File>emptySet(), error -> {
                    errorRef.set(error);
                    latch.countDown();
                });

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(errorRef.get());
        assertEquals(Collections.singletonList("markdown:false:sender-2:[]: :[shot.png]".replace(": :", "::")), cli.calls);
    }

    @Test
    public void replyWithNonImageAttachmentOnlyUsesSendFile() throws Exception {
        RecordingCli cli = new RecordingCli();
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, cli);

        File docFile = Files.write(tempDir.resolve("notes.txt"), "abc".getBytes(StandardCharsets.UTF_8)).toFile();
        MentionMessage msg = new MentionMessage("m2b", "conv-2", "单聊", "李四", "sender-2",
                "hi", null, true, Boolean.TRUE, false);

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Exception> errorRef = new AtomicReference<Exception>();
        service.replyInBackground(ConsoleIOProxy.getInstance(), msg, "   ",
                Collections.singletonList(docFile), Collections.<File>emptySet(), error -> {
                    errorRef.set(error);
                    latch.countDown();
                });

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(errorRef.get());
        assertEquals(Collections.singletonList("file:true:conv-2:sender-2:notes.txt"), cli.calls);
    }

    @Test
    public void sendMessageWithImagesAndFilesSendsMarkdownAndFilesAndCleansTemp() throws Exception {
        RecordingCli cli = new RecordingCli();
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, cli);

        File pastedImage = Files.write(tempDir.resolve("snap.PNG"), new byte[]{1, 2}).toFile();
        File reportFile = Files.write(tempDir.resolve("report.pdf"), new byte[]{3, 4}).toFile();

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Exception> errorRef = new AtomicReference<Exception>();
        service.sendMessageInBackground(ConsoleIOProxy.getInstance(), true, "conv-9",
                Arrays.asList("u1", "u2"), "看下图", Arrays.asList(pastedImage, reportFile),
                Collections.singleton(pastedImage), error -> {
                    errorRef.set(error);
                    latch.countDown();
                });

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(errorRef.get());
        assertEquals(Arrays.asList(
                "markdown:true:conv-9:[u1, u2]:看下图:[snap.PNG]",
                "file:false:conv-9:null:report.pdf"
        ), cli.calls);
        assertFalse(pastedImage.exists());
        assertTrue(reportFile.exists());
    }

    @Test(expected = IllegalArgumentException.class)
    public void replyRejectsNullMessage() {
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        service = new MentionService(settingProxy, new RecordingCli());
        service.replyInBackground(ConsoleIOProxy.getInstance(), null, "hi",
                Collections.<File>emptyList(), Collections.<File>emptySet(), e -> {});
    }

    @Test(expected = IllegalArgumentException.class)
    public void replyRejectsEmptyTextAndAttachments() {
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        service = new MentionService(settingProxy, new RecordingCli());
        MentionMessage msg = new MentionMessage("m3", "conv-3", "群", "王五", "sender-3",
                "hi", null, false, Boolean.TRUE, false);
        service.replyInBackground(ConsoleIOProxy.getInstance(), msg, " ",
                Collections.<File>emptyList(), Collections.<File>emptySet(), e -> {});
    }

    @Test
    public void sendMessageToGroupWithMentionAndCacheReuse() throws Exception {
        RecordingCli cli = new RecordingCli();
        JSONObject group = new JSONObject();
        group.put("openConversationId", "cid-group-1");
        group.put("title", "研发群");
        cli.groupResults.add(group);

        JSONObject user = new JSONObject();
        user.put("openDingTalkId", "odt-1");
        user.put("userId", "uid-1");
        user.put("name", "张三");
        cli.userResults.add(user);

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, cli);

        MentionService.SendMessageResult first = service.sendMessageToTarget(
                ConsoleIOProxy.getInstance(), "## 进度\n请确认", "研发群", "张三", "发布通知");
        assertTrue(first.groupMode);
        assertEquals("cid-group-1", first.conversationId);
        assertEquals("odt-1", first.openDingTalkId);

        File cacheFile = new File(settingProxy.getConfigDirectory(), DwsTargetCache.CACHE_FILE_NAME);
        assertTrue(cacheFile.isFile());

        MentionService.SendMessageResult second = service.sendMessageToTarget(
                ConsoleIOProxy.getInstance(), "二次通知", "研发群", "张三", "");
        assertEquals("cid-group-1", second.conversationId);

        assertEquals(Arrays.asList(
                "searchGroups:研发群",
                "searchUsers:张三",
                "sendText:true:cid-group-1:false:[odt-1]:## 进度\n请确认:发布通知",
                "sendText:true:cid-group-1:false:[odt-1]:二次通知:"
        ), cli.calls);
    }

    @Test
    public void sendMessageDirectRefreshesStaleCacheOnSendFailure() throws Exception {
        RecordingCli cli = new RecordingCli();
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        DwsTargetCache cache = new DwsTargetCache(settingProxy.getConfigDirectory());
        cache.putUser("", "李四", new DwsTargetCache.CachedUser("odt-stale", "uid-stale", "李四", "", "", 1L));

        JSONObject freshUser = new JSONObject();
        freshUser.put("openDingTalkId", "odt-fresh");
        freshUser.put("userId", "uid-fresh");
        freshUser.put("name", "李四");
        cli.userResults.add(freshUser);
        cli.failTargetOnce = "odt-stale";

        service = new MentionService(settingProxy, cli);
        MentionService.SendMessageResult result = service.sendMessageToTarget(
                ConsoleIOProxy.getInstance(), "私聊消息", "", "李四", "提醒");
        assertFalse(result.groupMode);
        assertEquals("odt-fresh", result.openDingTalkId);
        assertEquals(Arrays.asList(
                "sendText:false:odt-stale:false:[]:私聊消息:提醒",
                "searchUsers:李四",
                "sendText:false:odt-fresh:false:[]:私聊消息:提醒"
        ), cli.calls);
    }

    @Test(expected = IllegalArgumentException.class)
    public void sendMessageRejectsAmbiguousGroupCandidates() throws Exception {
        RecordingCli cli = new RecordingCli();
        JSONObject g1 = new JSONObject();
        g1.put("openConversationId", "cid-1");
        g1.put("title", "研发一组");
        JSONObject g2 = new JSONObject();
        g2.put("openConversationId", "cid-2");
        g2.put("title", "研发二组");
        cli.groupResults.add(g1);
        cli.groupResults.add(g2);

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, cli);
        service.sendMessageToTarget(ConsoleIOProxy.getInstance(), "hello", "研发", "", "");
    }

    private static class RecordingCli extends DwsCli {
        final List<String> calls = new ArrayList<String>();
        final JSONArray groupResults = new JSONArray();
        final JSONArray userResults = new JSONArray();
        String failTargetOnce;

        RecordingCli() {
            super("dws");
        }

        @Override
        protected JSONArray searchGroups(ConsoleIOProxy console, String query) {
            calls.add("searchGroups:" + query);
            return groupResults;
        }

        @Override
        JSONArray searchUsers(ConsoleIOProxy console, String query) {
            calls.add("searchUsers:" + query);
            return userResults;
        }

        @Override
        void sendText(ConsoleIOProxy console, boolean group, String target, boolean useUserId,
                      List<String> atOpenDingTalkIds, String text, String title) throws Exception {
            calls.add("sendText:" + group + ":" + target + ":" + useUserId + ":"
                    + atOpenDingTalkIds + ":" + text + ":" + (title == null ? "" : title));
            if (target.equals(failTargetOnce)) {
                failTargetOnce = null;
                throw new RuntimeException("stale target");
            }
        }

        @Override
        void reply(ConsoleIOProxy console, String conversationId, String messageId,
                   String senderOpenDingTalkId, String text, boolean singleChat) {
            calls.add("reply:" + conversationId + ":" + messageId + ":" + senderOpenDingTalkId
                    + ":" + text + ":" + singleChat);
        }

        @Override
        void sendFile(ConsoleIOProxy console, boolean singleChat, String conversationId,
                      String openDingTalkId, File file) {
            calls.add("file:" + singleChat + ":" + conversationId + ":" + openDingTalkId + ":" + file.getName());
        }

        @Override
        void sendMarkdown(ConsoleIOProxy console, boolean group, String target, List<String> atOpenDingTalkIds,
                          String text, List<File> images) {
            List<String> imageNames = new ArrayList<String>();
            for (File image : images) imageNames.add(image.getName());
            calls.add("markdown:" + group + ":" + target + ":" + atOpenDingTalkIds + ":" + text + ":" + imageNames);
        }
    }
}
