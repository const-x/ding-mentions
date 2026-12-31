package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.config.IRemoteConfigClient;
import idv.const_x.dws.mentions.config.MentionConfigSyncer;
import idv.const_x.dws.mentions.config.RemoteConfigSnapshot;
import idv.const_x.dws.mentions.config.RemoteConfigValue;
import idv.const_x.dws.mentions.wechat.WechatCloudFunctionClient;
import idv.const_x.dws.mentions.wechat.WechatMessagePushSender;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MentionSettingProxyRemoteFallbackTest {
    private String previousConfigDir;

    @Before
    public void setUp() throws Exception {
        previousConfigDir = System.getProperty("config.dir");
        System.setProperty("config.dir", Files.createTempDirectory("ding-mentions-remote-fallback-test").toString());
    }

    @After
    public void tearDown() {
        if (previousConfigDir == null) System.clearProperty("config.dir");
        else System.setProperty("config.dir", previousConfigDir);
    }

    @Test
    public void missingAnyWechatCloudKeyFallsBackToLocalWithoutUploadOrPull() throws Exception {
        String[] requiredKeys = new String[] {
                MentionSettingProxy.WECHAT_APP_ID_KEY,
                MentionSettingProxy.WECHAT_APP_SECRET_KEY,
                MentionSettingProxy.WECHAT_ENV_ID_KEY,
                MentionSettingProxy.OPEN_ID_KEY
        };

        for (String missingKey : requiredKeys) {
            setUp();
            try {
                TestSettingProxy settings = new TestSettingProxy();
                JSONObject config = fullWechatConfig();
                config.remove(missingKey);
                settings.write(config);

                assertNull("Missing " + missingKey + " should disable remote config name",
                        settings.getRemoteConfigName());

                RecordingRemoteConfigClient remoteClient = new RecordingRemoteConfigClient();
                try (MentionConfigSyncer syncer = new MentionConfigSyncer(
                        remoteClient, ConsoleIOProxy.getInstance(), 60L)) {
                    syncer.start();
                    syncer.rebind(settings, settings.getRemoteConfigName());
                    assertFalse(settings.bound());

                    settings.refreshConfig().get(2, TimeUnit.SECONDS);

                    JSONObject updated = settings.read();
                    updated.put(MentionSettingProxy.IMPORTANT_SOUND_ENABLED, true);
                    updated.put("message.push.enabled", true);
                    settings.write(updated);

                    Thread.sleep(100L);
                    assertEquals(0, remoteClient.totalCalls());
                }
            } finally {
                tearDown();
            }
        }
    }

    @Test
    public void clearingRequiredWechatKeyUnbindsAndStopsRemoteSync() throws Exception {
        TestSettingProxy settings = new TestSettingProxy();
        settings.write(fullWechatConfig());
        assertEquals("mention-configopen-123", settings.getRemoteConfigName());

        RecordingRemoteConfigClient remoteClient = new RecordingRemoteConfigClient();
        try (MentionConfigSyncer syncer = new MentionConfigSyncer(
                remoteClient, ConsoleIOProxy.getInstance(), 60L)) {
            MentionSettingProxy.ConfigChangeListener listener = (config, changedKeys, origin) -> {
                if (Collections.disjoint(changedKeys, MentionSettingProxy.REMOTE_SYNC_REQUIRED_KEYS)) return;
                try {
                    syncer.rebind(settings, settings.getRemoteConfigName());
                } catch (IOException ignored) {
                }
            };
            settings.addConfigChangeListener(listener);
            syncer.start();
            syncer.rebind(settings, settings.getRemoteConfigName());
            assertTrue(settings.bound());

            waitForAtLeast(() -> remoteClient.getVersionsCalls.get() >= 1);
            int callsBeforeClear = remoteClient.totalCalls();

            JSONObject cleared = settings.read();
            cleared.remove(MentionSettingProxy.WECHAT_ENV_ID_KEY);
            settings.write(cleared);

            assertFalse(settings.bound());
            assertNull(settings.getRemoteConfigName());

            JSONObject localOnlyUpdate = settings.read();
            localOnlyUpdate.put("message.push.enabled", true);
            settings.write(localOnlyUpdate);
            settings.refreshConfig().get(2, TimeUnit.SECONDS);
            Thread.sleep(100L);

            assertEquals(callsBeforeClear, remoteClient.totalCalls());

            JSONObject restored = settings.read();
            restored.put(MentionSettingProxy.WECHAT_ENV_ID_KEY, "env-123");
            settings.write(restored);
            assertTrue(settings.bound());
            settings.removeConfigChangeListener(listener);
        }
    }

    @Test
    public void missingWechatPushConfigSkipsPushWithoutCallingWechatApi() throws Exception {
        MentionSettingProxy settings = new MentionSettingProxy();
        JSONObject config = fullWechatConfig();
        config.remove(MentionSettingProxy.WECHAT_APP_SECRET_KEY);
        settings.write(config);

        AtomicInteger apiCalls = new AtomicInteger();
        WechatCloudFunctionClient client = new WechatCloudFunctionClient(settings, ConsoleIOProxy.getInstance()) {
            @Override
            public String accessToken() {
                apiCalls.incrementAndGet();
                return "token";
            }

            @Override
            public JSONObject request(String method, String urlText, String body) {
                apiCalls.incrementAndGet();
                return new JSONObject();
            }
        };
        WechatMessagePushSender sender = new WechatMessagePushSender(settings, ConsoleIOProxy.getInstance(), client);
        MentionMessage message = new MentionMessage(
                "msg-1", "conv-1", "测试群", "张三", "", "测试内容", new Date(), false, Boolean.TRUE, true);

        sender.send(message, "重要");
        assertEquals(0, apiCalls.get());
    }

    private static JSONObject fullWechatConfig() {
        JSONObject config = new JSONObject(true);
        config.put(MentionSettingProxy.WECHAT_APP_ID_KEY, "app-123");
        config.put(MentionSettingProxy.WECHAT_APP_SECRET_KEY, "secret-123");
        config.put(MentionSettingProxy.WECHAT_ENV_ID_KEY, "env-123");
        config.put(MentionSettingProxy.OPEN_ID_KEY, "open-123");
        config.put(MentionSettingProxy.WECHAT_TEMPLATE_ID_KEY, "tmpl-123");
        return config;
    }

    private static void waitForAtLeast(Check check) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 2000L;
        while (System.currentTimeMillis() < deadline) {
            if (check.ok()) return;
            Thread.sleep(20L);
        }
    }

    private interface Check {
        boolean ok();
    }

    private static final class TestSettingProxy extends MentionSettingProxy {
        boolean bound() {
            return isBound();
        }
    }

    private static final class RecordingRemoteConfigClient implements IRemoteConfigClient {
        final AtomicInteger getVersionsCalls = new AtomicInteger();
        final AtomicInteger getCalls = new AtomicInteger();
        final AtomicInteger saveCalls = new AtomicInteger();
        final AtomicInteger updateCalls = new AtomicInteger();

        int totalCalls() {
            return getVersionsCalls.get() + getCalls.get() + saveCalls.get() + updateCalls.get();
        }

        @Override
        public Map<String, Long> getVersions(Collection<String> configNames) {
            getVersionsCalls.incrementAndGet();
            return Collections.emptyMap();
        }

        @Override
        public RemoteConfigSnapshot get(String configName) {
            getCalls.incrementAndGet();
            return new RemoteConfigSnapshot(configName, 1L, new JSONObject());
        }

        @Override
        public RemoteConfigValue get(String configName, String key) {
            getCalls.incrementAndGet();
            return new RemoteConfigValue(false, null, 1L);
        }

        @Override
        public RemoteConfigSnapshot save(String configName, JSONObject config) {
            saveCalls.incrementAndGet();
            return new RemoteConfigSnapshot(configName, 1L, config);
        }

        @Override
        public RemoteConfigSnapshot update(String configName, JSONObject delta) {
            updateCalls.incrementAndGet();
            return new RemoteConfigSnapshot(configName, 2L, delta);
        }
    }
}
