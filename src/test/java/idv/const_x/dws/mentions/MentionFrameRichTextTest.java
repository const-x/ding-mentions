package idv.const_x.dws.mentions;

import org.junit.Test;

import javax.swing.JTextPane;
import javax.swing.text.StyledDocument;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;

public class MentionFrameRichTextTest {

    @Test
    public void extractRichMessageContentPreservesTextAfterImagesWithoutDuplication() throws Exception {
        Path tempDir = Files.createTempDirectory("mention-frame-richtext");
        File img1 = Files.write(tempDir.resolve("a.png"), new byte[]{1, 2}).toFile();
        File img2 = Files.write(tempDir.resolve("b.png"), new byte[]{3, 4}).toFile();

        JTextPane pane = new JTextPane();
        StyledDocument doc = pane.getStyledDocument();
        doc.insertString(0, "驱蚊器", null);
        pane.setCaretPosition(doc.getLength());

        MentionFrame.insertInlineImage(pane, img1);
        doc.insertString(pane.getCaretPosition(), "中间文字", pane.getInputAttributes());
        pane.setCaretPosition(doc.getLength());
        MentionFrame.insertInlineImage(pane, img2);
        doc.insertString(pane.getCaretPosition(), "结尾文字", pane.getInputAttributes());

        MentionFrame.RichMessageContent content = MentionFrame.extractRichMessageContent(pane);
        assertEquals(Arrays.asList(img1, img2), content.inlineImages);
        assertEquals(
                "驱蚊器" + DwsCli.imagePlaceholder(0) + "中间文字" + DwsCli.imagePlaceholder(1) + "结尾文字",
                content.text
        );
    }
}
