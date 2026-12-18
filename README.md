# 喵映 · Nekoview

基于 `libmpv (gpu-next / Vulkan / libass / HTTP2)` + `Jetpack Compose` 打造的现代安卓视频播放器（手机 & 大屏平板双端自适应）。

## v0.1 核心特性
- **高颜值极简 UI**：暗夜曜石 + 棱镜青紫微光设计系统，手机底栏 / 平板侧边 `NavigationRail` 自适应布局。
- **满血播放内核**：`mpv-android-lib:0.2`（`gpu-next` + `hwdec=auto` + 16KB 页对齐打包 + 64MB 移动缓冲 + TLS 校验）。
- **Anime4K v4.0.1 开箱即用**：构建时自动打包官方 GLSL 着色器，支持 `关闭 / Lite (A) / HQ (A+) / 纯净 (C)` 实时热切换与番剧自动激活。
- **满血 ASS 特效字幕**：原生 `libass` 渲染、自定义字体目录、外挂字幕挂载、延迟微调与音轨/字幕秒切。
- **极致播控**：左侧亮度 / 右侧音量 / 横向精准 seek / 双击快进退或暂停 / 长按 2x 倍速（上滑锁定）/ 边缘防误触区 / 锁屏防误触 / 画中画（PiP）/ 外接蓝牙键盘快捷键（`Space`, `←→`, `↑↓`, `[ ]`, `S`, `A`, `F`, `I`, `.`）。
- **夸克网盘直连（AfuseKt 式用户自登录）**：内置 WebView 登录捕获 Cookie + 自动合并 `Set-Cookie` 保鲜 + 限速退避防风控 + 原画直链 + 播放中断/过期自动续期并回到断点。
- **智能文件名解析**：纯函数识别压制组、片名、年份、季集、分辨率、编码、HDR/杜比视界与动漫属性（含单元测试）。

## 构建说明
本项目通过 `.github/workflows/android-build.yml` 自动完成：
1. 下载官方 Anime4K v4.0.1 GLSL 着色器并打包进 `assets/shaders/`；
2. 执行 `testDebugUnitTest` 单元测试；
3. 构建 `arm64-v8a` / `armeabi-v7a` / `x86_64` / `universal` Debug APK；
4. 自动校验 `lib/arm64-v8a/*.so` 的 **16KB ELF `PT_LOAD` 页对齐** 并输出报告。
