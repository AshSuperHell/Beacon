# Beacon

面向 Android 手机和平板的考研信息检索与分析应用。离线查询院校和专业、录取统计、收藏与备注；也可以让 Beacon 联网抓取官网公告和招生页面，把原文保存到本机资料库。

0.8.0 起底部导航为左侧「院校、专业、我的、设置」四项，右侧单独放一个液态玻璃 Beacon 按钮。点击 Beacon 进入独立全屏页面，底部导航隐藏，左上角有返回按钮，输入框悬浮在底部并使用液态玻璃材质。Beacon 基于 [Google ADK](https://github.com/google/adk-kotlin)，通过 OpenAI 兼容客户端接入 DeepSeek，可以查询本机数据、联网获取页面、整理导入的 txt、申请改写招生目录，并修改收藏和备注；联网、写入和修改类工具执行前会在对话内弹出审批卡片，可查看详情、手动批改 JSON 后批准或拒绝。「我的 → 应用空间」用于查看、添加和删除 AI 中间文件与导入文件。实现说明见 [docs/chat.md](docs/chat.md)。

应用不包含固定学校的爬虫、官网抓取接口或内置学校招生数据包。院校、专业和资料列表只根据本机数据库实际收录的内容生成；已有本地数据跨版本迁移保留，新增数据通过 JSON 导入或 Beacon 联网获取（写入数据库需对话内审批）。

## 配置 DeepSeek 密钥

应用默认从 `local.properties` 读取密钥并写入 `BuildConfig`：

```properties
deepseek.api.key=sk-...
deepseek.base.url=https://api.deepseek.com
```

`local.properties` 已在 `.gitignore` 中。也可以在底部「设置」页里替换密钥、接口地址和模型（模型列表从接口的 `/models` 动态读取），并调整外观模式、主题色与液态玻璃开关，设置只保存在本机，无需重新构建。调试包会把内置密钥写进 `BuildConfig`，发布前请从 `local.properties` 移除密钥。

## 构建调试版

使用 JDK 21 和 Android SDK 37（Google ADK 的 Android 产物要求 `compileSdk 37`）。在同一父目录下准备 Beacon 与 [Mochi Compose](https://github.com/feice11/mochi-compose) 两个仓库。Gradle 从同级的 `mochi-compose` 目录读取版本目录、组件源码和图标。

在新工作目录中执行以下 PowerShell 命令。

```powershell
git clone git@github.com:AshSuperHell/Beacon.git
git clone https://github.com/feice11/mochi-compose.git
git -C mochi-compose checkout 733c57d71b5fd73befd6783664ee5dc4cf4185b2
Set-Location Beacon
.\gradlew.bat :app:assembleDebug
```

请通过 `ANDROID_HOME` 或本地 `local.properties` 指定 Android SDK 路径。调试构建结果位于 `app/build/outputs/apk/debug/app-debug.apk`。

发布签名密钥保存在本机 `keystore/beacon-release.jks`，口令与路径配置在 `keystore.properties`（均不纳入 Git）；执行 `.\gradlew.bat :app:assembleRelease` 会在 `app/build/outputs/apk/release/app-release.apk` 生成签名包。详见 [docs/release-signing.md](docs/release-signing.md)。

应用内置数据位于 `app/src/main/assets`。`tools` 目录中的 Python 脚本用于整理内置数据，运行应用时无需电脑或 Python。
