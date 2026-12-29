package idv.const_x.dws.mentions.mcp;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.MentionService;
import idv.const_x.dws.mentions.MentionSettingProxy;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class MentionMcpHttpServerTest {
    private File tempDir;
    private String previousConfigDir;
    private String previousMcpPort;

    @Before
    public void setUp() throws IOException {
        tempDir = Files.createTempDirectory("mention-mcp-test").toFile();
        previousConfigDir = System.getProperty("config.dir");
        previousMcpPort = System.getProperty(MentionMcpHttpServer.PORT_PROPERTY);
        System.setProperty("config.dir", tempDir.getAbsolutePath());
        System.clearProperty(MentionMcpHttpServer.PORT_PROPERTY);
    }

    @After
    public void tearDown() {
        restoreProperty("config.dir", previousConfigDir);
        restoreProperty(MentionMcpHttpServer.PORT_PROPERTY, previousMcpPort);
        deleteRecursively(tempDir);
    }

    @Test
    public void resolvePortUsesDefaultAndSupportsConfigAndPropertyOverride() throws IOException {
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        assertEquals(8003, MentionMcpHttpServer.resolvePort(settingProxy));

        JSONObject config = settingProxy.read();
        config.put(MentionSettingProxy.MCP_PORT_KEY, 9103);
        settingProxy.write(config);
        assertEquals(9103, MentionMcpHttpServer.resolvePort(settingProxy));

        System.setProperty(MentionMcpHttpServer.PORT_PROPERTY, "9203");
        assertEquals(9203, MentionMcpHttpServer.resolvePort(settingProxy));
    }

    @Test
    public void mcpHttpServerSupportsInitializeListAndToolCalls() throws Exception {
        MentionSettingProxy settingProxy = new MentionSettingProxy();
        MentionService service = new MentionService(settingProxy);

        try (MentionMcpHttpServer server = new MentionMcpHttpServer(
                service, settingProxy, ConsoleIOProxy.getInstance(), 0, null, null)) {
            server.start();
            assertTrue(server.isRunning());
            int port = server.getPort();
            assertTrue(port > 0);

            HttpResponse initResp = postMcp(port, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                    + "\"params\":{\"protocolVersion\":\"2025-03-26\",\"clientInfo\":{\"name\":\"test\",\"version\":\"1.0\"}}}", null);
            assertEquals(200, initResp.statusCode);
            assertNotNull(initResp.sessionId);
            JSONObject initJson = JSON.parseObject(initResp.body);
            assertEquals("2025-03-26", initJson.getJSONObject("result").getString("protocolVersion"));
            assertEquals("ding-mentions", initJson.getJSONObject("result").getJSONObject("serverInfo").getString("name"));

            HttpResponse notifyResp = postMcp(port, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", initResp.sessionId);
            assertEquals(202, notifyResp.statusCode);

            HttpResponse listResp = postMcp(port, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", initResp.sessionId);
            assertEquals(200, listResp.statusCode);
            JSONArray tools = JSON.parseObject(listResp.body).getJSONObject("result").getJSONArray("tools");
            assertEquals(9, tools.size());
            boolean hasSendMessage = false;
            for (int i = 0; i < tools.size(); i++) {
                JSONObject tool = tools.getJSONObject(i);
                if ("sendMessage".equals(tool.getString("name"))) {
                    hasSendMessage = true;
                    JSONObject inputSchema = tool.getJSONObject("inputSchema");
                    assertTrue(inputSchema.getJSONArray("required").contains("content"));
                    assertTrue(inputSchema.getJSONObject("properties").containsKey("groupName"));
                    assertTrue(inputSchema.getJSONObject("properties").containsKey("userName"));
                    assertTrue(inputSchema.getJSONObject("properties").containsKey("title"));
                }
            }
            assertTrue(hasSendMessage);

            HttpResponse snapshotResp = postMcp(port,
                    "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"mentionSnapshot\",\"arguments\":{}}}",
                    initResp.sessionId);
            assertEquals(200, snapshotResp.statusCode);
            JSONObject snapshotCallResult = JSON.parseObject(snapshotResp.body).getJSONObject("result");
            assertFalse(snapshotCallResult.getBooleanValue("isError"));
            JSONObject snapshotData = JSON.parseObject(snapshotCallResult.getJSONArray("content").getJSONObject(0).getString("text"));
            assertTrue(snapshotData.getBooleanValue("ok"));
            assertEquals(0, snapshotData.getIntValue("focusedCount"));

            HttpResponse addRuleResp = postMcp(port,
                    "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"mentionRuleAdd\","
                            + "\"arguments\":{\"type\":\"ignores\",\"rule\":{\"name\":\"测试规则\",\"includeKeywords\":[\"机器人\"],\"directMarkRead\":true}}}}",
                    initResp.sessionId);
            assertEquals(200, addRuleResp.statusCode);
            JSONObject addResult = JSON.parseObject(addRuleResp.body).getJSONObject("result");
            assertFalse(addResult.getBooleanValue("isError"));

            HttpResponse rulesResp = postMcp(port,
                    "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"mentionRulesGet\",\"arguments\":{}}}",
                    initResp.sessionId);
            JSONObject rulesData = JSON.parseObject(
                    JSON.parseObject(rulesResp.body).getJSONObject("result").getJSONArray("content").getJSONObject(0).getString("text"));
            assertEquals(1, rulesData.getJSONArray("ignores").size());
            assertEquals("测试规则", rulesData.getJSONArray("ignores").getJSONObject(0).getString("name"));

            HttpResponse pushResp = postMcp(port,
                    "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{\"name\":\"mentionPushSet\",\"arguments\":{\"enabled\":true}}}",
                    initResp.sessionId);
            assertFalse(JSON.parseObject(pushResp.body).getJSONObject("result").getBooleanValue("isError"));
            assertTrue(settingProxy.read().getBooleanValue(MentionSettingProxy.MESSAGE_PUSH_ENABLED));

            HttpResponse invalidDeleteResp = postMcp(port,
                    "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"mentionDelete\",\"arguments\":{}}}",
                    initResp.sessionId);
            assertTrue(JSON.parseObject(invalidDeleteResp.body).getJSONObject("result").getBooleanValue("isError"));

            HttpResponse invalidSendResp = postMcp(port,
                    "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\",\"params\":{\"name\":\"sendMessage\",\"arguments\":{\"content\":\"hi\"}}}",
                    initResp.sessionId);
            assertTrue(JSON.parseObject(invalidSendResp.body).getJSONObject("result").getBooleanValue("isError"));

            HttpResponse healthResp = getHealth(port);
            assertEquals(200, healthResp.statusCode);
            assertTrue(JSON.parseObject(healthResp.body).getBooleanValue("ok"));
        }
    }

    private static HttpResponse postMcp(int port, String body, String sessionId) throws IOException {
        URL url = new URL("http://127.0.0.1:" + port + MentionMcpHttpServer.MCP_PATH);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (sessionId != null) {
            conn.setRequestProperty("Mcp-Session-Id", sessionId);
        }
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int status = conn.getResponseCode();
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String responseBody = readUtf8(stream);
        String respSession = conn.getHeaderField("Mcp-Session-Id");
        conn.disconnect();
        return new HttpResponse(status, responseBody, respSession);
    }

    private static HttpResponse getHealth(int port) throws IOException {
        URL url = new URL("http://127.0.0.1:" + port + MentionMcpHttpServer.HEALTH_PATH);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        int status = conn.getResponseCode();
        String responseBody = readUtf8(conn.getInputStream());
        conn.disconnect();
        return new HttpResponse(status, responseBody, null);
    }

    private static String readUtf8(InputStream input) throws IOException {
        if (input == null) {
            return "";
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[1024];
        int read;
        while ((read = input.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static void deleteRecursively(File target) {
        if (target == null || !target.exists()) {
            return;
        }
        File[] children = target.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        target.delete();
    }

    private static final class HttpResponse {
        private final int statusCode;
        private final String body;
        private final String sessionId;

        private HttpResponse(int statusCode, String body, String sessionId) {
            this.statusCode = statusCode;
            this.body = body;
            this.sessionId = sessionId;
        }
    }
}
