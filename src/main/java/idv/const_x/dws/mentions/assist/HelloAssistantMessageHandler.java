package idv.const_x.dws.mentions.assist;

import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;

/**
 * 打招呼消息处理器。
 */
public class HelloAssistantMessageHandler implements IAssistantMessageHandler {
    private static final String KEYWORD = "hello";
    private static final String DESCRIPTION = "打个招呼";

    @Override
    public String getDescription() {
        return DESCRIPTION;
    }

    @Override
    public String getKeyword() {
        return KEYWORD;
    }

    @Override
    public void handle(MentionMessage message, MentionService service, ConsoleIOProxy console) {
        if (message == null || service == null) {
            return;
        }
        String senderName = message.getSenderName();
        String reply = senderName == null || senderName.trim().isEmpty()
                ? "你好!"
                : "你好 " + senderName.trim() + "!";
        PersonalAssistantService.replyText(message, service, console, reply);
    }
}
