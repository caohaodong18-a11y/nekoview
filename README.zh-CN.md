<div align="center">

# 🐾 喵映 · Nekoview

### 极致风格化的「赛博猫耳 × 拼接贴纸杂志风」Android 高清播放器

**`libmpv (Vulkan / gpu-next)` · 120Hz 原帧整数倍去抖 · 19 款内置 GLSL 超分与降噪全家桶 · GPU 去色带与实时调色 · 满血多线程网盘直连 · Android 15/16/17 16KB 页对齐全绿**

<p>
  <a href="https://github.com/caohaodong18-a11y/nekoview/releases/latest"><img src="https://img.shields.io/github/v/release/caohaodong18-a11y/nekoview?style=for-the-badge&color=E8FF3B&labelColor=0F1016" alt="Latest Release" /></a>
  <a href="https://github.com/caohaodong18-a11y/nekoview/actions"><img src="https://img.shields.io/github/actions/workflow/status/caohaodong18-a11y/nekoview/android-build.yml?style=for-the-badge&color=FF2E88&labelColor=0F1016" alt="CI Build" /></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(16KB%20对齐)-00F0FF?style=for-the-badge&labelColor=0F1016" alt="Android 16KB" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MITNC--1.0%20(No%20Claude)-FF2E88?style=for-the-badge&labelColor=0F1016" alt="MITNC-1.0 (No Claude)" /></a>
</p>

<p>
  <a href="README.md">English</a> ·
  <b>简体中文</b> ·
  <a href="README.ja.md">日本語</a>
</p>

<p>
  <a href="https://github.com/caohaodong18-a11y/nekoview/releases/latest"><b>⬇️ 下载最新 APK (arm64-v8a 直装)</b></a>
</p>

</div>

---

## ✨ 为什么做喵映？

市面上的播放器大多长得像冰冷的文件管理器，看完就关、毫无灵魂。**喵映 · Nekoview** 把**发烧级 `libmpv` 影音管线**装进了一套极具辨识度的 **「赛博猫耳 × 潮牌拼贴杂志（Zine & Sticker Collage）」** 界面里：

- 🎨 **一眼上头的拼接贴纸杂志 UI**
  - **白昼潮报 / 暗夜特刊双主题**：首页刊头一键秒切——白天是温润的**日系手账再生纸 + 墨黑粗描边**，晚上是**暗房胶片底纸 + 荧光酸黄 / 赛博品红**。
  - **自由调色台**：内置 4 套潮牌撞色预设（酸黄潮牌 / 赛博猫耳 / 反叛红黑 / 抹茶蜜桃）**+ 全开放主/辅色 HSV 色相调色板**，全 App 毫秒级实时换肤，想怎么骚怎么调！
  - **拉满指尖互动感**：带半透明和纸胶带与微倾角的模切贴纸卡、实体锯齿电影票根、弹簧按压回弹 + 马达微震、可戳着玩的眨眼黑猫剪影彩蛋、看过的集数自动斜盖 **`WATCHED ✓` 荧光印章**、首页 **🎲 盲盒抽番**，以及播放器里**拖动会歪头的黑猫头胶片齿孔进度条**！
  - **平板 & 手机自适应**：大屏平板自动切换左侧 `NavigationRail` 巨幕排版，手机自动切换底部导航栏。

- ⚡ **满血 `libmpv`（`gpu-next` / Vulkan / `libplacebo` / `libass`）+ 原帧整数倍刷新率去抖**
  - **发烧级画质管线**：三档 GPU 渲染画质（省电流畅 / EWA Lanczos 均衡高画质 / 发烧参考级 + `SSimDownscaler`）、独立 **GPU 暗场去色带 (Deband)**、`fruit` 误差扩散抖动、Display P3 / HDR 广色域窗口与实时对比度/饱和度/伽马/锐化调校、满血原生分辨率 ASS/SSA 特效字幕、HDR 色调映射（Spline / BT.2446a / Hable）、持久化 GPU 着色器缓存、A-B 循环、逐帧步进与夜间人声压缩。
  - **不插帧、零果冻的高刷去抖**：自动识别片源帧率并把屏幕切换到精确整数倍刷新率（如 `23.976 / 24fps → 120Hz` 5× 整除），配合异步刷新率监听与 `display-resample` 彻底消除 60Hz 3:2 抖动。

