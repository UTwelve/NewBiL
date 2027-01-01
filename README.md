# NewBiL

[最新正式版](https://github.com/UTwelve/NewBiL/releases/latest) · [更新记录](./CHANGELOG.md) · [问题反馈](https://github.com/UTwelve/NewBiL/issues)

NewBiL 是面向电视、平板和车机的第三方 Android 视频客户端，支持触摸与遥控，兼容 Android 5.0 及以上版本。项目起源于 [cat3399/blbl](https://github.com/cat3399/blbl)，自 0.1.31 起以 [MyFaith/blbl 的 next 分支](https://github.com/MyFaith/blbl/tree/d6321ab6a7ef144a5c35c7e35fc55ae1197c7cd8) 为界面和播放体验的开发基线，由 UTwelve 独立维护，不代表上游作者或平台。

## 在大屏上使用

- **浏览**：深炭灰顶栏、分段标签和高对比焦点卡片，支持触摸与方向键；长标题在聚焦时滚动显示。
- **播放**：按章节跳转、查看弹幕高能曲线，或选择合集 / 分 P 优先连播。章节和热度取决于视频提供的数据。
- **稍后再看接力**：可在设置中开启（默认关）。同账号在手机加入新视频后，大屏会显示接力提示；确认接力后，退出播放会从稍后再看移除该条目。这不是系统投屏。
- **NewBiL 的保留项**：独立签名及升级通道、原有图标、四架构内置播放器、本地日志导出，以及可自行选择的空降助手服务。

NewBiL 使用独立包名 `com.utwelve.newbil`，可以和[留存版 v0.1.29](https://github.com/UTwelve/NewBiL/releases/tag/v0.1.29) 同时安装。两者不共享登录状态和本地设置。

## 安装与反馈

- [发布页面](https://github.com/UTwelve/NewBiL/releases)的正式安装包名为 `NewBiL-v版本号.apk`。`v0.1.29` 仅供历史留存，不是 NewBiL 独立版。请以发布页面实际附件为准。
- 在「设置 → 关于应用 → 更新渠道」选择「仅正式版」（默认）或「正式版和测试版」。手动和自动检查共用此选择。测试版可能不稳定，切回仅正式版不会降级，需等待更高版本的正式版。检查更新不会下载留存版。
- 请通过 [GitHub Issues](https://github.com/UTwelve/NewBiL/issues) 反馈问题，并提供版本、设备型号、系统版本、复现步骤和预期结果。**Issues 对所有人公开，请勿提交登录信息、二维码、备份文件或完整日志。** 诊断日志需手动导出，分享前请检查并移除个人信息。

## 界面预览

以下八张图片引自 [MyFaith/blbl v0.3.2 对应的界面预览](https://github.com/MyFaith/blbl/tree/d6321ab6a7ef144a5c35c7e35fc55ae1197c7cd8/example-pic)，用于说明共同的界面设计，并非 NewBiL 真机截图。账号、设置、更新及后续新增功能以 NewBiL 实际版本为准。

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

- 顶部导航：推荐 / 分类 / 动态 / 直播 / 自定义 / 我的，右侧提供搜索与设置
- 扫码登录入口
- 视频播放：内置 ExoPlayer 和 IjkPlayer，支持分辨率、编码、倍速、字幕及弹幕等设置。IjkPlayer 无法加载时可使用 ExoPlayer。
- 在「设置 → 播放设置 → 空降助手（社区标记）」开启社区跳过功能（默认关闭）。开启后会将视频 BV 号和分 P 编号发送至[空降助手](https://bsb.prts.cc)查询标记，不附带平台登录 Cookie。默认主站连接失败或出现服务端错误时才尝试[第二主站](https://bsb.prts.cc/mirrors)，自定义服务器不会自动切换。感谢 [BilibiliSponsorBlock 社区](https://github.com/BilibiliSponsorBlock/server)和[原项目作者 hanydd](https://github.com/hanydd/BilibiliSponsorBlock)。
- 设置页：播放与弹幕偏好等

## 直播、账号和更新

- **直播 → 人气榜**：按平台全分区人气顺序分页，按房间去重。人气值不是实时在线人数。可在「页面设置 → 直播页显示页面」隐藏该标签。
- **封面图 / 关键帧**：直播页和直播分区详情右上角可直接切换。遥控器从末尾标签按右键进入。关键帧为平台定期生成的截图，不是实时视频；刷新列表时更新，未开播、缺图或加载失败时显示封面。
- **账号切换**：打开顶栏头像，左右选择已保存的账号、游客或「＋」扫码添加，也可直接点选。当前账号带有勾选标记，外圈表示遥控器焦点。切到游客模式会保留已保存的账号，重启后仍保持未登录。游客模式不是设备锁，其他人也能切回账号；本机追番、偏好等设备数据仍共享。
- **设置 → 关于应用 → GitHub 更新镜像**：默认仅直连，也可选单个预设（ghproxy.net / gh-proxy.com）、自定义 HTTPS 前缀、自动择优或手动测速。自动模式和测速会访问第三方镜像，镜像可看到 IP 与请求的版本，也可能滞后。官方摘要与文件长度均已知、服务器支持正确的 Range 响应时，可续传未完成的更新包。
- **检查更新 → 下载并安装**：直连失败时尝试已配置的镜像。安装前检查包名、版本、渠道、签名与可用的 SHA-256；不接受降级，安装须由系统确认。首次更新可能需要在系统设置中允许 NewBiL 安装应用。旧版无法直连时，可手动安装本版以启用新机制。

## 追番与跳过

- **Bangumi 追番**：在首页按星期浏览[独立日历](https://api.bgm.tv/calendar)，长按卡片加入或移出本机追番，点击标题进入站内番剧搜索。无需平台登录，不改动平台追番记录。已自定义首页时请手动勾选该标签。本地收藏不是 Bangumi 账号云端同步。
- **弱网与离线**：先显示本机缓存与安装包内较新的番表，再从 Bangumi 刷新。官方请求超时或数据异常时，依次通过 GitHub API、raw 和已配置的 GitHub 镜像（须支持完整 raw 地址）读取[仓库备用番表](https://github.com/UTwelve/NewBiL/blob/bgm-data/calendar.json)。不附带账号 Cookie。成功后缓存 3 小时，再点当前星期可手动刷新。内置和备用番表为快照，页面标注来源及采集时间，不代表实时排期。无网络时可看已有日历和本地追番，搜索播放仍需联网。
- 番表及小尺寸预览图源自 [Bangumi 番组计划](https://bgm.tv/calendar)，封面权利归原权利人所有。包内已收录的海报无需联网，新封面尝试从 `lain.bgm.tv` 加载；缺图时显示片名。备用番表在 Android Release 成功构建后刷新，也可手动运行 [Bangumi Calendar](https://github.com/UTwelve/NewBiL/actions/workflows/bangumi-calendar.yml)，只更新 `bgm-data` 分支。
- **播放设置**：官方片头、官方片尾各有开关，均不要求开启社区空降。需片源提供对应标记。社区各类型可单独选择总是、仅一次、手动、仅标记或禁用。手动时可在控制栏隐藏后按确认键，或点提示跳过。进度条按类型分色，弹幕高能曲线可单独关闭。
- **断流恢复**：ExoPlayer 点播异常时，从已成功读取的位置继续，单次打开最多重连两次。直播与 IjkPlayer 使用各自的恢复逻辑。

## 音频与电视诊断

- **IjkPlayer**：支持 AC-3 与 E-AC-3 软件解码，输出 PCM，不支持 Atmos 直通。
- **设置 → 其他设置 → 系统音频输出**：自动 / 优先直通 / 兼容 PCM，下一次播放生效。优先直通使用 ExoPlayer，当前默认内核为 Ijk 时会提示确认切换。不支持直通或倍速时尝试解码；直通时跳过音量均衡。能否直通取决于 Android、播放格式和输出设备。系统报告直通并不保证功放最终识别为 Atmos。
- **调试信息**：点播时可对照目标与实际画质、偏好与实际编码，查看视频尺寸、帧率及音频输出。打开播放器设置中的「调试详情」可查看本次播放的详细数据和最近的画质切换失败提示。亮度与 RGB 图只采样视频层，不保存画面；PCM 峰值不使用麦克风。无采样不代表静音。
- **设备信息**：显示应用 UI、当前和最高上报模式、刷新率、HDR、4K/60 硬解能力、媒体路由与系统音频格式。未检测到不代表设备一定不支持。
- **网络**：通用设置提供手动网络诊断；其他设置可测速视频 CDN、固定推荐线路或主动开启自动择优。测速结果在本次运行内有效 30 分钟，Exo 点播持续低速且有备选时可尝试换线。

## 技术栈

- Kotlin + AndroidX + ViewBinding
- AndroidX Media3 (ExoPlayer) / [IjkPlayer](https://github.com/cat3399/ijkplayer/tree/9027839eab07e613ec58e16a25b362840276d187)（含 arm64-v8a、armeabi-v7a、x86 和 x86_64 原生库）。[重编步骤、来源与许可](./NATIVE-AUDIO.md)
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
./gradlew :app:assembleRelease -PversionName=0.1.36 -PversionCode=10
```

## GitHub Actions

在 [Android Release](https://github.com/UTwelve/NewBiL/actions/workflows/android-release.yml) 选择源码分支，输入三段式数字版本号 `version_name`（例如 `0.1.38`）。测试版也使用递增的三段数字，不使用第四段或 `-beta` 后缀。公开版本不重复使用标签。

- `prerelease`（默认）：通过测试与签名验证后，将 APK 和更新清单发布到 GitHub Releases 并标为 Pre-release。不替换 Latest 或正式版 R2 文件。应用内需选择「正式版和测试版」才能发现测试版。
- `verify`：运行测试并构建签名 APK，校验版本、应用名称、包名和四种架构的播放器库，不上传 APK 或发布版本。
- `artifact`：验证后保存 APK 和混淆映射到 Actions 构建产物，不创建 Release。公开仓库的构建产物并非私密文件。
- `publish`：验证后发布签名 APK 和 `NewBiL-update.json` 更新清单，不覆盖已存在的正式版。使用同一签名库，内部版本号取该工作流的运行序号。发布前请核对版本号、更新记录及分发授权。

[Android Debug](https://github.com/UTwelve/NewBiL/actions/workflows/android-debug.yml) 默认仅保存调试构建产物，文件名带 `-debug` 后缀，不用于正式升级。两套流程都拒绝使用 `0.1.29` 留存版号。

需要在仓库 Secrets 中配置：

- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_STORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`

## 感谢

- 感谢 MyFaith 提供界面、播放体验和截图参考，感谢 cat3399 和原项目贡献者，以及参与测试和反馈的用户。
- [bilibili-API-collect](https://github.com/SocialSisterYi/bilibili-API-collect) 的接口资料、[BBLL](https://github.com/xiaye13579/BBLL) 的页面设计与交互思路，以及 [PiliPlus](https://github.com/bggRGjQaUbCoE/PiliPlus) 等客户端的实现参考。
- [AndroidX Media3](https://github.com/androidx/media)、[IjkPlayer](https://github.com/bilibili/ijkplayer)、[debugly 的移植版本](https://github.com/debugly/ijkplayer) 和 [FFmpeg](https://ffmpeg.org/) 等播放器项目。

## 免责声明

本项目仅供学习交流，禁止用于其他用途。请在安装后 24 小时内卸载应用并删除 APK。不得从事非法活动、干扰平台正常运营或传播恶意软件。

1. 🚫禁止在相关官方平台及官方账号区域（如官方微博评论区）宣传本项目
2. 🚫禁止在微信公众号平台宣传本项目
3. 🚫禁止利用本项目牟利，本项目无任何盈利行为，第三方盈利与本项目无关

内容及第三方组件的权利归各自权利人所有。本说明不授予额外的再分发权。分发前请核实原项目、播放器及其他依赖的授权、许可声明和对应源码提供要求。
