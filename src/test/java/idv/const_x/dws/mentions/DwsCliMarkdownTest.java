package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DwsCliMarkdownTest {

    @Test
    public void prepareMarkdownUsesRelativePathForInWorkspaceImageAndCopiesExternalImage() throws Exception {
        Path workDir = Files.createTempDirectory("dws-cli-work");
        Path externalDir = Files.createTempDirectory("dws-cli-ext");
        File inside = Files.write(Files.createDirectories(workDir.resolve("images")).resolve("in.png"),
                new byte[]{1, 2}).toFile();
        File outside = Files.write(externalDir.resolve("out[1].jpg"), new byte[]{3, 4}).toFile();

        DwsCli.PreparedMarkdown prepared = DwsCli.prepareMarkdownWithImages(
                workDir, "请查看以下图片", Arrays.asList(inside, outside));

        String[] lines = prepared.markdown.split("\n\n");
        assertEquals(3, lines.length);
        assertEquals("请查看以下图片", lines[0]);
        assertEquals("![in.png](images/in.png)", lines[1]);
        assertTrue(lines[2].startsWith("![out1.jpg](.dws-media-tmp/"));
        assertTrue(lines[2].endsWith("_out[1].jpg)"));
        assertTrue(Files.exists(workDir.resolve(".dws-media-tmp")));

        prepared.cleanup();
        assertFalse(Files.exists(workDir.resolve(".dws-media-tmp")));
        assertTrue(inside.exists());
        assertTrue(outside.exists());
    }

    @Test
    public void prepareMarkdownPreservesInlineImageOrderViaPlaceholders() throws Exception {
        Path workDir = Files.createTempDirectory("dws-cli-work-inline");
        File img1 = Files.write(Files.createDirectories(workDir.resolve("images")).resolve("first.png"),
                new byte[]{1, 2}).toFile();
        File img2 = Files.write(workDir.resolve("images").resolve("second.png"),
                new byte[]{3, 4}).toFile();

        String raw = "第一段文字\n" + DwsCli.imagePlaceholder(0) + "\n中间文字\n" + DwsCli.imagePlaceholder(1) + "\n结尾文字";
        DwsCli.PreparedMarkdown prepared = DwsCli.prepareMarkdownWithImages(workDir, raw, Arrays.asList(img1, img2));

        assertEquals("第一段文字\n![first.png](images/first.png)\n中间文字\n![second.png](images/second.png)\n结尾文字",
                prepared.markdown);
        prepared.cleanup();
    }

    @Test(expected = IllegalArgumentException.class)
    public void prepareMarkdownRejectsMissingImageFile() throws Exception {
        Path workDir = Files.createTempDirectory("dws-cli-work-missing");
        File missing = workDir.resolve("not-found.png").toFile();
        DwsCli.prepareMarkdownWithImages(workDir, "hi", Collections.singletonList(missing));
    }

    @Test
    public void parseJsonResponseStripsLeadingWarnLog() {
        String raw = "2026/12/24 16:03:29 WARN DWS 灰度 Skill 同步失败 error=\"permission denied\"{\"result\":{\"ok\":true},\"success\":true}";
        JSONObject parsed = DwsCli.parseJsonResponse(raw);
        assertTrue(parsed.getBooleanValue("success"));
        assertTrue(parsed.getJSONObject("result").getBooleanValue("ok"));
    }
}
