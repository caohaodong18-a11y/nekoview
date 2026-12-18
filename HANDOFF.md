# 喵映 · Nekoview — 项目技术总文档与交接手册（HANDOFF）

> 更新时间：2026-12-19 ｜ 当前主线版本：**`v1.0.1`**（`versionCode = 13`）
> 本文档用于新对话快速无缝接棒，涵盖技术选型、架构地图、已验证实测数据、发版/签名机制与当前待修问题。

---

## 一、项目基本信息与构建发版

- **项目名称**：喵映 · Nekoview
- **包名**：`io.nekoview.player`（Debug 构建为 `io.nekoview.player.debug`）
- **本地路径**：`~/projects/nekoview`
- **GitHub 仓库（Public / GPL-3.0）**：`https://github.com/caohaodong18-a11y/nekoview`
- **目标主设备**：OPPO Pad 3 Pro（`SM8650` / 骁龙 8 Gen 3 / Adreno 750 / Hexagon HTP V75 / `3000×2120 @ 144Hz` / Android 17 / 16KB 页对齐 / Vulkan 1.3）
- **CI/CD**：`.github/workflows/android-build.yml`
  - 自动下载并打包 **15 个官方 GLSL 着色器** 到 `app/src/main/assets/shaders/`
  - 运行全部 JVM 单元测试（`gradle :app:testDebugUnitTest`）
  - 构建 `arm64-v8a` Debug APK（`useLegacyPackaging = false`，未压缩直装 `.so`）
  - 使用 **`apksigner verify --print-certs`** 强校验固定签名
  - 使用 Python 解析 ELF64 `PT_LOAD` 强校验 **16KB 页对齐**（当前 **`11/11` 全部 `OK-16KB`**）
  - 推送 `v*` tag 时自动发布 GitHub Release（`app-arm64-v8a-debug.apk`，`72.79 MB`）
- **永久固定签名（关键）**
  - 本地私钥路径：`~/.nekoview-signing/nekoview-release.jks`（`chmod 600`，**未入库**）
  - GitHub Secrets：`NEKOVIEW_KEYSTORE_BASE64`、`NEKOVIEW_KEYSTORE_PASS`、`NEKOVIEW_KEYSTORE_ALIAS`
  - **V2 Signer SHA-256 指纹**：`3c6ac62d2883f628857c1038587aca06b936aad36dc2f1c482cbe5da280b087f`
  - ⚠️ **切忌使用 MT 管理器重签名**：重打包会破坏未压缩 `.so` 的 16KB 页对齐偏移，导致 Android 17 `dlopen` 报错 `.dynamic section header was not found`。直接下载 Release APK 覆盖安装即可。
- **Shizuku 抓日志注意**：在 Termux 中调用 `~/rish` 需加 `< /dev/null` 防止阻塞 stdin：
  ```bash
  timeout 8 ~/rish -c "logcat -b crash -d -t 80" < /dev/null
  ```

---

## 二、核心技术栈与依赖版本

定义于 `gradle/libs.versions.toml` 与 `app/build.gradle.kts`：

