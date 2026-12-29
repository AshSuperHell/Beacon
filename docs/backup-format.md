# Beacon 数据包格式与同步规范

> 状态：设计稿，尚未实现。实现前先按本文确认字段和合并规则。

本文定义 Beacon 的 `.zip` 数据包，用于整机备份、按学校分享、导入别人的数据包，以及后续 WebDAV / 网盘同步。

## 目标

- 一个 `.zip` 同时服务导出、导入预览、单校分享和云端同步。
- 包是开放、可读的 JSON，不依赖 Android 私有格式，可以手工查看和比对。
- 清单带格式版本、数据表接口版本、软件版本和文件校验，旧版本应用能拒绝或迁移。
- 敏感信息不随包泄漏：默认不导出 API 密钥、对话内容、应用空间文件。
- 为增量同步预留记录级更新时间与删除标记。

## 不做什么

- v1 不做增量二进制补丁，同步以整包快照为传输单位。
- 不把 API 密钥以明文写进清单。
- 不把 `Entry` 的索引字段（`Institution/Major/Offering/StudyTrack`）导出；导入后统一走 `Catalog.store` 重建索引。
- 不在数据包中保存应用私有展示状态（例如当前选中的标签页）。

## 包命名

```text
beacon-<mode>-yyyyMMdd-HHmmss.zip
```

`mode`：`full`（整机备份）、`schools`（按学校分享）、`user`（仅用户数据）、`sync`（同步快照）。

## 目录结构

```text
beacon-full-20261229-2130.zip
├── manifest.json
└── data/
    ├── schools/
    │   ├── 4131010248/
    │   │   ├── school.json
    │   │   ├── programs.json
    │   │   ├── documents.json
    │   │   └── tombstones.json        # 可选，删除记录
    │   └── 4132010293/
    │       └── ...
    └── user/                           # 可选，分享包默认不带
        ├── preferences.json
        ├── conversations.json          # 可选
        └── workspace/                  # 可选
            └── <相对路径文件>
```

### 学校目录 key

- 优先使用 `school.json` 里的学校标识码 `identifier`（例如 `4131010248`）作为目录名。
- 没有标识码时用 `s-` 加学校名称 UTF-8 的 SHA-256 前 12 位，例如 `s-7f12a0c9d8e1`。
- 同一学校只允许一个目录；导入时以目录内 `school.json` 的 `name` 和项目 ID 前缀匹配现有学校。

## manifest.json

```json
{
  "format": "beacon-backup",
  "format_version": 1,
  "schema_version": 8,
  "app_version": "0.8.0",
  "min_app_version": "0.8.0",
  "package_id": "8f0f1a3e-2c6b-4d65-9d0f-8f6a1b2c3d4e",
  "space_id": "",
  "revision": 1,
  "mode": "full",
  "created_at": "2026-12-29T21:30:00+08:00",
  "device": {
    "device_id": "2f4a1c9e-0b6f-4c2f-9e31-5a7d8c9b0e11",
    "name": "tablet"
  },
  "scope": {
    "schools": ["4131010248", "4132010293"],
    "include_user": true,
    "include_conversations": false,
    "include_workspace": false
  },
  "api": {
    "schema": {
      "school": 1,
      "program": 1,
      "document": 1,
      "user": 1
    },
    "ai": {
      "provider": "deepseek",
      "base_url": "https://api.deepseek.com",
      "model": "deepseek-flash"
    }
  },
  "counts": {
    "schools": 2,
    "programs": 191,
    "documents": 0,
    "tombstones": 0
  },
  "files": [
    {
      "path": "data/schools/4131010248/school.json",
      "bytes": 512,
      "sha256": "<64 hex>"
    }
  ]
}
```

### 字段说明

| 字段 | 说明 |
| --- | --- |
| `format` | 固定为 `beacon-backup` |
| `format_version` | 包结构主版本；主版本高于应用支持范围直接拒绝 |
| `schema_version` | 导出时的 Room 数据库版本；用于导入前判断迁移路径 |
| `app_version` / `min_app_version` | 生成包的应用版本与最低可读取版本 |
| `package_id` | 单个包的唯一 ID，导入去重与同步日志使用 |
| `space_id` | 同步空间 ID，非同步包为空 |
| `revision` | 同步空间内的递增版本号，普通导出为 1 |
| `mode` | `full` / `schools` / `user` / `sync` |
| `created_at` | ISO-8601 带时区时间 |
| `device` | 生成设备的本地随机 ID 与设备名，用于同步冲突定位 |
| `scope.schools` | 本包包含的学校目录 key 列表 |
| `scope.include_*` | 是否包含用户数据、对话、应用空间文件 |
| `api.schema` | 数据接口版本：学校 / 招生项目 / 网页原文 / 用户偏好各自的结构版本 |
| `api.ai` | AI 接口配置：服务商、接口地址、模型名；**不包含 API 密钥** |
| `counts` | 各类记录数量，用于导入预览快速核对 |
| `files` | `data/` 下所有文件的相对路径、字节数、SHA-256；manifest 自己不列入 |

