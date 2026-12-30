# NewBiL

NewBiL 是一款面向电视、平板和车机的第三方 Android 视频客户端，支持触摸和遥控操作，兼容 Android 5.0 及以上版本。项目由 UTwelve 基于 [cat3399/blbl](https://github.com/cat3399/blbl) 独立维护，不代表原作者或官方平台。

NewBiL 使用独立包名 `com.utwelve.newbil`，可以和[留存版 v0.1.29](https://github.com/UTwelve/NewBiL/releases/tag/v0.1.29) 同时安装。两者不共享登录状态和本地设置。

## 安装与反馈

- [发布页面](https://github.com/UTwelve/NewBiL/releases)的正式安装包名为 `NewBiL-v版本号.apk`。`v0.1.29` 仅供历史留存，不是 NewBiL 独立版。请以发布页面实际附件为准。
- 在「设置 → 关于应用」中可以检查更新、查看使用说明和致谢。检查更新会连接 GitHub，只匹配对应渠道的 NewBiL 安装包，不会下载留存版。
- 请通过 [GitHub Issues](https://github.com/UTwelve/NewBiL/issues) 反馈问题，并提供版本、设备型号、系统版本、复现步骤和预期结果。**Issues 对所有人公开，请勿提交登录信息、二维码、备份文件或完整日志。** 诊断日志需手动导出，分享前请检查并移除个人信息。

## 界面预览

**推荐页**
![推荐页](./example-pic/推荐页.png)

**分类页**
![分类页](./example-pic/分类页.png)

**动态页**
![动态页](./example-pic/动态页.png)

**直播页**
![直播页](./example-pic/直播页.png)

**我的页**
![我的页](./example-pic/我的页.png)

**搜索页**
![搜索页](./example-pic/搜索页.png)

**追番**
![追番](./example-pic/追番.png)

**视频播放页**
![视频播放页](./example-pic/视频播放页.png)

## 功能概览

- 侧边栏导航：搜索 / 推荐 / 分类 / 动态 / 直播 / 我的
- 扫码登录入口
- 视频播放：内置 ExoPlayer 和 IjkPlayer，支持分辨率、编码、倍速、字幕及弹幕等设置。IjkPlayer 无法加载时可使用 ExoPlayer。
- 在「设置 → 播放设置 → 自动跳过片段（空降助手）」开启社区跳过功能（默认关闭）。开启后会将视频 BV 号和分 P 编号发送至[空降助手](https://bsb.prts.cc)查询标记，不附带平台登录 Cookie。默认主站连接失败或出现服务端错误时才尝试[第二主站](https://bsb.prts.cc/mirrors)，自定义服务器不会自动切换。感谢 [BilibiliSponsorBlock 社区](https://github.com/BilibiliSponsorBlock/server)和[原项目作者 hanydd](https://github.com/hanydd/BilibiliSponsorBlock)。
- 设置页：播放与弹幕偏好等

## 技术栈

- Kotlin + AndroidX + ViewBinding
- AndroidX Media3 (ExoPlayer) / [IjkPlayer](https://github.com/cat3399/ijkplayer)（沿用仓库内的 AAR，含 arm64-v8a、armeabi-v7a、x86 和 x86_64 原生库）
- OkHttp
- Protobuf-lite
- Material / RecyclerView / ViewPager2

## 构建

环境要求：JDK 17，Android SDK（compileSdk 36）。

本地测试和调试包（Windows 下将 `./gradlew` 换成 `gradlew.bat`）：

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

本地正式构建启用 R8 和资源压缩。将自己的签名库放在 `keystore/release.keystore`，通过环境变量配置下方的两项密码和密钥别名。不要提交签名库或密码。

```
./gradlew :app:assembleRelease -PversionName=0.1.30 -PversionCode=2
```

## GitHub Actions

在 [Android Release](https://github.com/UTwelve/NewBiL/actions/workflows/android-release.yml) 手动输入 `version_name`，选择模式：

- `verify`（默认）：运行测试并构建签名 APK，校验版本、应用名称、包名和四种架构的播放器库，不上传 APK 或发布版本。
- `artifact`：验证后保存 APK 和混淆映射到 Actions 构建产物，不创建 Release。公开仓库的构建产物并非私密文件。
- `publish`：验证后正式发布。使用同一签名库，内部版本号取该工作流的运行序号。发布前请核对版本号、更新记录及分发授权。

[Android Debug](https://github.com/UTwelve/NewBiL/actions/workflows/android-debug.yml) 默认仅保存调试构建产物，文件名带 `-debug` 后缀，不用于正式升级。两套流程都拒绝使用 `0.1.29` 留存版号。

需要在仓库 Secrets 中配置：

- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_STORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`

## 感谢

- 感谢 cat3399 和原项目贡献者，以及参与测试和反馈的用户。
- [bilibili-API-collect](https://github.com/SocialSisterYi/bilibili-API-collect) 的接口资料、[BBLL](https://github.com/xiaye13579/BBLL) 的页面设计与交互思路，以及 [PiliPlus](https://github.com/bggRGjQaUbCoE/PiliPlus) 等客户端的实现参考。
- [AndroidX Media3](https://github.com/androidx/media)、[IjkPlayer](https://github.com/bilibili/ijkplayer)、[debugly 的移植版本](https://github.com/debugly/ijkplayer) 和 [FFmpeg](https://ffmpeg.org/) 等播放器项目。

## 免责声明

本项目仅供学习交流，禁止用于其他用途。请在安装后 24 小时内卸载应用并删除 APK。不得从事非法活动、干扰平台正常运营或传播恶意软件。

1. 🚫禁止在相关官方平台及官方账号区域（如官方微博评论区）宣传本项目
2. 🚫禁止在微信公众号平台宣传本项目
3. 🚫禁止利用本项目牟利，本项目无任何盈利行为，第三方盈利与本项目无关

内容及第三方组件的权利归各自权利人所有。本说明不授予额外的再分发权。分发前请核实原项目、播放器及其他依赖的授权、许可声明和对应源码提供要求。
