package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.swing.DefaultListModel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MessageFilterTest {
    private Path configDir;

    @Before
    public void setUp() throws Exception {
        configDir = Files.createTempDirectory("ding-mentions-filter-test");
        Files.createDirectories(configDir.resolve("config"));
        System.setProperty("config.dir", configDir.toString());
    }

    @After
    public void tearDown() {
        System.clearProperty("config.dir");
    }

    @Test
    public void migratesLegacyAtMeOrAllToAllThreeConditions() {
        JSONObject json = new JSONObject();
        json.put("name", "legacy");
        json.put("atMeOrAll", true);

        MessageFilterGroup group = MessageFilterGroup.fromJson(json);

        assertTrue(group.atMe);
        assertTrue(group.singleChat);
        assertTrue(group.atAll);
        assertEquals(MessageFilterGroup.AT_CONDITION_OR, group.atConditionRelation);
        assertNull(group.toJson().get("atMeOrAll"));
        assertEquals(MessageFilterGroup.AT_CONDITION_OR, group.toJson().getString("atConditionRelation"));
        assertEquals(Boolean.TRUE, group.toJson().getBoolean("atMe"));
        assertEquals(Boolean.TRUE, group.toJson().getBoolean("singleChat"));
        assertEquals(Boolean.TRUE, group.toJson().getBoolean("atAll"));
    }

    @Test
    public void mentionConditionsAreOrAndOtherIncludeConditionsRemainAnd() throws Exception {
        JSONObject config = new JSONObject();
        JSONArray ignores = new JSONArray();
        JSONObject group = new JSONObject();
        group.put("name", "mention");
        group.put("atMe", true);
        group.put("singleChat", true);
        group.put("includeKeywords", Collections.singletonList("告警"));
        ignores.add(group);
        config.put("ignores", ignores);
        Files.write(configDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        MessageFilter filter = new MessageFilter(settingProxy, "ignores");
        MentionMessage atMe = message("@我 告警", false, true);
        MentionMessage singleChat = message("告警", true, false);
        MentionMessage neither = message("告警", false, false);
        MentionMessage missingKeyword = message("@我", false, true);

        assertTrue(filter.matches(atMe));
        assertTrue(filter.matches(singleChat));
        assertNull(filter.matchingGroupName(neither));
        assertNull(filter.matchingGroupName(missingKeyword));
    }

    @Test
    public void mentionConditionsCanBeAnd() throws Exception {
        JSONObject config = new JSONObject();
        JSONArray ignores = new JSONArray();
        JSONObject group = new JSONObject();
        group.put("name", "mention");
        group.put("atConditionRelation", MessageFilterGroup.AT_CONDITION_AND);
        group.put("atMe", true);
        group.put("singleChat", true);
        ignores.add(group);
        config.put("ignores", ignores);
        Files.write(configDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        MessageFilter filter = new MessageFilter(settingProxy, "ignores");

        assertNull(filter.matchingGroupName(message("@我", false, true)));
        assertTrue(filter.matches(message("@我", true, true)));
    }

    @Test
    public void serializesAndDefaultsDirectMarkReadFlag() {
        JSONObject defaultJson = new JSONObject();
        defaultJson.put("name", "default");
        MessageFilterGroup defaultGroup = MessageFilterGroup.fromJson(defaultJson);
        assertFalse(defaultGroup.directMarkRead);
        assertNull(defaultGroup.toJson().get("directMarkRead"));

        JSONObject directReadJson = new JSONObject();
        directReadJson.put("name", "direct");
        directReadJson.put("directMarkRead", true);
        MessageFilterGroup directReadGroup = MessageFilterGroup.fromJson(directReadJson);
        assertTrue(directReadGroup.directMarkRead);
        assertEquals(Boolean.TRUE, directReadGroup.toJson().getBoolean("directMarkRead"));
    }

    @Test
    public void reordersRulesAndUpdatesMatchingPriority() throws Exception {
        MessageFilterGroup normal = new MessageFilterGroup("普通忽略", null, null, null,
                Collections.singletonList("告警"), Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.<String>emptyList());
        MessageFilterGroup middle = new MessageFilterGroup("中间规则", null, null, null,
                Collections.singletonList("其他"), Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.<String>emptyList());
        MessageFilterGroup direct = new MessageFilterGroup("直接已读", MessageFilterGroup.AT_CONDITION_OR,
                null, null, null, Collections.singletonList("告警"), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), true);

        List<MessageFilterGroup> editors = new ArrayList<MessageFilterGroup>(Arrays.asList(normal, middle, direct));
        DefaultListModel<MessageFilterGroup> model = new DefaultListModel<MessageFilterGroup>();
        for (MessageFilterGroup item : editors) model.addElement(item);

        // No-op drop adjacent to source index
        assertEquals(0, MentionFrame.moveRuleAtInsertIndex(editors, model, 0, 1));
        // Move "direct" (index 2) to top (insertIndex 0)
        assertEquals(0, MentionFrame.moveRuleAtInsertIndex(editors, model, 2, 0));
        assertEquals(Arrays.asList(direct, normal, middle), editors);
        assertEquals(direct, model.getElementAt(0));

        // Move "direct" (index 0) to bottom (insertIndex 3)
        assertEquals(2, MentionFrame.moveRuleAtInsertIndex(editors, model, 0, 3));
        assertEquals(Arrays.asList(normal, middle, direct), editors);
        assertEquals(direct, model.getElementAt(2));

        // Move "direct" back to top and verify MessageFilter priority follows list order
        MentionFrame.moveRuleAtInsertIndex(editors, model, 2, 0);
        JSONObject config = new JSONObject();
        JSONArray ignores = new JSONArray();
        for (MessageFilterGroup group : editors) ignores.add(group.toJson());
        config.put("ignores", ignores);
        Files.write(configDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        MessageFilter filter = new MessageFilter(settingProxy, "ignores");
        MessageFilterGroup matched = filter.matchingGroup(message("告警心跳", false, false));
        assertEquals("直接已读", matched.displayName());
        assertTrue(matched.directMarkRead);
    }

    @Test
    public void includeConditionsDefaultAndAndSupportOrRelation() throws Exception {
        JSONObject defaultJson = new JSONObject();
        defaultJson.put("name", "include-default");
        MessageFilterGroup defaultGroup = MessageFilterGroup.fromJson(defaultJson);
        assertEquals(MessageFilterGroup.CONDITION_AND, defaultGroup.includeConditionRelation);
        assertEquals(MessageFilterGroup.CONDITION_OR, defaultGroup.excludeConditionRelation);
        assertEquals(MessageFilterGroup.CONDITION_AND, defaultGroup.toJson().getString("includeConditionRelation"));
        assertEquals(MessageFilterGroup.CONDITION_OR, defaultGroup.toJson().getString("excludeConditionRelation"));

        JSONObject config = new JSONObject();
        JSONArray ignores = new JSONArray();
        JSONObject andGroup = new JSONObject();
        andGroup.put("name", "include-and");
        andGroup.put("includeKeywords", Collections.singletonList("告警"));
        andGroup.put("senderNames", Collections.singletonList("张三"));
        andGroup.put("conversationNames", Collections.singletonList("运维群"));
        ignores.add(andGroup);
        config.put("ignores", ignores);
        Files.write(configDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        MessageFilter andFilter = new MessageFilter(settingProxy, "ignores");

        assertTrue(andFilter.matches(message("告警", "张三", "运维群", false, false)));
        assertFalse(andFilter.matches(message("告警", "李四", "运维群", false, false)));

        andGroup.put("includeConditionRelation", MessageFilterGroup.CONDITION_OR);
        Files.write(configDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));
        MentionSettingProxy orProxy = new MentionSettingProxy();
        orProxy.read();
        MessageFilter orFilter = new MessageFilter(orProxy, "ignores");

        assertTrue(orFilter.matches(message("告警", "李四", "其他群", false, false)));
        assertTrue(orFilter.matches(message("普通消息", "张三", "其他群", false, false)));
        assertFalse(orFilter.matches(message("普通消息", "李四", "其他群", false, false)));
    }

    @Test
    public void excludeConditionsDefaultOrAndSupportAndRelation() throws Exception {
        JSONObject config = new JSONObject();
        JSONArray ignores = new JSONArray();
        JSONObject group = new JSONObject();
        group.put("name", "exclude-test");
        group.put("includeKeywords", Collections.singletonList("告警"));
        group.put("excludeKeywords", Collections.singletonList("忽略"));
        group.put("excludeSenderNames", Collections.singletonList("机器人"));
        ignores.add(group);
        config.put("ignores", ignores);
        Files.write(configDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));

        MentionSettingProxy settingProxy = new MentionSettingProxy();
        settingProxy.read();
        MessageFilter defaultOrFilter = new MessageFilter(settingProxy, "ignores");

        assertFalse(defaultOrFilter.matches(message("告警 忽略", "张三", "运维群", false, false)));
        assertFalse(defaultOrFilter.matches(message("告警", "机器人", "运维群", false, false)));
        assertTrue(defaultOrFilter.matches(message("告警", "张三", "运维群", false, false)));

        group.put("excludeConditionRelation", MessageFilterGroup.CONDITION_AND);
        Files.write(configDir.resolve("config/dws-mentions.json"),
                config.toJSONString().getBytes(StandardCharsets.UTF_8));
        MentionSettingProxy andProxy = new MentionSettingProxy();
        andProxy.read();
        MessageFilter andFilter = new MessageFilter(andProxy, "ignores");

        assertTrue(andFilter.matches(message("告警 忽略", "张三", "运维群", false, false)));
        assertTrue(andFilter.matches(message("告警", "机器人", "运维群", false, false)));
        assertFalse(andFilter.matches(message("告警 忽略", "机器人", "运维群", false, false)));
    }

    private MentionMessage message(String text, boolean singleChat, boolean atMe) {
        return message(text, "发送者", "会话", singleChat, atMe);
    }

    private MentionMessage message(String text, String senderName, String conversationName,
                                   boolean singleChat, boolean atMe) {
        return new MentionMessage("id-" + text, "conversation", conversationName, senderName, "sender", text,
                null, singleChat, Boolean.TRUE, atMe);
    }
}