### 密钥与隐私

- `api.ai` 默认只含 `provider`、`base_url`、`model`，绝不写 `api_key`。
- 若以后支持连密钥迁移，新增单独的 `secrets.enc` 加密区，用用户口令派生密钥加密，需用户显式开启，不作为普通字段放进 manifest。
- `user/preferences.json` 默认随整机备份导出；分享包默认 `include_user = false`。
- 对话内容、应用空间文件默认不导出；开启时 `include_conversations` / `include_workspace` 置为 `true`，并在导入预览里单独列出。

## 学校数据文件

### school.json

对应 `School` 的校情字段，缺省字段可省略：

```json
{
  "name": "上海交通大学",
  "area": "上海",
  "city": "上海市",
  "owner": "教育部",
  "tier": "985",
  "subjects": "数学、物理学、...",
  "identifier": "4131010248",
  "updated_at": 1790000000000
}
```

### programs.json

该校所有年份的招生项目数组，元素直接使用当前 `Entry.json` 对应的 `Program` JSON 结构（含 `year`、`dept`、`college`、`code`、`name`、`degree`、`mode`、`plan`、`planScope`、`tracks`、`lines`、`catalogUrl`、`planUrl`、`admissions`）：

```json
{
  "updated_at": 1790000000000,
  "programs": [
    {
      "school": "上海交通大学",
      "area": "上海",
      "year": 2027,
      "dept": "030",
      "college": "电子信息与电气工程学院",
      "code": "085400",
      "name": "电子信息",
      "degree": "专硕",
      "mode": "全日制",
      "plan": 208,
      "planScope": "统考计划",
      "tracks": [],
      "lines": [],
      "catalogUrl": "https://...",
      "planUrl": "https://...",
      "admissions": []
    }
  ]
}
```

- 项目 ID 仍按 `年份|学校|院系|代码|学习方式` 计算，导入不改格式。
- 历史录取数据随项目放在 `admissions` 中，不单独拆文件；避免同一学校跨文件引用。

### documents.json

该校保存的网页原文数组，对应 `Document` 表：

```json
{
  "documents": [
    {
      "url": "https://...",
      "title": "页面标题",
      "text": "正文",
      "school": "上海交通大学",
      "category": "招生公告",
      "date": "2026-03-01",
      "fetched_at": 1790000000000,
      "updated_at": 1790000000000
    }
  ]
}
```

单篇正文较大的包，可以把 `text` 拆到 `documents/<url_hash>.txt`，`documents.json` 只保留索引和 `text_file` 字段；是否拆分由导出大小决定，两种形式导入器都要支持。

### tombstones.json

同步与覆盖导入需要的删除标记（v1 可空数组）：

```json
{
  "items": [
    { "type": "program", "id": "2026|上海交通大学|030|085400|全日制", "deleted_at": 1790000000000 },
    { "type": "document", "id": "https://...", "deleted_at": 1790000000000 }
  ]
}
```

## 用户数据文件（可选）

### user/preferences.json

```json
{
  "updated_at": 1790000000000,
  "favorites": { "items": ["2027|..."], "updated_at": {} },
  "compared": { "items": ["2027|..."], "updated_at": {} },
  "followed": { "items": ["上海交通大学"], "updated_at": {} },
  "goals": { "2027": "380" },
  "notes": {
    "2027|...": { "text": "目标院校", "updated_at": 1790000000000 }
  },
  "appearance": {
    "theme_mode": "system",
    "accent": "blue",
    "glass": true
  }
}
```

- 主题等界面偏好默认只在本机生效；导入时需用户勾选“同时导入外观设置”。
- AI 模型选择可以随 `user/preferences.json` 导出，接口地址不覆盖本机已有值，除非用户确认。

### user/conversations.json 与 user/workspace/

- 仅在 `include_conversations` / `include_workspace` 为 `true` 时出现。
- `conversations.json` 保存 `Conversation`、`ChatMessage`、`AgentHistory` 和 `ImportedFile` 元数据；导入的文件正文引用 `workspace/<workspacePath>`，缺失文件时只恢复消息并标记附件缺失。
- `workspace/` 下的路径必须与 `ImportedFile.workspacePath` 一致，沿用相对路径规范，不允许 `..` 或绝对路径。

## 导出规则

1. 导出前生成快照：从 Room 读取 `Entry`、`Document`、校情数据和用户偏好，按学校分组；不直接用文件拷贝数据库。
2. `full`：全部有项目的学校 + 校情 + 用户偏好；对话和应用空间默认不选，由界面勾选。
3. `schools`：只导出选中的学校目录，不带 `user/` 和 `api.ai`。
4. `user`：只导出 `user/` 与可选的 AI 接口非密钥配置。
5. 导出时对每个 `data/` 文件计算 SHA-256 和字节数写入 `manifest.files`，最后写入 `manifest.json`。
6. 导出过程在后台线程流式写 zip，失败时删除临时文件，不产生半个数据包。

