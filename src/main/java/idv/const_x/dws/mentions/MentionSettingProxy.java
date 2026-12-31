package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.dws.mentions.config.RemoteConfigConsumer;
import idv.const_x.dws.mentions.config.RemoteConfigSnapshot;
import idv.const_x.dws.mentions.mcp.MentionMcpHttpServer;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

public class MentionSettingProxy extends RemoteConfigConsumer {
    public static final String MESSAGE_PUSH_ENABLED = "messagePushEnabled";
    public static final String REMOTE_CONFIG_NAME_PREFIX = "mention-config";
    public static final String IMPORTANT_SOUND_ENABLED = "important.sound.enabled";
    public static final String BACKGROUND_HOOK_ENABLED = "backgroundHookEnabled";
    private static final String LEGACY_MESSAGE_PUSH_ENABLED = "message.push.enabled";
    private static final String LEGACY_BACKGROUND_HOOK_ENABLED = "background.hook.enabled";
    public static final String MCP_PORT_KEY = MentionMcpHttpServer.PORT_CONFIG_KEY;
    public static final String PLACE_KEY = "place";
    public static final String PERSONAL_ASSISTANT_KEY = "personalAssistant";
    public static final String PERSONAL_ASSISTANT_ENABLED_KEY = "enabled";
    public static final String PERSONAL_ASSISTANT_CONVERSATION_NAME_KEY = "conversationName";
    public static final String PERSONAL_ASSISTANT_BOT_NAME_KEY = "botName";
    public static final String PERSONAL_ASSISTANT_WEBHOOK_URL_KEY = "webhookUrl";
    public static final String PERSONAL_ASSISTANT_WEBHOOK_SECRET_KEY = "webhookSecret";


