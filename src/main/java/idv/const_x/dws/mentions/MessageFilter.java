package idv.const_x.dws.mentions;

import java.util.List;
import java.util.Locale;

final class MessageFilter {
    private final MentionSettingProxy settingProxy;
    private final String groupsKey;

    MessageFilter(MentionSettingProxy settingProxy, String groupsKey) {
        this.settingProxy = settingProxy;
        this.groupsKey = groupsKey;
    }

    boolean matches(MentionMessage message) {
        return matchingGroup(message) != null;
    }

    MessageFilterGroup matchingGroup(MentionMessage message) {
        for (MessageFilterGroup group : settingProxy.getMessageFilterGroups(groupsKey)) {
            if (matches(message, group)) return group;
        }
        return null;
    }

    String matchingGroupName(MentionMessage message) {
        MessageFilterGroup group = matchingGroup(message);
        return group == null ? null : group.displayName();
    }

    private boolean matches(MentionMessage message, MessageFilterGroup group) {
        if (!group.hasIncludeRules()) return false;

        String conversation = value(message.getConversationName());
        String text = value(message.getText());
        String sender = value(message.getSenderName());

        if (hasMentionCondition(group) && !matchesAtMeCondition(message, group)) return false;
        if (!matchesIncludeConditions(text, sender, conversation, group)) return false;
        if (matchesExcludeConditions(text, sender, conversation, group)) return false;
        return true;
    }

    boolean hasRules() {
        for (MessageFilterGroup group : settingProxy.getMessageFilterGroups(groupsKey)) {
            if (group.hasRules()) return true;
        }
        return false;
    }

    static boolean matchesAtNames(MentionMessage message, List<String> atNames) {
        if (atNames.isEmpty()) return false;
        String text = value(message.getText());
        for (String name : atNames) if (text.contains("@" + name)) return true;
        return false;
    }

    private boolean hasMentionCondition(MessageFilterGroup group) {
        return group.atMe != null || group.singleChat != null || group.atAll != null;
    }

    private boolean matchesAtMeCondition(MentionMessage message, MessageFilterGroup group) {
        boolean matched = MessageFilterGroup.AT_CONDITION_AND.equals(group.atConditionRelation);
        if (group.atMe != null) {
            boolean condition = group.atMe.booleanValue() == isAtMe(message);
            matched = combineCondition(matched, condition, group);
        }
        if (group.singleChat != null) {
            boolean condition = group.singleChat.booleanValue() == message.isSingleChat();
            matched = combineCondition(matched, condition, group);
        }
        if (group.atAll != null) {
            boolean condition = group.atAll.booleanValue() == isAtAll(message);
            matched = combineCondition(matched, condition, group);
        }
        return matched;
    }

    private boolean combineCondition(boolean matched, boolean condition, MessageFilterGroup group) {
        if (MessageFilterGroup.AT_CONDITION_AND.equals(group.atConditionRelation)) return matched && condition;
        return matched || condition;
    }

    private boolean matchesIncludeConditions(String text, String sender, String conversation, MessageFilterGroup group) {
        return matchesConditionGroup(text, group.includeKeywords, sender, group.senderNames,
                conversation, group.conversationNames, group.includeConditionRelation, true);
    }

    private boolean matchesExcludeConditions(String text, String sender, String conversation, MessageFilterGroup group) {
        return matchesConditionGroup(text, group.excludeKeywords, sender, group.excludeSenderNames,
                conversation, group.excludeConversationNames, group.excludeConditionRelation, false);
    }

    private boolean matchesConditionGroup(String text, List<String> keywords,
                                          String sender, List<String> senders,
                                          String conversation, List<String> conversations,
                                          String relation, boolean emptyResult) {
        boolean hasCondition = !keywords.isEmpty() || !senders.isEmpty() || !conversations.isEmpty();
        if (!hasCondition) return emptyResult;
        boolean requireAll = MessageFilterGroup.CONDITION_AND.equals(relation);
        boolean matched = requireAll;
        if (!keywords.isEmpty()) {
            matched = combineRelation(matched, containsAny(text, keywords), requireAll);
        }
        if (!senders.isEmpty()) {
            matched = combineRelation(matched, containsAny(sender, senders), requireAll);
        }
        if (!conversations.isEmpty()) {
            matched = combineRelation(matched, containsAny(conversation, conversations), requireAll);
        }
        return matched;
    }

    private boolean combineRelation(boolean current, boolean condition, boolean requireAll) {
        return requireAll ? (current && condition) : (current || condition);
    }

    private boolean isAtMe(MentionMessage message) {
        return message.isAtMeOrAll() || matchesAtNames(message, settingProxy.getAtUserNames());
    }

    private boolean isAtAll(MentionMessage message) {
        return value(message.getText()).contains("@所有人");
    }

    private static boolean containsAny(String text, List<String> values) {
        for (String value : values) if (lower(text).contains(lower(value))) return true;
        return false;
    }

    private static String value(String value) { return value == null ? "" : value; }
    private static String lower(String value) { return value.toLowerCase(Locale.ROOT); }
}
