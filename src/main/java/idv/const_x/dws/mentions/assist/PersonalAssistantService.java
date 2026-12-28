package idv.const_x.dws.mentions.assist;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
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
        public void handle(MentionMessage message, MentionService service, ConsoleIOProxy console) {
            replyText(message, service, console, buildDefaultReplyText());
        }
    };
    private final Map<String, Boolean> handledMessageIds = new FifoCacheMap<String, Boolean>(1000);
    private final ScheduledExecutorService pollingExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "personal-assistant-polling");
        thread.setDaemon(true);
        return thread;
    });
    private final Object pollLock = new Object();

    private volatile ScheduledFuture<?> pollingTask;
    private volatile ConsoleIOProxy activeConsole;
    private Long lastPollTime;
    private String lastTargetKey;

    public PersonalAssistantService(MentionService mentionService, MentionSettingProxy settingProxy) {
        if (mentionService == null) {
            throw new IllegalArgumentException("mentionService must not be null");
        }
        if (settingProxy == null) {
            throw new IllegalArgumentException("settingProxy must not be null");
        }
        this.mentionService = mentionService;
        this.settingProxy = settingProxy;
        registerHandler(new HelloAssistantMessageHandler());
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
            ConsoleIOProxy console = activeConsole;
            if (console != null) {
                startPolling(console);
            }
        }
    }

    public synchronized void startPolling(final ConsoleIOProxy console) {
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

    public void pollMessages(ConsoleIOProxy console) {
        synchronized (pollLock) {
            pollMessages(console, System.currentTimeMillis());
        }
    }

    public void close() {
        stopPolling();
        pollingExecutor.shutdownNow();
    }

    private void pollMessages(ConsoleIOProxy console, long pollWindowEndMillis) {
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
                    mentionService.resolveAssistantGroup(console, conversationName);
            Date listEnd = new Date(pollWindowEndMillis + 500L);
            JSONArray items = mentionService.searchConversationMessages(
                    console, targetConversation, listEnd, MESSAGE_FETCH_LIMIT);
            console.info(" ==== 开始轮询个人助理消息:" + listEnd + " ==== ");
            if (items == null || items.isEmpty()) {
                if (lastPollTime == null) {
                    lastPollTime = pollWindowEndMillis;
                }
                return;
            }

            boolean initializing = lastPollTime == null;
            long latestSeenTime = initializing ? pollWindowEndMillis : lastPollTime;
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
                if (sendMillis > latestSeenTime) {
                    latestSeenTime = sendMillis;
                }
                handledMessageIds.put(messageId, Boolean.TRUE);
                if (initializing) {
                    continue;
                }
                if (lastPollTime != null && sendMillis > 0L && sendMillis <= lastPollTime) {
                    continue;
                }
                if (matchesBotMention(message, botName)) {
                    matchedMessages.add(message);
                }
            }
            lastPollTime = latestSeenTime;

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

    public void handle(MentionMessage message, MentionService service, ConsoleIOProxy console) {
        if (message == null || service == null || !message.supportsReply()) {
            return;
        }
        String text = message.getText();
        for (IAssistantMessageHandler handler : messageHandlers) {
            String keyword = handler.getKeyword();
            if (!isBlank(keyword) && text != null && text.contains(keyword.trim())) {
                handler.handle(message, service, console);
                return;
            }
        }
        defaultMessageHandler.handle(message, service, console);
    }

    static void replyText(MentionMessage message, MentionService service, ConsoleIOProxy console, String text) {
        if (message == null || service == null || !message.supportsReply() || isBlank(text)) {
            return;
        }
        boolean group = !message.isSingleChat();
        String target = group ? message.getConversationId() : message.getSenderOpenDingTalkId();
        if (target == null || target.trim().isEmpty()) {
            return;
        }
        String senderId = message.getSenderOpenDingTalkId();
        List<String> atIds = group && senderId != null && !senderId.trim().isEmpty()
                ? Collections.singletonList(senderId)
                : Collections.<String>emptyList();
        service.sendTextInBackground(console, group, target, atIds, text, error -> {
            if (error != null && console != null) {
                console.error("个人助理回复消息失败: " + error.getMessage());
            }
        });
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
                    && !isBlank(settingProxy.getPersonalAssistantBotName());
        } catch (IOException e) {
            return false;
        }
    }

    private void resetPollCursor() {
        lastPollTime = null;
        lastTargetKey = null;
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
