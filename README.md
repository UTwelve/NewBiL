<div align="center">
  <img src="./.github/assets/newbil.svg" width="112" height="112" alt="NewBiL" />
  <h1>NewBiL</h1>
  <p>面向电视、平板和车机的第三方 Android 视频客户端，支持遥控与触摸操作。</p>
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

- **多账号切换**：通过头像切换账号，游客模式保留原有登录记录。
- **新版空降助手**：按片段类型设置跳过策略，支持自动、单次、手动、仅标记和禁用。
- **高能进度条**：以弹幕密度标示热门片段，支持常驻显示。
- **片头片尾跳过**：基于番剧自带的时间标记，片头与片尾可分别设置。
- **直播人气榜**：跨分区汇总直播间，按平台人气排序并去重。人气值不代表实时在线人数。
- **直播预览**：可在主播封面图与定期更新的直播关键帧之间切换。
- **稍后再看接力**：手机端添加视频，大屏端通过同一账号接力播放。
- **双内核播放**：内置 ExoPlayer 和 IjkPlayer，支持画质、音质、编码偏好与 CDN 线路选择。

## 界面预览

NewBiL v0.1.38 · 1920 × 1080

| 推荐 | 播放 |
| :---: | :---: |
| [![首页推荐](./example-pic/home.webp)](./example-pic/home.webp) | [![全屏播放与高能进度条](./example-pic/player.webp)](./example-pic/player.webp) |

<details>
<summary>更多截图</summary>

| 分类 | 番剧 |
| :---: | :---: |
| [![科技分区](./example-pic/categories.webp)](./example-pic/categories.webp) | [![番剧列表](./example-pic/anime.webp)](./example-pic/anime.webp) |
| **直播人气榜** | **搜索** |
| [![直播排名与关键帧预览](./example-pic/live-ranking.webp)](./example-pic/live-ranking.webp) | [![搜索键盘与联想词](./example-pic/search.webp)](./example-pic/search.webp) |
| **空降助手** | **关于应用** |
| [![空降助手的片段跳过方式](./example-pic/skip-options.webp)](./example-pic/skip-options.webp) | [![应用版本与更新渠道](./example-pic/about.webp)](./example-pic/about.webp) |

</details>

## 文档

[使用与故障排查](./GUIDE.md) · [构建与发布](./BUILDING.md) · [播放器来源与许可](./NATIVE-AUDIO.md)

## 来源与致谢

NewBiL 源自 [cat3399/blbl](https://github.com/cat3399/blbl)，基于 [MyFaith/blbl · next](https://github.com/MyFaith/blbl/tree/d6321ab6a7ef144a5c35c7e35fc55ae1197c7cd8) 独立维护，与官方平台无隶属关系。

<details>
<summary>相关项目与贡献者</summary>

- 接口与交互参考：[bilibili-API-collect](https://github.com/SocialSisterYi/bilibili-API-collect)、[BBLL](https://github.com/xiaye13579/BBLL)、[PiliPlus](https://github.com/bggRGjQaUbCoE/PiliPlus)。
- 播放与编解码：[AndroidX Media3](https://github.com/androidx/media)、[IjkPlayer](https://github.com/bilibili/ijkplayer)、[debugly 移植版](https://github.com/debugly/ijkplayer)、[cat3399 构建版本](https://github.com/cat3399/ijkplayer/tree/9027839eab07e613ec58e16a25b362840276d187)、[FFmpeg](https://ffmpeg.org/)。
- 社区标记与番表：[BilibiliSponsorBlock 社区](https://github.com/BilibiliSponsorBlock/server)、[hanydd](https://github.com/hanydd/BilibiliSponsorBlock)、[Bangumi 番组计划](https://bgm.tv/calendar)（旧版日历与海报）。

感谢上游贡献者及参与测试的用户。

</details>

## 使用声明

仅供学习交流，禁止其他用途及任何形式的牟利。请在安装后 24 小时内卸载应用并删除 APK。

禁止在相关官方平台、官方账号区域及微信公众号宣传本项目。不得利用本项目从事非法活动、干扰平台运营或传播恶意软件。

本项目无盈利行为，第三方盈利与本项目无关。内容与第三方组件的权利归各自权利人所有。本声明不授予额外的再分发权，分发前请核实相关授权、许可声明及源码提供要求。
