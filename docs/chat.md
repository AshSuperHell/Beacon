# Beacon 智能体（独立页面）

适用于 0.8.0，Room 数据库版本 11。智能体可以查询本机院校专业数据、搜索与读取网页、下载原始文件到应用空间学校文件夹、整理导入文件、申请写入/删除招生目录与院校校情，以及修改收藏和备注。默认写/删数据库的四个工具（`prepare_program`、`delete_program`、`save_school_profile`、`delete_school_profile`）需要在对话内审批；用户在「我的 → 数据管理」也可手动增删改查，共用 `CatalogGateway` 校验与索引写入（手动界面直接确认后保存，删除用行内二次确认）。

## 数据呈现与原始资料的概念

- 软件所有呈现数据都相当于「选词填空」：界面上出现的校徽、校名、城市、层次、学科、官网、招生项目全部读自 Room 数据库，不从零散文件或偏好设置临时拼数据。
- 校徽由 `SchoolProfile.logo` 字段决定（图片 https 链接或资料库内图片相对路径），详情页不提供选图/换图弹窗；可在「数据管理 → 院校校情」编辑校徽 URL，或让 Beacon 用 `save_school_profile` 申请写入数据库。
- 应用空间（`filesDir/workspace`）就是原始资料库：官网下载的 PDF、Word、Excel 原件按学校名建一级文件夹存放（`<学校名>/<分类>/...`），用户可以在资料库中留存或删除；删除原始文件不影响数据库里已入库的标准数据。

## 导航结构

底部导航是分离式 4 + 1：左侧液态玻璃标签栏包含「院校、专业、我的、设置」，右侧单独放置 Beacon 按钮，中间有间隔。点击 Beacon 推入独立全屏页面，底部导航隐藏，页面左上角提供返回按钮。

| 入口 | 内容 |
| --- | --- |
| 院校 | 数据库中实际有项目的院校及院校详情 |
| 专业 | 专业库、专业详情与收藏 |
| 我的 | 收藏、资料库、应用空间、数据管理 |
| 设置 | 外观模式、主题色、液态玻璃、DeepSeek 模型与密钥 |
| Beacon 独立按钮 | 智能体对话，底部悬浮液态玻璃输入框 |

院校详情页只呈现数据库标准数据（专业目录、`SchoolProfile` 校情与校徽、可折叠的双一流学科列表），不展示网页原文或「招生公告」标签；原始文件（PDF、Word、Excel 原件）统一在「我的 → 资料库 → 本地源文件」按学校文件夹搜索、预览、留存或删除。顶部卡片的「访问学校官网」按钮跳转外部浏览器打开数据库 `SchoolProfile.website`。

## 设置

- 底部「设置」页统一放外观和模型配置：外观模式（跟随系统 / 浅色 / 深色）、主题色（蓝色 / 绿色 / 紫色 / 橙色 / 玫红）、液态玻璃开关，以及 DeepSeek 模型（从 `/models` 动态读取）、API 密钥和接口地址。
- 外观选项改动立即生效并写入 `SharedPreferences`；模型配置点「保存模型配置」后写入偏好并清空智能体缓存，下一轮对话生效。
- 「设置」另有「本地控制接口（MCP / ADB）」分组：开关 `127.0.0.1:17890` 本地 HTTP/MCP 服务并展示/复制/重置访问令牌，供电脑通过 `adb forward` 直接查库、导入招生 JSON、写资料与处理审批，详见 [local-api.md](local-api.md)。
- 主题由 `MainActivity` 根部按偏好构建一次 `MochiTheme`；Beacon 对话页不再提供设置入口。

## 应用空间

