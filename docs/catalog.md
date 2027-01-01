# Beacon 专业库与数据补充接口

适用于 0.8.0，Room 数据库版本 11。检索、切换院校和查看详情只读取本机数据。应用不包含固定学校爬虫，也不打包固定学校招生 asset；数据入口只有 JSON 文件导入和 Beacon 联网抓取后经审批写入。对话与资料库说明见 [chat.md](chat.md)。

## 数据关系

| 表 | 唯一标识 | 内容 |
| --- | --- | --- |
| Institution | 学校全名 | 由已有招生项目的学校生成，保存地区和简称 |
| Major | 专业代码、学位类型 | 普通六位数字代码可跨校聚合。含字母的代码额外按学校区分 |
| Offering | 年份、学校、院系代码、专业代码、学习方式 | 某校具体招生项目，关联 Major 和 Institution，保存统考计划 `plan`（可空）、含推免总计划 `totalPlan`、推免人数 `recommendedPlan`、来源链接和索引时间 |
| StudyTrack | 项目 ID、方向顺序 | 研究方向、考试科目及是否考 408 |
| Entry | 项目 ID | 完整 JSON，保留复试线和录取统计等历史字段 |
| SchoolProfile | 学校全名 | 数据库校情表：地区、城市、主管部门、层次、双一流学科、学校标识码、官网 `website`、校徽 `logo`、更新时间 |

学校与专业通过 Offering 多对多关联。项目 ID 沿用旧版的竖线分隔格式，收藏和备注仍指向具体项目。院系代码和专业代码都用字符串，以保留前导零。界面所有呈现数据都来自数据库：院校列表是否出现由 `Entry` 中实际收录的项目学校决定，校徽、校名、城市、层次、学科、官网等字段一律读 `SchoolProfile` 表；`schools.json` 仅在启动时以 `INSERT OR IGNORE` 灌入 `SchoolProfile` 种子，后续校情与校徽更新通过 `save_school_profile` 审批写库。

文件导入与 Beacon 审批通过后的写入都走 `Catalog.store`，在同一事务中维护 `Entry` 和索引，按 ID 覆盖同 ID 旧记录。从 v8 升级到 v9 时，`MIGRATION_8_9` 保留全部 `Entry`、对话和导入文件：把原 `planScope == 统考计划` 映射为 `plan`，把 `专业拟招` / `院系拟招` 的旧计划数移入 `totalPlan`（`plan` 置空并在 `planNote` 注明口径），并把旧录取记录的 `admitted` 换算为不含推免的统考录取数（优先取原 `firstChoice`），随后按新列重建索引表并删除 `UpdateRecord`。

## Program JSON 字段口径

- 计划字段：`plan` 只填统考计划（未单独公布传 `null`），`totalPlan` 填含推免总计划，`recommendedPlan` 填推免人数；三者至少一项非空，且已知时 `plan <= totalPlan`、`recommendedPlan <= totalPlan`。`planEstimated: true` 表示 `plan` 由总计划减推免推算，`planNote`（≤200 字）说明口径或「院系共享」。`planScope` 已废弃，传入直接报错。
- 来源字段：`catalogUrl`、`planUrl` 必须是 `https` 链接；`code` 为 6 位字母或数字，`degree` 只能是 `专硕`/`学硕`，`mode` 只能是 `全日制`/`非全日制`，`tracks` 至少 1 条。
- 复试线 `lines`：元素含 `year`、`total`、`label`（`校线`/`院线`/`专业线`，默认 `校线`）、`papers`（单科线说明，可空）、`url`；同一项目内 `year + label` 不可重复。允许同年并存校线与院线/专业线，跨年比较只按同口径或按年份汇总。
- 录取 `admissions`：元素含 `year`、`scope`、`url`，可选 `applicants`、`interviewed`、`admitted`（只填统考录取、不含推免）、`recommended`、`pass`、`initialWeight`（初试权重百分比 0–100）、`format`、`rule`、`groups`、`sources`（`code` 为 5 位数字一志愿报考单位代码、`count` 为人数；只存按代码聚合的人数，禁止存姓名或准考证号，代码不可重复，按人数降序排列）、`scores`（`count,min,q1,median,q3,max,mean`，须满足 `min<=q1<=median<=q3<=max` 且 `count<=admitted`）、`bands`（10 分一档，`start` 为 10 的倍数，`selected` 录取数，`total` 进面人数且 `selected<=total`，按 `start` 升序）。同一项目 `year + scope` 不可重复。

