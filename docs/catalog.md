# Beacon 专业库与数据补充接口

适用于 0.8.0，Room 数据库版本 8。检索、切换院校和查看详情只读取本机数据。应用不包含固定学校爬虫；数据入口只有内置数据包、JSON 文件导入和 Beacon 联网抓取。对话与资料库说明见 [chat.md](chat.md)。

## 数据关系

| 表 | 唯一标识 | 内容 |
| --- | --- | --- |
| Institution | 学校全名 | 由已有招生项目的学校生成，保存地区和简称 |
| Major | 专业代码、学位类型 | 普通六位数字代码可跨校聚合。含字母的代码额外按学校区分 |
| Offering | 年份、学校、院系代码、专业代码、学习方式 | 某校具体招生项目，关联 Major 和 Institution，保留本校专业名、计划口径、来源链接和索引时间 |
| StudyTrack | 项目 ID、方向顺序 | 研究方向、考试科目及是否考 408 |
| Entry | 项目 ID | 完整 JSON，保留复试线和录取统计等历史字段 |
| Document | 网页 URL | 资料库保存的网页原文：标题、正文、学校、分类、日期、抓取时间 |

学校与专业通过 Offering 多对多关联。项目 ID 沿用旧版的竖线分隔格式，收藏和对比仍指向具体项目。院系代码和专业代码都用字符串，以保留前导零。索引时间仅表示本地写入时间。界面院校列表、专业列表和资料统计全部来自数据库实际数据；`schools.json` 只用于给已收录学校补充校情，不直接充当列表。

从版本 2 升级时先建表，启动时再补齐缺少索引的历史项目。内置目录、文件导入、Beacon 审批通过后的写入都走 `Catalog.store`，在同一事务中维护原记录和索引。内置目录只补缺项。文件导入按 ID 写入完整记录，覆盖同 ID 的旧记录。取消固定学校抓取器与独立批改表后，现有内置数据和用户导入数据保持不动。

## 应用内查询

```kotlin
val gateway = db.gateway
val query = gateway.search(
    ProgramFilter(text = "085400", degree = "专硕", mode = "全日制")
)
```

返回 `Flow<List<OfferingRef>>`。用 `majorId` 精确限定同一专业，按 `school` 去重得到可切换学校，再按院系、学习方式和年份定位项目。关键词与 408 条件必须在同一研究方向上满足。SQL 使用绑定参数。专业页按数据覆盖情况进一步筛选，再按专业分组。

`gateway.read(id)` 读取 Entry 对应的项目。界面另外合并的内置统计资料不一定包含在返回值中。

## 资料原文与来源展示

- 联网抓取的网页由 `WebFetch.kt` 抓取，写入 `Document` 表；只允许 https，最多 3 次请求，单页上限 2MB。
- `SourceSheetHost` 统一处理招生目录、招生计划、复试线、录取统计等来源链接：有 `Document` 原文就展示原文，否则按 `catalogUrl` / `planUrl` / 复试线 / 录取统计 URL 反查本地项目并直接展示结构化数据；没有对应数据时提供「让 Beacon 联网获取」入口。
- 不再使用系统浏览器或外部网页跳转。
- 应用空间 `filesDir/workspace` 独立维护 AI 中间文件和导入文件；只接受规范化相对路径，`Workspace` 负责路径越界检查、2MB 添加上限和 512KB 文本写入上限。

## Beacon 工具审批与写入流程

Beacon 通过 ADK `ToolContext.requestConfirmation` 在执行敏感工具前弹出对话内审批卡片。`prepare_program` 的流程：

1. 模型调用 `prepare_program(program_id, fields)`。工具先调用 `prepare(id, fields)` 校验并生成审批预览，不写库。
2. 审批卡片在对话内显示原记录、拟写入摘要、来源链接和可编辑的 Program JSON；用户可先查看应用内来源原文，再手动修改 JSON。
3. 用户点击「批准写入」前，应用调用 `revalidate(original, id, editedJson)` 重新校验项目 ID、字段和来源链接，随后通过 ADK `ToolConfirmation` 把确认结果与编辑后的 payload 返回同一 session。
4. 工具在 `executeApproved` 中再次 `revalidate` 并调用 `commitReviewed(draft)` 写入数据库；若原记录已变化，提交失败并返回错误给模型。

`fetch_web_page`、`set_favorite`、`set_compare`、`set_note` 同样在首轮调用时暂停等待审批，用户拒绝则工具返回拒绝状态，不产生任何本地写入或网络请求。

实现见 [ProgramIndex.kt](../app/src/main/java/cn/beacon/ProgramIndex.kt)、[CatalogGateway.kt](../app/src/main/java/cn/beacon/CatalogGateway.kt)、[Catalog.kt](../app/src/main/java/cn/beacon/Catalog.kt)、[WebFetch.kt](../app/src/main/java/cn/beacon/WebFetch.kt)、[SourceSheet.kt](../app/src/main/java/cn/beacon/SourceSheet.kt)、[BeaconAgent.kt](../app/src/main/java/cn/beacon/BeaconAgent.kt) 和 [BeaconChat.kt](../app/src/main/java/cn/beacon/BeaconChat.kt)。

## 数据总览

「我的 → 数据总览」由 `Overview.kt` 按学校展示数据收录完备程度，数据完全来自当前数据库，补充项目或历史录取后自动重算：

- 基本信息完备度：按所在地区、主管部门、院校层次、学校标识码，以及双一流院校的双一流学科是否填写计算。
- 年度收录完备度：年份取该校招生目录、复试线、录取统计出现过的年份；每年完备度 = 招生目录 35% + 复试线 20% + 录取统计 25% + 录取明细 20%。没有当年招生目录时，用该校全部项目作为录取数据的分母；录取明细指分数、分数段（bands）、公示统计、复试规则、报录人数等字段。
- 数据丰富指数（0-10）= 基本信息 15% + 年度完备度均值 55% + 四类数据（目录/复试线/录取统计/明细）覆盖比例 30%，换算为 10 分制。

实现见 [Overview.kt](../app/src/main/java/cn/beacon/Overview.kt)。
