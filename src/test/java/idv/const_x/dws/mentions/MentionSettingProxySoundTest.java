package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MentionSettingProxySoundTest {
    private String previousConfigDir;

    @Before
    public void setUp() throws Exception {
        previousConfigDir = System.getProperty("config.dir");
        System.setProperty("config.dir", Files.createTempDirectory("ding-mentions-sound-test").toString());
    }

    @After
    public void tearDown() {
        if (previousConfigDir == null) System.clearProperty("config.dir");
        else System.setProperty("config.dir", previousConfigDir);
    }

    @Test
    public void placeConfigSurvivesRemoteRefreshWhileOtherKeysSynchronize() throws Exception {
        MentionSettingProxy settings = new MentionSettingProxy();
        assertFalse(settings.isImportantSoundEnabled());

        JSONObject config = settings.read();
        config.put(MentionSettingProxy.IMPORTANT_SOUND_ENABLED, true);
        config.put("mainWindowX", 120);
        config.put("mainWindowY", 80);
        config.put("focusX", 300);
        settings.write(config);

        MentionSettingProxy reloaded = new MentionSettingProxy();
        assertTrue(reloaded.isImportantSoundEnabled());
        JSONObject migrated = reloaded.read();
        assertFalse(migrated.containsKey("mainWindowX"));
        assertEquals(120, migrated.getJSONObject(MentionSettingProxy.PLACE_KEY).getIntValue("mainWindowX"));
        assertEquals(300, migrated.getJSONObject(MentionSettingProxy.PLACE_KEY).getIntValue("focusX"));

        JSONObject snapshot = reloaded.synchronizedSnapshot();
        assertTrue(snapshot.getBooleanValue(MentionSettingProxy.IMPORTANT_SOUND_ENABLED));
        assertFalse(snapshot.containsKey(MentionSettingProxy.PLACE_KEY));

        settings.applyRemote(new JSONObject());
        assertFalse(settings.isImportantSoundEnabled());
        assertEquals(120, settings.read().getJSONObject(MentionSettingProxy.PLACE_KEY).getIntValue("mainWindowX"));
    }
}
