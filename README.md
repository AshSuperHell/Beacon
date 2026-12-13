# Beacon

面向 Android 手机和平板的考研信息检索与分析应用。支持离线查询院校和专业、跨校对比、录取统计、收藏与备注。用户手动点击更新后，应用从相应官网获取数据并保存在设备上。

## 构建调试版

使用 JDK 21 和 Android SDK 36。在同一父目录下准备 Beacon 与 [Mochi Compose](https://github.com/feice11/mochi-compose) 两个仓库。Gradle 从同级的 `mochi-compose` 目录读取版本目录、组件源码和图标。

在新工作目录中执行以下 PowerShell 命令。

```powershell
git clone git@github.com:AshSuperHell/Beacon.git
git clone https://github.com/feice11/mochi-compose.git
git -C mochi-compose checkout 733c57d71b5fd73befd6783664ee5dc4cf4185b2
Set-Location Beacon
.\gradlew.bat :app:assembleDebug
```

请通过 `ANDROID_HOME` 或本地 `local.properties` 指定 Android SDK 路径。构建结果位于 `app/build/outputs/apk/debug/app-debug.apk`。

应用内置数据位于 `app/src/main/assets`。`tools` 目录中的 Python 脚本用于整理内置数据，运行应用时无需电脑或 Python。
