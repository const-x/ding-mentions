package idv.const_x.dws.mentions;

import idv.const_x.console.io.ConsoleIOProxy;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class MentionFrameFocusTest {
    private Path configDir;

    @Before
    public void setUp() throws Exception {
        configDir = Files.createTempDirectory("ding-mentions-focus-test");
        Files.createDirectories(configDir.resolve("config"));
        Files.write(configDir.resolve("config/dws-mentions.json"), "{}".getBytes(StandardCharsets.UTF_8));
        System.setProperty("config.dir", configDir.toString());
    }

    @After
    public void tearDown() {
        System.clearProperty("config.dir");
    }

    @Test
    public void drainMessagesSkipsPinnedMessages() {
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        MentionService service = new MentionService(settingProxy);
        MentionMessage normal = message("normal", false);
        MentionMessage pinned = message("pinned", true);

        List<MentionMessage> drained = service.drainMessages(Arrays.asList(normal, pinned));

        assertEquals(1, drained.size());
        assertEquals("normal", drained.get(0).getMessageId());
        service.close();
    }

    @Test
    public void drainViewedMessagesRemovesOnlyViewedAndUnpinnedMessages() {
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        MentionService service = new MentionService(settingProxy);
        MentionMessage unread = message("unread", false);
        MentionMessage viewed = message("viewed", false);
        viewed.markViewed();
        MentionMessage viewedPinned = message("viewed-pinned", true);
        viewedPinned.markViewed();

        List<MentionMessage> drained = service.drainViewedMessages(Arrays.asList(unread, viewed, viewedPinned));

        assertEquals(1, drained.size());
        assertEquals("viewed", drained.get(0).getMessageId());
        service.close();
    }

    @Test
    public void drainViewedOrRepliedMessagesRemovesViewedOrRepliedAndUnpinnedMessages() {
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        MentionService service = new MentionService(settingProxy);
        MentionMessage unread = message("unread", false);
        MentionMessage viewed = message("viewed", false);
        viewed.markViewed();
        MentionMessage replied = message("replied", false);
        replied.markReplied();
        MentionMessage viewedPinned = message("viewed-pinned", true);
        viewedPinned.markViewed();
        MentionMessage repliedPinned = message("replied-pinned", true);
        repliedPinned.markReplied();

        List<MentionMessage> drained = service.drainViewedOrRepliedMessages(
                Arrays.asList(unread, viewed, replied, viewedPinned, repliedPinned));

        assertEquals(2, drained.size());
        assertEquals("viewed", drained.get(0).getMessageId());
        assertEquals("replied", drained.get(1).getMessageId());
        service.close();
    }

    @Test
    public void clearReadButtonRemovesOnlyViewedMessagesInCurrentList() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        StubMentionService service = new StubMentionService(settingProxy);
        MentionMessage unread = message("unread-1", false);
        MentionMessage viewed = message("viewed-1", false);
        viewed.markViewed();
        MentionMessage viewedPinned = message("viewed-pinned", true);
        viewedPinned.markViewed();
        MentionMessage ignoredViewed = message("ignored-viewed", false);
        ignoredViewed.markViewed();

        service.unreadMessages.add(unread);
        service.unreadMessages.add(viewed);
        service.unreadMessages.add(viewedPinned);
        service.ignoredMessages.add(ignoredViewed);

        MentionFrame frame = new MentionFrame(service, settingProxy);
        try {
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("一键移除", frame.getMarkAllReadButton().getText());
                assertEquals("清空已读", frame.getClearReadButton().getText());

                frame.getClearReadButton().doClick();

                assertEquals(Arrays.asList(unread, viewedPinned), service.messages(false));
                assertEquals(Collections.singletonList(ignoredViewed), service.messages(true));
                assertEquals(1, service.markedReadBatches.size());
                assertEquals(Collections.singletonList(viewed), service.markedReadBatches.get(0));
            });
        } finally {
            SwingUtilities.invokeAndWait(frame::dispose);
        }
    }

    @Test
    public void focusWindowCanMarkIgnoredMessagesReadWithoutLeavingFocusMode() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        StubMentionService service = new StubMentionService(settingProxy);
        MentionMessage importantUnread = message("unread-1", false);
        MentionMessage ignoredNormal = message("ignored-1", false);
        MentionMessage ignoredPinned = message("ignored-pinned", true);
        service.unreadMessages.add(importantUnread);
        service.ignoredMessages.add(ignoredNormal);
        service.ignoredMessages.add(ignoredPinned);

        final MentionFrame[] frameHolder = new MentionFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    frameHolder[0] = new MentionFrame(service, settingProxy);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            MentionFrame frame = frameHolder[0];
            SwingUtilities.invokeAndWait(() -> frame.getRefreshButton().doClick());
            waitForRefresh(frame, "忽略 2");

            SwingUtilities.invokeAndWait(() -> frame.getFocusButton().doClick());

            SwingUtilities.invokeAndWait(() -> {
                assertTrue(frame.isFocusMode());
                JFrame focusWindow = frame.getFocusWindow();
                assertNotNull(focusWindow);
                assertTrue(focusWindow.isVisible());
                JButton focusMarkIgnoredRead = frame.getFocusMarkIgnoredReadButton();
                assertTrue(containsComponent(focusWindow.getContentPane(), focusMarkIgnoredRead));
                assertTrue(focusMarkIgnoredRead.isEnabled());
                assertEquals("未读 1 [ ⚠ 0 ]｜忽略 2[⏸]", frame.getFocusCountText());

                focusMarkIgnoredRead.doClick();

                assertTrue(frame.isFocusMode());
                assertTrue(focusWindow.isVisible());
                assertEquals("未读 1 [ ⚠ 0 ]｜忽略 1[⏸]", frame.getFocusCountText());
                assertFalse(focusMarkIgnoredRead.isEnabled());
            });

            assertEquals(1, service.markedReadBatches.size());
            assertEquals(1, service.markedReadBatches.get(0).size());
            assertEquals("ignored-1", service.markedReadBatches.get(0).get(0).getMessageId());
            assertEquals(1, service.messages(false).size());
            assertEquals("unread-1", service.messages(false).get(0).getMessageId());
            assertEquals(1, service.messages(true).size());
            assertEquals("ignored-pinned", service.messages(true).get(0).getMessageId());
        } finally {
            if (frameHolder[0] != null) {
                SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
            }
        }
    }

    @Test
    public void focusWindowClearReadButtonClearsViewedAndRepliedMessagesAcrossBothLists() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        StubMentionService service = new StubMentionService(settingProxy);
        MentionMessage mainUnread = message("main-unread", false);
        MentionMessage mainViewed = message("main-viewed", false);
        mainViewed.markViewed();
        MentionMessage mainReplied = message("main-replied", false);
        mainReplied.markReplied();
        MentionMessage mainViewedPinned = message("main-viewed-pinned", true);
        mainViewedPinned.markViewed();

        MentionMessage ignoredUnread = message("ignored-unread", false);
        MentionMessage ignoredViewed = message("ignored-viewed", false);
        ignoredViewed.markViewed();
        MentionMessage ignoredReplied = message("ignored-replied", false);
        ignoredReplied.markReplied();
        MentionMessage ignoredRepliedPinned = message("ignored-replied-pinned", true);
        ignoredRepliedPinned.markReplied();

        service.unreadMessages.addAll(Arrays.asList(mainUnread, mainViewed, mainReplied, mainViewedPinned));
        service.ignoredMessages.addAll(Arrays.asList(ignoredUnread, ignoredViewed, ignoredReplied, ignoredRepliedPinned));

        final MentionFrame[] frameHolder = new MentionFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    frameHolder[0] = new MentionFrame(service, settingProxy);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            MentionFrame frame = frameHolder[0];
            SwingUtilities.invokeAndWait(() -> frame.getRefreshButton().doClick());
            waitForRefresh(frame, "忽略 4");

            SwingUtilities.invokeAndWait(() -> frame.getFocusButton().doClick());

            SwingUtilities.invokeAndWait(() -> {
                JFrame focusWindow = frame.getFocusWindow();
                JButton clearReadButton = frame.getFocusClearReadButton();
                assertTrue(containsComponent(focusWindow.getContentPane(), clearReadButton));
                assertEquals("清空已读", clearReadButton.getText());
                assertTrue(clearReadButton.isEnabled());
                Rectangle bounds = SwingUtilities.convertRectangle(
                        clearReadButton.getParent(), clearReadButton.getBounds(), focusWindow.getContentPane());
                assertTrue("清空已读按钮应完整位于专注窗口内",
                        bounds.x >= 0 && bounds.y >= 0
                                && bounds.x + bounds.width <= focusWindow.getContentPane().getWidth()
                                && bounds.y + bounds.height <= focusWindow.getContentPane().getHeight());

                clearReadButton.doClick();

                assertTrue(frame.isFocusMode());
                assertFalse(clearReadButton.isEnabled());
                assertEquals("未读 2 [ ⚠ 0 ]｜忽略 2[⏸]", frame.getFocusCountText());
            });

            assertEquals(Arrays.asList(mainUnread, mainViewedPinned), service.messages(false));
            assertEquals(Arrays.asList(ignoredUnread, ignoredRepliedPinned), service.messages(true));
            assertEquals(1, service.markedReadBatches.size());
            assertEquals(Arrays.asList(mainViewed, mainReplied, ignoredViewed, ignoredReplied),
                    service.markedReadBatches.get(0));
        } finally {
            if (frameHolder[0] != null) {
                SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
            }
        }
    }

    @Test
    public void focusWindowPollingButtonTogglesAndSyncsWithMainStartButtonWithinCompactWidth() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        StubMentionService service = new StubMentionService(settingProxy);
        service.unreadMessages.add(message("unread-1", false));

        final MentionFrame[] frameHolder = new MentionFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    frameHolder[0] = new MentionFrame(service, settingProxy);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            MentionFrame frame = frameHolder[0];
            SwingUtilities.invokeAndWait(() -> frame.getFocusButton().doClick());

            SwingUtilities.invokeAndWait(() -> {
                JFrame focusWindow = frame.getFocusWindow();
                JButton focusStart = frame.getFocusStartButton();
                JButton mainStart = frame.getStartButton();
                JButton clearRead = frame.getFocusClearReadButton();
                JButton ignored = frame.getFocusMarkIgnoredReadButton();
                JButton all = frame.getFocusMarkAllReadButton();

                assertEquals(340, focusWindow.getWidth());
                assertEquals(50, focusWindow.getHeight());
                assertEquals("开始轮询", focusStart.getText());
                assertEquals("开始轮询", mainStart.getText());
                assertTrue(frame.getFocusCountText().endsWith("[⏸]"));

                for (JButton button : Arrays.asList(focusStart, clearRead, ignored, all)) {
                    assertTrue(containsComponent(focusWindow.getContentPane(), button));
                    Rectangle bounds = SwingUtilities.convertRectangle(
                            button.getParent(), button.getBounds(), focusWindow.getContentPane());
                    assertTrue("按钮应完整位于专注窗口内: " + button.getText(),
                            bounds.x >= 0 && bounds.y >= 0
                                    && bounds.x + bounds.width <= focusWindow.getContentPane().getWidth()
                                    && bounds.y + bounds.height <= focusWindow.getContentPane().getHeight());
                }

                focusStart.doClick();
                assertEquals("暂停轮询", focusStart.getText());
                assertEquals("暂停轮询", mainStart.getText());
                assertEquals(mainStart.getForeground(), focusStart.getForeground());
                assertFalse(frame.getFocusCountText().endsWith("[⏸]"));

                mainStart.doClick();
                assertEquals("开始轮询", focusStart.getText());
                assertEquals("开始轮询", mainStart.getText());
                assertEquals(mainStart.getForeground(), focusStart.getForeground());
                assertTrue(frame.getFocusCountText().endsWith("[⏸]"));
            });
        } finally {
            if (frameHolder[0] != null) {
                SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
            }
        }
    }

    @Test
    public void focusModeShowsLatestImportantPopupAlignedWithAdaptiveHeightAndCloseButton() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        StubMentionService service = new StubMentionService(settingProxy);
        MentionMessage ordinary = message("ordinary-1", false);
        service.unreadMessages.add(ordinary);

        final MentionFrame[] frameHolder = new MentionFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    frameHolder[0] = new MentionFrame(service, settingProxy);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            MentionFrame frame = frameHolder[0];
            SwingUtilities.invokeAndWait(() -> frame.getRefreshButton().doClick());
            waitForRefresh(frame, "未读 1 [ ⚠ 0 ]");

            SwingUtilities.invokeAndWait(() -> frame.getFocusButton().doClick());
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(frame.isFocusMode());
                JDialog popup = frame.getFocusImportantPopup();
                assertTrue(popup == null || !popup.isVisible());
            });

            MentionMessage olderImportant = importantMessage("imp-old", "conv-z", "旧重要消息", new Date(1000L));
            MentionMessage newerImportant = importantMessage("imp-short", "conv-a", "短重要消息", new Date(5000L));
            synchronized (service) {
                service.unreadMessages.add(olderImportant);
                service.unreadMessages.add(newerImportant);
            }
            SwingUtilities.invokeAndWait(() -> frame.getRefreshButton().doClick());
            waitForRefresh(frame, "⚠ 2");

            final int[] shortHeight = new int[1];
            SwingUtilities.invokeAndWait(() -> {
                JFrame focusWindow = frame.getFocusWindow();
                JDialog popup = frame.getFocusImportantPopup();
                assertNotNull(popup);
                assertTrue(popup.isVisible());
                assertEquals("告警机器人[重要会话-conv-a]：\n短重要消息",
                        frame.getFocusImportantBodyArea().getText());
                assertEquals(focusWindow.getWidth(), popup.getWidth());
                assertEquals(focusWindow.getX(), popup.getX());
                assertEquals(focusWindow.getY() + focusWindow.getHeight() + 4, popup.getY());
                shortHeight[0] = popup.getHeight();
                assertTrue(shortHeight[0] > 0);

                focusWindow.setLocation(200, 180);
            });
            waitForCondition(() -> {
                JFrame focusWindow = frame.getFocusWindow();
                JDialog popup = frame.getFocusImportantPopup();
                return focusWindow.getX() == 200 && popup.getX() == 200;
            }, "专注窗口与弹窗未同步移动到 x=200");
            SwingUtilities.invokeAndWait(() -> {
                JFrame focusWindow = frame.getFocusWindow();
                JDialog popup = frame.getFocusImportantPopup();
                assertEquals(200, popup.getX());
                assertEquals(focusWindow.getY() + focusWindow.getHeight() + 4, popup.getY());

                JButton closeButton = frame.getFocusImportantCloseButton();
                assertTrue(containsComponent(popup.getContentPane(), closeButton));
                closeButton.doClick();
                assertFalse(popup.isVisible());
            });

            SwingUtilities.invokeAndWait(() -> frame.getRefreshButton().doClick());
            Thread.sleep(100L);
            SwingUtilities.invokeAndWait(() -> assertFalse(frame.getFocusImportantPopup().isVisible()));

            MentionMessage latestLongImportant = importantMessage(
                    "imp-long",
                    "conv-b",
                    "第一行重要告警\n第二行需要处理的详细内容非常长，会自动换行展示在专注窗口下方弹窗中\n第三行补充说明\n第四行确认内容",
                    new Date(9000L));
            synchronized (service) {
                service.unreadMessages.add(latestLongImportant);
            }
            SwingUtilities.invokeAndWait(() -> frame.getRefreshButton().doClick());
            waitForRefresh(frame, "⚠ 3");

            SwingUtilities.invokeAndWait(() -> {
                JFrame focusWindow = frame.getFocusWindow();
                JDialog popup = frame.getFocusImportantPopup();
                assertTrue(popup.isVisible());
                assertEquals("告警机器人[重要会话-conv-b]：\n" + latestLongImportant.getText(),
                        frame.getFocusImportantBodyArea().getText());
                assertEquals(focusWindow.getWidth(), popup.getWidth());
                assertTrue("长消息弹窗高度应大于短消息", popup.getHeight() > shortHeight[0]);

                Component content = frame.getFocusWindow().getContentPane();
                long now = System.currentTimeMillis();
                content.dispatchEvent(new MouseEvent(content, MouseEvent.MOUSE_PRESSED, now,
                        MouseEvent.BUTTON1_DOWN_MASK, 10, 10, 2, false, MouseEvent.BUTTON1));
                content.dispatchEvent(new MouseEvent(content, MouseEvent.MOUSE_RELEASED, now,
                        0, 10, 10, 2, false, MouseEvent.BUTTON1));
                content.dispatchEvent(new MouseEvent(content, MouseEvent.MOUSE_CLICKED, now,
                        0, 10, 10, 2, false, MouseEvent.BUTTON1));
                assertFalse(frame.isFocusMode());
                assertFalse(popup.isVisible());
            });
        } finally {
            if (frameHolder[0] != null) {
                SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
            }
        }
    }

    @Test
    public void focusWindowAlignsIgnoredAndAllReadButtonsAndMarksAllMessagesRead() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        StubMentionService service = new StubMentionService(settingProxy);
        service.unreadMessages.add(message("unread-1", false));
        service.unreadMessages.add(message("unread-pinned", true));
        service.ignoredMessages.add(message("ignored-1", false));
        service.ignoredMessages.add(message("ignored-pinned", true));

        final MentionFrame[] frameHolder = new MentionFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    frameHolder[0] = new MentionFrame(service, settingProxy);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            MentionFrame frame = frameHolder[0];
            SwingUtilities.invokeAndWait(() -> frame.getRefreshButton().doClick());
            waitForRefresh(frame, "忽略 2");

            SwingUtilities.invokeAndWait(() -> frame.getFocusButton().doClick());
            SwingUtilities.invokeAndWait(() -> {
                JFrame focusWindow = frame.getFocusWindow();
                JButton ignoredButton = frame.getFocusMarkIgnoredReadButton();
                JButton allButton = frame.getFocusMarkAllReadButton();
                assertTrue(containsComponent(focusWindow.getContentPane(), ignoredButton));
                assertTrue(containsComponent(focusWindow.getContentPane(), allButton));
                assertTrue(allButton.isEnabled());

                Rectangle ignoredBounds = SwingUtilities.convertRectangle(
                        ignoredButton.getParent(), ignoredButton.getBounds(), focusWindow.getContentPane());
                Rectangle allBounds = SwingUtilities.convertRectangle(
                        allButton.getParent(), allButton.getBounds(), focusWindow.getContentPane());
                assertEquals("已读忽略与已读所有应左对齐", ignoredBounds.x, allBounds.x);
                assertEquals("已读忽略与已读所有应等宽对齐", ignoredBounds.width, allBounds.width);
                assertEquals("已读忽略与已读所有间距应为 2px", 2, allBounds.y - (ignoredBounds.y + ignoredBounds.height));
                assertEquals(50, focusWindow.getHeight());
                assertTrue("已读忽略应完整位于专注窗口内", ignoredBounds.y >= 0);
                assertTrue("已读所有应完整位于专注窗口内",
                        allBounds.y + allBounds.height <= focusWindow.getContentPane().getHeight());

                allButton.doClick();

                assertTrue(frame.isFocusMode());
                assertEquals("未读 1 [ ⚠ 0 ]｜忽略 1[⏸]", frame.getFocusCountText());
                assertFalse(ignoredButton.isEnabled());
                assertFalse(allButton.isEnabled());
            });

            assertEquals(1, service.markedReadBatches.size());
            assertEquals(2, service.markedReadBatches.get(0).size());
            assertEquals(1, service.messages(false).size());
            assertEquals("unread-pinned", service.messages(false).get(0).getMessageId());
            assertEquals(1, service.messages(true).size());
            assertEquals("ignored-pinned", service.messages(true).get(0).getMessageId());
        } finally {
            if (frameHolder[0] != null) {
                SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
            }
        }
    }

    @Test
    public void focusModeClicksOnUnreadAndIgnoredNumbersShowTextOnlyListPopup() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        StubMentionService service = new StubMentionService(settingProxy);
        MentionMessage unreadImportant = importantMessage("unread-imp", "conv-1", "重要文本一", new Date(5000L));
        MentionMessage unreadNormal = messageWithText("unread-2", "普通未读文本二", new Date(2000L));
        MentionMessage ignoredOne = messageWithText("ignored-1", "忽略消息文本一\n第二行内容", new Date(3000L));
        service.unreadMessages.add(unreadImportant);
        service.unreadMessages.add(unreadNormal);
        service.ignoredMessages.add(ignoredOne);

        final MentionFrame[] frameHolder = new MentionFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    frameHolder[0] = new MentionFrame(service, settingProxy);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            MentionFrame frame = frameHolder[0];
            SwingUtilities.invokeAndWait(() -> frame.getRefreshButton().doClick());
            waitForRefresh(frame, "未读 2");

            SwingUtilities.invokeAndWait(() -> frame.getFocusButton().doClick());
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(frame.getFocusImportantPopup().isVisible());
                assertEquals("告警机器人[重要会话-conv-1]：\n重要文本一",
                        frame.getFocusImportantBodyArea().getText());

                clickLabel(frame.getFocusUnreadLabel());

                JFrame focusWindow = frame.getFocusWindow();
                JDialog listPopup = frame.getFocusListPopup();
                assertNotNull(listPopup);
                assertTrue(listPopup.isVisible());
                assertFalse(frame.getFocusImportantPopup().isVisible());
                assertEquals("关注消息（2）", frame.getFocusListTitleLabel().getText());
                assertEquals(focusWindow.getWidth(), listPopup.getWidth());
                assertEquals(focusWindow.getX(), listPopup.getX());
                assertEquals(focusWindow.getY() + focusWindow.getHeight() + 4, listPopup.getY());
                List<String> unreadTexts = collectTextAreaValues(frame.getFocusListItemsPanel());
                assertEquals(Arrays.asList(
                        "告警机器人[重要会话-conv-1]：\n重要文本一",
                        "发送者[会话-unread-2]：\n普通未读文本二"), unreadTexts);

                clickLabel(frame.getFocusIgnoredLabel());

                assertTrue(listPopup.isVisible());
                assertEquals("忽略消息（1）", frame.getFocusListTitleLabel().getText());
                assertEquals(Collections.singletonList("发送者[会话-ignored-1]：\n忽略消息文本一\n第二行内容"),
                        collectTextAreaValues(frame.getFocusListItemsPanel()));

                focusWindow.setLocation(220, 190);
            });

            waitForCondition(() -> frame.getFocusWindow().getX() == 220 && frame.getFocusListPopup().getX() == 220,
                    "专注窗口与列表弹窗未同步移动到 x=220");

            SwingUtilities.invokeAndWait(() -> {
                JFrame focusWindow = frame.getFocusWindow();
                JDialog listPopup = frame.getFocusListPopup();
                assertEquals(220, listPopup.getX());
                assertEquals(focusWindow.getY() + focusWindow.getHeight() + 4, listPopup.getY());

                clickLabel(frame.getFocusIgnoredLabel());
                assertFalse(listPopup.isVisible());
                assertTrue(frame.getFocusImportantPopup().isVisible());

                clickLabel(frame.getFocusUnreadLabel());
                assertTrue(listPopup.isVisible());
                frame.getFocusListCloseButton().doClick();
                assertFalse(listPopup.isVisible());
                assertTrue(frame.getFocusImportantPopup().isVisible());
            });
        } finally {
            if (frameHolder[0] != null) {
                SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
            }
        }
    }

    @Test
    public void focusWindowTopRightExitButtonUsesConfirmCloseDialog() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        StubMentionService service = new StubMentionService(settingProxy);
        final AtomicInteger confirmResult = new AtomicInteger(JOptionPane.NO_OPTION);
        final Component[] confirmParent = new Component[1];
        final AtomicInteger confirmCalls = new AtomicInteger();
        final AtomicBoolean disposed = new AtomicBoolean();

        final MentionFrame[] frameHolder = new MentionFrame[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    frameHolder[0] = new MentionFrame(service, settingProxy) {
                        @Override
                        int showCloseConfirmDialog(Component parent) {
                            confirmCalls.incrementAndGet();
                            confirmParent[0] = parent;
                            return confirmResult.get();
                        }

                        @Override
                        public void dispose() {
                            disposed.set(true);
                            super.dispose();
                        }
                    };
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            MentionFrame frame = frameHolder[0];
            SwingUtilities.invokeAndWait(() -> frame.getFocusButton().doClick());
            SwingUtilities.invokeAndWait(() -> {
                JFrame focusWindow = frame.getFocusWindow();
                JButton closeApp = frame.getFocusCloseAppButton();
                JButton ignoredButton = frame.getFocusMarkIgnoredReadButton();
                assertEquals("X", closeApp.getText());
                assertTrue(containsComponent(focusWindow.getContentPane(), closeApp));

                Rectangle closeBounds = SwingUtilities.convertRectangle(
                        closeApp.getParent(), closeApp.getBounds(), focusWindow.getContentPane());
                Rectangle ignoredBounds = SwingUtilities.convertRectangle(
                        ignoredButton.getParent(), ignoredButton.getBounds(), focusWindow.getContentPane());
                assertTrue("退出按钮应位于右侧", closeBounds.x >= ignoredBounds.x + ignoredBounds.width);
                assertTrue("退出按钮应位于顶部右上角", closeBounds.y <= ignoredBounds.y);
                assertTrue("退出按钮不应超出专注窗口右侧",
                        closeBounds.x + closeBounds.width <= focusWindow.getContentPane().getWidth());

                closeApp.doClick();
                assertEquals(1, confirmCalls.get());
                assertEquals(focusWindow, confirmParent[0]);
                assertFalse("取消二次确认不应退出程序", disposed.get());
                assertTrue(focusWindow.isVisible());

                confirmResult.set(JOptionPane.YES_OPTION);
                closeApp.doClick();
                assertEquals(2, confirmCalls.get());
                assertEquals(focusWindow, confirmParent[0]);
                assertTrue("确认后应调用 dispose 退出程序", disposed.get());
            });
        } finally {
            if (frameHolder[0] != null && !disposed.get()) {
                SwingUtilities.invokeAndWait(() -> frameHolder[0].dispose());
            }
        }
    }

    private void clickLabel(JLabel label) {
        Point center = new Point(Math.max(1, label.getWidth() / 2), Math.max(1, label.getHeight() / 2));
        long now = System.currentTimeMillis();
        label.dispatchEvent(new MouseEvent(label, MouseEvent.MOUSE_PRESSED, now, MouseEvent.BUTTON1_DOWN_MASK,
                center.x, center.y, 1, false, MouseEvent.BUTTON1));
        label.dispatchEvent(new MouseEvent(label, MouseEvent.MOUSE_RELEASED, now, 0,
                center.x, center.y, 1, false, MouseEvent.BUTTON1));
        label.dispatchEvent(new MouseEvent(label, MouseEvent.MOUSE_CLICKED, now, 0,
                center.x, center.y, 1, false, MouseEvent.BUTTON1));
    }

    private List<String> collectTextAreaValues(Container container) {
        List<String> values = new ArrayList<String>();
        for (Component component : container.getComponents()) {
            if (component instanceof JTextArea) {
                values.add(((JTextArea) component).getText());
            } else if (component instanceof Container) {
                values.addAll(collectTextAreaValues((Container) component));
            }
        }
        return values;
    }

    private void waitForRefresh(MentionFrame frame, String expectedText) throws Exception {
        waitForCondition(() -> frame.getFocusCountText().contains(expectedText),
                "超时未刷新到预期文本: " + expectedText);
    }

    private void waitForCondition(java.util.function.BooleanSupplier condition, String failureMessage) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            final boolean[] matched = new boolean[1];
            SwingUtilities.invokeAndWait(() -> matched[0] = condition.getAsBoolean());
            if (matched[0]) return;
            Thread.sleep(20L);
        }
        fail(failureMessage);
    }

    private boolean containsComponent(Container container, Component target) {
        for (Component component : container.getComponents()) {
            if (component == target) return true;
            if (component instanceof Container && containsComponent((Container) component, target)) return true;
        }
        return false;
    }

    @Test
    public void plainMessageTextFormatsGroupAndSingleChatSources() {
        MentionMessage groupMessage = new MentionMessage(
                "m-group", "conv-1", "研发群", "张三", "u1", "请看下这个问题", new Date(), false, Boolean.TRUE, true);
        assertEquals("张三[研发群]：\n请看下这个问题", MentionFrame.plainMessageText(groupMessage));

        MentionMessage singleChatMessage = new MentionMessage(
                "m-single", "conv-2", "李四", "李四", "u2", "私聊消息内容", new Date(), true, Boolean.TRUE, false);
        assertEquals("李四：\n私聊消息内容", MentionFrame.plainMessageText(singleChatMessage));
    }

    private MentionMessage message(String id, boolean pinned) {
        MentionMessage message = new MentionMessage(id, "conv-" + id, "会话-" + id, "发送者", "sender",
                "内容-" + id, new Date(), false, Boolean.TRUE, false);
        message.setPinned(pinned);
        return message;
    }

    private MentionMessage messageWithText(String id, String text, Date sendTime) {
        return new MentionMessage(id, "conv-" + id, "会话-" + id, "发送者", "sender",
                text, sendTime, false, Boolean.TRUE, false);
    }

    private MentionMessage importantMessage(String id, String conversationId, String text, Date sendTime) {
        MentionMessage message = new MentionMessage(id, conversationId, "重要会话-" + conversationId,
                "告警机器人", "sender-" + id, text, sendTime, false, Boolean.TRUE, true);
        message.setImportant(true);
        return message;
    }

    private static final class StubMentionService extends MentionService {
        private final List<MentionMessage> unreadMessages = new ArrayList<MentionMessage>();
        private final List<MentionMessage> ignoredMessages = new ArrayList<MentionMessage>();
        private final List<List<MentionMessage>> markedReadBatches = new CopyOnWriteArrayList<List<MentionMessage>>();

        StubMentionService(MentionSettingProxy settingProxy) {
            super(settingProxy);
        }

        @Override
        public void init(ConsoleIOProxy console) {
        }

        @Override
        public synchronized List<MentionMessage> refresh(ConsoleIOProxy console) {
            return new ArrayList<MentionMessage>(unreadMessages);
        }

        @Override
        public synchronized List<MentionMessage> messages(boolean unimportant) {
            return new ArrayList<MentionMessage>(unimportant ? ignoredMessages : unreadMessages);
        }

        @Override
        public synchronized List<MentionMessage> drainMessages(List<MentionMessage> source) {
            return drainMatching(source, message -> true);
        }

        @Override
        public synchronized List<MentionMessage> drainViewedMessages(List<MentionMessage> source) {
            return drainMatching(source, MentionMessage::isViewed);
        }

        @Override
        public synchronized List<MentionMessage> drainViewedOrRepliedMessages(List<MentionMessage> source) {
            return drainMatching(source, message -> message.isViewed() || message.isReplied());
        }

        private List<MentionMessage> drainMatching(List<MentionMessage> source, Predicate<MentionMessage> matcher) {
            List<MentionMessage> drained = new ArrayList<MentionMessage>();
            if (source == null) return drained;
            for (MentionMessage message : source) {
                if (message == null || message.isPinned()) continue;
                if (!matcher.test(message)) continue;
                drained.add(message);
                unreadMessages.remove(message);
                ignoredMessages.remove(message);
            }
            return drained;
        }

        @Override
        public void startGroupMentionConsumer(ConsoleIOProxy console, java.util.function.Consumer<MentionMessage> listener) {
        }

        @Override
        public void stopGroupMentionConsumer() {
        }

        @Override
        public void markReadInBackground(ConsoleIOProxy console, List<MentionMessage> messages) {
            markedReadBatches.add(new ArrayList<MentionMessage>(messages));
        }
    }
}
