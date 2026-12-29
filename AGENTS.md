# AGENTS.md

## 构建环境
- JDK 21，本机路径 `C:\Users\ling\.jdks\temurin-21`；`JAVA_HOME` 指错会直接报 invalid directory。
- compileSdk 37（ADK 强制），targetSdk 36，minSdk 26；AGP 8.13.2 上限 36，靠 `android.suppressUnsupportedCompileSdk=37` 放行。
- 版本目录、`:mochi`、`:icons` 源码都来自同级 `../mochi-compose`，两仓库必须并列检出。
- 构建 `:app:assembleDebug`，产物在 `app/build/outputs/apk/debug/app-debug.apk`；发布版用 `:app:assembleRelease`，产物在 `app/build/outputs/apk/release/app-release.apk`。
- release 签名从根目录 `keystore.properties` 读取 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`；`keystore/` 和 `keystore.properties` 只存本地且已忽略，说明见 `docs/release-signing.md`。
- 平板报签名不一致时先 `adb uninstall cn.beacon.study` 再装。

## 模块边界
- `:app` 是应用本体；`:mochi`、`:icons` 只是 mochi-compose 的源码壳，改库去 mochi-compose 仓库。
- 组件用法以 mochi-compose 的 `docs/zh_CN/guide/application-integration.md` 为准，别在应用里自己拼控件。

## 数据层
- `Entry(id, json)` 是唯一事实来源；`Institution/Major/Offering/StudyTrack` 只是索引，写入统一走 `Catalog.store` 同事务维护。
- 项目 ID 固定 `年份|学校|院系|代码|学习方式`，收藏、对比、备注都绑它，改格式等于清空用户数据。
- 院校、专业、资料列表全部由数据库实际收录数据生成；`schools.json` 只补全校情，别再直接拿 1659 条名录当列表。
- 内置数据只补缺（`insertOnly`），文件导入按 ID 覆盖；种子版本键 `bundled:*` 防重复写入。
- 解析即校验：行数不足、合计不符、旧项目消失都整体拒绝，宁可报错不写脏数据。
- 年份、来源 URL、南邮报表列宽硬编码在源码或 asset，换年份必须同步改解析器和 asset。
- 应用空间固定为 `filesDir/workspace`，由 `Workspace` 统一做路径规范化；禁止绝对路径和 `..`，添加文件上限 2MB、AI 写入文本上限 512KB。

## 联网与资料
- 不保留任何固定学校爬虫或官网抓取白名单；联网入口只有 Beacon 的 `fetch_web_page`。
- 抓取统一走 `WebFetch.kt`：仅 https，最多 3 次请求，单页上限 2MB；结果写 `Document` 表，禁跳外部浏览器。
- `fetch_web_page` 只在用户给出链接、要求获取某校资料或跟进已返回链接时调用，不得让模型猜测 URL。
- 联网抓到的网页不能自动改目录；`prepare_program` 通过 ADK 工具确认流程在对话内弹出审批卡片，用户核对原文、手动修改 JSON 并批准后才 `commitReviewed`。
- 权限层在 `Permissions.kt`：按 `action + resource` 规则计算 `allow / ask / deny`，后匹配规则覆盖前规则；读取放行，联网、写删文件、写资料库、写招生目录、修改收藏/对比/备注分别按资源审批。
- 不为工具写单个 `requiresApproval` 布尔值；每个工具声明自己的 `PermissionRequest`，同一个工具不得把读取和写入合并成一个权限。
- 需要审批的动作：`webfetch`、`document`、`write`、`delete`、`catalog`、`favorite`、`compare`、`note`；`read` 为 allow。只读工具直接执行，不要再做独立批改页面。
- 审批使用 ADK `ToolContext.requestConfirmation` + `ToolConfirmation` 恢复流程：首轮工具返回等待状态，`BeaconAgent.run` 收集 `adk_request_confirmation` 并等待用户决定，再用带 `confirmed/payload/hint` 的 FunctionResponse 继续同一 session。
- `SourceSheetHost` 负责打开所有来源：先查 `Document` 原文，再按项目来源 URL 回退结构化展示，缺数据时引导去 Beacon 获取。

## 智能体
- Google ADK：`LlmAgent` + `InMemoryRunner`，ADK 会话 ID 直接用对话 ID。
- 模型走 ADK `ChatCompletions`（OpenAI 兼容），`baseUrl` 指向 DeepSeek。
- ADK 会话只在内存：每轮结束必须 `ChatDao.appendHistory`，重启后 `seedSession` 回放，否则丢上下文。
- 工具继承 `BaseTool`，参数用 `FunctionDeclaration` + `Schema` 手写；新增工具必须同时补 `toolLabel` 和界面阶段文案。
- 单轮步数由 `RunConfig.maxLlmCalls` 控制，调大要一起评估费用和等待时长。
- 系统提示要求纯文本、带项目 ID、先查后改、抓取后先保存原文；改工具返回格式时同步检查提示词。
- 密钥链路：`local.properties` → `BuildConfig` → 运行时 SharedPreferences 覆盖；发布前清空 `local.properties`。
- 模型列表从 `{baseUrl}/models` 动态读取并缓存到 `ai.models`，源码里不写死模型 ID；`ai.modelId` 为空时在发送前解析默认模型（优先 flash，否则第一项）。
- 换密钥或模型后必须清空 `agents` 缓存并关闭旧实例，否则旧客户端继续用旧配置。

## 对话与文件
- `ChatMessage` 只给界面看，`AgentHistory` 回放给模型，`ImportedFile` 按对话隔离并记录应用空间路径，`Document` 存资料库网页原文，职责不要混。
- 对话可一次添加多个文本文件，附件按钮菜单提供「从应用空间引用」和「从外部存储导入」。外部导入会复制进应用空间并记 `StagedFile.owned = true`，移除未发送附件、切换对话或删除对话时清理副本；引用只读原文件并记 `owned = false`，发送时 `ImportedFile.workspacePath` 留空、模型读库内正文，绝不删除应用空间原文件。
- 发送时为每个文件建 `ImportedFile`，提示词按编号列出全部文件 ID；`read_imported_file` 优先读 `workspacePath`，为空时读库内正文。
- 导入上限 512KB/个，拒绝含 NUL 的二进制内容；UTF-8 严格解码失败回退 GB18030；正文由 `read_imported_file` 分段读取，不要整段塞提示词。
- 对话跑在应用级 `chatScope`，切标签、离页都不中断；停止走 `cancelChat`，同时丢弃该对话的 ADK 实例，下一轮从历史重建，避免残留半截工具调用。
- 删除对话要连带清理消息、导入文件、模型历史，漏一个就会留孤儿数据。

## 界面约定
- 主题只在根部接一次；长页面用 `MochiLazy*Scaffold`，分组内多行用 `mochiListSection`。
- 底部导航是分离式 5+1：左侧 `MochiTabBar` 放院校/专业/对比/我的/设置，右侧独立 `MochiGlassSurface` 放 Beacon，两者间隔开。
- 外观模式、主题色、液态玻璃和 DeepSeek 模型配置统一放在「设置」页（`SettingsPage.kt`），Beacon 对话页不再单独放设置入口；主题在 `MainActivity` 根部按偏好接一次 `MochiTheme`。
- Beacon 是独立全屏路由 `beacon`，隐藏底部导航，左上角 `MochiBackButton`；顶栏用 `MochiTitleBar` 固定在整屏上方，右侧面板在顶栏下方分栏，打开面板不挤动右上角按钮；底部输入区是液态玻璃胶囊（`MochiGlassSurface` 采样聊天背景），顶部横向排列多个待发送文件卡片，左侧附件按钮用 `MochiIconDropdown` 弹出「从应用空间引用 / 从外部存储导入」，运行中变为呼吸中止圆点，右侧是独立圆形发送键（`MochiButtonStyle.ProminentGlass` + `send` Filled 图标，运行中变为带旋转环的 `stop` 中止键），状态切换用 `AnimatedContent` / `AnimatedVisibility` 过渡；发送键与单行输入框同为 48dp 高。
- 审批卡片直接渲染在 Beacon 对话列表底部，包含摘要、详情、可编辑 JSON（`prepare_program`）和拒绝/批准按钮；不要跳到独立页面。
- 应用空间在宽屏是右侧停靠面板（与对话左右分栏，面板内左侧文件树、右侧文件预览），窄屏是右侧覆盖面板；入口在 Beacon 右上角文件夹按钮和「我的 → 应用空间」。
- 二级面板统一用 `SidePanelOverlay` + `SidePanelFrame` 从右侧滑出：宽屏占右半（Beacon 内停靠分栏，其他页半屏遮罩覆盖），窄屏占 92%。对话列表、查看文件、筛选、资料分类、院校招生资料和应用空间引用都走右侧面板，不要再用底部 `MochiSheet`；只有来源原文阅读 `SourceSheetHost` 保留底部弹层。
- 列表行用 `MochiListRow`，图标用 `MochiIonicon`，不要引 Material Icons 或手画 Path。
- 助手回复用 Markwon（`MarkdownText.kt`：core + ext-tables，AndroidView TextView）按 GFM 渲染 Markdown，表格随气泡宽度排版不裁切，链接改写成 `BeaconLinkSpan` 交回应用内 `Library.open`；用户消息和错误消息保持纯文本。
- 聊天气泡不贴屏幕边缘：消息列表左右留 16dp，用户气泡右对齐（max 540dp），助手气泡左对齐且自适应宽度（max 760dp，内部 Markdown 撑满宽度便于表格展开），统一 22dp 圆角，不画左右分界线。
- 删除等破坏性操作不用弹窗：行内按钮先变成「确认删除」，再点才执行。
- 断点：780dp 起双栏，详情内图表 690dp 起并排。
- 文案不用 emoji，不用「·」把标题和数量拼一行。

## 代码规范
- 注释只写影响开发的注意点，一到两句；不写历史、不写废话、不堆符号。
- 改数据模型必须同时改：Room 版本与迁移、解析器、asset、文档。
- 「我的 → 数据总览」（`Overview.kt`）按学校展示基本信息完备度、年度完备度和 0-10 数据丰富指数；年度=目录35%+复试线20%+录取统计25%+录取明细20%，指数=基本信息15%+年度均值55%+覆盖维度30%，改口径时同步更新 `Overview.kt` 和 `docs/catalog.md`。
- 当前 Room 版本为 8；新增表或字段必须补迁移并更新 `docs/`。
- `docs/catalog.md` 写库结构与资料展示，`docs/chat.md` 写智能体与资料库，`docs/backup-format.md` 记录 `.zip` 数据包导入导出与同步规范（设计稿，未实现），`docs/release-signing.md` 记录发布签名密钥与打包流程；接口或表结构变更同步更新。
- 删功能时连带删依赖、模块 include、文档章节，别留死代码。
