package idv.const_x.dws.mentions.assist;

import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;
import idv.const_x.utils.StringExtUtils;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 个人助理消息处理器抽象基类。
 * 仿照 {@link idv.const_x.console.handler.AbsInputLineHandler}，提供行输入解析与基于 {@link HelpBuilder} 的帮助信息支持。
 */
public abstract class AbsAssistantMessageHandler implements IAssistantMessageHandler {
    protected HelpBuilder builder;

    public AbsAssistantMessageHandler() {
        init();
    }

    protected void init() {
        if (builder != null) {
            return;
        }
        builder = initHelpBuilder();
    }

    /**
     * 初始化当前处理器的参数与说明构建器。
     */
    public abstract HelpBuilder initHelpBuilder();

    /**
     * 处理已解析为选项和位置参数的消息输入。
     */
    protected abstract void handleLine(MentionMessage message, MentionService service, IOProxy console,
                                       Map<String, String> options, List<String> params);

    @Override
    public String getDescription() {
        init();
        return builder != null ? builder.getDesc() : "";
    }

    /**
     * 获取基于 {@link HelpBuilder} 生成的参数说明文本。
     */
    public String getHelp() {
        init();
        return builder != null ? builder.getHelp() : "";
    }

    public HelpBuilder getHelpBuilder() {
        init();
        return builder;
    }

    @Override
    public void handle(MentionMessage message, MentionService service, IOProxy console) {
        if (message == null || service == null || console == null) {
            return;
        }
        List<String> args = extractArgs(message.getText(), getKeyword());
        for (String arg : args) {
            if (isHelpArg(arg)) {
                console.println(getHelp());
                return;
            }
        }

        Map<String, String> options = new LinkedHashMap<String, String>();
        List<String> params = new ArrayList<String>();
        for (String arg : args) {
            if (isOptionToken(arg)) {
                String body = arg.substring(1);
                int sepIndex = findOptionSeparator(body);
                if (sepIndex >= 0) {
                    String key = body.substring(0, sepIndex);
                    String value = body.substring(sepIndex + 1);
                    if (StringExtUtils.isNotBlank(key)) {
                        options.put(key, value);
                    }
                } else if (StringExtUtils.isNotBlank(body)) {
                    options.put(body, null);
                }
            } else if (StringExtUtils.isNotBlank(arg)) {
                params.add(arg);
            }
        }

        handleLine(message, service, console, options, params);
    }

    protected String getParam(List<String> params, int index) {
        HelpBuilder.Param paramMeta = null;
        HelpBuilder helpBuilder = getHelpBuilder();
        if (helpBuilder != null && index >= 0 && index < helpBuilder.getParams().size()) {
            paramMeta = helpBuilder.getParams().get(index);
        }
        boolean required = isArgRequired(paramMeta);
        if (params == null || index < 0 || params.size() <= index) {
            if (required) {
                throw new IllegalArgumentException("第" + (index + 1) + "个参数 <" + paramMeta.getName() + "> 不能为空");
            }
            return null;
        }
        String value = params.get(index);
        if (StringExtUtils.isBlank(value)) {
            if (required) {
                throw new IllegalArgumentException("第" + (index + 1) + "个参数 <" + paramMeta.getName() + "> 不能为空");
            }
            return value == null ? null : value.trim();
        }
        return value.trim();
    }

    protected String getOption(Map<String, String> options, String key) {
        HelpBuilder helpBuilder = getHelpBuilder();
        HelpBuilder.Option optionMeta = helpBuilder == null ? null : helpBuilder.getOptions().get(key);
        boolean required = isArgRequired(optionMeta);
        if (options == null || !options.containsKey(key)) {
            if (required) {
                throw new IllegalArgumentException("选项 <" + optionMeta.getName() + "> 不能为空");
            }
            return null;
        }
        String value = options.get(key);
        if (StringExtUtils.isBlank(value) && isOptionValueRequired(optionMeta)) {
            throw new IllegalArgumentException("选项 <" + optionMeta.getName() + "> 值不能为空");
        }
        return value;
    }

    protected boolean hasOption(Map<String, String> options, String key) {
        return options != null && options.containsKey(key);
    }

    private static List<String> extractArgs(String rawText, String keyword) {
        if (StringExtUtils.isBlank(rawText)) {
            return Collections.emptyList();
        }
        String trimmed = rawText.trim();
        String[] parts = trimmed.split("\\s+");
        if (parts.length == 0) {
            return Collections.emptyList();
        }
        int startIndex = 0;
        while (startIndex < parts.length && parts[startIndex].startsWith("@")) {
            startIndex++;
        }
        if (StringExtUtils.isNotBlank(keyword)
                && startIndex < parts.length
                && parts[startIndex].equalsIgnoreCase(keyword.trim())) {
            startIndex++;
        }
        List<String> args = new ArrayList<String>(Math.max(0, parts.length - startIndex));
        for (int i = startIndex; i < parts.length; i++) {
            if (StringExtUtils.isNotBlank(parts[i])) {
                args.add(parts[i]);
            }
        }
        return args;
    }

    private static boolean isOptionToken(String token) {
        return token != null && (token.startsWith("-") || token.startsWith("－"));
    }

    private static int findOptionSeparator(String optionBody) {
        int enIndex = optionBody.indexOf(':');
        int zhIndex = optionBody.indexOf('：');
        if (enIndex < 0) {
            return zhIndex;
        }
        if (zhIndex < 0) {
            return enIndex;
        }
        return Math.min(enIndex, zhIndex);
    }

    private static boolean isHelpArg(String arg) {
        if (StringExtUtils.isBlank(arg)) {
            return false;
        }
        String normalized = arg.trim()
                .replace('－', '-')
                .replace('？', '?')
                .toLowerCase(Locale.ROOT);
        return "-help".equals(normalized)
                || "--help".equals(normalized)
                || "-h".equals(normalized)
                || "-?".equals(normalized);
    }

    private static boolean isArgRequired(HelpBuilder.Arg<?> arg) {
        return readBooleanField(arg, HelpBuilder.Arg.class, "required");
    }

    private static boolean isOptionValueRequired(HelpBuilder.Option option) {
        return readBooleanField(option, HelpBuilder.Option.class, "valueRequired");
    }

    private static boolean readBooleanField(Object target, Class<?> ownerClass, String fieldName) {
        if (target == null) {
            return false;
        }
        try {
            Field field = ownerClass.getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.getBoolean(target);
        } catch (Exception ignored) {
            return false;
        }
    }
}
