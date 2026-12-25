package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class MessageFilterGroup {
    static final String AT_CONDITION_OR = "OR";
    static final String AT_CONDITION_AND = "AND";
    static final String CONDITION_OR = AT_CONDITION_OR;
    static final String CONDITION_AND = AT_CONDITION_AND;

    final String name;

    final String atConditionRelation;
    final Boolean atMe;
    final Boolean singleChat;
    final Boolean atAll;

    final String includeConditionRelation;
    final List<String> includeKeywords;
    final List<String> senderNames;
    final List<String> conversationNames;
    final String excludeConditionRelation;
    final List<String> excludeKeywords;
    final List<String> excludeSenderNames;
    final List<String> excludeConversationNames;
    final boolean directMarkRead;

    MessageFilterGroup(String name, Boolean atMe, Boolean singleChat, Boolean atAll,
                       List<String> includeKeywords, List<String> senderNames,
                       List<String> conversationNames, List<String> excludeKeywords, List<String> excludeSenderNames,
                       List<String> excludeConversationNames) {
        this(name, AT_CONDITION_OR, atMe, singleChat, atAll, includeKeywords, senderNames, conversationNames,
                excludeKeywords, excludeSenderNames, excludeConversationNames, false);
    }

    MessageFilterGroup(String name, String atConditionRelation, Boolean atMe, Boolean singleChat, Boolean atAll,
                       List<String> includeKeywords, List<String> senderNames,
                       List<String> conversationNames, List<String> excludeKeywords, List<String> excludeSenderNames,
                       List<String> excludeConversationNames) {
        this(name, atConditionRelation, atMe, singleChat, atAll, includeKeywords, senderNames, conversationNames,
                excludeKeywords, excludeSenderNames, excludeConversationNames, false);
    }

    MessageFilterGroup(String name, String atConditionRelation, Boolean atMe, Boolean singleChat, Boolean atAll,
                       List<String> includeKeywords, List<String> senderNames,
                       List<String> conversationNames, List<String> excludeKeywords, List<String> excludeSenderNames,
                       List<String> excludeConversationNames, boolean directMarkRead) {
        this(name, atConditionRelation, atMe, singleChat, atAll, CONDITION_AND, includeKeywords, senderNames,
                conversationNames, CONDITION_OR, excludeKeywords, excludeSenderNames, excludeConversationNames,
                directMarkRead);
    }

    MessageFilterGroup(String name, String atConditionRelation, Boolean atMe, Boolean singleChat, Boolean atAll,
                       String includeConditionRelation, List<String> includeKeywords, List<String> senderNames,
                       List<String> conversationNames, String excludeConditionRelation, List<String> excludeKeywords,
                       List<String> excludeSenderNames, List<String> excludeConversationNames,
                       boolean directMarkRead) {
        this.name = name == null ? "" : name.trim();
        this.atConditionRelation = normalizeRelation(atConditionRelation, AT_CONDITION_OR);
        this.atMe = atMe;
        this.singleChat = singleChat;
        this.atAll = atAll;
        this.includeConditionRelation = normalizeRelation(includeConditionRelation, CONDITION_AND);
        this.includeKeywords = immutable(includeKeywords);
        this.senderNames = immutable(senderNames);
        this.conversationNames = immutable(conversationNames);
        this.excludeConditionRelation = normalizeRelation(excludeConditionRelation, CONDITION_OR);
        this.excludeKeywords = immutable(excludeKeywords);
        this.excludeSenderNames = immutable(excludeSenderNames);
        this.excludeConversationNames = immutable(excludeConversationNames);
        this.directMarkRead = directMarkRead;
    }

    static MessageFilterGroup empty(String name) {
        return new MessageFilterGroup(name, null, null, null, Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList());
    }

    public static MessageFilterGroup fromJson(JSONObject json) {
        if (json == null) return empty("");
        String atConditionRelation = json.getString("atConditionRelation");
        Boolean atMe = json.getBoolean("atMe");
        Boolean singleChat = json.getBoolean("singleChat");
        Boolean atAll = json.getBoolean("atAll");
        Boolean legacy = json.getBoolean("atMeOrAll");
        if (legacy != null && atMe == null && singleChat == null && atAll == null) {
            atMe = legacy;
            singleChat = legacy;
            atAll = legacy;
        }
        return new MessageFilterGroup(json.getString("name"), atConditionRelation, atMe, singleChat, atAll,
                json.getString("includeConditionRelation"),
                strings(json.getJSONArray("includeKeywords")), strings(json.getJSONArray("senderNames")),
                strings(json.getJSONArray("conversationNames")),
                json.getString("excludeConditionRelation"),
                strings(json.getJSONArray("excludeKeywords")),
                strings(json.getJSONArray("excludeSenderNames")), strings(json.getJSONArray("excludeConversationNames")),
                json.getBooleanValue("directMarkRead"));
    }

    public JSONObject toJson() {
        JSONObject json = new JSONObject(true);
        json.put("name", name);
        json.put("atConditionRelation", atConditionRelation);
        if (atMe != null) json.put("atMe", atMe);
        if (singleChat != null) json.put("singleChat", singleChat);
        if (atAll != null) json.put("atAll", atAll);
        if (directMarkRead) json.put("directMarkRead", true);
        json.put("includeConditionRelation", includeConditionRelation);
        json.put("includeKeywords", array(includeKeywords));
        json.put("senderNames", array(senderNames));
        json.put("conversationNames", array(conversationNames));
        json.put("excludeConditionRelation", excludeConditionRelation);
        json.put("excludeKeywords", array(excludeKeywords));
        json.put("excludeSenderNames", array(excludeSenderNames));
        json.put("excludeConversationNames", array(excludeConversationNames));
        return json;
    }

    boolean hasRules() {
        return atMe != null || singleChat != null || atAll != null || !includeKeywords.isEmpty() || !senderNames.isEmpty() || !conversationNames.isEmpty()
                || !excludeKeywords.isEmpty() || !excludeSenderNames.isEmpty() || !excludeConversationNames.isEmpty();
    }

    boolean hasIncludeRules() {
        return atMe != null || singleChat != null || atAll != null || !includeKeywords.isEmpty() || !senderNames.isEmpty() || !conversationNames.isEmpty();
    }

    String displayName() {
        return name.isEmpty() ? "未命名规则" : name;
    }

    private static String normalizeRelation(String relation, String defaultRelation) {
        if (AT_CONDITION_AND.equalsIgnoreCase(relation) || "且".equals(relation)) return AT_CONDITION_AND;
        if (AT_CONDITION_OR.equalsIgnoreCase(relation) || "或".equals(relation)) return AT_CONDITION_OR;
        return defaultRelation;
    }

    private static List<String> immutable(List<String> values) {
        List<String> result = new ArrayList<String>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) result.add(value.trim());
            }
        }
        return Collections.unmodifiableList(result);
    }

    private static List<String> strings(JSONArray array) {
        List<String> values = new ArrayList<String>();
        if (array == null) return values;
        for (Object item : array) {
            if (item != null && !String.valueOf(item).trim().isEmpty()) values.add(String.valueOf(item).trim());
        }
        return values;
    }

    private static JSONArray array(List<String> values) {
        JSONArray array = new JSONArray();
        for (String value : values) array.add(value);
        return array;
    }
}
