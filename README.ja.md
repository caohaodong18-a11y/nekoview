<div align="center">

# 🐾 Nekoview · 喵映（ニャオエイ）

### サイバー黒猫 × Zine ステッカーコラージュ風・Android 高画質動画プレイヤー

**`libmpv (Vulkan / gpu-next)` · 120Hz 整数倍リフレッシュレート同期 · 19種の GLSL シェーダー内蔵 · GPU デバンディング＆リアルタイム画質調整 · 並列レンジプロキシ & WebDAV · Android 15/16/17 16KB ページアライメント完全対応**

<p>
  <a href="https://github.com/caohaodong18-a11y/nekoview/releases/latest"><img src="https://img.shields.io/github/v/release/caohaodong18-a11y/nekoview?style=for-the-badge&color=E8FF3B&labelColor=0F1016" alt="Latest Release" /></a>
  <a href="https://github.com/caohaodong18-a11y/nekoview/actions"><img src="https://img.shields.io/github/actions/workflow/status/caohaodong18-a11y/nekoview/android-build.yml?style=for-the-badge&color=FF2E88&labelColor=0F1016" alt="CI Build" /></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(16KB%20対応)-00F0FF?style=for-the-badge&labelColor=0F1016" alt="Android 16KB" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MITNC--1.0%20(No%20Claude)-FF2E88?style=for-the-badge&labelColor=0F1016" alt="MITNC-1.0 (No Claude)" /></a>
</p>

<p>
  <a href="README.md">English</a> ·
  <a href="README.zh-CN.md">简体中文</a> ·
  <b>日本語</b>
</p>

<p>
  <a href="https://github.com/caohaodong18-a11y/nekoview/releases/latest"><b>⬇️ 最新版 APK をダウンロード (arm64-v8a)</b></a>
</p>

</div>

---

## ✨ Nekoview の特徴

無機質なファイル一覧だけの動画プレイヤーに飽きていませんか？**Nekoview** は、**マニア向けの `libmpv` 再生エンジン**と、触っているだけで楽しい **「サイバー黒猫 × コラージュ Zine（雑誌・ステッカー風）」UI** を Jetpack Compose で融合させたオープンソースプレイヤーです。

- 🎨 **個性が際立つコラージュ Zine UI**
  - **デイ＆ナイト 2大テーマ**：温かみのある和紙手帳風の **「白昼（Daylight Paper）」** と、ダークルーム印刷誌風の **「暗夜（Night Zine）」** をワンタップで切替可能。
  - **カスタムカラーパレット**：4種類のストリート系プリセットに加え、**HSV スライダーでメイン・アクセントカラーを自由に調色可能**。
  - **心地よいマイクロインタラクション**：マスキングテープ付きのダイカットステッカーカード、映画チケット風のヒーローカード、スプリング物理アニメーション＆ハプティクス、つつくと瞬きしてセリフを喋る黒猫マスコット、視聴済みエピソードの **`WATCHED ✓` 蛍光スタンプ**、ドラッグ方向に合わせて耳が傾く**黒猫フィルムシークバー**を搭載。

- ⚡ **`libmpv`（`gpu-next` / Vulkan / `libplacebo` / `libass`）+ 整数倍リフレッシュレート同期**
  - **高画質再生パイプライン**：3段階の GPU レンダリング品質（省電力 / `ewa_lanczos` 高画質 / `ewa_lanczossharp` + `SSimDownscaler` リファレンス）、GPU デバンディング（バンディング除去）、`fruit` ディザリング、広色域/HDR ウィンドウ対応、リアルタイム画質調整（コントラスト/彩度/ガンマ/シャープネス）、ASS/SSA 特殊効果字幕、HDR トーンマッピング（Spline / BT.2446a / Hable）、GPU シェーダーキャッシュ、A-B リピート、コマ送り、夜間セリフ強調。
  - **フレーム補間なし・ジャダー完全解消**：動画フレームレートの整数倍リフレッシュレート（例：`23.976 / 24fps → 120Hz` 5倍同期）へ自動切替し、アーティファクトゼロで滑らかな再生を実現。

- 🔥 **19種類の GLSL 超解像・ノイズ除去・シャープネスシェーダー内蔵**
  - **Anime4K v4.0.1** 公式フルパイプライン（Mode A / A+ / B / C デノイズ、アニメ判定時の自動有効化に対応）
  - **FSRCNNX** (`x2 8-0-4-1` / `16-0-4-1`)、**AMD FSR**、**SSimSuperRes**、**SSimDownscaler**、**CAS**、**Adaptive Sharpen**、**KrigBilateral** 色差アップサンプリング、外部カスタム `.glsl` スロット。

- ☁️ **並列 HTTP Range プロキシ & スマートポスターウォール**
  - **WebDAV / Alist / OpenList**・Quark Drive・Baidu Netdisk・ローカル SAF フォルダに対応。
  - **内蔵並列 Range プロキシ（`127.0.0.1`）**：4/8/12 並列チャンク取得と 32 接続プールによりクラウドの単一接続帯域制限を突破。401/403 の Single-Flight 自動更新にも対応。
  - **高精度メタデータ取得**：API キー不要の **Bangumi v0**（多重括弧ファイル名解析・バイリンガル分割・類似度しきい値フィルタ搭載）＋映画/ドラマ向け **TMDB (v3/v4)** 対応。

---

## 🚀 インストール

1. [**GitHub Releases**](https://github.com/caohaodong18-a11y/nekoview/releases/latest) から `app-arm64-v8a-debug.apk` をダウンロードしてインストール（全 `.so` ライブラリが Android 15/16/17 の **16KB ページアライメント検証済み**）。
2. アニメのポスター取得は API キー不要でそのまま動作します。映画・ドラマ向けに [TMDB](https://www.themoviedb.org/settings/api) の無料キーを設定画面から追加することも可能です。

---

## 🛠️ ビルド方法

```bash
git clone https://github.com/caohaodong18-a11y/nekoview.git
cd nekoview
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```

---

## 📄 ライセンス

本リポジトリのオリジナルコード・素材・ドキュメントは **[MITNC-1.0（MIT + NO CLAUDE）](LICENSE)** ライセンス（`LicenseRef-MITNC-1.0`）の下で提供されています。Anthropic, PBC およびその関連会社・クローラー・製品（Claude / Claude Code / ClaudeBot 等）を除くすべての個人・組織に対し、MIT 相当の利用許諾を与えます。

> サードパーティ製依存関係およびアップストリームコンポーネント（`mpv-android-lib` / `libmpv` やビルド時に取得される GLSL シェーダー等）には、それぞれの元のライセンスが適用されます。

---

<div align="center">
  <b>気に入っていただけたら、ぜひ ⭐ Star や Fork で応援してください！🐾</b>
</div>
