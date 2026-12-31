package idv.const_x.dws.mentions.assist;

import idv.const_x.dws.mentions.DwsCli;
import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;
import idv.const_x.dws.mentions.MentionSettingProxy;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AbsAssistantMessageHandlerTest {
    private Path tempDir;
    private String previousConfigDir;
    private MentionService service;

    @Before
    public void setUp() throws Exception {
        previousConfigDir = System.getProperty("config.dir");
        tempDir = Files.createTempDirectory("ding-mentions-abs-handler-test");
        Files.createDirectories(tempDir.resolve("config"));
        Files.write(tempDir.resolve("config/dws-mentions.json"), "{}".getBytes(StandardCharsets.UTF_8));
        System.setProperty("config.dir", tempDir.toString());

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        service = new MentionService(settingProxy, new DwsCli("dws") {});
    }

    @After
    public void tearDown() {
        if (service != null) {
            service.close();
        }
        if (previousConfigDir == null) {
            System.clearProperty("config.dir");
        } else {
            System.setProperty("config.dir", previousConfigDir);
        }
    }

    @Test
    public void parsesOptionsAndParamsFromLineInput() throws Exception {
        final AtomicReference<Map<String, String>> capturedOptions = new AtomicReference<Map<String, String>>();
        final AtomicReference<List<String>> capturedParams = new AtomicReference<List<String>>();
        AbsAssistantMessageHandler handler = new TestHandler(capturedOptions, capturedParams);

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        IOProxy console = IOProxy.getInstance(StandardCharsets.UTF_8.name(),
                new PrintStream(output, true, StandardCharsets.UTF_8.name()), System.err);

        MentionMessage message = createMessage("order -env:prod -dry -tag：vip 1001 1002");
        handler.handle(message, service, console);

        assertEquals("查询订单", handler.getDescription());
        Map<String, String> options = capturedOptions.get();
        List<String> params = capturedParams.get();
        assertEquals("prod", options.get("env"));
        assertTrue(options.containsKey("dry"));
        assertNull(options.get("dry"));
        assertEquals("vip", options.get("tag"));
        assertEquals(Arrays.asList("1001", "1002"), params);
    }

    @Test
    public void printsHelpAndSkipsExecutionForHelpFlagsIgnoringCaseAndLanguage() throws Exception {
        List<String> helpInputs = Arrays.asList(
                "order -help",
                "order -HELP",
                "order -h",
                "order -H",
                "order -?",
                "order -？",
                "order －Help",
                "order －？",
                "order 1001 -h"
        );

        for (String input : helpInputs) {
            final AtomicBoolean invoked = new AtomicBoolean(false);
            AbsAssistantMessageHandler handler = new AbsAssistantMessageHandler() {
                @Override
                public String getKeyword() {
                    return "order";
                }

                @Override
                public HelpBuilder initHelpBuilder() {
                    return new HelpBuilder(getKeyword(), "查询订单")
                            .appendParamDesc("orderId", "订单编号", true)
                            .appendOptionDesc("env", "环境", "prod", "pre")
                            .build();
                }

                @Override
                protected void handleLine(MentionMessage message, MentionService service, IOProxy console,
                                          Map<String, String> options, List<String> params) {
                    invoked.set(true);
                }
            };

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            IOProxy console = IOProxy.getInstance(StandardCharsets.UTF_8.name(),
                    new PrintStream(output, true, StandardCharsets.UTF_8.name()), System.err);

            handler.handle(createMessage(input), service, console);

            String text = DingTalkConsoleAdapter.sanitizeConsoleOutput(
                    new String(output.toByteArray(), StandardCharsets.UTF_8));
            assertFalse("不应执行业务逻辑: " + input, invoked.get());
            assertTrue("应输出命令描述: " + input, text.contains("查询订单"));
            assertTrue("应输出参数说明: " + input, text.contains("orderId"));
            assertTrue("应输出选项说明: " + input, text.contains("env"));
        }
    }

    @Test
    public void doesNotPrintHelpWhenNoHelpFlagProvidedEvenWithRequiredParams() throws Exception {
        final AtomicBoolean invoked = new AtomicBoolean(false);
        AbsAssistantMessageHandler handler = new AbsAssistantMessageHandler() {
            @Override
            public String getKeyword() {
                return "order";
            }

            @Override
            public HelpBuilder initHelpBuilder() {
                return new HelpBuilder(getKeyword(), "查询订单")
                        .appendParamDesc("orderId", "订单编号", true)
                        .build();
            }

            @Override
            protected void handleLine(MentionMessage message, MentionService service, IOProxy console,
                                      Map<String, String> options, List<String> params) {
                invoked.set(true);
            }
        };

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        IOProxy console = IOProxy.getInstance(StandardCharsets.UTF_8.name(),
                new PrintStream(output, true, StandardCharsets.UTF_8.name()), System.err);

        handler.handle(createMessage("order"), service, console);

        String text = new String(output.toByteArray(), StandardCharsets.UTF_8);
        assertTrue(invoked.get());
        assertEquals("", text);
    }

    @Test(expected = IllegalArgumentException.class)
    public void validatesRequiredParamAndOption() throws Exception {
        AbsAssistantMessageHandler handler = new AbsAssistantMessageHandler() {
            @Override
            public String getKeyword() {
                return "order";
            }

            @Override
            public HelpBuilder initHelpBuilder() {
                return new HelpBuilder(getKeyword(), "查询订单")
                        .appendParamDesc("orderId", "订单编号", true)
                        .appendOptionDesc("env", "环境", true)
                        .build();
            }

            @Override
            protected void handleLine(MentionMessage message, MentionService service, IOProxy console,
                                      Map<String, String> options, List<String> params) {
                assertEquals("1001", getParam(params, 0));
                assertTrue(hasOption(options, "env"));
                getOption(options, "env");
            }
        };

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        IOProxy console = IOProxy.getInstance(StandardCharsets.UTF_8.name(),
                new PrintStream(output, true, StandardCharsets.UTF_8.name()), System.err);

        handler.handle(createMessage("order 1001 -env:"), service, console);
    }

    @Test
    public void helloHandlerProvidesDescriptionAndHelp() throws Exception {
        HelloAssistantMessageHandler handler = new HelloAssistantMessageHandler();
        assertEquals("hello", handler.getKeyword());
        assertEquals("打个招呼", handler.getDescription());

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        IOProxy console = IOProxy.getInstance(StandardCharsets.UTF_8.name(),
                new PrintStream(output, true, StandardCharsets.UTF_8.name()), System.err);

        handler.handle(createMessage("hello -help"), service, console);

        String text = DingTalkConsoleAdapter.sanitizeConsoleOutput(
                new String(output.toByteArray(), StandardCharsets.UTF_8));
        assertTrue(text.contains("hello"));
        assertTrue(text.contains("打个招呼"));
    }

    @Test
    public void stripsLeadingBotMentionBeforeParsingArgsAndHelp() throws Exception {
        final AtomicReference<Map<String, String>> capturedOptions = new AtomicReference<Map<String, String>>();
        final AtomicReference<List<String>> capturedParams = new AtomicReference<List<String>>();
        AbsAssistantMessageHandler orderHandler = new TestHandler(capturedOptions, capturedParams);

        ByteArrayOutputStream orderOut = new ByteArrayOutputStream();
        IOProxy orderConsole = IOProxy.getInstance(StandardCharsets.UTF_8.name(),
                new PrintStream(orderOut, true, StandardCharsets.UTF_8.name()), System.err);
        orderHandler.handle(createMessage("@小助理 order -env:prod 1001"), service, orderConsole);
        assertEquals("prod", capturedOptions.get().get("env"));
        assertEquals(Arrays.asList("1001"), capturedParams.get());

        HelloAssistantMessageHandler helloHandler = new HelloAssistantMessageHandler();
        ByteArrayOutputStream helloOut = new ByteArrayOutputStream();
        IOProxy helloConsole = IOProxy.getInstance(StandardCharsets.UTF_8.name(),
                new PrintStream(helloOut, true, StandardCharsets.UTF_8.name()), System.err);
        helloHandler.handle(createMessage("@小助理 hello --help"), service, helloConsole);
        String text = DingTalkConsoleAdapter.sanitizeConsoleOutput(
                new String(helloOut.toByteArray(), StandardCharsets.UTF_8));
        assertTrue(text.contains("hello"));
        assertTrue(text.contains("打个招呼"));
        assertTrue(text.contains("passcode"));
    }

    @Test
    public void helloHandlerSkipsWaitingInputWhenPasscodeParamProvided() throws Exception {
        HelloAssistantMessageHandler handler = new HelloAssistantMessageHandler();

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        IOProxy console = IOProxy.getInstance(StandardCharsets.UTF_8.name(),
                new PrintStream(output, true, StandardCharsets.UTF_8.name()), System.err);
        final AtomicBoolean waitedForInput = new AtomicBoolean(false);
        console.setInputer(new IOProxy.Inputer() {
            @Override
            public String waittingInput(String prompt) {
                waitedForInput.set(true);
                return "unused";
            }
        });

        handler.handle(createMessage("@小助理 hello 天王盖地虎"), service, console);

        String text = DingTalkConsoleAdapter.sanitizeConsoleOutput(
                new String(output.toByteArray(), StandardCharsets.UTF_8));
        assertFalse(waitedForInput.get());
        assertTrue(text.contains("口令正确 请继续") || text.contains("口令错误 滚!(开个玩笑 其实没有口令)"));
    }

    @Test
    public void helpBuilderFormatsReadableDingTalkOutputWithoutTabsOrAnsi() {
        String help = new HelpBuilder("order", "查询订单")
                .appendParamDesc("orderId", "订单编号", true)
                .appendOptionDesc("env", "环境", "prod", "pre")
                .appendOptionDesc("dry", "演习模式")
                .build()
                .getHelp();

        assertFalse(help.contains("\t"));
        assertFalse(help.contains("\u001B"));
        assertEquals(
                "order: 查询订单\n"
                        + "用法: order <orderId> [-env:<val>] [-dry]\n"
                        + "说明:\n"
                        + "- <orderId> (必需): 订单编号\n"
                        + "- [-env:<val>]: 环境 (可选值: prod, pre)\n"
                        + "- [-dry]: 演习模式",
                help);
    }

    private static MentionMessage createMessage(String text) {
        return new MentionMessage("msg-1", "conv-1", "群聊", "张三", "user-1",
                text, new Date(), false, Boolean.TRUE, true);
    }

    private static final class TestHandler extends AbsAssistantMessageHandler {
        private final AtomicReference<Map<String, String>> capturedOptions;
        private final AtomicReference<List<String>> capturedParams;

        private TestHandler(AtomicReference<Map<String, String>> capturedOptions,
                            AtomicReference<List<String>> capturedParams) {
            this.capturedOptions = capturedOptions;
            this.capturedParams = capturedParams;
        }

        @Override
        public String getKeyword() {
            return "order";
        }

        @Override
        public HelpBuilder initHelpBuilder() {
            return new HelpBuilder(getKeyword(), "查询订单")
                    .appendParamDesc("orderId", "订单编号", false)
                    .appendOptionDesc("env", "环境", "prod", "pre")
                    .appendOptionDesc("dry", "演习模式")
                    .build();
        }

        @Override
        protected void handleLine(MentionMessage message, MentionService service, IOProxy console,
                                  Map<String, String> options, List<String> params) {
            capturedOptions.set(options);
            capturedParams.set(params);
        }
    }
}
