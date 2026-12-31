package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.utils.DateUtils;
import idv.const_x.utils.StringExtUtils;
import org.apache.commons.collections4.CollectionUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public class DwsCli {
    private static final long COMMAND_TIMEOUT_SECONDS = 10L;
    private static final long PROCESS_TERMINATION_WAIT_SECONDS = 2L;
    private final String executable;
    private final ExecutorService eventExecutor = Executors.newCachedThreadPool();
    private final ExecutorService commandOutputExecutor = Executors.newCachedThreadPool();
    private volatile Process atMentionConsumer;
    private volatile String profile;

    private SimpleDateFormat listFormatter = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");


    protected DwsCli(String executable) {
        this.executable = resolveExecutable(executable);
    }

    public void setProfile(String profile){
        this.profile = profile;
    }

    public String getProfile() {
        return profile;
    }

    JSONObject listUnreadConversationMessages(ConsoleIOProxy console, List<DwsJson.UnreadConversation> conversations,
                                                    Date listStart, Date listEnd,boolean lookback) throws Exception {
        JSONArray all = new JSONArray();
        JSONObject root = new JSONObject();
        root.put("items", all);

        if (CollectionUtils.isEmpty(conversations)) {
            console.info("没有需要查询的未读会话");
            return root;
        }

        Set<String> messageIds = new HashSet<String>();
        Map<String, DwsJson.UnreadConversation> unreadConversations = new HashMap<String, DwsJson.UnreadConversation>();
        for (DwsJson.UnreadConversation metadata : conversations) {
            String conversationId = metadata.id;
            unreadConversations.put(conversationId, metadata);
        }

        List<Object> args = new ArrayList<Object>();
        args.add("chat"); args.add("message"); args.add("search-advanced");
        args.add("--conversation-ids"); args.add(String.join(",", unreadConversations.keySet()));
        args.add("--start"); args.add(listStart);
        args.add("--end"); args.add(listEnd);
        args.add("--page-all");
        
        if (lookback) {
            args.add("--timeout"); args.add(10);
        }
        console.info("开始批量"+(lookback?"回溯":"搜索")+"未读会话消息: conversations:" + unreadConversations.size());
        JSONObject pageRoot;
        try {
            pageRoot = execute(console, args);
        } catch (DwsCommandException e) {
            if (!e.isTimeout()) throw e;
            console.warning("批量"+(lookback?"回溯":"搜索")+"会话消息超时，已跳过: conversations:" + unreadConversations.size());
            JSONObject timeoutRoot = new JSONObject();
            timeoutRoot.put("items", all);
            return timeoutRoot;
        }
        for (Object item : DwsJson.items(pageRoot)) {
            if (!(item instanceof JSONObject)) continue;
            JSONObject message = (JSONObject) item;
            if (DwsJson.isBeforeCreateTime(message, listFormatter.format(listStart))) continue;
            String conversationId = message.getString("openConversationId");
            if (conversationId == null) conversationId = message.getString("conversationId");
            if (conversationId == null) conversationId = message.getString("conversation_id");
            DwsJson.UnreadConversation metadata = unreadConversations.get(conversationId);
            if (metadata == null) continue;
            addMessage(message, conversationId, metadata, message.getBooleanValue("_atMe"), all, messageIds);
        }
        console.info("批量搜索未读会话消息完成: total:" + all.size());

        return root;
    }

    protected JSONObject searchConversationMessages(ConsoleIOProxy console, DwsJson.UnreadConversation conversation,
                                          Date listEnd, int limit) throws Exception {
        List<Object> args = new ArrayList<Object>();
        args.add("chat"); args.add("message"); args.add("list");
        args.add("--conversation-id"); args.add(conversation.id);
        args.add("--direction"); args.add("older");
        args.add("--time"); args.add(listEnd);
        args.add("--limit"); args.add(String.valueOf(limit));
        
        try {
            return execute(console, args);
        } catch (DwsCommandException e) {
            if (!e.isTimeout()) throw e;
            console.warning("单独搜索会话消息超时，已跳过: " + conversation.name + "("+conversation.id+")");
            JSONObject root = new JSONObject();
            root.put("items", new JSONArray());
            return root;
        }
    }

    JSONObject listAllMessages(ConsoleIOProxy console, Date start, Date end) throws Exception {
        JSONArray all = new JSONArray();
        Set<String> messageIds = new HashSet<String>();
        String cursor = "0";
        while (true) {
            List<Object> args = new ArrayList<Object>();
            args.add("chat"); args.add("message"); args.add("list-all");
            args.add("--start"); args.add(start);
            args.add("--end"); args.add(end);
            args.add("--limit"); args.add("100");
            args.add("--cursor"); args.add(cursor);
            
            JSONObject page = execute(console, args);
            for (Object item : DwsJson.items(page)) {
                if (!(item instanceof JSONObject)) continue;
                JSONObject message = (JSONObject) item;
                String messageId = DwsJson.messageId(message);
                if (messageId == null || !messageIds.add(messageId)) continue;
                all.add(message);
            }
            if (!DwsJson.hasMore(page)) break;
            String nextCursor = DwsJson.nextCursor(page);
            //console.debug("查询当页消息完成: hasMore:" + page.getJSONObject("result").get("hasMore") + " cursor:"+nextCursor);
            if (blank(nextCursor) || nextCursor.equals(cursor)) break;
            cursor = nextCursor;
        }
        console.info("查询当前时间段消息完成: total:" + all.size());
        JSONObject root = new JSONObject();
        root.put("items", all);
        return root;
    }

    JSONObject listDingMessages(ConsoleIOProxy console) throws Exception {
        JSONArray all = new JSONArray();
        Set<String> messageIds = new HashSet<String>();
        String cursor = "0";
        while (true) {
            List<Object> args = new ArrayList<Object>();
            args.add("ding"); args.add("message"); args.add("list");
            args.add("--type"); args.add("UNREAD");
            args.add("--cursor"); args.add(cursor);
            
            JSONObject page = execute(console, args);
            for (Object item : DwsJson.dingMessages(page)) {
                if (!(item instanceof JSONObject)) continue;
                JSONObject message = (JSONObject) item;
                String messageId = DwsJson.dingMessageId(message);
                if (messageId == null || !messageIds.add(messageId)) continue;
                all.add(message);
            }
            if (!DwsJson.hasMore(page)) break;
            String nextCursor = DwsJson.nextCursor(page);
            if (blank(nextCursor) || nextCursor.equals(cursor)) break;
            cursor = nextCursor;
        }
        console.info("查询DING消息完成: total:" + all.size());
        JSONObject root = new JSONObject();
        root.put("items", all);
        return root;
    }

    synchronized JSONObject currentUser(ConsoleIOProxy console) throws Exception {
        List<Object> args = new ArrayList<Object>();
        args.add("contact"); args.add("user"); args.add("current");
        
        return execute(console, args);
    }

    private void addMessage(JSONObject message, String conversationId, DwsJson.UnreadConversation metadata, boolean atMe,
                            JSONArray all, Set<String> messageIds) {
        String messageId = DwsJson.messageId(message);
        if (messageId == null || !messageIds.add(messageId)) return;
        if (!message.containsKey("openConversationId")) message.put("openConversationId", conversationId);
        if (!message.containsKey("title") && metadata.name != null) message.put("title", metadata.name);
        if (metadata.singleChat != null) message.put("_singleChat", metadata.singleChat);
        metadata.unreadPoint = message.getInteger("unreadPoint");
        if (atMe) message.put("_atMe", true);
        all.add(message);
    }

    protected Map<String, DwsJson.UnreadConversation> unreadConversations(ConsoleIOProxy console) throws Exception {
        List<Object> args = new ArrayList<Object>();
        args.add("chat"); args.add("message"); args.add("list-unread-conversations");
        //args.add("--exclude-muted"); args.add("true");
        
        console.info(" ==== 开始轮询未读会话:"+ DateUtils.getNowDateTime() + " ==== ");
        JSONObject root = execute(console,args);
        return DwsJson.unreadConversations(root);
    }

    synchronized void startAtMentionConsumer(ConsoleIOProxy console, Consumer<JSONObject> consumer) throws IOException {
        if (atMentionConsumer != null && atMentionConsumer.isAlive()) return;
        List<String> command = new ArrayList<String>();
        command.add(executable);
        command.add("event"); command.add("consume"); command.add("user_im_message_receive_at");
        command.add("--format"); command.add("ndjson");
        Process process = new ProcessBuilder(command).start();
        atMentionConsumer = process;
        eventExecutor.submit(() -> consumeAtMentionEvents(console, process, consumer));
        eventExecutor.submit(() -> consumeEventErrors(console, process));
    }

    synchronized void stopAtMentionConsumer() {
        if (atMentionConsumer == null) return;
        try { atMentionConsumer.getOutputStream().close(); } catch (IOException ignored) { }
        atMentionConsumer.destroy();
        atMentionConsumer = null;
    }

    void close() {
        stopAtMentionConsumer();
        eventExecutor.shutdownNow();
        commandOutputExecutor.shutdownNow();
    }

    private void consumeAtMentionEvents(ConsoleIOProxy console, Process process, Consumer<JSONObject> consumer) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                JSONObject event = JSON.parseObject(line);
                JSONObject message = DwsJson.atMentionEventMessage(event);
                if (message != null){
                    String string = message.getString("openConversationId");
                    String name = string;
                    if (MentionService.conversationNames.containsKey(string)) {
                        name = MentionService.conversationNames.get(string);
                    }
                    console.info("群聊@我事件:"+message.getString("createTime") + " by:" + message.getString("sender") + " in:" + name + " :" + message.getString("content").substring(0,24));
                    consumer.accept(message);
                }
            }
        } catch (Exception e) {
            console.error("群聊@我事件消费异常: " + e.getMessage());
        } finally {
            synchronized (this) {
                if (atMentionConsumer == process) atMentionConsumer = null;
            }
        }
    }

    private void consumeEventErrors(ConsoleIOProxy console, Process process) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null){
                if (line.startsWith("[event]")) {
                    console.info("群聊@我订阅成功: " + line.substring("[event]".length()).trim());
                } else {
                    console.warning("群聊@我异常: " + line);
                }
            }
        } catch (IOException e) {
            console.error("群聊@我事件状态读取异常: " + e.getMessage());
        }
    }

    void markRead(ConsoleIOProxy console,String conversationId, String messageId) throws Exception {
        List<Object> args = new ArrayList<Object>();
        args.add("chat"); args.add("mark-read");
        args.add("--conversation-id"); args.add(conversationId);
        args.add("--message-id"); args.add(messageId);
        
        execute(console,args);
    }

    void addEmoji(ConsoleIOProxy console, String conversationId, String messageId, String emoji) throws Exception {
        List<Object> args = new ArrayList<Object>();
        args.add("chat"); args.add("message"); args.add("add-emoji");
        args.add("--conversation-id"); args.add(conversationId);
        args.add("--msg-id"); args.add(messageId);
        args.add("--emoji"); args.add(emoji);
        
        execute(console, args);
    }

    protected JSONArray searchGroups(ConsoleIOProxy console, String query) throws Exception {
        if (blank(query)) {
            throw new IllegalArgumentException("群聊搜索关键词不能为空");
        }
        List<Object> args = new ArrayList<Object>();
        args.add("chat"); args.add("search");
        args.add("--query"); args.add(query.trim());
        return DwsJson.items(execute(console, args));
    }

    JSONArray searchUsers(ConsoleIOProxy console, String query) throws Exception {
        if (blank(query)) {
            throw new IllegalArgumentException("人员搜索关键词不能为空");
        }
        List<Object> args = new ArrayList<Object>();
        args.add("contact"); args.add("user"); args.add("search");
        args.add("--query"); args.add(query.trim());
        return DwsJson.items(execute(console, args));
    }

    protected void sendText(ConsoleIOProxy console, boolean group, String target, List<String> atOpenDingTalkIds,
                            String text) throws Exception {
        sendText(console, group, target, false, atOpenDingTalkIds, text, null);
    }

    void sendText(ConsoleIOProxy console, boolean group, String target, boolean useUserId,
                  List<String> atOpenDingTalkIds, String text, String title) throws Exception {
        if (blank(target)) {
            throw new IllegalArgumentException("target must not be blank");
        }
        if (blank(text)) {
            throw new IllegalArgumentException("text must not be blank");
        }
        List<Object> args = new ArrayList<Object>();
        args.add("chat"); args.add("message"); args.add("send");
        if (group) {
            args.add("--group");
        } else {
            args.add(useUserId ? "--user" : "--open-dingtalk-id");
        }
        args.add(target);
        String message = applyGroupMentions(args, group, atOpenDingTalkIds, text);
        args.add("--content");
        args.add(message);
        if (!blank(title)) {
            args.add("--title");
            args.add(title.trim());
        }

        execute(console, args);
    }

    void sendMarkdown(ConsoleIOProxy console, boolean group, String target, List<String> atOpenDingTalkIds,
                      String text, List<File> images) throws Exception {
        if (blank(target)) {
            throw new IllegalArgumentException("target must not be blank");
        }
        String trimmedText = text == null ? "" : text.trim();
        List<File> imageFiles = images == null ? new ArrayList<File>() : images;
        if (trimmedText.isEmpty() && imageFiles.isEmpty()) {
            throw new IllegalArgumentException("text or images must not be empty");
        }
        for (File image : imageFiles) {
            if (image == null || !image.isFile()) {
                throw new IllegalArgumentException("image file must exist");
            }
        }
        Path workDir = Paths.get("").toAbsolutePath().normalize();
        PreparedMarkdown prepared = prepareMarkdownWithImages(workDir, trimmedText, imageFiles);
        try {
            List<Object> args = new ArrayList<Object>();
            args.add("chat"); args.add("+messages-send");
            args.add("--as"); args.add("user");
            args.add("--yes");
            args.add("--ai-tag"); args.add("false");
            args.add(group ? "--group" : "--open-dingtalk-id"); args.add(target);
            String markdown = applyGroupMentions(args, group, atOpenDingTalkIds, prepared.markdown);
            args.add("--markdown");
            args.add(markdown);
            execute(console, args);
        } finally {
            prepared.cleanup();
        }
    }

    private static String applyGroupMentions(List<Object> args, boolean group, List<String> atOpenDingTalkIds,
                                             String text) {
        String message = text == null ? "" : text;
        if (!group || atOpenDingTalkIds == null || atOpenDingTalkIds.isEmpty()) {
            return message;
        }
        boolean atAll = false;
        for (String id : atOpenDingTalkIds) {
            if ("all".equalsIgnoreCase(id)) {
                atAll = true;
                break;
            }
        }
        if (atAll) {
            args.add("--at-all");
            if (!message.contains("<@all>")) {
                message = message.isEmpty() ? "<@all>" : "<@all> " + message;
            }
            return message;
        }
        args.add("--at-open-dingtalk-ids");
        args.add(String.join(",", atOpenDingTalkIds));
        StringBuilder mentions = new StringBuilder();
        for (String id : atOpenDingTalkIds) {
            String token = "<@" + id + ">";
            if (!message.contains(token)) {
                if (mentions.length() > 0) mentions.append(' ');
                mentions.append(token);
            }
        }
        if (mentions.length() > 0) {
            message = message.isEmpty() ? mentions.toString() : mentions + " " + message;
        }
        return message;
    }

    static String imagePlaceholder(int index) {
        return "{{__DWS_IMAGE_" + index + "__}}";
    }

    static PreparedMarkdown prepareMarkdownWithImages(Path workDir, String text, List<File> images) throws IOException {
        Path normalizedWorkDir = workDir.toAbsolutePath().normalize();
        String result = text == null ? "" : text;
        List<Path> tempCopies = new ArrayList<Path>();
        Path tempDir = null;
        if (images != null) {
            for (int i = 0; i < images.size(); i++) {
                File image = images.get(i);
                if (image == null || !image.isFile()) {
                    throw new IllegalArgumentException("image file must exist");
                }
                Path imagePath = image.toPath().toAbsolutePath().normalize();
                String relativePath;
                if (imagePath.startsWith(normalizedWorkDir)) {
                    relativePath = normalizedWorkDir.relativize(imagePath).toString().replace('\\', '/');
                } else {
                    if (tempDir == null) {
                        tempDir = normalizedWorkDir.resolve(".dws-media-tmp");
                        Files.createDirectories(tempDir);
                    }
                    String safeName = UUID.randomUUID().toString().replace("-", "") + "_" + image.getName();
                    Path copied = tempDir.resolve(safeName);
                    Files.copy(imagePath, copied, StandardCopyOption.REPLACE_EXISTING);
                    tempCopies.add(copied);
                    relativePath = normalizedWorkDir.relativize(copied).toString().replace('\\', '/');
                }
                String alt = sanitizeMarkdownAlt(image.getName());
                String markdownImage = "![" + alt + "](" + relativePath + ")";
                String placeholder = imagePlaceholder(i);
                if (result.contains(placeholder)) {
                    result = result.replace(placeholder, markdownImage);
                } else {
                    result = result.isEmpty() ? markdownImage : result + "\n\n" + markdownImage;
                }
            }
        }
        return new PreparedMarkdown(result, tempCopies, tempDir);
    }

    private static String sanitizeMarkdownAlt(String fileName) {
        if (blank(fileName)) return "图片";
        return fileName.replace("[", "").replace("]", "").replace("\r", "").replace("\n", "");
    }

    static final class PreparedMarkdown {
        final String markdown;
        private final List<Path> tempCopies;
        private final Path tempDir;

        private PreparedMarkdown(String markdown, List<Path> tempCopies, Path tempDir) {
            this.markdown = markdown;
            this.tempCopies = tempCopies;
            this.tempDir = tempDir;
        }

        void cleanup() {
            for (Path tempCopy : tempCopies) {
                try {
                    Files.deleteIfExists(tempCopy);
                } catch (IOException ignored) {
                }
            }
            if (tempDir != null) {
                try {
                    Files.deleteIfExists(tempDir);
                } catch (IOException ignored) {
                }
            }
        }
    }

    void reply(ConsoleIOProxy console, String conversationId, String messageId, String senderOpenDingTalkId, String text,boolean singleChat) throws Exception {
        List<Object> replyArgs = new ArrayList<Object>();
        replyArgs.add("chat"); replyArgs.add("message"); replyArgs.add("reply");
        replyArgs.add("--conversation-id"); replyArgs.add(conversationId);
        replyArgs.add("--ref-msg-id"); replyArgs.add(messageId);
        replyArgs.add("--ref-sender"); replyArgs.add(senderOpenDingTalkId);
        replyArgs.add("--ai-tag"); replyArgs.add("false");
        if (!singleChat) {
            replyArgs.add("--at-open-dingtalk-ids"); replyArgs.add(senderOpenDingTalkId);
            String mentions = "<@" + senderOpenDingTalkId + "> "+ text;
            replyArgs.add("--content"); replyArgs.add(mentions);
        }else {
            replyArgs.add("--content"); replyArgs.add(text);
        }
        execute(console, replyArgs);

    }

    void sendFile(ConsoleIOProxy console, boolean singleChat, String conversationId, String openDingTalkId, File file)
            throws Exception {
        if (file == null || !file.isFile()) {
            throw new IllegalArgumentException("file must exist");
        }
        List<Object> args = new ArrayList<Object>();
        args.add("chat"); args.add("message"); args.add("send");
        if (singleChat && !blank(openDingTalkId)) {
            args.add("--open-dingtalk-id"); args.add(openDingTalkId);
        } else if (!blank(conversationId)) {
            args.add("--conversation-id"); args.add(conversationId);
        } else {
            throw new IllegalArgumentException("conversationId or openDingTalkId must not be blank");
        }
        args.add("--msg-type"); args.add("file");
        args.add("--file"); args.add(file.getAbsolutePath());
        args.add("--ai-tag"); args.add("false");
        execute(console, args);
    }

    void downloadMedia(ConsoleIOProxy console, String resourceId, String messageId, String openConversationId, File output)
            throws Exception {
        List<String> args = new ArrayList<String>();
        args.add("chat"); args.add("message"); args.add("download-media");
        args.add("--type"); args.add("mediaId");
        args.add("--resource-id"); args.add(resourceId);
        args.add("--message-id"); args.add(messageId);
        args.add("--open-conversation-id"); args.add(openConversationId);
        args.add("--output"); args.add(output.getPath());
        List<String> command = new ArrayList<String>();
        if (!blank(profile)) {
            args.add("--profile");
            args.add(profile);
        }
        command.add(executable);
        command.addAll(args);
        CommandResult result = runCommand(command);
        if (result.exitCode != 0) {
            String detail = blank(result.output) ? result.errorOutput : result.output;
            throw new IOException("dws 下载媒体失败(exit=" + result.exitCode + "): " + detail);
        }
        if (!output.isFile()) {
            throw new IOException("dws 下载媒体未生成文件: " + output.getAbsolutePath() + " 输出: " + result.output);
        }
    }

    protected String resolveUserIdByOpenDingTalkId(ConsoleIOProxy console, String openDingTalkId) throws Exception {
        if (blank(openDingTalkId)) {
            return null;
        }
        List<Object> args = new ArrayList<Object>();
        args.add("contact");
        args.add("user");
        args.add("get-by-open-dingtalk-id");
        args.add("--id");
        args.add(openDingTalkId.trim());
        JSONObject root = execute(console != null ? console : ConsoleIOProxy.getInstance(), args);
        if (root == null) {
            return null;
        }
        String userId = root.getString("user_id");
        if (blank(userId)) {
            userId = root.getString("userId");
        }
        return blank(userId) ? null : userId.trim();
    }

    private static boolean blank(String value) { return value == null || value.trim().isEmpty(); }

    private JSONObject execute(ConsoleIOProxy console,List<Object> args) throws Exception {
        List<String> command = new ArrayList<String>();
        //args.add("--debug");

        if (!args.contains("--profile")) {
            if (!blank(profile)) {
                args.add("--profile");
                args.add(profile);
            }
        }
        if (!args.contains("--timeout")) {
            args.add("--timeout");args.add(COMMAND_TIMEOUT_SECONDS);
        }
        if (!args.contains("--format")) {
            args.add("--format"); args.add("json");
        }

        command.add(executable);
        StringBuilder s =  new StringBuilder("dws");
        for (Object arg : args) {
            if (arg instanceof Date) {
                String format = listFormatter.format((Date) arg);
                command.add(format);
                s.append(" '").append(format).append("'");
            }else {
                command.add(String.valueOf(arg));
                s.append(" ").append(arg);
            }
        }
        String collect = command.stream().map(String::valueOf).collect(Collectors.joining(" "));
        console.debug("开始执行:" + s.toString());
        long start = System.currentTimeMillis();
        CommandResult result;
        try {
            result = runCommand(command);
            console.debug("dws进程结束，耗时:" + (System.currentTimeMillis() - start)
                    + "ms，exit:" + result.exitCode + "，输出长度:" + result.output.length());
        } catch (Exception e) {
            console.error("dws进程执行异常，耗时:" + (System.currentTimeMillis() - start)
                    + "ms，命令:" + s + "，异常:" + e);
            throw e;
        }
        String output = result.output;
        if (!blank(result.errorOutput)) {
            console.debug("dws标准错误输出:" + result.errorOutput);
        }
        try {
            if (result.exitCode != 0) {
                String errorSource = blank(output) ? result.errorOutput : output;
                JSONObject response = tryParseJsonObject(errorSource);
                if (response != null && response.getJSONObject("error") != null) {
                    JSONObject error = response.getJSONObject("error");
                    String message = error.getString("message");
                    throw new DwsCommandException(blank(message) ? error.toJSONString() : message);
                }
                throw new DwsCommandException(errorSource);
            }
            JSONObject response = parseJsonResponse(output);
            if (response.containsKey("success") && !response.getBooleanValue("success")) throw new DwsCommandException(output);
            return response;
        } catch (Exception e) {
            console.error("dws返回JSON解析失败，输出长度:" + output.length() + "，异常:" + e);
            if (e instanceof DwsCommandException) throw e;
            throw new IOException("dws 返回不是有效 JSON: " + output, e);
        }
    }

    static JSONObject parseJsonResponse(String output) {
        if (blank(output)) {
            throw new IllegalArgumentException("dws 返回为空");
        }
        String trimmed = output.trim();
        if (trimmed.startsWith("{")) {
            return JSON.parseObject(trimmed);
        }
        int jsonStart = trimmed.indexOf('{');
        if (jsonStart > 0) {
            return JSON.parseObject(trimmed.substring(jsonStart));
        }
        return JSON.parseObject(trimmed);
    }

    private static JSONObject tryParseJsonObject(String text) {
        if (blank(text)) return null;
        try {
            return parseJsonResponse(text);
        } catch (Exception ignored) {
            return null;
        }
    }

    private CommandResult runCommand(List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).start();
        Future<String> outputFuture = commandOutputExecutor.submit(() -> readStream(process.getInputStream()));
        Future<String> errorFuture = commandOutputExecutor.submit(() -> readStream(process.getErrorStream()));
        try {
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                terminateProcess(process);
                String output = getOutput(outputFuture, PROCESS_TERMINATION_WAIT_SECONDS);
                String errorOutput = getOutput(errorFuture, PROCESS_TERMINATION_WAIT_SECONDS);
                String detail = blank(output) ? errorOutput : output;
                throw new DwsCommandException("dws 命令超时(" + COMMAND_TIMEOUT_SECONDS + "秒): " + detail);
            }
            return new CommandResult(
                    process.exitValue(),
                    getOutput(outputFuture, PROCESS_TERMINATION_WAIT_SECONDS),
                    getOutput(errorFuture, PROCESS_TERMINATION_WAIT_SECONDS));
        } finally {
            try { process.getOutputStream().close(); } catch (IOException ignored) { }
            if (process.isAlive()) terminateProcess(process);
            outputFuture.cancel(true);
            errorFuture.cancel(true);
        }
    }

    private String getOutput(Future<String> outputFuture, long timeoutSeconds) throws IOException {
        try {
            return outputFuture.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            outputFuture.cancel(true);
            return "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("读取 dws 输出被中断", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException("读取 dws 输出失败", cause);
        }
    }

    private void terminateProcess(Process process) {
        try { process.getOutputStream().close(); } catch (IOException ignored) { }
        process.destroy();
        try {
            if (process.waitFor(PROCESS_TERMINATION_WAIT_SECONDS, TimeUnit.SECONDS)) return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (process.isAlive()) {
            process.destroyForcibly();
            try { process.waitFor(PROCESS_TERMINATION_WAIT_SECONDS, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private static final class CommandResult {
        private final int exitCode;
        private final String output;
        private final String errorOutput;

        private CommandResult(int exitCode, String output, String errorOutput) {
            this.exitCode = exitCode;
            this.output = output;
            this.errorOutput = errorOutput;
        }
    }

    private String readStream(java.io.InputStream stream) throws IOException {
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (output.length() > 0) output.append('\n');
                output.append(line);
            }
        }
        return output.toString();
    }

    private String resolveExecutable(String configuredExecutable) {
        try {
            File launcher = new File(configuredExecutable).getCanonicalFile();
            File moduleDirectory = launcher.getParentFile() == null ? null : launcher.getParentFile().getParentFile();
            if (moduleDirectory != null) {
                String binaryName = System.getProperty("os.name").toLowerCase().contains("win") ? "dws.exe" : "dws";
                File binary = new File(new File(moduleDirectory, "vendor"), binaryName);
                if (binary.isFile() && binary.canExecute()) return binary.getPath();
            }
        } catch (IOException ignored) {
            // The configured executable may already be the native dws binary.
        }
        return configuredExecutable;
    }

    private boolean isExcludedConversation(String conversationName, List<String> excludedNames) {
        if (conversationName == null) return false;
        String normalizedName = conversationName.toLowerCase();
        for (String excludedName : excludedNames) {
            if (normalizedName.contains(excludedName.toLowerCase())) return true;
        }
        return false;
    }

    private static class DwsCommandException extends IOException {
        DwsCommandException(String output) { super("dws 命令失败: " + output); }

        boolean isTimeout() {
            return getMessage().toLowerCase().contains("timeout") || getMessage().contains("超时");
        }
    }

    public static void main(String[] args) throws Exception {
        Date queryEnd = new Date();
        Date queryStart = new Date(queryEnd.getTime() - 10 * 60L * 1000L);
        ConsoleIOProxy consoleConsoleIOProxy = ConsoleIOProxy.getInstance();
        consoleConsoleIOProxy.setLevel(ConsoleIOProxy.INFO_LEVEL_DEBUG);
        System.out.println(new DwsCli("dws").listAllMessages(consoleConsoleIOProxy, queryStart, queryEnd).toJSONString());
    }
}
