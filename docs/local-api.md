# Beacon 本地控制接口（REST / MCP）

应用内置一个仅监听回环地址 `127.0.0.1` 的本地 HTTP 服务（`LocalApiServer.kt`，纯 Kotlin `ServerSocket` 实现，无第三方依赖），用于通过 `adb` 从电脑或其他外部工具直接操作应用：查询数据库、校验与导入招生目录、读写应用空间源文件，以及远程触发智能体对话和处理审批卡片。

## 开启与连接

- 开关位置：「设置 → 本地控制接口（MCP / ADB）」。debug 包默认开启，release 包默认关闭。
- 端口：固定 `17890`，只绑定 `127.0.0.1`，局域网内其他设备无法直接访问。
- 电脑转发端口：

  ```powershell
  adb forward tcp:17890 tcp:17890
  ```

- 鉴权：除 `GET /api/health`（只返回 `{ok:true}`）外，所有请求都必须携带令牌：

  ```http
  Authorization: Bearer <令牌>
  ```

  或 `X-Beacon-Token: <令牌>`。令牌在「设置 → 本地控制接口」查看、复制或重置，保存在 `SharedPreferences` 的 `choices.xml` 的 `api.token` 中；debug 包可通过 `adb shell run-as cn.beacon.study cat shared_prefs/choices.xml` 自动读取。
- 若 App 进程被杀死或令牌被重置，外部请求会失败或返回 401，需要重新启动应用或读取新令牌。未开启 CORS 响应头，浏览器跨源网页无法读取数据。

## MCP 接口

MCP 端点为 `http://127.0.0.1:17890/mcp`，采用 Streamable HTTP 的**无状态 JSON 响应模式**：

- 请求方式：`POST /mcp`，请求头 `Content-Type: application/json` 与 `Authorization: Bearer <令牌>`。
- 支持方法：`initialize`、`ping`、`tools/list`、`tools/call`，以及 `notifications/*`（返回 HTTP 202 空体）。支持单对象与批量数组请求。
- 不支持 SSE 长流订阅，`GET /mcp` 返回 405。
- `tools/call` 的返回包含 `content` 文本块；结构化结果为 JSON 对象时同时附带 `structuredContent`。校验或执行失败返回 `isError: true`，正文为错误 JSON 文本。

MCP 客户端配置示例（先把 `adb forward` 跑通，再填入实际令牌）：

```json
{
  "mcpServers": {
    "beacon-android": {
      "url": "http://127.0.0.1:17890/mcp",
      "headers": {
        "Authorization": "Bearer <令牌>"
      }
    }
  }
}
```

## REST 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/health` | 健康检查，不需要令牌 |
| GET | `/api/status` | 数据库条目数、学校数、`agentRunning`、待审批卡片摘要 |
| GET | `/api/schools` | 数据库实际收录的学校与项目数 |
| GET | `/api/programs` | 按 `school`、`query`、`code`、`year`、`limit`、`full` 检索项目 |
| GET | `/api/program?id=` | 按完整项目 ID 返回单条存储的 Program JSON |
| POST | `/api/catalog/validate` | 干跑校验：传 Program 数组（或 `{items:[...]}` / `{json:"..."}`），或 `{program_id, fields}` 校验补丁；不写入任何数据，逐条返回具体字段错误与已存在 ID |
| POST | `/api/catalog/import` | 原子导入：全部条目通过校验才写库并维护 `Institution/Major/Offering/StudyTrack` 索引；任一项失败返回 400 与全部错误明细，不写半包；支持 `insertOnly` 只补缺 |
| POST | `/api/catalog/patch` | `{program_id, fields, commit}` 补丁：`commit:false`（默认）返回合并后预览 JSON；`commit:true` 直接写库 |
| DELETE | `/api/program?id=` | 按项目 ID 删除一条招生项目并同步清理检索索引（MCP 工具 `delete_program`） |
| POST | `/api/school/profile` | 新增/更新 `SchoolProfile` 校情记录（字段：`school` 必填，其余 `area`/`city`/`owner`/`tier`/`subjects`/`identifier`/`website`/`logo` 未传时保留原值；MCP 工具 `save_school_profile`） |
| DELETE | `/api/school/profile?school=` | 删除指定学校的 `SchoolProfile` 校情记录，不删除招生项目（MCP 工具 `delete_school_profile`） |
| GET | `/api/workspace` | 列出应用空间文件 |
| GET / POST / DELETE | `/api/workspace/file` | 读取、写入或删除应用空间文件（`path`、`content`） |
| GET | `/api/chat/conversations` | 对话列表 |
| GET | `/api/chat/messages?id=` | 对话消息快照与当前待审批卡片 |
| GET | `/api/chat/pending` | 当前待审批卡片（含 `editableJson` 与权限明细） |
| POST | `/api/chat/send` | `{text, conversationId?, waitSeconds?}` 发送智能体提问；`waitSeconds>0` 时等待完成、超时或遇到审批卡再返回 |
| POST | `/api/chat/cancel` | 中止当前智能体任务 |
| POST | `/api/chat/approval` | `{approved: true/false, json?: "..."}` 远程批准（可传修改后的 JSON）或拒绝审批卡 |

请求体上限 16MB；JSON 写入沿用 `CatalogGateway` 与 `Catalog.store` 的校验规则（https 链接、`plan`/`totalPlan`/`recommendedPlan` 口径分离且至少一项非空、`admitted` 只含统考录取、`tracks` 非空、`year+label` 复试线不重复等）。`patch` 只合并传入字段并保留其余历史字段，不支持传 `planScope`。

## 外部导入招生数据的最短路径（不消耗模型额度）

外部脚本自行在电脑端抓网页、解析出 Program JSON 数组，然后：

1. `validate` 检查每一行的字段错误与重复 ID。
2. 按提示修正或补查。
3. `import` 一次性事务写入本地数据库，界面列表立即响应 Room Flow 刷新。

如果只有少量字段需要修改（例如补充某个项目的复试线或计划数），用 `patch` 先预览再 `--commit` 写库，比构造完整 Program JSON 更安全。

## 命令行工具 tools/beacon_api.py

仓库自带纯 Python 标准库脚本，自动执行 `adb forward` 并从 debug 包 `run-as` 读取 `api.token`：

```powershell
python tools/beacon_api.py status
python tools/beacon_api.py tools
python tools/beacon_api.py validate catalog.json
python tools/beacon_api.py import catalog.json
python tools/beacon_api.py import catalog.json --insert-only
python tools/beacon_api.py patch "2026|学校|001|085400|全日制" fields.json
python tools/beacon_api.py patch "2026|学校|001|085400|全日制" fields.json --commit
python tools/beacon_api.py chat "查一下本机收录了多少所学校" --wait 60
python tools/beacon_api.py approve
python tools/beacon_api.py mcp search_programs --args '{"school":"清华","limit":5}'
```

`chat` 命令遇到审批卡片暂停等待时以退出码 `3` 结束并输出审批内容，外部可用 `approve` 或 `approve --reject` 处理后继续用 `chat` 跟进；非 debug 包需手动在「设置」复制令牌并通过 `--token` 或环境变量 `BEACON_TOKEN` 提供。
