package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 持久化缓存已解析的钉钉群聊与人员信息，存放在 dws-mentions.json 同目录下（dws-target-cache.json）。
 */
final class DwsTargetCache {
    static final String CACHE_FILE_NAME = "dws-target-cache.json";
    private static final String DEFAULT_PROFILE = "default";

    static final class CachedGroup {
        final String conversationId;
        final String name;
        final long updatedAt;

        CachedGroup(String conversationId, String name, long updatedAt) {
            this.conversationId = conversationId;
            this.name = name;
            this.updatedAt = updatedAt;
        }
    }

    static final class CachedUser {
        final String openDingTalkId;
        final String userId;
        final String name;
        final String nick;
        final String title;
        final long updatedAt;

        CachedUser(String openDingTalkId, String userId, String name, String nick, String title, long updatedAt) {
            this.openDingTalkId = openDingTalkId;
            this.userId = userId;
            this.name = name;
            this.nick = nick;
            this.title = title;
            this.updatedAt = updatedAt;
        }
    }

    private final File cacheFile;
    private JSONObject root;

    DwsTargetCache(File configDirectory) {
        if (configDirectory == null) {
            throw new IllegalArgumentException("configDirectory 不能为空");
        }
        this.cacheFile = new File(configDirectory, CACHE_FILE_NAME);
    }

    File getCacheFile() {
        return cacheFile;
    }

    synchronized CachedGroup findGroup(String profile, String groupName) throws IOException {
        if (isBlank(groupName)) {
            return null;
        }
        JSONObject groups = section(load(), profile, "groups", false);
        if (groups == null) {
            return null;
        }
        JSONObject item = groups.getJSONObject(groupName.trim());
        if (item == null) {
            return null;
        }
        String conversationId = trimToEmpty(item.getString("conversationId"));
        if (conversationId.isEmpty()) {
            return null;
        }
        return new CachedGroup(conversationId, trimToEmpty(item.getString("name")), item.getLongValue("updatedAt"));
    }

    synchronized void putGroup(String profile, String queryName, CachedGroup group) throws IOException {
        if (group == null || isBlank(group.conversationId)) {
            throw new IllegalArgumentException("group 与 conversationId 不能为空");
        }
        JSONObject data = load();
        JSONObject groups = section(data, profile, "groups", true);
        JSONObject item = new JSONObject(true);
        item.put("conversationId", group.conversationId);
        item.put("name", trimToEmpty(group.name));
        item.put("updatedAt", group.updatedAt);
        if (!isBlank(queryName)) {
            groups.put(queryName.trim(), copy(item));
        }
        if (!isBlank(group.name) && !group.name.trim().equals(trimToEmpty(queryName))) {
            groups.put(group.name.trim(), copy(item));
        }
        writeAtomically(data);
    }

    synchronized void invalidateGroup(String profile, String... keys) throws IOException {
        JSONObject data = load();
        JSONObject groups = section(data, profile, "groups", false);
        if (groups == null || keys == null) {
            return;
        }
        boolean removed = false;
        for (String key : keys) {
            if (!isBlank(key) && groups.remove(key.trim()) != null) {
                removed = true;
            }
        }
        if (removed) {
            writeAtomically(data);
        }
    }

    synchronized CachedUser findUser(String profile, String userName) throws IOException {
        if (isBlank(userName)) {
            return null;
        }
        JSONObject users = section(load(), profile, "users", false);
        if (users == null) {
            return null;
        }
        JSONObject item = users.getJSONObject(userName.trim());
        if (item == null) {
            return null;
        }
        String openDingTalkId = trimToEmpty(item.getString("openDingTalkId"));
        String userId = trimToEmpty(item.getString("userId"));
        if (openDingTalkId.isEmpty() && userId.isEmpty()) {
            return null;
        }
        return new CachedUser(openDingTalkId, userId, trimToEmpty(item.getString("name")),
                trimToEmpty(item.getString("nick")), trimToEmpty(item.getString("title")),
                item.getLongValue("updatedAt"));
    }

    synchronized void putUser(String profile, String queryName, CachedUser user) throws IOException {
        if (user == null || (isBlank(user.openDingTalkId) && isBlank(user.userId))) {
            throw new IllegalArgumentException("user 的 openDingTalkId 或 userId 不能同时为空");
        }
        JSONObject data = load();
        JSONObject users = section(data, profile, "users", true);
        JSONObject item = new JSONObject(true);
        item.put("openDingTalkId", trimToEmpty(user.openDingTalkId));
        item.put("userId", trimToEmpty(user.userId));
        item.put("name", trimToEmpty(user.name));
        item.put("nick", trimToEmpty(user.nick));
        item.put("title", trimToEmpty(user.title));
        item.put("updatedAt", user.updatedAt);
        if (!isBlank(queryName)) {
            users.put(queryName.trim(), copy(item));
        }
        if (!isBlank(user.name) && !user.name.trim().equals(trimToEmpty(queryName))) {
            users.put(user.name.trim(), copy(item));
        }
        writeAtomically(data);
    }

    synchronized void invalidateUser(String profile, String... keys) throws IOException {
        JSONObject data = load();
        JSONObject users = section(data, profile, "users", false);
        if (users == null || keys == null) {
            return;
        }
        boolean removed = false;
        for (String key : keys) {
            if (!isBlank(key) && users.remove(key.trim()) != null) {
                removed = true;
            }
        }
        if (removed) {
            writeAtomically(data);
        }
    }

    private JSONObject load() throws IOException {
        if (root != null) {
            return root;
        }
        if (!cacheFile.isFile()) {
            root = new JSONObject(true);
            return root;
        }
        try {
            byte[] bytes = Files.readAllBytes(cacheFile.toPath());
            String text = new String(bytes, StandardCharsets.UTF_8).trim();
            JSONObject parsed = text.isEmpty() ? new JSONObject(true) : JSON.parseObject(text);
            root = parsed == null ? new JSONObject(true) : parsed;
            return root;
        } catch (Exception e) {
            throw new IOException("读取 dws 目标缓存失败: " + cacheFile.getAbsolutePath(), e);
        }
    }

    private void writeAtomically(JSONObject value) throws IOException {
        File parent = cacheFile.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("创建 dws 目标缓存目录失败: " + parent.getAbsolutePath());
        }
        Path directory = parent == null ? cacheFile.toPath().toAbsolutePath().getParent() : parent.toPath();
        Path temporary = Files.createTempFile(directory, "dws-target-cache-", ".json.tmp");
        try {
            Files.write(temporary, JSON.toJSONString(value, true).getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(temporary, cacheFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, cacheFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            this.root = value;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static JSONObject section(JSONObject data, String profile, String sectionName, boolean createIfMissing) {
        JSONObject profiles = data.getJSONObject("profiles");
        if (profiles == null) {
            if (!createIfMissing) {
                return null;
            }
            profiles = new JSONObject(true);
            data.put("profiles", profiles);
        }
        String profileKey = isBlank(profile) ? DEFAULT_PROFILE : profile.trim();
        JSONObject profileEntry = profiles.getJSONObject(profileKey);
        if (profileEntry == null) {
            if (!createIfMissing) {
                return null;
            }
            profileEntry = new JSONObject(true);
            profiles.put(profileKey, profileEntry);
        }
        JSONObject section = profileEntry.getJSONObject(sectionName);
        if (section == null) {
            if (!createIfMissing) {
                return null;
            }
            section = new JSONObject(true);
            profileEntry.put(sectionName, section);
        }
        return section;
    }

    private static JSONObject copy(JSONObject value) {
        return JSON.parseObject(value.toJSONString());
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