## 专业详情展示

`Detail`（`Browse.kt`）顶部为 `ProgramHero`（统考计划主数字、总计划与推免、近年统考名额迷你折线、风险标签与来源），下方固定四个分段 Tab：

- 招生概览（`ProgramOverviewTab`）：分口径计划表（统考/含推免总计划/推免）、多年统考与推免堆叠柱、分层复试线多折线（校线作虚线参照）与年度分数线列表（含单科线）、院内各专业统考名额横条与官方来源入口。
- 录取分析（`ProgramAnalysis`）：核心为历年拟录取初试五数箱线图（标注中位数/均分/极值与样本量 n）、有完整进面分段时的分数段录取率柱图、统考竞争指标（报考/进面/统考录取/报录比/复试差额比/淘汰率/名额同比变化）、报录比趋势、初复试权重条与录取规则；不展示推免与统考混算指标，无对应数据的整块隐藏。
- 调剂统计（`ProgramTransferTab`，`TransferPanel.kt`）：读取 `scope` 含「调剂」的录取记录汇总专业级调剂信息；包含最新调剂人数与占统考比例、累计调剂人数、最新调剂均分、同届调剂与一志愿中位分差四张指标卡，一志愿与调剂录取构成堆叠柱及逐年人数/占比表、调剂分数箱线图与五数表、同届一志愿/调剂中位分对比以及各年口径与来源说明。页面上半部分另有「调剂生一志愿来源学校」卡：读取调剂记录的 `sources`，展示来源单位总数、985/211 来源占比、本校回流人数占比（按 `School.identifier` 后五位匹配）、来源层次条和来源高校排行（默认前 10 所，可原地展开全部），未识别的 5 位代码显示原代码。无 `scope` 含「调剂」的记录时显示空状态。占比分母为同年一志愿录取人数加调剂录取人数（缺同年一志愿记录时不计算），分数样本数与统计报表最终调剂录取人数分别标注、不混用。
- 考试科目（`ExamSubjectsTab`）：按研究方向切换，标注政治/外语/业务课槽位与「统考/自命题」标签、改考提示（按当前选中方向与往年同方向比对，如改考 408）、复试与同等学力加试说明、历年科目代码对比（高亮变动年份）。

录取 `admissions` 的 `scope` 约定：`全口径` 为原统考总口径，`一志愿` 与 `调剂` 分开统计；当两者人数同时来自学校年度统计报表时，满足 `一志愿.admitted + 调剂.admitted = 当年统考总录取`（不含推免），`url` 指向当年统计报表 PDF；若同口径另有公示名单分数分布，`scores` 记录剔除专项后的样本，`rule` 同时注明报表人数与名单样本口径。

## 应用内查询

```kotlin
val gateway = db.gateway
val query = gateway.search(
    ProgramFilter(text = "085400", degree = "专硕", mode = "全日制")
)
```

返回 `Flow<List<OfferingRef>>`。用 `majorId` 精确限定同一专业，按 `school` 去重得到可切换学校，再按院系、学习方式和年份定位项目。关键词与 408 条件必须在同一研究方向上满足。SQL 使用绑定参数。专业页按数据覆盖情况进一步筛选，再按专业分组。

`gateway.read(id)` 读取 Entry 对应的项目。界面另外合并的内置统计资料不一定包含在返回值中。

## 联网读取与源文件

- 联网抓取网页由 `WebFetch.kt` 完成：只允许 https，最多 3 次请求，单页上限 2MB；只供模型临时阅读提炼，不写数据库，应用已删除网页原文 `Document` 表和原文弹窗（`SourceSheet`）。
- 原始资料只认源文件：`download_source_file` 把官网 PDF/Word/Excel 原件下载到应用空间 `<学校名>/<分类>/` 归档。
- 应用空间 `filesDir/workspace` 即原始资料库：学校原始文件按 `<学校名>/<分类>/` 存放，AI 中间文件和导入副本放在 `temp/`；`Workspace` 负责路径越界检查、2MB 外部文件上限和 512KB 文本写入上限。
- 「我的 → 资料库」左侧切换「本地数据库」和「本地源文件」：前者检索 `SchoolProfile` 校情与 `Program` 招生项目并跳转详情；后者按学校文件夹检索源文件，支持右侧滑出预览与行内二次确认删除。

