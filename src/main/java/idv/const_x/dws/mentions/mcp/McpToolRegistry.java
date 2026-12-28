package idv.const_x.dws.mentions.mcp;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP 工具注册表，维护工具描述、JSON Schema 以及对应的命令执行逻辑。
 */
public class McpToolRegistry {
    @FunctionalInterface
    public interface ToolExecutor {
        JSONObject execute(JSONObject arguments);
    }

    private static final class ToolEntry {
        private final JSONObject schemaDefinition;
        private final ToolExecutor executor;

        private ToolEntry(JSONObject schemaDefinition, ToolExecutor executor) {
            this.schemaDefinition = schemaDefinition;
            this.executor = executor;
        }
    }

    private final Map<String, ToolEntry> tools;

    public McpToolRegistry(IMentionHookCommandHandler handler) {
        if (handler == null) {
            throw new IllegalArgumentException("handler 不能为空");
        }
        Map<String, ToolEntry> map = new LinkedHashMap<String, ToolEntry>();
        register(map,
                "mentionSnapshot",
                "获取当前本地钉钉消息提醒客户端中的关注消息和忽略消息快照。",
                emptyObjectSchema(),
                args -> handler.snapshot());

        register(map,
                "mentionDelete",
                "按 messageIds 从本地钉钉消息提醒列表中删除指定消息，并在后台标记已读。",
                deleteSchema(),
                handler::delete);

        register(map,
                "mentionReply",
                "通过本地钉钉消息提醒客户端回复指定的消息。",
                replySchema(),
                handler::reply);

        register(map,
                "sendMessage",
                "向指定钉钉群聊或指定人员发送钉钉消息（支持纯文本与 Markdown 格式）；未指定群聊时私发给指定人员",
                sendMessageSchema(),
                handler::sendMessage);

        register(map,
                "mentionClear",
                "清空本地钉钉消息提醒中的指定列表（focused / ignored / all），并在后台标记已读。",
                clearSchema(),
                handler::clear);

        register(map,
                "mentionRulesGet",
                "读取当前本地钉钉消息提醒的过滤规则（importent、ignores）、atUserName 及推送开关状态。",
                emptyObjectSchema(),
                args -> handler.getRules());

        register(map,
                "mentionRuleAdd",
                "向本地钉钉消息提醒配置新增一条过滤规则（importent 或 ignores）。",
                addRuleSchema(),
                handler::addRule);

        register(map,
                "mentionRuleUpdate",
                "更新本地钉钉消息提醒配置中已存在的过滤规则（按 targetName 或 rule.name 定位）。",
                updateRuleSchema(),
                handler::updateRule);

        register(map,
                "mentionPushSet",
                "设置本地钉钉消息提醒的重要消息后台推送开关（message.push.enabled）。",
                pushSetSchema(),
                handler::setMessagePushEnabled);

        this.tools = Collections.unmodifiableMap(map);
    }

    public JSONArray listToolsJson() {
        JSONArray array = new JSONArray(tools.size());
        for (ToolEntry entry : tools.values()) {
            array.add(entry.schemaDefinition);
        }
        return array;
    }

    public boolean hasTool(String name) {
        return name != null && tools.containsKey(name);
    }

    public JSONObject callTool(String name, JSONObject arguments) {
        if (name == null || !tools.containsKey(name)) {
            throw new IllegalArgumentException("未知的 MCP 工具: " + name);
        }
        JSONObject safeArgs = arguments == null ? new JSONObject() : arguments;
        return tools.get(name).executor.execute(safeArgs);
    }

    private static void register(Map<String, ToolEntry> map, String name, String description,
                                 JSONObject inputSchema, ToolExecutor executor) {
        JSONObject def = new JSONObject(true);
        def.put("name", name);
        def.put("description", description);
        def.put("inputSchema", inputSchema);
        map.put(name, new ToolEntry(def, executor));
    }

    private static JSONObject emptyObjectSchema() {
        JSONObject schema = new JSONObject(true);
        schema.put("type", "object");
        schema.put("properties", new JSONObject(true));
        schema.put("additionalProperties", false);
        return schema;
    }

    private static JSONObject deleteSchema() {
        JSONObject properties = new JSONObject(true);
        properties.put("messageIds", stringArrayProperty("需要删除/忽略的消息 ID 列表"));

        JSONObject schema = new JSONObject(true);
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", arrayOf("messageIds"));
        return schema;
    }

    private static JSONObject replySchema() {
        JSONObject properties = new JSONObject(true);
        properties.put("messageId", stringProperty("要回复的消息 ID"));
        properties.put("text", stringProperty("回复文本内容"));

        JSONObject schema = new JSONObject(true);
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", arrayOf("messageId", "text"));
        return schema;
    }