## 导入规则

### 校验

- 拒绝非 zip、加密 zip、绝对路径、`..` 路径、符号链接或重名条目。
- 限制总解压大小、条目数量和单文件大小（阈值实现时定，例如 200MB / 2000 项 / 50MB）。
- `manifest.format` 必须为 `beacon-backup`；`format_version` 主版本高于支持版本时拒绝，低于时走迁移函数。
- `schema_version` 高于当前应用数据库版本时提示先升级应用；低于时按已有迁移链升级到当前版本后再写入。
- 校验 `files` 中每个文件的路径、大小和 SHA-256；任一不符则中止导入并指出具体文件。
- 所有 JSON 按结构校验，未知字段忽略并记录，缺失必填字段报错；不因单个坏学校文件写入半截数据。

### 预览

导入前展示：

- 包的来源信息：软件版本、生成时间、模式、文件大小、是否来自同步空间。
- 新增 / 更新 / 未变化 / 冲突统计，按学校列出项目和文档数量。
- 是否包含用户偏好、对话、应用空间、AI 接口配置，以及覆盖本机设置的提示。
- 用户可按学校勾选导入项；`user/` 单独勾选。

### 合并与冲突

v1 默认 `merge`（合并）：

- 学校基本信息：只补本机空字段，不覆盖已有值；用户显式选择覆盖时按包的 `updated_at` 更新。
- 招生项目：按项目 ID upsert；双方都有且内容不同时，比较 `updated_at`；缺少更新时间或时间相同则保留本机，并在结果报告中列为冲突。`tombstones` 中 `deleted_at` 新于本机记录更新时间时删除本机记录。
- 网页原文：按 URL upsert，正文以更新时间较新者为准。
- 收藏 / 关注 / 对比：并集合并；备注按 `updated_at` 新者覆盖，相同时间且内容不同时保留本机并报告冲突。
- 导入的 `Entry` 全部写入后统一调用索引重建，不直接写索引表。
- `replace`（替换）只用于用户明确勾选“用此包覆盖所选学校/全部用户数据”，二次确认后同事务执行；失败整体回滚。
- 导入结果给出报告：写入数量、跳过数量、冲突项和未识别字段。

### 数据库前置改动（实现时）

- 给需要同步的表增加 `updated_at` 和时间戳来源 `device_id`，删除改为写 tombstone 或 `deleted_at`（具体表结构迁移另定）。
- 本机保存同步状态：`space_id`、`last_revision`、`last_package_id`、`last_synced_at`。
- `Entry` 仍为唯一事实来源，导出和导入都围绕它。

## WebDAV / 网盘同步预留

### 远端目录

```text
Beacon/<space_id>/
├── head.json
└── snapshots/
    ├── 1.zip
    ├── 2.zip
    └── 3.zip
```

`head.json`：

```json
{
  "space_id": "uuid",
  "revision": 3,
  "package": "snapshots/3.zip",
  "package_id": "uuid",
  "sha256": "<zip 文件 sha256>",
  "size": 1234567,
  "created_at": "2026-12-29T21:30:00+08:00",
  "device_id": "uuid"
}
```

### 同步流程

1. 用户配置 WebDAV 地址、账号和应用目录；凭据只保存在本机（Android Keystore 加密），不上传也不进 zip。
2. 读取远端 `head.json`，与本机 `last_revision` 比较：
   - 本机 == 远端且没有本地修改：无事发生。
   - 远端较新且本机没改：下载并合并导入。
   - 本机较新且远端没变：导出 `sync` 包上传为 `revision + 1`，再用 `If-Match`/ETag 更新 `head.json`。
   - 两边都改：下载远端包与本地做记录级合并，可保留本地后生成新快照上传；无法自动合并的项进入冲突列表由用户处理。
3. 每次更新 `head.json` 必须带条件请求（ETag / If-Match），失败说明其他设备抢先写入，回到合并流程。
4. 可以只保留最近 N 个快照，清理旧快照前保证至少一个可恢复版本。

## 版本演进

- 新增可选字段不升 `format_version`，导入器忽略未知字段。
- 改变字段含义、删除字段或调整合并规则时升主版本，旧包由旧迁移器读取。
- 数据库结构变化时同步更新 `schema_version`、迁移链和本文档的 `api.schema` 表版本。
- 该规范落地时，导出/导入实现放在独立模块中并复用 `CatalogGateway` 的校验流程，不绕过现有解析校验。

## 实现顺序建议

1. 数据库补充 `updated_at` / tombstone 与同步状态字段。
2. 导出打包、manifest 生成和校验和。
3. 导入校验、预览页与合并事务。
4. 「我的 → 数据管理」增加导出/导入入口并处理系统文件选择器。
5. 最后再接 WebDAV / 网盘适配层。
