package idv.const_x.dws.mentions.mcp;

import com.alibaba.fastjson.JSONObject;

/**
 * 钉钉消息提醒 MCP 命令处理器接口，定义所有对外暴露的 MCP 工具能力契约。
 */
public interface IMentionHookCommandHandler {

    /**
     * 获取当前本地钉钉消息提醒客户端中的关注消息和忽略消息快照（对应工具 {@code mentionSnapshot}）。
     *
     * @return 包含 {@code focusedMessages}、{@code ignoredMessages} 及数量统计的快照结果
     */
    JSONObject snapshot();

    /**
     * 按 messageIds 从本地钉钉消息提醒列表中删除指定消息，并在后台标记已读（对应工具 {@code mentionDelete}）。
     *
     * @param request 请求参数，需包含字符串数组 {@code messageIds}
     * @return 删除结果，包含 {@code deletedCount}、{@code deletedIds} 与 {@code missingIds}
     */
    JSONObject delete(JSONObject request);

    /**
     * 通过本地钉钉消息提醒客户端回复指定的消息（对应工具 {@code mentionReply}）。
     *
     * @param request 请求参数，需包含 {@code messageId} 与回复文本 {@code text}
     * @return 回复执行结果
     */
    JSONObject reply(JSONObject request);

    /**
     * 向指定钉钉群聊或指定人员发送钉钉消息，支持纯文本与 Markdown 格式（对应工具 {@code sendMessage}）。
     *
     * @param request 请求参数，需包含必填 {@code content}，以及可选 {@code groupName}、{@code userName}、{@code title}
     * @return 发送结果，包含发送模式（{@code group} / {@code direct}）及解析后的目标信息
     */
    JSONObject sendMessage(JSONObject request);

    /**
     * 清空本地钉钉消息提醒中的指定列表，并在后台标记已读（对应工具 {@code mentionClear}）。
     *
     * @param request 请求参数，需包含 {@code list}（{@code focused} / {@code ignored} / {@code all}）
     * @return 清空结果，包含 {@code clearedCount}
     */
    JSONObject clear(JSONObject request);

    /**
     * 读取当前本地钉钉消息提醒的过滤规则、atUserName 及推送开关状态（对应工具 {@code mentionRulesGet}）。
     *
     * @return 包含 {@code importent}、{@code ignores}、{@code atUserName} 与 {@code messagePushEnabled} 的配置结果
     */
    JSONObject getRules();

    /**
     * 向本地钉钉消息提醒配置新增一条过滤规则（对应工具 {@code mentionRuleAdd}）。
     *
     * @param request 请求参数，需包含规则类型 {@code type}（{@code importent} / {@code ignores}）与规则对象 {@code rule}
     * @return 新增后的规则及规则总数
     */
    JSONObject addRule(JSONObject request);

    /**
     * 更新本地钉钉消息提醒配置中已存在的过滤规则（对应工具 {@code mentionRuleUpdate}）。
     *
     * @param request 请求参数，需包含规则类型 {@code type}、可选 {@code targetName} 与更新后的 {@code rule}
     * @return 更新后的规则及规则总数
     */
    JSONObject updateRule(JSONObject request);

    /**
     * 设置本地钉钉消息提醒的重要消息后台推送开关（对应工具 {@code mentionPushSet}）。
     *
     * @param request 请求参数，需包含布尔值 {@code enabled}
     * @return 更新后的推送开关状态
     */
    JSONObject setMessagePushEnabled(JSONObject request);
}