- 应用空间目录是 `context.filesDir/workspace`，所有路径都是相对路径；`Workspace` 负责规范化并拒绝绝对路径、`..` 和越界路径。
- 目录按一级文件夹区分：`temp/` 放临时文本和导入副本，其余一级文件夹即学校名文件夹（`<学校名>/<分类>/文件`）。旧 `sources/<学校>/` 会在启动迁移中自动搬入 `<学校>/`。
- 入口在 Beacon 对话右上角文件夹按钮、「我的 → 应用空间」（源文件检索与预览在「我的 → 资料库 → 本地源文件」）；宽屏停靠右侧分栏，窄屏从右侧覆盖弹出。文件树中「临时文件（temp）」和各「学校名」文件夹都是可折叠组，组标题显示文件数；文件行内保留「删除 → 确认删除」二次确认。
- 支持从系统文件选择器添加文件（上限 2MB）、删除文件和点击文件预览；支持预览 PDF（原版分页渲染）、Word（docx 提取正文，老版 doc 提示外部打开）、Excel（xlsx 表格预览/工作表分节）、txt（纯文本）、md（Markwon 渲染标题/列表/表格）、png/jpg 等图片；预览页文件名右侧有「用外部应用打开」按钮，通过 FileProvider 授权临时读取并 `ACTION_VIEW` 唤起系统应用，无对应应用时 toast 提示，不强制跳转浏览器。
- AI 中间文件通过 `list_workspace_files`、`read_workspace_file`、`write_workspace_file`、`delete_workspace_file` 管理；当前权限规则下直接执行不弹审批，模型写入路径自动归入 `temp/`。
- 对话导入的 txt 在选中时先写入应用空间，`ImportedFile.workspacePath` 保存相对路径；`read_imported_file` 优先读取应用空间文件，删除对话时同步删除对应应用空间文件。

## 权限分层

权限模型在 [Permissions.kt](../app/src/main/java/cn/beacon/Permissions.kt)，按 `action + resource` 匹配，规则后匹配覆盖前匹配，返回 `allow / ask / deny`。

| 动作 | 资源 | 策略 | 工具 |
| --- | --- | --- | --- |
| `catalog` | `program:<项目ID>` | 每次询问 | `prepare_program`、`delete_program` |
| `school` | `school:<学校名>` | 每次询问 | `save_school_profile`、`delete_school_profile` |
| 其余全部（含 `read` / `websearch` / `webfetch` / `write` / `delete` / `favorite` / `note`） | `*` | 允许 | 其余工具 |

- 每个工具单独声明 `PermissionRequest`；调整审批范围只改 `BeaconPermissions.rules` 规则表，后匹配覆盖前匹配。
- 审批卡片展示具体动作、资源和影响范围；每次 ASK 只对当前调用生效，下一次仍会重新审批，不做批量批准。
- 联网读取（`fetch_web_page` / `search_web` / `download_source_file`）直接执行不写库；招生目录写入/删除（`prepare_program` / `delete_program`）和校情写入/删除（`save_school_profile` / `delete_school_profile`）需逐项审批。

## 对话内审批

- 使用 Google ADK 内置的 `ToolContext.requestConfirmation` + `ToolConfirmation` 流程：工具首次被调用只生成 `adk_request_confirmation` 事件并暂停本轮，不执行实际动作。
- 审批卡片直接显示在 Beacon 对话底部，包含操作标题、工具名、摘要、详情和「拒绝 / 批准执行」按钮；审批所属对话由 `PendingApproval.conversationId` 绑定，切走后不会出现在其他对话。
- `prepare_program` 的审批卡片额外展示项目字段摘要和可手动修改的 Program JSON；批准前会调用 `revalidate` 校验项目 ID、字段和来源链接。
- 用户选择后，`BeaconAgent.run` 用带 `confirmed`、`payload`、`hint` 的 `FunctionResponse` 回复 synthetic call ID，继续同一 ADK session；批准则执行工具，拒绝则工具返回拒绝状态，不会写库。
- 停止按钮或取消会同时取消待审批协程并清空审批卡片；中止后丢弃当前对话的 ADK 实例，下一轮根据 `AgentHistory` 重建会话。