| 组件 | 版本 / 坐标 | 说明 |
| :--- | :--- | :--- |
| Gradle | `9.9.1` | 由 `gradle/actions/setup-gradle@v4` 托管 |
| AGP | `9.5.1` | 内置 Kotlin（根 `build.gradle.kts` 显式 pin `kotlin-android` `apply false` 锁定版本） |
| Kotlin | `2.4.21` | 与 `mpv-android-lib:0.2` 元数据匹配 |
| Compose BOM | `2026.09.00` | Material 3 + `material-icons-extended:1.7.8` |
| 主内核 `libmpv` | `io.github.abdallahmehiz:mpv-android-lib:0.2` | 自带 Vulkan / `gpu-next` / `libplacebo` / `libass` / HTTP2 `nghttp2`，16KB 对齐 |
| 第二内核 `Media3` | `androidx.media3:media3-exoplayer:1.11.0` + `media3-ui:1.11.0` | 双内核抽象位（原生杜比视界 + SmoothMotion 宿主演） |
| GPU 插帧库 | `com.github.Ivorisnoob.smoothmotion-android:smoothmotion-media3:0.1.0` & `smoothmotion-ui:0.1.0` | JitPack Apache-2.0，基于 `open-svpflow` OpenGL ES 3.2 逐块运动估计 + 补偿 |
| 网络与图片 | `okhttp:4.12.0`、`coil-compose:3.1.0`、`coil-network-okhttp:3.1.0` | HTTP 代理、网盘 API、海报墙与缩略图 |
| 序列化 | `kotlinx-serialization-json:1.9.0` | 原子 JSON 持久化媒体库与观看历史（无 Room/KSP 编译开销） |
| 二维码 | `com.google.zxing:core:3.5.3` | 纯 Java，用于夸克原生扫码登录 |
| SDK | `compileSdk = 37`, `targetSdk = 36`, `minSdk = 26` | ABI 限定 `arm64-v8a` |

> **关键 API 坑备忘**：
> - `mpv.propFlow<T>(...)` 在 `mpv-android-lib:0.2` 中发射的是 **可空 `T?`**，必须判空。
> - `SmoothMotion.install(player, context, config)` **必须在第一次 `player.prepare()` 之前调用**。
> - `smoothMotion.release()` **必须在 `player.release()` 之前调用**，且需先 `boundView?.unbindSmoothMotion()`。
> - `app/build.gradle.kts` 中已通过 `ndk` / `splits.abi` 仅打包 `arm64-v8a`。

---

## 三、架构与核心模块地图

