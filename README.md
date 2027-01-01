<div align="center">
  <img src="./.github/assets/newbil.svg" width="116" height="116" alt="NewBiL 粉色眨眼小猪电视" />
  <h1>NewBiL</h1>
  <p><strong>适用于电视、平板和车机的第三方 Android 视频客户端</strong></p>
  <p>用遥控器或触摸屏浏览视频、追番、看直播，支持 ExoPlayer 与 IjkPlayer。</p>
  <p>
    <a href="https://github.com/UTwelve/NewBiL/releases/latest"><img src="https://img.shields.io/github/v/release/UTwelve/NewBiL?label=stable&amp;color=d65382" alt="最新正式版" /></a>
    <img src="https://img.shields.io/badge/Android-5.0%2B-26734d?logo=android&amp;logoColor=white" alt="Android 5.0 及以上" />
    <a href="https://github.com/UTwelve/NewBiL/actions/workflows/android-release.yml"><img src="https://github.com/UTwelve/NewBiL/actions/workflows/android-release.yml/badge.svg" alt="Android Release 构建状态" /></a>
  </p>
  <p>
    <strong><a href="https://github.com/UTwelve/NewBiL/releases/latest">下载正式版</a></strong> &nbsp;·&nbsp;
    <a href="https://github.com/UTwelve/NewBiL/releases">全部版本与测试版</a> &nbsp;·&nbsp;
    <a href="./CHANGELOG.md">更新记录</a> &nbsp;·&nbsp;
    <a href="https://github.com/UTwelve/NewBiL/issues">问题反馈</a>
  </p>
</div>

## 特色功能

### 多人共用一台电视

- **多账号快速切换**：在横向头像栏中切换已保存的账号，无需反复扫码。勾选标记显示当前账号，外圈标示遥控器焦点。
- **游客模式**：临时以未登录身份浏览，保留已保存的账号。重启后仍处于游客模式，随时可以切回。游客模式不提供账号锁定。
- **稍后再看接力**：手机上将视频加入「稍后再看」，同一账号的大屏端即可收到播放提示。退出接力播放后，视频会从列表中移除。此功能默认关闭。

### 片段跳过与高能进度条

- **新版空降助手**：根据社区标记，分别设置赞助推广、互动提醒、片头片尾等片段的处理方式。例如，自动跳过推广，只在进度条上标出互动提醒。
- **番剧片头与片尾独立控制**：使用片源自带的时间标记，可以跳过片头、保留片尾，不依赖社区空降助手。
- **弹幕高能曲线**：通过进度条上的弹幕密度找到讨论最集中的片段。收起播放控制栏后，底部常驻进度条也能显示曲线。

### 直播人气榜与画面预览

- **跨分区人气榜**：汇集各分区直播间，按平台人气排序，显示连续名次并过滤重复房间。人气值并非实时在线人数。
- **封面图与关键帧切换**：在直播首页和分区页，可选择查看主播封面或最近的直播画面，不进房间也能了解正在播什么。关键帧由平台定期更新，缺图时自动显示封面。

## 界面预览

| 推荐与浏览 | 全屏播放 |
| :---: | :---: |
| [![推荐页：顶部导航与视频卡片](./example-pic/推荐页.png)](./example-pic/推荐页.png) | [![播放页：进度条、字幕与弹幕控制](./example-pic/视频播放页.png)](./example-pic/视频播放页.png) |

<details>
<summary>查看更多界面：分类、动态、直播、搜索、我的和追番</summary>

| 分类 | 动态 |
| :---: | :---: |
| [![分类页](./example-pic/分类页.png)](./example-pic/分类页.png) | [![动态页](./example-pic/动态页.png)](./example-pic/动态页.png) |
| **直播** | **搜索** |
| [![直播页](./example-pic/直播页.png)](./example-pic/直播页.png) | [![搜索页](./example-pic/搜索页.png)](./example-pic/搜索页.png) |
| **我的** | **追番** |
| [![我的页](./example-pic/我的页.png)](./example-pic/我的页.png) | [![追番页](./example-pic/追番.png)](./example-pic/追番.png) |

</details>

截图待更新

## 安装与更新

