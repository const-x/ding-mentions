package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.file.Files;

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
    public void soundIsOffByDefaultAndLocalSettingSurvivesRemoteRefresh() throws Exception {
        MentionSettingProxy settings = new MentionSettingProxy();
        assertFalse(settings.isImportantSoundEnabled());

        JSONObject config = settings.read();
        config.put(MentionSettingProxy.IMPORTANT_SOUND_ENABLED, true);
        settings.write(config);

        assertTrue(new MentionSettingProxy().isImportantSoundEnabled());
        settings.applyRemote(new JSONObject());
        assertTrue(settings.isImportantSoundEnabled());
    }
}