    public static final String OPEN_ID_KEY = "wechat.app.openId";
    public static final String WECHAT_APP_ID_KEY = "wechat.app.id";
    public static final String WECHAT_APP_SECRET_KEY = "wechat.app.secret";
    public static final String WECHAT_ENV_ID_KEY = "wechat.app.envId";
    public static final Set<String> REMOTE_SYNC_REQUIRED_KEYS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Arrays.asList(
                    WECHAT_APP_ID_KEY, WECHAT_APP_SECRET_KEY, WECHAT_ENV_ID_KEY, OPEN_ID_KEY
            )));

    public static final Set<String> NON_SYNC_KEYS = Collections.unmodifiableSet(
            new LinkedHashSet<String>(Collections.singletonList(PLACE_KEY)));
    private static final List<String> LEGACY_PLACE_KEYS = Arrays.asList(
            "focusX", "focusY",
            "mainWindowX", "mainWindowY", "mainWindowWidth", "mainWindowHeight",
            "configurationWindowX", "configurationWindowY", "configurationWindowWidth", "configurationWindowHeight",
            "logsWindowX", "logsWindowY", "logsWindowWidth", "logsWindowHeight"
    );

    public enum ChangeOrigin { LOCAL, REMOTE, INTERNAL }

    public interface ConfigChangeListener {
        void onConfigChange(JSONObject config, Set<String> changedKeys, ChangeOrigin origin);
    }

    private final File configFile;
    private final List<ConfigChangeListener> configChangeListeners = new CopyOnWriteArrayList<ConfigChangeListener>();
    private JSONObject config;
    private List<String> atUserNames = new ArrayList<String>();
    private List<String> unreadConversationNames = new ArrayList<String>();
    private final Map<String, List<MessageFilterGroup>> messageFilterGroups =
            new HashMap<String, List<MessageFilterGroup>>();

    public MentionSettingProxy() {
        File configDir = new File(System.getProperty("config.dir", "."), "config");
        this.configFile = new File(configDir, "dws-mentions.json");
    }

    public Integer getPollingIntervalSeconds() throws IOException {
        Integer value = read().getInteger("pollingIntervalSeconds");
        return value == null ? 60 : Math.max(1, value);
    }

    public int getLookbackMinutes() throws IOException {
        Integer value = read().getInteger("lookbackMinutes");
        return value == null ? 60 : Math.max(0, value);
    }

    public boolean isImportantSoundEnabled() throws IOException {
        return read().getBooleanValue(IMPORTANT_SOUND_ENABLED);
    }

    public boolean isBackgroundHookEnabled() throws IOException {
        return read().getBooleanValue(BACKGROUND_HOOK_ENABLED);
    }

    public int getMcpPort() throws IOException {
        Integer value = read().getInteger(MCP_PORT_KEY);
        return value == null ? MentionMcpHttpServer.DEFAULT_PORT : value;
    }

    public boolean isPersonalAssistantEnabled() throws IOException {
        JSONObject section = read().getJSONObject(PERSONAL_ASSISTANT_KEY);
        return section != null && section.getBooleanValue(PERSONAL_ASSISTANT_ENABLED_KEY);
    }

    public String getPersonalAssistantConversationName() throws IOException {
        return getPersonalAssistantValue(PERSONAL_ASSISTANT_CONVERSATION_NAME_KEY);
    }

    public String getPersonalAssistantBotName() throws IOException {
        return getPersonalAssistantValue(PERSONAL_ASSISTANT_BOT_NAME_KEY);
    }

    public String getPersonalAssistantWebhookUrl() throws IOException {
        return getPersonalAssistantValue(PERSONAL_ASSISTANT_WEBHOOK_URL_KEY);
    }

    public String getPersonalAssistantWebhookSecret() throws IOException {
        return getPersonalAssistantValue(PERSONAL_ASSISTANT_WEBHOOK_SECRET_KEY);
    }

    private String getPersonalAssistantValue(String key) throws IOException {
        JSONObject section = read().getJSONObject(PERSONAL_ASSISTANT_KEY);
        if (section == null) return "";
        String value = section.getString(key);
        return value == null ? "" : value.trim();
    }

    public synchronized List<String> getUnreadConversationNames() {
        return unreadConversationNames;
    }

    public synchronized JSONObject read() throws IOException {
        return copy(load());
    }

    public void write(JSONObject newConfig) throws IOException {
        commit(newConfig, ChangeOrigin.LOCAL);
    }

    public void writeInternal(JSONObject newConfig) throws IOException {
        commit(newConfig, ChangeOrigin.INTERNAL);
    }

    public synchronized void updateInternal(JSONObject delta) throws IOException {
        JSONObject merged;
        merged = copy(load());
        if (delta != null) {
            for (String key : delta.keySet()) {
                if (delta.get(key) == null) merged.remove(key);
                else merged.put(key, copyValue(delta.get(key)));
            }
        }
        commit(merged, ChangeOrigin.INTERNAL);
    }

    public static boolean isSyncKey(String key) {
        return key != null && !NON_SYNC_KEYS.contains(key);
    }

    public synchronized void applyRemote(JSONObject remoteConfig) throws IOException {
        JSONObject merged = copy(load());
        List<String> keysToRemove = new ArrayList<String>();
        for (String key : merged.keySet()) {
            if (isSyncKey(key) && (remoteConfig == null || !remoteConfig.containsKey(key))) {
                keysToRemove.add(key);
            }
        }
        for (String key : keysToRemove) {
            merged.remove(key);
        }
        if (remoteConfig != null) {
            for (String key : remoteConfig.keySet()) {
                if (isSyncKey(key)) {
                    merged.put(key, copyValue(remoteConfig.get(key)));
                }
            }
        }
        commit(merged, ChangeOrigin.REMOTE);
    }

    public synchronized JSONObject synchronizedSnapshot() throws IOException {
        JSONObject snapshot = new JSONObject(true);
        JSONObject current = load();
        for (String key : current.keySet()) {
            if (isSyncKey(key)) {
                snapshot.put(key, copyValue(current.get(key)));
            }
        }
        return snapshot;
    }

    public synchronized String getRemoteConfigName() throws IOException {
        return remoteConfigName(load());
    }

    public void addConfigChangeListener(ConfigChangeListener listener) {
        if (listener != null) configChangeListeners.add(listener);
    }

    public void removeConfigChangeListener(ConfigChangeListener listener) {
        configChangeListeners.remove(listener);
    }

    private void commit(JSONObject requestedConfig, ChangeOrigin origin) throws IOException {
        JSONObject before;
        JSONObject committed = requestedConfig == null ? new JSONObject(true) : copy(requestedConfig);
        migrateLegacySyncKeys(committed);
        Set<String> changedKeys;
        JSONObject delta;
        boolean remoteTargetChanged;
        synchronized (this) {
            before = copy(load());
            changedKeys = changedKeys(before, committed);
            if (changedKeys.isEmpty()) return;
            writeAtomically(committed);
            config = committed;
            refreshCaches(committed);
            delta = syncDelta(before, committed);
            remoteTargetChanged = !Objects.equals(remoteConfigName(before), remoteConfigName(committed));
        }

        JSONObject eventConfig = copy(committed);
        if (origin == ChangeOrigin.LOCAL && isBound()) {
            if (remoteTargetChanged) {
                rebindConfig(remoteConfigName(eventConfig));
            } else if (!delta.isEmpty()) {
                updateConfig(copy(delta));
            }
        }
        for (ConfigChangeListener listener : configChangeListeners) {
            try {
                listener.onConfigChange(copy(eventConfig),
                        Collections.unmodifiableSet(new HashSet<String>(changedKeys)), origin);
            } catch (RuntimeException ignored) {
                // One listener must not make an already persisted configuration look like a failed write.
            }
        }
    }

    @Override
    protected void onConfigChanged(RemoteConfigSnapshot snapshot) throws IOException {
        applyRemote(copy(snapshot.getData()));
    }

    @Override
    protected void onConfigMissing(String configName) throws IOException {
        uploadConfig(synchronizedSnapshot());
    }

    private static boolean migrateLegacySyncKeys(JSONObject target) {
        if (target == null) return false;
        boolean changed = false;
        changed |= migrateLegacyKey(target, LEGACY_MESSAGE_PUSH_ENABLED, MESSAGE_PUSH_ENABLED);
        changed |= migrateLegacyKey(target, LEGACY_BACKGROUND_HOOK_ENABLED, BACKGROUND_HOOK_ENABLED);
        changed |= migrateLegacyPlaceKeys(target);
        return changed;
    }

    private static boolean migrateLegacyPlaceKeys(JSONObject target) {
        boolean changed = false;
        JSONObject place = target.getJSONObject(PLACE_KEY);
        for (String key : LEGACY_PLACE_KEYS) {
            if (!target.containsKey(key)) continue;
            if (place == null) {
                place = new JSONObject(true);
                target.put(PLACE_KEY, place);
            }
            if (!place.containsKey(key)) {
                place.put(key, copyValue(target.get(key)));
            }
            target.remove(key);
            changed = true;
        }
        return changed;
    }

    private static boolean migrateLegacyKey(JSONObject target, String legacyKey, String currentKey) {
        if (Objects.equals(legacyKey, currentKey) || !target.containsKey(legacyKey)) return false;
        if (!target.containsKey(currentKey)) {
            target.put(currentKey, copyValue(target.get(legacyKey)));
        }
        target.remove(legacyKey);
        return true;
    }

    private static String remoteConfigName(JSONObject value) {
        if (value == null) return null;
        for (String key : REMOTE_SYNC_REQUIRED_KEYS) {
            if (blank(value.getString(key))) return null;
        }
        return REMOTE_CONFIG_NAME_PREFIX + value.getString(OPEN_ID_KEY).trim();
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private synchronized JSONObject load() throws IOException {
        if (config != null) return config;
        if (!configFile.isFile()) {
            config = new JSONObject(true);
            refreshCaches(config);
            return config;
        }
        try {
            config = JSON.parseObject(new String(
                    Files.readAllBytes(configFile.toPath()), StandardCharsets.UTF_8));
            config = config == null ? new JSONObject(true) : config;
            if (migrateLegacySyncKeys(config)) {
                writeAtomically(config);
            }
            refreshCaches(config);
            return config;
        } catch (Exception e) {
            throw new IOException("读取 dws 消息提醒配置失败: " + configFile.getAbsolutePath(), e);
        }
    }

    private void writeAtomically(JSONObject value) throws IOException {
        File parent = configFile.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("创建 dws 消息提醒配置目录失败: " + parent.getAbsolutePath());
        }
        Path directory = parent == null ? configFile.toPath().toAbsolutePath().getParent() : parent.toPath();
        Path temporary = Files.createTempFile(directory, "dws-mentions-", ".json.tmp");
        try {
            Files.write(temporary, JSON.toJSONString(value, true).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(temporary, configFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, configFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Set<String> changedKeys(JSONObject before, JSONObject after) {
        Set<String> keys = new HashSet<String>();
        keys.addAll(before.keySet());
        keys.addAll(after.keySet());
        Set<String> changed = new HashSet<String>();
        for (String key : keys) {
            if (!Objects.equals(before.get(key), after.get(key))) changed.add(key);
        }
        return changed;
    }

    private static JSONObject syncDelta(JSONObject before, JSONObject after) {
        JSONObject delta = new JSONObject(true);
        Set<String> allKeys = new LinkedHashSet<String>();
        allKeys.addAll(before.keySet());
        allKeys.addAll(after.keySet());
        for (String key : allKeys) {
            if (!isSyncKey(key)) continue;
            if (Objects.equals(before.get(key), after.get(key)) && before.containsKey(key) == after.containsKey(key)) continue;
            delta.put(key, after.containsKey(key) ? copyValue(after.get(key)) : null);
        }
        return delta;
    }

    private void refreshCaches(JSONObject value) {
        refreshAtUserNames(value);
        refreshMessageFilterGroups(value);
        refreshUnreadConversationNames(value);
    }

    public synchronized List<String> getAtUserNames() {
        return atUserNames;
    }

    public synchronized List<MessageFilterGroup> getMessageFilterGroups(String key) {
        List<MessageFilterGroup> groups = messageFilterGroups.get(key);
        return groups == null ? Collections.<MessageFilterGroup>emptyList() : groups;
    }

    private void refreshAtUserNames(JSONObject value) {
        List<String> names = new ArrayList<String>();
        Object values = value.get("atUserName");
        if (values instanceof Iterable) {
            for (Object item : (Iterable<?>) values) {
                if (item != null && !String.valueOf(item).trim().isEmpty()) names.add(String.valueOf(item));
            }
        } else if (values != null && !String.valueOf(values).trim().isEmpty()) {
            names.add(String.valueOf(values));
        }
        this.atUserNames = Collections.unmodifiableList(names);
    }

    private void refreshUnreadConversationNames(JSONObject value) {
        Object values = value.get("unreadConversationNames");
        List<String> names = new ArrayList<String>();
        if (values instanceof Iterable) {
            for (Object item : (Iterable<?>) values) {
                if (item != null && !String.valueOf(item).trim().isEmpty()) names.add(String.valueOf(item));
            }
        } else if (values != null && !String.valueOf(values).trim().isEmpty()) {
            names.add(String.valueOf(values));
        }
        this.unreadConversationNames = Collections.unmodifiableList(names);
    }

    private void refreshMessageFilterGroups(JSONObject value) {
        messageFilterGroups.clear();
        cacheMessageFilterGroups(value, "ignores");
        cacheMessageFilterGroups(value, "importent");
    }

    private void cacheMessageFilterGroups(JSONObject value, String key) {
        List<MessageFilterGroup> groups = new ArrayList<MessageFilterGroup>();
        Object values = value.get(key);
        if (values instanceof Iterable) {
            for (Object item : (Iterable<?>) values) {
                if (item instanceof JSONObject) groups.add(MessageFilterGroup.fromJson((JSONObject) item));
            }
        }
        messageFilterGroups.put(key, Collections.unmodifiableList(groups));
    }

    private static JSONObject copy(JSONObject value) {
        return value == null ? new JSONObject(true) : JSON.parseObject(value.toJSONString());
    }

    private static Object copyValue(Object value) {
        return value == null ? null : JSON.parse(JSON.toJSONString(value));
    }

    public String getConfigPath() {
        return configFile.getAbsolutePath();
    }

    File getConfigDirectory() {
        return configFile.getParentFile();
    }
}
