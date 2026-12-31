package idv.const_x.dws.mentions.assist;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.dws.mentions.DwsJson;
import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;
import idv.const_x.dws.mentions.MentionSettingProxy;
import idv.const_x.utils.FifoCacheMap;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 个人助理消息轮询与处理器调度服务。
 */
public class PersonalAssistantService {
    private static final int DEFAULT_POLL_INTERVAL_SECONDS = 60;
    private static final int MESSAGE_FETCH_LIMIT = 20;
    private static final List<String> DEFAULT_GREETINGS = Collections.unmodifiableList(Arrays.asList(
            "你有啥事?",
            "啥事说!",
            "别扯犊子说正事!",
            "别废话"
    ));

    private final MentionService mentionService;
    private final MentionSettingProxy settingProxy;
    private volatile DingTalkWebhookClient webhookClient;
    private final DingTalkConsoleAdapter consoleAdapter;
    private final List<IAssistantMessageHandler> messageHandlers = new CopyOnWriteArrayList<IAssistantMessageHandler>();
    private final IAssistantMessageHandler defaultMessageHandler = new IAssistantMessageHandler() {
        @Override
        public String getDescription() {
            return "默认回复并列出可用指令";
        }

        @Override
        public String getKeyword() {
            return "";
        }

        @Override
        public void handle(MentionMessage message, MentionService service, IOProxy console) {
            if (console != null) {
                console.println(buildDefaultReplyText());
            } else {
                sendWebhookReply(message, null, buildDefaultReplyText());
            }
        }
    };
    private final Map<String, Boolean> handledMessageIds = new FifoCacheMap<String, Boolean>(1000);
    private final ScheduledExecutorService pollingExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "personal-assistant-polling");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService replyExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "personal-assistant-webhook-reply");
        thread.setDaemon(true);
        return thread;
    });
    private final Object pollLock = new Object();

    private volatile ScheduledFuture<?> pollingTask;
    private volatile IOProxy activeConsole;
    private volatile Long lastPollTime;
    private String lastTargetKey;

    public PersonalAssistantService(MentionService mentionService, MentionSettingProxy settingProxy) {
        this(mentionService, settingProxy, new DingTalkWebhookClient(),
                DingTalkConsoleAdapter.DEFAULT_INTERACTION_TIMEOUT_MILLIS);
    }

    PersonalAssistantService(MentionService mentionService, MentionSettingProxy settingProxy,
                             DingTalkWebhookClient webhookClient, long interactionTimeoutMillis) {
        if (mentionService == null) {
            throw new IllegalArgumentException("mentionService must not be null");
        }
        if (settingProxy == null) {
            throw new IllegalArgumentException("settingProxy must not be null");
        }
        if (webhookClient == null) {
            throw new IllegalArgumentException("webhookClient must not be null");
        }
        this.mentionService = mentionService;
        this.settingProxy = settingProxy;
        this.webhookClient = webhookClient;
        this.consoleAdapter = new DingTalkConsoleAdapter(new DingTalkConsoleAdapter.ReplySender() {
            @Override
            public void sendReply(MentionMessage message, String text) {
                sendWebhookReply(message, activeConsole, text);
            }
        }, interactionTimeoutMillis);
        registerHandler(new HelloAssistantMessageHandler());
    }

    void setWebhookClient(DingTalkWebhookClient webhookClient) {
        if (webhookClient == null) {
            throw new IllegalArgumentException("webhookClient must not be null");
        }
        this.webhookClient = webhookClient;
    }

    public void registerHandler(IAssistantMessageHandler handler) {
        if (handler == null) {
            throw new IllegalArgumentException("handler must not be null");
        }
        if (isBlank(handler.getKeyword())) {
            throw new IllegalArgumentException("handler keyword must not be blank");
        }
        messageHandlers.add(handler);
    }

    public List<IAssistantMessageHandler> getMessageHandlers() {
        return Collections.unmodifiableList(new ArrayList<IAssistantMessageHandler>(messageHandlers));
    }

    public void unregisterHandler(IAssistantMessageHandler handler) {
        if (handler != null) {
            messageHandlers.remove(handler);
        }
    }



    public void onConfigChanged(Set<String> changedKeys) {
        if (changedKeys == null) {
            return;
        }
        if (changedKeys.contains(MentionSettingProxy.PERSONAL_ASSISTANT_KEY)
                || (changedKeys.contains("pollingIntervalSeconds") && pollingTask != null)) {
            IOProxy console = activeConsole;
            if (console != null) {
                startPolling(console);
            }
        }
    }

    public synchronized void startPolling(final IOProxy console) {
        if (console == null) {
            throw new IllegalArgumentException("console must not be null");
        }
        this.activeConsole = console;
        stopPolling();
        if (!hasConfig()) {
            resetPollCursor();
            return;
        }
        int intervalSeconds = DEFAULT_POLL_INTERVAL_SECONDS;
        try {
            intervalSeconds = settingProxy.getPollingIntervalSeconds();
        } catch (IOException ignored) {
        }
        pollingTask = pollingExecutor.scheduleAtFixedRate(
                () -> pollMessages(console),
                0L,
                intervalSeconds,
                TimeUnit.SECONDS);
    }

    public synchronized void stopPolling() {
        if (pollingTask != null) {
            pollingTask.cancel(false);
            pollingTask = null;
        }
    }

    public synchronized boolean isPollingRunning() {
        return pollingTask != null && !pollingTask.isCancelled();
    }

    public void pollMessages(IOProxy console) {
        synchronized (pollLock) {
            pollMessages(console, System.currentTimeMillis());
        }
    }

    public void close() {
        stopPolling();
        consoleAdapter.close();
        pollingExecutor.shutdownNow();
        replyExecutor.shutdownNow();
    }

    private void pollMessages(IOProxy console, long pollWindowEndMillis) {
        if (!mentionService.isCliReady()) {
            return;
        }
        try {
            if (!settingProxy.isPersonalAssistantEnabled()) {
                resetPollCursor();
                return;
            }
            String conversationName = settingProxy.getPersonalAssistantConversationName();
            String botName = settingProxy.getPersonalAssistantBotName();
            if (isBlank(conversationName) || isBlank(botName)) {
                resetPollCursor();
                return;
            }
            String targetKey = conversationName + "\u0000" + botName;
            if (!targetKey.equals(lastTargetKey)) {
                lastPollTime = null;
                lastTargetKey = targetKey;
            }

            DwsJson.UnreadConversation targetConversation =
                    mentionService.resolveAssistantGroup(conversationName);
            Date listEnd = new Date(pollWindowEndMillis + 500L);
            JSONArray items = mentionService.searchConversationMessages(
                    targetConversation, listEnd, MESSAGE_FETCH_LIMIT);
            console.info(" ==== 开始轮询个人助理消息:" + listEnd + " ==== ");
            long baselinePollMillis = (pollWindowEndMillis / 1000L) * 1000L - 1L;
            if (items == null || items.isEmpty()) {
                if (lastPollTime == null) {
                    lastPollTime = baselinePollMillis;
                }
                return;
            }

            boolean initializing = lastPollTime == null;
            long minTimeMillis = initializing ? 0L : Math.max(0L, lastPollTime - 1000L);
            long latestSeenTime = initializing ? baselinePollMillis : lastPollTime;
            List<MentionMessage> matchedMessages = new ArrayList<MentionMessage>();
            for (Object item : items) {
                if (!(item instanceof JSONObject)) {
                    continue;
                }
                JSONObject raw = (JSONObject) item;
                String messageId = DwsJson.messageId(raw);
                if (isBlank(messageId) || handledMessageIds.containsKey(messageId)) {
                    continue;
                }
                if (!raw.containsKey("title")) {
                    raw.put("title", targetConversation.name);
                }
                if (!raw.containsKey("_singleChat")) {
                    raw.put("_singleChat", Boolean.FALSE);
                }
                MentionMessage message = DwsJson.message(raw);
                long sendMillis = message.getSendTime() == null ? 0L : message.getSendTime().getTime();
                if (!initializing && sendMillis > 0L && sendMillis < minTimeMillis) {
                    continue;
                }
                if (sendMillis > latestSeenTime) {
                    latestSeenTime = sendMillis;
                }
                handledMessageIds.put(messageId, Boolean.TRUE);
                if (initializing) {
                    continue;
                }
                if (isRobotMessage(raw, botName)) {
                    continue;
                }
                if (matchesBotMention(message, botName)) {
                    matchedMessages.add(message);
                }
            }
            lastPollTime = latestSeenTime;

            matchedMessages.sort((left, right) -> {
                long leftTime = left.getSendTime() == null ? 0L : left.getSendTime().getTime();
                long rightTime = right.getSendTime() == null ? 0L : right.getSendTime().getTime();
                return Long.compare(leftTime, rightTime);
            });

            for (MentionMessage message : matchedMessages) {
                try {
                    handle(message, mentionService, console);
                } catch (Exception e) {
                    if (console != null) {
                        console.error("个人助理消息处理器执行失败: " + e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            if (console != null) {
                console.warning("轮询个人助理消息失败: " + e.getMessage());
            }
        }
    }

    public void handle(MentionMessage message, MentionService service, IOProxy console) {
        if (message == null || service == null || !message.supportsReply()) {
            return;
        }
        recordReceivedMessageTime(message);
        if (console != null) {
            this.activeConsole = console;
        }
        String botName = "";
        try {
            botName = settingProxy.getPersonalAssistantBotName();
        } catch (IOException ignored) {
        }
        if (consoleAdapter.tryDeliverInput(message, botName)) {
            return;
        }
        String text = DingTalkConsoleAdapter.stripBotMention(message.getText(), botName);
        for (IAssistantMessageHandler handler : messageHandlers) {
            String keyword = handler.getKeyword();
            if (!isBlank(keyword) && text != null && text.startsWith(keyword.trim())) {
                consoleAdapter.execute(handler, message, service, console);
                return;
            }
        }
        consoleAdapter.execute(defaultMessageHandler, message, service, console);
    }

    static void replyText(MentionMessage message, MentionService service, IOProxy console, String text) {
        if (service == null || service.getPersonalAssistantService() == null) {
            return;
        }
        service.getPersonalAssistantService().sendWebhookReply(message, console, text);
    }

    void sendWebhookReply(final MentionMessage message, final IOProxy console, final String text) {
        if (message == null || !message.supportsReply() || isBlank(text)) {
            return;
        }
        final String webhookUrl;
        final String webhookSecret;
        try {
            webhookUrl = settingProxy.getPersonalAssistantWebhookUrl();
            webhookSecret = settingProxy.getPersonalAssistantWebhookSecret();
        } catch (IOException e) {
            if (console != null) {
                console.error("读取个人助理 Webhook 配置失败: " + e.getMessage());
            }
            return;
        }
        if (isBlank(webhookUrl)) {
            if (console != null) {
                console.error("个人助理回复失败: 机器人 Webhook 地址未配置");
            }
            return;
        }
        final boolean group = !message.isSingleChat();
        final String senderId = message.getSenderOpenDingTalkId();
        replyExecutor.execute(() -> {
            try {
                String atId = null;
                List<String> atIds = Collections.emptyList();
                if (group && !isBlank(senderId)) {
                    String resolvedUserId = mentionService.resolveUserIdByOpenDingTalkId(senderId);
                    atId = !isBlank(resolvedUserId) ? resolvedUserId : senderId.trim();
                    atIds = Collections.singletonList(atId);
                }
                String formattedText = formatReplyContent(message, atId, text);
                webhookClient.sendText(webhookUrl, webhookSecret, formattedText, atIds);
            } catch (Exception e) {
                if (console != null) {
                    console.error("个人助理 Webhook 回复消息失败: " + e.getMessage());
                }
            }
        });
    }

    static String formatReplyContent(MentionMessage message, String atId, String replyText) {
        StringBuilder builder = new StringBuilder();
        if (message != null && !isBlank(message.getText())) {
            String senderLabel = isBlank(message.getSenderName()) ? "消息" : message.getSenderName().trim();
            String quote = message.getText().replace("\r\n", " ").replace('\n', ' ').trim();
            if (quote.length() > 80) {
                quote = quote.substring(0, 80) + "...";
            }
            builder.append("> ").append(senderLabel).append(": ").append(quote).append('\n');
        }
        if (!isBlank(atId)) {
            String mentionToken = "@" + atId.trim();
            if (replyText == null || !replyText.contains(mentionToken)) {
                builder.append(mentionToken).append(' ');
            }
        }
        if (replyText != null) {
            builder.append(replyText);
        }
        return builder.toString();
    }

    private String buildDefaultReplyText() {
        String greeting = DEFAULT_GREETINGS.get(ThreadLocalRandom.current().nextInt(DEFAULT_GREETINGS.size()));
        if (messageHandlers.isEmpty()) {
            return greeting;
        }
        StringBuilder builder = new StringBuilder(greeting);
        builder.append("\n");
        for (IAssistantMessageHandler handler : messageHandlers) {
            String keyword = handler.getKeyword();
            if (isBlank(keyword)) {
                continue;
            }
            builder.append("\n- ").append(keyword.trim());
            if (!isBlank(handler.getDescription())) {
                builder.append(": ").append(handler.getDescription().trim());
            }
        }
        return builder.toString();
    }

    private boolean hasConfig() {
        try {
            return settingProxy.isPersonalAssistantEnabled()
                    && !isBlank(settingProxy.getPersonalAssistantConversationName())
                    && !isBlank(settingProxy.getPersonalAssistantBotName())
                    && !isBlank(settingProxy.getPersonalAssistantWebhookUrl());
        } catch (IOException e) {
            return false;
        }
    }

    private void recordReceivedMessageTime(MentionMessage message) {
        if (message == null || message.getSendTime() == null) {
            return;
        }
        long sendMillis = message.getSendTime().getTime();
        if (sendMillis <= 0L) {
            return;
        }
        Long current = lastPollTime;
        if (current == null || sendMillis > current) {
            lastPollTime = sendMillis;
        }
    }

    private void resetPollCursor() {
        lastPollTime = null;
        lastTargetKey = null;
    }

    private static boolean isRobotMessage(JSONObject raw, String botName) {
        if (raw == null) {
            return false;
        }
        String senderType = raw.getString("senderType");
        String sendType = raw.getString("sendType");
        if ("robot".equalsIgnoreCase(senderType) || "robot".equalsIgnoreCase(sendType)) {
            return true;
        }
        if (!isBlank(botName)) {
            String sender = raw.getString("senderName");
            if (isBlank(sender)) {
                sender = raw.getString("sender");
            }
            if (botName.trim().equals(sender == null ? null : sender.trim())) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesBotMention(MentionMessage message, String botName) {
        if (message == null || isBlank(botName)) {
            return false;
        }
        String text = message.getText();
        return text != null && text.contains("@" + botName.trim());
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
