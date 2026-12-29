package idv.const_x.dws.mentions.push;

import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.MentionMessage;
import idv.const_x.dws.mentions.MentionSettingProxy;

import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;

public final class MessagePushService {
    private static final String ENABLED = MentionSettingProxy.MESSAGE_PUSH_ENABLED;

    private final MentionSettingProxy settingProxy;
    private final ConsoleIOProxy console;
    private final MessagePushSender sender;
    private final BlockingQueue<PushItem> queue = new LinkedBlockingQueue<PushItem>();
    private final Set<String> queuedMessageIds = ConcurrentHashMap.newKeySet();
    private final Thread consumer;
    private volatile boolean running = true;

    public MessagePushService(MentionSettingProxy settingProxy, ConsoleIOProxy console,
                              MessagePushSender sender) {
        this.settingProxy = settingProxy;
        this.console = console;
        this.sender = sender;
        this.consumer = new Thread(this::consume, "message-push-consumer");
        this.consumer.setDaemon(true);
        this.consumer.start();
    }

    public void offer(MentionMessage message, String label) {
        if (message == null || message.getMessageId() == null || !running || !enabled()) return;
        if (queuedMessageIds.add(message.getMessageId())) queue.offer(new PushItem(message, label));
    }

    public void close() {
        running = false;
        consumer.interrupt();
        queue.clear();
        queuedMessageIds.clear();
    }

    private boolean enabled() {
        try {
            JSONObject config = settingProxy.read();
            return config.getBooleanValue(ENABLED);
        } catch (Exception e) {
            console.warning("读取消息推送开关失败: " + e.getMessage());
            return false;
        }
    }

    private void consume() {
        while (running) {
            PushItem item = null;
            try {
                item = queue.take();
                if (enabled()) sender.send(item.message, item.label);
            } catch (InterruptedException e) {
                if (running) Thread.currentThread().interrupt();
            } catch (Throwable e) {
                console.warning("消息推送失败: " + e.getMessage());
            } finally {
                if (item != null) queuedMessageIds.remove(item.message.getMessageId());
            }
        }
    }

    private static final class PushItem {
        private final MentionMessage message;
        private final String label;

        private PushItem(MentionMessage message, String label) {
            this.message = message;
            this.label = label;
        }
    }
}