## 对话

- 每个对话单独保存标题、消息和模型上下文；对话列表可新建、切换、删除。删除会同时清理消息、导入文件和模型历史。
- 对话列表与「查看文件」同在 Beacon 右侧面板，不再使用底部弹层：顶栏固定在整屏上方，点击右上角按钮时按钮留在原位；宽屏时面板在顶栏下方的右半区停靠且两者互斥，窄屏时从右侧滑出覆盖并用蒙层或「关闭」收起；面板内保留「新建」和行内「确认删除」。
- 首次发送时按第一句话自动命名，最多 24 字。
- 对话上下文跨进程重启保留。重启后第一次进入对话，会把可见的用户 / 助手文本回填为模型历史；工具调用结果和未完成审批不重放。
- 消息列表底部内容内边距为 `112dp + 导航栏高度`，新消息或长回复测完高度后按末项底部与列表内容底部的差值多次校正滚动位置，保证气泡底部停在悬浮输入框上方不被遮挡。
- 底部输入区由液态玻璃胶囊和右侧独立的圆形发送键组成：发送键用 `MochiButtonStyle.ProminentGlass`，图标是 `MochiIonicon("send", style = MochiIconStyle.Filled)`；运行时关闭液态玻璃也会按按钮样式回退为纯色。回复过程中的工具调用显示为顶栏副标题（例如「联网获取网页」「等待审批」），运行在应用级协程里，离开页面不会中断；运行时输入框左侧变为呼吸中止圆点，右侧发送键变为带旋转环的 `stop` 中止键，两处都可点击中止并弹出提示。
- 同一对话的消息顺序由 `time` 和主键共同决定，不依赖协程完成顺序。
- 删除对话和删除应用空间文件都在原按钮处变成「确认删除」（可取消）再点一次执行，不弹确认框；应用空间只在左侧文件树保留删除入口，右侧预览区不重复放删除按钮，支持图片和 PDF 原图预览。
- 院校库顶部用一排 `MochiPopoverButton` 多选筛选下拉框（AB区、层次、自划线、关注状态）；专业库筛选仍统一用右侧面板（`SidePanelOverlay`）。资料库不使用分类面板，左侧固定切换「本地数据库 / 本地源文件」。

## 联网获取与资料库

- 应用不保留任何固定学校的抓取器或官网抓取白名单。联网入口是 Beacon 的 `search_web`（关键词搜索，返回标题/链接/摘要）、`fetch_web_page`（读取 https 网页）和 `download_source_file`（下载 PDF/Word/Excel 原件到 `<学校名>/<分类>/`），三者直接执行、不需要审批。
- `fetch_web_page` 只读取网页：只抓取 https 页面，最多 3 次请求（含重定向），单页上限 2MB；抓取到的标题、正文和链接列表返回给模型并暂存在内存缓存，不写数据库。
- 数据库不保存网页原文，界面也没有原文弹窗；「我的 → 资料库」左侧切换「本地数据库」（检索校情与招生项目）和「本地源文件」（按学校文件夹检索已下载的 PDF/Word/Excel 原件，支持右侧滑出预览和行内二次确认删除）。
- `fetch_web_page` 返回页面内 https 链接，方便继续抓取公告列表中的详情页。
- 抓到的网页不会自动改写招生目录；联网读取与下载直接执行，招生目录写入（`prepare_program`）和校情校徽写入（`save_school_profile`）分别走独立审批。

## 导入文本文件

