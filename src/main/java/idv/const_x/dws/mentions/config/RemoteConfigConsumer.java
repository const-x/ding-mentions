package idv.const_x.dws.mentions.config;

import com.alibaba.fastjson.JSONObject;

import java.util.concurrent.CompletableFuture;

public abstract class RemoteConfigConsumer {
    private MentionConfigSyncer configSyncProxy;
    private String configName;

    final synchronized void bind(String name, MentionConfigSyncer proxy) {
        if (configSyncProxy != null && (configSyncProxy != proxy || !configName.equals(name))) {
            throw new IllegalStateException("远程配置消费者已绑定: " + configName);
        }
        this.configName = name;
        this.configSyncProxy = proxy;
    }

    final synchronized void unbind(String name, MentionConfigSyncer proxy) {
        if (configSyncProxy == proxy && configName.equals(name)) {
            configSyncProxy = null;
            configName = null;
        }
    }

    final void dispatchChanged(RemoteConfigSnapshot snapshot) throws Exception {
        onConfigChanged(snapshot);
    }

    final void dispatchMissing(String name) throws Exception {
        onConfigMissing(name);
    }

    protected final void uploadConfig(JSONObject config) {
        Binding binding = binding();
        binding.proxy.save(binding.name, config);
    }

    protected final void updateConfig(JSONObject delta) {
        Binding binding = binding();
        binding.proxy.update(binding.name, delta);
    }

    protected final void rebindConfig(String newConfigName) {
        Binding binding = binding();
        binding.proxy.rebind(this, newConfigName);
    }

    public final CompletableFuture<Void> refreshConfig() {
        Binding binding = optionalBinding();
        return binding == null
                ? CompletableFuture.completedFuture(null)
                : binding.proxy.refresh(binding.name);
    }

    protected final synchronized String getConfigName() {
        return configName;
    }

    protected final synchronized boolean isBound() {
        return configSyncProxy != null;
    }

    final synchronized String boundName() {
        return configName;
    }

    private synchronized Binding binding() {
        Binding binding = optionalBinding();
        if (binding == null) throw new IllegalStateException("远程配置消费者尚未注册");
        return binding;
    }

    private synchronized Binding optionalBinding() {
        return configSyncProxy == null || configName == null ? null : new Binding(configSyncProxy, configName);
    }

    protected abstract void onConfigChanged(RemoteConfigSnapshot snapshot) throws Exception;

    protected abstract void onConfigMissing(String configName) throws Exception;

    private static final class Binding {
        final MentionConfigSyncer proxy;
        final String name;

        Binding(MentionConfigSyncer proxy, String name) {
            this.proxy = proxy;
            this.name = name;
        }
    }
}