- **安装**：在[最新正式版](https://github.com/UTwelve/NewBiL/releases/latest)的 **Assets** 中下载 `NewBiL-v版本号.apk`。同一个安装包支持 `arm64-v8a`、`armeabi-v7a`、`x86` 和 `x86_64`，无需另装播放器插件。
- **更新**：在「设置 → 关于应用」检查更新。默认仅接收正式版，也可将「更新渠道」改为「正式版和测试版」。各版改动见[发布记录](https://github.com/UTwelve/NewBiL/releases)。

> **升级前请注意**：切回「仅正式版」不会自动降级，需等待版本号更高的正式版。应用内更新会检查包名、版本、渠道、签名及可用的 SHA-256，并由系统确认安装。

## 使用与排查

<details>
<summary><strong>画质没切换、杜比音轨无声，怎么判断？</strong></summary>

- **画质**：播放菜单只列出当前片源提供的档位。打开「调试信息 → 调试详情」，对照目标画质、实际选流、视频尺寸和编码。若 ExoPlayer 切换异常，可在「设置 → 播放设置」关闭「无缝切换画质」，重新进入同一视频对照。
- **显示**：「设置 → 设备信息」列出界面尺寸、系统显示模式、刷新率、HDR 和解码能力。视频解码尺寸不等于面板最终输出，系统未上报也不一定代表不支持。
- **音频**：「设置 → 其他设置 → 系统音频输出」提供自动、优先直通和兼容 PCM，下次播放生效。直通使用 ExoPlayer，取决于音轨、系统和输出设备；系统报告直通不等于接收端已渲染 Atmos。IjkPlayer 支持 AC-3 / E-AC-3 软件解码，输出 PCM，不支持 Atmos 直通。
- **采样**：亮度和 RGB 图只采样视频层，不保存画面。PCM 峰值不使用麦克风，没有采样数据也不代表静音。

</details>

<details>
<summary><strong>播放卡顿、更新下载失败，或者想保留安装包？</strong></summary>

- **播放线路**：「设置 → 通用设置 → 网络诊断」可检查服务连接。「其他设置」提供 CDN 测速、固定推荐线路和自动择优。测速结果在本次运行内有效 30 分钟，ExoPlayer 点播持续低速时可尝试备用线路。
- **更新镜像**：「设置 → 关于应用 → GitHub 更新镜像」默认仅直连，可选预设、自定义 HTTPS 镜像、自动择优或手动测速。第三方镜像可能滞后，也可看到访问 IP 和请求的版本。官方摘要、文件长度已知且服务器支持正确的 Range 响应时，可断点续传。
- **保存位置**：若「关于应用」中有「更新包保存位置」，可从应用缓存改为系统下载目录 `Download` 或文档目录 `Documents`。Android 6–9 写入公共目录需要存储权限。公共副本不会覆盖同名文件，取消安装后也会保留，需手动删除。
- **安装**：首次更新可能需要允许 NewBiL 安装应用。若应用内更新不可用，请从本仓库 [Releases](https://github.com/UTwelve/NewBiL/releases) 下载签名 APK。

</details>

<details>
<summary><strong>空降助手如何工作？会发送哪些信息？</strong></summary>

「设置 → 播放设置 → 空降助手（社区标记）」默认关闭。开启后，应用向[空降助手](https://bsb.prts.cc)发送视频 BV 号和分 P 编号以查询标记，不附带平台登录 Cookie。默认主站连接失败或发生服务端错误时会尝试[第二主站](https://bsb.prts.cc/mirrors)，自定义服务器不会自动切换。

不同类型的片段可分别设置为总是跳过、仅一次、手动、仅标记或禁用。手动模式下，隐藏控制栏后按确认键或点击提示即可跳过。片源自带的片头、片尾标记不依赖此服务。

</details>

## 问题反馈

请先[搜索已有问题](https://github.com/UTwelve/NewBiL/issues)，再[提交反馈](https://github.com/UTwelve/NewBiL/issues/new)。请写明应用版本和渠道、设备型号、Android 版本、复现步骤、预期结果与实际表现。播放问题请附播放器内核、画质和编码。

> **隐私提醒**：Issues 公开可见。请勿上传登录信息、二维码、配置备份或完整日志。诊断日志需手动导出，分享前请移除个人信息。

## 开发与构建

**Kotlin · AndroidX · ViewBinding · Media3 · IjkPlayer · OkHttp · Protobuf Lite**

使用 JDK 17 和 Android SDK 36。要复现某个发布版本，请检出对应的 Git 标签；`main` 不一定包含最新测试版的功能。

```bash
git clone https://github.com/UTwelve/NewBiL.git
cd NewBiL
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Windows 下将 `./gradlew` 换为 `gradlew.bat`。原生播放器的来源、许可和重编步骤见 [NATIVE-AUDIO.md](./NATIVE-AUDIO.md)。

<details>
<summary><strong>签名构建与 GitHub Actions 发布</strong></summary>

NewBiL 的应用 ID 为 `com.utwelve.newbil`，可与[历史留存版 v0.1.29](https://github.com/UTwelve/NewBiL/releases/tag/v0.1.29) 并存。两者不共享账号或设置，不可互相覆盖升级。

本地签名构建使用 `keystore/release.keystore`，通过环境变量设置 `RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS` 和 `RELEASE_KEY_PASSWORD`。不要提交签名库或密码。使用自己的证书签名时，不能覆盖本仓库的签名版本。

```bash
./gradlew :app:assembleRelease -PversionName=0.1.38 -PversionCode=17
```

在 [Android Release](https://github.com/UTwelve/NewBiL/actions/workflows/android-release.yml) 中选择源码分支和递增的三段式数字版本号。测试版不使用第四段或 `-beta` 后缀。公开标签不重复使用，版本码取工作流运行序号。

| 模式 | 结果 |
| --- | --- |
| `prerelease`（默认） | 发布签名 APK 和更新清单，标记为 Pre-release，不替换 Latest 或正式版 R2 文件。 |
| `publish` | 发布正式版，并更新 Latest。 |
| `artifact` | 仅保存 APK 和混淆映射到 Actions，不创建 Release。公开仓库的产物并非私密文件。 |
| `verify` | 运行测试、构建和签名校验，不上传 APK，不创建 Release。 |

签名工作流需要在 GitHub Secrets 中配置 `RELEASE_KEYSTORE_BASE64` 及上述三个签名变量。[Android Debug](https://github.com/UTwelve/NewBiL/actions/workflows/android-debug.yml) 默认仅保存调试产物，不用于正式升级。

</details>

## 项目来源与致谢

NewBiL 源自 [cat3399/blbl](https://github.com/cat3399/blbl)，自 v0.1.31 起以 [MyFaith/blbl · next](https://github.com/MyFaith/blbl/tree/d6321ab6a7ef144a5c35c7e35fc55ae1197c7cd8) 为界面和播放体验的开发基线，由 [UTwelve](https://github.com/UTwelve) 独立维护，与官方平台无隶属关系。感谢原作者、上游贡献者和参与测试的用户。

- **界面截图**：[MyFaith/blbl 界面预览](https://github.com/MyFaith/blbl/tree/d6321ab6a7ef144a5c35c7e35fc55ae1197c7cd8/example-pic)。
- **接口与交互参考**：[bilibili-API-collect](https://github.com/SocialSisterYi/bilibili-API-collect)、[BBLL](https://github.com/xiaye13579/BBLL)、[PiliPlus](https://github.com/bggRGjQaUbCoE/PiliPlus)。
- **播放器与编解码**：[AndroidX Media3](https://github.com/androidx/media)、[IjkPlayer](https://github.com/bilibili/ijkplayer)、[debugly 移植版](https://github.com/debugly/ijkplayer)、[cat3399 构建版本](https://github.com/cat3399/ijkplayer/tree/9027839eab07e613ec58e16a25b362840276d187)、[FFmpeg](https://ffmpeg.org/)。
- **社区标记与番表**：[BilibiliSponsorBlock 社区](https://github.com/BilibiliSponsorBlock/server)、[hanydd](https://github.com/hanydd/BilibiliSponsorBlock)、[Bangumi 番组计划](https://bgm.tv/calendar)（旧版日历和海报）。

## 使用声明

本项目仅供学习交流，禁止用于其他用途。请在安装后 24 小时内卸载应用并删除 APK。不得从事非法活动、干扰平台正常运营或传播恶意软件。

- 禁止在相关官方平台及官方账号区域（如官方微博评论区）宣传本项目。
- 禁止在微信公众号平台宣传本项目。
- 禁止利用本项目牟利。本项目无任何盈利行为，第三方盈利与本项目无关。

内容及第三方组件的权利归各自权利人所有。本说明不授予额外的再分发权。分发前请核实原项目、播放器及其他依赖的授权、许可声明和对应源码提供要求。
