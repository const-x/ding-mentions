package idv.const_x.dws.mentions.assist;

import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;

import java.util.concurrent.ThreadLocalRandom;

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
    public void handle(MentionMessage message, MentionService service, IOProxy console) {
        if (message == null || service == null || console == null) {
            return;
        }
        console.waittingInput("你好! 请说口令");
        String reply = ThreadLocalRandom.current().nextBoolean()
                ? "口令正确 请继续"
                : "口令错误 滚!(开个玩笑 其实没有口令)";
        console.println(reply);
    }
}