## Beacon 工具审批与写入流程

Beacon 通过 ADK `ToolContext.requestConfirmation` 在执行敏感工具前弹出对话内审批卡片。`prepare_program` 的流程：

1. 模型调用 `prepare_program(program_id, fields)`。工具先调用 `prepare(id, fields)` 校验并生成审批预览，不写库。`fields` 只接受白名单字段（含 `plan`、`totalPlan`、`recommendedPlan`、`planNote`、`planEstimated`），禁止 `planScope`；`lines` 按 `year+label` 合并、`admissions` 按 `year+scope` 合并（空数组不允许覆盖非空历史），其余字段直接覆盖后整体走 `program()` 校验。
2. 审批卡片在对话内显示原记录、拟写入摘要和可编辑的 Program JSON；用户可手动修改 JSON 后再批准。
3. 用户点击「批准写入」前，应用调用 `revalidate(original, id, editedJson)` 重新校验项目 ID、字段和来源链接，随后通过 ADK `ToolConfirmation` 把确认结果与编辑后的 payload 返回同一 session。
4. 工具在 `executeApproved` 中再次 `revalidate` 并调用 `commitReviewed(draft)` 写入数据库；若原记录已变化，提交失败并返回错误给模型。

当前规则下写/删数据库的四个工具会暂停等待审批：`prepare_program`（写招生目录）、`delete_program`（删招生项目，走 `deleteProgram` → `removeEntry` 同事务清理 `Entry` 外键级联、`StudyTrack`、`Offering` 及无引用的 `Major`/`Institution`）、`save_school_profile`（写院校校情）和 `delete_school_profile`（删校情记录，不删招生项目）；用户拒绝则工具返回拒绝状态，不产生本地写入。

「我的 → 数据管理」（`DataManagement.kt`）提供「招生项目 / 院校校情」两个标签的手动查、增、改、删：
- 招生项目编辑器支持表单与完整 JSON 两种模式，保存调用 `CatalogGateway.saveProgram(originalId, rawJson, expectedOriginal)`：完整走 `program()` 校验，若年份/学校/院系/代码/学习方式改变导致项目 ID 变化，会在同一事务内删除旧 ID 并写入新 ID；冲突或校验失败整体回滚。
- 院校校情编辑器直接编辑 `SchoolProfile` 字段，保存调用 `CatalogGateway.saveSchoolProfile`，与 `SaveSchoolProfile` AI 工具共用 `validateSchoolProfile` 校验。
- 手动删除在行内点垃圾桶后变为「确认删除 / 取消」，不弹对话框；手动写库后 Room Flow 自动刷新院校列表、详情和资料库。

实现见 [ProgramIndex.kt](../app/src/main/java/cn/beacon/ProgramIndex.kt)、[CatalogGateway.kt](../app/src/main/java/cn/beacon/CatalogGateway.kt)、[Catalog.kt](../app/src/main/java/cn/beacon/Catalog.kt)、[WebFetch.kt](../app/src/main/java/cn/beacon/WebFetch.kt)、[BeaconAgent.kt](../app/src/main/java/cn/beacon/BeaconAgent.kt) 和 [BeaconChat.kt](../app/src/main/java/cn/beacon/BeaconChat.kt)。

## 数据总览

「我的 → 数据总览」由 `Overview.kt` 按学校展示数据收录完备程度，数据完全来自当前数据库，补充项目或历史录取后自动重算：

- 基本信息完备度：按所在地区、主管部门、院校层次、学校标识码，以及双一流院校的双一流学科是否填写计算。
- 年度收录完备度：年份取该校招生目录、复试线、录取统计出现过的年份；每年完备度 = 招生目录 35% + 复试线 20% + 录取统计 25% + 录取明细 20%。没有当年招生目录时，用该校全部项目作为录取数据的分母；录取明细指分数、分数段（bands）、公示统计、复试规则、报录人数等字段。
- 数据丰富指数（0-10）= 基本信息 15% + 年度完备度均值 55% + 四类数据（目录/复试线/录取统计/明细）覆盖比例 30%，换算为 10 分制。

实现见 [Overview.kt](../app/src/main/java/cn/beacon/Overview.kt)。
