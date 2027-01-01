# NewBiL 构建与发布

[项目首页](./README.md) · [播放器来源与许可](./NATIVE-AUDIO.md) · [GitHub Actions](https://github.com/UTwelve/NewBiL/actions)

## 本地构建

使用 JDK 17 和 Android SDK 36。项目基于 Kotlin、AndroidX、ViewBinding、Media3、IjkPlayer、OkHttp 和 Protobuf Lite。应用 ID 为 `com.utwelve.newbil`。

```bash
git clone https://github.com/UTwelve/NewBiL.git
cd NewBiL
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Windows 下使用 `gradlew.bat`。复现指定版本时，请先检出对应的 Git 标签；`main` 不一定包含最新测试版的功能。

## 签名

本地签名构建使用 `keystore/release.keystore`，通过环境变量设置 `RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS` 和 `RELEASE_KEY_PASSWORD`。以下版本号与版本码仅作示例。

```bash
./gradlew :app:assembleRelease -PversionName=0.1.38 -PversionCode=17
```

不要提交签名库或密码。自行签名的安装包无法覆盖本仓库签名的版本。

## GitHub Actions

在 [Android Release](https://github.com/UTwelve/NewBiL/actions/workflows/android-release.yml) 中选择源码分支和递增的三段式数字版本号。测试版不使用第四段或 `-beta` 后缀。公开标签不重复使用，版本码取工作流运行序号。

| 模式 | 结果 |
| --- | --- |
| `prerelease`（默认） | 发布签名 APK 和更新清单，标记为 Pre-release，不替换 Latest 或正式版 R2 文件。 |
| `publish` | 发布正式版并更新 Latest。 |
| `artifact` | 仅保存 APK 和混淆映射到 Actions，不创建 Release。公开仓库的产物并非私密文件。 |
| `verify` | 运行测试、构建和签名校验，不上传 APK，不创建 Release。 |

签名工作流需要在 GitHub Secrets 中配置 `RELEASE_KEYSTORE_BASE64` 及上述三个签名变量。[Android Debug](https://github.com/UTwelve/NewBiL/actions/workflows/android-debug.yml) 默认仅保存调试产物，不用于正式升级。