```text
app/src/main/java/io/nekoview/player/
├── NekoviewApp.kt                  # 单例装配：AppPreferences, Quark/Baidu/WebDAV, DualSourceScraper, MediaLibraryStore, ShaderManager, LocalRangeProxyServer
├── MainActivity.kt                 # 自适应 4 Tab 外壳（手机 NavigationBar / 平板 NavigationRail + 品牌徽标）、SAF 视频/文件夹扫描
├── core/
│   ├── engine/
│   │   ├── PlayerEngine.kt         # 统一不可变 PlaybackState、PlayerKernel 枚举、PlayerEngine 接口
│   │   ├── MpvEngine.kt            # 主内核：gpu-next / Vulkan / libass / 15款 GLSL / HDR 色调映射 / 夜间压缩 / GPU 着色器磁盘缓存 / 秒开缓冲参数 / A-B 循环 / 帧步进
│   │   ├── Media3SmoothEngine.kt   # 第二内核：ExoPlayer 1.11.0 + SmoothMotion 0.1.0 (open-svpflow GPU MEMC)
│   │   └── FrameInterpolation.kt   # 纯函数分档插帧与物理刷新率调度器（OFF / MATCH_SOURCE / ×2 / ×3 / 60 / 90 / 120 + Oversample/Mitchell/Catmull-Rom）
│   ├── cloud/
│   │   ├── CloudProvider.kt        # 统一网盘抽象（CloudFileEntry / PlaybackStream / listDirectory / resolvePlaybackStream）
│   │   ├── QuarkDriveProvider.kt   # 夸克原画直链（Set-Cookie 保鲜、限速退避防 429、递归扫描）
│   │   ├── QuarkQrAuth.kt          # 夸克 uop.quark.cn 原生二维码扫码登录 + service_ticket 换 Cookie
│   │   ├── BaiduDriveProvider.kt   # 百度网盘原画直链（dlink + Range 0-0 5s 快速重定向探测）
│   │   ├── WebDavProvider.kt       # 通用 WebDAV / OpenList / Alist（纯正则 XML 解析，兼容 JVM 单测）
│   │   └── LocalRangeProxyServer.kt# 内置 127.0.0.1:0 多线程 HTTP Range 并发代理（默认 8 并发 × 1MB 分片，16MB 有界滑动窗口，403 无感续期，Cookie 原样透传）
│   ├── media/
│   │   ├── FilenameParser.kt       # 纯函数压制组/片名/年份/季集/分辨率/HDR/DV/编码/动漫判定
│   │   └── SubtitleMatcher.kt      # 同目录外挂字幕匹配打分（简日双语 > 简中 > 繁中，ASS/SSA > SRT > VTT）
│   ├── scraper/
│   │   ├── MediaScraper.kt         # Bangumi v0（免 Key + filter.type=[2] + 标题相似度重排 + 父目录兜底）+ TMDB（v3 Key / v4 Bearer 自动识别）
│   │   └── MediaLibraryStore.kt    # 原子 JSON 媒体库、多集聚合、搜索筛选、手动修正片名 replaceMetadata
│   ├── shaders/
│   │   └── ShaderManager.kt        # 15 个内置 GLSL 超分/锐化/色度上采样组合 + 自定义 GLSL 文件路径槽位
│   └── store/
│       └── AppPreferences.kt       # SharedPreferences 持久化（Cookie、WebDAV、TMDB、超分、色调映射、并发数、内核、插帧档位、历史记录）
└── ui/
    ├── theme/
    │   ├── Theme.kt                # 暗夜曜石 + 青紫粉极光配色
    │   └── NekoComponents.kt       # AuroraAmbientBackground, GlassSurface, NekoPillBadge, NekoviewBrandMark
    ├── home/HomeScreen.kt          # Spotlight 巨幕头图 + 四格快捷入口 + 16:10 宽屏继续观看 + 最近入库横滑墙
    ├── library/
    │   ├── LibraryScreen.kt        # 自适应海报墙 + 搜索筛选 + 详情弹窗（选集 + 编辑片名手动重刮）
    │   ├── SourcesScreen.kt        # 多源浏览（夸克原生扫码/网页/粘贴导入、百度 WebView、WebDAV）+ 缩略图 + 一键刮削
    │   └── SettingsScreen.kt       # 内核、插帧、超分全家桶、HDR 色调映射、并发线程数、TMDB、WebDAV、字幕字体
    └── player/
        ├── PlayerActivity.kt       # 双内核切换宿主、PiP、边缘防误触、蓝牙键盘快捷键、延迟挂载网盘字幕、Range 代理接入
        ├── PlayerGestures.kt       # 左亮度 / 右音量 / 横向 seek / 长按 2x 上滑锁定 / 双击 / 双指捏合缩放
        └── PlayerControls.kt       # 极光毛玻璃 HUD、三层缓冲进度轨、实时网速/缓冲秒数、侧边竖条、内核秒切胶囊、横滑功能栏
```

### 已内置 15 个 GLSL 着色器（CI 自动拉取并校验非空）
- **Anime4K v4.0.1**：`Clamp_Highlights`, `Restore_CNN_M`, `Restore_CNN_Soft_M`, `Restore_CNN_VL`, `Upscale_CNN_x2_M`, `Upscale_CNN_x2_VL`, `AutoDownscalePre_x2`, `AutoDownscalePre_x4`
- **通用神经网络 / 空间超分**：`FSRCNNX_x2_8-0-4-1`, `FSRCNNX_x2_16-0-4-1`, `FSR`, `SSimSuperRes`
- **轻量锐化 & 色度上采样**：`CAS`, `adaptive-sharpen`, `KrigBilateral`

### 单元测试（全部通过）
`FilenameParserTest`, `ShaderManagerTest`, `SubtitleMatcherTest`, `WebDavXmlParserTest`, `MediaLibraryStoreTest`, `BangumiMatcherTest`, `LocalRangeProxyServerTest`, `FrameInterpolationTest`

---

## 四、版本演进与真机实测关键数据

