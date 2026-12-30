# NewBiL 0.1.35 · 播放器来源与重编

本版的 Android 原生库来自 [cat3399/ijkplayer](https://github.com/cat3399/ijkplayer/tree/9027839eab07e613ec58e16a25b362840276d187)（基于 [debugly](https://github.com/debugly/ijkplayer) 和 [bilibili/ijkplayer](https://github.com/bilibili/ijkplayer)），沿用原 Java 接口。原项目版权和许可声明见上述源码树及其中的 [LGPL 2.1](https://github.com/cat3399/ijkplayer/blob/9027839eab07e613ec58e16a25b362840276d187/COPYING.LGPLv2.1) 等许可文本。不同文件及依赖按其各自许可使用。

## 对应源码

- [FFmpeg 7.1.1](https://github.com/FFmpeg/FFmpeg/tree/db69d06eeeab4f46da15030a80d539efb4503ca8) · [许可与配置](https://github.com/FFmpeg/FFmpeg/blob/n7.1.1/LICENSE.md)。未开启 GPL 或 nonfree 配置。
- [固定的工具链和 DASH 补丁](https://github.com/cat3399/MRFFToolChainBuildShell/tree/7c1afcd0a759b5f9b7f7e6583a62e6c06722573b)。在 `configs/ijk-ffmpeg-config/module-lite.sh` 的 FLAC 开关后加入 `--enable-decoder=ac3 --enable-decoder=eac3`。这是将压缩音频解码为 PCM 的功能，不是 Dolby 认证或 Atmos 渲染实现。
- 依赖来自 [debugly 构建仓库](https://github.com/debugly/MRFFToolChainBuildShell/releases)：SoundTouch 2.4.0、libyuv f94b8cf7、OpenSSL 1.1.1w、libxml2 2.15.3。固定下载地址、校验值和 pkg-config 路径修正全部记录在下方工作流。

## 如何重新构建和替换

1. 参照 [独立构建工作流](./.github/workflows/ijk-audio.yml) 在 Ubuntu 24.04 上使用 JDK 17、Android NDK 27.2.12479018 与 CMake 3.22.1 构建。也可在自己的 Fork 手动运行 `Ijk audio kernel`，无需应用签名密钥。
2. 下载该任务的 `ijkplayer-ac3-eac3` 构建产物。确认任务成功，并核实四个 ABI 的 FFmpeg 解码器注册、DASH 与 libxml2 检查通过。将重编的 AAR 放入 `app/libs/ijkplayer-cmake-release.aar`，替换原文件。
3. 用 `./gradlew :app:assembleDebug` 生成自己的调试安装包，或按项目说明使用自己的证书构建。不同证书的安装包不能覆盖原版。

[此次构建](https://github.com/UTwelve/NewBiL/actions/runs/52788048110) 的 AAR SHA-256：`70ce02ef7446ca98404bec6e58ca1b8e5f937b65aca090172d51a8bb52430b5f`。编译时间、路径和工具环境可能使重建结果的文件摘要不同。
