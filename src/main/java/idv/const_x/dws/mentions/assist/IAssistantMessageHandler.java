package idv.const_x.dws.mentions.assist;

import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;

/**
 * 个人助理消息处理器接口。
 */
public interface IAssistantMessageHandler {
    /**
     * 获取当前处理器的功能说明。
     */
    String getDescription();

    /**
     * 获取触发当前处理器的消息关键字。
     */
    String getKeyword();

    /**
     * 执行消息处理逻辑。
     */
    void handle(MentionMessage message, MentionService service, ConsoleIOProxy console);
}
