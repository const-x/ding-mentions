package idv.const_x.dws.mentions.config;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MentionConfigSyncer implements Closeable {
    private static final int MAX_WRITE_RETRIES = 5;

    private final IRemoteConfigClient remoteConfigClient;
    private final ConsoleIOProxy console;
    private final long pollingIntervalSeconds;
    private final Map<String, Subscription> subscriptions = new ConcurrentHashMap<String, Subscription>();
    private final LinkedBlockingDeque<Command> commands = new LinkedBlockingDeque<Command>();
    private final ScheduledExecutorService pollingExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "remote-config-polling");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService commandExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "remote-config-sync");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean checkQueued = new AtomicBoolean();
    private volatile boolean running;

    public MentionConfigSyncer(IRemoteConfigClient remoteConfigClient,
                               ConsoleIOProxy console,
                               long pollingIntervalSeconds) {
        this.remoteConfigClient = remoteConfigClient;
        this.console = console;
        this.pollingIntervalSeconds = Math.max(1L, pollingIntervalSeconds);
    }

    public synchronized void start() {
        if (running) return;
        console.info("[config] 配置监听启动成功");
        running = true;
        commandExecutor.execute(this::consume);
        enqueueVersionCheck();
        pollingExecutor.scheduleWithFixedDelay(this::enqueueVersionCheck,
                pollingIntervalSeconds, pollingIntervalSeconds, TimeUnit.SECONDS);
    }

    public synchronized void register(String configName, RemoteConfigConsumer consumer) {
        String name = requiredName(configName);
        if (consumer == null) throw new IllegalArgumentException("远程配置消费者不能为空");
        Subscription subscription = subscriptions.get(name);
        if (subscription != null && subscription.consumers.contains(consumer)) return;
        consumer.bind(name, this);
        if (subscription == null) {
            subscription = new Subscription(name);
            subscriptions.put(name, subscription);
        }
        subscription.consumers.add(consumer);
        console.info("[config] 配置监听注册成功:"+ configName +" "+ consumer.getClass().getSimpleName());
        if (subscription.known) enqueue(Command.notifyCurrent(name, consumer));
        else if (running) enqueueVersionCheck();
    }

    public synchronized void unregister(String configName, RemoteConfigConsumer consumer) {
        if (configName == null || consumer == null) return;
        Subscription subscription = subscriptions.get(configName);
        if (subscription == null || !subscription.consumers.remove(consumer)) return;
        consumer.unbind(configName, this);
        if (subscription.consumers.isEmpty()) subscriptions.remove(configName, subscription);
    }

    public synchronized void rebind(RemoteConfigConsumer consumer, String newConfigName) {
        if (consumer == null) throw new IllegalArgumentException("远程配置消费者不能为空");
        String oldConfigName = consumer.boundName();
        if (Objects.equals(oldConfigName, normalizeName(newConfigName))) return;
        if (oldConfigName != null) unregister(oldConfigName, consumer);
        String normalized = normalizeName(newConfigName);
        if (normalized != null) register(normalized, consumer);
    }

    public void save(String configName, JSONObject data) {
        enqueueWrite(CommandType.SAVE, configName, data);
    }

    public void update(String configName, JSONObject delta) {
        enqueueWrite(CommandType.UPDATE, configName, delta);
    }

    public synchronized CompletableFuture<Void> refresh(String configName) {
        String name = requiredName(configName);
        if (!running) return failedFuture(new IllegalStateException("远程配置同步尚未启动"));
        if (!subscriptions.containsKey(name)) {
            return failedFuture(new IllegalStateException("尚未订阅远程配置: " + name));
        }
        CompletableFuture<Void> completion = new CompletableFuture<Void>();
        commands.offerLast(Command.checkVersion(name, completion));
        return completion;
    }

    private void enqueueWrite(CommandType type, String configName, JSONObject data) {
        String name = requiredName(configName);
        Subscription subscription = subscriptions.get(name);
        if (subscription == null) throw new IllegalStateException("尚未订阅远程配置: " + name);
        enqueue(Command.write(type, name, data, 0, subscription.remoteRevision));
    }

    private void enqueueVersionCheck() {
        if (!running || subscriptions.isEmpty() || !checkQueued.compareAndSet(false, true)) return;
        enqueue(Command.checkVersions());
    }

    private void enqueue(Command command) {
        if (running) commands.offerLast(command);
    }

    private void consume() {
        while (running) {
            Command command = null;
            try {
                command = commands.takeFirst();
                process(command);
                command.complete();
            } catch (InterruptedException e) {
                if (command != null) command.completeExceptionally(e);
                if (running) Thread.currentThread().interrupt();
            } catch (Throwable e) {
                if (command != null) command.completeExceptionally(e);
                handleFailure(command, e);
            } finally {
                if (command != null && command.type == CommandType.CHECK_VERSIONS) checkQueued.set(false);
            }
        }
    }

    private void process(Command command) throws IOException {
        switch (command.type) {
            case CHECK_VERSIONS:
                checkVersions();
                return;
            case CHECK_VERSION:
                checkVersion(command.name);
                return;
            case SAVE:
            case UPDATE:
                write(command);
                return;
            case NOTIFY_CURRENT:
                notifyCurrent(command.name, command.consumer);
                return;
            default:
        }
    }

    private void checkVersions() throws IOException {
        Collection<String> names = new ArrayList<String>(subscriptions.keySet());
        if (names.isEmpty()) return;
        Map<String, Long> versions = remoteConfigClient.getVersions(names);
        for (String name : names) {
            Subscription subscription = subscriptions.get(name);
            if (subscription == null) continue;
            Long remoteVersion = versions.get(name);
            if (remoteVersion == null) {
                markMissing(subscription);
            } else if (!subscription.known || !Objects.equals(subscription.version, remoteVersion)) {
                fetch(subscription);
            }
        }
    }

    private void checkVersion(String name) throws IOException {
        Subscription subscription = subscriptions.get(name);
        if (subscription == null) return;
        Map<String, Long> versions = remoteConfigClient.getVersions(Collections.singleton(name));
        Long remoteVersion = versions.get(name);
        if (remoteVersion == null) {
            markMissing(subscription);
        } else if (!subscription.known || !Objects.equals(subscription.version, remoteVersion)) {
            fetch(subscription);
        }
    }

    private void fetch(Subscription subscription) throws IOException {
        try {
            publish(subscription, remoteConfigClient.get(subscription.name), true);
        } catch (RemoteConfigException e) {
            if (!e.hasCode("NOT_FOUND")) throw e;
            markMissing(subscription);
        }
    }

    private void write(Command command) throws IOException {
        Subscription subscription = subscriptions.get(command.name);
        if (subscription == null) return;
        if (command.remoteRevision != subscription.remoteRevision) {
            debug("远程配置已变化，放弃过期写入: " + command.name);
            return;
        }
        if (command.type == CommandType.UPDATE && !remoteVersionMatches(subscription)) return;
        try {
            RemoteConfigSnapshot snapshot = command.type == CommandType.SAVE
                    ? remoteConfigClient.save(command.name, command.data)
                    : remoteConfigClient.update(command.name, command.data);
            publish(subscription, snapshot, false);
        } catch (RemoteConfigException e) {
            if (command.type == CommandType.SAVE && e.hasCode("ALREADY_EXISTS")) {
                fetch(subscription);
                return;
            }
            if (command.type == CommandType.UPDATE && e.hasCode("NOT_FOUND")) {
                markMissing(subscription);
                return;
            }
            throw e;
        }
    }

    private boolean remoteVersionMatches(Subscription subscription) throws IOException {
        Map<String, Long> versions = remoteConfigClient.getVersions(Collections.singleton(subscription.name));
        Long remoteVersion = versions.get(subscription.name);
        if (Objects.equals(subscription.version, remoteVersion)) return true;
        debug("远程配置版本已变化，放弃本地增量并拉取最新配置: " + subscription.name);
        if (remoteVersion == null) markMissing(subscription);
        else fetch(subscription);
        return false;
    }

    private void publish(Subscription subscription, RemoteConfigSnapshot snapshot, boolean remoteObserved) {
        if (subscriptions.get(subscription.name) != subscription) return;
        if (remoteObserved) subscription.remoteRevision++;
        subscription.known = true;
        subscription.version = snapshot.getVersion();
        subscription.snapshot = snapshot;
        for (RemoteConfigConsumer consumer : subscription.consumers) notifyChanged(subscription, consumer, snapshot);
    }

    private void markMissing(Subscription subscription) {
        if (subscriptions.get(subscription.name) != subscription) return;
        boolean changed = !subscription.known || subscription.version != null || subscription.snapshot != null;
        subscription.known = true;
        subscription.version = null;
        subscription.snapshot = null;
        if (changed) {
            subscription.remoteRevision++;
            for (RemoteConfigConsumer consumer : subscription.consumers) notifyMissing(subscription, consumer);
        }
    }

    private void notifyCurrent(String name, RemoteConfigConsumer consumer) {
        Subscription subscription = subscriptions.get(name);
        if (subscription == null || !subscription.consumers.contains(consumer) || !subscription.known) return;
        if (subscription.snapshot == null) notifyMissing(subscription, consumer);
        else notifyChanged(subscription, consumer, subscription.snapshot);
    }

    private synchronized void notifyChanged(Subscription subscription, RemoteConfigConsumer consumer,
                                            RemoteConfigSnapshot snapshot) {
        if (!isCurrentConsumer(subscription, consumer)) return;
        try {
            consumer.dispatchChanged(snapshot);
        } catch (Exception e) {
            warning("远程配置消费者处理失败: " + snapshot.getName() + ", " + e.getMessage());
        }
    }

    private synchronized void notifyMissing(Subscription subscription, RemoteConfigConsumer consumer) {
        if (!isCurrentConsumer(subscription, consumer)) return;
        try {
            consumer.dispatchMissing(subscription.name);
        } catch (Exception e) {
            warning("远程配置消费者处理缺失配置失败: " + subscription.name + ", " + e.getMessage());
        }
    }

    private boolean isCurrentConsumer(Subscription subscription, RemoteConfigConsumer consumer) {
        return subscriptions.get(subscription.name) == subscription
                && subscription.consumers.contains(consumer)
                && Objects.equals(subscription.name, consumer.boundName());
    }

    private void handleFailure(Command command, Throwable error) {
        warning("远程配置同步失败: " + error.getMessage());
        if (!running || command == null || (command.type != CommandType.SAVE && command.type != CommandType.UPDATE)
                || command.attempts >= MAX_WRITE_RETRIES) return;
        Subscription subscription = subscriptions.get(command.name);
        if (subscription == null || subscription.remoteRevision != command.remoteRevision) return;
        int nextAttempt = command.attempts + 1;
        long delay = Math.min(300L, 5L << Math.min(6, command.attempts));
        try {
            pollingExecutor.schedule(() -> enqueue(Command.write(command.type, command.name, command.data,
                    nextAttempt, command.remoteRevision)), delay, TimeUnit.SECONDS);
        } catch (RuntimeException ignored) {
            // The proxy is shutting down.
        }
    }

    private void debug(String message) {
        if (console != null) console.debug(message);
    }

    private void warning(String message) {
        if (console != null) console.warning(message);
    }

    @Override
    public synchronized void close() {
        if (!running && subscriptions.isEmpty()) return;
        running = false;
        for (Subscription subscription : subscriptions.values()) {
            for (RemoteConfigConsumer consumer : subscription.consumers) {
                consumer.unbind(subscription.name, this);
            }
        }
        subscriptions.clear();
        Command pending;
        while ((pending = commands.pollFirst()) != null) {
            pending.completeExceptionally(new IllegalStateException("远程配置同步已关闭"));
        }
        pollingExecutor.shutdownNow();
        commandExecutor.shutdownNow();
    }

    private static String requiredName(String name) {
        String normalized = normalizeName(name);
        if (normalized == null) throw new IllegalArgumentException("远程配置名称不能为空");
        return normalized;
    }

    private static String normalizeName(String name) {
        return name == null || name.trim().isEmpty() ? null : name.trim();
    }

    private static <T> CompletableFuture<T> failedFuture(Throwable error) {
        CompletableFuture<T> future = new CompletableFuture<T>();
        future.completeExceptionally(error);
        return future;
    }

    private enum CommandType { CHECK_VERSIONS, CHECK_VERSION, SAVE, UPDATE, NOTIFY_CURRENT }

    private static final class Subscription {
        final String name;
        final CopyOnWriteArrayList<RemoteConfigConsumer> consumers =
                new CopyOnWriteArrayList<RemoteConfigConsumer>();
        volatile boolean known;
        volatile Long version;
        volatile RemoteConfigSnapshot snapshot;
        volatile long remoteRevision;

        Subscription(String name) {
            this.name = name;
        }
    }

    private static final class Command {
        final CommandType type;
        final String name;
        final JSONObject data;
        final int attempts;
        final long remoteRevision;
        final RemoteConfigConsumer consumer;
        final CompletableFuture<Void> completion;

        private Command(CommandType type, String name, JSONObject data, int attempts,
                        long remoteRevision, RemoteConfigConsumer consumer, CompletableFuture<Void> completion) {
            this.type = type;
            this.name = name;
            this.data = copy(data);
            this.attempts = attempts;
            this.remoteRevision = remoteRevision;
            this.consumer = consumer;
            this.completion = completion;
        }

        static Command checkVersions() {
            return new Command(CommandType.CHECK_VERSIONS, null, null, 0, 0L, null, null);
        }

        static Command checkVersion(String name, CompletableFuture<Void> completion) {
            return new Command(CommandType.CHECK_VERSION, name, null, 0, 0L, null, completion);
        }

        static Command write(CommandType type, String name, JSONObject data, int attempts, long remoteRevision) {
            return new Command(type, name, data, attempts, remoteRevision, null, null);
        }

        static Command notifyCurrent(String name, RemoteConfigConsumer consumer) {
            return new Command(CommandType.NOTIFY_CURRENT, name, null, 0, 0L, consumer, null);
        }

        void complete() {
            if (completion != null) completion.complete(null);
        }

        void completeExceptionally(Throwable error) {
            if (completion != null) completion.completeExceptionally(error);
        }
    }

    private static JSONObject copy(JSONObject value) {
        return value == null ? null : JSON.parseObject(value.toJSONString());
    }
}