    private static JSONObject sendMessageSchema() {
        JSONObject properties = new JSONObject(true);
        properties.put("content", stringProperty("消息内容，必填。支持纯文本与 Markdown 格式（如标题、列表、加粗、链接及 ![图片标题](https://...) 公网图片图文混排）"));
        properties.put("groupName", stringProperty("可选，群聊名称；为空时表示私发给指定人员"));
        properties.put("userName", stringProperty("人员名称；私发时必填，群发时传入则会在群内 @该人员"));
        properties.put("title", stringProperty("可选，消息标题（显示在消息列表及 Markdown 卡片摘要）"));

        JSONObject schema = new JSONObject(true);
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", arrayOf("content"));
        return schema;
    }

    private static JSONObject clearSchema() {
        JSONObject listProp = stringProperty("要清空的列表类型：focused、ignored 或 all");
        listProp.put("enum", arrayOf("focused", "ignored", "all"));

        JSONObject properties = new JSONObject(true);
        properties.put("list", listProp);

        JSONObject schema = new JSONObject(true);
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", arrayOf("list"));
        return schema;
    }

    private static JSONObject addRuleSchema() {
        JSONObject typeProp = stringProperty("规则类型：importent 或 ignores");
        typeProp.put("enum", arrayOf("importent", "ignores"));

        JSONObject properties = new JSONObject(true);
        properties.put("type", typeProp);
        properties.put("rule", ruleObjectProperty("规则定义对象，必须包含非空 name 字段"));

        JSONObject schema = new JSONObject(true);
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", arrayOf("type", "rule"));
        return schema;
    }

    private static JSONObject updateRuleSchema() {
        JSONObject typeProp = stringProperty("规则类型：importent 或 ignores");
        typeProp.put("enum", arrayOf("importent", "ignores"));

        JSONObject properties = new JSONObject(true);
        properties.put("type", typeProp);
        properties.put("targetName", stringProperty("待更新的现有规则名称（不传则使用 rule.name）"));
        properties.put("rule", ruleObjectProperty("更新后的完整规则对象"));

        JSONObject schema = new JSONObject(true);
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", arrayOf("type", "rule"));
        return schema;
    }

    private static JSONObject pushSetSchema() {
        JSONObject enabledProp = new JSONObject(true);
        enabledProp.put("type", "boolean");
        enabledProp.put("description", "是否开启重要消息后台推送");

        JSONObject properties = new JSONObject(true);
        properties.put("enabled", enabledProp);

        JSONObject schema = new JSONObject(true);
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", arrayOf("enabled"));
        return schema;
    }

    private static JSONObject ruleObjectProperty(String description) {
        JSONObject props = new JSONObject(true);
        props.put("name", stringProperty("规则名称"));
        props.put("atMe", booleanProperty("是否仅匹配 @我 的消息"));
        props.put("singleChat", booleanProperty("是否匹配单聊消息"));
        props.put("atAll", booleanProperty("是否匹配 @所有人 的消息"));
        props.put("directMarkRead", booleanProperty("命中规则时是否直接标记已读并过滤"));
        props.put("includeKeywords", stringArrayProperty("包含关键词列表"));
        props.put("excludeKeywords", stringArrayProperty("排除关键词列表"));
        props.put("senderNames", stringArrayProperty("发送人名称列表"));
        props.put("excludeSenderNames", stringArrayProperty("排除发送人名称列表"));
        props.put("conversationNames", stringArrayProperty("会话名称列表"));
        props.put("excludeConversationNames", stringArrayProperty("排除会话名称列表"));

        JSONObject rule = new JSONObject(true);
        rule.put("type", "object");
        rule.put("description", description);
        rule.put("properties", props);
        return rule;
    }

    private static JSONObject stringProperty(String description) {
        JSONObject prop = new JSONObject(true);
        prop.put("type", "string");
        prop.put("description", description);
        return prop;
    }

    private static JSONObject booleanProperty(String description) {
        JSONObject prop = new JSONObject(true);
        prop.put("type", "boolean");
        prop.put("description", description);
        return prop;
    }

    private static JSONObject stringArrayProperty(String description) {
        JSONObject items = new JSONObject(true);
        items.put("type", "string");
        JSONObject prop = new JSONObject(true);
        prop.put("type", "array");
        prop.put("description", description);
        prop.put("items", items);
        return prop;
    }

    private static JSONArray arrayOf(String... values) {
        JSONArray array = new JSONArray(values.length);
        Collections.addAll(array, values);
        return array;
    }
}
