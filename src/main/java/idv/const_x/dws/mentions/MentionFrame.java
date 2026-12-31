package idv.const_x.dws.mentions;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.mcp.MentionMcpHttpServer;
import idv.const_x.utils.OSUtils;

import javax.imageio.ImageIO;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.DropMode;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.Scrollable;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import javax.swing.text.StyledEditorKit;
import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.io.File;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class MentionFrame extends JFrame {
    private static final int FOCUS_WIDTH = 340;
    private static final int FOCUS_HEIGHT = 50;
    private static final int FOCUS_POPUP_GAP = 4;
    private static final int FOCUS_POPUP_MAX_BODY_HEIGHT = 260;
    private static final int FOCUS_LIST_MAX_BODY_HEIGHT = 340;
    private static final String MAIN_TAB_TITLE = "关注消息";
    private static final String UNIMPORTANT_TAB_TITLE = "忽略消息";
    private static final Pattern MEDIA_OR_URL_PATTERN = Pattern.compile("(\\[图片消息]\\(mediaId=([^\\)]+)\\))|(https?://[^\\s<>()\\[\\]{}\\\"']+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MARKDOWN_LINK_PATTERN = Pattern.compile("\\[([^\\]]+)\\]\\((https?://[^\\s)]+)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern BOLD_PATTERN = Pattern.compile("\\*\\*(.+?)\\*\\*");
    private static final String URL_ATTRIBUTE = "url";
    private static final String MEDIA_ID_ATTRIBUTE = "mediaId";
    private static final String MEDIA_FILE_ATTRIBUTE = "mediaFile";
    private static final String INLINE_IMAGE_FILE_ATTRIBUTE = "inlineImageFile";
    private static final String INLINE_IMAGE_PLACEHOLDER_CHAR = "\uFFFC";
    private static final Icon MEDIA_PLACEHOLDER_ICON = new PlaceholderIcon();
    private final MentionService service;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService refreshExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService mediaExecutor = Executors.newCachedThreadPool();
    private final ExecutorService soundExecutor = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "mention-notification-sound");
        thread.setDaemon(true);
        return thread;
    });
    private final MessageModel model = new MessageModel();
    private final MessageModel unimportantModel = new MessageModel();
    private final Map<String, Integer> mediaOccurrenceCounts = new HashMap<String, Integer>();
    private final Map<String, Set<String>> mediaConversationIds = new HashMap<String, Set<String>>();
    private final Set<String> countedMediaMessageIds = new HashSet<String>();
    private JTable messageTable;
    private JTable unimportantMessageTable;
    private JTabbedPane messageTabs;
    private final MentionLogBuffer logBuffer = new MentionLogBuffer();
    private final JTextArea atUserNames = filterInput();
    private final JTextArea unreadConversationNames = filterInput();
    private final List<FilterGroupEditor> ignoreEditors = new ArrayList<FilterGroupEditor>();
    private final List<FilterGroupEditor> importantEditors = new ArrayList<FilterGroupEditor>();
    private final JTextField lookback = new JTextField("60");
    private final JTextField pollingInterval = new JTextField("60");
    private final JTextField wechatAppId = new JTextField(120);
    private final JTextField wechatAppSecret = new JTextField(120);
    private final JTextField wechatOpenId = new JTextField(120);
    private final JTextField wechatTemplateId = new JTextField(120);
    private final JTextField wechatEnvId = new JTextField(120);
    private final JButton resolveWechatOpenId = new JButton("获取 OpenID");
    private final JCheckBox messagePushEnabled = new JCheckBox("启用微信消息推送");
    private final JCheckBox importantSoundEnabled = new JCheckBox("重要消息提示音");
    private final JCheckBox listenGroupMention = new JCheckBox("监听@我消息(建议仅轮询时间间隔较大时开启)");
    private final JCheckBox backgroundHookEnabled = new JCheckBox("是否开启后台mcp服务");
    private final JTextField mcpPort = new JTextField(String.valueOf(MentionMcpHttpServer.DEFAULT_PORT));
    private final JCheckBox personalAssistantEnabled = new JCheckBox("是否启动个人助理");
    private final JTextField personalAssistantConversationName = new JTextField(120);
    private final JTextField personalAssistantBotName = new JTextField(120);
    private final JTextField personalAssistantWebhookUrl = new JTextField(120);
    private final JTextField personalAssistantWebhookSecret = new JTextField(120);
    private final JLabel status = new JLabel("未启动");
    private final JButton start = new JButton("开始轮询");
    private final JButton refresh = new JButton("立即刷新");
    private final JButton markRead = new JButton("已读并移除");
    private final JButton markAllRead = new JButton("一键移除");
    private final JButton clearRead = new JButton("清空已读");
    private final JButton pin = new JButton("钉住/取消");
    private final JButton logs = new JButton("日志");
    private final JButton configuration = new JButton("配置");
    private final JButton focus = new JButton("专注模式");
    private final JButton quickSend = new JButton("快捷发送");
    private final JPanel normalContent = new JPanel(new BorderLayout());
    private final JPanel focusContent = new JPanel(new BorderLayout());
    private final JPanel focusCountPanel = new JPanel(new GridBagLayout());
    private final JLabel focusUnreadLabel = new JLabel("未读 0");
    private final JLabel focusImportantLabel = new JLabel(" [ ⚠ 0 ]");
    private final JLabel focusSeparatorLabel = new JLabel("｜");
    private final JLabel focusIgnoredLabel = new JLabel("忽略 0");
    private final JLabel focusPausedLabel = new JLabel("");
    private final JButton focusStart = new JButton("开始轮询");
    private final JButton focusClearRead = new JButton("清空已读");
    private final JButton focusMarkIgnoredRead = new JButton("清空忽略");
    private final JButton focusMarkAllRead = new JButton("清空所有");
    private final JButton focusCloseApp = new JButton("X");
    private final JPanel focusImportantContent = new JPanel(new BorderLayout(0, 6));
    private final JLabel focusImportantTitle = new JLabel();
    private final JButton focusImportantClose = new JButton("×");
    private final JTextArea focusImportantBody = new JTextArea();
    private JScrollPane focusImportantScroll;
    private JPanel focusImportantHeader;
    private JDialog focusImportantPopup;
    private final JPanel focusListContent = new JPanel(new BorderLayout(0, 6));
    private final JLabel focusListTitle = new JLabel();
    private final JButton focusListClose = new JButton("×");
    private final JPanel focusListItemsPanel = new JPanel();
    private JScrollPane focusListScroll;
    private JPanel focusListHeader;
    private JDialog focusListPopup;
    private Boolean activeFocusListUnimportant;
    private String currentFocusImportantMessageId;
    private String dismissedFocusImportantMessageId;
    private MessageDetailView messageDetailView;
    private JFrame focusWindow;
    private ScheduledFuture<?> pollingTask;
    private final AtomicBoolean refreshInProgress = new AtomicBoolean();
    private JDialog configurationDialog;
    private JDialog logDialog;
    private final MentionSettingProxy settingProxy;
    private final MentionSettingProxy.ConfigChangeListener settingChangeListener;
    private volatile boolean running;
    private boolean focusMode;
    private boolean refreshingTableSelection;
    private Point compactDragOffset;
    private boolean compactDragged;
    private int focusX = -1;
    private int focusY = -1;
    private int savedFocusX = -1;
    private int savedFocusY = -1;
    private boolean focusLocationSaved;
    private String lastSelectedMessageId;
    private String lastUnimportantSelectedMessageId;

    private final ConsoleIOProxy console;
    private Runnable commitIgnoreFilters = new Runnable() { @Override public void run() { } };
    private Runnable commitImportantFilters = new Runnable() { @Override public void run() { } };

    public MentionFrame(MentionService service, MentionSettingProxy settingProxy) throws Exception {
        super("钉钉消息提醒");
        console = ConsoleIOProxy.getInstance("UTF-8", logBuffer.createPrintStream(), logBuffer.createPrintStream());
        console.setLevel(ConsoleIOProxy.INFO_LEVEL_DEBUG);
        this.service = service;
        this.settingProxy = settingProxy;
        this.settingChangeListener = this::onConfigChange;
        resolveWechatOpenId.addActionListener(e -> resolveWechatOpenId());
        service.init(console);
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                confirmClose();
            }
        });
        setSize(1200, 750);
        setMinimumSize(new Dimension(1100, 650));
        setLocationByPlatform(true);
        loadSettings();
        buildUi();
        settingProxy.addConfigChangeListener(settingChangeListener);
        updateStartStyle();
    }

    private void buildUi() {
        setContentPane(normalContent);
        messageDetailView = new MessageDetailView();
        messageTable = createMessageTable(model);
        unimportantMessageTable = createMessageTable(unimportantModel);
        messageTabs = new JTabbedPane();
        messageTabs.addTab(mainTabTitle(), new JScrollPane(messageTable));
        messageTabs.addTab(unimportantTabTitle(), new JScrollPane(unimportantMessageTable));
        messageTabs.addChangeListener(e -> {
            messageDetailView.setMessage(selected(currentTable()));
            updateTabStyles();
        });
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT));

        updateStartStyle();

        actions.add(start); actions.add(refresh); actions.add(markRead); actions.add(markAllRead); actions.add(clearRead); actions.add(pin); actions.add(logs);
        actions.add(configuration); actions.add(quickSend); actions.add(focus);  actions.add(status);
        start.addActionListener(e -> togglePolling());
        refresh.addActionListener(e -> refreshAsync());
        markRead.addActionListener(e -> markReadAsync(currentTable()));
        markAllRead.addActionListener(e -> removeAllAsync(currentTable()));
        clearRead.addActionListener(e -> clearReadAsync(currentTable()));
        pin.addActionListener(e -> togglePinnedAsync(currentTable()));
        logs.addActionListener(e -> showLogDialog());
        configuration.addActionListener(e -> refreshConfigAndShowDialog());
        focus.addActionListener(e -> enterFocusMode());
        quickSend.addActionListener(e -> showQuickSendDialog());
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, messageTabs, messageDetailView.panel);
        split.setResizeWeight(0.74);
        split.setContinuousLayout(true);
        split.setOneTouchExpandable(true);
        normalContent.add(split, BorderLayout.CENTER);
        normalContent.add(actions, BorderLayout.SOUTH);
        buildFocusContent();
        updateMessageIndicators();
        messageDetailView.setMessage(selected(currentTable()));
        updateTabStyles();
        SwingUtilities.invokeLater(() -> split.setDividerLocation(0.74));
    }

    private void confirmClose() {
        Component parent = focusMode && focusWindow != null && focusWindow.isVisible() ? focusWindow : this;
        if (showCloseConfirmDialog(parent) == JOptionPane.YES_OPTION) dispose();
    }

    int showCloseConfirmDialog(Component parent) {
        return JOptionPane.showConfirmDialog(parent, "确定关闭消息提醒吗？", "确认关闭",
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
    }

    private void buildFocusContent() {
        focusContent.setBackground(new Color(33, 37, 41));
        focusContent.setBorder(BorderFactory.createLineBorder(new Color(97, 97, 97)));

        Font focusFont = new Font(Font.SANS_SERIF, Font.BOLD, 14);
        JLabel[] countLabels = {focusUnreadLabel, focusImportantLabel, focusSeparatorLabel, focusIgnoredLabel, focusPausedLabel};
        JPanel countRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        countRow.setOpaque(false);
        for (JLabel label : countLabels) {
            label.setFont(focusFont);
            label.setForeground(Color.WHITE);
            countRow.add(label);
        }
        focusUnreadLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        focusUnreadLabel.setToolTipText("点击查看关注(未读)消息列表");
        focusIgnoredLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        focusIgnoredLabel.setToolTipText("点击查看忽略消息列表");

        focusCountPanel.setOpaque(false);
        focusCountPanel.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 2));
        focusCountPanel.add(countRow);
        focusContent.add(focusCountPanel, BorderLayout.CENTER);

        configureCompactFocusButton(focusStart, "开始/暂停定时轮询", this::togglePolling);
        configureCompactFocusButton(focusClearRead, "清空关注与忽略列表中所有已读或已回消息（已钉住消息除外）",
                this::clearAllReadAndRepliedAsync);
        configureCompactFocusButton(focusMarkIgnoredRead, "将忽略消息全部标记为已读（已钉住消息除外）",
                () -> removeAllAsync(unimportantMessageTable));
        configureCompactFocusButton(focusMarkAllRead, "将关注与忽略消息全部标记为已读（已钉住消息除外）",
                this::markAllMessagesReadAsync);
        updateStartStyle();

        JPanel buttonGrid = new JPanel(new GridLayout(2, 2, 2, 2));
        buttonGrid.setOpaque(false);
        buttonGrid.add(focusStart);
        buttonGrid.add(focusMarkIgnoredRead);
        buttonGrid.add(focusClearRead);
        buttonGrid.add(focusMarkAllRead);

        JPanel focusActions = new JPanel(new GridBagLayout());
        focusActions.setOpaque(false);
        focusActions.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 2));
        focusActions.add(buttonGrid);

        focusCloseApp.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        focusCloseApp.setForeground(Color.WHITE);
        focusCloseApp.setContentAreaFilled(false);
        focusCloseApp.setOpaque(false);
        focusCloseApp.setBorder(BorderFactory.createEmptyBorder(1, 4, 1, 4));
        focusCloseApp.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        focusCloseApp.setFocusable(false);
        focusCloseApp.setToolTipText("退出程序");
        focusCloseApp.addActionListener(e -> confirmClose());

        JPanel focusCloseWrapper = new JPanel(new BorderLayout());
        focusCloseWrapper.setOpaque(false);
        focusCloseWrapper.setBorder(BorderFactory.createEmptyBorder(1, 0, 0, 2));
        focusCloseWrapper.add(focusCloseApp, BorderLayout.NORTH);

        JPanel focusEast = new JPanel(new BorderLayout(2, 0));
        focusEast.setOpaque(false);
        focusEast.add(focusActions, BorderLayout.CENTER);
        focusEast.add(focusCloseWrapper, BorderLayout.EAST);
        focusContent.add(focusEast, BorderLayout.EAST);

        MouseAdapter mouseAdapter = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent event) {
                compactDragOffset = event.getPoint();
                compactDragged = false;
            }
            @Override public void mouseDragged(MouseEvent event) {
                compactDragged = true;
                Window window = SwingUtilities.getWindowAncestor(focusContent);
                if (window != null) {
                    window.setLocation(event.getXOnScreen() - compactDragOffset.x, event.getYOnScreen() - compactDragOffset.y);
                    positionFocusPopups();
                }
            }
            @Override public void mouseReleased(MouseEvent event) {
                Window window = SwingUtilities.getWindowAncestor(focusContent);
                if (window != null) {
                    focusX = window.getX();
                    focusY = window.getY();
                    positionFocusPopups();
                }
                saveFocusLocationIfChanged();
            }
            @Override public void mouseClicked(MouseEvent event) {
                if (compactDragged || !SwingUtilities.isLeftMouseButton(event)) return;
                Object source = event.getSource();
                if (source == focusUnreadLabel && event.getClickCount() == 1) {
                    toggleFocusListPopup(false);
                    return;
                }
                if (source == focusIgnoredLabel && event.getClickCount() == 1) {
                    toggleFocusListPopup(true);
                    return;
                }
                if (source != focusUnreadLabel && source != focusIgnoredLabel && event.getClickCount() == 2) {
                    exitFocusMode();
                }
            }
        };
        focusContent.addMouseListener(mouseAdapter);
        focusContent.addMouseMotionListener(mouseAdapter);
        focusCountPanel.addMouseListener(mouseAdapter);
        focusCountPanel.addMouseMotionListener(mouseAdapter);
        countRow.addMouseListener(mouseAdapter);
        countRow.addMouseMotionListener(mouseAdapter);
        for (JLabel label : countLabels) {
            label.addMouseListener(mouseAdapter);
            label.addMouseMotionListener(mouseAdapter);
        }
    }

    private static void configureCompactFocusButton(JButton button, String toolTip, Runnable action) {
        button.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        button.setForeground(new Color(33, 37, 41));
        button.setBackground(new Color(242, 245, 248));
        button.setOpaque(true);
        button.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(140, 148, 158)),
                BorderFactory.createEmptyBorder(1, 4, 1, 4)));
        button.setFocusable(false);
        button.setToolTipText(toolTip);
        button.addActionListener(e -> action.run());
    }

    private static JTextArea filterInput() {
        JTextArea input = new JTextArea(2, 16);
        input.setLineWrap(true);
        input.setWrapStyleWord(true);
        return input;
    }

    private static JTextPane messageDetail(Consumer<String> statusUpdater) {
        JTextPane detail = new JTextPane();
        detail.setEditable(false);
        detail.setBackground(new Color(233, 233, 233));
        detail.setCursor(Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR));
        detail.addMouseMotionListener(new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent event) {
                detail.setCursor(urlAt(detail, event.getPoint()) == null && mediaIdAt(detail, event.getPoint()) == null
                        ? Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR)
                        : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            }
        });
        detail.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                String url = urlAt(detail, event.getPoint());
                if (url != null) {
                    openUrl(url, statusUpdater);
                    return;
                }
                showMediaAt(detail, event.getPoint(), statusUpdater);
            }
        });
        return detail;
    }

    private static List<String> setMessageDetail(JTextPane detail, MentionMessage value, Map<String, String> mediaErrors) {
        StyledDocument document = detail.getStyledDocument();
        String content = value == null || value.getText() == null ? "" : value.getText().replace("\r\n", "\n").replace('\r', '\n');
        List<String> mediaIds = new ArrayList<String>();
        try {
            document.remove(0, document.getLength());
            String[] lines = content.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                renderRichLine(document, lines[i], value, mediaIds, mediaErrors);
                if (i < lines.length - 1) {
                    document.insertString(document.getLength(), "\n", null);
                }
            }
            detail.setCaretPosition(0);
        } catch (BadLocationException e) {
            throw new IllegalStateException("消息详情渲染失败", e);
        }
        return mediaIds;
    }

    private static void renderRichLine(StyledDocument document, String line, MentionMessage value,
                                       List<String> mediaIds, Map<String, String> mediaErrors) throws BadLocationException {
        String content = line == null ? "" : line;
        MutableAttributeSet baseStyle = new SimpleAttributeSet();
        String trimmed = content.trim();
        boolean quote = trimmed.startsWith("> ");
        boolean heading = trimmed.startsWith("#");
        if (quote) {
            StyleConstants.setForeground(baseStyle, new Color(96, 96, 96));
            StyleConstants.setBackground(baseStyle, new Color(245, 245, 245));
        }
        if (heading) {
            int level = 0;
            while (level < trimmed.length() && trimmed.charAt(level) == '#') level++;
            if (level > 0 && level < trimmed.length() && trimmed.charAt(level) == ' ') {
                StyleConstants.setBold(baseStyle, true);
                StyleConstants.setForeground(baseStyle, new Color(33, 33, 33));
                int baseSize = StyleConstants.getFontSize(baseStyle);
                StyleConstants.setFontSize(baseStyle, baseSize + Math.max(1, 7 - Math.min(level, 6)));
                content = trimmed.substring(level + 1);
            }
        }
        if (quote) {
            content = trimmed.substring(2);
        }
        renderInline(document, content, baseStyle, value, mediaIds, mediaErrors);
    }

    private static void renderInline(StyledDocument document, String content, AttributeSet baseStyle, MentionMessage value,
                                     List<String> mediaIds, Map<String, String> mediaErrors) throws BadLocationException {
        int position = 0;
        while (position < content.length()) {
            MatchCandidate candidate = nextMatch(content, position);
            if (candidate == null) {
                appendText(document, content.substring(position), baseStyle);
                return;
            }
            if (candidate.start > position) {
                appendText(document, content.substring(position, candidate.start), baseStyle);
            }
            if (candidate.type == MatchType.MEDIA) {
                mediaIds.add(candidate.mediaId);
                insertMedia(document, value, candidate.mediaId, baseStyle, mediaErrors);
                position = candidate.end;
            } else if (candidate.type == MatchType.MARKDOWN_LINK) {
                appendText(document, candidate.displayText, linkStyle(candidate.url, baseStyle));
                position = candidate.end;
            } else if (candidate.type == MatchType.BOLD) {
                MutableAttributeSet boldStyle = new SimpleAttributeSet(baseStyle);
                StyleConstants.setBold(boldStyle, true);
                appendText(document, candidate.displayText, boldStyle);
                position = candidate.end;
            } else {
                String url = trimUrlSuffix(candidate.url);
                appendText(document, url, linkStyle(url, baseStyle));
                position = candidate.start + url.length();
            }
        }
    }

    private static MatchCandidate nextMatch(String content, int fromIndex) {
        MatchCandidate best = null;
        Matcher mediaMatcher = MEDIA_OR_URL_PATTERN.matcher(content);
        if (mediaMatcher.find(fromIndex)) {
            String mediaId = mediaMatcher.group(2);
            if (mediaId != null) {
                best = MatchCandidate.media(mediaMatcher.start(), mediaMatcher.end(), mediaId);
            }
        }
        Matcher linkMatcher = MARKDOWN_LINK_PATTERN.matcher(content);
        if (linkMatcher.find(fromIndex)) {
            best = earliest(best, MatchCandidate.markdownLink(linkMatcher.start(), linkMatcher.end(), linkMatcher.group(1), linkMatcher.group(2)));
        }
        Matcher boldMatcher = BOLD_PATTERN.matcher(content);
        if (boldMatcher.find(fromIndex)) {
            best = earliest(best, MatchCandidate.bold(boldMatcher.start(), boldMatcher.end(), boldMatcher.group(1)));
        }
        Matcher urlMatcher = MEDIA_OR_URL_PATTERN.matcher(content);
        while (urlMatcher.find(fromIndex)) {
            if (urlMatcher.group(2) != null) {
                fromIndex = urlMatcher.end();
                continue;
            }
            best = earliest(best, MatchCandidate.url(urlMatcher.start(), urlMatcher.end(), urlMatcher.group(3)));
            break;
        }
        return best;
    }

    private static MatchCandidate earliest(MatchCandidate current, MatchCandidate candidate) {
        if (candidate == null) return current;
        if (current == null || candidate.start < current.start) return candidate;
        if (candidate.start == current.start && candidate.priority < current.priority) return candidate;
        return current;
    }

    private static void appendText(StyledDocument document, String value, AttributeSet style) throws BadLocationException {
        if (value == null || value.isEmpty()) return;
        document.insertString(document.getLength(), value, style);
    }

    private static MutableAttributeSet linkStyle(String url, AttributeSet baseStyle) {
        MutableAttributeSet style = new SimpleAttributeSet();
        if (baseStyle != null) {
            style.addAttributes(baseStyle);
        }
        StyleConstants.setForeground(style, new Color(25, 118, 210));
        StyleConstants.setUnderline(style, true);
        style.addAttribute(URL_ATTRIBUTE, url);
        return style;
    }

    private static void insertMedia(StyledDocument document, MentionMessage value, String mediaId, AttributeSet baseStyle,
                                    Map<String, String> mediaErrors) throws BadLocationException {
        document.insertString(document.getLength(), "\n", null);
        if (mediaErrors != null && mediaErrors.containsKey(mediaId)) {
            MutableAttributeSet errorStyle = new SimpleAttributeSet();
            if (baseStyle != null) errorStyle.addAttributes(baseStyle);
            StyleConstants.setForeground(errorStyle, new Color(183, 28, 28));
            appendText(document, "[图片加载失败]", errorStyle);
            document.insertString(document.getLength(), "\n", null);
            return;
        }
        ImageIcon icon = mediaIcon(value, mediaId);
        MutableAttributeSet imageStyle = new SimpleAttributeSet();
        if (baseStyle != null) imageStyle.addAttributes(baseStyle);
        StyleConstants.setIcon(imageStyle, icon == null ? MEDIA_PLACEHOLDER_ICON : icon);
        imageStyle.addAttribute(MEDIA_ID_ATTRIBUTE, mediaId);
        if (value != null && value.getConversationId() != null && !value.getConversationId().trim().isEmpty()) {
            File file = existingMediaFile(value.getConversationId(), mediaId);
            if (file.isFile()) imageStyle.addAttribute(MEDIA_FILE_ATTRIBUTE, file);
        }
        document.insertString(document.getLength(), " ", imageStyle);
        document.insertString(document.getLength(), "\n", null);
    }

    private static ImageIcon mediaIcon(MentionMessage value, String mediaId) {
        if (value == null || value.getConversationId() == null || value.getConversationId().trim().isEmpty()) return null;
        File file = existingMediaFile(value.getConversationId(), mediaId);
        if (!file.isFile()) return null;
        return loadPreviewIcon(file);
    }

    private static final class MatchCandidate {
        private final MatchType type;
        private final int start;
        private final int end;
        private final int priority;
        private final String displayText;
        private final String url;
        private final String mediaId;

        private MatchCandidate(MatchType type, int start, int end, int priority, String displayText, String url, String mediaId) {
            this.type = type;
            this.start = start;
            this.end = end;
            this.priority = priority;
            this.displayText = displayText;
            this.url = url;
            this.mediaId = mediaId;
        }

        private static MatchCandidate media(int start, int end, String mediaId) {
            return new MatchCandidate(MatchType.MEDIA, start, end, 0, null, null, mediaId);
        }

        private static MatchCandidate markdownLink(int start, int end, String displayText, String url) {
            return new MatchCandidate(MatchType.MARKDOWN_LINK, start, end, 1, displayText, url, null);
        }

        private static MatchCandidate bold(int start, int end, String displayText) {
            return new MatchCandidate(MatchType.BOLD, start, end, 2, displayText, null, null);
        }

        private static MatchCandidate url(int start, int end, String url) {
            return new MatchCandidate(MatchType.URL, start, end, 3, null, url, null);
        }
    }

    private enum MatchType {
        MEDIA,
        MARKDOWN_LINK,
        BOLD,
        URL
    }

    private static String trimUrlSuffix(String url) {
        while (url.endsWith(".") || url.endsWith(",") || url.endsWith("，") || url.endsWith("。") || url.endsWith("!")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    private static ImageIcon loadPreviewIcon(File file) {
        BufferedImage image = readImage(file);
        if (image == null) return null;
        ImageIcon icon = new ImageIcon(image);
        int maxWidth = 360;
        if (icon.getIconWidth() <= maxWidth) return icon;
        int targetHeight = Math.max(1, icon.getIconHeight() * maxWidth / icon.getIconWidth());
        Image scaled = icon.getImage().getScaledInstance(maxWidth, targetHeight, Image.SCALE_SMOOTH);
        return new ImageIcon(scaled);
    }

    private static String urlAt(JTextPane detail, Point point) {
        AttributeSet attributes = attributesAt(detail, point, URL_ATTRIBUTE);
        Object url = attributes == null ? null : attributes.getAttribute(URL_ATTRIBUTE);
        return url instanceof String ? (String) url : null;
    }

    private static String mediaIdAt(JTextPane detail, Point point) {
        AttributeSet attributes = attributesAt(detail, point, MEDIA_ID_ATTRIBUTE);
        Object mediaId = attributes == null ? null : attributes.getAttribute(MEDIA_ID_ATTRIBUTE);
        return mediaId instanceof String ? (String) mediaId : null;
    }

    private static File mediaFileAt(JTextPane detail, Point point) {
        AttributeSet attributes = attributesAt(detail, point, MEDIA_ID_ATTRIBUTE);
        Object file = attributes == null ? null : attributes.getAttribute(MEDIA_FILE_ATTRIBUTE);
        return file instanceof File ? (File) file : null;
    }

    private static AttributeSet attributesAt(JTextPane detail, Point point, String requiredAttribute) {
        int position = detail.viewToModel(point);
        StyledDocument document = detail.getStyledDocument();
        AttributeSet attributes = attributesAt(document, position);
        if (hasAttribute(attributes, requiredAttribute)) return attributes;
        attributes = attributesAt(document, position - 1);
        if (hasAttribute(attributes, requiredAttribute)) return attributes;
        attributes = attributesAt(document, position + 1);
        if (hasAttribute(attributes, requiredAttribute)) return attributes;
        return null;
    }

    private static AttributeSet attributesAt(StyledDocument document, int position) {
        if (position < 0 || position >= document.getLength()) return null;
        return document.getCharacterElement(position).getAttributes();
    }

    private static boolean hasAttribute(AttributeSet attributes, String attribute) {
        return attributes != null && attributes.isDefined(attribute);
    }

    private static void showMediaAt(JTextPane detail, Point point, Consumer<String> statusUpdater) {
        String mediaId = mediaIdAt(detail, point);
        if (mediaId == null) return;
        File file = mediaFileAt(detail, point);
        if (file == null || !file.isFile()) {
            statusUpdater.accept("图片仍在加载中: " + mediaId);
            return;
        }
        BufferedImage image = readImage(file);
        if (image == null) {
            statusUpdater.accept("图片加载失败: " + mediaId);
            return;
        }
        ImageIcon icon = new ImageIcon(image);
        Dimension dialogSize = imageDialogSize(icon);
        ImageIcon displayIcon = fitImageIcon(icon, dialogSize.width, dialogSize.height);
        JLabel imageLabel = new JLabel(displayIcon);
        imageLabel.setHorizontalAlignment(JLabel.CENTER);
        imageLabel.setVerticalAlignment(JLabel.CENTER);
        JScrollPane scroll = new JScrollPane(imageLabel);
        Window owner = SwingUtilities.getWindowAncestor(detail);
        JDialog dialog = owner == null ? new JDialog() : new JDialog(owner, "图片: " + mediaId);
        dialog.setTitle("图片: " + mediaId);
        dialog.setBackground(new Color(96, 96, 96));
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.add(scroll, BorderLayout.CENTER);
        dialog.setSize(dialogSize);
        dialog.setBounds(50, 20, dialogSize.width, dialogSize.height);
        dialog.setVisible(true);
    }

    private static Dimension imageDialogSize(ImageIcon icon) {
        int width = Math.min(Math.max(icon.getIconWidth() + 20, 480), 1200);
        int height = Math.min(Math.max(icon.getIconHeight() + 20, 360), 700);
        return new Dimension(width, height);
    }

    private static ImageIcon fitImageIcon(ImageIcon icon, int maxWidth, int maxHeight) {
        if (icon == null || icon.getIconWidth() <= 0 || icon.getIconHeight() <= 0) return icon;
        if (icon.getIconWidth() <= maxWidth && icon.getIconHeight() <= maxHeight) return icon;
        double scale = Math.min((double) maxWidth / icon.getIconWidth(), (double) maxHeight / icon.getIconHeight());
        int width = Math.max(1, (int) Math.round(icon.getIconWidth() * scale));
        int height = Math.max(1, (int) Math.round(icon.getIconHeight() * scale));
        Image scaled = icon.getImage().getScaledInstance(width, height, Image.SCALE_SMOOTH);
        return new ImageIcon(scaled);
    }

    private static BufferedImage readImage(File file) {
        try {
            return ImageIO.read(file);
        } catch (Exception e) {
            return null;
        }
    }

    private static void openUrl(String url, Consumer<String> statusUpdater) {
        try {
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                statusUpdater.accept("当前环境不支持使用浏览器打开链接");
                return;
            }
            Desktop.getDesktop().browse(new URI(url));
        } catch (Exception e) {
            statusUpdater.accept("打开链接失败: " + e.getMessage());
        }
    }

    private final class MessageDetailView {
        private final JTextPane detail = messageDetail(status::setText);
        private final JButton copyMessage = new JButton("复制");
        private final JButton likeEmoji = new JButton("[赞]");
        private final JButton okEmoji = new JButton("[OK]");
        private final JTextPane replyText = new JTextPane();
        private final JButton attachFile = new JButton("附件");
        private final JButton quickReply = new JButton("发送");
        private final JButton clearReply = new JButton("清空");
        private final JPanel attachmentBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        private final JPanel panel = new JPanel(new BorderLayout());
        private final Map<String, RichMessageContent> replyDrafts = new HashMap<String, RichMessageContent>();
        private final Map<String, List<File>> replyAttachmentDrafts = new HashMap<String, List<File>>();
        private final List<File> currentAttachments = new ArrayList<File>();
        private final Set<File> temporaryAttachments = new HashSet<File>();
        private final Map<String, String> mediaLoadErrors = new HashMap<String, String>();
        private final Set<String> loadingMediaIds = new HashSet<String>();
        private MentionMessage message;

        MessageDetailView() {
            JScrollPane detailScroll = new JScrollPane(detail);
            replyText.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
            installReplyTransferHandler();
            installReplyKeyBindings();
            JScrollPane replyScroll = new JScrollPane(replyText);
            replyScroll.setPreferredSize(new Dimension(640, 60));
            replyScroll.setMinimumSize(new Dimension(480, 60));
            replyScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 60));
            detailScroll.setPreferredSize(new Dimension(960, 120));
            detailScroll.setMinimumSize(new Dimension(720, 40));
            detailScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));

            attachmentBar.setVisible(false);
            JPanel replyInputContainer = new JPanel(new BorderLayout(0, 2));
            replyInputContainer.add(attachmentBar, BorderLayout.NORTH);
            replyInputContainer.add(replyScroll, BorderLayout.CENTER);

            JPanel replyActions = new JPanel();
            replyActions.setLayout(new BoxLayout(replyActions, BoxLayout.X_AXIS));
            replyActions.add(quickReply);
            replyActions.add(clearReply);
            JPanel emojiActions = new JPanel();
            emojiActions.setLayout(new BoxLayout(emojiActions, BoxLayout.X_AXIS));
            emojiActions.add(okEmoji);
            emojiActions.add(likeEmoji);
            JPanel copyActions = new JPanel();
            copyActions.setLayout(new BoxLayout(copyActions, BoxLayout.X_AXIS));
            copyActions.add(attachFile);
            copyActions.add(copyMessage);
            JPanel buttonColumns = new JPanel();
            buttonColumns.setLayout(new BoxLayout(buttonColumns, BoxLayout.Y_AXIS));
            buttonColumns.add(copyActions);
            buttonColumns.add(replyActions);
            buttonColumns.add(emojiActions);

            JPanel replyLabel = new JPanel();
            replyLabel.setLayout(new BoxLayout(replyLabel, BoxLayout.Y_AXIS));
            replyLabel.add(new JLabel("快速回复:"));

            JPanel actions = new JPanel(new BorderLayout(6, 2));
            actions.add(replyLabel, BorderLayout.WEST);
            actions.add(replyInputContainer, BorderLayout.CENTER);
            actions.add(buttonColumns, BorderLayout.EAST);

            likeEmoji.addActionListener(e -> addEmoji("赞"));
            okEmoji.addActionListener(e -> addEmoji("OK"));
            copyMessage.addActionListener(e -> copyMessage());
            attachFile.addActionListener(e -> chooseAttachments());
            quickReply.addActionListener(e -> reply());
            clearReply.addActionListener(e -> clearCurrentReplyDraft());
            JPanel body = new JPanel();
            body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
            body.add(detailScroll);
            panel.add(body, BorderLayout.CENTER);
            panel.add(actions, BorderLayout.SOUTH);
        }

        void setMessage(MentionMessage value) {
            if (message != null) {
                replyDrafts.put(message.getMessageId(), extractRichMessageContent(replyText));
                if (currentAttachments.isEmpty()) {
                    replyAttachmentDrafts.remove(message.getMessageId());
                } else {
                    replyAttachmentDrafts.put(message.getMessageId(), new ArrayList<File>(currentAttachments));
                }
            }
            message = value;
            mediaLoadErrors.clear();
            synchronized (loadingMediaIds) {
                loadingMediaIds.clear();
            }
            renderMessageDetail(value);
            if (value != null && !value.isViewed()) {
                value.markViewed();
                updateMessageStatus(value);
            }
            boolean replyEnabled = value != null && value.supportsReply();
            boolean emojiEnabled = value != null && value.supportsEmoji();
            copyMessage.setEnabled(value != null);
            likeEmoji.setEnabled(emojiEnabled);
            okEmoji.setEnabled(emojiEnabled);
            replyText.setEnabled(replyEnabled);
            attachFile.setEnabled(replyEnabled);
            quickReply.setEnabled(replyEnabled);
            clearReply.setEnabled(replyEnabled);
            currentAttachments.clear();
            if (value != null) {
                restoreRichMessageContent(replyText, replyDrafts.get(value.getMessageId()));
                List<File> savedAttachments = replyAttachmentDrafts.get(value.getMessageId());
                if (savedAttachments != null) currentAttachments.addAll(savedAttachments);
            } else {
                replyText.setText("");
            }
            refreshAttachmentBar();
        }

        private void renderMessageDetail(MentionMessage value) {
            if (value == null) {
                setMessageDetail(detail, null, mediaLoadErrors);
                return;
            }
            List<String> mediaIds = setMessageDetail(detail, value, mediaLoadErrors);
            for (String mediaId : mediaIds) {
                loadEmbeddedMediaPreview(value, mediaId);
            }
        }

        private void loadEmbeddedMediaPreview(MentionMessage value, String mediaId) {
            if (mediaId == null || mediaId.trim().isEmpty()) return;
            if (value == null || value.getMessageId() == null || value.getMessageId().trim().isEmpty()
                    || value.getConversationId() == null || value.getConversationId().trim().isEmpty()) {
                mediaLoadErrors.put(mediaId, "图片消息缺少 messageId 或 conversationId");
                renderMessageDetail(value);
                return;
            }
            File file = existingMediaFile(value.getConversationId(), mediaId);
            if (file.isFile()) return;
            File downloadFile = downloadMediaFile(value.getConversationId(), mediaId);
            synchronized (loadingMediaIds) {
                if (!loadingMediaIds.add(mediaId)) return;
            }
            mediaExecutor.submit(() -> {
                try {
                    if (!existingMediaFile(value.getConversationId(), mediaId).isFile()) {
                        service.downloadMedia(console, mediaId, value.getMessageId(), value.getConversationId(), downloadFile);
                    }
                    migrateFrequentMedia();
                    SwingUtilities.invokeLater(() -> {
                        if (message == null || !sameMessageId(message.getMessageId(), value.getMessageId())) return;
                        mediaLoadErrors.remove(mediaId);
                        renderMessageDetail(value);
                    });
                } catch (Throwable e) {
                    SwingUtilities.invokeLater(() -> {
                        if (message == null || !sameMessageId(message.getMessageId(), value.getMessageId())) return;
                        mediaLoadErrors.put(mediaId, e.getMessage() == null ? "加载失败" : e.getMessage());
                        renderMessageDetail(value);
                    });
                } finally {
                    synchronized (loadingMediaIds) {
                        loadingMediaIds.remove(mediaId);
                    }
                }
            });
        }

        private void copyMessage() {
            if (message == null) {
                status.setText("请先选择一条消息");
                return;
            }
            try {
                JSONObject display = new JSONObject(true);
                display.put("messageId", message.getMessageId());
                display.put("conversationId", message.getConversationId());
                display.put("conversationName", message.getConversationName());
                display.put("senderName", message.getSenderName());
                display.put("senderOpenDingTalkId", message.getSenderOpenDingTalkId());
                display.put("content", message.getText());
                display.put("sendTime", message.getSendTime());
                display.put("singleChat", message.isSingleChat());
                display.put("unread", message.getUnread());
                display.put("sourceType", message.getSourceType().name());
                display.put("important", message.isImportant());
                display.put("matchedRuleName", message.getMatchedRuleName());
                OSUtils.setSysClipboardText(display.toJSONString());
                status.setText("消息 JSON 已复制");
            } catch (Exception e) {
                status.setText("复制消息 JSON 失败: " + e.getMessage());
            }
        }

        void clearDraft(MentionMessage value) {
            if (value != null) {
                replyDrafts.remove(value.getMessageId());
                List<File> removed = replyAttachmentDrafts.remove(value.getMessageId());
                cleanupTemporaryFiles(removed);
            }
            if (message == null || value == null || value.getMessageId().equals(message.getMessageId())) {
                clearCurrentReplyDraft();
            }
        }

        void clearAllDrafts() {
            replyDrafts.clear();
            for (List<File> files : replyAttachmentDrafts.values()) {
                cleanupTemporaryFiles(files);
            }
            replyAttachmentDrafts.clear();
            clearCurrentReplyDraft();
        }

        private void clearCurrentReplyDraft() {
            replyText.setText("");
            cleanupTemporaryFiles(currentAttachments);
            currentAttachments.clear();
            if (message != null) {
                replyDrafts.remove(message.getMessageId());
                replyAttachmentDrafts.remove(message.getMessageId());
            }
            refreshAttachmentBar();
        }

        private void chooseAttachments() {
            if (message == null || !message.supportsReply()) return;
            addAttachments(chooseAttachmentFiles(MentionFrame.this));
        }

        private void addAttachments(List<File> files) {
            if (appendMixedAttachments(replyText, files, currentAttachments)) {
                refreshAttachmentBar();
            }
        }

        private void refreshAttachmentBar() {
            refreshAttachmentChips(attachmentBar, currentAttachments, temporaryAttachments, this::refreshAttachmentBar);
        }

        private void cleanupTemporaryFiles(List<File> files) {
            deleteTemporaryFiles(files, temporaryAttachments);
        }

        private void installReplyTransferHandler() {
            installAttachmentTransferHandler(replyText, currentAttachments, temporaryAttachments,
                    this::refreshAttachmentBar, console);
        }

        private void installReplyKeyBindings() {
            KeyStroke sendShortcut = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.META_DOWN_MASK);
            replyText.getInputMap(JComponent.WHEN_FOCUSED).put(sendShortcut, "send-reply");
            replyText.getActionMap().put("send-reply", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    if (quickReply.isEnabled()) {
                        reply();
                    }
                }
            });
        }

        private void addEmoji(String value) {
            if (message == null) {
                JOptionPane.showMessageDialog(MentionFrame.this, "请先选择一条消息");
                return;
            }
            if (!message.supportsEmoji()) {
                JOptionPane.showMessageDialog(MentionFrame.this, "该消息不支持表情回应");
                return;
            }
            likeEmoji.setEnabled(false);
            okEmoji.setEnabled(false);
            status.setText("正在添加表情回应: " + value);
            MentionMessage replyingTo = message;
            service.addEmojiInBackground(console, replyingTo, value, error -> SwingUtilities.invokeLater(() -> {
                likeEmoji.setEnabled(message != null && message.supportsEmoji());
                okEmoji.setEnabled(message != null && message.supportsEmoji());
                if (error == null) {
                    replyingTo.markReplied();
                    updateMessageStatus(replyingTo);
                }
                status.setText(error == null ? "已添加表情回应: " + value : "添加表情回应失败: " + error.getMessage());
            }));
        }

        private void reply() {
            if (message == null) {
                JOptionPane.showMessageDialog(MentionFrame.this, "请先选择一条消息");
                return;
            }
            if (!message.supportsReply()) {
                JOptionPane.showMessageDialog(MentionFrame.this, "该消息不支持回复");
                return;
            }
            if (message.getSenderOpenDingTalkId() == null || message.getSenderOpenDingTalkId().trim().isEmpty()) {
                JOptionPane.showMessageDialog(MentionFrame.this, "该消息缺少发送者 ID，无法引用回复");
                return;
            }
            RichMessageContent rich = extractRichMessageContent(replyText);
            String value = rich.text.trim();
            List<File> attachmentsToSend = new ArrayList<File>(rich.inlineImages);
            attachmentsToSend.addAll(currentAttachments);
            if (value.isEmpty() && attachmentsToSend.isEmpty()) {
                JOptionPane.showMessageDialog(MentionFrame.this, "请输入回复内容或添加附件");
                return;
            }
            Set<File> tempToClean = new HashSet<File>();
            for (File file : attachmentsToSend) {
                if (temporaryAttachments.remove(file)) tempToClean.add(file);
            }
            quickReply.setEnabled(false);
            attachFile.setEnabled(false);
            status.setText(attachmentsToSend.isEmpty() ? "正在发送回复"
                    : "正在发送回复及 " + attachmentsToSend.size() + " 个附件");
            MentionMessage replyingTo = message;
            service.replyInBackground(console, replyingTo, value, attachmentsToSend, tempToClean,
                    error -> SwingUtilities.invokeLater(() -> {
                        boolean enabled = message != null && message.supportsReply();
                        quickReply.setEnabled(enabled);
                        attachFile.setEnabled(enabled);
                        if (error == null) {
                            replyingTo.markReplied();
                            updateMessageStatus(replyingTo);
                            replyDrafts.remove(replyingTo.getMessageId());
                            replyAttachmentDrafts.remove(replyingTo.getMessageId());
                            if (message == replyingTo) {
                                replyText.setText("");
                                currentAttachments.clear();
                                refreshAttachmentBar();
                            }
                        }
                        status.setText(error == null ? "回复已发送" : "发送回复失败: " + error.getMessage());
                    }));
        }

    }

    private static final class PlaceholderIcon implements Icon {
        private static final int SIZE = 42;

        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(new Color(238, 238, 238));
                g2.fillRoundRect(x, y, SIZE - 1, SIZE - 1, 10, 10);
                g2.setColor(new Color(180, 180, 180));
                g2.drawRoundRect(x, y, SIZE - 1, SIZE - 1, 10, 10);
                g2.setColor(new Color(120, 120, 120));
                g2.setFont(g2.getFont().deriveFont(Font.PLAIN, 12f));
                FontMetrics fm = g2.getFontMetrics();
                String text = "图";
                int tx = x + (SIZE - fm.stringWidth(text)) / 2;
                int ty = y + (SIZE + fm.getAscent() - fm.getDescent()) / 2 - 1;
                g2.drawString(text, tx, ty);
            } finally {
                g2.dispose();
            }
        }

        @Override public int getIconWidth() { return SIZE; }
        @Override public int getIconHeight() { return SIZE; }
    }

    private static void configureMessageTable(JTable table) {
        table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setMinWidth(95);
        table.getColumnModel().getColumn(0).setPreferredWidth(115);
        table.getColumnModel().getColumn(0).setMaxWidth(140);
        table.getColumnModel().getColumn(1).setMinWidth(80);
        table.getColumnModel().getColumn(1).setPreferredWidth(100);
        table.getColumnModel().getColumn(1).setMaxWidth(140);
        table.getColumnModel().getColumn(2).setMinWidth(110);
        table.getColumnModel().getColumn(2).setPreferredWidth(150);
        table.getColumnModel().getColumn(2).setMaxWidth(220);
        table.getColumnModel().getColumn(3).setMinWidth(520);
        table.getColumnModel().getColumn(3).setPreferredWidth(820);
        table.getColumnModel().getColumn(4).setMinWidth(80);
        table.getColumnModel().getColumn(4).setPreferredWidth(110);
        table.getColumnModel().getColumn(4).setMaxWidth(160);
        table.getColumnModel().getColumn(5).setMinWidth(70);
        table.getColumnModel().getColumn(5).setPreferredWidth(145);
        table.getColumnModel().getColumn(5).setMaxWidth(170);

        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable source, Object value, boolean selected,
                                                                       boolean focused, int row, int column) {
                Component component = super.getTableCellRendererComponent(source, value, selected, focused, row, column);
                MessageModel tableModel = (MessageModel) source.getModel();
                int modelRow = source.convertRowIndexToModel(row);
                MentionMessage message = tableModel.get(modelRow);
                if (!selected) {
                    component.setBackground(tableModel.conversationBackground(modelRow));
                    component.setForeground(message.isImportant() ? new Color(183, 28, 28) : source.getForeground());
                }
                return component;
            }
        });
    }

    private JTable createMessageTable(MessageModel messageModel) {
        JTable table = new JTable(messageModel);
        table.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        table.setRowHeight(28);
        configureMessageTable(table);
        table.getSelectionModel().addListSelectionListener(e -> {
            if (refreshingTableSelection || !isCurrentTable(table)) return;
            int lead = table.getSelectionModel().getLeadSelectionIndex();
            if (lead >= 0 && lead < table.getRowCount() && table.isRowSelected(lead)) {
                MentionMessage message = messageModel.get(table.convertRowIndexToModel(lead));
                if (table == unimportantMessageTable) lastUnimportantSelectedMessageId = message.getMessageId();
                else lastSelectedMessageId = message.getMessageId();
            }
            messageDetailView.setMessage(selectedForDetail(table));
        });
        return table;
    }

    private String mainTabTitle() {
        return MAIN_TAB_TITLE + "（" + model.getRowCount() + "）";
    }

    private String unimportantTabTitle() {
        return UNIMPORTANT_TAB_TITLE + "（" + unimportantModel.getRowCount() + "）";
    }

    private JTable currentTable() {
        if (messageTabs != null && messageTabs.getSelectedIndex() == 1) return unimportantMessageTable;
        return messageTable;
    }

    private boolean isCurrentTable(JTable table) {
        return table != null && table == currentTable();
    }

    private void addFilterField(JPanel panel, String label, JTextArea field) {
        JPanel row = new JPanel(new BorderLayout(0, 4));
        row.setAlignmentX(LEFT_ALIGNMENT);
        row.add(new JLabel(label+":"), BorderLayout.NORTH);
        JScrollPane scrollPane = new JScrollPane(field);
        scrollPane.setPreferredSize(new Dimension(700, 78));
        row.add(scrollPane, BorderLayout.CENTER);
        panel.add(row);
    }

    private void showConfigurationDialog() {
        try {
            importantSoundEnabled.setSelected(settingProxy.isImportantSoundEnabled());
        } catch (IOException e) {
            status.setText("提示音配置读取失败: " + e.getMessage());
        }
        if (configurationDialog == null) {
            configurationDialog = new JDialog(this, "配置", false);
            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("忽略消息", new JScrollPane(filterGroupsPanel(ignoreEditors, "忽略条件组", true)));
            tabs.addTab("重要消息", new JScrollPane(filterGroupsPanel(importantEditors, "重要条件组", false)));
            tabs.addTab("基础设置", basicsPanel());
            tabs.addChangeListener(e -> updateTabStyles(tabs));
            updateTabStyles(tabs);

            JButton apply = new JButton("保存");
            JButton close = new JButton("关闭");
            JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            actions.add(apply); actions.add(close);
            apply.addActionListener(e -> {
                commitIgnoreFilters.run();
                commitImportantFilters.run();
                boolean previousListenGroupMention = existingConfig().getBooleanValue("listenGroupMention");
                saveSettings();
                if (running) {
                    if (previousListenGroupMention != listenGroupMention.isSelected()) {
                        updateGroupMentionConsumer();
                    }
                    try {
                        schedulePolling(settingProxy.getPollingIntervalSeconds());
                    } catch (IOException ex) {
                        throw new RuntimeException(ex);
                    }
                }
                configurationDialog.dispose();
            });
            close.addActionListener(e -> configurationDialog.dispose());
            configurationDialog.add(tabs, BorderLayout.CENTER);
            configurationDialog.add(actions, BorderLayout.SOUTH);
            configurationDialog.addWindowListener(new WindowAdapter() {
                @Override public void windowClosed(WindowEvent event) {
                    saveWindowBounds("configuration", event.getWindow());
                    configurationDialog = null;
                }
            });
            configurationDialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            configurationDialog.setSize(1000, 680);
            if (!restoreWindowBounds(configurationDialog, "configuration", 1000, 680, 1000, 480)) {
                configurationDialog.setLocationRelativeTo(this);
            }
        }
        configurationDialog.setVisible(true);
    }

    private void refreshConfigAndShowDialog() {
        configuration.setEnabled(false);
        status.setText("正在检查远程配置...");
        settingProxy.refreshConfig().whenComplete((ignored, error) -> SwingUtilities.invokeLater(() -> {
            if (!isDisplayable()) return;
            configuration.setEnabled(true);
            if (error != null) status.setText("远程配置检查失败，已使用本地配置");
            else status.setText("远程配置检查完成");
            showConfigurationDialog();
        }));
    }

    private JPanel basicsPanel() {
        JPanel content = new ScrollableWidthPanel(new GridBagLayout());
        content.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        GridBagConstraints groupConstraints = new GridBagConstraints();
        groupConstraints.gridx = 0;
        groupConstraints.gridy = 0;
        groupConstraints.weightx = 1.0;
        groupConstraints.fill = GridBagConstraints.HORIZONTAL;
        groupConstraints.anchor = GridBagConstraints.NORTHWEST;
        groupConstraints.insets = new Insets(0, 0, 10, 0);

        content.add(buildPollingAndListenGroup(), groupConstraints);

        groupConstraints.gridy++;
        content.add(buildBackgroundHookGroup(), groupConstraints);

        groupConstraints.gridy++;
        content.add(buildPersonalAssistantGroup(), groupConstraints);

        groupConstraints.gridy++;
        groupConstraints.insets = new Insets(0, 0, 0, 0);
        content.add(buildWechatPushGroup(), groupConstraints);

        GridBagConstraints spacer = new GridBagConstraints();
        spacer.gridx = 0;
        spacer.gridy = groupConstraints.gridy + 1;
        spacer.weightx = 1.0;
        spacer.weighty = 1.0;
        spacer.fill = GridBagConstraints.BOTH;
        content.add(new JPanel(), spacer);

        JScrollPane scrollPane = new JScrollPane(content);
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.add(scrollPane, BorderLayout.CENTER);
        return wrapper;
    }

    private JPanel buildPollingAndListenGroup() {
        JPanel group = createSettingsGroupPanel("消息监听与轮询");
        int row = 0;

        JPanel timingRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        timingRow.setBorder(BorderFactory.createEmptyBorder(0, 0, 2, 0));
        Dimension numberFieldSize = new Dimension(90, 28);
        lookback.setPreferredSize(numberFieldSize);
        lookback.setMinimumSize(numberFieldSize);
        pollingInterval.setPreferredSize(numberFieldSize);
        pollingInterval.setMinimumSize(numberFieldSize);
        JLabel lookbackLabel = new JLabel("首次开启回溯（分钟）");
        lookbackLabel.setToolTipText("超10分钟仅拉取单聊消息");
        lookback.setToolTipText("超10分钟仅拉取单聊消息");
        timingRow.add(lookbackLabel);
        timingRow.add(lookback);
        timingRow.add(new JLabel("轮询间隔（秒）"));
        timingRow.add(pollingInterval);
        addGroupFullRow(group, row++, timingRow);

        addGroupFullRow(group, row++, listenGroupMention);
        addGroupTextAreaRow(group, row++, "@我判定名称（一行一项）", atUserNames, 68);
        addGroupTextAreaRow(group, row, "需拉取的免打扰会话（配置外的免打扰消息默认会被直接标记为已读并移除）", unreadConversationNames, 68);
        return group;
    }

    private JPanel buildBackgroundHookGroup() {
        JPanel group = createSettingsGroupPanel("后台服务与 MCP");
        JPanel hookRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        Dimension portFieldSize = new Dimension(90, 28);
        mcpPort.setPreferredSize(portFieldSize);
        mcpPort.setMinimumSize(portFieldSize);
        hookRow.add(backgroundHookEnabled);
        hookRow.add(new JLabel("MCP 端口"));
        hookRow.add(mcpPort);
        addGroupFullRow(group, 0, hookRow);
        return group;
    }

    private JPanel buildPersonalAssistantGroup() {
        JPanel group = createSettingsGroupPanel("个人助理(监听指令消息并执行相应的处理)");
        int row = 0;
        addGroupFullRow(group, row++, personalAssistantEnabled);
        addGroupFormRow(group, row++, "个人助理监听群聊", personalAssistantConversationName);
        addGroupFormRow(group, row++, "个人助理机器人名称", personalAssistantBotName);
        addGroupFormRow(group, row++, "机器人 Webhook 地址", personalAssistantWebhookUrl);
        addGroupFormRow(group, row, "机器人加签秘钥", personalAssistantWebhookSecret);
        return group;
    }

    private JPanel buildWechatPushGroup() {
        JPanel group = createSettingsGroupPanel("消息推送（微信）");
        int row = 0;

        addGroupFullRow(group, row++, messagePushEnabled);
        addGroupFormRow(group, row++, "小程序 ID", wechatAppId);
        addGroupFormRow(group, row++, "小程序 Secret", wechatAppSecret);
        addGroupFormRow(group, row++, "微信云环境 ID", wechatEnvId);
        addGroupFormRow(group, row++, "消息模板 ID", wechatTemplateId);


        JPanel openIdPanel = new JPanel(new BorderLayout(6, 0));
        wechatOpenId.setPreferredSize(new Dimension(120, 28));
        wechatOpenId.setMinimumSize(new Dimension(80, 28));
        resolveWechatOpenId.setPreferredSize(new Dimension(120, 28));
        openIdPanel.add(wechatOpenId, BorderLayout.CENTER);
        openIdPanel.add(resolveWechatOpenId, BorderLayout.EAST);
        addGroupFormRow(group, row, "当前用户 OpenID", openIdPanel);
        return group;
    }

    private JPanel createSettingsGroupPanel(String title) {
        JPanel group = new JPanel(new GridBagLayout());
        group.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder(title),
                BorderFactory.createEmptyBorder(6, 12, 10, 12)));
        return group;
    }

    private void addGroupFullRow(JPanel group, int row, Component component) {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = row;
        gbc.gridwidth = 2;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.WEST;
        gbc.insets = new Insets(4, 0, 4, 0);
        group.add(component, gbc);
    }

    private void addGroupFormRow(JPanel group, int row, String labelText, Component field) {
        JLabel label = new JLabel(labelText);
        Dimension labelSize = new Dimension(135, 28);
        label.setPreferredSize(labelSize);
        label.setMinimumSize(labelSize);

        if (field instanceof JTextField) {
            Dimension fieldSize = new Dimension(120, 28);
            field.setPreferredSize(fieldSize);
            field.setMinimumSize(new Dimension(80, 28));
        }

        GridBagConstraints labelConstraints = new GridBagConstraints();
        labelConstraints.gridx = 0;
        labelConstraints.gridy = row;
        labelConstraints.weightx = 0.0;
        labelConstraints.anchor = GridBagConstraints.WEST;
        labelConstraints.insets = new Insets(4, 0, 4, 10);
        group.add(label, labelConstraints);

        GridBagConstraints fieldConstraints = new GridBagConstraints();
        fieldConstraints.gridx = 1;
        fieldConstraints.gridy = row;
        fieldConstraints.weightx = 1.0;
        fieldConstraints.fill = GridBagConstraints.HORIZONTAL;
        fieldConstraints.anchor = GridBagConstraints.WEST;
        fieldConstraints.insets = new Insets(4, 0, 4, 0);
        group.add(field, fieldConstraints);
    }

    private void addGroupTextAreaRow(JPanel group, int row, String labelText, JTextArea field, int height) {
        JPanel block = new JPanel(new BorderLayout(0, 4));
        block.add(new JLabel(labelText), BorderLayout.NORTH);
        JScrollPane scrollPane = new JScrollPane(field);
        scrollPane.setPreferredSize(new Dimension(120, height));
        scrollPane.setMinimumSize(new Dimension(100, height));
        block.add(scrollPane, BorderLayout.CENTER);
        addGroupFullRow(group, row, block);
    }

    private static class ScrollableWidthPanel extends JPanel implements Scrollable {
        ScrollableWidthPanel(java.awt.LayoutManager layout) {
            super(layout);
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(java.awt.Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(java.awt.Rectangle visibleRect, int orientation, int direction) {
            return Math.max(visibleRect.height - 16, 16);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    private void resolveWechatOpenId() {
        String code = JOptionPane.showInputDialog(this, "请输入微信用户身份 code", "获取 OpenID", JOptionPane.QUESTION_MESSAGE);
        if (code == null || code.trim().isEmpty()) return;
        String appId = wechatAppId.getText().trim();
        String secret = wechatAppSecret.getText().trim();
        if (appId.isEmpty() && secret.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请先填写小程序 appId 和 secret", "配置不完整", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (appId.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请先填写小程序 appId", "配置不完整", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (secret.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请先填写小程序 secret", "配置不完整", JOptionPane.WARNING_MESSAGE);
            return;
        }
        resolveWechatOpenId.setEnabled(false);
        status.setText("正在获取微信 OpenID");
        refreshExecutor.submit(() -> {
            try {
                String openId = service.resolveWechatOpenId(appId, secret, code.trim());
                SwingUtilities.invokeLater(() -> {
                    wechatOpenId.setText(openId);
                    status.setText("微信 OpenID 获取成功，请点击保存");
                    resolveWechatOpenId.setEnabled(true);
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> {
                    wechatOpenId.setText("微信 OpenID 获取失败: " + e.getMessage());
                    resolveWechatOpenId.setEnabled(true);
                });
            }
        });
    }

    private JPanel filterGroupsPanel(List<FilterGroupEditor> editors, String title, boolean ignoreTab) {
        if (editors.isEmpty()) editors.add(new FilterGroupEditor(MessageFilterGroup.empty("")));
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        DefaultListModel<FilterGroupEditor> model = new DefaultListModel<FilterGroupEditor>();
        for (FilterGroupEditor editor : editors) model.addElement(editor);
        JList<FilterGroupEditor> list = new JList<FilterGroupEditor>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setDragEnabled(true);
        list.setDropMode(DropMode.INSERT);
        list.setToolTipText("按列表顺序自上而下优先匹配，拖拽规则可调整执行优先级");
        list.setCellRenderer((javax.swing.ListCellRenderer<? super FilterGroupEditor>) (list1, value, index, isSelected, cellHasFocus) -> {
            String prefix = index >= 0 ? (index + 1) + ". " : "";
            JLabel label = new JLabel(prefix + value.displayName() + (ignoreTab && value.directMarkRead ? "（直接移除）" : ""));
            label.setOpaque(true);
            label.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
            if (isSelected) {
                label.setBackground(new Color(220, 237, 255));
                label.setForeground(Color.BLACK);
            } else {
                label.setBackground(Color.WHITE);
                label.setForeground(Color.DARK_GRAY);
            }
            return label;
        });
        FilterGroupEditorForm form = new FilterGroupEditorForm(ignoreTab);
        final FilterGroupEditor[] current = new FilterGroupEditor[1];
        final boolean[] reordering = new boolean[1];
        Runnable commit = new Runnable() {
            @Override public void run() {
                if (current[0] != null) form.writeTo(current[0]);
            }
        };
        if (ignoreTab) commitIgnoreFilters = commit; else commitImportantFilters = commit;
        list.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || reordering[0]) return;
            if (current[0] != null) form.writeTo(current[0]);
            current[0] = list.getSelectedValue();
            if (current[0] != null) form.bind(current[0]);
        });
        list.setTransferHandler(createRuleReorderTransferHandler(list, editors, model, form, current, reordering));
        JButton add = new JButton("新增规则");
        JButton remove = new JButton("删除规则");
        add.addActionListener(e -> {
            FilterGroupEditor editor = new FilterGroupEditor(MessageFilterGroup.empty(""));
            editors.add(editor);
            model.addElement(editor);
            list.setSelectedValue(editor, true);
        });
        remove.addActionListener(e -> {
            FilterGroupEditor selected = list.getSelectedValue();
            if (selected == null) return;
            if (current[0] == selected) {
                form.writeTo(selected);
                current[0] = null;
            }
            int index = list.getSelectedIndex();
            editors.remove(selected);
            model.removeElement(selected);
            if (model.isEmpty()) {
                FilterGroupEditor editor = new FilterGroupEditor(MessageFilterGroup.empty(""));
                editors.add(editor);
                model.addElement(editor);
                list.setSelectedIndex(0);
                return;
            }
            list.setSelectedIndex(Math.max(0, Math.min(index, model.size() - 1)));
        });
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT));
        header.add(new JLabel(title + "：按顺序优先匹配，可拖拽调整优先级"));
        header.add(add);
        header.add(remove);
        if (!ignoreTab) header.add(importantSoundEnabled);
        JPanel listPanel = new JPanel(new BorderLayout());
        listPanel.add(header, BorderLayout.NORTH);
        listPanel.add(new JScrollPane(list), BorderLayout.CENTER);
        panel.add(listPanel, BorderLayout.NORTH);
        panel.add(form.panel, BorderLayout.CENTER);
        if (model.getSize() > 0) list.setSelectedIndex(0);
        return panel;
    }

    private TransferHandler createRuleReorderTransferHandler(final JList<FilterGroupEditor> list,
                                                             final List<FilterGroupEditor> editors,
                                                             final DefaultListModel<FilterGroupEditor> model,
                                                             final FilterGroupEditorForm form,
                                                             final FilterGroupEditor[] current,
                                                             final boolean[] reordering) {
        final DataFlavor indexFlavor = new DataFlavor(Integer.class, "FilterGroupEditorIndex");
        return new TransferHandler() {
            private JList<?> dragSource;

            @Override
            public int getSourceActions(JComponent c) {
                return MOVE;
            }

            @Override
            protected Transferable createTransferable(JComponent c) {
                final int index = list.getSelectedIndex();
                if (index < 0) return null;
                dragSource = list;
                return new Transferable() {
                    @Override
                    public DataFlavor[] getTransferDataFlavors() {
                        return new DataFlavor[] { indexFlavor };
                    }

                    @Override
                    public boolean isDataFlavorSupported(DataFlavor flavor) {
                        return indexFlavor.equals(flavor);
                    }

                    @Override
                    public Object getTransferData(DataFlavor flavor) throws UnsupportedFlavorException {
                        if (!isDataFlavorSupported(flavor)) throw new UnsupportedFlavorException(flavor);
                        return Integer.valueOf(index);
                    }
                };
            }

            @Override
            public boolean canImport(TransferSupport support) {
                if (!support.isDrop() || dragSource != list || !support.isDataFlavorSupported(indexFlavor)) {
                    return false;
                }
                JList.DropLocation location = (JList.DropLocation) support.getDropLocation();
                return location.getIndex() >= 0;
            }

            @Override
            public boolean importData(TransferSupport support) {
                if (!canImport(support)) return false;
                int sourceIndex;
                try {
                    sourceIndex = ((Integer) support.getTransferable().getTransferData(indexFlavor)).intValue();
                } catch (Exception e) {
                    return false;
                }
                JList.DropLocation location = (JList.DropLocation) support.getDropLocation();
                int insertIndex = location.getIndex();
                if (current[0] != null) form.writeTo(current[0]);
                reordering[0] = true;
                try {
                    int targetIndex = moveRuleAtInsertIndex(editors, model, sourceIndex, insertIndex);
                    if (targetIndex < 0) return false;
                    list.setSelectedIndex(targetIndex);
                    list.ensureIndexIsVisible(targetIndex);
                    current[0] = model.getElementAt(targetIndex);
                    form.bind(current[0]);
                    return true;
                } finally {
                    reordering[0] = false;
                    dragSource = null;
                }
            }

            @Override
            protected void exportDone(JComponent source, Transferable data, int action) {
                dragSource = null;
            }
        };
    }

    static <T> int moveRuleAtInsertIndex(List<T> editors, DefaultListModel<T> model, int sourceIndex, int insertIndex) {
        if (editors == null || model == null) {
            throw new IllegalArgumentException("editors and model must not be null");
        }
        int size = model.getSize();
        if (editors.size() != size) {
            throw new IllegalArgumentException("editors size must match model size");
        }
        if (sourceIndex < 0 || sourceIndex >= size) return -1;
        int clampedInsert = Math.max(0, Math.min(insertIndex, size));
        if (clampedInsert == sourceIndex || clampedInsert == sourceIndex + 1) return sourceIndex;
        int targetIndex = clampedInsert > sourceIndex ? clampedInsert - 1 : clampedInsert;
        T moved = model.remove(sourceIndex);
        model.add(targetIndex, moved);
        editors.remove(sourceIndex);
        editors.add(targetIndex, moved);
        return targetIndex;
    }

    private static JPanel filterGroup(String title) {
        JPanel group = new JPanel();
        group.setLayout(new BoxLayout(group, BoxLayout.Y_AXIS));
        group.setAlignmentX(LEFT_ALIGNMENT);
        group.setBorder(BorderFactory.createTitledBorder(title));
        return group;
    }

    private void showLogDialog() {
        if (logDialog != null && logDialog.isDisplayable()) {
            logDialog.toFront();
            return;
        }
        final JDialog dialog = new JDialog(this, "后台日志", false);
        logDialog = dialog;
        logBuffer.setRecording(true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        final JTextPane output = new JTextPane();
        output.setEditable(false);
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        final AnsiLogAppender appender = new AnsiLogAppender(output);
        appender.append(logBuffer.snapshot());
        output.setCaretPosition(output.getDocument().getLength());
        JButton clear = new JButton("清空");
        clear.addActionListener(e -> {
            logBuffer.clear();
            output.setText("");
            appender.reset();
            output.setCaretPosition(0);
        });
        final boolean[] paused = {false};
        JButton toggleRecording = new JButton("暂停日志");
        toggleRecording.addActionListener(e -> {
            paused[0] = !paused[0];
            logBuffer.setRecording(!paused[0]);
            toggleRecording.setText(paused[0] ? "启动日志" : "暂停日志");
        });
        Consumer<String> listener = line -> SwingUtilities.invokeLater(() -> {
            appender.append(line);
            output.setCaretPosition(output.getDocument().getLength());
        });
        logBuffer.addListener(listener);
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent event) {
                logBuffer.removeListener(listener);
                logBuffer.setRecording(false);
                if (logDialog == dialog) logDialog = null;
                saveWindowBounds("logs", dialog);
            }
        });
        dialog.add(new JScrollPane(output), BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(toggleRecording);
        actions.add(clear);
        dialog.add(actions, BorderLayout.SOUTH);
        dialog.setSize(1000, 480);
        if (!restoreWindowBounds(dialog, "logs", 1000, 480, 1000, 480)) {
            dialog.setLocationRelativeTo(this);
        }
        dialog.setVisible(true);
    }

    private static class AnsiLogAppender {
        private static final int MAX_VIEW_CHARS = 120000;
        private final StyledDocument document;
        private Color foreground;
        private Color background;
        private boolean bold;

        AnsiLogAppender(JTextPane output) {
            document = output.getStyledDocument();
            reset();
        }

        void reset() {
            foreground = Color.BLACK;
            background = Color.WHITE;
            bold = false;
        }

        void append(String value) {
            int textStart = 0;
            for (int index = 0; index < value.length(); index++) {
                if (value.charAt(index) != '\u001B' || index + 1 >= value.length() || value.charAt(index + 1) != '[') continue;
                appendText(value.substring(textStart, index));
                int end = findCsiEnd(value, index + 2);
                if (end < 0) {
                    appendText(value.substring(index));
                    return;
                }
                if (value.charAt(end) == 'm') applySgr(value.substring(index + 2, end));
                textStart = end + 1;
                index = end;
            }
            appendText(value.substring(textStart));
        }

        private int findCsiEnd(String value, int start) {
            for (int index = start; index < value.length(); index++) {
                char current = value.charAt(index);
                if (current >= '@' && current <= '~') return index;
            }
            return -1;
        }

        private void applySgr(String parameters) {
            String[] codes = parameters.isEmpty() ? new String[] {"0"} : parameters.split(";", -1);
            for (String code : codes) {
                int value;
                try {
                    value = code.isEmpty() ? 0 : Integer.parseInt(code);
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (value == 0) reset();
                else if (value == 1) bold = true;
                else if (value == 22) bold = false;
                else if (value >= 30 && value <= 37) foreground = standardColor(value - 30, false);
                else if (value >= 90 && value <= 97) foreground = standardColor(value - 90, true);
                else if (value == 39) foreground = Color.BLACK;
                else if (value >= 40 && value <= 47) background = standardColor(value - 40, false);
                else if (value >= 100 && value <= 107) background = standardColor(value - 100, true);
                else if (value == 49) background = Color.WHITE;
            }
        }

        private void appendText(String value) {
            if (value.isEmpty()) return;
            Style style = document.addStyle(null, null);
            StyleConstants.setForeground(style, foreground);
            StyleConstants.setBackground(style, background);
            StyleConstants.setBold(style, bold);
            try {
                document.insertString(document.getLength(), value, style);
                if (document.getLength() > MAX_VIEW_CHARS) {
                    document.remove(0, document.getLength() - MAX_VIEW_CHARS);
                }
            } catch (BadLocationException e) {
                throw new IllegalStateException("日志渲染失败", e);
            }
        }

        private static Color standardColor(int color, boolean bright) {
            Color[] normal = {Color.BLACK, new Color(198, 40, 40), new Color(46, 125, 50), new Color(249, 168, 37),
                    new Color(25, 118, 210), new Color(123, 31, 162), new Color(0, 137, 123), new Color(97, 97, 97)};
            Color[] intense = {new Color(97, 97, 97), new Color(239, 83, 80), new Color(102, 187, 106), new Color(255, 202, 40),
                    new Color(66, 165, 245), new Color(171, 71, 188), new Color(38, 166, 154), Color.WHITE};
            return (bright ? intense : normal)[color];
        }
    }

    private void togglePolling() {
        running = !running;
        updateStartStyle();
        updateMessageIndicators();
        if (running) {
            status.setText("正在启动轮询");
            updateGroupMentionConsumer();
            refreshAsync();
            try {
                schedulePolling(settingProxy.getPollingIntervalSeconds());
            } catch (IOException e) {
                status.setText("读取轮询间隔失败: " + e.getMessage());
            }
        } else {
            if (pollingTask != null) pollingTask.cancel(false);
            stopGroupMentionConsumer();
            status.setText("已暂停");
        }
    }

    private void updateGroupMentionConsumer() {
        if (listenGroupMention.isSelected()) {
            startGroupMentionConsumer();
        } else {
            stopGroupMentionConsumer();
        }
    }

    private void startGroupMentionConsumer() {
        try {
            service.startGroupMentionConsumer(console, message -> SwingUtilities.invokeLater(() -> {
                if (hasNewImportantMessage(model.messages, Collections.singletonList(message), service.getCurrentUserName())) playImportantSound();
                model.add(message);
                updateMessageIndicators();
                status.setText("收到群聊@我消息");
            }));
        } catch (Exception e) {
            status.setText("群聊@我订阅启动失败: " + e.getMessage());
        }
    }

    private void stopGroupMentionConsumer() {
        service.stopGroupMentionConsumer();
    }

    private void updateStartStyle() {
        Color textColor = running ? new Color(198, 40, 40) : new Color(46, 125, 50);
        String text = running ? "暂停轮询" : "开始轮询";
        start.setForeground(textColor);
        start.setText(text);
        start.repaint();
        focusStart.setForeground(textColor);
        focusStart.setText(text);
        focusStart.repaint();
    }

    private void schedulePolling(int intervalSeconds) {
        if (pollingTask != null) pollingTask.cancel(false);
        pollingTask = executor.scheduleAtFixedRate(this::refreshAsync, intervalSeconds, intervalSeconds, TimeUnit.SECONDS);
    }

    private void enterFocusMode() {
        if (focusMode) return;
        saveWindowBounds("main", this);
        focusMode = true;
        dismissedFocusImportantMessageId = null;
        activeFocusListUnimportant = null;
        ensureFocusWindow();
        focusWindow.setSize(FOCUS_WIDTH, FOCUS_HEIGHT);
        int locationX = focusLocationSaved ? focusX : 12;
        int locationY = focusLocationSaved ? focusY : 12;
        focusWindow.setLocation(locationX, locationY);
        focusWindow.setVisible(true);
        MentionFrame.this.setVisible(false);
        updateMessageIndicators();
    }

    private void exitFocusMode() {
        if (!focusMode) return;
        activeFocusListUnimportant = null;
        hideFocusListPopup();
        hideFocusImportantPopup();
        if (focusWindow != null) {
            focusX = focusWindow.getX();
            focusY = focusWindow.getY();
            focusWindow.setVisible(false);
        }
        saveFocusLocationIfChanged();
        focusMode = false;
        setVisible(true);
        toFront();
    }

    private void ensureFocusWindow() {
        if (focusWindow != null) return;
        focusWindow = new JFrame("钉钉消息提醒 - 专注模式");
        focusWindow.setUndecorated(true);
        focusWindow.setAlwaysOnTop(true);
        focusWindow.setMinimumSize(new Dimension(FOCUS_WIDTH, FOCUS_HEIGHT));
        focusWindow.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        focusWindow.setContentPane(focusContent);
        focusWindow.addComponentListener(new ComponentAdapter() {
            @Override public void componentMoved(ComponentEvent event) {
                positionFocusPopups();
            }
            @Override public void componentResized(ComponentEvent event) {
                if (focusListPopup != null && focusListPopup.isVisible()) {
                    resizeFocusListPopup();
                }
                if (focusImportantPopup != null && focusImportantPopup.isVisible()) {
                    resizeFocusImportantPopup();
                }
                positionFocusPopups();
            }
        });
    }

    private JDialog createFocusPopupDialog() {
        ensureFocusWindow();
        JDialog dialog = new JDialog(focusWindow);
        dialog.setUndecorated(true);
        dialog.setAlwaysOnTop(true);
        dialog.setFocusableWindowState(false);
        dialog.setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
        return dialog;
    }

    private JPanel buildFocusPopupHeader(JLabel titleLabel, JButton closeButton, Color titleColor, Runnable onClose) {
        titleLabel.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        titleLabel.setForeground(titleColor);
        titleLabel.setMinimumSize(new Dimension(0, 0));

        closeButton.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
        closeButton.setMargin(new Insets(0, 6, 0, 6));
        closeButton.setFocusable(false);
        closeButton.setToolTipText("关闭");
        closeButton.addActionListener(e -> onClose.run());

        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        header.add(titleLabel, BorderLayout.CENTER);
        header.add(closeButton, BorderLayout.EAST);
        return header;
    }

    private JTextArea createFocusPopupTextArea(int fontSize) {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, fontSize));
        area.setForeground(Color.WHITE);
        area.setBackground(new Color(44, 48, 54));
        area.setBorder(BorderFactory.createEmptyBorder());
        area.setOpaque(true);
        return area;
    }

    private JScrollPane createFocusPopupScrollPane(Component view) {
        JScrollPane scroll = new JScrollPane(view);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
        scroll.getViewport().setBackground(new Color(44, 48, 54));
        return scroll;
    }

    private void ensureFocusImportantPopup() {
        if (focusImportantPopup != null) return;
        focusImportantPopup = createFocusPopupDialog();
        focusImportantContent.setBackground(new Color(44, 48, 54));
        focusImportantContent.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(198, 40, 40), 2),
                BorderFactory.createEmptyBorder(8, 10, 10, 10)));
        focusImportantTitle.setText("重要消息");
        focusImportantHeader = buildFocusPopupHeader(focusImportantTitle, focusImportantClose,
                new Color(255, 213, 213), () -> {
                    dismissedFocusImportantMessageId = currentFocusImportantMessageId;
                    hideFocusImportantPopup();
                });

        focusImportantBody.setEditable(false);
        focusImportantBody.setLineWrap(true);
        focusImportantBody.setWrapStyleWord(true);
        focusImportantBody.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        focusImportantBody.setForeground(Color.WHITE);
        focusImportantBody.setBackground(new Color(44, 48, 54));
        focusImportantBody.setBorder(BorderFactory.createEmptyBorder());
        focusImportantBody.setOpaque(true);

        focusImportantScroll = createFocusPopupScrollPane(focusImportantBody);
        focusImportantContent.add(focusImportantHeader, BorderLayout.NORTH);
        focusImportantContent.add(focusImportantScroll, BorderLayout.CENTER);
        focusImportantPopup.setContentPane(focusImportantContent);
    }

    private void ensureFocusListPopup() {
        if (focusListPopup != null) return;
        focusListPopup = createFocusPopupDialog();
        focusListContent.setBackground(new Color(44, 48, 54));
        focusListHeader = buildFocusPopupHeader(focusListTitle, focusListClose, Color.WHITE, this::closeFocusListPopup);
        focusListItemsPanel.setLayout(new BoxLayout(focusListItemsPanel, BoxLayout.Y_AXIS));
        focusListItemsPanel.setBackground(new Color(44, 48, 54));
        focusListItemsPanel.setOpaque(true);
        focusListScroll = createFocusPopupScrollPane(focusListItemsPanel);
        focusListContent.add(focusListHeader, BorderLayout.NORTH);
        focusListContent.add(focusListScroll, BorderLayout.CENTER);
        focusListPopup.setContentPane(focusListContent);
    }

    private void toggleFocusListPopup(boolean unimportant) {
        if (!focusMode) return;
        if (activeFocusListUnimportant != null && activeFocusListUnimportant.booleanValue() == unimportant) {
            closeFocusListPopup();
            return;
        }
        activeFocusListUnimportant = Boolean.valueOf(unimportant);
        updateFocusListPopup();
        updateFocusImportantPopup();
    }

    private void closeFocusListPopup() {
        activeFocusListUnimportant = null;
        hideFocusListPopup();
        updateFocusImportantPopup();
    }

    private void updateFocusListPopup() {
        if (!focusMode || activeFocusListUnimportant == null) {
            hideFocusListPopup();
            return;
        }
        ensureFocusListPopup();
        boolean unimportant = activeFocusListUnimportant.booleanValue();
        Color borderColor = unimportant ? new Color(97, 97, 97) : new Color(25, 118, 210);
        focusListContent.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(borderColor, 2),
                BorderFactory.createEmptyBorder(8, 10, 10, 10)));
        List<MentionMessage> messages = (unimportant ? unimportantModel : model).messagesNewestFirst();
        focusListTitle.setText((unimportant ? "忽略消息（" : "关注消息（") + messages.size() + "）");
        focusListItemsPanel.removeAll();
        if (messages.isEmpty()) {
            JLabel empty = new JLabel("暂无消息", JLabel.CENTER);
            empty.setForeground(new Color(176, 184, 192));
            empty.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            empty.setBorder(BorderFactory.createEmptyBorder(10, 4, 10, 4));
            empty.setAlignmentX(Component.LEFT_ALIGNMENT);
            focusListItemsPanel.add(empty);
        } else {
            for (int i = 0; i < messages.size(); i++) {
                JTextArea textArea = createFocusPopupTextArea(12);
                textArea.setText(plainMessageText(messages.get(i)));
                textArea.setCaretPosition(0);
                JPanel itemPanel = new JPanel(new BorderLayout());
                itemPanel.setOpaque(false);
                itemPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
                int bottomPadding = i < messages.size() - 1 ? 6 : 2;
                int topPadding = i == 0 ? 2 : 6;
                if (i < messages.size() - 1) {
                    itemPanel.setBorder(BorderFactory.createCompoundBorder(
                            BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(68, 74, 82)),
                            BorderFactory.createEmptyBorder(topPadding, 0, bottomPadding, 0)));
                } else {
                    itemPanel.setBorder(BorderFactory.createEmptyBorder(topPadding, 0, bottomPadding, 0));
                }
                itemPanel.add(textArea, BorderLayout.CENTER);
                focusListItemsPanel.add(itemPanel);
            }
        }
        resizeFocusListPopup();
        positionFocusPopups();
        if (!focusListPopup.isVisible()) {
            focusListPopup.setVisible(true);
        }
    }

    private void resizeFocusListPopup() {
        if (focusListPopup == null) return;
        if (!focusListPopup.isDisplayable()) {
            focusListPopup.addNotify();
        }
        int popupWidth = focusWindowWidth();
        Insets insets = focusListContent.getInsets();
        int bodyWidth = Math.max(80, popupWidth - insets.left - insets.right);
        int measuredHeight = measureFocusListItemsHeight(bodyWidth);
        if (measuredHeight > FOCUS_LIST_MAX_BODY_HEIGHT) {
            int scrollbarWidth = focusListScroll.getVerticalScrollBar().getPreferredSize().width;
            int scrollableWidth = Math.max(80, bodyWidth - Math.max(scrollbarWidth, 14));
            measuredHeight = measureFocusListItemsHeight(scrollableWidth);
        }
        int bodyHeight = Math.min(measuredHeight, FOCUS_LIST_MAX_BODY_HEIGHT);
        focusListScroll.setPreferredSize(new Dimension(bodyWidth, bodyHeight));
        int headerHeight = focusListHeader.getPreferredSize().height;
        int vgap = ((BorderLayout) focusListContent.getLayout()).getVgap();
        int totalHeight = insets.top + headerHeight + vgap + bodyHeight + insets.bottom;
        focusListPopup.setSize(popupWidth, totalHeight);
        focusListItemsPanel.revalidate();
        focusListContent.revalidate();
        focusListPopup.validate();
    }

    private int measureFocusListItemsHeight(int availableWidth) {
        int totalHeight = 0;
        for (Component child : focusListItemsPanel.getComponents()) {
            if (child instanceof JPanel) {
                JPanel itemPanel = (JPanel) child;
                Insets itemInsets = itemPanel.getInsets();
                int innerWidth = Math.max(40, availableWidth - itemInsets.left - itemInsets.right);
                int textHeight = 16;
                for (Component inner : itemPanel.getComponents()) {
                    if (inner instanceof JTextArea) {
                        inner.setSize(new Dimension(innerWidth, Short.MAX_VALUE));
                        textHeight = Math.max(inner.getPreferredSize().height, 16);
                    }
                }
                int itemHeight = itemInsets.top + textHeight + itemInsets.bottom;
                itemPanel.setPreferredSize(new Dimension(availableWidth, itemHeight));
                itemPanel.setMaximumSize(new Dimension(availableWidth, itemHeight));
                totalHeight += itemHeight;
            } else {
                int childHeight = Math.max(child.getPreferredSize().height, 32);
                if (child instanceof javax.swing.JComponent) {
                    javax.swing.JComponent component = (javax.swing.JComponent) child;
                    component.setPreferredSize(new Dimension(availableWidth, childHeight));
                    component.setMaximumSize(new Dimension(availableWidth, childHeight));
                }
                totalHeight += childHeight;
            }
        }
        return Math.max(totalHeight, 32);
    }

    private void updateFocusImportantPopup() {
        if (!focusMode || activeFocusListUnimportant != null) {
            if (!focusMode) {
                currentFocusImportantMessageId = null;
            }
            hideFocusImportantPopup();
            return;
        }
        MentionMessage latest = model.latestImportantMessage();
        if (latest == null) {
            currentFocusImportantMessageId = null;
            dismissedFocusImportantMessageId = null;
            hideFocusImportantPopup();
            return;
        }
        String messageId = latest.getMessageId();
        if (sameMessageId(messageId, dismissedFocusImportantMessageId)) {
            hideFocusImportantPopup();
            return;
        }
        ensureFocusImportantPopup();
        currentFocusImportantMessageId = messageId;
        focusImportantTitle.setText("重要消息");
        focusImportantBody.setText(plainMessageText(latest));
        focusImportantBody.setCaretPosition(0);
        resizeFocusImportantPopup();
        positionFocusPopups();
        if (!focusImportantPopup.isVisible()) {
            focusImportantPopup.setVisible(true);
        }
    }

    private void resizeFocusImportantPopup() {
        if (focusImportantPopup == null) return;
        if (!focusImportantPopup.isDisplayable()) {
            focusImportantPopup.addNotify();
        }
        int popupWidth = focusWindowWidth();
        Insets insets = focusImportantContent.getInsets();
        int bodyWidth = Math.max(80, popupWidth - insets.left - insets.right);
        focusImportantBody.setSize(new Dimension(bodyWidth, Short.MAX_VALUE));
        int measuredBodyHeight = Math.max(focusImportantBody.getPreferredSize().height, 20);
        if (measuredBodyHeight > FOCUS_POPUP_MAX_BODY_HEIGHT) {
            int scrollbarWidth = focusImportantScroll.getVerticalScrollBar().getPreferredSize().width;
            int scrollableBodyWidth = Math.max(80, bodyWidth - Math.max(scrollbarWidth, 14));
            focusImportantBody.setSize(new Dimension(scrollableBodyWidth, Short.MAX_VALUE));
            measuredBodyHeight = Math.max(focusImportantBody.getPreferredSize().height, 20);
        }
        int bodyHeight = Math.min(measuredBodyHeight, FOCUS_POPUP_MAX_BODY_HEIGHT);
        focusImportantScroll.setPreferredSize(new Dimension(bodyWidth, bodyHeight));
        int headerHeight = focusImportantHeader.getPreferredSize().height;
        int vgap = ((BorderLayout) focusImportantContent.getLayout()).getVgap();
        int totalHeight = insets.top + headerHeight + vgap + bodyHeight + insets.bottom;
        focusImportantPopup.setSize(popupWidth, totalHeight);
        focusImportantContent.revalidate();
        focusImportantPopup.validate();
    }

    private void positionFocusPopups() {
        if (focusWindow == null) return;
        int x = focusWindow.getX();
        int y = focusWindow.getY() + focusWindow.getHeight() + FOCUS_POPUP_GAP;
        if (focusImportantPopup != null) {
            focusImportantPopup.setLocation(x, y);
        }
        if (focusListPopup != null) {
            focusListPopup.setLocation(x, y);
        }
    }

    private void hideFocusImportantPopup() {
        if (focusImportantPopup != null && focusImportantPopup.isVisible()) {
            focusImportantPopup.setVisible(false);
        }
    }

    private void hideFocusListPopup() {
        if (focusListPopup != null && focusListPopup.isVisible()) {
            focusListPopup.setVisible(false);
        }
    }

    private int focusWindowWidth() {
        return focusWindow != null && focusWindow.getWidth() > 0 ? focusWindow.getWidth() : FOCUS_WIDTH;
    }

    static String plainMessageText(MentionMessage message) {
        String content = message == null || message.getText() == null ? "" : message.getText().trim();
        String body = content.isEmpty() ? "(无文本内容)" : content;
        if (message == null) return body;
        String sender = message.getSenderName() == null ? "" : message.getSenderName().trim();
        if (sender.isEmpty()) sender = "未知发送者";
        String conversation = message.getConversationName() == null ? "" : message.getConversationName().trim();
        StringBuilder builder = new StringBuilder(sender);
        if (!message.isSingleChat() && !conversation.isEmpty()) {
            builder.append('[').append(conversation).append(']');
        }
        builder.append("：\n").append(body);
        return builder.toString();
    }

    JButton getFocusButton() { return focus; }

    JButton getRefreshButton() { return refresh; }

    JButton getMarkAllReadButton() { return markAllRead; }

    JButton getClearReadButton() { return clearRead; }

    JFrame getFocusWindow() { return focusWindow; }

    String getFocusCountText() {
        return focusUnreadLabel.getText()
                + focusImportantLabel.getText()
                + focusSeparatorLabel.getText()
                + focusIgnoredLabel.getText()
                + focusPausedLabel.getText();
    }

    JLabel getFocusUnreadLabel() { return focusUnreadLabel; }

    JLabel getFocusIgnoredLabel() { return focusIgnoredLabel; }

    JButton getStartButton() { return start; }

    JButton getFocusStartButton() { return focusStart; }

    JButton getFocusClearReadButton() { return focusClearRead; }

    JButton getFocusMarkIgnoredReadButton() { return focusMarkIgnoredRead; }

    JButton getFocusMarkAllReadButton() { return focusMarkAllRead; }

    JButton getFocusCloseAppButton() { return focusCloseApp; }

    boolean isFocusMode() { return focusMode; }

    JDialog getFocusImportantPopup() { return focusImportantPopup; }

    JLabel getFocusImportantTitleLabel() { return focusImportantTitle; }

    JTextArea getFocusImportantBodyArea() { return focusImportantBody; }

    JButton getFocusImportantCloseButton() { return focusImportantClose; }

    JDialog getFocusListPopup() { return focusListPopup; }

    JLabel getFocusListTitleLabel() { return focusListTitle; }

    JPanel getFocusListItemsPanel() { return focusListItemsPanel; }

    JButton getFocusListCloseButton() { return focusListClose; }

    private void updateMessageIndicators() {
        int unreadCount = model.getRowCount();
        int unimportantCount = unimportantModel.getRowCount();
        boolean hasDingMessage = model.hasDingMessage();

        focusUnreadLabel.setText("未读 " + unreadCount);
        focusImportantLabel.setText(" [ ⚠ " + model.importantCount() + " ]");
        focusSeparatorLabel.setText("｜");
        focusIgnoredLabel.setText("忽略 " + unimportantCount);
        focusPausedLabel.setText(running ? "" : "[⏸]");

        Color foreground;
        if (!running) {
            focusContent.setBackground(new Color(249, 168, 37));
            foreground = Color.BLACK;
        } else if (hasDingMessage || model.importantCount() > 0) {
            focusContent.setBackground(new Color(198, 40, 40));
            foreground = Color.WHITE;
        } else if (unreadCount > 0) {
            focusContent.setBackground(new Color(25, 118, 210));
            foreground = Color.WHITE;
        } else {
            focusContent.setBackground(new Color(33, 37, 41));
            foreground = Color.WHITE;
        }
        focusUnreadLabel.setForeground(foreground);
        focusImportantLabel.setForeground(foreground);
        focusSeparatorLabel.setForeground(foreground);
        focusIgnoredLabel.setForeground(foreground);
        focusPausedLabel.setForeground(foreground);
        focusCloseApp.setForeground(foreground);

        focusClearRead.setEnabled(model.hasUnpinnedViewedOrRepliedMessages()
                || unimportantModel.hasUnpinnedViewedOrRepliedMessages());
        focusMarkIgnoredRead.setEnabled(unimportantModel.hasUnpinnedMessages());
        focusMarkAllRead.setEnabled(model.hasUnpinnedMessages() || unimportantModel.hasUnpinnedMessages());
        updateFocusListPopup();
        updateFocusImportantPopup();
        if (messageTabs != null) {
            messageTabs.setTitleAt(0, mainTabTitle());
            messageTabs.setTitleAt(1, unimportantTabTitle());
            updateTabStyles();
        }
    }

    private void updateTabStyles() {
        updateTabStyles(messageTabs);
    }

    private void updateTabStyles(JTabbedPane tabs) {
        if (tabs == null) return;
        Color selectedColor = new Color(34, 139, 34);
        Color normalColor = UIManager.getColor("TabbedPane.foreground");
        if (normalColor == null) normalColor = Color.DARK_GRAY;
        for (int i = 0; i < tabs.getTabCount(); i++) {
            tabs.setForegroundAt(i, i == tabs.getSelectedIndex() ? selectedColor : normalColor);
        }
    }

    private void refreshAsync() {
        if (!running && !SwingUtilities.isEventDispatchThread()) return;
        if (!refreshInProgress.compareAndSet(false, true)) {
            console.warning("跳过本次刷新：上一轮刷新仍在执行");
            SwingUtilities.invokeLater(() -> status.setText("已跳过刷新：上一轮仍在执行"));
            return;
        }
        SwingUtilities.invokeLater(() -> status.setText("正在刷新未读会话"));
        refreshExecutor.submit(() -> {
            try {
                List<MentionMessage> messages = service.refresh(console);
                recordMediaOccurrences(messages);
                recordMediaOccurrences(service.messages(true));
                migrateFrequentMedia();
                SwingUtilities.invokeLater(() -> {
                    refreshingTableSelection = true;
                    try {
                        String currentSelectedMessageId = currentTable() == unimportantMessageTable
                                ? lastUnimportantSelectedMessageId : lastSelectedMessageId;
                        Set<String> selectedMessageIds = selectedMessageIds(messageTable);
                        Set<String> selectedUnimportantMessageIds = selectedMessageIds(unimportantMessageTable);
                        boolean newImportantMessage = hasNewImportantMessage(model.messages, messages, service.getCurrentUserName());
                        model.setMessages(messages);
                        unimportantModel.setMessages(service.messages(true));
                        if (newImportantMessage) playImportantSound();
                        restoreSelections(messageTable, selectedMessageIds);
                        restoreSelections(unimportantMessageTable, selectedUnimportantMessageIds);
                        String refreshedSelectedMessageId = currentTable() == unimportantMessageTable
                                ? lastUnimportantSelectedMessageId : lastSelectedMessageId;
                        if (!sameMessageId(currentSelectedMessageId, refreshedSelectedMessageId)) {
                            messageDetailView.setMessage(selected(currentTable()));
                        }
                        updateMessageIndicators();
                        status.setText("上次刷新: " + new SimpleDateFormat("HH:mm:ss").format(new java.util.Date()) + "，共 " + messages.size() + " 条");
                    } finally {
                        refreshingTableSelection = false;
                    }
                });
            } catch (Throwable e) {
                console.error("刷新未读会话失败: " + e.getMessage());
                SwingUtilities.invokeLater(() -> status.setText("刷新失败: " + e.getMessage()));
            } finally {
                refreshInProgress.set(false);
            }
        });
    }

    static boolean hasNewImportantMessage(List<MentionMessage> current, List<MentionMessage> incoming, String currentUserName) {
        Set<String> currentIds = new HashSet<String>();
        for (MentionMessage message : current) currentIds.add(message.getMessageId());
        for (MentionMessage message : incoming) {
            if (!message.isImportant() || currentIds.contains(message.getMessageId())) continue;
            String senderName = message.getSenderName();
            if (currentUserName == null || senderName == null || !currentUserName.equals(senderName.trim())) return true;
        }
        return false;
    }

    private void playImportantSound() {
        soundExecutor.submit(() -> {
            try {
                if (!settingProxy.isImportantSoundEnabled()) return;
                NotificationSound.playDingDong();
            } catch (Exception e) {
                console.warning("播放重要消息提示音失败: " + e.getMessage());
            }
        });
    }

    private void markReadAsync(JTable table) {
        List<MentionMessage> messages = selectedMessages(table);
        if (messages.isEmpty()) { JOptionPane.showMessageDialog(this, "请先选择消息"); return; }
        for (MentionMessage message : messages) {
            if (messageDetailView != null) messageDetailView.clearDraft(message);
            cleanupCachedMedia(message);
            service.dismiss(message);
            tableModel(table).remove(message);
        }
        table.clearSelection();
        updateMessageIndicators();
        if (isCurrentTable(table)) messageDetailView.setMessage(selectedForDetail(table));
        int backendCount = 0;
        for (MentionMessage message : messages) if (message.supportsBackendMarkRead()) backendCount++;
        status.setText("已移除 " + messages.size() + " 条，正在后台标记已读");
        if (backendCount > 0) service.markReadInBackground(console, messages);
    }

    private void togglePinnedAsync(JTable table) {
        List<MentionMessage> messages = selectedMessages(table);
        if (messages.isEmpty()) { JOptionPane.showMessageDialog(this, "请先选择消息"); return; }
        boolean pinning = false;
        for (MentionMessage message : messages) if (!message.isPinned()) { pinning = true; break; }
        for (MentionMessage message : messages) message.setPinned(pinning);
        tableModel(table).fireTableDataChanged();
        status.setText((pinning ? "已钉住 " : "已取消钉住 ") + messages.size() + " 条消息");
    }

    private void removeAllAsync(JTable table) {
        if (table == null) throw new IllegalArgumentException("table must not be null");
        boolean unimportantTable = table == unimportantMessageTable;
        List<MentionMessage> messages = service.drainMessages(service.messages(unimportantTable));
        int backendCount = countBackendMarkRead(messages);
        removeDrainedMessages(table, unimportantTable, messages,
                "正在标记" + (unimportantTable ? "忽略" : "关注") + "列表消息: " + backendCount + " 条");
    }

    private void clearReadAsync(JTable table) {
        if (table == null) throw new IllegalArgumentException("table must not be null");
        boolean unimportantTable = table == unimportantMessageTable;
        List<MentionMessage> messages = service.drainViewedMessages(service.messages(unimportantTable));
        if (messages.isEmpty()) {
            status.setText("当前列表没有已读消息");
            return;
        }
        removeDrainedMessages(table, unimportantTable, messages, "已清空 " + messages.size() + " 条已读消息");
    }

    private void removeDrainedMessages(JTable table, boolean unimportantTable,
                                       List<MentionMessage> messages, String statusText) {
        clearMessagesFromUi(messages);
        tableModel(table).setMessages(service.messages(unimportantTable));
        if (isCurrentTable(table)) messageDetailView.setMessage(selectedForDetail(table));
        updateMessageIndicators();
        status.setText(statusText);
        if (!messages.isEmpty()) service.markReadInBackground(console, messages);
    }

    private void clearAllReadAndRepliedAsync() {
        List<MentionMessage> mainMessages = service.drainViewedOrRepliedMessages(service.messages(false));
        List<MentionMessage> ignoredMessages = service.drainViewedOrRepliedMessages(service.messages(true));
        if (mainMessages.isEmpty() && ignoredMessages.isEmpty()) {
            status.setText("当前没有已读或已回消息");
            return;
        }
        List<MentionMessage> allMessages = new ArrayList<MentionMessage>(mainMessages.size() + ignoredMessages.size());
        allMessages.addAll(mainMessages);
        allMessages.addAll(ignoredMessages);
        clearMessagesFromUi(allMessages);
        model.setMessages(service.messages(false));
        unimportantModel.setMessages(service.messages(true));
        if (messageDetailView != null) {
            messageDetailView.setMessage(selectedForDetail(currentTable()));
        }
        updateMessageIndicators();
        status.setText("已清空 " + allMessages.size() + " 条已读或已回消息");
        service.markReadInBackground(console, allMessages);
    }

    private void markAllMessagesReadAsync() {
        List<MentionMessage> mainMessages = service.drainMessages(service.messages(false));
        List<MentionMessage> ignoredMessages = service.drainMessages(service.messages(true));
        List<MentionMessage> allMessages = new ArrayList<MentionMessage>(mainMessages.size() + ignoredMessages.size());
        allMessages.addAll(mainMessages);
        allMessages.addAll(ignoredMessages);
        clearMessagesFromUi(allMessages);
        model.setMessages(service.messages(false));
        unimportantModel.setMessages(service.messages(true));
        if (messageDetailView != null) {
            messageDetailView.setMessage(selectedForDetail(currentTable()));
        }
        updateMessageIndicators();
        int backendCount = countBackendMarkRead(allMessages);
        status.setText("正在标记所有列表消息: " + backendCount + " 条");
        if (!allMessages.isEmpty()) service.markReadInBackground(console, allMessages);
    }

    void syncMessagesFromService() {
        SwingUtilities.invokeLater(() -> {
            model.setMessages(service.messages(false));
            unimportantModel.setMessages(service.messages(true));
            if (messageDetailView != null) {
                messageDetailView.setMessage(selectedForDetail(currentTable()));
            }
            updateMessageIndicators();
        });
    }

    void syncConfigFromService() {
        SwingUtilities.invokeLater(() -> {
            try {
                loadSynchronizedSettings(settingProxy.read());
            } catch (IOException ignored) {
            }
        });
    }

    private void clearMessagesFromUi(List<MentionMessage> messages) {
        if (messageDetailView != null) {
            for (MentionMessage message : messages) messageDetailView.clearDraft(message);
        }
        cleanupCachedMedia(messages);
    }

    private static int countBackendMarkRead(List<MentionMessage> messages) {
        int backendCount = 0;
        for (MentionMessage message : messages) {
            if (message.supportsBackendMarkRead()) backendCount++;
        }
        return backendCount;
    }

    private MessageModel tableModel(JTable table) {
        return table == unimportantMessageTable ? unimportantModel : model;
    }

    private void updateMessageStatus(MentionMessage message) {
        model.updateStatus(message);
        unimportantModel.updateStatus(message);
    }

    private void cleanupCachedMedia(MentionMessage message) {
        if (message == null) return;
        cleanupCachedMedia(message.getText(), message.getConversationId());
    }

    private void cleanupCachedMedia(List<MentionMessage> messages) {
        if (messages == null) return;
        for (MentionMessage message : messages) cleanupCachedMedia(message);
    }

    private void cleanupCachedMedia(String text, String conversationId) {
        if (conversationId == null || conversationId.trim().isEmpty()) return;
        for (String mediaId : mediaIds(text)) {
            File file = downloadMediaFile(conversationId, mediaId);
            if (file.isFile() && !file.delete()) {
                file.deleteOnExit();
            }
        }
    }

    private synchronized void recordMediaOccurrences(List<MentionMessage> messages) {
        if (messages == null) return;
        for (MentionMessage message : messages) {
            if (message == null || message.getMessageId() == null
                    || !countedMediaMessageIds.add(message.getMessageId())) continue;
            for (String mediaId : mediaIds(message.getText())) {
                Integer count = mediaOccurrenceCounts.get(mediaId);
                mediaOccurrenceCounts.put(mediaId, count == null ? 1 : count + 1);
                Set<String> conversationIds = mediaConversationIds.get(mediaId);
                if (conversationIds == null) {
                    conversationIds = new HashSet<String>();
                    mediaConversationIds.put(mediaId, conversationIds);
                }
                if (message.getConversationId() != null && !message.getConversationId().trim().isEmpty()) {
                    conversationIds.add(message.getConversationId());
                }
            }
        }
    }

    private synchronized void migrateFrequentMedia() {
        for (String mediaId : mediaOccurrenceCounts.keySet()) {
            Integer occurrences = mediaOccurrenceCounts.get(mediaId);
            if (occurrences == null || occurrences < 10) continue;
            Set<String> conversationIds = mediaConversationIds.get(mediaId);
            if (conversationIds == null) continue;
            for (String conversationId : conversationIds) {
                migrateMediaFile(conversationId, mediaId);
            }
        }
    }

    private void migrateMediaFile(String conversationId, String mediaId) {
        File source = downloadMediaFile(conversationId, mediaId);
        if (!source.isFile()) return;
        File cacheDir = mediaCacheDir();
        if (!cacheDir.isDirectory() && !cacheDir.mkdirs()) {
            console.debug("创建图片长期缓存目录失败: " + cacheDir.getAbsolutePath());
            return;
        }
        File target = new File(cacheDir, mediaFileName(conversationId, mediaId));
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            console.debug("迁移图片到长期缓存失败: " + source.getAbsolutePath() + " -> "
                    + target.getAbsolutePath() + ", " + e.getMessage());
        }
    }

    private List<String> mediaIds(String text) {
        List<String> mediaIds = new ArrayList<String>();
        if (text == null || text.isEmpty()) return mediaIds;
        Matcher matcher = MEDIA_OR_URL_PATTERN.matcher(text);
        while (matcher.find()) {
            String mediaId = matcher.group(2);
            if (mediaId != null) mediaIds.add(mediaId);
        }
        return mediaIds;
    }

    private static File existingMediaFile(String conversationId, String mediaId) {
        File cacheFile = new File(mediaCacheDir(), mediaFileName(conversationId, mediaId));
        return cacheFile.isFile() ? cacheFile : downloadMediaFile(conversationId, mediaId);
    }

    private static File downloadMediaFile(String conversationId, String mediaId) {
        File tmpDir = new File(configRoot(), "tmp");
        if (!tmpDir.isDirectory() && !tmpDir.mkdirs()) {
            throw new IllegalStateException("创建缓存目录失败: " + tmpDir.getAbsolutePath());
        }
        return new File(tmpDir, mediaFileName(conversationId, mediaId));
    }

    private static File mediaCacheDir() {
        return new File(configRoot(), "tmp/cache");
    }

    private static String mediaFileName(String conversationId, String mediaId) {
        return safeToken(conversationId) + "__" + safeToken(mediaId) + ".jpg";
    }

    private static String configRoot() {
        return System.getProperty("config.dir", System.getProperty("user.dir"));
    }

    private static String safeToken(String value) {
        if (value == null || value.trim().isEmpty()) return "unknown";
        return value.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private MentionMessage selected(JTable table) {
        if (table == null) return null;
        int row = table.getSelectedRow();
        if (row < 0) return null;
        int modelRow = table.convertRowIndexToModel(row);
        MessageModel tableModel = tableModel(table);
        return tableModel.get(modelRow);
    }

    private MentionMessage selectedForDetail(JTable table) {
        String id = table == unimportantMessageTable ? lastUnimportantSelectedMessageId : lastSelectedMessageId;
        if (id != null) {
            MessageModel tableModel = tableModel(table);
            for (int i = 0; i < tableModel.getRowCount(); i++) {
                MentionMessage message = tableModel.get(i);
                if (id.equals(message.getMessageId())) return message;
            }
        }
        return selected(table);
    }

    private List<MentionMessage> selectedMessages(JTable table) {
        List<MentionMessage> messages = new ArrayList<MentionMessage>();
        if (table == null) return messages;
        MessageModel tableModel = tableModel(table);
        for (int row : table.getSelectedRows()) {
            int modelRow = table.convertRowIndexToModel(row);
            if (modelRow >= 0 && modelRow < tableModel.getRowCount()) messages.add(tableModel.get(modelRow));
        }
        return messages;
    }

    private static boolean sameMessageId(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    private static Set<String> selectedMessageIds(JTable table) {
        Set<String> messageIds = new HashSet<String>();
        if (table == null) return messageIds;
        MessageModel tableModel = (MessageModel) table.getModel();
        for (int row : table.getSelectedRows()) {
            int modelRow = table.convertRowIndexToModel(row);
            if (modelRow < 0 || modelRow >= tableModel.getRowCount()) continue;
            MentionMessage message = tableModel.get(modelRow);
            if (message != null && message.getMessageId() != null) messageIds.add(message.getMessageId());
        }
        return messageIds;
    }

    private static void restoreSelections(JTable table, Set<String> messageIds) {
        if (table == null) return;
        table.clearSelection();
        if (messageIds == null || messageIds.isEmpty()) return;
        MessageModel tableModel = (MessageModel) table.getModel();
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            MentionMessage message = tableModel.get(i);
            if (message == null || !messageIds.contains(message.getMessageId())) continue;
            int viewRow = table.convertRowIndexToView(i);
            if (viewRow >= 0) table.addRowSelectionInterval(viewRow, viewRow);
        }
    }

    private void loadSettings() {
        try {
            JSONObject config = settingProxy.read();
            loadSynchronizedSettings(config);
            lookback.setText(configValue(config, "lookbackMinutes", "180"));
            pollingInterval.setText(configValue(config, "pollingIntervalSeconds", "60"));
            wechatAppId.setText(configValue(config, MentionSettingProxy.WECHAT_APP_ID_KEY, ""));
            wechatAppSecret.setText(configValue(config, MentionSettingProxy.WECHAT_APP_SECRET_KEY, ""));
            wechatOpenId.setText(configValue(config, MentionSettingProxy.OPEN_ID_KEY, ""));
            wechatTemplateId.setText(configValue(config, MentionSettingProxy.WECHAT_TEMPLATE_ID_KEY, ""));
            wechatEnvId.setText(configValue(config, MentionSettingProxy.WECHAT_ENV_ID_KEY, ""));
            listenGroupMention.setSelected(config.getBooleanValue("listenGroupMention"));
            importantSoundEnabled.setSelected(config.getBooleanValue(MentionSettingProxy.IMPORTANT_SOUND_ENABLED));
            JSONObject place = config.getJSONObject(MentionSettingProxy.PLACE_KEY);
            focusX = place != null && place.containsKey("focusX") ? place.getIntValue("focusX") : -1;
            focusY = place != null && place.containsKey("focusY") ? place.getIntValue("focusY") : -1;
            savedFocusX = focusX;
            savedFocusY = focusY;
            focusLocationSaved = place != null && place.containsKey("focusX") && place.containsKey("focusY");
            restoreWindowBounds(this, "main", 1000, 650, 1000, 480);
        } catch (Exception e) { status.setText("配置读取失败: " + e.getMessage()); }
    }

    private void loadSynchronizedSettings(JSONObject config) {
        ignoreEditors.clear();
        importantEditors.clear();
        addEditors(ignoreEditors, config.getJSONArray("ignores"));
        addEditors(importantEditors, config.getJSONArray("importent"));
        messagePushEnabled.setSelected(config.getBooleanValue(MentionSettingProxy.MESSAGE_PUSH_ENABLED));
        atUserNames.setText(configFilterValues(config, "atUserName"));
        unreadConversationNames.setText(configFilterValues(config, "unreadConversationNames"));
        pollingInterval.setText(configValue(config, "pollingIntervalSeconds", "60"));
        backgroundHookEnabled.setSelected(config.getBooleanValue(MentionSettingProxy.BACKGROUND_HOOK_ENABLED));
        mcpPort.setText(configValue(config, MentionSettingProxy.MCP_PORT_KEY,
                String.valueOf(MentionMcpHttpServer.DEFAULT_PORT)));
        JSONObject assistantConfig = config.getJSONObject(MentionSettingProxy.PERSONAL_ASSISTANT_KEY);
        personalAssistantEnabled.setSelected(assistantConfig != null
                && assistantConfig.getBooleanValue(MentionSettingProxy.PERSONAL_ASSISTANT_ENABLED_KEY));
        personalAssistantConversationName.setText(assistantConfig == null ? ""
                : configValue(assistantConfig, MentionSettingProxy.PERSONAL_ASSISTANT_CONVERSATION_NAME_KEY, ""));
        personalAssistantBotName.setText(assistantConfig == null ? ""
                : configValue(assistantConfig, MentionSettingProxy.PERSONAL_ASSISTANT_BOT_NAME_KEY, ""));
        personalAssistantWebhookUrl.setText(assistantConfig == null ? ""
                : configValue(assistantConfig, MentionSettingProxy.PERSONAL_ASSISTANT_WEBHOOK_URL_KEY, ""));
        personalAssistantWebhookSecret.setText(assistantConfig == null ? ""
                : configValue(assistantConfig, MentionSettingProxy.PERSONAL_ASSISTANT_WEBHOOK_SECRET_KEY, ""));
    }

    private void onConfigChange(JSONObject config, Set<String> changedKeys, MentionSettingProxy.ChangeOrigin origin) {
        if (origin != MentionSettingProxy.ChangeOrigin.REMOTE) return;
        SwingUtilities.invokeLater(() -> {
            if (configurationDialog != null) configurationDialog.dispose();
            loadSynchronizedSettings(config);
            status.setText("远程配置已更新");
        });
    }

    private static String configValue(JSONObject config, String key, String defaultValue) {
        String value = config.getString(key);
        return value == null ? defaultValue : value;
    }

    private static String configFilterValues(JSONObject config, String key) {
        Object value = config.get(key);
        if (value instanceof JSONArray) {
            StringBuilder text = new StringBuilder();
            for (Object item : (JSONArray) value) {
                if (item == null) continue;
                if (text.length() > 0) text.append('\n');
                text.append(item);
            }
            return text.toString();
        }
        return value == null ? "" : String.valueOf(value);
    }

    private static JSONArray filterValues(String text) {
        JSONArray values = new JSONArray();
        for (String value : lines(text)) values.add(value);
        return values;
    }

    private void addEditors(List<FilterGroupEditor> editors, JSONArray values) {
        if (values == null) return;
        for (Object value : values) {
            if (value instanceof JSONObject) editors.add(new FilterGroupEditor(MessageFilterGroup.fromJson((JSONObject) value)));
        }
    }

    private List<MessageFilterGroup> groups(List<FilterGroupEditor> editors) {
        List<MessageFilterGroup> groups = new ArrayList<MessageFilterGroup>();
        for (FilterGroupEditor editor : editors) groups.add(editor.group());
        return groups;
    }

    private JSONArray groupValues(List<FilterGroupEditor> editors) {
        JSONArray values = new JSONArray();
        for (MessageFilterGroup group : groups(editors)) values.add(group.toJson());
        return values;
    }

    private static List<String> lines(String text) {
        List<String> values = new ArrayList<String>();
        if (text == null) return values;
        for (String value : text.split("\\R")) if (!value.trim().isEmpty()) values.add(value);
        return values;
    }

    private static String joinLines(List<String> values) {
        StringBuilder text = new StringBuilder();
        for (String value : values) {
            if (text.length() > 0) text.append('\n');
            text.append(value);
        }
        return text.toString();
    }

    private void saveSettings() {
        JSONObject config = existingConfig();
        removeLegacyFilterConfig(config);
        config.put("ignores", groupValues(ignoreEditors));
        config.put("importent", groupValues(importantEditors));
        config.put("lookbackMinutes", lookback.getText());
        config.put("pollingIntervalSeconds", pollingInterval.getText());
        config.put(MentionSettingProxy.WECHAT_APP_ID_KEY, wechatAppId.getText().trim());
        config.put(MentionSettingProxy.WECHAT_APP_SECRET_KEY, wechatAppSecret.getText().trim());
        config.put(MentionSettingProxy.OPEN_ID_KEY, wechatOpenId.getText().trim());
        config.put(MentionSettingProxy.WECHAT_TEMPLATE_ID_KEY, wechatTemplateId.getText().trim());
        config.put(MentionSettingProxy.WECHAT_ENV_ID_KEY, wechatEnvId.getText().trim());
        config.put(MentionSettingProxy.MESSAGE_PUSH_ENABLED, messagePushEnabled.isSelected());
        config.put(MentionSettingProxy.IMPORTANT_SOUND_ENABLED, importantSoundEnabled.isSelected());
        config.put("atUserName", filterValues(atUserNames.getText()));
        config.put("unreadConversationNames", filterValues(unreadConversationNames.getText()));
        config.put("listenGroupMention", listenGroupMention.isSelected());
        config.put(MentionSettingProxy.BACKGROUND_HOOK_ENABLED, backgroundHookEnabled.isSelected());
        boolean assistantEnabled = personalAssistantEnabled.isSelected();
        String assistantConversation = personalAssistantConversationName.getText().trim();
        String assistantBot = personalAssistantBotName.getText().trim();
        String assistantWebhookUrl = personalAssistantWebhookUrl.getText().trim();
        String assistantWebhookSecret = personalAssistantWebhookSecret.getText().trim();
        if (!assistantEnabled && assistantConversation.isEmpty() && assistantBot.isEmpty()
                && assistantWebhookUrl.isEmpty() && assistantWebhookSecret.isEmpty()) {
            config.remove(MentionSettingProxy.PERSONAL_ASSISTANT_KEY);
        } else {
            JSONObject assistantConfig = new JSONObject(true);
            assistantConfig.put(MentionSettingProxy.PERSONAL_ASSISTANT_ENABLED_KEY, assistantEnabled);
            assistantConfig.put(MentionSettingProxy.PERSONAL_ASSISTANT_CONVERSATION_NAME_KEY, assistantConversation);
            assistantConfig.put(MentionSettingProxy.PERSONAL_ASSISTANT_BOT_NAME_KEY, assistantBot);
            assistantConfig.put(MentionSettingProxy.PERSONAL_ASSISTANT_WEBHOOK_URL_KEY, assistantWebhookUrl);
            assistantConfig.put(MentionSettingProxy.PERSONAL_ASSISTANT_WEBHOOK_SECRET_KEY, assistantWebhookSecret);
            config.put(MentionSettingProxy.PERSONAL_ASSISTANT_KEY, assistantConfig);
        }
        String portText = mcpPort.getText().trim();
        if (portText.isEmpty()) {
            config.put(MentionSettingProxy.MCP_PORT_KEY, MentionMcpHttpServer.DEFAULT_PORT);
        } else {
            try {
                config.put(MentionSettingProxy.MCP_PORT_KEY, Integer.parseInt(portText));
            } catch (NumberFormatException ignored) {
                status.setText("MCP 端口格式无效，请填写整数");
                return;
            }
        }
        try {
            settingProxy.write(config);
            status.setText("配置已保存: " + settingProxy.getConfigPath());
        } catch (Exception e) { status.setText("配置保存失败: " + e.getMessage()); }
    }

    private static List<File> chooseAttachmentFiles(Component parent) {
        JFileChooser chooser = new JFileChooser();
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
            return Arrays.asList(chooser.getSelectedFiles());
        }
        return Collections.emptyList();
    }

    private static boolean appendAttachments(List<File> target, List<File> files) {
        if (files == null || files.isEmpty()) return false;
        boolean added = false;
        for (File file : files) {
            if (file == null || !file.isFile()) continue;
            if (!target.contains(file)) {
                target.add(file);
                added = true;
            }
        }
        return added;
    }

    private static void refreshAttachmentChips(JPanel bar, List<File> attachments, Set<File> temporaryFiles,
                                               Runnable onChanged) {
        bar.removeAll();
        if (attachments.isEmpty()) {
            bar.setVisible(false);
        } else {
            for (File file : attachments) {
                JPanel chip = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 1));
                chip.setBorder(BorderFactory.createLineBorder(Color.LIGHT_GRAY));
                chip.add(new JLabel(file.getName()));
                JButton remove = new JButton("×");
                remove.setMargin(new Insets(0, 4, 0, 4));
                remove.setFocusable(false);
                remove.addActionListener(e -> {
                    attachments.remove(file);
                    if (temporaryFiles.remove(file) && file.exists()) file.delete();
                    onChanged.run();
                });
                chip.add(remove);
                bar.add(chip);
            }
            bar.setVisible(true);
        }
        bar.revalidate();
        bar.repaint();
    }

    private static void deleteTemporaryFiles(List<File> files, Set<File> temporaryFiles) {
        if (files == null) return;
        for (File file : files) {
            if (temporaryFiles.remove(file) && file.exists()) {
                file.delete();
            }
        }
    }

    private static boolean appendMixedAttachments(JTextPane textPane, List<File> files, List<File> nonImageAttachments) {
        if (files == null || files.isEmpty()) return false;
        boolean addedNonImage = false;
        for (File file : files) {
            if (file == null || !file.isFile()) continue;
            if (MentionService.isImageFile(file)) {
                insertInlineImage(textPane, file);
            } else if (!nonImageAttachments.contains(file)) {
                nonImageAttachments.add(file);
                addedNonImage = true;
            }
        }
        return addedNonImage;
    }

    static void insertInlineImage(JTextPane textPane, File imageFile) {
        BufferedImage buffered = readImage(imageFile);
        Icon icon = buffered == null ? MEDIA_PLACEHOLDER_ICON
                : fitImageIcon(new ImageIcon(buffered), 160, 90);
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setIcon(attrs, icon);
        attrs.addAttribute(INLINE_IMAGE_FILE_ATTRIBUTE, imageFile);
        StyledDocument doc = textPane.getStyledDocument();
        int caret = textPane.getCaretPosition();
        try {
            doc.insertString(caret, INLINE_IMAGE_PLACEHOLDER_CHAR, attrs);
            textPane.setCaretPosition(Math.min(doc.getLength(), caret + 1));
            clearInlineImageInputAttributes(textPane);
        } catch (BadLocationException ignored) {
        }
    }

    private static void clearInlineImageInputAttributes(JTextPane textPane) {
        if (textPane.getEditorKit() instanceof StyledEditorKit) {
            MutableAttributeSet inputAttrs = ((StyledEditorKit) textPane.getEditorKit()).getInputAttributes();
            inputAttrs.removeAttribute(INLINE_IMAGE_FILE_ATTRIBUTE);
            inputAttrs.removeAttribute(StyleConstants.IconAttribute);
        }
    }

    static RichMessageContent extractRichMessageContent(JTextPane textPane) {
        StyledDocument doc = textPane.getStyledDocument();
        int length = doc.getLength();
        StringBuilder text = new StringBuilder();
        List<File> inlineImages = new ArrayList<File>();
        int pos = 0;
        while (pos < length) {
            Element element = doc.getCharacterElement(pos);
            int end = Math.min(length, element.getEndOffset());
            Object imageAttr = element.getAttributes().getAttribute(INLINE_IMAGE_FILE_ATTRIBUTE);
            try {
                String fragment = doc.getText(pos, end - pos);
                if (imageAttr instanceof File && fragment.indexOf('\uFFFC') >= 0) {
                    for (int i = 0; i < fragment.length(); i++) {
                        char ch = fragment.charAt(i);
                        if (ch == '\uFFFC') {
                            int index = inlineImages.size();
                            inlineImages.add((File) imageAttr);
                            text.append(DwsCli.imagePlaceholder(index));
                        } else {
                            text.append(ch);
                        }
                    }
                } else {
                    text.append(fragment);
                }
            } catch (BadLocationException ignored) {
            }
            pos = end;
        }
        return new RichMessageContent(text.toString(), inlineImages);
    }

    private static void restoreRichMessageContent(JTextPane textPane, RichMessageContent content) {
        textPane.setText("");
        if (content == null) return;
        StyledDocument doc = textPane.getStyledDocument();
        String remaining = content.text == null ? "" : content.text;
        for (int i = 0; i < content.inlineImages.size(); i++) {
            String placeholder = DwsCli.imagePlaceholder(i);
            int idx = remaining.indexOf(placeholder);
            if (idx >= 0) {
                String before = remaining.substring(0, idx);
                if (!before.isEmpty()) {
                    try {
                        doc.insertString(doc.getLength(), before, null);
                    } catch (BadLocationException ignored) {
                    }
                }
                textPane.setCaretPosition(doc.getLength());
                insertInlineImage(textPane, content.inlineImages.get(i));
                remaining = remaining.substring(idx + placeholder.length());
            }
        }
        if (!remaining.isEmpty()) {
            try {
                doc.insertString(doc.getLength(), remaining, null);
            } catch (BadLocationException ignored) {
            }
        }
    }

    static final class RichMessageContent {
        final String text;
        final List<File> inlineImages;

        RichMessageContent(String text, List<File> inlineImages) {
            this.text = text == null ? "" : text;
            this.inlineImages = inlineImages == null ? Collections.<File>emptyList() : inlineImages;
        }
    }

    private static void installAttachmentTransferHandler(final JTextPane textPane, final List<File> nonImageAttachments,
                                                         final Set<File> temporaryFiles, final Runnable onChanged,
                                                         final ConsoleIOProxy console) {
        textPane.addCaretListener(e -> clearInlineImageInputAttributes(textPane));
        final TransferHandler defaultHandler = textPane.getTransferHandler();
        textPane.setTransferHandler(new TransferHandler() {
            @Override
            public boolean canImport(TransferSupport support) {
                if (!textPane.isEnabled()) return false;
                if (support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
                        || support.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                    return true;
                }
                return defaultHandler != null && defaultHandler.canImport(support);
            }

            @Override
            @SuppressWarnings("unchecked")
            public boolean importData(TransferSupport support) {
                if (!canImport(support)) return false;
                Transferable transferable = support.getTransferable();
                try {
                    if (support.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                        List<File> files = (List<File>) transferable.getTransferData(DataFlavor.javaFileListFlavor);
                        if (appendMixedAttachments(textPane, files, nonImageAttachments)) {
                            onChanged.run();
                        }
                        return true;
                    }
                    if (support.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                        Object data = transferable.getTransferData(DataFlavor.imageFlavor);
                        if (data instanceof Image) {
                            File imageFile = savePastedImage((Image) data);
                            temporaryFiles.add(imageFile);
                            insertInlineImage(textPane, imageFile);
                            return true;
                        }
                    }
                } catch (Exception e) {
                    console.warning("导入附件失败: " + e.getMessage());
                    return false;
                }
                return defaultHandler != null && defaultHandler.importData(support);
            }
        });
    }

    private static File savePastedImage(Image image) throws IOException {
        BufferedImage buffered;
        if (image instanceof BufferedImage) {
            buffered = (BufferedImage) image;
        } else {
            int width = Math.max(1, image.getWidth(null));
            int height = Math.max(1, image.getHeight(null));
            buffered = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g2 = buffered.createGraphics();
            try {
                g2.drawImage(image, 0, 0, null);
            } finally {
                g2.dispose();
            }
        }
        File tempFile = Files.createTempFile("ding-reply-", ".png").toFile();
        ImageIO.write(buffered, "png", tempFile);
        return tempFile;
    }

    private void showQuickSendDialog() {
        final JDialog dialog = new JDialog(this, "快捷发送(可通过消息详情左侧'复制'按钮快速获取对应ID)", false);
        final JComboBox<QuickSendPlan> plans = new JComboBox<QuickSendPlan>();
        final JComboBox<String> type = new JComboBox<String>(new String[]{"群聊", "私聊"});
        final JTextField name = new JTextField();
        final JTextField conversationId = new JTextField();
        final JTextArea atIds = new JTextArea(3, 36);
        final JTextPane text = new JTextPane();
        final JLabel atLabel = new JLabel("@成员ID(@所有填'all'):");
        final JScrollPane atScroll = new JScrollPane(atIds);
        final JPanel quickAttachmentBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        final List<File> quickAttachments = new ArrayList<File>();
        final Set<File> quickTemporaryAttachments = new HashSet<File>();
        final JButton attachFile = new JButton("添加图片/文件");
        final JButton send = new JButton("发送");
        final JButton save = new JButton("保存");
        final JPanel form = new JPanel(new GridBagLayout());

        atIds.setLineWrap(true);
        atIds.setWrapStyleWord(true);
        text.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        quickAttachmentBar.setVisible(false);
        final Runnable refreshQuickAttachments = new Runnable() {
            @Override
            public void run() {
                refreshAttachmentChips(quickAttachmentBar, quickAttachments, quickTemporaryAttachments, this);
            }
        };
        installAttachmentTransferHandler(text, quickAttachments, quickTemporaryAttachments,
                refreshQuickAttachments, console);

        JScrollPane textScroll = new JScrollPane(text);
        textScroll.setPreferredSize(new Dimension(420, 140));
        JPanel messageContainer = new JPanel(new BorderLayout(0, 2));
        messageContainer.add(quickAttachmentBar, BorderLayout.NORTH);
        messageContainer.add(textScroll, BorderLayout.CENTER);

        plans.addItem(null);
        for (QuickSendPlan plan : quickSendPlans()) plans.addItem(plan);

        GridBagConstraints labelConstraints = new GridBagConstraints();
        labelConstraints.anchor = GridBagConstraints.NORTHWEST;
        labelConstraints.insets = new Insets(5, 5, 5, 8);
        GridBagConstraints fieldConstraints = new GridBagConstraints();
        fieldConstraints.gridx = 1;
        fieldConstraints.weightx = 1;
        fieldConstraints.fill = GridBagConstraints.HORIZONTAL;
        fieldConstraints.insets = new Insets(5, 5, 5, 5);
        addQuickSendRow(form, labelConstraints, fieldConstraints, "已有方案:", plans);
        addQuickSendRow(form, labelConstraints, fieldConstraints, "方案名称:", name);
        addQuickSendRow(form, labelConstraints, fieldConstraints, "发送类型:", type);
        addQuickSendRow(form, labelConstraints, fieldConstraints, "会话 ID:", conversationId);
        addQuickSendRow(form, labelConstraints, fieldConstraints, atLabel, atScroll);
        addQuickSendRow(form, labelConstraints, fieldConstraints, "消息内容:", messageContainer);

        type.addActionListener(e -> {
            boolean group = type.getSelectedIndex() == 0;
            atLabel.setVisible(group);
            atScroll.setVisible(group);
            form.revalidate();
            form.repaint();
        });
        plans.addActionListener(e -> {
            QuickSendPlan plan = (QuickSendPlan) plans.getSelectedItem();
            if (plan == null) return;
            name.setText(plan.name);
            type.setSelectedItem(plan.group ? "群聊" : "私聊");
            conversationId.setText(plan.conversationId);
            atIds.setText(joinLines(plan.atOpenDingTalkIds));
            text.setText(plan.text);
        });
        attachFile.addActionListener(e -> {
            if (appendMixedAttachments(text, chooseAttachmentFiles(dialog), quickAttachments)) {
                refreshQuickAttachments.run();
            }
        });
        save.addActionListener(e -> {
            QuickSendPlan plan = readQuickSendPlan(name, type, conversationId, atIds, text.getText(), true, true);
            if (plan == null) return;
            saveQuickSendPlan(plan);
            plans.removeAllItems();
            plans.addItem(null);
            for (QuickSendPlan item : quickSendPlans()) plans.addItem(item);
            selectQuickSendPlan(plans, plan.name);
        });
        send.addActionListener(e -> {
            RichMessageContent rich = extractRichMessageContent(text);
            QuickSendPlan plan = readQuickSendPlan(name, type, conversationId, atIds, rich.text, false, false);
            if (plan == null) return;
            List<File> attachmentsToSend = new ArrayList<File>(rich.inlineImages);
            attachmentsToSend.addAll(quickAttachments);
            if (plan.text.trim().isEmpty() && attachmentsToSend.isEmpty()) {
                JOptionPane.showMessageDialog(dialog, "消息内容或附件不能为空", "输入校验", JOptionPane.WARNING_MESSAGE);
                return;
            }
            Set<File> tempToClean = new HashSet<File>();
            for (File file : attachmentsToSend) {
                if (quickTemporaryAttachments.remove(file)) tempToClean.add(file);
            }
            send.setEnabled(false);
            save.setEnabled(false);
            attachFile.setEnabled(false);
            status.setText(attachmentsToSend.isEmpty() ? "正在发送快捷消息"
                    : "正在发送快捷消息及 " + attachmentsToSend.size() + " 个附件");
            service.sendMessageInBackground(console, plan.group, plan.conversationId, plan.atOpenDingTalkIds,
                    plan.text, attachmentsToSend, tempToClean, error -> SwingUtilities.invokeLater(() -> {
                        send.setEnabled(true);
                        save.setEnabled(true);
                        attachFile.setEnabled(true);
                        if (error == null) {
                            quickAttachments.clear();
                            refreshQuickAttachments.run();
                        }
                        status.setText(error == null ? "快捷消息已发送" : "快捷消息发送失败: " + error.getMessage());
                    }));
        });

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(attachFile);
        actions.add(send);
        actions.add(save);
        dialog.add(form, BorderLayout.CENTER);
        dialog.add(actions, BorderLayout.SOUTH);
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                deleteTemporaryFiles(new ArrayList<File>(quickTemporaryAttachments), quickTemporaryAttachments);
            }
        });
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setMinimumSize(new Dimension(620, 440));
        dialog.pack();
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private static void addQuickSendRow(JPanel panel, GridBagConstraints labelConstraints,
                                        GridBagConstraints fieldConstraints, String label, Component field) {
        addQuickSendRow(panel, labelConstraints, fieldConstraints, new JLabel(label), field);
    }

    private static void addQuickSendRow(JPanel panel, GridBagConstraints labelConstraints,
                                        GridBagConstraints fieldConstraints, Component label, Component field) {
        GridBagConstraints labelCopy = (GridBagConstraints) labelConstraints.clone();
        GridBagConstraints fieldCopy = (GridBagConstraints) fieldConstraints.clone();
        labelCopy.gridx = 0;
        labelCopy.gridy = panel.getComponentCount() / 2;
        fieldCopy.gridy = labelCopy.gridy;
        panel.add(label, labelCopy);
        panel.add(field, fieldCopy);
    }

    private QuickSendPlan readQuickSendPlan(JTextField name, JComboBox<String> type, JTextField conversationId,
                                            JTextArea atIds, String messageText, boolean requireName, boolean requireText) {
        String planName = name.getText().trim();
        String target = conversationId.getText().trim();
        String message = messageText == null ? "" : messageText;
        if (requireName && planName.isEmpty()) {
            JOptionPane.showMessageDialog(this, "方案名称不能为空", "输入校验", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        if (target.isEmpty()) {
            JOptionPane.showMessageDialog(this, "会话 ID 不能为空", "输入校验", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        if (requireText && message.trim().isEmpty()) {
            JOptionPane.showMessageDialog(this, "消息内容不能为空", "输入校验", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        boolean group = type.getSelectedIndex() == 0;
        return new QuickSendPlan(planName, group, target, group ? splitIds(atIds.getText()) : new ArrayList<String>(), message);
    }

    private List<QuickSendPlan> quickSendPlans() {
        List<QuickSendPlan> plans = new ArrayList<QuickSendPlan>();
        JSONArray values = existingConfig().getJSONArray("quickSendPlans");
        if (values == null) return plans;
        for (Object value : values) {
            if (value instanceof JSONObject) plans.add(QuickSendPlan.fromJson((JSONObject) value));
        }
        return plans;
    }

    private void saveQuickSendPlan(QuickSendPlan plan) {
        JSONObject config = existingConfig();
        JSONArray values = config.getJSONArray("quickSendPlans");
        if (values == null) values = new JSONArray();
        JSONArray updated = new JSONArray();
        boolean replaced = false;
        for (Object value : values) {
            if (!(value instanceof JSONObject)) continue;
            JSONObject item = (JSONObject) value;
            if (plan.name.equals(item.getString("name"))) {
                updated.add(plan.toJson());
                replaced = true;
            } else {
                updated.add(item);
            }
        }
        if (!replaced) updated.add(plan.toJson());
        config.put("quickSendPlans", updated);
        try {
            settingProxy.write(config);
            status.setText("快捷发送方案已保存: " + plan.name);
        } catch (Exception e) {
            status.setText("快捷发送方案保存失败: " + e.getMessage());
        }
    }

    private static void selectQuickSendPlan(JComboBox<QuickSendPlan> plans, String name) {
        for (int i = 0; i < plans.getItemCount(); i++) {
            QuickSendPlan plan = plans.getItemAt(i);
            if (plan != null && name.equals(plan.name)) {
                plans.setSelectedIndex(i);
                return;
            }
        }
    }

    private static List<String> splitIds(String value) {
        List<String> result = new ArrayList<String>();
        if (value == null) return result;
        for (String item : value.split("[,\\r\\n]+")) {
            String normalized = item.trim();
            if (!normalized.isEmpty() && !result.contains(normalized)) result.add(normalized);
        }
        return result;
    }

    private static class QuickSendPlan {
        final String name;
        final boolean group;
        final String conversationId;
        final List<String> atOpenDingTalkIds;
        final String text;

        QuickSendPlan(String name, boolean group, String conversationId, List<String> atOpenDingTalkIds, String text) {
            this.name = name;
            this.group = group;
            this.conversationId = conversationId;
            this.atOpenDingTalkIds = atOpenDingTalkIds;
            this.text = text;
        }

        JSONObject toJson() {
            JSONObject value = new JSONObject(true);
            value.put("name", name);
            value.put("type", group ? "group" : "private");
            value.put("conversationId", conversationId);
            value.put("atOpenDingTalkIds", atOpenDingTalkIds);
            value.put("text", text);
            return value;
        }

        static QuickSendPlan fromJson(JSONObject value) {
            List<String> ids = new ArrayList<String>();
            JSONArray idValues = value.getJSONArray("atOpenDingTalkIds");
            if (idValues != null) for (Object id : idValues) if (id != null && !String.valueOf(id).trim().isEmpty()) ids.add(String.valueOf(id));
            return new QuickSendPlan(value.getString("name"), !"private".equalsIgnoreCase(value.getString("type")),
                    value.getString("conversationId"), ids, value.getString("text"));
        }

        @Override public String toString() { return name; }
    }

    private static void removeLegacyFilterConfig(JSONObject config) {
        config.remove("conversationName");
        config.remove("includedConversationNames");
        config.remove("includeKeywords");
        config.remove("excludeKeywords");
        config.remove("sender");
        config.remove("regex");
        config.remove("includedAtedUserName");
        config.remove("importantConversationName");
        config.remove("importantIncludedConversationNames");
        config.remove("importantIncludeKeywords");
        config.remove("importantExcludeKeywords");
        config.remove("importantSender");
        config.remove("importantRegex");
        config.remove("importantincludedAtedUserName");
    }

    private void saveFocusLocationIfChanged() {
        if (Math.abs(focusX - savedFocusX) <= 20 && Math.abs(focusY - savedFocusY) <= 20) return;
        JSONObject config = existingConfig();
        JSONObject place = getOrCreatePlace(config);
        place.put("focusX", focusX);
        place.put("focusY", focusY);
        try {
            settingProxy.write(config);
            savedFocusX = focusX;
            savedFocusY = focusY;
            focusLocationSaved = true;
        } catch (Exception e) { status.setText("配置保存失败: " + e.getMessage()); }
    }

    private JSONObject existingConfig() {
        try {
            return settingProxy.read();
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    private static JSONObject getOrCreatePlace(JSONObject config) {
        JSONObject place = config.getJSONObject(MentionSettingProxy.PLACE_KEY);
        if (place == null) {
            place = new JSONObject(true);
            config.put(MentionSettingProxy.PLACE_KEY, place);
        }
        return place;
    }

    private boolean restoreWindowBounds(Window window, String key, int defaultWidth, int defaultHeight,
                                        int minimumWidth, int minimumHeight) {
        JSONObject place = existingConfig().getJSONObject(MentionSettingProxy.PLACE_KEY);
        if (place == null) return false;
        String prefix = key + "Window";
        String xKey = prefix + "X";
        String yKey = prefix + "Y";
        String widthKey = prefix + "Width";
        String heightKey = prefix + "Height";
        if (!place.containsKey(xKey) || !place.containsKey(yKey)
                || !place.containsKey(widthKey) || !place.containsKey(heightKey)) return false;
        int width = Math.max(minimumWidth, place.getIntValue(widthKey));
        int height = Math.max(minimumHeight, place.getIntValue(heightKey));
        window.setBounds(place.getIntValue(xKey), place.getIntValue(yKey), width, height);
        return true;
    }

    private void saveWindowBounds(String key, Window window) {
        JSONObject config = existingConfig();
        JSONObject place = getOrCreatePlace(config);
        String prefix = key + "Window";
        place.put(prefix + "X", window.getX());
        place.put(prefix + "Y", window.getY());
        place.put(prefix + "Width", window.getWidth());
        place.put(prefix + "Height", window.getHeight());
        try {
            settingProxy.write(config);
        } catch (Throwable e) {
            status.setText("窗口位置保存失败: " + e.getMessage());
        }
    }

    @Override public void dispose() {
        settingProxy.removeConfigChangeListener(settingChangeListener);
        saveWindowBounds("main", this);
        if (focusListPopup != null) {
            focusListPopup.dispose();
        }
        if (focusImportantPopup != null) {
            focusImportantPopup.dispose();
        }
        if (focusWindow != null) {
            focusX = focusWindow.getX();
            focusY = focusWindow.getY();
            saveFocusLocationIfChanged();
            focusWindow.dispose();
        }
        if (pollingTask != null) pollingTask.cancel(false);
        refreshExecutor.shutdownNow();
        mediaExecutor.shutdownNow();
        soundExecutor.shutdownNow();
        executor.shutdownNow();
        service.close();
        super.dispose();
    }

    private final class FilterGroupEditor {
        private String name;
        private String atConditionRelation;
        private Boolean atMe;
        private Boolean singleChat;
        private Boolean atAll;
        private String includeConditionRelation;
        private List<String> includeKeywords;
        private List<String> senderNames;
        private List<String> conversationNames;
        private String excludeConditionRelation;
        private List<String> excludeKeywords;
        private List<String> excludeSenderNames;
        private List<String> excludeConversationNames;
        private boolean directMarkRead;

        FilterGroupEditor(MessageFilterGroup group) {
            load(group);
        }

        void load(MessageFilterGroup group) {
            name = group == null ? "" : group.name;
            atConditionRelation = group == null ? MessageFilterGroup.AT_CONDITION_OR : group.atConditionRelation;
            atMe = group == null ? null : group.atMe;
            singleChat = group == null ? null : group.singleChat;
            atAll = group == null ? null : group.atAll;
            includeConditionRelation = group == null ? MessageFilterGroup.CONDITION_AND : group.includeConditionRelation;
            includeKeywords = group == null ? Collections.<String>emptyList() : new ArrayList<String>(group.includeKeywords);
            senderNames = group == null ? Collections.<String>emptyList() : new ArrayList<String>(group.senderNames);
            conversationNames = group == null ? Collections.<String>emptyList() : new ArrayList<String>(group.conversationNames);
            excludeConditionRelation = group == null ? MessageFilterGroup.CONDITION_OR : group.excludeConditionRelation;
            excludeKeywords = group == null ? Collections.<String>emptyList() : new ArrayList<String>(group.excludeKeywords);
            excludeSenderNames = group == null ? Collections.<String>emptyList() : new ArrayList<String>(group.excludeSenderNames);
            excludeConversationNames = group == null ? Collections.<String>emptyList() : new ArrayList<String>(group.excludeConversationNames);
            directMarkRead = group != null && group.directMarkRead;
        }

        void applyTo(FilterGroupEditorForm form) {
            form.name.setText(name);
            form.atConditionRelation.setSelectedItem(atConditionRelation);
            form.atMe.setSelectedItem(atMe);
            form.singleChat.setSelectedItem(singleChat);
            form.atAll.setSelectedItem(atAll);
            form.includeConditionRelation.setSelectedItem(includeConditionRelation);
            form.includeKeywords.setText(joinLines(includeKeywords));
            form.senderNames.setText(joinLines(senderNames));
            form.conversationNames.setText(joinLines(conversationNames));
            form.excludeConditionRelation.setSelectedItem(excludeConditionRelation);
            form.excludeKeywords.setText(joinLines(excludeKeywords));
            form.excludeSenderNames.setText(joinLines(excludeSenderNames));
            form.excludeConversationNames.setText(joinLines(excludeConversationNames));
            if (form.ignoreTab) form.directMarkRead.setSelected(directMarkRead);
        }

        void readFrom(FilterGroupEditorForm form) {
            name = form.name.getText();
            atConditionRelation = (String) form.atConditionRelation.getSelectedItem();
            atMe = (Boolean) form.atMe.getSelectedItem();
            singleChat = (Boolean) form.singleChat.getSelectedItem();
            atAll = (Boolean) form.atAll.getSelectedItem();
            includeConditionRelation = (String) form.includeConditionRelation.getSelectedItem();
            includeKeywords = lines(form.includeKeywords.getText());
            senderNames = lines(form.senderNames.getText());
            conversationNames = lines(form.conversationNames.getText());
            excludeConditionRelation = (String) form.excludeConditionRelation.getSelectedItem();
            excludeKeywords = lines(form.excludeKeywords.getText());
            excludeSenderNames = lines(form.excludeSenderNames.getText());
            excludeConversationNames = lines(form.excludeConversationNames.getText());
            if (form.ignoreTab) directMarkRead = form.directMarkRead.isSelected();
        }

        MessageFilterGroup group() {
            return new MessageFilterGroup(name, atConditionRelation, atMe, singleChat, atAll,
                    includeConditionRelation, includeKeywords, senderNames, conversationNames,
                    excludeConditionRelation, excludeKeywords, excludeSenderNames, excludeConversationNames,
                    directMarkRead);
        }

        String displayName() {
            return name == null || name.trim().isEmpty() ? "未命名规则" : name.trim();
        }
    }

    private final class FilterGroupEditorForm {
        private final boolean ignoreTab;
        private final JTextField name = new JTextField();
        private final JCheckBox directMarkRead = new JCheckBox("是否直接移除");
        private final JComboBox<String> atConditionRelation = conditionRelationComboBox(MessageFilterGroup.AT_CONDITION_OR);
        private final JComboBox<Boolean> atMe = mentionConditionComboBox();
        private final JComboBox<Boolean> singleChat = mentionConditionComboBox();
        private final JComboBox<Boolean> atAll = mentionConditionComboBox();
        private final JComboBox<String> includeConditionRelation = conditionRelationComboBox(MessageFilterGroup.CONDITION_AND);
        private final JTextArea includeKeywords = filterInput();
        private final JTextArea senderNames = filterInput();
        private final JTextArea conversationNames = filterInput();
        private final JComboBox<String> excludeConditionRelation = conditionRelationComboBox(MessageFilterGroup.CONDITION_OR);
        private final JTextArea excludeKeywords = filterInput();
        private final JTextArea excludeSenderNames = filterInput();
        private final JTextArea excludeConversationNames = filterInput();
        private final JPanel panel = new JPanel();

        FilterGroupEditorForm(boolean ignoreTab) {
            this.ignoreTab = ignoreTab;
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.setBorder(BorderFactory.createTitledBorder("规则编辑"));
            JPanel nameRow = row("条件名称", name);
            if (ignoreTab) {
                directMarkRead.setToolTipText("开启后，命中该规则的消息不加入展示列表；若当前会话不存在其他需要展示的消息，则调用cli将当前会话标记为已读");
                nameRow.add(directMarkRead, BorderLayout.EAST);
            }
            panel.add(nameRow);
            List<JComboBox<String>> relationBoxes = java.util.Arrays.asList(
                    atConditionRelation, includeConditionRelation, excludeConditionRelation);
            for (JComboBox<String> box : relationBoxes) {
                box.setRenderer((list, value, index, isSelected, cellHasFocus) -> {
                    JLabel label = new JLabel(MessageFilterGroup.CONDITION_AND.equals(value) ? "且" : "或");
                    if (isSelected) {
                        label.setOpaque(true);
                        label.setBackground(list.getSelectionBackground());
                        label.setForeground(list.getSelectionForeground());
                    }
                    return label;
                });
            }
            List<JComboBox<Boolean>> mentionConditionBoxes = java.util.Arrays.asList(atMe, singleChat, atAll);
            for (JComboBox<Boolean> box : mentionConditionBoxes) box.setRenderer((list, value, index, isSelected, cellHasFocus) -> {
                JLabel label = new JLabel(value == null ? "未设置" : (value ? "是" : "否"));
                if (isSelected) {
                    label.setOpaque(true);
                    label.setBackground(list.getSelectionBackground());
                    label.setForeground(list.getSelectionForeground());
                }
                return label;
            });

            JPanel includes = filterGroup("包含条件(通知对象按指定关系匹配；下方非空条件按条件关系匹配；全部为空则不匹配 一行一项)");

            addAtMeField(includes);

            addRelationField(includes, "条件关系", includeConditionRelation);
            addFilterField(includes, "内容关键字", includeKeywords);
            addFilterField(includes, "发送者", senderNames);
            addFilterField(includes, "会话名称", conversationNames);
            JPanel excludes = filterGroup("排除条件(在满足'包含条件'的消息中 非空条件按条件关系匹配排除，一行一项)");
            addRelationField(excludes, "条件关系", excludeConditionRelation);
            addFilterField(excludes, "内容关键字", excludeKeywords);
            addFilterField(excludes, "发送者", excludeSenderNames);
            addFilterField(excludes, "会话名称", excludeConversationNames);
            panel.add(includes);
            panel.add(excludes);
        }

        private void addRelationField(JPanel groupPanel, String label, JComboBox<String> relationBox) {
            JPanel relationRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            relationRow.setAlignmentX(LEFT_ALIGNMENT);
            relationRow.add(new JLabel(label));
            relationRow.add(relationBox);
            groupPanel.add(relationRow);
        }

        private void addAtMeField(JPanel includes) {
            JPanel atRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            atRow.setAlignmentX(LEFT_ALIGNMENT);
            atRow.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(new Color(180, 180, 180)),
                    BorderFactory.createEmptyBorder(4, 6, 4, 6)));
            atRow.add(new JLabel("是否@我"));
            atRow.add(atMe);
            atRow.add(new JLabel("是否单聊"));
            atRow.add(singleChat);
            atRow.add(new JLabel("是否@所有人"));
            atRow.add(atAll);
            atRow.add(new JLabel("三者关系"));
            atRow.add(atConditionRelation);
            JPanel row = new JPanel(new BorderLayout(0, 4));
            row.setAlignmentX(LEFT_ALIGNMENT);
            row.add(new JLabel("通知对象"), BorderLayout.NORTH);
            row.add(atRow, BorderLayout.CENTER);
            includes.add(row);
        }

        private JComboBox<Boolean> mentionConditionComboBox() {
            return new JComboBox<Boolean>(new Boolean[] {null, Boolean.TRUE, Boolean.FALSE});
        }

        private JComboBox<String> conditionRelationComboBox(String defaultRelation) {
            if (MessageFilterGroup.CONDITION_AND.equals(defaultRelation)) {
                return new JComboBox<String>(new String[] {
                        MessageFilterGroup.CONDITION_AND, MessageFilterGroup.CONDITION_OR
                });
            }
            return new JComboBox<String>(new String[] {
                    MessageFilterGroup.CONDITION_OR, MessageFilterGroup.CONDITION_AND
            });
        }

        private JPanel row(String label, JTextField field) {
            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.setAlignmentX(LEFT_ALIGNMENT);
            row.add(new JLabel(label), BorderLayout.WEST);
            row.add(field, BorderLayout.CENTER);
            return row;
        }

        private JPanel filterGroup(String title) {
            JPanel group = new JPanel();
            group.setLayout(new BoxLayout(group, BoxLayout.Y_AXIS));
            group.setAlignmentX(LEFT_ALIGNMENT);
            group.setBorder(BorderFactory.createTitledBorder(title));
            return group;
        }

        void bind(FilterGroupEditor editor) {
            editor.applyTo(this);
        }

        void writeTo(FilterGroupEditor editor) {
            if (editor != null) editor.readFrom(this);
        }
    }

    private static class MessageModel extends AbstractTableModel {
        private final String[] columns = {"时间", "发送者", "会话", "消息内容", "规则", "状态"};
        private List<MentionMessage> messages = new ArrayList<MentionMessage>();
        void setMessages(List<MentionMessage> value) {
            messages = value == null ? Collections.<MentionMessage>emptyList() : new ArrayList<MentionMessage>(value);
            sortMessages();
            fireTableDataChanged();
        }
        void add(MentionMessage message) {
            messages = new ArrayList<MentionMessage>(messages);
            for (int i = 0; i < messages.size(); i++) {
                if (message.getMessageId().equals(messages.get(i).getMessageId())) {
                    messages.set(i, message);
                    sortMessages();
                    fireTableDataChanged();
                    return;
                }
            }
            messages.add(message);
            sortMessages();
            fireTableDataChanged();
        }
        void remove(MentionMessage message) { messages = new ArrayList<MentionMessage>(messages); messages.remove(message); fireTableDataChanged(); }
        void updateStatus(MentionMessage message) {
            for (int i = 0; i < messages.size(); i++) {
                if (messages.get(i) == message) {
                    fireTableCellUpdated(i, 5);
                    return;
                }
            }
        }
        MentionMessage get(int row) { return messages.get(row); }
        int importantCount() { int count = 0; for (MentionMessage message : messages) if (message.isImportant()) count++; return count; }
        List<MentionMessage> messagesNewestFirst() {
            List<MentionMessage> sorted = new ArrayList<MentionMessage>(messages);
            Collections.sort(sorted, new Comparator<MentionMessage>() {
                @Override
                public int compare(MentionMessage left, MentionMessage right) {
                    int timeCompare = compareDate(right.getSendTime(), left.getSendTime());
                    if (timeCompare != 0) return timeCompare;
                    return compareString(right.getMessageId(), left.getMessageId());
                }
            });
            return sorted;
        }
        MentionMessage latestImportantMessage() {
            MentionMessage latest = null;
            for (MentionMessage message : messages) {
                if (!message.isImportant()) continue;
                if (latest == null) {
                    latest = message;
                    continue;
                }
                int timeCompare = compareDate(message.getSendTime(), latest.getSendTime());
                if (timeCompare > 0 || (timeCompare == 0 && compareString(message.getMessageId(), latest.getMessageId()) > 0)) {
                    latest = message;
                }
            }
            return latest;
        }
        boolean hasDingMessage() { for (MentionMessage message : messages) if (message.isDing()) return true; return false; }
        boolean hasUnpinnedMessages() { for (MentionMessage message : messages) if (!message.isPinned()) return true; return false; }
        boolean hasUnpinnedViewedOrRepliedMessages() {
            for (MentionMessage message : messages) {
                if (!message.isPinned() && (message.isViewed() || message.isReplied())) return true;
            }
            return false;
        }
        Color conversationBackground(int row) {
            boolean alternate = false;
            for (int i = 1; i <= row; i++) {
                if (!sameConversation(messages.get(i - 1), messages.get(i))) alternate = !alternate;
            }
            return alternate ? new Color(245, 248, 245) : Color.WHITE;
        }
        public int getRowCount() { return messages.size(); }
        public int getColumnCount() { return columns.length; }
        public String getColumnName(int column) { return columns[column]; }
        public Object getValueAt(int row, int column) { MentionMessage m = messages.get(row);
            if (column == 0) return m.getSendTime() == null ? "" : new SimpleDateFormat("MM-dd HH:mm:ss").format(m.getSendTime());
            if (column == 1) return m.getSenderName();
            String name = m.getConversationName() == null ? m.getConversationId() : m.getConversationName();
            if (column == 2) return m.isSingleChat()?"[私聊]"+name:name;
            if (column == 3) return m.getText();
            if (column == 4) return m.getMatchedRuleName() == null ? "" : m.getMatchedRuleName();
            return m.getDisplayStatus();
        }

        private void sortMessages() {
            Collections.sort(messages, new Comparator<MentionMessage>() {
                @Override
                public int compare(MentionMessage left, MentionMessage right) {
                    int conversationCompare = compareString(left.getConversationId(), right.getConversationId());
                    if (conversationCompare != 0) return conversationCompare;
                    int timeCompare = compareDate(left.getSendTime(), right.getSendTime());
                    if (timeCompare != 0) return timeCompare;
                    return compareString(left.getMessageId(), right.getMessageId());
                }
            });
        }

        private int compareString(String left, String right) {
            if (left == null && right == null) return 0;
            if (left == null) return -1;
            if (right == null) return 1;
            return left.compareTo(right);
        }

        private int compareDate(java.util.Date left, java.util.Date right) {
            if (left == null && right == null) return 0;
            if (left == null) return -1;
            if (right == null) return 1;
            return left.compareTo(right);
        }

        private static boolean sameConversation(MentionMessage left, MentionMessage right) {
            return left.getConversationId() == null ? right.getConversationId() == null
                    : left.getConversationId().equals(right.getConversationId());
        }
    }
}
