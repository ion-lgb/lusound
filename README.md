<div align="center">

# 琉声 LuSound

**高解析本地音乐与可扩展音源的现代 Android 播放器**

[![Latest Release](https://img.shields.io/github/v/release/ion-lgb/lusound?color=E11D48&label=Release)](https://github.com/ion-lgb/lusound/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)](https://github.com/ion-lgb/lusound/releases)
[![CI](https://img.shields.io/github/actions/workflow/status/ion-lgb/lusound/ci.yml?branch=main&label=CI)](https://github.com/ion-lgb/lusound/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)

[下载安装包](https://github.com/ion-lgb/lusound/releases/latest) · [功能特性](#核心特性) · [界面预览](#界面预览) · [快速上手](#使用指南) · [构建与签名](#从源码构建与发布) · [反馈问题](https://github.com/ion-lgb/lusound/issues)

</div>

![琉声 LuSound 界面概览](docs/ui/overview.png)

---

## 简介

**琉声 LuSound** 是一款专注于纯正音质体验与现代视觉交互的 Android 音乐播放器，采用 Kotlin、Jetpack Compose、Media3 与自研 FFmpeg 7.1 JNI 原生音频管线打造。它把设备本地无损音乐（含 CUE 分轨与 DSD 母带）、多平台歌单发现与聚合搜索，以及基于 QuickJS 沙箱的外部音源插件体系统一在同一套 **Liquid Glass（液态玻璃）** 界面中。

> [!NOTE]
> 琉声 LuSound 为纯开源播放器壳体，**代码仓库与安装包均不内置、不绑定、不分发任何第三方受版权保护音频源**。所有在线音频流均由用户自行决定是否导入兼容的外部音源脚本，并在播放时按需临时解析。

---

## 核心特性

### 1. 本地无损曲库与 FFmpeg 7.1 原生音频引擎
- **全面音频扫描**：同时支持 Android `MediaStore` 与系统授权目录（SAF `OpenDocumentTree`）的递归扫描及后台定期增量同步，自动对多来源重复曲目做指纹去重与保留归并。
- **高解析与母带格式**：通过内置 CMake / NDK 编译的 FFmpeg 7.1（`libavformat` / `libavcodec` / `libswresample`）桥接 Media3，原生支持 **FLAC / WAV / ALAC / M4A / MP3 / AAC / Ogg / Opus / DSD（`.dsf` / `.dff`）** 解码、真实采样率与位深嗅探及进度拖拽。
- **整轨 CUE 解析**：自动识别与无损整轨伴随的 `.cue` 分轨表（兼容 UTF-8 / GBK 等常见编码与扩展轨道索引），拆分为独立可播曲目并与原整轨建立映射。

### 2. 沉浸式全屏播放器与专业音频 DSP
- **封面动态环境光 Aura**：从当前专辑封面提取主色调生成柔和弥散背景，配合共享元素展开与手势拖拽收起动效。
- **逐字/逐行双语同步歌词**：优先读取内嵌歌词（FLAC 标签、MP3 ID3 `USLT`、M4A `©lyr`）与同目录 `.lrc`，再经插件或公开目录补全中英双语逐行/逐字卡拉 OK 歌词，支持点击任意歌词行精确跳转。
- **实时音频频谱 & 10 段均衡器**：播放管线内联注入 `SpectrumAudioProcessor` 与 10 频段双二阶（Biquad）参数均衡器 `SonoraEqAudioProcessor`，提供平坦/流行/摇滚/爵士/古典/人声预设、前级增益与频段微调。
- **实时音质切换与磁盘缓存**：支持 `标准 128k` → `极高 320k` → `无损 FLAC` → `Hi-Res 24bit` → `杜比全景声 Atmos` → `超清母带 Master` 一屏选择与无感知断点切档；内置可开关且支持容量限制的播放磁盘缓存。

### 3. 多平台发现、歌单同步与外部音源插件
- **QuickJS 沙箱插件体系**：完整实现兼容 LX Music 自定义音源脚本接口的本地 QuickJS 运行时，支持通过本地 `.js` 文件、HTTPS 链接或内置协议自检示例脚本导入，支持一键切换主音源与查看实时诊断日志。
- **多平台广场与聚合搜索**：浏览主流平台推荐/分类歌单，一键通过歌单链接/ID 导入并双向同步至个人歌单；搜索支持按平台聚合过滤与封面懒加载补全。
- **健壮网络栈与自动降级**：内置 IPv4 优先 DNS、分主机并发流控、多 CDN 边缘节点回退及弱网重试；当高码率音频流连接异常且启用“自动适配音质”时自动向下平滑恢复，失败后及时清理无效音质状态，绝不向数据库或磁盘持久化任何临时音频 URL。

### 4. Liquid Glass 液态玻璃自适应界面
- **分级玻璃材质**：Android 13 及以上支持实时模糊与折射质感，低版本自动降级为柔和半透明毛玻璃面板；支持浅色、深色与跟随系统主题。
- **全机型屏幕宽度自适应**：浮动底部导航栏与滚动折叠迷你播放条根据屏幕可用宽度动态分配间距与宽度（覆盖 `320dp` 小屏至大屏手机及平板）。

---

## 界面预览

<details open>
<summary>点击展开 / 收起各模块实机截图（均于真机实测截取，已做严格脱敏处理）</summary>

| 发现主页 | 聚合搜索 | 沉浸播放器 & 实时频谱 | 双语同步歌词 |
| :---: | :---: | :---: | :---: |
| ![发现主页](docs/ui/discover.png) | ![聚合搜索](docs/ui/search.png) | ![沉浸播放器](docs/ui/player.png) | ![双语同步歌词](docs/ui/lyrics.png) |

| 7 档音质切换弹窗 | 10 段均衡器 | 本地与收藏资料库 | 音质与缓存设置 |
| :---: | :---: | :---: | :---: |
| ![音质切换弹窗](docs/ui/quality.png) | ![10 段均衡器](docs/ui/equalizer.png) | ![资料库](docs/ui/library.png) | ![设置页](docs/ui/settings.png) |

</details>

---

## 下载与安装

支持 **Android 8.0（API 26）及以上** 系统，内置 `arm64-v8a`（主流真机）与 `x86_64`（模拟器）原生库。

前往 **[GitHub Releases](https://github.com/ion-lgb/lusound/releases/latest)** 下载对应版本附件：

| 安装包 / 校验文件 | 说明 |
| :--- | :--- |
| `lusound-<版本>-release.apk` | **官方签名正式版**（R8 优化与压缩，日常主力使用推荐，同签名可覆盖升级） |
| `lusound-<版本>-debug.apk` | 调试测试版（使用独立包名 `.debug`，可与正式版同机共存，用于排障抓日志） |
| `SHA256SUMS-<版本>.txt` | 对应发行包的 SHA-256 完整性校验清单 |

### 校验安装包完整性

```sh
sha256sum -c SHA256SUMS-<版本>.txt
```

---

## 使用指南

### 本地音乐与无损导入
1. 进入 **资料库** 或 **设置 → 本地音乐**，授予音频读取权限后点击 **扫描本地曲库**。
2. 如需识别 `.cue` 分轨表或非媒体库目录中的 `.dsf` / `.dff` / 旁置 `.lrc`，建议通过 **添加音乐文件夹**（SAF 目录授权）导入，权限将在重启后持久保留。
3. 移除监控目录只会移除该目录对应的曲库索引，绝不删除磁盘上的原音频文件。

### 音源插件与歌单导入
1. 进入 **设置 → 音源 → 插件中心**，可导入您自己维护的合规 `.js` 音源脚本文件、远程脚本链接，或安装内置协议自检示例脚本。
2. 返回 **主页** 即可按平台与标签浏览歌单广场，点击右上角链接图标可将外部歌单导入并同步至 **资料库 → 我的歌单**。
3. 若某首高清/无损歌曲遇到 CDN 断流，可在 **设置 → 音频** 中开启 **自动适配音质**，播放器会在当前档位无法打开时自动尝试下一档可用音质。

---

## 格式支持与技术栈

### 音频与歌词兼容性

| 类别 | 支持范围与说明 |
| :--- | :--- |
| **常见有损 / 无损** | MP3、AAC、M4A、ALAC、FLAC、WAV、Ogg / Opus |
| **高解析与母带** | 24-bit Hi-Res FLAC、DSD（`.dsf` / `.dff`，经 FFmpeg 7.1 JNI 解码）、多档流媒体解析档位 |
| **分轨与旁置信息** | 标准 `.cue` 整轨分轨（自动编码探测）、同目录 `.lrc` 旁置歌词 |
| **内嵌歌词标签** | FLAC Vorbis Comment、MP3 ID3 `USLT`、M4A / MP4 `©lyr`（基于文件头内容嗅探） |

### 核心技术栈

| 层级 | 采用方案 |
| :--- | :--- |
| **语言与架构** | Kotlin · Jetpack Compose · Material 3 · Coroutines / Flow |
| **音频与 DSP** | AndroidX Media3 (`1.7.1`) · 自编译 FFmpeg `7.1` CMake JNI · 自定义 Eq / Spectrum `AudioProcessor` |
| **插件与脚本** | QuickJS (`quickjs-kt-android:1.1.3`) 沙箱桥接 · OkHttp `5.3.2` |
| **存储与图片** | Room (`2.8.4` + KSP) · WorkManager (`2.10.0`) · Coil 3 (`3.3.0`) · Opencc4j (`1.14.0`) |

---

## 从源码构建与发布

### 环境要求

| 工具项 | 固定 / 推荐版本 |
| :--- | :--- |
| Compile / Target / Min SDK | `37` / `34` / `26` |
| Android Build Tools | `36.0.0` |
| Android NDK & CMake | `27.3.13750724` & `3.31.6` |
| Gradle Wrapper & AGP | `9.5.0` & `9.3.0` |
| JDK | Temurin JDK `21` 或 Android Studio JBR (`21` / `25`) |

> 本地构建请先配置 `local.properties` 中的 `sdk.dir`，并保证能访问 GitHub 下载首次构建所需的 FFmpeg `n7.1` 源码头文件压缩包。

### 本地校验与打包

```sh
# 单元测试 + Android Lint + 构建 Debug 包
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

# 如在受限网络环境下构建，可启用阿里云镜像
./gradlew -PuseAliyun=true :app:assembleDebug
```

### 正式签名打包

提供 4 个签名环境变量后即可产出经 R8 混淆压缩并签名的 `app-release.apk`：

- `LUSOUND_KEYSTORE`：密钥库绝对路径（`.jks` / `.keystore`）
- `LUSOUND_STORE_PASSWORD`：密钥库密码
- `LUSOUND_KEY_ALIAS`：签名密钥别名
- `LUSOUND_KEY_PASSWORD`：私钥密码

```sh
./gradlew :app:assembleRelease
```

### GitHub Actions 自动签名分发

推送与 `app/build.gradle.kts` 中 `versionName` 一致的 `v*` 标签（例如 `v1.0.1`）后，[.github/workflows/release.yml](.github/workflows/release.yml) 会自动执行完整 CI 验证，并使用仓库配置的 Actions Secrets（`LUSOUND_KEYSTORE_BASE64` 等 4 项）签名产出正式安装包、调试包与 `SHA256SUMS-<版本>.txt` 发布至 GitHub Releases。

---

## 测试与质量保障

- **JVM 单元测试**：覆盖曲库合并去重、CUE 解析、FLAC/音频头嗅探、歌词与卡拉 OK 进度计算、专辑氛围色提取、音频流容错降级与状态机、Biquad 均衡器、频谱分析、QuickJS 插件运行时、数据库迁移 SQL 等核心模块，共 **30 个测试套件 / 130 项测试**。
- **静态检查**：Android Lint 检查 **0 错误 / 0 警告**（由 [.github/workflows/ci.yml](.github/workflows/ci.yml) 在每次推送与 PR 时强制校验）。
- **真机实测**：已在高分辨率全面屏真机（`1440×3168`, `360dp` 逻辑宽度）及 Android 17（API 37）模拟器完成冷启动（< 1s）、多平台发现/搜索、无损起播、切音质、全屏焦点隔离及液态玻璃自适应布局验证。

---

## 隐私与免责声明

1. **隐私最小化**：本应用不收集个人身份信息或上传本地音频文件；在线歌词及公开目录查询仅传递必要歌曲信息；外部脚本凭据或配置仅保存在应用私有存储，不会写入任何公开日志或版本仓库。
2. **版权声明**：本项目遵循 **GPL-3.0** 协议开源，仅作为本地及用户自配扩展的音乐播放器软件本身，与文中所提及的音乐平台及其服务没有任何隶属或合作关系。用户导入、使用任何第三方脚本时，请自行遵守当地法律法规及相关平台服务条款。

---

## 开源协议与致谢

- 本项目按 **[GNU General Public License v3.0](LICENSE)** 许可证开源分发。
- 界面设计与液态玻璃交互灵感致敬 **[Convx](https://github.com/cosmictaserdev-creator/Convx)**（GPL-3.0）。
- 感谢 **AndroidX Media3**、**FFmpeg**、**QuickJS / quickjs-kt**、**Kyant0 (`AndroidLiquidGlass` / `Backdrop`)**、**Elyes Mansour (`compose-floating-tab-bar`)**、**Coil**、**Room**、**OkHttp** 与 **Opencc4j** 等优秀开源项目；完整第三方声明见 [NOTICE](NOTICE) 与 [licenses](licenses)。
