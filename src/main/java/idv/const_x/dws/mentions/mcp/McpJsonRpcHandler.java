package idv.const_x.dws.mentions.mcp;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;

/**
 * MCP JSON-RPC 2.0 请求处理器。
 */
public class McpJsonRpcHandler {
    public static final String DEFAULT_PROTOCOL_VERSION = "2025-03-26";
    private static final String SERVER_NAME = "ding-mentions";
    private static final String SERVER_VERSION = "1.0.0";

    private static final int ERR_PARSE = -32700;
    private static final int ERR_INVALID_REQUEST = -32600;
    private static final int ERR_METHOD_NOT_FOUND = -32601;
    private static final int ERR_INVALID_PARAMS = -32602;
    private static final int ERR_INTERNAL = -32603;

    private final McpToolRegistry toolRegistry;

    public McpJsonRpcHandler(McpToolRegistry toolRegistry) {
        if (toolRegistry == null) {
            throw new IllegalArgumentException("toolRegistry 不能为空");
        }
        this.toolRegistry = toolRegistry;
    }

    /**
     * 处理单条 JSON-RPC 请求文本；若请求为 Notification（无 id 且无需响应），返回 {@code null}。
     */
    public JSONObject handle(String rawBody) {
        if (rawBody == null || rawBody.trim().isEmpty()) {
            return errorResponse(null, ERR_INVALID_REQUEST, "请求体不能为空");
        }
        Object parsed;
        try {
            parsed = JSON.parse(rawBody);
        } catch (RuntimeException e) {
            return errorResponse(null, ERR_PARSE, "JSON 解析失败: " + e.getMessage());
        }
        if (!(parsed instanceof JSONObject)) {
            return errorResponse(null, ERR_INVALID_REQUEST, "请求必须是 JSON 对象");
        }
        JSONObject request = (JSONObject) parsed;
        Object id = request.get("id");
        boolean isNotification = !request.containsKey("id");
        String method = request.getString("method");
        if (method == null || method.trim().isEmpty()) {
            return errorResponse(id, ERR_INVALID_REQUEST, "缺少有效的 method 字段");
        }

        String normalizedMethod = method.trim();
        if (isNotification && normalizedMethod.startsWith("notifications/")) {
            return null;
        }
        if ("notifications/initialized".equals(normalizedMethod)) {
            return isNotification ? null : resultResponse(id, new JSONObject(true));
        }

        try {
            if ("initialize".equals(normalizedMethod)) {
                return resultResponse(id, handleInitialize(request.getJSONObject("params")));
            }
            if ("ping".equals(normalizedMethod)) {
                return resultResponse(id, new JSONObject(true));
            }
            if ("tools/list".equals(normalizedMethod)) {
                JSONObject result = new JSONObject(true);
                result.put("tools", toolRegistry.listToolsJson());
                return resultResponse(id, result);
            }
            if ("tools/call".equals(normalizedMethod)) {
                return handleToolCall(id, request.getJSONObject("params"));
            }
            if (isNotification) {
                return null;
            }
            return errorResponse(id, ERR_METHOD_NOT_FOUND, "不支持的方法: " + normalizedMethod);
        } catch (RuntimeException e) {
            return errorResponse(id, ERR_INTERNAL, "服务内部错误: " + e.getMessage());
        }
    }

    private JSONObject handleInitialize(JSONObject params) {
        String protocolVersion = DEFAULT_PROTOCOL_VERSION;
        if (params != null) {
            String clientVersion = params.getString("protocolVersion");
            if (clientVersion != null && !clientVersion.trim().isEmpty()) {
                protocolVersion = clientVersion.trim();
            }
        }
        JSONObject toolsCap = new JSONObject(true);
        toolsCap.put("listChanged", false);

        JSONObject capabilities = new JSONObject(true);
        capabilities.put("tools", toolsCap);

        JSONObject serverInfo = new JSONObject(true);
        serverInfo.put("name", SERVER_NAME);
        serverInfo.put("version", SERVER_VERSION);

        JSONObject result = new JSONObject(true);
        result.put("protocolVersion", protocolVersion);
        result.put("capabilities", capabilities);
        result.put("serverInfo", serverInfo);
        return result;
    }

    private JSONObject handleToolCall(Object id, JSONObject params) {
        if (params == null) {
            return errorResponse(id, ERR_INVALID_PARAMS, "tools/call 缺少 params");
        }
        String toolName = params.getString("name");
        if (toolName == null || toolName.trim().isEmpty()) {
            return errorResponse(id, ERR_INVALID_PARAMS, "tools/call 缺少 tool name");
        }
        String normalizedName = toolName.trim();
        if (!toolRegistry.hasTool(normalizedName)) {
            return errorResponse(id, ERR_INVALID_PARAMS, "未知工具: " + normalizedName);
        }
        JSONObject arguments = params.getJSONObject("arguments");
        JSONObject toolOutput = toolRegistry.callTool(normalizedName, arguments);
        boolean isError = toolOutput != null && Boolean.FALSE.equals(toolOutput.getBoolean("ok"));

        JSONObject textBlock = new JSONObject(true);
        textBlock.put("type", "text");
        textBlock.put("text", toolOutput == null ? "{}" : toolOutput.toJSONString());

        JSONArray content = new JSONArray(1);
        content.add(textBlock);

        JSONObject result = new JSONObject(true);
        result.put("content", content);
        result.put("isError", isError);
        return resultResponse(id, result);
    }

    private static JSONObject resultResponse(Object id, JSONObject result) {
        JSONObject response = new JSONObject(true);
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    private static JSONObject errorResponse(Object id, int code, String message) {
        JSONObject error = new JSONObject(true);
        error.put("code", code);
        error.put("message", message);

        JSONObject response = new JSONObject(true);
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", error);
        return response;
    }
}
