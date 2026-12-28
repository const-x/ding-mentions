package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class DwsJson {
    private DwsJson() { }

    public static JSONArray items(JSONObject root) {
        Object value = root.get("items");
        if (value instanceof JSONArray) return (JSONArray) value;
        value = root.get("messages");
        if (value instanceof JSONArray) return (JSONArray) value;
        value = root.get("groups");
        if (value instanceof JSONArray) return (JSONArray) value;
        value = root.get("chats");
        if (value instanceof JSONArray) return (JSONArray) value;
        value = root.get("result");
        if (value instanceof JSONArray) return (JSONArray) value;
        if (value instanceof JSONObject) return itemsFromResult((JSONObject) value);
        value = root.get("data");
        if (value instanceof JSONArray) return (JSONArray) value;
        if (value instanceof JSONObject) return items((JSONObject) value);
        return new JSONArray();
    }

    static JSONArray dingMessages(JSONObject root) {
        Object value = root.get("dingMessages");
        if (value instanceof JSONArray) return (JSONArray) value;
        value = root.get("result");
        if (value instanceof JSONObject) {
            JSONObject result = (JSONObject) value;
            Object dingMessages = result.get("dingMessages");
            if (dingMessages instanceof JSONArray) return (JSONArray) dingMessages;
        }
        return new JSONArray();
    }

    private static JSONArray itemsFromResult(JSONObject result) {
        Object messagesValue = result.get("messages");
        if (messagesValue instanceof JSONArray) return (JSONArray) messagesValue;
        Object grouped = result.get("conversationMessagesList");
        if (grouped instanceof JSONArray) {
            JSONArray messages = new JSONArray();
            for (Object groupValue : (JSONArray) grouped) {
                if (!(groupValue instanceof JSONObject)) continue;
                JSONObject group = (JSONObject) groupValue;
                Object groupMessages = group.get("messages");
                if (!(groupMessages instanceof JSONArray)) continue;
                for (Object messageValue : (JSONArray) groupMessages) {
                    if (!(messageValue instanceof JSONObject)) continue;
                    JSONObject message = (JSONObject) messageValue;
                    if (!message.containsKey("title") && group.containsKey("title")) message.put("title", group.get("title"));
                    if (!message.containsKey("openConversationId") && group.containsKey("openConversationId")) {
                        message.put("openConversationId", group.get("openConversationId"));
                    }
                    if (!message.containsKey("_singleChat") && group.containsKey("singleChat")) {
                        message.put("_singleChat", group.get("singleChat"));
                    }
                    messages.add(message);
                }
            }
            return messages;
        }
        return items(result);
    }

    static boolean hasMore(JSONObject root) {
        Object value = root.get("hasMore");
        if (value != null) return Boolean.parseBoolean(String.valueOf(value));
        JSONObject result = root.getJSONObject("result");
        return result != null && result.getBooleanValue("hasMore");
    }

    static String nextCursor(JSONObject root) {
        String cursor = root.getString("nextCursor");
        if (cursor != null) return cursor;
        JSONObject result = root.getJSONObject("result");
        return result == null ? null : result.getString("nextCursor");
    }

    static Set<String> conversationIds(JSONObject root) {
        Set<String> ids = new HashSet<String>();
        collectConversationIds(root, ids);
        return ids;
    }

    static Map<String, UnreadConversation> unreadConversations(JSONObject root) {
        Map<String, UnreadConversation> conversations = new LinkedHashMap<String, UnreadConversation>();
        collectUnreadConversations(root, conversations);
        return conversations;
    }

    private static void collectUnreadConversations(Object value, Map<String, UnreadConversation> conversations) {
        if (value instanceof JSONArray) {
            for (Object item : (JSONArray) value) collectUnreadConversations(item, conversations);
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            String id = first(object, "openConversationId", "conversationId", "conversation_id");
            if (id != null) {
                Boolean singleChat = booleanValue(object, "singleChat", "isSingleChat");
                String name = first(object, "title", "conversationName", "groupName", "name");
                UnreadConversation existing = conversations.get(id);
                if (existing != null) {
                    if (name == null) name = existing.name;
                    if (singleChat == null) singleChat = existing.singleChat;
                }
                conversations.put(id, new UnreadConversation(id, name, singleChat, object.getInteger("unreadPoint"),
                        object.getInteger("notificationOff"), object.getLong("lastMsgCreateAt")));
            }
            for (Object item : object.values()) collectUnreadConversations(item, conversations);
        }
    }

    public static final class UnreadConversation {
        public final String id;
        public final String name;
        public final Boolean singleChat;
        public final Long lastMsgCreateAt;
        Integer unreadPoint;
        Integer notificationOff;

        public UnreadConversation(String id, String name, Boolean singleChat, Integer unreadPoint, Integer notificationOff,
                                  Long lastMsgCreateAt) {
            this.id = id;
            this.name = name;
            this.singleChat = singleChat;
            this.unreadPoint = unreadPoint;
            this.notificationOff = notificationOff;
            this.lastMsgCreateAt = lastMsgCreateAt;
        }
    }

    private static void collectConversationIds(Object value, Set<String> ids) {
        if (value instanceof JSONArray) {
            for (Object item : (JSONArray) value) collectConversationIds(item, ids);
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            String id = first(object, "openConversationId", "conversationId", "conversation_id");
            if (id != null) ids.add(id);
            for (Object item : object.values()) collectConversationIds(item, ids);
        }
    }

    public static MentionMessage message(JSONObject json) {
        String id = messageId(json);
        String conversation = first(json, "openConversationId", "conversationId", "openConversationID", "conversation_id");
        String conversationName = first(json, "conversationName", "groupName", "chatName", "title");
        String sender = first(json, "senderName", "senderNick", "creatorName", "sender", "sender_name");
        String senderOpenDingTalkId = first(json, "senderOpenDingTalkId");
        String text = first(json, "content", "text", "msgContent", "message");
        text = cleanMessageText(text);
        if (text == null) text = "";
        Object time = json.get("sendTime") != null ? json.get("sendTime") : json.get("createTime");
        if (time == null) time = json.get("createdAt");
        Boolean unread = booleanValue(json, "unread", "isUnread", "read");
        if (json.containsKey("read")) unread = !json.getBooleanValue("read");
        return new MentionMessage(id, conversation, conversationName, sender, senderOpenDingTalkId, text, date(time),
                json.getBooleanValue("_singleChat") || json.getBooleanValue("singleChat"), unread,
                json.getBooleanValue("_atMe"));
    }

    static MentionMessage dingMessage(JSONObject json) {
        String id = dingMessageId(json);
        String sender = first(json, "senderNick", "senderName", "sender", "sender_name");
        String text = first(json, "dingContent", "content", "text", "message");
        if (text == null) text = "";
        Object time = json.get("sendTime");
        if (time == null) time = json.get("createTime");
        if (time == null) time = json.get("createdAt");
        return new MentionMessage(id, id, "DING", sender, null, text, date(time), false, Boolean.TRUE, false,
                MentionMessage.SourceType.DING);
    }

    private static String cleanMessageText(String text) {
        if (text == null) return null;
        return text.replaceAll("(?s)\\s*注意：如需下载使用\\s*dws\\s+chat\\s+message\\s+download-media\\s*命令\\s*下\\s*载\\s*$", "");
    }

    static JSONObject atMentionEventMessage(JSONObject event) {
        Object data = event.get("data");
        JSONObject payload;
        if (data instanceof JSONObject) {
            payload = (JSONObject) data;
        } else if (data instanceof String) {
            payload = JSON.parseObject((String) data);
        } else {
            return null;
        }
        JSONObject body = payload.getJSONObject("payload") == null ? null : payload.getJSONObject("payload").getJSONObject("body");
        if (body == null) return null;
        JSONObject message = new JSONObject(body);
        message.put("_atMe", true);
        message.put("_singleChat", false);
        if (!message.containsKey("createTime") && payload.containsKey("event_time")) {
            message.put("createTime", payload.get("event_time"));
        }
        return message;
    }

    public static String messageId(JSONObject json) {
        return first(json, "openMessageId", "openMsgId", "messageId", "msgId", "id");
    }

    static String dingMessageId(JSONObject json) {
        return first(json, "openDingId", "id", "messageId", "dingMessageId");
    }

    static String currentUserName(JSONObject root) {
        String orgUserName = findField(root, "orgUserName");
        return orgUserName == null ? findCurrentUserName(root) : orgUserName;
    }

    static String currentUserCorpId(JSONObject root) {
        String corpId = findField(root, "corpId");
        return corpId == null ? findField(root, "corp_id") : corpId;
    }

    private static String findField(Object value, String field) {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            Object candidate = object.get(field);
            if (candidate != null && !String.valueOf(candidate).trim().isEmpty()) return String.valueOf(candidate);
            for (Object nested : object.values()) {
                String found = findField(nested, field);
                if (found != null) return found;
            }
        } else if (value instanceof JSONArray) {
            for (Object nested : (JSONArray) value) {
                String found = findField(nested, field);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static String findCurrentUserName(Object value) {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            String name = first(object, "nick", "name", "flowerName");
            if (name != null) return name;
            for (Object nested : object.values()) {
                name = findCurrentUserName(nested);
                if (name != null) return name;
            }
        } else if (value instanceof JSONArray) {
            for (Object nested : (JSONArray) value) {
                String name = findCurrentUserName(nested);
                if (name != null) return name;
            }
        }
        return null;
    }

    static String boundaryCreateTime(JSONArray messages) {
        String latest = null;
        for (Object value : messages) {
            if (!(value instanceof JSONObject)) continue;
            String time = first((JSONObject) value, "createTime", "sendTime", "createdAt");
            if (time != null && (latest == null || time.compareTo(latest) > 0)) latest = time;
        }
        return latest;
    }

    static String earliestCreateTime(JSONArray messages) {
        String earliest = null;
        for (Object value : messages) {
            if (!(value instanceof JSONObject)) continue;
            String time = first((JSONObject) value, "createTime", "sendTime", "createdAt");
            if (time != null && (earliest == null || time.compareTo(earliest) < 0)) earliest = time;
        }
        return earliest;
    }

    static boolean isBeforeCreateTime(JSONObject message, String boundary) {
        String time = first(message, "createTime", "sendTime", "createdAt");
        return time != null && time.compareTo(boundary) < 0;
    }

    private static Boolean booleanValue(JSONObject json, String... names) {
        for (String name : names) if (json.containsKey(name)) return json.getBoolean(name);
        return null;
    }

    private static String first(JSONObject json, String... names) {
        for (String name : names) {
            Object value = json.get(name);
            if (value != null && !String.valueOf(value).trim().isEmpty()) return String.valueOf(value);
        }
        return null;
    }

    private static Date date(Object value) {
        if (value == null) return null;
        if (value instanceof Number) return new Date(((Number) value).longValue());
        String text = String.valueOf(value);
        String[] patterns = {"yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd HH:mm:ss"};
        for (String pattern : patterns) {
            try { return new SimpleDateFormat(pattern).parse(text); } catch (ParseException ignored) { }
        }
        return null;
    }
}
