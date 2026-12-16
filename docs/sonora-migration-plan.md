# LuSound 重构为 Sonora Android 完整改造方案

> **目标**：彻底推翻现有 LuSound 的「私有云（Subsonic / Jellyfin / Plex）+ NCM 解密 + LRCLIB/MusicBrainz」业务逻辑，复用现有 Android 底座与 Liquid Glass 渲染引擎，将项目全面改造为 **[ion-lgb/Sonora](https://github.com/ion-lgb/Sonora)** 的 Android 原生客户端。
>
> **工程基线**：
> - **产品标识与包名**：保持应用名称 `琉声 LuSound` 与包名 `app.lusound`（`applicationId`、`namespace` 及现有 `LUSOUND_*` 签名/发布配置均不变）。
> - **上游权威参考**：`ion-lgb/Sonora` `main` 分支 @ `d7f825e774dabd11d2f92d6514709b976262fdb1`（1:1 对齐数据模型、插件协议与 5 个公开平台目录逻辑）。

---

## 一、背景与可行性结论

### 1.1 为什么可行且性价比最高
- **UI 渲染资产高度契合**：当前仓库中占比约 **68%** 的 Kotlin 代码（`app/src/main/kotlin/com/convx/**`，共 59 个文件 / 8,029 行，见 [architecture.md](architecture.md)）是已经跑通的 **Android 原生 Liquid Glass 液态玻璃引擎**（Android 8–11 半透明降级、Android 12 实时模糊、Android 13+ AGSL 折射、悬浮导航栏、弹簧展开动效与列表回弹），与 Sonora 的 Apple Music Liquid Glass 视觉定位完全一致。
- **Android 底座已完备**：[app/build.gradle.kts](../app/build.gradle.kts) 已集成 AGP 9.3.0、Kotlin 2.3.21、Jetpack Compose、Media3 1.7.1、Room 2.8.4、OkHttp 5.3.2、Coil 3.3.0、WorkManager 2.10.0 与 GitHub Actions CI/Release 签名流水线，以及可靠的 SAF 目录持久化权限与同步机制（[DocumentTreeScanner.kt](../app/src/main/kotlin/app/lusound/library/DocumentTreeScanner.kt)、[FolderSyncWorker.kt](../app/src/main/kotlin/app/lusound/library/FolderSyncWorker.kt)）。
- **Sonora 模块边界清晰**：Sonora 上游拆分为 `SonoraCore`、`SonoraData`、`SonoraLibrary`、`SonoraLyrics`、`SonoraPlugins`、`SonoraAudioBridge`、`SonoraAudio` 与 `SonoraApp`，职责解耦，极易映射为 Android 单模块分层架构；其中纯 C11 编写的 `SonoraAudioBridge`（`sonora_ffmpeg.c` / `sonora_ffmpeg.h` + `stdatomic.h` 无锁 SPSC 环形缓冲）可直接通过 Android NDK/CMake 复用。
- **开源协议完全兼容**：Sonora（`GPL-3.0-or-later`）与当前 LuSound（[LICENSE](../LICENSE)，`GPL-3.0`）协议兼容，不存在许可证冲突。

### 1.2 为什么不采用 Swift for Android 直接编译
Sonora 仅 `SonoraCore`、`SonoraLyrics` 与 `CueSheetParser` 为无平台依赖的纯 Swift 代码（体量较小，重写为 Kotlin 成本极低）；而占主体的 `SonoraPlugins`（依赖 `JavaScriptCore` / `CommonCrypto` / `Security`）、`SonoraAudio`（依赖 `AVAudioEngine` / `Accelerate`）及 `SonoraApp`（依赖 `SwiftUI` / `AppKit`）深度绑定 Apple 生态。采用 **Kotlin + Jetpack Compose + QuickJS + Media3（按需挂载 NDK C11 FFmpeg）** 是最稳健、维护成本最低的原生方案。

### 1.3 分发与合规说明
- **严格保持与 Sonora 一致的合规边界**：应用主体不内置任何受版权保护的在线音频流接口、付费密钥或 DRM 绕过机制；所有在线流均由用户自行导入的第三方 `.js` 音源脚本在本地沙盒中解析。
- **分发渠道**：由于支持动态加载并执行外部 `.js` 脚本，该架构**不适合上架 Google Play**，适合延续当前仓库的 **GitHub Releases 签名 APK** 分发方式。

---

## 二、现有代码资产处置清单（留 / 删 / 改 / 增）

基于当前仓库源码盘点（[architecture.md](architecture.md) 与 [app/build.gradle.kts](../app/build.gradle.kts)），改造处置如下：

### 2.1 直接保留与复用
| 资产范围 | 路径 | 复用说明 |
| :--- | :--- | :--- |
| **Convx Liquid Glass 渲染与动效引擎** | `app/src/main/kotlin/com/convx/**`（59 个文件） | 完整保留 `backdrop`、`floatingtabbar`、`shapes`、`PlayerSheetMotion`、`IosOverscroll`、`AppleTokens` 等 |
| **视觉壳与基础动效组件** | `app/src/main/kotlin/app/lusound/ui/` 下的 [Glass.kt](../app/src/main/kotlin/app/lusound/ui/Glass.kt)、[LuSoundTheme.kt](../app/src/main/kotlin/app/lusound/ui/LuSoundTheme.kt)、[SurfaceComponents.kt](../app/src/main/kotlin/app/lusound/ui/SurfaceComponents.kt)、[PlayerTransition.kt](../app/src/main/kotlin/app/lusound/ui/PlayerTransition.kt)、[PlayerArtworkCarousel.kt](../app/src/main/kotlin/app/lusound/ui/PlayerArtworkCarousel.kt)、[PlayingBars.kt](../app/src/main/kotlin/app/lusound/ui/PlayingBars.kt) | 直接复用材质、动画与玻璃组件，按 Sonora 页面重构业务容器 |
| **SAF 权限与后台目录同步机制** | [DocumentTreeScanner.kt](../app/src/main/kotlin/app/lusound/library/DocumentTreeScanner.kt)、[FolderSyncWorker.kt](../app/src/main/kotlin/app/lusound/library/FolderSyncWorker.kt)、[FolderDiscovery.kt](../app/src/main/kotlin/app/lusound/library/FolderDiscovery.kt) | 保留 SAF 持久化目录授权与后台同步调度，内部扫描逻辑改造成支持 CUE 分轨 |
| **音频技术参数与内嵌歌词工具** | [FlacStreamInfo.kt](../app/src/main/kotlin/app/lusound/library/FlacStreamInfo.kt)、[EmbeddedLyrics.kt](../app/src/main/kotlin/app/lusound/metadata/EmbeddedLyrics.kt) | 阶段 A 本地元数据提取复用，阶段 B 可由 FFmpeg 探测统一接管 |
| **构建与发布基础设施** | [build.gradle.kts](../build.gradle.kts)、[settings.gradle.kts](../settings.gradle.kts)、`.github/workflows/*`、`app.lusound` 包名与 `LUSOUND_*` 签名配置 | 保留构建、单元测试、Lint 与 GitHub Releases 签名自动发布流水线 |
| **本地安全不变量与繁简规范化** | `LibraryReconciliation` / `FileIdentity` 核心规则、`opencc4j` | 保留未挂载卷保护、扫描失败不删库、`identityKey` 去重隐藏等不变量，以及 `opencc4j` 繁简规范化（用于搜索与跨源歌词匹配） |

### 2.2 彻底删除（100% 移除原有业务）
| 待删模块 / 文件 | 路径 | 说明 |
| :--- | :--- | :--- |
| **私有云客户端与存储** | `app/src/main/kotlin/app/lusound/cloud/*`（12 个文件）及 [ServerSettings.kt](../app/src/main/kotlin/app/lusound/ui/ServerSettings.kt) | 100% 移除 Navidrome/Subsonic、Jellyfin、Plex、`CredentialVault`、`ServerDatabase` 等，不保留兼容代码 |
| **NCM 流式解密** | `app/src/main/kotlin/app/lusound/ncm/*`（4 个文件） | 100% 移除 `NcmContainer`、`NcmDataSource`、`NcmFile`、`NcmImport` |
| **旧在线元数据与手动编辑** | [MetadataApi.kt](../app/src/main/kotlin/app/lusound/metadata/MetadataApi.kt)、[MetadataWorker.kt](../app/src/main/kotlin/app/lusound/metadata/MetadataWorker.kt)、[MetadataEditorSheet.kt](../app/src/main/kotlin/app/lusound/ui/MetadataEditorSheet.kt)、[MetadataSettings.kt](../app/src/main/kotlin/app/lusound/ui/MetadataSettings.kt) | 100% 替换为 Sonora 的跨源歌词匹配与封面缓存策略（仅保留 `opencc4j` 繁简规范化能力） |
| **旧库迁移与测试** | `TrackSourceMigration`、`TrackIdentityMigration`、`TrackQualityMigration` 及对应 `cloud/`、`ncm/`、旧迁移单测/仪器测试 | 启用全新 `sonora.db`（v1 起步），不再保留旧 `lusound.db` 历史迁移 |
| **冗余 Gradle 依赖** | [app/build.gradle.kts](../app/build.gradle.kts) 中的 `org.jellyfin.sdk:jellyfin-core`、`org.slf4j:slf4j-nop`、`com.squareup.retrofit2:retrofit`、`com.squareup.retrofit2:converter-kotlinx-serialization` | 统一使用 `OkHttp` + `kotlinx.serialization` |

### 2.3 新增与重构引入
- **引入 QuickJS 运行时**：采用 Maven 预编译的 `io.github.dokar3:quickjs-kt`（v1.1.3，提供 Android 与 JVM 双平台产物）替代 macOS `JavaScriptCore`，支撑 `globalThis.lx` v2 与开放目录插件沙盒。
- **新增核心业务包**：`core/`、`data/`、`plugins/`、`lyrics/`、`library/`、`audio/`、`ui/`（含 `cpp/` 阶段 B NDK FFmpeg 桥接）。

---

## 三、目标架构与模块映射

继续保持单一 Gradle 模块 `:app`（避免无谓的多模块构建开销），在代码层严格遵循单向依赖边界：

```mermaid
flowchart TD
    UI["ui/ (Compose + com/convx Liquid Glass)"] --> VM["State / ViewModels"]
    VM --> Data["data/ (Room WAL + FTS4 + ArtworkCache)"]
    VM --> Library["library/ (SAF + MediaStore + CUE)"]
    VM --> Plugins["plugins/ (QuickJS 沙盒 + 平台目录)"]
    VM --> Lyrics["lyrics/ (LrcParser + LyricsCoordinator)"]
    VM --> Audio["audio/ (MediaController + EQ/FFT 状态)"]
    Audio --> Service["PlaybackService (MediaSessionService)"]
    Service --> Resolver["PluginResolvingDataSource"]
    Resolver --> Plugins
    Service --> DSP["EqAudioProcessor & SpectrumAudioProcessor"]
    Service -. "阶段 B (NDK)" .-> FFmpeg["cpp/ SonoraAudioBridge (FFmpeg C11)"]
    Library --> Data
    Plugins --> Core["core/ (纯 Kotlin 领域模型与协议)"]
    Data --> Core
    Library --> Core
    Lyrics --> Core
    Audio --> Core
```

### Sonora 模块 → Android 包映射表

| Sonora 模块 | Android 目标位置 | 核心职责 |
| :--- | :--- | :--- |
| `SonoraCore` | `core/model/`、`core/contract/` | 纯 Kotlin 领域模型（`Track`、`AudioQuality`、`Playlist`、`PluginManifest`、`LyricDocument`、`EqualizerState` 等）与 `AudioStreamResolver` / `MusicCatalogProvider` 协议接口 |
| `SonoraData` | `data/` | Room 数据库（SQLite WAL + `@Fts4` 全文检索）、迁移、设置 KV 存储、SHA-256 封面磁盘缓存 |
| `SonoraLibrary` | `library/` | SAF 监控文件夹、MediaStore 扫描、`CueSheetParser`（编码探测与整轨区间切分）、音频元数据/内嵌封面提取 |
| `SonoraLyrics` | `lyrics/` | `LrcParser`（逐行/逐字/双语翻译/罗马音）与 `LyricsCoordinator`（本地与跨源歌词协同） |
| `SonoraPlugins` | `plugins/` | `quickjs-kt` 单线程沙盒、5 项原生桥接（环境/网络/加密/Zlib/Buffer）、`LXCustomSourceRuntime`、`SonoraJSCatalogRuntime`、`LXPlatformCatalogProvider`、`LXPlaylistCatalogExtension`、`PluginManager` |
| `SonoraAudio` | `audio/` | `PlaybackService` (`MediaSessionService`)、播放状态/队列持久化与恢复、`PluginResolvingDataSource`、可选 LRU 播放缓存、`QualitySwitchCoordinator`、10 段 Biquad EQ 与 32 段 FFT `AudioProcessor` |
| `SonoraAudioBridge` | `app/src/main/cpp/`（阶段 B） | NDK CMake 编译 Sonora `sonora_ffmpeg.c`/`.h` + 裁剪版 FFmpeg，通过 `AVIOContext` 适配 Android SAF `fd` |
| `SonoraApp` | `ui/` + `com/convx/**` | 移动端 Liquid Glass 界面：3+1 悬浮导航（主页/资料库/设置 + 独立搜索按钮）、插件中心、全屏流光沉浸歌词与音质/EQ/队列弹窗 |

---

## 四、核心子系统详细技术方案

### 4.1 数据层（`data/`）— 全新 `sonora.db`（对齐 Sonora V2 Schema）

使用 Room 2.8 新建数据库文件 **`sonora.db`**（`version = 1` 起步），完整实现 Sonora 的 8 张表结构（启用 `PRAGMA journal_mode = WAL` 与外键约束）：

- **覆盖升级迁移策略**（因保留 `app.lusound` 包名）：老用户覆盖安装后首次启动时，清理旧版 `lusound.db`（含 `-wal`/`-shm`）及旧 `playback-state.json`，同时自动读取系统已持久化的 `contentResolver.persistedUriPermissions`，将其中的目录权限自动导入新表 `watched_folders` 并触发一次后台/前台重扫，实现本地授权文件夹零感知续接。

1. **`tracks`**：统一管理本地单曲（`LOCAL`）、CUE 分轨（`CUE`）与在线插件曲目（`REMOTE_PLUGIN`）。
   - 核心字段：`id`、`title`、`artist`、`album`、`albumArtist`、`genre`、`year`、`trackNumber`、`discNumber`、`durationSec`、`sourceKind`、`sourceKey`（`local` / `wy` / `tx` / `kw` / `kg` / `mg` / 插件 ID）、`remoteId`、`fileUri`、`cueFileUri`、`cueStartTime`、`cueEndTime`、`fileModifiedAt`、`fileSize`、`artworkPath`、`artworkUrl`、`embeddedLyrics`、`codec`、`sampleRate`、`bitDepth`、`bitrateKbps`、`availableQualitiesJson`、`dateAdded`、`isFavorite`、`extraMetadataJson`。
2. **`tracks_fts`**：Room `@Fts4` 虚拟表（映射 `title`、`artist`、`album`、`genre`，`unicode61` 分词，兼容 Room 2.8.4 与 Android API 26+ 内置 SQLite），支持中英文毫秒级检索。
3. **`playlists`**：本地歌单与远端同步歌单（含 `remoteSourceKey`、`remotePlaylistId`、`remoteShareUrl`、`autoSync`、`lastSyncedAt`）。
4. **`playlist_items`**：歌单条目关联与 `sortOrder`、`addedAt`（外键 `ON DELETE CASCADE`）。注意：若支持同一歌单内重复曲目，延续 LuSound 的 `(playlistId, position)` 联合主键设计或独立条目 ID，避免排序时触发瞬时主键冲突。
5. **`watched_folders`**：SAF 授权目录（`id`、`treeUri`、`displayName`、`lastScannedAt`、`trackCount`）。
6. **`installed_plugins`**：已安装插件记录（`id`、`kind`、`metadataJson`、`filePath`、`isEnabled`、`isPrimaryStreamSource`、`capabilitiesJson`、`installedAt`、`lastError`）。
7. **`play_history`**：播放历史（`id`、`trackId`、`playedAt`，按时间倒序索引）。
8. **`app_settings`**：KV 配置表（默认音质、自动降级策略、主题模式、10 段 EQ 状态、Media3 LRU 播放缓存开关与上限）。

**封面缓存（`ArtworkCache`）**：延续 Coil 3 磁盘与内存缓存，同时对本地音频提取的封面字节流按 SHA-256 哈希去重落盘，避免重复存储同一张专辑封面。

---

### 4.2 插件沙盒与混合音源（`plugins/`）

Android 没有系统级 `JavaScriptCore`，采用 Maven 预编译的 Kotlin QuickJS 绑定 **`io.github.dokar3:quickjs-kt`（v1.1.3，同时提供 Android 与 JVM 产物）** 1:1 复刻 Sonora 插件运行时，使 Phase 2 无需配置 NDK 且可在纯 JVM 单测与 CI 中直接跑通真实 JS 插件沙盒测试：

1. **单线程调度模型（复刻 `vmQueue`）**：
   - 每个插件实例独占一个单线程 `ExecutorService` / 单线程 Coroutine `Dispatcher`。
   - 所有脚本加载、事件触发、定时器（`setTimeout`/`clearTimeout`）及网络响应回调必须串行投递到该线程执行，杜绝并发访问 `JSContext` 导致 Native 崩溃。
2. **基础运行时环境（`JSRuntimeEnvironment`）**：
   - 注入 `globalThis.global` / `window` 别名、`console.{log,info,warn,error}`（转发至 `PluginDiagnosticLog`）、`setTimeout`/`clearTimeout`（延迟上限 24 小时防溢出）、`atob`/`btoa`、`TextEncoder`/`TextDecoder`、`URLSearchParams`。
3. **LX Music v2 原生桥接（`globalThis.lx`）与沙盒安全限制**：
   - **Buffer（`JSBufferBridge`）**：实现 `Buffer.from` / `bufToString`（`utf8`/`base64`/`hex`/`latin1`）与 `Uint8Array` 转换。
   - **Crypto（`JSCryptoBridge`）**：基于 JDK `MessageDigest` / `Cipher` / `SecureRandom` 提供 `md5`、`randomBytes`、`aesEncrypt`/`aesDecrypt`（CBC/ECB/CTR）、`rsaEncrypt`。
   - **Zlib（`JSZlibBridge`）**：基于 `java.util.zip` 提供 `inflate`/`deflate`（含 gzip）。
   - **Network（`JSNetworkBridge`）**：将 `lx.request(url, options, callback)` 桥接至共享 `OkHttpClient`（支持 method、headers、json/form body、timeout，并返回取消函数）。严格限制仅允许 `http`/`https` 协议，强制单次请求超时、并发上限与响应体大小上限，且不向 JS 暴露任何本地文件系统 API。
   - **事件协议**：完整实现 `lx.on`、`lx.send('inited', ...)`（提取插件声明的支持平台、音质及能力）与 `lx.send('updateAlert', ...)`（弹出远程更新提示并支持从合法 `http`/`https` 链接更新）。
   - **导入方式**：同时支持「系统 SAF 文件选择器导入本地 `.js` 脚本」与「URL 在线导入」。
4. **目录运行时与内置公开平台目录**：
   - 移植 `SonoraJSCatalogRuntime`（开放 JS 目录插件协议）与 `SourceMetadataParser`（解析脚本头部 `@name` / `@version` / `@author` / `@homepage` 等元数据）。
   - 移植 `LXPlatformCatalogProvider`（`wy`/`tx`/`kw`/`kg`/`mg` 公开搜索、歌词获取、跨源歌词补全，可配合 `opencc4j` 做繁简规范化匹配）与 `LXPlaylistCatalogExtension`（歌单广场、标签分类、分享链接解析导入与定时/手动同步）。
   - **严格保持协议边界**：内置目录仅查询公开曲目元数据、歌单与歌词；实际音频流地址只在播放时由用户启用的 LX 插件实时解析，**过期流地址永不落库**。

---

### 4.3 本地资料库与 CUE 分轨（`library/`）

- **扫描入口与权限边界**：
  - 保留 LuSound 的 **SAF 监控文件夹（`ACTION_OPEN_DOCUMENT_TREE` + `takePersistableUriPermission`）** 与 **MediaStore** 双入口。
  - **关键平台适配与双源去重**：Android 11+ Scoped Storage 下，MediaStore 无法读取 `.cue` 与同目录旁置 `.lrc` 文件；因此 CUE 分轨与同目录 `.lrc` 扫描统一依赖用户授权的 SAF 监控文件夹。延续现有 `identityKey` 去重隐藏机制：当同一音频同时被 MediaStore 与 SAF 扫到时优先展示 SAF 版本；若整轨音频已被 SAF 内的 `.cue` 拆分为分轨，则自动隐藏对应的 MediaStore 单体整轨条目。
  - 延续 LuSound 既有数据安全不变量：仅在完整扫描成功后按来源做差集清理；权限失效、未挂载卷或扫描异常时一行都不删。
- **`CueSheetParser` 移植**：
  - 完整平移字符编码自动探测（`UTF-8` / `GB18030` / `Shift-JIS`）。
  - 支持 `FILE` 字段指向 `.wav` 时自动匹配同目录下同名 `.flac` / `.ape` / `.wv` / `.m4a` 等实际音频文件。
  - 解析 `PERFORMER` / `TITLE` / `INDEX 01` 生成 `TrackSourceKind.CUE` 分轨条目，并计算相邻曲目的 `cueStartTime` 与 `cueEndTime`；若整轨音频已被有效 `.cue` 拆分，则隐藏或跳过无分割的单体整轨条目避免重复。
- **元数据与封面提取**：
  - 阶段 A：使用 Android `MediaMetadataRetriever` 结合现有 [FlacStreamInfo.kt](../app/src/main/kotlin/app/lusound/library/FlacStreamInfo.kt)、[EmbeddedLyrics.kt](../app/src/main/kotlin/app/lusound/metadata/EmbeddedLyrics.kt) 提取基础标签、采样率、位深、内嵌封面与歌词。
  - 阶段 B：接入 `sonora_probe_metadata` 后，统一接管全格式（含 `APE` / `WavPack` / `AIFF` / `Opus` / `DSD`）精确探测。

---

### 4.4 音频引擎（`audio/`）— 两阶段演进方案

为兼顾快速跑通产品闭环与发烧级无损支持，音频引擎分两阶段落地：

#### 阶段 A：Media3 增强引擎（优先交付完整体验）
1. **后台服务与恢复**：复用并改造 [PlaybackService.kt](../app/src/main/kotlin/app/lusound/playback/PlaybackService.kt)（`MediaSessionService`）与 [PlaybackRestoration.kt](../app/src/main/kotlin/app/lusound/playback/PlaybackRestoration.kt)（音频焦点、耳机断开暂停、锁屏媒体控制、进程重启静默恢复队列与进度）。
2. **动态流地址解析与可选轻量播放缓存**：实现 `PluginResolvingDataSource`（识别如 `sonora-remote://<sourceKey>/<remoteId>?q=<quality>`），在 Media3 加载瞬间调用 `PluginManager.resolveStream`，支持带自定义 HTTP Headers 播放。配合可选的轻量 Media3 `SimpleCache`（LRU 策略，默认上限 `256MB`，可在设置中开启/关闭及一键清空；缓存键按逻辑曲目与音质映射而非变化 URL），仅缓存已播放片段以减少切歌/拖动重复请求，**过期流地址永不落库，且不提供离线下载或导出音频文件**。
3. **CUE 区间播放与无缝切换**：利用 Media3 `MediaItem.ClippingConfiguration` 设置精确 `startPositionMs` / `endPositionMs`，配合 ExoPlayer 原生 Gapless 播放实现无停顿切轨。
4. **同位置无缝切换音质（`QualitySwitchCoordinator`）**：支持 `128k` / `320k` / `FLAC` / `FLAC 24bit` / `Hi-Res` / `Atmos` / `Master` 切换；切换时记录当前进度，若目标音质不可用或插件返回空/无效 URL 且开启自动降级，自动回落到次高可用音质，重载后恢复到原位置播放。
5. **10 段参数均衡器（`SonoraEqAudioProcessor`）**：在 Media3 管线中实现 `BaseAudioProcessor`，内置 10 个级联二阶 IIR Biquad 滤波器（32Hz–16kHz，±12dB，含 Preamp 与 7 组预设），不依赖表现参差不齐的 Android 系统 `Equalizer` API。
6. **实时 32 段频谱（`SpectrumAudioProcessor`）**：在 `AudioProcessor` 中对输出 PCM 做 Hann 加窗 + 1024 点 Radix-2 FFT + 32 段对数频带能量合并与指数平滑（上升 `0.55` / 衰减 `0.22`），约 30fps 推送至 UI `StateFlow`。

#### 阶段 B：NDK 接入 `SonoraAudioBridge`（补齐发烧全格式）
1. **直接复用 C11 源码**：将 Sonora 的 `Sources/SonoraAudioBridge/sonora_ffmpeg.c` 与 `sonora_ffmpeg.h` 引入 `app/src/main/cpp/`，配套裁剪仅保留音频解码器与解复用器的 FFmpeg（`libavformat`、`libavcodec`、`libswresample`、`libavutil`），补齐 `APE`、`WavPack`、`AIFF` 与 `DSD (DSF/DFF)` 原生解码。
2. **SAF `content://` 零拷贝适配**：Android 无法直接将 `content://` URI 路径传给 `avformat_open_input`。在 JNI 层通过 `ContentResolver.openFileDescriptor(uri, "r")` 取得文件描述符 `fd`，在 C 层封装自定义 `AVIOContext`（`read_packet` / `seek` 回调），即可在不产生任何明文临时文件的情况下直接解码 SAF 文件与 CUE 区间寻址。
3. **接入 Media3**：通过自定义 `AudioRenderer` 或 `Extractor` 挂载在同一个 `PlaybackService` 下，保留阶段 A 全部系统媒体控制、EQ 与频谱能力。

---

### 4.5 歌词系统（`lyrics/`）

完整平移 Sonora 的 `LrcParser` 与 `LyricsCoordinator`：
- **格式支持**：标准 `[mm:ss.xx]` / `[mm:ss.xxx]` 逐行 LRC、逐字时间轴解析为 `LyricWord`、双语翻译（`tlyric`）与罗马音（`rlyric`）按时间戳合并。
- **四级加载优先级**：
  1. 音频文件内嵌歌词；
  2. 同目录同名 `.lrc` 文件（SAF 目录内）；
  3. 曲目所属在线平台同步歌词；
  4. 跨平台按「歌名 + 艺人」自动补全的时间轴歌词。
- **交互能力**：支持 `offsetMs` 时间轴偏移微调、二分查找当前高亮行与行内进度比例、点击歌词行跳转到对应位置播放。

---

### 4.6 Liquid Glass 移动端 UI（`ui/`）

全面复用 `com/convx/**` 的 `LayerBackdrop`、`Lens`、`FloatingTabBar`、`PlayerSheetMotion`、`IosOverscroll` 以及 [ConvxNavigation.kt](../app/src/main/kotlin/app/lusound/ui/ConvxNavigation.kt) 的 Apple Music 液态玻璃排布，将 Sonora 功能适配为手机单手操作直觉的界面：

- **底部悬浮导航（主胶囊 3 Tab + 右侧独立搜索按钮）+ 上方悬浮迷你播放条**：
  1. **主页（`DiscoverHome`）**：在线歌单广场（平台切换、热门标签筛选、双列液态玻璃卡片）、顶部「激活音源状态胶囊（点击直接跳转插件中心）」与「导入歌单」弹窗（支持粘贴分享链接解析导入并开启自动同步）。
  2. **资料库（`Library`）**：分段入口涵盖 Sonora 全部分类——`最近添加`、`艺人`、`专辑`、`歌曲`、`无损与 CUE`、`我喜欢的音乐`、`我的歌单（区分本地与远端自动同步）`、`播放历史`。
  3. **设置与插件（`Settings`）**：
     - **插件中心（设置一级入口 + 主页胶囊直达）**：支持本地 `.js` 文件选择器导入与 URL 在线导入、查看已安装 LX 音源与目录插件、启停开关、设为主音源、查看支持平台/音质矩阵、插件 `updateAlert` 更新提醒与实时诊断日志面板。
     - **常规与音频设置**：监控文件夹管理（SAF 添加/立即扫描/移除）、默认音质与自动降级开关、Media3 LRU 播放缓存开关/上限与一键清空、外观模式（跟随系统/浅色/深色）。
  4. **独立圆形搜索按钮（`standaloneTab("search")`）**：实时聚合本地 FTS4 曲库与多平台公开搜索/自定义目录插件，展示音质徽章（`HR` / `SQ` / `HQ` / `DSD`）与所属平台标签。
- **全屏播放器与沉浸歌词**（改造自现有 [PlayerScreen.kt](../app/src/main/kotlin/app/lusound/ui/PlayerScreen.kt)）：
  - **动态专辑流光（`AlbumAuraExtractor`）**：提取封面主色调驱动全屏流光背景，确保高对比度文字可读性。
  - **沉浸歌词视图**：当前行居中放大高亮、逐字平滑染色、双语/罗马音副行展示、非活跃行柔化、点击任意行跳播、底部可切换显示 32 段实时频谱可视化。
  - **功能弹窗（BottomSheet）**：音质切换面板（选择后同位置无缝切换）、10 段均衡器面板（预设切换 + 10 频段滑块 + Preamp）、待播队列抽屉（复用 [PlayerQueueSheet.kt](../app/src/main/kotlin/app/lusound/ui/PlayerQueueSheet.kt)）。
- **明确不引入桌面悬浮歌词**：不申请 `SYSTEM_ALERT_WINDOW` 悬浮窗权限，聚焦 App 内全屏流光沉浸歌词与系统媒体通知栏控制，避免厂商后台保活与权限适配负担。

---

## 五、分阶段实施路线与验收标准

每个阶段完成后均需保证主线可构建、自动化测试通过且不破坏既有基础能力，并向用户汇报验收后再进入下一阶段。通用验证命令：

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

| 阶段 | 核心交付物 | 验收标准 |
| :--- | :--- | :--- |
| **Pre-Phase 0：Git 基线留档与分支准备** | 整理提交当前 `main` 上的未提交改动并创建旧版 LuSound 保留点（分支/tag）；基于此切出重构分支 `feat/sonora-migration` | 工作区干净、旧版 LuSound 可随时回溯，`feat/sonora-migration` 就绪 |
| **Phase 0：清场与骨架重建** | 100% 删除 `cloud/*`、`ncm/*`、旧 `metadata/*` 与冗余依赖；保持 `app.lusound` 标识；建立 `core/` 与 `sonora.db`（v1，8 表 + `@Fts4`），实现旧 `lusound.db` / `playback-state.json` 清理与 `persistedUriPermissions` 自动导入 | 上述构建与 Lint 命令通过，空壳 Liquid Glass 3+1 导航框架可冷启动 |
| **Phase 1：本地曲库 + CUE + 歌词** | 迁移 `CueSheetParser`、重构 SAF/MediaStore 双入口扫描与 `identityKey` 去重隐藏、移植 `LrcParser` 与 `ArtworkCache` | JVM 单测覆盖 CUE 多编码分轨、`.wav`→`.flac` 映射、双源去重、FTS4 中文搜索与增强 LRC 解析；设备端可扫入本地无损/CUE 并浏览资料库 |
| **Phase 2：QuickJS 沙盒与 LX v2 协议** | 集成 `io.github.dokar3:quickjs-kt`（v1.1.3）与单线程调度；实现 Environment / Network（仅 http/https+限流超时）/ Crypto / Zlib / Buffer 桥接；完成 `LxCustomSourceRuntime`、`SonoraJsCatalogRuntime`、`PluginManager`（本地+URL 导入） | JVM 自动化测试跑通 Sonora 示例插件（`demo-lx-source.js`、`demo-catalog-plugin.js`）及全部协议/安全边界用例 |
| **Phase 3：多平台公开目录与歌单广场** | 1:1 对齐上游移植 `LxPlatformCatalogProvider` 与 `LxPlaylistCatalogExtension`；打通聚合搜索、歌单广场、分享链接导入歌单与同步、跨源歌词补全（配合 `opencc4j` 繁简规范化） | `MockWebServer` JVM 单测覆盖各平台解析与异常降级；设备端可浏览歌单广场、导入并同步歌单 |
| **Phase 4：Media3 音频增强与 DSP** | 接入 `PluginResolvingDataSource`、可选 Media3 LRU 播放缓存（256MB 默认上限）、`QualitySwitchCoordinator`、Media3 CUE `ClippingConfiguration`、`SonoraEqAudioProcessor`（10 段 EQ）与 `SpectrumAudioProcessor`（32 段 FFT） | 在线曲目流式播放与缓存正常；切换音质保留进度且支持自动降级；EQ 与实时频谱生效；CUE 区间起止与 Seek 准确 |
| **Phase 5：Liquid Glass 全界面打磨** | 完善 `FloatingTabBar` 3+1 导航各页面、动态流光沉浸歌词、音质/EQ/队列弹窗与系统媒体控制（无桌面悬浮歌词） | 完成深浅模式、小屏与大字体适配、后台播放与进程重启状态恢复的真机端到端验证 |
| **Phase 6（可选发烧扩展）：NDK FFmpeg** | 配置 CMake + Android NDK，引入 Sonora `sonora_ffmpeg.c`/`.h` 与音频裁剪版 FFmpeg，实现 SAF `fd` `AVIOContext` 并接入 Media3 | 真机原生无损播放 `APE` / `WavPack` / `DSD (DSF/DFF)`，全格式高解析标签与内嵌封面探测准确 |

---

## 六、已确认设计决策清单

以下设计决策已在对齐阶段全部确认，可直接作为各阶段开发的权威约束：

- [x] **1. 产品名称与包名**：保留应用名 `琉声 LuSound` 与 `app.lusound`（`applicationId`、`namespace` 及 `LUSOUND_*` 签名配置不变），仅内部全面重构为 Sonora 架构。
- [x] **2. 覆盖升级与旧数据迁移**：启用全新数据库 `sonora.db`（v1 起步，8 表 + `@Fts4`）并清理旧 `lusound.db` 与旧 `playback-state.json`；首次启动时自动把系统已持久化的 SAF 目录权限导入 `watched_folders` 并触发重扫。
- [x] **3. 旧功能移除边界**：100% 移除私有云（Subsonic / Jellyfin / Plex）、NCM 解密与旧元数据手动编辑/LRCLIB/MusicBrainz；仅保留底层本地数据安全不变量（未挂载卷保护、扫描失败不删库、`identityKey` 去重）及 `opencc4j` 繁简规范化。
- [x] **4. 上游权威参考**：以 `ion-lgb/Sonora` `main`（@ `d7f825e774dabd11d2f92d6514709b976262fdb1`）为权威参考源，1:1 对齐数据模型、插件协议与 5 个公开平台目录逻辑。
- [x] **5. QuickJS 集成方案**：使用 Maven 预编译 Kotlin QuickJS 绑定 `io.github.dokar3:quickjs-kt`（v1.1.3，Android + JVM 双平台产物），Phase 2 无需 NDK 即可在 JVM 单测与 CI 中跑通真实 JS 沙盒测试。
- [x] **6. 插件导入与沙盒边界**：同时支持本地 `.js` SAF 文件选择器导入与 URL 在线导入（含 `updateAlert` 提示）；`lx.request` 仅限 `http`/`https`，强制超时、并发与响应体上限，不暴露本地文件系统 API。
- [x] **7. 音频引擎分阶段策略**：先完成 Phase 4（Media3 + 10 段 Biquad EQ / 32 段 FFT + CUE `ClippingConfiguration`），再在 Phase 6 引入 NDK FFmpeg 补齐 `APE / WavPack / AIFF / DSD`。
- [x] **8. 在线音频缓存边界**：流式播放 + 可选轻量 Media3 LRU 播放缓存（默认 256MB，可在设置中开关与清空）；过期流地址永不落库，不提供离线下载或导出音频文件。
- [x] **9. 本地曲库扫描模式**：保留 MediaStore + SAF 监控目录双入口，并延续 `identityKey` 去重隐藏机制（双源冲突优先 SAF；整轨已被 SAF `.cue` 拆分时自动隐藏 MediaStore 单体整轨）。
- [x] **10. 桌面悬浮歌词**：不包含 `SYSTEM_ALERT_WINDOW` 桌面悬浮歌词，聚焦 App 内全屏流光沉浸歌词与系统媒体通知控制。
- [x] **11. 底部导航架构**：复用现有 `ConvxNavigation` 的 `FloatingTabBar` 3+1 布局——主胶囊 3 Tab（主页 / 资料库 / 设置，插件中心为设置一级入口并可从主页顶部胶囊直达）+ 右侧独立 `standaloneTab("search")` 圆形搜索按钮 + 上方悬浮迷你播放条。
- [x] **12. Git 分支与基线处理**：先整理提交当前 `main` 未提交改动并打旧版留档点，再切出 `feat/sonora-migration` 分支推进改造。
- [x] **13. 交付与验收节奏**：按 Phase 0 → Phase 5 逐阶段推进，每阶段通过 `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` 并汇报验收后再进入下一阶段。
