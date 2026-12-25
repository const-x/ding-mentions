package idv.const_x.dws.mentions;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MentionMessageStatusTest {
    @Test
    public void displaysViewedRepliedAndPinnedStatesTogether() {
        MentionMessage message = new MentionMessage("id", "conversation", "会话", "发送者", "sender",
                "内容", null, false, Boolean.TRUE, false);

        assertEquals("", message.getDisplayStatus());
        assertFalse(message.isViewed());
        assertFalse(message.isReplied());

        message.markViewed();
        assertEquals("已读", message.getDisplayStatus());
        assertEquals(Boolean.TRUE, message.getUnread());

        message.markReplied();
        assertEquals("已回、已读", message.getDisplayStatus());

        message.setPinned(true);
        assertEquals("已钉住、已回、已读", message.getDisplayStatus());
        message.setPinned(false);
        assertEquals("已回、已读", message.getDisplayStatus());
        assertTrue(message.isViewed());
        assertTrue(message.isReplied());
    }
}
