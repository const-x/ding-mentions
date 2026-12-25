package idv.const_x.dws.mentions;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MentionFrameNotificationTest {
    @Test
    public void onlyNewImportantMessagesTriggerSound() {
        MentionMessage important = message("important", true, "other");
        MentionMessage ordinary = message("ordinary", false, "other");

        assertTrue(MentionFrame.hasNewImportantMessage(Collections.emptyList(),
                Arrays.asList(important, ordinary), "me"));
        assertFalse(MentionFrame.hasNewImportantMessage(Collections.singletonList(important),
                Arrays.asList(important, ordinary), "me"));
        assertFalse(MentionFrame.hasNewImportantMessage(Collections.emptyList(),
                Collections.singletonList(ordinary), "me"));
        assertTrue(MentionFrame.hasNewImportantMessage(Collections.singletonList(ordinary),
                Arrays.asList(ordinary, important), "me"));
    }

    @Test
    public void ownImportantMessagesDoNotTriggerSound() {
        MentionMessage mine = message("mine", true, " me ");
        MentionMessage other = message("other", true, "other");

        assertFalse(MentionFrame.hasNewImportantMessage(Collections.emptyList(),
                Collections.singletonList(mine), "me"));
        assertTrue(MentionFrame.hasNewImportantMessage(Collections.emptyList(),
                Arrays.asList(mine, other), "me"));
        assertTrue(MentionFrame.hasNewImportantMessage(Collections.emptyList(),
                Collections.singletonList(mine), null));
    }

    private MentionMessage message(String id, boolean important, String sender) {
        MentionMessage message = new MentionMessage(id, "conversation", "name", sender, null,
                "text", new Date(), false, true, false);
        message.setImportant(important);
        return message;
    }
}