| 版本 | 核心里程碑 | 真机结论 / 关键发现 |
| :--- | :--- | :--- |
| `v0.1.0` | `libmpv` + Anime4K + 夸克直连 + Compose 双端 UI | `11/11` `[OK-16KB]` |
| `v0.2.0` | Bangumi/TMDB 海报墙 + 百度/WebDAV + 自动字幕 + HDR/夜间音效/AB循环 | 百度登录正常；夸克 WebView 误用 Electron UA 导致不显示扫码 |
| `v0.3.0` | 夸克原生扫码登录 (`QuarkQrAuth`) + 15 款 GLSL 超分全家桶 + Release 发版 | 夸克扫码 & 超分全家桶就绪；网盘起播偏慢 |
| `v0.4.0` | 秒开参数 + GPU 着色器缓存 + 延迟挂字幕 + 极光玻璃 UI 焕新 | UI 获主人认可；实测网速仅 80-100 KB/s（单连接限速）；《暗杀教室》刮偏 |
| `v0.5.0` | `LocalRangeProxyServer` 8 并发代理 + Bangumi `filter.type=[2]` 相似度重排 + 父目录兜底 + 手动重刮 | MT 重签破坏 16KB 偏移导致 `libmpv.so` 闪退 |
| `v0.5.1` | 永久固定签名 Keystore (GitHub Secrets) + `apksigner` 强校验 | 直接覆盖安装稳如老狗，网速与刮削明显改善 |
| `v0.6.0` | 分档插帧（`MATCH / ×2 / ×3 / 60 / 90 / 120`）+ `preferredDisplayModeId` 物理刷新率匹配 | `libmpv tscale` 仅时域消抖，非真光流/运动补偿 |
| `v0.7.0-rife` | 实验分支：`ncnn-20250916` (NDK r28c, `c++_static`) + `RIFE v4.6` Vulkan (`libneko_rife.so` 16KB OK) | **Adreno 750 真机实测**：`960×512` `~78 ms/帧`；`1280×720` **`Avg 133.3 ms / P95 137.74 ms / Min 129.4 / Max 139.3`**（纯 GPU 跑全量 RIFE 撞算力墙，tag 保留在 Releases） |
| `v0.8.0` | 移除 RIFE 实验包袱，正式接入 **`Media3 1.11.0 + SmoothMotion 0.1.0`** 双内核（`72.79 MB`） | 发现无声与果冻感问题 |
| `v0.9.1` | 接入 **`jellyfin-media3-ffmpeg-decoder:1.9.0+1`**（静态 `libffmpegJNI.so` 16KB OK）+ OkHttp 32 并发池 + Single-Flight 403 去重 + 120Hz 调度 | `Smooth` 音轨完美恢复；确认块光流在 24→60fps 下动漫果冻感仍高 |
| `v1.0.0` | 全量重写 **「赛博猫耳 × 拼接贴纸杂志风」UI** + 白昼/暗夜双主题 + HSV 自由调色台 + 歪头猫耳胶片进度条 + 重绘潮牌黑猫桌面图标 | UI 获主人高度认可 |
| `v1.0.1` | 修复白昼模式网盘目录对比度 + 多括号 `[字幕组][7月新番][番名][01]` 解析修复 + 中英双语拆分 & 严格相关性门槛刮削升级 | 12/12 `OK-16KB`，正式开源发布 |

---

## 五、当前已知问题与新对话优先排查清单

### 问题 1（高优）：切换到 `Smooth`（`Media3 + SmoothMotion`）模式没声音
**最高嫌疑根因（建议新对话优先按顺序实锤）**：
1. **缺少 FFmpeg / 软解音频解码器扩展**：AndroidX `media3-exoplayer` 默认**只支持系统 `MediaCodec` 自带音频格式**（AAC/MP3/PCM 等），绝大多数 MKV 番剧/电影使用的是 **`AC3 / E-AC3 / DTS / TrueHD / FLAC / OPUS / Vorbis`**，在 `Media3` 上会直接静默无声或报 `NO_EXCEEDS_CAPABILITIES` / `Decoder init failed`。
   - **解决方向**：
     - 接入 **`jellyfin-media3-ffmpeg-decoder`**（或官方 `media3-decoder-ffmpeg` 预编译 16KB `.so` AAR）；
     - 或者排查是否有 `AudioAttributes`（`USAGE_MEDIA` + `CONTENT_TYPE_MOVIE` + `handleAudioFocus = true`）及 `player.volume` 配置遗漏。
