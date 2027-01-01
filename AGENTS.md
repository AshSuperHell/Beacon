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
- 项目 ID 固定 `年份|学校|院系|代码|学习方式`，收藏、备注都绑它，改格式等于清空用户数据。
- 计划口径严格分离：`plan` 只存统考计划（未单独公布为 `null`），`totalPlan` 存含推免总计划，`recommendedPlan` 存推免人数，三者至少一项非空；`planEstimated` 标记差额推算，`planNote` 写明口径或「院系共享」。禁止再引入 `planScope`。
- `Admission.admitted` 只存统考实际录取（不含推免）；`scores` 存拟录取初试五数与均分，`bands` 存 10 分一档的 `start/selected/total`（`total` 为进面人数），`lines` 允许同年多条但 `year+label`（校线/院线/专业线）不能重复。
- 软件所有呈现数据都相当于「选词填空」，一律来自数据库：校徽（`SchoolProfile.logo`）、校名、城市、AB 区、层次、学科、官网（`SchoolProfile.website`）读 `SchoolProfile` 表，专业数据读 `Entry`；`schools.json` 只在启动时用 `INSERT OR IGNORE` 灌入 `SchoolProfile` 种子，不直接在界面渲染，也不内置任何固定学校招生 asset。界面不提供校徽选图/改图弹窗，校徽与校情由「我的 → 数据管理 → 院校校情」手动维护或 AI 工具 `save_school_profile`（审批后写库）写入。
- 数据入口有 JSON 文件导入（按 ID 覆盖）、「我的 → 数据管理」手动增删改查（`DataManagement.kt`）和 Beacon 联网抓取后经审批写入；手动界面、AI 工具和本地接口共用 `CatalogGateway` 的校验与写入/删除方法，`Entry` 是事实来源，索引由 `Catalog.store` / `removeEntry` 同事务维护并清理无引用索引。
- 解析即校验：字段类型、分数区间、人数大小关系、https 来源 URL 任一不合法即整体拒绝，宁可报错不写脏数据。
- 应用空间 `filesDir/workspace` 就是原始资料库：学校原始 PDF/Word/Excel 按 `<学校名>/<分类>/` 一级学校文件夹存放（由 `download_source_file` 归档，用户可在设置 → 资料库中留存或删除，删除原始文件不影响数据库）；`temp/` 放 AI 临时文本与导入副本。`Workspace` 负责规范化路径、拒绝 `..`，并把旧 `sources/<学校>/` 迁移为 `<学校>/`（布局版本 3）；文本写入上限 512KB，外部添加文件上限 2MB。

## 联网与资料
- 不保留任何固定学校爬虫或官网抓取白名单；联网工具为 `search_web`（关键词搜索）、`fetch_web_page`（网页正文与链接）和 `download_source_file`（PDF/Word/Excel 原件归档），三者直接执行不弹审批。
- 网页抓取统一走 `WebFetch.kt`：仅 https，最多 3 次请求，单页上限 2MB；只供模型临时阅读提炼，不写数据库、不保存网页原文。
- 联网抓到的网页不能自动改目录；`prepare_program` 通过 ADK 工具确认流程在对话内弹出审批卡片，用户核对内容、手动修改 JSON 并批准后才 `commitReviewed`。
- 权限层在 `Permissions.kt`：按 `action + resource` 规则计算 `allow / ask / deny`，后匹配规则覆盖前规则。当前默认 `allow`，只有写/删数据库的 `catalog:program:*`（`prepare_program`、`delete_program`）和 `school:school:*`（`save_school_profile`、`delete_school_profile`）为 `ask`。
- 已删除网页原文机制：`Document` 表（v11 `MIGRATION_10_11` 执行 `DROP TABLE`）、`SourceSheet` 原文弹窗、`SourceNote` 来源入口、`save_document`/`list_documents`/`read_document` 工具、`/api/documents` 与 `/api/open` 接口均已删除，不要恢复。原始资料只认应用空间 `<学校名>/<分类>/` 下的 PDF/Word/Excel 源文件，统一在「我的 → 资料库 → 本地源文件」搜索、预览和留存/删除；「我的 → 资料库」左侧固定切换「本地数据库 / 本地源文件」两个搜索范围。
- 不为工具写单个 `requiresApproval` 布尔值；每个工具声明自己的 `PermissionRequest`（`read`/`webfetch`/`write`/`delete` 等 action 标签保留给权限卡片展示），需要调整审批范围时只改规则表。
- 审批使用 ADK `ToolContext.requestConfirmation` + `ToolConfirmation` 恢复流程：首轮工具返回等待状态，`BeaconAgent.run` 收集 `adk_request_confirmation` 并等待用户决定，再用带 `confirmed/payload/hint` 的 FunctionResponse 继续同一 session。

