package idv.const_x.dws.mentions;

import idv.const_x.console.io.ConsoleIOProxy;
import idv.const_x.dws.mentions.config.MentionConfigSyncer;
import idv.const_x.dws.mentions.mcp.MentionMcpHttpServer;
import idv.const_x.dws.mentions.wechat.WechatRemoteConfigClient;

import javax.imageio.ImageIO;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.awt.Image;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

import idv.const_x.swing.AppAppearance;

public class MentionMonitor {
    private static FileChannel lockChannel;
    private static FileLock instanceLock;

    public static void main(String[] args) {
        AppAppearance.configure("钉钉消息提醒","/images/dws-s.png");
        configureMacDockIcon("/images/dws-s.png");
        if (!acquireInstanceLock()) {
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(null, "消息提醒已在运行", "提示", JOptionPane.INFORMATION_MESSAGE));
            return;
        }
        final MentionSettingProxy settingProxy = new MentionSettingProxy();
        final MentionService service  = new MentionService(settingProxy);
        Runtime.getRuntime().addShutdownHook(new Thread(MentionMonitor::releaseInstanceLock, "mention-monitor-lock-release"));
        SwingUtilities.invokeLater(() -> {
            MentionFrame frame = null;
            try {
                frame = new MentionFrame(service, settingProxy);
            } catch (Exception e) {
                releaseInstanceLock();
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(null, "初始化 dws 失败: " + e.getMessage(), "无法启动", JOptionPane.ERROR_MESSAGE));
                return;
            }
            final MentionConfigSyncer configSyncProxy = new MentionConfigSyncer(
                    new WechatRemoteConfigClient(service.getWechatCloudFunctionClient()),
                    ConsoleIOProxy.getInstance(),
                    remoteConfigPollingIntervalSeconds());
            final MentionSettingProxy.ConfigChangeListener remoteConfigBindingListener =
                    (config, changedKeys, origin) -> {
                        if (Collections.disjoint(changedKeys, MentionSettingProxy.REMOTE_SYNC_REQUIRED_KEYS)) return;
                        try {
                            configSyncProxy.rebind(settingProxy, settingProxy.getRemoteConfigName());
                        } catch (IOException e) {
                            ConsoleIOProxy.getInstance().warning("远程配置重新绑定失败: " + e.getMessage());
                        }
                    };
            settingProxy.addConfigChangeListener(remoteConfigBindingListener);
            configSyncProxy.start();
            try {
                configSyncProxy.rebind(settingProxy, settingProxy.getRemoteConfigName());
            } catch (IOException e) {
                ConsoleIOProxy.getInstance().warning("远程配置注册失败: " + e.getMessage());
            }
            final MentionMcpHttpServer mcpServer = new MentionMcpHttpServer(
                    service, settingProxy, ConsoleIOProxy.getInstance(),
                    frame::syncMessagesFromService, frame::syncConfigFromService);
            final MentionSettingProxy.ConfigChangeListener backgroundHookListener =
                    (config, changedKeys, origin) -> {
                        boolean hookChanged = changedKeys.contains(MentionSettingProxy.BACKGROUND_HOOK_ENABLED);
                        boolean portChanged = changedKeys.contains(MentionSettingProxy.MCP_PORT_KEY);
                        if (!hookChanged && !portChanged) return;
                        if (config.getBooleanValue(MentionSettingProxy.BACKGROUND_HOOK_ENABLED)) {
                            if (mcpServer.isRunning()) {
                                if (portChanged) mcpServer.restartIfRunning();
                            } else {
                                mcpServer.start();
                            }
                        } else {
                            mcpServer.close();
                        }
                    };
            settingProxy.addConfigChangeListener(backgroundHookListener);
            try {
                if (settingProxy.isBackgroundHookEnabled()) {
                    mcpServer.start();
                }
            } catch (IOException e) {
                ConsoleIOProxy.getInstance().warning("读取 MCP 服务配置失败: " + e.getMessage());
            }
            frame.addWindowListener(new WindowAdapter() {
                @Override public void windowClosed(WindowEvent event) {
                    settingProxy.removeConfigChangeListener(remoteConfigBindingListener);
                    settingProxy.removeConfigChangeListener(backgroundHookListener);
                    configSyncProxy.close();
                    mcpServer.close();
                    releaseInstanceLock();
                }
            });
            AppAppearance.applyWindowIcon(frame);
            frame.setVisible(true);
        });
    }

    private static void configureMacDockIcon(String resourcePath) {
        String osName = System.getProperty("os.name");
        if (osName == null || !osName.toLowerCase().contains("mac")) return;
        try {
            Class<?> taskbarClass = Class.forName("java.awt.Taskbar");
            Method isSupported = taskbarClass.getMethod("isTaskbarSupported");
            if (!Boolean.TRUE.equals(isSupported.invoke(null))) return;
            try (InputStream stream = MentionMonitor.class.getResourceAsStream(resourcePath)) {
                if (stream == null) return;
                Image image = ImageIO.read(stream);
                if (image == null) return;
                Object taskbar = taskbarClass.getMethod("getTaskbar").invoke(null);
                taskbarClass.getMethod("setIconImage", Image.class).invoke(taskbar, image);
            }
        } catch (IOException | ReflectiveOperationException | SecurityException | UnsupportedOperationException ignored) {
            // Dock icon setup is best-effort (JDK 8 uses AppAppearance's com.apple.eawt fallback).
        }
    }

    private static long remoteConfigPollingIntervalSeconds() {
        String configured = System.getProperty("mention.config.polling.seconds", "60");
        try {
            return Math.max(1L, Long.parseLong(configured));
        } catch (NumberFormatException ignored) {
            return 60L;
        }
    }

    private static synchronized boolean acquireInstanceLock() {
        try {
            Path lockFile = Paths.get(System.getProperty("java.io.tmpdir"), "dws-mention-monitor.lock");
            lockChannel = FileChannel.open(lockFile, CREATE, WRITE);
            instanceLock = lockChannel.tryLock();
            if (instanceLock != null) return true;
        } catch (IOException | OverlappingFileLockException ignored) {
            // The monitor is already running or the lock cannot be acquired.
        }
        releaseInstanceLock();
        return false;
    }

    private static synchronized void releaseInstanceLock() {
        try {
            if (instanceLock != null && instanceLock.isValid()) instanceLock.release();
        } catch (IOException ignored) {
        } finally {
            instanceLock = null;
            try {
                if (lockChannel != null) lockChannel.close();
            } catch (IOException ignored) {
            } finally {
                lockChannel = null;
            }
        }
    }
}