2. **排查第一步**：用 `~/rish` 抓取切到 `Smooth` 播同一个视频时的 `logcat`（过滤 `ExoPlayerImpl`, `MediaCodecAudioRenderer`, `TrackSelector`, `AudioSink`, `SmoothMotion`），确认到底是**无音频解码器**、**轨道未选中**还是**AudioFocus/音量问题**。

### 问题 2（高优）：`Smooth` 模式插帧观感不够理想
**重点排查点**：
1. **检查 `SmoothMotion` 实时运行状态文本**（`logcat -s SmoothMotion` 与播放器顶部技参栏）：
   - 是否被 **HDR 直通保护**、**掉帧 >10% 退避**、**温控退避（Thermal）** 或 **省电模式** 自动停掉了？
2. **检查 `PlayerActivity.applyFramePacingMode()` 与 `SmoothMotion` 的刷新率冲突**：
   - 目前 `Media3SmoothEngine.maxFpsForTarget()` 把 `MULT_2X` 硬映射成 `60`，`MULT_3X` 映射成 `90`；同时 `PlayerActivity` 主动设置了 `lp.preferredDisplayModeId` 锁定在 `60Hz` / `90Hz`。
   - 根据 `smoothmotion-android` 文档：**`SmoothMotion` 自己依赖高刷时钟做均匀 cadence**（例如 `24fps → 120Hz` 5× 均匀对齐、丢帧率低且丝滑）；人为把面板锁在 `60Hz` 反而会让 `24→60` 出现 3:2 节奏不均与卡顿感！
3. **检查 `PlayerView` 渲染与缩放/画面比例**：核对 `SmoothMotion` 的 `docs/TRAPS.md`（比如 `SurfaceView` vs `TextureView`、暂停重绘、Seek 后首帧同步、`Player.videoSize` 为 0x0）。
4. **备选终极高质插帧路线（已知 2026-12 开源调研）**：
   - **`NihilDigit/mpv-android-anvil`**（MIT，`https://github.com/NihilDigit/mpv-android-anvil`，Release `v1.3.0` 155MB Demo APK）
   - 在 **`SM8650`（同款骁龙 8 Gen 3）** 上通过 **H.264 码流运动矢量 (MVs) + Adreno Vulkan Warp + Hexagon HTP V75 NPU (QNN INT8, 855K 参数 `ANVIL-S`)** 实测达到 **`1080p 28.4 ms`** 端到端实时 `30→60fps` 补帧。若 `SmoothMotion` 上限不够满足追求，可先安装其 demo 在本机实测观感，再评估是否拆解接入。

### 其他后续迭代建议
- `Media3SmoothEngine` 补齐 `Media3` 下字幕延迟/字号/位置（`SubtitleView` 样式）、夜间人声压缩（`AudioProcessor` / `LoudnessEnhancer`）、A-B 循环；
- 夸克/百度可选「官方流畅转码流 (m3u8)」兜底（针对服务端账号级死锁限速）；
- 剧集自动连播、片头片尾跳过、迅雷/115/阿里云盘、Emby/Jellyfin 生态；
- 未来开源前完善 LICENSE、README 截图、敏感配置检查。

---

## 六、外部辅助工具备忘（本机 Termux）

- **`relay-helper` MCP（`6.3 Astral`）**：已修复 `~/mcp/relay-mcp/config.json`（`prefer_ipv6_doh: false`、`timeout_seconds: 180`），调用时建议 `reasoning_effort: "low"` 以保持快响应（实测 `HTTP 200` ~3s）。
