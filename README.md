# 喵映 · Nekoview

基于 `libmpv (gpu-next / Vulkan / libass / HTTP2)` + `Jetpack Compose` 打造的现代安卓视频播放器（手机 & 大屏平板双端自适应）。

## v0.2 核心特性
- **Infuse 级海报墙 & 双源刮削**：
  - **Bangumi 免 API Key 开箱即刮**（中文番剧海报、评分、简介）；
  - **TMDB v3 Key / v4 Bearer Token**（电影/美剧高清海报与背景大图）；
  - 轻量原子持久化媒体库 `MediaLibraryStore`（零 Room/KSP 编译负担），自动将多集剧集/番剧聚合成单张海报卡片与选集详情页；
  - 支持扫描 **夸克网盘目录** 与 **本地 SAF 文件夹** 一键入墙。
- **多源直连生态（用户自登录）**：
  - **夸克网盘**：内置 WebView 登录、`Set-Cookie` 保鲜、限速防 429 递归扫描、原画直链 + **403/断流无感续期回到断点**；
  - **百度网盘**：内置 WebView 登录、目录浏览、`dlink` 直链解析；
  - **WebDAV / OpenList / Alist**：通用协议兜底，支持任意 NAS/挂载盘。
- **网盘同目录外挂字幕自动挂载**：播放网盘视频时自动匹配同目录 `.ass / .ssa / .srt / .vtt`（简日双语、简中、ASS 优先）并挂载。
- **HDR / 杜比视界 & 音质调优**：`gpu-next` + `target-colorspace-hint=yes` + `hdr-compute-peak=auto` + `Spline / BT.2446a / Hable` 色调映射切换 + 夜间人声动态范围压缩。
- **Anime4K v4.0.1 开箱即用**：构建时自动打包官方 GLSL 着色器，支持实时热切换与番剧自动激活。
- **极致播控**：左侧亮度 / 右侧音量（带可视化竖条 HUD）、横向精准 seek、**双指捏合缩放**、双击快进退/暂停、长按 2x 倍速（上滑锁定）、边缘防误触、A-B 循环、逐帧步进、字幕字号/位置/±0.1s 延迟精细微调、PiP 画中画、蓝牙键盘快捷键（`Space`, `←→`, `↑↓`, `[ ]`, `S`, `A`, `F`, `I`, `L`, `.`）。

## 构建与校验
`.github/workflows/android-build.yml` 自动完成 Anime4K GLSL 打包、单元测试、Debug APK 构建与 `lib/arm64-v8a/*.so` **16KB ELF `PT_LOAD` 页对齐校验**。