## 智能体
- Google ADK：`LlmAgent` + `InMemoryRunner`，ADK 会话 ID 直接用对话 ID。
- 模型走 ADK `ChatCompletions`（OpenAI 兼容），`baseUrl` 指向 DeepSeek。
- ADK 会话只在内存：每轮结束必须 `ChatDao.appendHistory`，重启后 `seedSession` 回放，否则丢上下文。
- 工具继承 `BaseTool`，参数用 `FunctionDeclaration` + `Schema` 手写；新增工具必须同时补 `toolLabel` 和界面阶段文案。
- 单轮步数由 `RunConfig.maxLlmCalls` 控制，调大要一起评估费用和等待时长。
- 系统提示要求 Markdown、带项目 ID、先查后改、网页内容提炼后经审批写入结构化数据；改工具返回格式时同步检查提示词。
- 密钥链路：`local.properties` → `BuildConfig` → 运行时 SharedPreferences 覆盖；发布前清空 `local.properties`。
- 模型列表从 `{baseUrl}/models` 动态读取并缓存到 `ai.models`，源码里不写死模型 ID；`ai.modelId` 为空时在发送前解析默认模型（优先 flash，否则第一项）。
- 换密钥或模型后必须清空 `agents` 缓存并关闭旧实例，否则旧客户端继续用旧配置。

## 对话与文件
- `ChatMessage` 只给界面看，`AgentHistory` 回放给模型，`ImportedFile` 按对话隔离并记录应用空间路径；`SchoolProfile` 管校情与校徽，`Entry` 管招生项目，职责不要混。
- 对话可一次添加多个文本文件，附件按钮菜单提供「从应用空间引用」和「从外部存储导入」。外部导入会复制进应用空间并记 `StagedFile.owned = true`，移除未发送附件、切换对话或删除对话时清理副本；引用只读原文件并记 `owned = false`，发送时 `ImportedFile.workspacePath` 留空、模型读库内正文，绝不删除应用空间原文件。
- 发送时为每个文件建 `ImportedFile`，提示词按编号列出全部文件 ID；`read_imported_file` 优先读 `workspacePath`，为空时读库内正文。
- 导入上限 512KB/个，拒绝含 NUL 的二进制内容；UTF-8 严格解码失败回退 GB18030；正文由 `read_imported_file` 分段读取，不要整段塞提示词。
- 对话跑在应用级 `chatScope`，切标签、离页都不中断；停止走 `cancelChat`，同时丢弃该对话的 ADK 实例，下一轮从历史重建，避免残留半截工具调用。
- 删除对话要连带清理消息、导入文件、模型历史，漏一个就会留孤儿数据。

