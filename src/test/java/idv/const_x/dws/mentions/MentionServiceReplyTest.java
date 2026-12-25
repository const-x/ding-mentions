package idv.const_x.dws.mentions;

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

    private static class RecordingCli extends DwsCli {
        final List<String> calls = new ArrayList<String>();

        RecordingCli() {
            super("dws");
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
