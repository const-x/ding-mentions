package idv.const_x.dws.mentions.assist;

import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionService;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 钉钉对话与 {@link IOProxy} 的双向交互适配层。
 * 负责捕获处理器通过控制台输出的内容并发送到钉钉对话，同时支持多轮交互式输入。
 */
public class DingTalkConsoleAdapter {
    public static final long DEFAULT_INTERACTION_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(5);
    private static final Pattern ANSI_ESCAPE_PATTERN = Pattern.compile("\u001B\\[[;\\d]*[ -/]*[@-~]");

    public interface ReplySender {
        void sendReply(MentionMessage message, String text);
    }

    private final ReplySender replySender;
    private final long interactionTimeoutMillis;
    private final Map<String, InteractionSession> activeSessions = new ConcurrentHashMap<String, InteractionSession>();
    private final ExecutorService workerExecutor = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "personal-assistant-worker");
        thread.setDaemon(true);
        return thread;
    });

    public DingTalkConsoleAdapter(ReplySender replySender) {
        this(replySender, DEFAULT_INTERACTION_TIMEOUT_MILLIS);
    }

    public DingTalkConsoleAdapter(ReplySender replySender, long interactionTimeoutMillis) {
        if (replySender == null) {
            throw new IllegalArgumentException("replySender must not be null");
        }
        if (interactionTimeoutMillis <= 0L) {
            throw new IllegalArgumentException("interactionTimeoutMillis must be positive");
        }
        this.replySender = replySender;
        this.interactionTimeoutMillis = interactionTimeoutMillis;
    }

    /**
     * 若当前发送者在当前会话中存在等待输入的活跃交互，则将消息文本投递给该会话。
     */
    public boolean tryDeliverInput(MentionMessage message, String botName) {
        if (message == null) {
            return false;
        }
        String sessionKey = sessionKey(message);
        InteractionSession session = activeSessions.get(sessionKey);
        if (session == null || !session.isWaitingForInput()) {
            return false;
        }
        String inputText = stripBotMention(message.getText(), botName);
        return session.deliverInput(message, inputText);
    }

    /**
     * 在后台工作线程中执行处理器，并将 {@link IOProxy} 的输出与交互提示体现到钉钉对话。
     */
    public void execute(final IAssistantMessageHandler handler, final MentionMessage message,
                        final MentionService service, final IOProxy fallbackConsole) {
        if (handler == null || message == null || service == null) {
            return;
        }
        final String sessionKey = sessionKey(message);
        InteractionSession previous = activeSessions.remove(sessionKey);
        if (previous != null) {
            previous.cancel();
        }

        final InteractionSession session = new InteractionSession(message);
        activeSessions.put(sessionKey, session);

        workerExecutor.execute(() -> {
            try {
                handler.handle(message, service, session.console);
                session.flushOutput(null);
            } catch (SessionCancelledException ignored) {
                // 会话被主动取消或服务关闭，不再发送错误提示
            } catch (Exception e) {
                session.flushOutput(null);
                replySender.sendReply(session.latestMessage, "处理失败: " + e.getMessage());
                if (fallbackConsole != null) {
                    fallbackConsole.error("个人助理消息处理器执行失败: " + e.getMessage());
                }
            } finally {
                activeSessions.remove(sessionKey, session);
                session.close();
            }
        });
    }

    public void close() {
        for (InteractionSession session : activeSessions.values()) {
            session.cancel();
        }
        activeSessions.clear();
        workerExecutor.shutdownNow();
    }

    static String sessionKey(MentionMessage message) {
        String conversationId = message.getConversationId() == null ? "" : message.getConversationId().trim();
        String senderId = message.getSenderOpenDingTalkId() == null ? "" : message.getSenderOpenDingTalkId().trim();
        return senderId.isEmpty() ? conversationId : conversationId + ":" + senderId;
    }

    static String stripBotMention(String text, String botName) {
        if (text == null) {
            return "";
        }
        String result = text;
        if (botName != null && !botName.trim().isEmpty()) {
            result = result.replace("@" + botName.trim(), "");
        }
        return result.trim();
    }

    static String sanitizeConsoleOutput(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String cleaned = ANSI_ESCAPE_PATTERN.matcher(raw).replaceAll("");
        cleaned = cleaned.replace("\u0007", "").replace("\r\n", "\n");
        int start = 0;
        int end = cleaned.length();
        while (start < end && (cleaned.charAt(start) == '\n' || cleaned.charAt(start) == '\r')) {
            start++;
        }
        while (end > start && (cleaned.charAt(end - 1) == '\n' || cleaned.charAt(end - 1) == '\r')) {
            end--;
        }
        return cleaned.substring(start, end);
    }

    private final class InteractionSession {
        private volatile MentionMessage latestMessage;
        private final SynchronizedOutputBuffer outputBuffer;
        private final PrintStream capturePrintStream;
        private final IOProxy console;
        private final BlockingQueue<String> inputQueue = new LinkedBlockingQueue<String>();
        private volatile boolean waitingForInput;
        private volatile boolean cancelled;

        private InteractionSession(MentionMessage originMessage) {
            this.latestMessage = originMessage;
            this.outputBuffer = new SynchronizedOutputBuffer();
            try {
                this.capturePrintStream = new PrintStream(outputBuffer, true, StandardCharsets.UTF_8.name());
            } catch (UnsupportedEncodingException e) {
                throw new IllegalStateException("UTF-8 not supported", e);
            }
            this.console = IOProxy.getInstance(
                    StandardCharsets.UTF_8.name(), capturePrintStream, capturePrintStream);
            this.console.setInputer(new IOProxy.Inputer() {
                @Override
                public String waittingInput(String prompt) {
                    return awaitInput(prompt);
                }
            });
        }

        private String awaitInput(String prompt) {
            if (cancelled) {
                throw new SessionCancelledException();
            }
            waitingForInput = true;
            inputQueue.clear();
            flushOutput(prompt);
            try {
                String value = inputQueue.poll(interactionTimeoutMillis, TimeUnit.MILLISECONDS);
                if (cancelled) {
                    throw new SessionCancelledException();
                }
                if (value == null) {
                    throw new IllegalStateException("等待用户输入超时");
                }
                return value;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SessionCancelledException();
            } finally {
                waitingForInput = false;
            }
        }

        private boolean isWaitingForInput() {
            return waitingForInput && !cancelled;
        }

        private boolean deliverInput(MentionMessage message, String inputText) {
            if (!isWaitingForInput()) {
                return false;
            }
            if (message != null) {
                this.latestMessage = message;
            }
            return inputQueue.offer(inputText == null ? "" : inputText);
        }

        private void flushOutput(String prompt) {
            capturePrintStream.flush();
            String captured = sanitizeConsoleOutput(outputBuffer.drainUtf8());
            String cleanPrompt = sanitizeConsoleOutput(prompt);
            StringBuilder combined = new StringBuilder();
            if (!captured.isEmpty()) {
                combined.append(captured);
            }
            if (!cleanPrompt.isEmpty()) {
                if (combined.length() > 0) {
                    combined.append('\n');
                }
                combined.append(cleanPrompt);
            }
            String text = combined.toString().trim();
            if (!text.isEmpty()) {
                replySender.sendReply(latestMessage, text);
            }
        }

        private void cancel() {
            cancelled = true;
            waitingForInput = false;
            inputQueue.clear();
            inputQueue.offer("");
        }

        private void close() {
            capturePrintStream.close();
        }
    }

    private static final class SynchronizedOutputBuffer extends ByteArrayOutputStream {
        @Override
        public synchronized void write(int b) {
            super.write(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            super.write(b, off, len);
        }

        @Override
        public synchronized void writeTo(java.io.OutputStream out) throws IOException {
            super.writeTo(out);
        }

        private synchronized String drainUtf8() {
            if (count == 0) {
                return "";
            }
            String text = new String(buf, 0, count, StandardCharsets.UTF_8);
            reset();
            return text;
        }
    }

    private static final class SessionCancelledException extends RuntimeException {
    }
}