## 界面约定
- 主题只在根部接一次；长页面用 `MochiLazy*Scaffold`，分组内多行用 `mochiListSection`。
- 底部导航是分离式 4+1：左侧 `MochiTabBar` 放院校/专业/我的/设置，右侧独立 `MochiGlassSurface` 放 Beacon，两者间隔开。
- 外观模式、主题色、液态玻璃和 DeepSeek 模型配置统一放在「设置」页（`SettingsPage.kt`），Beacon 对话页不再单独放设置入口；主题在 `MainActivity` 根部按偏好接一次 `MochiTheme`。
- Beacon 是独立全屏路由 `beacon`，隐藏底部导航，左上角 `MochiBackButton`；顶栏用 `MochiTitleBar` 固定在整屏上方，右侧面板在顶栏下方分栏，打开面板不挤动右上角按钮；底部输入区是液态玻璃胶囊（`MochiGlassSurface` 采样聊天背景），顶部横向排列多个待发送文件卡片，左侧附件按钮用 `MochiIconDropdown` 弹出「从应用空间引用 / 从外部存储导入」，运行中变为呼吸中止圆点，右侧是独立圆形发送键（`MochiButtonStyle.ProminentGlass` + `send` Filled 图标，运行中变为带旋转环的 `stop` 中止键），状态切换用 `AnimatedContent` / `AnimatedVisibility` 过渡；发送键与单行输入框同为 48dp 高。
- 审批卡片直接渲染在 Beacon 对话列表底部，包含摘要、详情、可编辑 JSON（`prepare_program`）和拒绝/批准按钮；不要跳到独立页面。
- 应用空间在宽屏是右侧停靠面板（与对话左右分栏，面板内左侧文件树、右侧文件预览），窄屏是右侧覆盖面板；入口在 Beacon 右上角文件夹按钮和「我的 → 应用空间」。
- 二级面板统一用 `SidePanelOverlay` + `SidePanelFrame` 从右侧滑出：宽屏占右半（Beacon 内停靠分栏，其他页半屏遮罩覆盖），窄屏占 92%。对话列表、查看文件、资料库源文件预览和专业筛选等都走右侧面板，不要再新建底部 `MochiSheet` 弹窗。
- 院校库左侧顶部不放「全部院校/已关注」切换器或右侧筛选页，用搜索框下的一排 `MochiPopoverButton` 多选下拉筛选器（`MochiCheckbox` 列表：AB区、985/211 层次、自划线、关注状态，组内取或）。
- 院校详情顶部卡片：校徽图片只按数据库 `school.logo`（URL 或资料库图片相对路径）渲染，为空时显示校名缩写占位，不可点击换图；城市/AB区/层次等标签放在半透明底部条衬托，底部「访问学校官网」用 `ACTION_VIEW` 打开数据库 `school.website`。
- 专业目录行内专业代码用底色胶囊条衬托，右侧计划文字与箭头放同一 `Row(verticalAlignment = CenterVertically)` 对齐，长按行复制专业代码；学校标识码长按复制；双一流建设学科用可折叠列表完整展示（`MochiListRow` 标题固定单行，长列表项用自定义 Text 行）。
- 院校详情页只展示数据库标准数据（专业目录与 `SchoolProfile` 校情），不再展示网页原文或「招生公告」标签；官网下载的 PDF/Word/Excel 源文件统一在「我的 → 资料库 → 本地源文件」查看。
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
- 当前 Room 版本为 11：`MIGRATION_8_9` 把 `planScope` 与旧录取口径转换到新字段并重建 `Offering` 索引（删除旧 `UpdateRecord` 表），`MIGRATION_9_10` 新增 `SchoolProfile` 校情表（含 `logo`、`website`），`MIGRATION_10_11` 删除 `Document` 网页原文表；其余迁移链保留，禁止改用 `fallbackToDestructiveMigration()`。
- 专业详情统一在 `Detail`（`Browse.kt`）组合 `ProgramHero`、`ProgramOverviewTab`、`ProgramAnalysis`、`ExamSubjectsTab`（`ProgramOverview.kt`、`AdmissionPanel.kt`），图表用 `Charts.kt` 的 `MultiLineChart` / `StackedPlanChart` / `BoxPlotChart` / `BandRateChart`；无对应数据时整块隐藏，跨年份对比先按 `year` 汇总。
- 外部控制接口在 `LocalApiServer.kt`：只允许绑定 `127.0.0.1`（端口 17890），除 `/api/health` 外全部校验 `api.token`；批量导入与补丁写库统一走 `Catalog.store` / `CatalogGateway` 校验与索引维护，REST 与 MCP（`POST /mcp`）共用同一 dispatch。用法见 `docs/local-api.md` 和 `tools/beacon_api.py`。
- `docs/catalog.md` 写库结构与资料展示，`docs/chat.md` 写智能体与资料库，`docs/local-api.md` 写本地控制接口（REST / MCP），`docs/backup-format.md` 记录 `.zip` 数据包导入导出与同步规范（设计稿，未实现），`docs/release-signing.md` 记录发布签名密钥与打包流程；接口或表结构变更同步更新。
- 删功能时连带删依赖、模块 include、文档章节，别留死代码。
