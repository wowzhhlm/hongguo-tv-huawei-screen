# v0.24.3 正式版（2026-12-04）

首个**正式签名发行版**。代码与实机验证通过的 v0.24.2 完全一致，差异只在构建类型：`debug` → `release`（签名证书 + R8 压缩）。功能、取址链路、界面布局均未改动。

## 一、交付物

| 项目 | 值 |
|---|---|
| 文件 | `hongguo-screen-v0.24.3.apk` |
| 大小 | 4,436,672 字节 |
| SHA-256 | `4e560e8b30b8d506f293bf860ad549f38dfa2dc50ecee11c92f0da01a08a6846` |
| 包名 | `com.hongguotv.huawei.screen` |
| versionCode / versionName | `46` / `0.24.3-huawei-screen` |
| minSdk / targetSdk | `23` / `30` |
| 签名 | v1 (JAR) + v2，无 v3 |
| 证书 DN | `CN=Huawei Screen DIY, OU=Personal, O=Personal, L=NA, ST=NA, C=CN` |
| 证书 SHA-256 | `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc` |
| 证书 SHA-1 | `d3bfc9e39dae003cff730c6019323352218d13e5` |

校验命令：

```bash
sha256sum hongguo-screen-v0.24.3.apk
$ANDROID_HOME/build-tools/36.0.0/apksigner.bat verify --print-certs -v hongguo-screen-v0.24.3.apk
```

## 二、与 v0.24.2 的关系

- **功能零差异**：v0.24.2 已在实机验证通过（推荐页播放、全集、搜索、排行榜、热度显示）。
- **构建差异**：本次开启 `isMinifyEnabled = true`（AGP release 默认配置），APK 由 13.2 MB 降至 4.4 MB。R8 产物已抽查：`MainActivity` 作为 manifest 入口保留，签名常量（`x-helios` / `x-medusa` / `x-khronos` / `video_tab` / `multi_video_detail` / `bytevc1` / `spade_a` / `followed_cnt` / `series_play_cnt`）全部存在于 dex 字符串池。
- **包名差异**：v0.24.2 为 debug 变体，applicationId 带 `.debug` 后缀（`com.hongguotv.huawei.screen.debug`）。正式版为 `com.hongguotv.huawei.screen`，**两者可共存**，图标分别为「智慧屏短剧(调试)」与「红果短剧TV版」。确认正式版可用后可卸载调试版，收藏与观看记录不互通。

## 三、签名约定（重要）

本次为该仓库**首次使用正式证书**签发 APK。证书材料：

```
signing/huawei-screen.jks        （已 gitignore，不入库）
keystore.properties              （已 gitignore，不入库）
备份位置：D:\WorkBuddy产出\keys\hongguo-tv-huawei-screen\
```

- 后续任何版本覆盖安装**必须沿用同一证书**，否则报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。
- 证书有效期 10000 天（约 27 年），口令与别名见本地 `keystore.properties`。
- 备份目录另存一份 `.jks`，用于换机/重装构建环境时恢复。

## 四、构建

```bash
export JAVA_HOME=/c/jdk17
export ANDROID_HOME=/c/asdk
export GRADLE_USER_HOME=/c/gradle-home
export TEMP=/c/Temp TMP=/c/Temp

cd /c/hgbuild          # 指向工程目录的 ASCII 联接，规避 AGP 中文路径检查
gradle --no-daemon :app:assembleRelease --console=plain

# 产物
app/build/platform/outputs/apk/release/app-release.apk
```

`keystore.properties` 中 `storeFile` 写绝对 ASCII 路径（`C:/hgbuild/signing/huawei-screen.jks`），因为 `app/build.gradle.kts` 里的 `file(it)` 相对 **app 模块**解析，相对路径会落到 `app/signing/` 而找不到证书。

## 五、安装

见 [`安装说明.md`](安装说明.md)。正式包可直接 U 盘安装、华为分享或智慧生活 App 推送；`adb install -r` 亦可。

```bash
adb install -r hongguo-screen-v0.24.3.apk
```

## 六、已知边界

- 播放源只回落 `bytevc1`（H.265）片源，不支持 HEVC 硬解的盒子会提示不可解码。
- 桌面端 `x-medusa`（856 字符）与本仓库（676 字符）的设备字段差异未逐条复现；若官方进一步收紧 `video_tab`，需按 `hg-go/pkg/crypto.BuildMedusaV5` 补齐。
- 本版未在目标电视上复测，实机结论沿用 v0.24.2（同一份代码）。
