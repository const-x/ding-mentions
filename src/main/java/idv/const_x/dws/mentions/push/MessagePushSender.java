package idv.const_x.dws.mentions.push;

import idv.const_x.dws.mentions.MentionMessage;

public interface MessagePushSender {
    void send(MentionMessage message, String label) throws Exception;
}