- 输入框左侧的附件按钮用 `MochiIconDropdown` 弹出菜单，提供两个入口：「从应用空间引用」和「从外部存储导入」。前者在右侧面板列出应用空间文件，选中后直接引用已有文件；后者打开系统多选文件器，导入时把副本写入应用空间。
- 一次可选择或分多次添加多个文本文件，待发送文件以卡片横向排列在输入框上方，显示文件名、类型和大小，可逐个移除；发送时每个文件生成独立的 `ImportedFile` 记录，提示词按编号列出全部文件 ID，模型用 `read_imported_file` 按需分段读取。
- 支持 `text/plain`、`text/*` 和部分 `application/octet-stream` 的纯文本文件，单文件最多读取 512 KB，含 NUL 的二进制内容直接拒绝。
- 优先按 UTF-8 严格解码，失败时回退 GB18030，兼容常见中文 txt。
- 外部存储导入的附件（`StagedFile.owned = true`）在应用空间有独立副本，`ImportedFile.workspacePath` 记录该副本；从应用空间引用的附件（`owned = false`）不复制文件，发送时 `ImportedFile.workspacePath` 留空、模型读取库内正文，原文件不受影响。
- 文件内容保存在 `ImportedFile` 表，正文不会整段塞进提示词，而是由 `read_imported_file` 优先从应用空间分段读取（每次最多 6000 字）。
- 移除待发送的外部导入附件、切换或新建对话时只清理尚未发送的应用空间副本，绝不删除引用来的原文件；已发送文件只属于导入它的对话，其他对话无法读取，删除对话时清理对应导入文件及外部导入的应用空间副本。

## 工具

| 工具 | 作用 | 审批 |
| --- | --- | --- |
| `search_programs` | 按关键词、学位类型、学习方式、学校、408 条件检索项目 | 否 |
| `get_program` | 读取项目详情：方向、科目、复试线、录取统计、收藏与备注 | 否 |
| `list_schools` | 浏览数据库已收录院校和每校项目数 | 否 |
| `get_school` | 读取院校概况和按院系分组的项目 | 否 |
| `list_saved` | 读取收藏清单 | 否 |
| `set_favorite` | 收藏的增删 | 否 |
| `set_note` | 写入或清空项目备注（最多 500 字） | 否 |
| `search_web` | 联网搜索关键词（支持 `site`、`filetype`），返回标题/链接/摘要 | 否 |
| `fetch_web_page` | 联网读取 https 网页，返回正文预览与页面链接 | 否 |
| `download_source_file` | 下载 PDF/Word/Excel 原件并按 `<学校名>/<分类>/` 归档到原始资料库 | 否 |
| `save_school_profile` | 申请写入数据库 `SchoolProfile` 校情与校徽（`logo`）字段，可改 JSON | 是（`school`） |
| `delete_school_profile` | 申请删除指定学校的 `SchoolProfile` 校情记录（不删招生项目） | 是（`school`） |
| `prepare_program` | 校验并申请新增 / 补充招生项目，对话内查看、手动批改 JSON 后确认写入 | 是（`catalog`） |
| `delete_program` | 申请按项目 ID 删除招生项目并同步清理检索索引 | 是（`catalog`） |
| `list_workspace_files` / `read_workspace_file` | 查看、读取或提取应用空间文件正文 | 否 |
| `write_workspace_file` / `delete_workspace_file` | 写入（自动归入 `temp/`）或删除应用空间文件 | 否 |
| `list_imported_files` / `read_imported_file` | 查看、分段读取本对话导入的文件（优先读应用空间） | 否 |

共 20 个工具。联网类工具（`search_web`、`fetch_web_page`、`download_source_file`）访问外部站点，其余工具只调用 `CatalogGateway`、`Library`、`Workspace`、`ChatDao` 和 `SchoolProfileDao`，不直接拼 SQL。修改类工具在 Main 线程更新 Compose 状态并写入本机偏好。

## 模型与密钥