- 🔥 **19 款内置 GLSL 超分、降噪与锐化着色器全家桶**
  - **Anime4K v4.0.1** 官方完整二段链路（Mode A / A+ / B / C 降噪，识别为番剧自动智能启用）
  - **FSRCNNX** (`x2 8-0-4-1` / `16-0-4-1`)、**AMD FSR**、**SSimSuperRes**、**SSimDownscaler**、**CAS**、**Adaptive Sharpen**、**KrigBilateral** 色度上采样，并开放外部自定义 `.glsl` 槽位。

- ☁️ **内置多线程 Range 并发代理 & 极速海报墙**
  - 原生支持 **夸克网盘（原生二维码扫码登录）**、**百度网盘**、**WebDAV / Alist / OpenList** 与本地 SAF 目录。
  - **进程内多线程 HTTP Range 代理（`127.0.0.1`）**：32 单域名并发池 + 4/8/12 并发分片突破网盘单连接限速，内置 Single-Flight 401/403 无感续期去重防 429，支持实时网速显示。
  - **狙击级海报墙刮削**：**Bangumi v0 免 Key 直连**（专治 `[字幕组][7月新番][番名][01]` 多括号命名、中英双语斜杠拆分、中文父目录优先、严格相关性门槛拒绝张冠李戴）+ 可选 **TMDB (v3/v4)** 刮电影剧集 + 网盘同目录外挂字幕自动匹配挂载。

---

## 🚀 快速上手

1. 前往 [**GitHub Releases**](https://github.com/caohaodong18-a11y/nekoview/releases/latest) 下载 `app-arm64-v8a-debug.apk` 直接安装（全量 `.so` 均已通过 **Android 15/16/17 16KB 页对齐强校验**）。
2. **番剧刮削开箱即用，无需任何 API Key**；若需要刮削电影/美剧/日韩真人剧，可在 [TMDB API 设置页](https://www.themoviedb.org/settings/api) 免费申请 Key 并填入 `设置 → TMDB API Key`。
3. 如遇生僻译名刮偏，点开海报墙详情右上角 ✨ 魔法棒即可手动输入准确剧名一键重刮。

---

## 🛠️ 本地编译

```bash
git clone https://github.com/caohaodong18-a11y/nekoview.git
cd nekoview
# 运行全部 JVM 单元测试
gradle :app:testDebugUnitTest
# 构建 arm64-v8a 安装包
gradle :app:assembleDebug
```

> 仓库内置 GitHub Actions（`.github/workflows/android-build.yml`），推送代码自动拉取 19 款上游 GLSL 着色器、执行全套单测并强校验 APK 签名与 16KB 页对齐。

---

## 📄 许可证

本仓库原创源代码、素材与文档采用 **[MITNC-1.0（MIT + NO CLAUDE）](LICENSE)** 协议（`LicenseRef-MITNC-1.0`）：对除 Anthropic 以外的所有个人与组织授予类似 MIT 的自由使用权限，明确排除 Anthropic, PBC 及其关联方、爬虫与产品（如 Claude / Claude Code / ClaudeBot 等）。

> 第三方依赖与上游组件（包括 `mpv-android-lib` / `libmpv` 以及构建时拉取的 GLSL 着色器等）仍各自遵循其原有的上游开源许可证。

---

<div align="center">
  <b>如果喵映让你看番看片更开心，欢迎点个 ⭐ Star 或 Fork 一起折腾！🐾</b>
</div>
