package idv.const_x.dws.mentions;
import java.util.Date;

public class MentionMessage {
    public enum SourceType {
        CHAT,
        DING
    }

    private final String messageId;
    private final String conversationId;
    private final String conversationName;
    private final String senderName;
    private final String senderOpenDingTalkId;
    private final String text;
    private final Date sendTime;
    private final boolean singleChat;
    private final boolean atMeOrAll;
    private Boolean unread;
    private final SourceType sourceType;
    private boolean important;
    private String matchedRuleName;
    private boolean pinned;
    private boolean viewed;
    private boolean replied;

    public MentionMessage(String messageId, String conversationId, String conversationName,
                          String senderName, String senderOpenDingTalkId, String text, Date sendTime, boolean singleChat,
                          Boolean unread, boolean atMeOrAll) {
        this(messageId, conversationId, conversationName, senderName, senderOpenDingTalkId, text, sendTime,
                singleChat, unread, atMeOrAll, SourceType.CHAT);
    }

    public MentionMessage(String messageId, String conversationId, String conversationName,
                          String senderName, String senderOpenDingTalkId, String text, Date sendTime, boolean singleChat,
                          Boolean unread, boolean atMeOrAll, SourceType sourceType) {
        this.messageId = messageId;
        this.conversationId = conversationId;
        this.conversationName = conversationName;
        this.senderName = senderName;
        this.senderOpenDingTalkId = senderOpenDingTalkId;
        this.text = text;
        this.sendTime = sendTime;
        this.singleChat = singleChat;
        this.atMeOrAll = atMeOrAll;
        this.unread = unread;
        this.sourceType = sourceType == null ? SourceType.CHAT : sourceType;
    }

    public String getMessageId() { return messageId; }
    public String getConversationId() { return conversationId; }
    public String getConversationName() { return conversationName; }
    public String getSenderName() { return senderName; }
    public String getSenderOpenDingTalkId() { return senderOpenDingTalkId; }
    public String getText() { return text; }
    public Date getSendTime() { return sendTime; }
    public boolean isSingleChat() { return singleChat; }
    public boolean isAtMeOrAll() { return atMeOrAll; }
    public Boolean getUnread() { return unread; }
    public boolean isRead() { return Boolean.FALSE.equals(unread); }
    public void markRead() { this.unread = Boolean.FALSE; }
    public SourceType getSourceType() { return sourceType; }
    public boolean isDing() { return sourceType == SourceType.DING; }
    public boolean supportsReply() { return !isDing(); }
    public boolean supportsEmoji() { return !isDing(); }
    public boolean supportsBackendMarkRead() { return !isDing(); }
    public boolean isImportant() { return important; }
    public void setImportant(boolean important) { this.important = important; }
    public String getMatchedRuleName() { return matchedRuleName; }
    public void setMatchedRuleName(String matchedRuleName) { this.matchedRuleName = matchedRuleName; }
    public boolean isPinned() { return pinned; }
    public void setPinned(boolean pinned) { this.pinned = pinned; }
    public boolean isViewed() { return viewed; }
    public void markViewed() { this.viewed = true; }
    public boolean isReplied() { return replied; }
    public void markReplied() { this.replied = true; }
    public String getDisplayStatus() {
        StringBuilder status = new StringBuilder();
        if (pinned) status.append("已钉住");
        if (replied) {
            if (status.length() > 0) status.append("、");
            status.append("已回");
        }
        if (viewed) {
            if (status.length() > 0) status.append("、");
            status.append("已读");
        }
        return status.toString();
    }
}
