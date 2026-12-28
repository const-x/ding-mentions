package idv.const_x.dws.mentions.mcp;

import com.alibaba.fastjson.JSONObject;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.MentionService;
import idv.const_x.dws.mentions.MentionSettingProxy;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 进程内 MCP Streamable HTTP 服务端（默认监听 127.0.0.1:8003，端点 /mcp）。
 */
public class MentionMcpHttpServer implements Closeable {
    public static final int DEFAULT_PORT = 8003;
    public static final String PORT_PROPERTY = "mention.mcp.port";
    public static final String PORT_CONFIG_KEY = "mcpPort";
    public static final String MCP_PATH = "/mcp";
    public static final String HEALTH_PATH = "/health";
    private static final String SESSION_HEADER = "Mcp-Session-Id";

    private final MentionSettingProxy settingProxy;
    private final ConsoleIOProxy console;
    private final McpJsonRpcHandler rpcHandler;
    private final Integer fixedPort;
    private volatile boolean running;
    private HttpServer httpServer;
    private ExecutorService executor;

    public MentionMcpHttpServer(MentionService service, MentionSettingProxy settingProxy,
                                ConsoleIOProxy console, Runnable onMessagesChanged,
                                Runnable onConfigChanged) {
        this(service, settingProxy, console, null, onMessagesChanged, onConfigChanged);
    }

    MentionMcpHttpServer(MentionService service, MentionSettingProxy settingProxy,
                         ConsoleIOProxy console, Integer fixedPort,
                         Runnable onMessagesChanged, Runnable onConfigChanged) {
        if (service == null) {
            throw new IllegalArgumentException("service 不能为空");
        }
        this.settingProxy = settingProxy;
        this.console = console == null ? ConsoleIOProxy.getInstance() : console;
        this.fixedPort = fixedPort;
        IMentionHookCommandHandler commandHandler = new MentionHookCommandHandler(
                service, settingProxy, this.console, onMessagesChanged, onConfigChanged);
        this.rpcHandler = new McpJsonRpcHandler(new McpToolRegistry(commandHandler));
    }

    public static int resolvePort(MentionSettingProxy settingProxy) {
        String prop = System.getProperty(PORT_PROPERTY);
        if (prop != null && !prop.trim().isEmpty()) {
            try {
                return Integer.parseInt(prop.trim());
            } catch (NumberFormatException ignored) {
                return DEFAULT_PORT;
            }
        }
        if (settingProxy != null) {
            try {
                Integer configured = settingProxy.read().getInteger(PORT_CONFIG_KEY);
                if (configured != null) {
                    return configured;
                }
            } catch (IOException ignored) {
                return DEFAULT_PORT;
            }
        }
        return DEFAULT_PORT;
    }

    public synchronized void start() {
        if (running) {
            return;
        }
        int targetPort = fixedPort != null ? fixedPort : resolvePort(settingProxy);
        if (targetPort < 0) {
            console.info("MCP HTTP 服务已禁用 (port=" + targetPort + ")");
            return;
        }
        try {
            httpServer = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), targetPort), 16);
        } catch (IOException e) {
            console.warning("启动 MCP HTTP 服务失败 (127.0.0.1:" + targetPort + "): " + e.getMessage());
            return;
        }
        executor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "mention-mcp-http");
            thread.setDaemon(true);
            return thread;
        });
        httpServer.setExecutor(executor);
        httpServer.createContext(MCP_PATH, this::handleMcpExchange);
        httpServer.createContext(HEALTH_PATH, this::handleHealthExchange);
        httpServer.start();
        running = true;
        console.info("MCP HTTP 服务已启动: http://127.0.0.1:" + getPort() + MCP_PATH);
    }

    public synchronized void restartIfRunning() {
        if (!running) {
            return;
        }
        int currentPort = getPort();
        int desiredPort = fixedPort != null ? fixedPort : resolvePort(settingProxy);
        if (currentPort == desiredPort) {
            return;
        }
        close();
        start();
    }

    public synchronized boolean isRunning() {
        return running;
    }

    public synchronized int getPort() {
        return httpServer == null ? -1 : httpServer.getAddress().getPort();
    }

    private void handleMcpExchange(HttpExchange exchange) throws IOException {
        try {
            String method = exchange.getRequestMethod();
            if ("OPTIONS".equalsIgnoreCase(method)) {
                addCorsHeaders(exchange.getResponseHeaders());
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            if ("DELETE".equalsIgnoreCase(method)) {
                addCorsHeaders(exchange.getResponseHeaders());
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            if ("GET".equalsIgnoreCase(method)) {
                writeJson(exchange, 405, errorPayload("当前 MCP 服务仅支持 POST Streamable HTTP 请求"));
                return;
            }
            if (!"POST".equalsIgnoreCase(method)) {
                writeJson(exchange, 405, errorPayload("不支持的 HTTP 方法: " + method));
                return;
            }

            String requestBody = readUtf8(exchange.getRequestBody());
            JSONObject response = rpcHandler.handle(requestBody);
            Headers responseHeaders = exchange.getResponseHeaders();
            addCorsHeaders(responseHeaders);
            String sessionId = exchange.getRequestHeaders().getFirst(SESSION_HEADER);
            if (sessionId == null || sessionId.trim().isEmpty()) {
                sessionId = UUID.randomUUID().toString();
            }
            responseHeaders.set(SESSION_HEADER, sessionId);

            if (response == null) {
                exchange.sendResponseHeaders(202, -1);
                return;
            }
            writeJson(exchange, 200, response.toJSONString());
        } finally {
            exchange.close();
        }
    }

    private void handleHealthExchange(HttpExchange exchange) throws IOException {
        try {
            JSONObject health = new JSONObject(true);
            health.put("ok", true);
            health.put("port", getPort());
            health.put("endpoint", MCP_PATH);
            writeJson(exchange, 200, health.toJSONString());
        } finally {
            exchange.close();
        }
    }

    private static void addCorsHeaders(Headers headers) {
        headers.set("Access-Control-Allow-Origin", "*");
        headers.set("Access-Control-Allow-Methods", "POST, GET, DELETE, OPTIONS");
        headers.set("Access-Control-Allow-Headers", "Content-Type, Accept, Mcp-Session-Id, MCP-Protocol-Version");
        headers.set("Access-Control-Expose-Headers", SESSION_HEADER);
    }

    private static void writeJson(HttpExchange exchange, int statusCode, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String readUtf8(InputStream input) throws IOException {
        if (input == null) {
            return "";
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        while ((read = input.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String errorPayload(String message) {
        JSONObject error = new JSONObject(true);
        error.put("ok", false);
        error.put("error", message);
        return error.toJSONString();
    }

    @Override
    public synchronized void close() {
        running = false;
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }
}
