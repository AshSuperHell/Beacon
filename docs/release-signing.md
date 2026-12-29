# Release 打包签名密钥

发布版 APK 使用本地生成的 release 签名密钥，密钥和口令不进入 Git。

## 文件位置

| 文件 | 位置 | 是否入库 |
| --- | --- | --- |
| Keystore | `keystore/beacon-release.jks` | 否，已加入 `.gitignore` |
| 打包配置 | `keystore.properties` | 否，已加入 `.gitignore` |
| 本地明文说明 | `keystore/密钥说明.txt` | 否，仅保存在开发机 |

`keystore.properties` 格式：

```properties
storeFile=keystore/beacon-release.jks
storePassword=<存储口令>
keyAlias=beacon
keyPassword=<密钥口令>
```

`app/build.gradle.kts` 读取根目录的 `keystore.properties` 生成 `signingConfigs.release`，并绑定到 `release` buildType；文件不存在时 release 不配置签名，debug 构建不受影响。

## 密钥信息

| 项目 | 值 |
| --- | --- |
| Keystore 类型 | PKCS12 |
| 密钥算法 | RSA 4096 |
| 别名 | `beacon` |
| 证书主题 | `CN=Beacon, OU=Beacon, O=Beacon, L=Shanghai, ST=Shanghai, C=CN` |
| 有效期 | 36500 天（100 年，至 2126-12-05，永久生效） |
| 生成日期 | 2026-12-29 |
| 证书 SHA-256 | `15:30:D8:81:80:29:76:9E:54:72:A6:F6:77:27:BD:E9:15:8E:75:03:B9:F0:4B:20:6E:12:05:73:D2:D9:FE:B0` |
| 证书 SHA-1 | `11:36:26:B0:88:E3:F2:39:34:46:1A:AB:46:5D:18:F1:1A:96:FA:45` |

口令不写入本文件，见本机 `keystore.properties` 和 `keystore/密钥说明.txt`。

## 构建与验证

```powershell
$env:JAVA_HOME='C:\Users\ling\.jdks\temurin-21'
.\gradlew.bat :app:assembleRelease
```

输出：`app/build/outputs/apk/release/app-release.apk`。

验证签名：

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\37.0.0\apksigner.bat" verify --verbose --print-certs app\build\outputs\apk\release\app-release.apk
```

## 重新生成

删除旧的 `keystore/beacon-release.jks` 和 `keystore.properties` 后执行：

```powershell
& 'C:\Users\ling\.jdks\temurin-21\bin\keytool.exe' -genkeypair -v `
  -keystore keystore\beacon-release.jks -alias beacon `
  -keyalg RSA -keysize 4096 -validity 36500 -storetype PKCS12 `
  -storepass <口令> -keypass <口令> `
  -dname "CN=Beacon, OU=Beacon, O=Beacon, L=Shanghai, ST=Shanghai, C=CN"
```

重新生成后必须更新 `keystore.properties`、`keystore/密钥说明.txt` 和本文的证书指纹；旧签名对应的已安装版本无法直接覆盖升级。

## 注意

- Keystore 和口令要离线备份，丢失后无法升级已发布的 release 安装包。
- 不要把 keystore、`keystore.properties` 或说明文件提交到 Git。
- `local.properties` 中的 `deepseek.api.key` 会通过 `BuildConfig` 内置到安装包作为默认密钥；不希望发布包内置密钥时，在构建发布包前清空该字段。
