package idv.const_x.dws.mentions.assist;

import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;
import idv.const_x.utils.StringExtUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import java.util.concurrent.ThreadLocalRandom;

/**
 * 打招呼消息处理器。
 */
public class HelloAssistantMessageHandler extends AbsAssistantMessageHandler {
    private static final String KEYWORD = "hello";
    private static final String DESCRIPTION = "打个招呼";

    @Override
    public String getKeyword() {
        return KEYWORD;
    }

    @Override
    public HelpBuilder initHelpBuilder() {
        return new HelpBuilder(getKeyword(), DESCRIPTION)
                .appendParamDesc("passcode", "口令", false)
                .build();
    }

    @Override
    protected void handleLine(MentionMessage message, MentionService service, IOProxy console,
                              Map<String, String> options, List<String> params) {
        String passcode = getParam(params, 0);
        if (StringExtUtils.isBlank(passcode)) {
            console.waittingInput("你好! 请说口令");
        }
        String reply = ThreadLocalRandom.current().nextBoolean()
                ? "口令正确 请继续"
                : "口令错误 滚!(开个玩笑 其实没有口令)";
        console.println(reply);
    }
}
