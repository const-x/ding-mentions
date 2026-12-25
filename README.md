# ding-mentions

基于 `dws` CLI 的钉钉消息提醒桌面客户端（Java 8 + Swing），支持定时轮询未读与 `@我` 消息、按条件组过滤关注/忽略消息、重要消息提示音、快速回复与已读同步，并提供可选的本地 MCP HTTP 服务供外部 Agent 协同调用。

---

## 核心功能

1. **消息轮询与展示**
   - 定时调用 `dws` CLI 拉取未读会话、单聊、Ding 消息及群聊 `@我` 消息。
   - 支持配置回溯时间窗口（`lookbackMinutes`）、轮询间隔（`pollingIntervalSeconds`）以及需要额外拉取的免打扰会话列表（`unreadConversationNames`）。
   - 提供 Swing 桌面窗口（[MentionFrame](file:///Users/xieyalong/workspace/idv/ding-mentions/src/main/java/idv/const_x/dws/mentions/MentionFrame.java)），支持富文本/图片媒体预览、窗口置顶/聚焦与单实例锁防重复启动。

2. **规则过滤与重要提醒**
   - 支持配置 **忽略条件组（`ignores`）** 与 **重要条件组（`importent`）**，按会话、发送人、内容关键字、是否 `@我` 等条件对消息分类。
   - 支持自定义 `@我` 判定名称列表（`atUserName`），未配置时自动从当前 `dws` 登录用户信息初始化。
   - 支持开启重要消息提示音（`important.sound.enabled`）与重要消息后台推送开关（`message.push.enabled`，当前分支保留通用推送调度框架 `MessagePushService` 与 `MessagePushSender` 接口）。

3. **消息操作与同步**
   - 支持在客户端内直接 **回复消息**、**标记已读并移除**、**一键移除** 与 **清空已读**，并在后台同步调用 `dws` 标记已读。

4. **本地 MCP HTTP 服务（可选）**
   - 当启用 `background.hook.enabled` 时，在本地启动基于 `127.0.0.1` 的 MCP Streamable HTTP 服务（默认端口 `8003`，端点 `/mcp`，健康检查 `/health`）。
   - 提供以下 MCP 工具：
     - `mentionSnapshot`：获取关注/忽略消息快照
     - `mentionDelete`：删除指定消息并后台标记已读
     - `mentionReply`：回复指定消息
     - `mentionClear`：清空指定列表并后台标记已读
     - `mentionRulesGet` / `mentionRuleAdd` / `mentionRuleUpdate`：读取、新增、更新过滤规则
     - `mentionPushSet`：设置 `message.push.enabled` 开关

---

## 启动依赖

### 运行与构建环境
- **Java**：JDK 8 或更高版本（项目编译目标为 Java 8；macOS 启动脚本 `ding` 会优先查找 JDK 21 并回退到 `JAVA_HOME` 或系统 `java`）。
- **Maven**：用于编译、运行单元测试与打包分发产物（`mvn test` / `mvn package`）。
- **桌面会话环境**：程序使用 Swing 图形界面（`MentionMonitor`），运行需要可用的桌面 GUI 会话。
- **`dws` CLI（必需）**：
  - 本机需已安装可执行的 `dws`（Windows 为 `dws.exe`）并位于系统 `PATH` 中，或在配置文件中通过 `executable` 指定可执行文件路径。
  - 若未配置 `profile` 或 `atUserName`，首次启动会调用 `dws` 获取当前登录用户信息与 `corpId`，因此需提前完成 `dws` 登录授权。

### 主要代码依赖（见 [pom.xml](file:///Users/xieyalong/workspace/idv/ding-mentions/pom.xml)）
- `com.alibaba:fastjson:1.2.69`
- `org.apache.commons:commons-lang3:3.3.1`
- `org.apache.commons:commons-collections4:4.2`
- `io.github.const-x:console:1.0.1`
- `io.github.const-x:base-utils:1.0.1`
- `org.projectlombok:lombok:1.18.34`
- `junit:junit:4.13.2`（`test` 范围）

---

## 具体运行方式

### 1. 运行单元测试
```bash
mvn test
```

### 2. 打包可运行分发目录
```bash
mvn package
```
打包完成后，产物输出至 `target/output/`，包含：
- `ding-mentions-jar-with-dependencies.jar`
- `ding`（macOS / Linux 启动脚本）
- `ding.bat`（Windows 启动脚本）

### 3. 启动应用

#### 方式一：使用打包后的启动脚本（推荐）
- **macOS / Linux**：
  ```bash
  cd target/output
  chmod +x ding
  ./ding
  ```
  脚本会以后台方式启动 `MentionMonitor`，并将错误日志写入当前目录的 `error.log`。

- **Windows**：
  ```bat
  cd target\output
  ding.bat
  ```

#### 方式二：使用 `java` 命令直接运行
在仓库根目录或任意包含 `config/` 目录的工作目录下执行：
```bash
java -Dfile.encoding=UTF-8 -Dconfig.dir=. -cp target/output/ding-mentions-jar-with-dependencies.jar idv.const_x.dws.mentions.MentionMonitor
```

---

## 配置说明

- 配置文件默认位于 `${config.dir}/config/dws-mentions.json`（`-Dconfig.dir` 未指定时默认为当前工作目录 `.`）。
- 若配置文件不存在，首次运行并在界面保存设置或自动初始化后会自动生成。
- 常用配置项：
  - `executable`：`dws` 可执行文件路径（为空时自动从 `PATH` 查找）
  - `profile`：钉钉组织 `corpId`（为空时自动从当前 `dws` 用户信息获取）
  - `pollingIntervalSeconds`：轮询间隔秒数（默认 `60`）
  - `lookbackMinutes`：消息回溯分钟数（默认 `60`）
  - `listenGroupMention`：是否监听群聊 `@我` 消息
  - `important.sound.enabled`：是否开启重要消息提示音
  - `message.push.enabled`：是否开启重要消息后台推送开关
  - `background.hook.enabled`：是否开启后台 MCP HTTP 服务
  - `mcp.port`：MCP HTTP 服务监听端口（默认 `8003`）
  - `atUserName`、`unreadConversationNames`、`ignores`、`importent`：过滤与关注规则配置

> 注意：`config/` 目录已在 `.gitignore` 中忽略，请勿将包含个人 Token、组织或消息数据的本地配置提交到版本库。

---

## 目录结构

```text
src/
├── main/
│   ├── java/idv/const_x/
│   │   ├── dws/mentions/
│   │   │   ├── MentionMonitor.java      # 应用入口与单实例锁、MCP 服务生命周期管理
│   │   │   ├── MentionFrame.java        # Swing 主界面与配置窗口
│   │   │   ├── MentionService.java      # 消息拉取、过滤、回复与已读同步核心服务
│   │   │   ├── MentionSettingProxy.java # 本地配置文件读写与变更监听
│   │   │   ├── DwsCli.java / DwsJson.java # dws CLI 调用与 JSON 解析
│   │   │   ├── config/                  # 通用远程配置同步抽象与调度器
│   │   │   ├── mcp/                     # 本地 MCP HTTP 服务与工具注册
│   │   │   └── push/                    # 消息推送调度抽象（MessagePushService / MessagePushSender）
│   │   └── utils/                       # 缓存工具类（FifoCacheMap）
│   └── resources/
│       ├── ding / ding.bat              # 各平台启动脚本
│       ├── jar-with-dependencies.xml    # Maven Assembly 打包配置
│       └── images/                      # 应用图标资源
└── test/java/idv/const_x/dws/mentions/  # JUnit 4 单元测试
```