- 模型列表不写死：进入「设置」页时用当前密钥和接口地址请求 `{baseUrl}/models`，展示接口返回的模型（`id` 与 `name`），并把最近一次结果缓存到 `ai.models`。
- 选择结果存 `ai.modelId`；未手动选择时，默认优先列表中含 `flash` 的模型，其次取第一项，首次发送前由 `resolveModelId` 从缓存或接口解析。
- 模型列表请求失败时保留上次缓存并提供重试，源码里不再定义具体模型 ID。
- 应用内用 Google ADK 的 `LlmAgent` + `InMemoryRunner` 运行；模型侧是 ADK 的 OpenAI 兼容客户端 `ChatCompletions`，`baseUrl` 指向 `https://api.deepseek.com`，请求以 `application/json` 发出。
- 工具用 ADK 的 `BaseTool` 手写声明（`FunctionDeclaration` + `Schema`），共 20 个；需要审批的工具由权限引擎计算后统一调用 `requestConfirmation`。
- 每次问答完成后，输入和回答会写入 `AgentHistory`；进程重启后第一次进入对话，会把这段历史回放进新建的 ADK 会话，因此重启后仍能接着聊。
- 单轮最多 24 次 LLM 调用（`RunConfig.maxLlmCalls`），工具顺序执行（`ToolExecutionMode.SEQUENTIAL`）。
- 密钥来源：`local.properties` 的 `deepseek.api.key` 写入 `BuildConfig.DEEPSEEK_API_KEY`，作为内置默认值；也可在底部「设置」页覆盖，与模型、接口地址一起保存在 `SharedPreferences`。
- 密钥只在本机；接口地址默认取 `BuildConfig.DEEPSEEK_BASE_URL`，可在「设置」页修改，留空时回退 `https://api.deepseek.com`。
- 401、402、429、超时和组件加载失败都会转换成中文提示，失败消息以错误样式保存在对话里，不会污染模型历史。

## 数据表

| 表 | 内容 |
| --- | --- |
| `Conversation` | 对话 ID、标题、创建与更新时间 |
| `ChatMessage` | 展示消息：角色、正文、时间、关联文件名、错误标记 |
| `ImportedFile` | 导入的 txt 正文，按对话隔离，并记录应用空间相对路径 `workspacePath` |
| `AgentHistory` | 回放给模型的 user / assistant 文本，按对话和顺序 |
| `SchoolProfile` | 数据库校情表（校名主键、地区、城市、主管部门、层次、双一流学科、标识码、`website`、`logo`、`updatedAt`），界面校情与校徽唯一来源 |

`Catalog` 当前版本为 11：`MIGRATION_8_9` 把旧 `planScope` 计划字段和混合口径的 `admitted` 转换为统考/含推免分离的新口径，并重建 `Offering` 等索引表；`MIGRATION_9_10` 新增 `SchoolProfile` 表（启动时把 `schools.json` 以 `INSERT OR IGNORE` 灌入种子）；`MIGRATION_10_11` 删除旧的 `Document` 网页原文表，保留对话消息、导入文件和结构化数据；历史迁移链继续保留，不使用破坏性重建。

## 已知限制

- 对话内容不参与应用内检索，也不支持导出。
- 智能体回复用 Markwon（`io.noties.markwon:core` + `ext-tables`，封装在 `MarkdownText.kt`）按 GFM 渲染标题、列表、粗体、表格、代码块和链接；表格随气泡宽度排版不裁切，链接在应用内打开。用户消息和错误消息保持纯文本。
- 聊天气泡不再固定 560dp：用户气泡右对齐（max 540dp），助手气泡左对齐并自适应宽度（max 760dp、内部 Markdown 撑满宽度以便表格展开），列表左右留 16dp，不画左右分界线。
- DeepSeek 没有内置搜索，Beacon 只能抓取用户提供或数据来源中已有的链接；不会自动发现任意学校的官网入口。
- 模型不能直接修改招生目录；必须走 `prepare_program` 审批卡片，原记录已变化时提交会失败并要求重新生成。
- 工具历史（调用了哪个工具、参数是什么）只用于当轮，不在重启后重放；未完成的审批在进程重启后丢失。
- 未接入流式输出，回复在整轮完成后一次性出现。
