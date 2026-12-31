package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.utils.DateUtils;
import idv.const_x.utils.FifoCacheMap;
import idv.const_x.utils.ActiveCacheMap;
import idv.const_x.dws.mentions.assist.IAssistantMessageHandler;
import idv.const_x.dws.mentions.assist.IOProxy;
import idv.const_x.dws.mentions.assist.PersonalAssistantService;
import idv.const_x.dws.mentions.push.MessagePushService;
import idv.const_x.dws.mentions.wechat.WechatCloudFunctionClient;
import idv.const_x.dws.mentions.wechat.WechatMessagePushSender;
import org.apache.commons.collections4.CollectionUtils;

import java.io.IOException;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class MentionService {
    private static final String EXECUTABLE_CONFIG_KEY = "executable";
    private static final String PROFILE_CONFIG_KEY = "profile";
    private DwsCli cli;
    private final MentionSettingProxy settingProxy;
    private final DwsTargetCache targetCache;
    private final Map<String, MentionMessage> unReads = new LinkedHashMap<String, MentionMessage>();
    private final List<MentionMessage> evictedIgnores = new ArrayList<MentionMessage>();
    private final Map<String, MentionMessage> ignores = new BoundedMentionMap<String, MentionMessage>(200,
            message -> evictedIgnores.add(message));
    private final Map<String, Boolean> acknowledged = new FifoCacheMap<String, Boolean>(1000);
    private final ExecutorService markReadExecutor = Executors.newSingleThreadExecutor();
    private final Object refreshLock = new Object();
    private final ActiveCacheMap<String, Long> latestQueriedMessageTimes = new ActiveCacheMap<String, Long>(500);
    public static final Map<String, String> conversationNames = new ConcurrentHashMap<String, String>();
    private final MessageFilter ignoreFilter;
    private final MessageFilter importantFilter;
    private final MessagePushService messagePushService;
    private final WechatMessagePushSender wechatMessagePushSender;
    private final WechatCloudFunctionClient wechatCloudFunctionClient;
    private final PersonalAssistantService personalAssistantService;
    private final Map<String, String> userIdByOpenDingTalkIdCache = new ConcurrentHashMap<String, String>();
    private final MentionSettingProxy.ConfigChangeListener configChangeListener;
    private Date lastQueryEnd;
    private String currentUserName;

    public MentionService(MentionSettingProxy settingProxy){
        this(settingProxy, null);
    }

    public MentionService(MentionSettingProxy settingProxy, DwsCli cli){
        this.settingProxy = settingProxy;
        this.targetCache = new DwsTargetCache(settingProxy.getConfigDirectory());
        this.cli = cli;
        this.ignoreFilter = new MessageFilter(settingProxy, "ignores");
        this.importantFilter = new MessageFilter(settingProxy, "importent");
        ConsoleIOProxy console = ConsoleIOProxy.getInstance();
        this.wechatCloudFunctionClient = new WechatCloudFunctionClient(settingProxy, console);
        this.wechatMessagePushSender = new WechatMessagePushSender(settingProxy, console, wechatCloudFunctionClient);
        this.messagePushService = new MessagePushService(settingProxy, console, wechatMessagePushSender);
        this.personalAssistantService = new PersonalAssistantService(this, settingProxy);
        this.configChangeListener = (config, changedKeys, origin) -> {
            if (cli != null && changedKeys.contains(PROFILE_CONFIG_KEY)) {
                cli.setProfile(config.getString(PROFILE_CONFIG_KEY));
            }
            personalAssistantService.onConfigChanged(changedKeys);
        };
        settingProxy.addConfigChangeListener(configChangeListener);
    }

    public void init(ConsoleIOProxy console)  throws Exception {
        wechatMessagePushSender.setConsole(console);
        JSONObject config = settingProxy.read();
        boolean changed = resolveExecutable(config);
        this.cli = new DwsCli(config.getString(EXECUTABLE_CONFIG_KEY));
        changed =  initConfig(console,config) || changed;
        cli.setProfile(config.getString(PROFILE_CONFIG_KEY));

        if (changed) {
            settingProxy.write(config);
        }
        startPersonalAssistantPolling(console);
    }

    private boolean resolveExecutable(JSONObject config) throws IOException {
        String executable = config.getString(EXECUTABLE_CONFIG_KEY);
        if (executable != null && !executable.trim().isEmpty()) return false;
        executable = findDwsExecutable();
        if (executable == null) throw new DwsNotInstalledException();
        config.put(EXECUTABLE_CONFIG_KEY, executable);
        return true;
    }

    private boolean initConfig(ConsoleIOProxy console,JSONObject config) throws Exception {
        boolean changed = false;
        String profile = config.getString(PROFILE_CONFIG_KEY);
        JSONArray configuredAtUserNames = config.getJSONArray("atUserName");
        boolean missingProfile = blank(profile);
        boolean missingAtUserName = configuredAtUserNames == null || configuredAtUserNames.isEmpty();
        JSONObject currentUser = null;
        try {
            currentUser = cli.currentUser(console);
            String name = DwsJson.currentUserName(currentUser);
            currentUserName = blank(name) ? null : name.trim();
        } catch (Exception e) {
            if (missingProfile || missingAtUserName) throw e;
            console.warning("获取当前用户名失败，重要消息提示音将按原规则播放: " + e.getMessage());
        }
        if (missingProfile || missingAtUserName) {
            if (missingProfile) {
                profile = DwsJson.currentUserCorpId(currentUser);
                if (blank(profile)) throw new IOException("dws 当前用户信息中未找到 corpId");
                config.put(PROFILE_CONFIG_KEY, profile);
                changed = true;
            }
            if (missingAtUserName) {
                if (!blank(currentUserName)) {
                    configuredAtUserNames = new JSONArray();
                    configuredAtUserNames.add(currentUserName);
                    config.put("atUserName", configuredAtUserNames);
                    changed = true;
                }
            }
        }
        return changed;
    }

    String getCurrentUserName() {
        return currentUserName;
    }

    private static String findDwsExecutable() {
        String path = System.getenv("PATH");
        if (path == null || path.trim().isEmpty()) return null;
        String executableName = System.getProperty("os.name").toLowerCase().contains("win") ? "dws.exe" : "dws";
        for (String directory : path.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            File executable = new File(directory, executableName);
            if (executable.isFile() && executable.canExecute()) return executable.getAbsolutePath();
        }
        return null;
    }

    public static class DwsNotInstalledException extends IOException {
        DwsNotInstalledException() { super("未检测到 dws，请先安装 dws 后重试"); }
    }

    public List<MentionMessage> refresh(ConsoleIOProxy console) throws Throwable {
        synchronized (refreshLock) {
            List<MentionMessage> result = refreshInternal(console);
            return result;
        }
    }

    private List<MentionMessage> refreshInternal(ConsoleIOProxy console) throws Throwable {
        long start = System.currentTimeMillis();
        try {
            Map<String, DwsJson.UnreadConversation> unreadConversations = cli.unreadConversations(console);
            Set<String> activeUnreadConversationIds = new HashSet<String>(unreadConversations.keySet());
            boolean hasUnreadConversations = !unreadConversations.isEmpty();

            Iterator<Map.Entry<String, DwsJson.UnreadConversation>> iterator = unreadConversations.entrySet().iterator();
            while (iterator.hasNext()){
                DwsJson.UnreadConversation conversation = iterator.next().getValue();
                Long latestQueriedMessageTime = latestQueriedMessageTimes.get(conversation.id);
                if (latestQueriedMessageTime != null && conversation.lastMsgCreateAt != null
                        && conversation.lastMsgCreateAt <= latestQueriedMessageTime) {
                    iterator.remove();
                }
            }

            List<DwsJson.UnreadConversation> singleChats = unreadConversations.values().stream()
                    .filter(x -> Boolean.TRUE.equals(x.singleChat)  && Objects.equals(x.notificationOff,0)).collect(Collectors.toList());
            List<DwsJson.UnreadConversation> groupChats = unreadConversations.values().stream()
                    .filter(x -> !Boolean.TRUE.equals(x.singleChat) && Objects.equals(x.notificationOff,0)).collect(Collectors.toList());
            List<DwsJson.UnreadConversation> offChats = unreadConversations.values().stream()
                    .filter(x -> Objects.equals(x.notificationOff,1)).collect(Collectors.toList());

            console.info("未读会话数:" + unreadConversations.size() +"[单聊:"+singleChats.size()+" 群:"+groupChats.size()+" 免打扰:"+offChats.size()+"]");

            Date queryEnd = new Date();
            if (!unreadConversations.isEmpty()) {
                for (DwsJson.UnreadConversation conversation : unreadConversations.values()) {
                    if (conversation.name != null) conversationNames.put(conversation.id, conversation.name);
                }
                List<MentionMessage> directMarkReadCandidates = new ArrayList<MentionMessage>();
                if (lastQueryEnd == null ) {
                    lastQueryEnd = new Date(queryEnd.getTime() - settingProxy.getPollingIntervalSeconds() * 1000L);
                    if (settingProxy.getLookbackMinutes() > 0) {
                        Date queryStart = new Date(queryEnd.getTime() - settingProxy.getLookbackMinutes() * 60L * 1000L);
                        //太长时间了仅拉取未读数据 忽略免打扰
                        if (settingProxy.getLookbackMinutes() > 10) {
                            List<DwsJson.UnreadConversation> all = new ArrayList<>();
                            all.addAll(singleChats);
                            all.addAll(groupChats);
                            JSONObject root = cli.listUnreadConversationMessages(console, all,
                                    queryStart, queryEnd,true);
                            recordQueriedConversationTimes(DwsJson.items(root), all);
                            acceptQueriedMessages(DwsJson.items(root), console, singleChats, directMarkReadCandidates);
                        } else {
                            JSONObject root = cli.listUnreadConversationMessages(console,
                                    new ArrayList<DwsJson.UnreadConversation>(unreadConversations.values()),
                                    queryStart, queryEnd,true);
                            recordQueriedConversationTimes(DwsJson.items(root), unreadConversations.values());
                            acceptQueriedMessages(DwsJson.items(root), console, unreadConversations.values(),
                                    directMarkReadCandidates);
                        }
                    }
                }

                //往前多拉一秒
                Date queryStart = DateUtils.getDateAfter(-1, Calendar.SECOND,lastQueryEnd);
                Map<String, DwsJson.UnreadConversation> queryConversations =
                        new LinkedHashMap<String, DwsJson.UnreadConversation>();
                List<DwsJson.UnreadConversation> staleConversations = new ArrayList<DwsJson.UnreadConversation>();
                long lookbackMillis = settingProxy.getLookbackMinutes() * 60L * 1000L;
                Long earliestLastMsgCreateAt = null;

                for (DwsJson.UnreadConversation conversation : unreadConversations.values()) {
                    if (conversation.lastMsgCreateAt != null && conversation.lastMsgCreateAt < queryStart.getTime()) {
                        long offset = queryStart.getTime() - conversation.lastMsgCreateAt;
                        if (offset > lookbackMillis) {
                            console.debug("lastMsgCreateAt超出回溯范围 conversation:"
                                    + conversation.name + " (" + conversation.id + ")");
                            staleConversations.add(conversation);
                            continue;
                        }
                        if (earliestLastMsgCreateAt == null || conversation.lastMsgCreateAt < earliestLastMsgCreateAt) {
                            earliestLastMsgCreateAt = conversation.lastMsgCreateAt;
                        }
                    }
                    queryConversations.put(conversation.id, conversation);
                }
                if (earliestLastMsgCreateAt != null) {
                    queryStart = new Date(earliestLastMsgCreateAt - 100);
                }

                JSONObject root = cli.listUnreadConversationMessages(console,
                        new ArrayList<DwsJson.UnreadConversation>(queryConversations.values()),
                        queryStart, queryEnd,false);
                recordQueriedConversationTimes(DwsJson.items(root), queryConversations.values());
                acceptQueriedMessages(DwsJson.items(root),console, queryConversations.values(), directMarkReadCandidates);
                for (DwsJson.UnreadConversation conversation : staleConversations) {
                    Date staleEnd = new Date(conversation.lastMsgCreateAt + 500L);
                    JSONObject staleRoot = cli.searchConversationMessages(console, conversation, staleEnd, 5);
                    recordQueriedConversationTimes(DwsJson.items(staleRoot), Collections.singletonList(conversation));
                    acceptQueriedMessages(DwsJson.items(staleRoot), console,Collections.singletonList(conversation),
                            directMarkReadCandidates);
                }

                List<MentionMessage> autoMarkRead = new ArrayList<MentionMessage>();
                synchronized (this) {
                    autoMarkRead.addAll(filterDirectMarkReadCandidates(directMarkReadCandidates));
                    if (!evictedIgnores.isEmpty()) {
                        autoMarkRead.addAll(evictedIgnores);
                        evictedIgnores.clear();
                    }
                }
                if (!autoMarkRead.isEmpty()) {
                    markReadInBackground(console, autoMarkRead);
                }
            }

            Set<String> unreadDingMessageIds = null;
            if (hasUnreadConversations || hasDisplayedUnreadDingMessage()) {
                JSONArray dingItems = DwsJson.items(cli.listDingMessages(console));
                unreadDingMessageIds = collectDingMessageIds(dingItems);
                acceptDingMessages(console, dingItems);
            }

            lastQueryEnd = queryEnd;
            synchronized (this) {
                markDisplayedMessagesReadIfAbsent(activeUnreadConversationIds, unreadDingMessageIds);
                console.debug("刷新未读消息完成，耗时:" + (System.currentTimeMillis() - start) + "ms，消息数:" + unReads.size());
                return new ArrayList<MentionMessage>(unReads.values());
            }
        }catch (Throwable e){
            console.error("当前任务处理失败 耗时:" + (System.currentTimeMillis() - start) + "ms，lastQueryEnd:" + lastQueryEnd + " err:" + e.getMessage());
            throw e;
        }
    }


    public PersonalAssistantService getPersonalAssistantService() {
        return personalAssistantService;
    }

    public boolean isCliReady() {
        return cli != null;
    }

    public DwsJson.UnreadConversation resolveAssistantGroup(String conversationName) throws Exception {
        return resolveAssistantGroup(ConsoleIOProxy.getInstance(), conversationName);
    }

    public DwsJson.UnreadConversation resolveAssistantGroup(ConsoleIOProxy console, String conversationName)
            throws Exception {
        if (conversationName.startsWith("cid")) {
            return new DwsJson.UnreadConversation(conversationName, conversationName, Boolean.FALSE, null, null, null);
        }
        ResolvedGroup resolved = resolveGroup(console, resolveCurrentProfile(), conversationName, false);
        String groupTitle = isBlank(resolved.name) ? conversationName : resolved.name;
        return new DwsJson.UnreadConversation(resolved.conversationId, groupTitle, Boolean.FALSE, null, null, null);
    }

    public JSONArray searchConversationMessages(DwsJson.UnreadConversation conversation,
                                              Date listEnd, int limit) throws Exception {
        return searchConversationMessages(ConsoleIOProxy.getInstance(), conversation, listEnd, limit);
    }

    public JSONArray searchConversationMessages(ConsoleIOProxy console, DwsJson.UnreadConversation conversation,
                                              Date listEnd, int limit) throws Exception {
        if (cli == null) {
            return new JSONArray();
        }
        JSONObject root = cli.searchConversationMessages(console, conversation, listEnd, limit);
        return DwsJson.items(root);
    }

    public String resolveUserIdByOpenDingTalkId(String openDingTalkId) {
        return resolveUserIdByOpenDingTalkId(ConsoleIOProxy.getInstance(), openDingTalkId);
    }

    public String resolveUserIdByOpenDingTalkId(ConsoleIOProxy console, String openDingTalkId) {
        if (isBlank(openDingTalkId) || cli == null) {
            return null;
        }
        String key = openDingTalkId.trim();
        String cached = userIdByOpenDingTalkIdCache.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            String userId = cli.resolveUserIdByOpenDingTalkId(
                    console != null ? console : ConsoleIOProxy.getInstance(), key);
            if (!isBlank(userId)) {
                String trimmed = userId.trim();
                userIdByOpenDingTalkIdCache.put(key, trimmed);
                return trimmed;
            }
        } catch (Exception e) {
            if (console != null) {
                console.warning("解析发送者 userId 失败(" + key + "): " + e.getMessage());
            }
        }
        return null;
    }

    public void registerMessageHandler(IAssistantMessageHandler handler) {
        personalAssistantService.registerHandler(handler);
    }

    public void unregisterMessageHandler(IAssistantMessageHandler handler) {
        personalAssistantService.unregisterHandler(handler);
    }

    public void startPersonalAssistantPolling(final ConsoleIOProxy console) {
        personalAssistantService.startPolling(toAssistantIoProxy(console));
    }

    public void stopPersonalAssistantPolling() {
        personalAssistantService.stopPolling();
    }

    public boolean isPersonalAssistantPollingRunning() {
        return personalAssistantService.isPollingRunning();
    }

    public void pollPersonalAssistantMessages(ConsoleIOProxy console) {
        personalAssistantService.pollMessages(toAssistantIoProxy(console));
    }

    private static IOProxy toAssistantIoProxy(ConsoleIOProxy console) {
        return console == null ? null : IOProxy.getInstance("UTF-8", console.getOut(), console.getErr());
    }

    private synchronized boolean hasDisplayedUnreadDingMessage() {
        return containsUnreadDing(unReads.values()) || containsUnreadDing(ignores.values());
    }

    private boolean containsUnreadDing(Collection<MentionMessage> messages) {
        for (MentionMessage message : messages) {
            if (message != null && message.isDing() && (!message.isViewed() || !message.isRead())) {
                return true;
            }
        }
        return false;
    }

    private Set<String> collectDingMessageIds(JSONArray items) {
        Set<String> ids = new HashSet<String>();
        if (items == null) return ids;
        for (Object item : items) {
            if (!(item instanceof JSONObject)) continue;
            String messageId = DwsJson.dingMessageId((JSONObject) item);
            if (messageId != null) ids.add(messageId);
        }
        return ids;
    }

    private void markDisplayedMessagesReadIfAbsent(Set<String> activeUnreadConversationIds,
                                                   Set<String> unreadDingMessageIds) {
        markListMessagesReadIfAbsent(unReads.values(), activeUnreadConversationIds, unreadDingMessageIds);
        markListMessagesReadIfAbsent(ignores.values(), activeUnreadConversationIds, unreadDingMessageIds);
    }

    private void markListMessagesReadIfAbsent(Collection<MentionMessage> messages,
                                              Set<String> activeUnreadConversationIds,
                                              Set<String> unreadDingMessageIds) {
        for (MentionMessage message : messages) {
            if (message == null) continue;
            boolean missingInNextRefresh;
            if (message.isDing()) {
                missingInNextRefresh = unreadDingMessageIds != null
                        && !unreadDingMessageIds.contains(message.getMessageId());
            } else {
                String conversationId = message.getConversationId();
                missingInNextRefresh = conversationId == null || !activeUnreadConversationIds.contains(conversationId);
            }
            if (missingInNextRefresh) {
                if (!message.isViewed()) message.markViewed();
                if (!message.isRead()) message.markRead();
            }
        }
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private void recordQueriedConversationTimes(JSONArray items,
                                                Collection<DwsJson.UnreadConversation> conversations) {
        Set<String> returnedConversationIds = new HashSet<String>();
        for (Object item : items) {
            if (!(item instanceof JSONObject)) continue;
            JSONObject message = (JSONObject) item;
            String conversationId = message.getString("openConversationId");
            if (conversationId == null) conversationId = message.getString("conversationId");
            if (conversationId == null) conversationId = message.getString("conversation_id");
            if (conversationId != null) returnedConversationIds.add(conversationId);
        }
        for (DwsJson.UnreadConversation conversation : conversations) {
            if (conversation.lastMsgCreateAt != null && returnedConversationIds.contains(conversation.id)) {
                latestQueriedMessageTimes.put(conversation.id, conversation.lastMsgCreateAt);
            }
        }
    }

    private List<DwsJson.UnreadConversation> configuredUnreadConversations(
            Collection<DwsJson.UnreadConversation> conversations, List<String> configuredNames) {
        if (configuredNames == null || configuredNames.isEmpty()) return new ArrayList<DwsJson.UnreadConversation>();
        return conversations.stream()
                .filter(conversation -> conversation.name != null && configuredNames.contains(conversation.name))
                .collect(Collectors.toList());
    }


    public void startGroupMentionConsumer(ConsoleIOProxy console, Consumer<MentionMessage> listener) throws IOException {
        cli.startAtMentionConsumer(console, raw -> handleGroupMentionEvent(console,raw, listener));
    }

    public void stopGroupMentionConsumer() {
        cli.stopAtMentionConsumer();
    }

    void handleGroupMentionEvent(ConsoleIOProxy console, JSONObject raw, Consumer<MentionMessage> listener) {
        String conversationId = raw.getString("openConversationId");
        if (!raw.containsKey("title") && conversationId != null && conversationNames.containsKey(conversationId)) {
            raw.put("title", conversationNames.get(conversationId));
        }
        MentionMessage message = DwsJson.message(raw);
        if (message.getMessageId() == null || message.getConversationId() == null) return;
        boolean displayed;
        List<MentionMessage> autoMarkRead;
        synchronized (this) {
            if (!markReceived(message.getMessageId())) return;
            List<MentionMessage> directMarkReadCandidates = new ArrayList<MentionMessage>();
            displayed = categorize(console, message, directMarkReadCandidates);
            autoMarkRead = filterDirectMarkReadCandidates(directMarkReadCandidates);
        }
        if (!autoMarkRead.isEmpty()) {
            markReadInBackground(console, autoMarkRead);
        }
        if (displayed && listener != null) listener.accept(message);
    }

    synchronized void acceptQueriedMessages(JSONArray items, ConsoleIOProxy console,
                                            Collection<DwsJson.UnreadConversation> unreadConversations)
            throws IOException {
        List<MentionMessage> directMarkReadCandidates = new ArrayList<MentionMessage>();
        acceptQueriedMessages(items, console, unreadConversations, directMarkReadCandidates);
        List<MentionMessage> autoMarkRead = filterDirectMarkReadCandidates(directMarkReadCandidates);
        if (CollectionUtils.isNotEmpty(autoMarkRead)) {
            markReadInBackground(console, autoMarkRead);
        }
    }

    private synchronized void acceptQueriedMessages(JSONArray items, ConsoleIOProxy console,
                                                    Collection<DwsJson.UnreadConversation> unreadConversations,
                                                    List<MentionMessage> directMarkReadCandidates)
            throws IOException {
        Map<String, DwsJson.UnreadConversation> conversationMap = unreadConversations.stream().collect(Collectors.toMap(x -> x.id, x -> x));
        List<MentionMessage> markRead = new ArrayList<>();
        for (Object item : items) {
            if (!(item instanceof JSONObject)) continue;
            JSONObject raw = (JSONObject) item;
            String messageId = DwsJson.messageId(raw);
            if (messageId == null || !markReceived(messageId)) continue;
            String conversationId = raw.getString("openConversationId");
            if (conversationId == null) conversationId = raw.getString("conversationId");
            DwsJson.UnreadConversation conversation = conversationMap.get(conversationId);
            if (conversation == null) continue;
            if (!raw.containsKey("title") && conversation.name != null) raw.put("title", conversation.name);
            if (conversation.singleChat != null) raw.put("_singleChat", conversation.singleChat);
            MentionMessage message = DwsJson.message(raw);
            //免打扰群直接标已读
            if (Objects.equals(conversation.notificationOff,1)
                    && !settingProxy.getUnreadConversationNames().contains(conversation.name)) {
                markRead.add(message);
                continue;
            }
            if (message.getConversationId() == null) continue;
            categorize(console, message, directMarkReadCandidates);
        }
        if (CollectionUtils.isNotEmpty(markRead)) {
            markReadInBackground(console,markRead);
        }
    }

    private synchronized void acceptDingMessages(ConsoleIOProxy console, JSONArray items) {
        for (Object item : items) {
            if (!(item instanceof JSONObject)) continue;
            JSONObject raw = (JSONObject) item;
            String messageId = DwsJson.dingMessageId(raw);
            if (messageId == null || !markReceived(messageId)) continue;
            MentionMessage message = DwsJson.dingMessage(raw);
            if (message.getMessageId() == null) continue;
            categorize(console, message, null);
        }
    }

    private boolean markReceived(String messageId) {
        if (acknowledged.containsKey(messageId)) return false;
        acknowledged.put(messageId, Boolean.FALSE);
        return true;
    }

    private boolean categorize(ConsoleIOProxy console, MentionMessage message,
                               List<MentionMessage> directMarkReadCandidates) {
        MessageFilterGroup ignoreGroup = message.isDing() ? null : ignoreFilter.matchingGroup(message);
        if (ignoreGroup != null) {
            message.setImportant(false);
            message.setMatchedRuleName(ignoreGroup.displayName());
            unReads.remove(message.getMessageId());
            if (ignoreGroup.directMarkRead) {
                ignores.remove(message.getMessageId());
                if (directMarkReadCandidates != null) directMarkReadCandidates.add(message);
            } else {
                ignores.put(message.getMessageId(), message);
            }
            return false;
        }
        String importantRuleName = message.isDing() ? "Ding" : importantFilter.matchingGroupName(message);
        message.setImportant(message.isDing() || importantRuleName != null);
        message.setMatchedRuleName(importantRuleName);
        ignores.remove(message.getMessageId());
        unReads.put(message.getMessageId(), message);
        if (message.isSingleChat() || message.isDing() || message.isImportant()) {
            String label = message.isDing() ? "ding" : message.isSingleChat() ? "私聊"
                    : (blank(importantRuleName) ? "重要" : importantRuleName);
            messagePushService.offer(message, label);
        }
        return true;
    }

    private List<MentionMessage> filterDirectMarkReadCandidates(List<MentionMessage> candidates) {
        if (candidates == null || candidates.isEmpty()) return Collections.emptyList();
        List<MentionMessage> eligible = new ArrayList<MentionMessage>();
        for (MentionMessage candidate : candidates) {
            if (candidate == null) continue;
            if (!hasDisplayedMessageInConversation(candidate.getConversationId())) {
                eligible.add(candidate);
            }
        }
        return eligible;
    }

    private boolean hasDisplayedMessageInConversation(String conversationId) {
        if (conversationId == null) return false;
        for (MentionMessage message : unReads.values()) {
            if (conversationId.equals(message.getConversationId())) return true;
        }
        for (MentionMessage message : ignores.values()) {
            if (conversationId.equals(message.getConversationId())) return true;
        }
        return false;
    }

    private boolean isAtMeOrAll(MentionMessage message) {
        String text = message.getText() == null ? "" : message.getText();
        if (message.isAtMeOrAll() || text.contains("@所有人")) return true;
        return MessageFilter.matchesAtNames(message, settingProxy.getAtUserNames());
    }

    public synchronized MentionMessage findMessage(String messageId) {
        if (messageId == null || messageId.trim().isEmpty()) return null;
        MentionMessage message = unReads.get(messageId);
        return message != null ? message : ignores.get(messageId);
    }

    public synchronized void dismiss(MentionMessage message) {
        acknowledged.put(message.getMessageId(), Boolean.TRUE);
        unReads.remove(message.getMessageId());
        ignores.remove(message.getMessageId());
    }

    public synchronized List<MentionMessage> dismissByIds(Collection<String> messageIds) {
        List<MentionMessage> dismissed = new ArrayList<MentionMessage>();
        if (messageIds == null || messageIds.isEmpty()) return dismissed;
        for (String messageId : messageIds) {
            MentionMessage message = findMessage(messageId);
            if (message == null) continue;
            dismiss(message);
            dismissed.add(message);
        }
        return dismissed;
    }

    public synchronized List<MentionMessage> messages(boolean unimportant) {
        Map<String, MentionMessage> source = unimportant ? ignores : unReads;
        return new ArrayList<MentionMessage>(source.values());
    }

    public synchronized List<MentionMessage> drainMessages(List<MentionMessage> source) {
        return drainMatchingMessages(source, message -> true);
    }

    public synchronized List<MentionMessage> drainViewedMessages(List<MentionMessage> source) {
        return drainMatchingMessages(source, MentionMessage::isViewed);
    }

    public synchronized List<MentionMessage> drainViewedOrRepliedMessages(List<MentionMessage> source) {
        return drainMatchingMessages(source, message -> message.isViewed() || message.isReplied());
    }

    private List<MentionMessage> drainMatchingMessages(List<MentionMessage> source, Predicate<MentionMessage> matcher) {
        List<MentionMessage> messages = new ArrayList<MentionMessage>();
        if (source == null) return messages;
        for (MentionMessage message : source) {
            if (message == null || message.isPinned()) continue;
            if (!matcher.test(message)) continue;
            messages.add(message);
            acknowledged.put(message.getMessageId(), Boolean.TRUE);
            unReads.remove(message.getMessageId());
            ignores.remove(message.getMessageId());
        }
        return messages;
    }

    public void markReadInBackground(final ConsoleIOProxy console, final List<MentionMessage> messages) {
        markReadExecutor.submit(() -> {
            Map<String, MentionMessage> latestByConversation = new LinkedHashMap<String, MentionMessage>();
            for (MentionMessage message : messages) {
                boolean alreadyRead;
                synchronized (MentionService.this) {
                    acknowledged.put(message.getMessageId(), Boolean.TRUE);
                    alreadyRead = message.isRead();
                    if (!alreadyRead) message.markRead();
                }
                if (!message.supportsBackendMarkRead() || alreadyRead) continue;
                MentionMessage existing = latestByConversation.get(message.getConversationId());
                if (existing == null || isLaterThan(message, existing)) {
                    latestByConversation.put(message.getConversationId(), message);
                }
            }
            int total = latestByConversation.size();
            int index = 0;
            for (MentionMessage message : latestByConversation.values()) {
                index++;
                try {
                    markConversationRead(console, message.getConversationId(), message.getMessageId());
                    console.info("已标记会话最新消息: " + message.getMessageId() + " [" + index + " of " + total + "]");
                } catch (Exception e) {
                    console.warning("标记消息失败: " + message.getMessageId() + " [" + index + " of " + total + "]" + " " + e.getMessage());
                }
            }
        });
    }

    void markConversationRead(ConsoleIOProxy console, String conversationId, String messageId) throws Exception {
        cli.markRead(console, conversationId, messageId);
    }

    private boolean isLaterThan(MentionMessage left, MentionMessage right) {
        Date leftTime = left.getSendTime();
        Date rightTime = right.getSendTime();
        if (leftTime == null && rightTime == null) {
            return compareString(left.getMessageId(), right.getMessageId()) > 0;
        }
        if (leftTime == null) return false;
        if (rightTime == null) return true;
        int compare = leftTime.compareTo(rightTime);
        if (compare != 0) return compare > 0;
        return compareString(left.getMessageId(), right.getMessageId()) > 0;
    }

    private int compareString(String left, String right) {
        if (left == null && right == null) return 0;
        if (left == null) return -1;
        if (right == null) return 1;
        return left.compareTo(right);
    }

    public void addEmojiInBackground(final ConsoleIOProxy console, final MentionMessage message, final String emoji,
                                     final Consumer<Exception> completed) {
        markReadExecutor.submit(() -> {
            try {
                if (!message.supportsEmoji()) throw new UnsupportedOperationException("DING消息不支持表情回应");
                cli.addEmoji(console, message.getConversationId(), message.getMessageId(), emoji);
                console.info("已添加表情回应: " + emoji + " " + message.getMessageId());
                completed.accept(null);
            } catch (Exception e) {
                completed.accept(e);
            }
        });
    }

    public void replyInBackground(final ConsoleIOProxy console, final MentionMessage message, final String text,
                                  final Consumer<Exception> completed) {
        replyInBackground(console, message, text, Collections.<File>emptyList(), Collections.<File>emptySet(), completed);
    }

    public void replyInBackground(final ConsoleIOProxy console, final MentionMessage message, final String text,
                                  final List<File> attachments, final Set<File> temporaryFiles,
                                  final Consumer<Exception> completed) {
        if (message == null) throw new IllegalArgumentException("message must not be null");
        final String trimmedText = text == null ? "" : text.trim();
        final List<File> files = attachments == null ? Collections.<File>emptyList() : new ArrayList<File>(attachments);
        if (trimmedText.isEmpty() && files.isEmpty()) {
            throw new IllegalArgumentException("text or attachments must not be empty");
        }
        final Set<File> tempFiles = temporaryFiles == null ? Collections.<File>emptySet() : new HashSet<File>(temporaryFiles);
        final List<File> imageFiles = new ArrayList<File>();
        final List<File> otherFiles = new ArrayList<File>();
        partitionAttachments(files, imageFiles, otherFiles);
        markReadExecutor.submit(() -> {
            Exception failure = null;
            try {
                if (!message.supportsReply()) throw new UnsupportedOperationException("DING消息不支持回复");
                if (!imageFiles.isEmpty()) {
                    boolean group = !message.isSingleChat();
                    String target = group ? message.getConversationId() : message.getSenderOpenDingTalkId();
                    List<String> atIds = group && !isBlank(message.getSenderOpenDingTalkId())
                            ? Collections.singletonList(message.getSenderOpenDingTalkId())
                            : Collections.<String>emptyList();
                    cli.sendMarkdown(console, group, target, atIds, trimmedText, imageFiles);
                } else if (!trimmedText.isEmpty()) {
                    cli.reply(console, message.getConversationId(), message.getMessageId(),
                            message.getSenderOpenDingTalkId(), trimmedText, message.isSingleChat());
                }
                for (File file : otherFiles) {
                    cli.sendFile(console, message.isSingleChat(), message.getConversationId(),
                            message.getSenderOpenDingTalkId(), file);
                }
                console.info("已快速回复: " + message.getMessageId()
                        + (files.isEmpty() ? "" : " (附件 " + files.size() + " 个)"));
            } catch (Exception e) {
                failure = e;
            } finally {
                deleteTemporaryFiles(tempFiles);
            }
            completed.accept(failure);
        });
    }

    public void sendTextInBackground(final ConsoleIOProxy console, final boolean group, final String target,
                                     final List<String> atOpenDingTalkIds, final String text,
                                     final Consumer<Exception> completed) {
        sendMessageInBackground(console, group, target, atOpenDingTalkIds, text,
                Collections.<File>emptyList(), Collections.<File>emptySet(), completed);
    }

    public void sendMessageInBackground(final ConsoleIOProxy console, final boolean group, final String target,
                                        final List<String> atOpenDingTalkIds, final String text,
                                        final List<File> attachments, final Set<File> temporaryFiles,
                                        final Consumer<Exception> completed) {
        if (isBlank(target)) throw new IllegalArgumentException("target must not be blank");
        final String trimmedText = text == null ? "" : text.trim();
        final List<File> files = attachments == null ? Collections.<File>emptyList() : new ArrayList<File>(attachments);
        if (trimmedText.isEmpty() && files.isEmpty()) {
            throw new IllegalArgumentException("text or attachments must not be empty");
        }
        final Set<File> tempFiles = temporaryFiles == null ? Collections.<File>emptySet() : new HashSet<File>(temporaryFiles);
        final List<File> imageFiles = new ArrayList<File>();
        final List<File> otherFiles = new ArrayList<File>();
        partitionAttachments(files, imageFiles, otherFiles);
        markReadExecutor.submit(() -> {
            Exception failure = null;
            try {
                if (!imageFiles.isEmpty()) {
                    cli.sendMarkdown(console, group, target, atOpenDingTalkIds, trimmedText, imageFiles);
                } else if (!trimmedText.isEmpty()) {
                    cli.sendText(console, group, target, atOpenDingTalkIds, trimmedText);
                }
                for (File file : otherFiles) {
                    cli.sendFile(console, !group, group ? target : null, group ? null : target, file);
                }
                console.info("已发送快捷消息: " + target
                        + (files.isEmpty() ? "" : " (附件 " + files.size() + " 个)"));
            } catch (Exception e) {
                failure = e;
            } finally {
                deleteTemporaryFiles(tempFiles);
            }
            completed.accept(failure);
        });
    }

    static boolean isImageFile(File file) {
        if (file == null) return false;
        String name = file.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg")
                || name.endsWith(".gif") || name.endsWith(".webp") || name.endsWith(".bmp");
    }

    private static void partitionAttachments(List<File> files, List<File> imageFiles, List<File> otherFiles) {
        for (File file : files) {
            if (isImageFile(file)) {
                imageFiles.add(file);
            } else {
                otherFiles.add(file);
            }
        }
    }

    private static void deleteTemporaryFiles(Set<File> tempFiles) {
        for (File temp : tempFiles) {
            if (temp != null && temp.exists()) {
                temp.delete();
            }
        }
    }

    public static final class SendMessageResult {
        public final boolean groupMode;
        public final String groupName;
        public final String conversationId;
        public final String userName;
        public final String openDingTalkId;
        public final String userId;
        public final String title;

        SendMessageResult(boolean groupMode, String groupName, String conversationId,
                          String userName, String openDingTalkId, String userId, String title) {
            this.groupMode = groupMode;
            this.groupName = groupName;
            this.conversationId = conversationId;
            this.userName = userName;
            this.openDingTalkId = openDingTalkId;
            this.userId = userId;
            this.title = title;
        }
    }

    private static final class ResolvedGroup {
        final String conversationId;
        final String name;
        final boolean fromCache;

        ResolvedGroup(String conversationId, String name, boolean fromCache) {
            this.conversationId = conversationId;
            this.name = name;
            this.fromCache = fromCache;
        }
    }

    private static final class ResolvedUser {
        final String openDingTalkId;
        final String userId;
        final String name;
        final String nick;
        final String title;
        final boolean fromCache;

        ResolvedUser(String openDingTalkId, String userId, String name, String nick, String title, boolean fromCache) {
            this.openDingTalkId = openDingTalkId;
            this.userId = userId;
            this.name = name;
            this.nick = nick;
            this.title = title;
            this.fromCache = fromCache;
        }
    }

    public void sendMessageToTargetInBackground(final ConsoleIOProxy console, final String content,
                                                final String groupName, final String userName, final String title,
                                                final Consumer<SendMessageResult> onSuccess,
                                                final Consumer<Exception> onError) {
        if (isBlank(content)) {
            throw new IllegalArgumentException("消息内容 content 不能为空");
        }
        if (isBlank(groupName) && isBlank(userName)) {
            throw new IllegalArgumentException("未指定 groupName 时，私发消息必须提供 userName");
        }
        markReadExecutor.submit(() -> {
            try {
                SendMessageResult result = sendMessageToTarget(console, content, groupName, userName, title);
                if (onSuccess != null) {
                    onSuccess.accept(result);
                }
            } catch (Exception e) {
                if (onError != null) {
                    onError.accept(e);
                }
            }
        });
    }

    public SendMessageResult sendMessageToTarget(ConsoleIOProxy console, String content,
                                               String groupName, String userName, String title) throws Exception {
        if (isBlank(content)) {
            throw new IllegalArgumentException("消息内容 content 不能为空");
        }
        String trimmedContent = content.trim();
        String trimmedGroupName = groupName == null ? "" : groupName.trim();
        String trimmedUserName = userName == null ? "" : userName.trim();
        String trimmedTitle = title == null ? "" : title.trim();
        boolean groupMode = !trimmedGroupName.isEmpty();
        if (!groupMode && trimmedUserName.isEmpty()) {
            throw new IllegalArgumentException("未指定 groupName 时，私发消息必须提供 userName");
        }
        if (cli == null) {
            throw new IllegalStateException("DwsCli 尚未初始化");
        }
        String profile = resolveCurrentProfile();
        return sendWithCacheFallback(console, profile, trimmedContent, groupMode, trimmedGroupName,
                trimmedUserName, trimmedTitle, false);
    }

    private SendMessageResult sendWithCacheFallback(ConsoleIOProxy console, String profile, String content,
                                                    boolean groupMode, String groupName, String userName,
                                                    String title, boolean forceRefresh) throws Exception {
        ResolvedGroup group = groupMode ? resolveGroup(console, profile, groupName, forceRefresh) : null;
        ResolvedUser user = !userName.isEmpty() ? resolveUser(console, profile, userName, forceRefresh) : null;
        try {
            if (groupMode) {
                List<String> atIds = Collections.emptyList();
                if (user != null) {
                    if (isBlank(user.openDingTalkId)) {
                        throw new IllegalStateException("人员 " + userName + " 缺少 openDingTalkId，无法在群内 @");
                    }
                    atIds = Collections.singletonList(user.openDingTalkId);
                }
                cli.sendText(console, true, group.conversationId, false, atIds, content, title);
                console.info("已发送群消息: " + group.name + "(" + group.conversationId + ")");
                return new SendMessageResult(true, group.name, group.conversationId,
                        user == null ? "" : user.name,
                        user == null ? "" : user.openDingTalkId,
                        user == null ? "" : user.userId,
                        title);
            }
            boolean useUserId = isBlank(user.openDingTalkId);
            String targetId = useUserId ? user.userId : user.openDingTalkId;
            cli.sendText(console, false, targetId, useUserId, Collections.emptyList(), content, title);
            console.info("已发送私聊消息: " + user.name + "(" + targetId + ")");
            return new SendMessageResult(false, "", "", user.name, user.openDingTalkId, user.userId, title);
        } catch (Exception e) {
            boolean usedCache = (group != null && group.fromCache) || (user != null && user.fromCache);
            if (!forceRefresh && usedCache) {
                if (group != null && group.fromCache) {
                    targetCache.invalidateGroup(profile, groupName, group.name);
                }
                if (user != null && user.fromCache) {
                    targetCache.invalidateUser(profile, userName, user.name);
                }
                console.warning("使用缓存目标发送失败，清理缓存并重新查询后重试: " + e.getMessage());
                return sendWithCacheFallback(console, profile, content, groupMode, groupName, userName, title, true);
            }
            throw e;
        }
    }

    private String resolveCurrentProfile() throws IOException {
        String profile = cli.getProfile();
        if (isBlank(profile)) {
            JSONObject config = settingProxy.read();
            profile = config.getString(PROFILE_CONFIG_KEY);
            if (!isBlank(profile)) {
                cli.setProfile(profile);
            }
        }
        return profile == null ? "" : profile.trim();
    }

    private ResolvedGroup resolveGroup(ConsoleIOProxy console, String profile, String groupName,
                                       boolean forceRefresh) throws Exception {
        if (!forceRefresh) {
            DwsTargetCache.CachedGroup cached = targetCache.findGroup(profile, groupName);
            if (cached != null) {
                return new ResolvedGroup(cached.conversationId,
                        isBlank(cached.name) ? groupName : cached.name, true);
            }
        }
        JSONArray items = cli.searchGroups(console, groupName);
        List<ResolvedGroup> candidates = new ArrayList<ResolvedGroup>();
        if (items != null) {
            for (int i = 0; i < items.size(); i++) {
                JSONObject item = items.getJSONObject(i);
                if (item == null) continue;
                String id = firstNonBlank(item, "openConversationId", "conversationId", "conversation_id");
                if (isBlank(id)) continue;
                String name = firstNonBlank(item, "title", "name", "groupName", "conversationName");
                candidates.add(new ResolvedGroup(id, isBlank(name) ? groupName : name, false));
            }
        }
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException("未找到匹配的群聊: " + groupName);
        }
        ResolvedGroup selected;
        if (candidates.size() == 1) {
            selected = candidates.get(0);
        } else {
            List<ResolvedGroup> exact = new ArrayList<ResolvedGroup>();
            for (ResolvedGroup candidate : candidates) {
                if (groupName.equals(candidate.name)) {
                    exact.add(candidate);
                }
            }
            if (exact.size() == 1) {
                selected = exact.get(0);
            } else {
                StringBuilder detail = new StringBuilder();
                int limit = Math.min(candidates.size(), 10);
                for (int i = 0; i < limit; i++) {
                    if (i > 0) detail.append(", ");
                    ResolvedGroup c = candidates.get(i);
                    detail.append(c.name).append("(").append(c.conversationId).append(")");
                }
                throw new IllegalArgumentException("匹配到多个群聊，请提供更精确的群聊名称: " + detail);
            }
        }
        targetCache.putGroup(profile, groupName,
                new DwsTargetCache.CachedGroup(selected.conversationId, selected.name, System.currentTimeMillis()));
        return selected;
    }

    private ResolvedUser resolveUser(ConsoleIOProxy console, String profile, String userName,
                                     boolean forceRefresh) throws Exception {
        if (!forceRefresh) {
            DwsTargetCache.CachedUser cached = targetCache.findUser(profile, userName);
            if (cached != null) {
                return new ResolvedUser(cached.openDingTalkId, cached.userId,
                        isBlank(cached.name) ? userName : cached.name, cached.nick, cached.title, true);
            }
        }
        JSONArray items = cli.searchUsers(console, userName);
        List<ResolvedUser> candidates = new ArrayList<ResolvedUser>();
        if (items != null) {
            for (int i = 0; i < items.size(); i++) {
                JSONObject item = items.getJSONObject(i);
                if (item == null) continue;
                String openDingTalkId = firstNonBlank(item, "openDingTalkId", "open_dingtalk_id");
                String userId = firstNonBlank(item, "userId", "userid", "user_id");
                if (isBlank(openDingTalkId) && isBlank(userId)) continue;
                String name = firstNonBlank(item, "name", "orgUserName", "nick");
                String nick = firstNonBlank(item, "nick");
                String title = firstNonBlank(item, "title", "position");
                candidates.add(new ResolvedUser(openDingTalkId, userId,
                        isBlank(name) ? userName : name, nick, title, false));
            }
        }
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException("未找到匹配的人员: " + userName);
        }
        ResolvedUser selected;
        if (candidates.size() == 1) {
            selected = candidates.get(0);
        } else {
            List<ResolvedUser> exact = new ArrayList<ResolvedUser>();
            for (ResolvedUser candidate : candidates) {
                if (userName.equals(candidate.name) || userName.equals(candidate.nick)) {
                    exact.add(candidate);
                }
            }
            if (exact.size() == 1) {
                selected = exact.get(0);
            } else {
                StringBuilder detail = new StringBuilder();
                int limit = Math.min(candidates.size(), 10);
                for (int i = 0; i < limit; i++) {
                    if (i > 0) detail.append(", ");
                    ResolvedUser c = candidates.get(i);
                    detail.append(c.name);
                    if (!isBlank(c.title)) {
                        detail.append("[").append(c.title).append("]");
                    }
                    String id = isBlank(c.openDingTalkId) ? c.userId : c.openDingTalkId;
                    detail.append("(").append(id).append(")");
                }
                throw new IllegalArgumentException("匹配到多个人员，请提供更精确的人员名称: " + detail);
            }
        }
        targetCache.putUser(profile, userName,
                new DwsTargetCache.CachedUser(selected.openDingTalkId, selected.userId,
                        selected.name, selected.nick, selected.title, System.currentTimeMillis()));
        return selected;
    }

    private static String firstNonBlank(JSONObject obj, String... keys) {
        for (String key : keys) {
            String value = obj.getString(key);
            if (!isBlank(value)) {
                return value.trim();
            }
        }
        return "";
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    public void downloadMedia(ConsoleIOProxy console, String resourceId, String messageId, String openConversationId,
                              File output) throws Exception {
        cli.downloadMedia(console, resourceId, messageId, openConversationId, output);
    }

    public void close() {
        settingProxy.removeConfigChangeListener(configChangeListener);
        personalAssistantService.close();
        markReadExecutor.shutdownNow();
        messagePushService.close();
        if (cli != null) cli.close();
    }

    WechatCloudFunctionClient getWechatCloudFunctionClient() {
        return wechatCloudFunctionClient;
    }

    public String resolveWechatOpenId(String code) throws Exception {
        return wechatMessagePushSender.exchangeCodeForOpenId(code);
    }

    public String resolveWechatOpenId(String appId, String secret, String code) throws Exception {
        return wechatMessagePushSender.exchangeCodeForOpenId(appId, secret, code);
    }

    private static class BoundedMentionMap<K, V> extends LinkedHashMap<K, V> {
        private final int maxSize;
        private final Consumer<V> evictionListener;

        BoundedMentionMap(int maxSize, Consumer<V> evictionListener) {
            super(16, 0.75f, false);
            this.maxSize = maxSize;
            this.evictionListener = evictionListener;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
            if (size() <= maxSize) return false;
            evictionListener.accept(eldest.getValue());
            return true;
        }
    }

    public static void main(String[] args) throws Throwable {
        MentionService mentionService = new MentionService(new MentionSettingProxy());
        ConsoleIOProxy console = ConsoleIOProxy.getInstance();
        mentionService.init(console);
        mentionService.refresh(console);
    }

}
