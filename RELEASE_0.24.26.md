# v0.24.26-huawei-screen 发布说明

发布日期：2026-12-18
versionCode：72
APK：`hongguo-screen-v0.24.26.apk`，4,459,771 字节
SHA-256：`e3b460fd0cef73b358d7474d293c70a180258b9ee64be541e951741af90540ba`
签名证书 SHA-256：`6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`（与 v0.24.20~v0.24.25 相同，可覆盖安装）

## 本版变更

### 1. 推荐 / 漫剧竖屏过滤作用域修正

- `TvFeedRanker.appliesHideVertical(category)`：竖屏屏蔽只作用于「推荐」（`category = null`）与「漫剧」（`COMIC`）tab；「真人剧」（`REAL`）内容本身以竖屏为主，只参与横屏优先排序、不再过滤。
- `Library.feedPreference(category)`、`HomeFeedScreen.rankRecommendations` 与 `MainActivity` 透传当前 tab 的 `DramaCategory?`，推荐页首屏与后续页过滤范围一致。

### 2. 推荐流参数清理：删除 `horizontalScreen` 死开关

- 桌面抓包结论：推荐流全横屏由注册画像（`xiaomi14-73932`）与 tab 模板决定，`is_horizontal_screen` 只是实发参数，不是内容类型的成因。删除 `RecommendationFeed` 的 `horizontalScreen` 构造参数，固定 `is_horizontal_screen=false`，并补齐桌面版同款 `stream_count`、`video_type_preferences_str`、`has_video_cache` 字段。
- 登录态推荐流联网对照（`Probe --feed-login`，复用桌面抓包登录 Cookie + `PlaybackDeviceSession.forFeedProfile("xiaomi14-73932")`，走生产 `RecommendationFeed(tabType="16")`）：连续三页返回 3 / 5 / 5 条共 15 条，`vertical=true` 为 0，`unsignedFallback=false`；续刷单元 `cell_id=7294257141911650341 / plan_id=7294257258253254693`、`nextOffset 0→6→12`，与桌面抓包一致。

### 3. NoticeController 两处修复与一处补充

- **轮询节流**：无 `notice.json` 缓存且拉取失败时，不再每 15 秒重试打 origin/镜像，统一受 `FETCH_INTERVAL_MS`（6 小时）约束。
- **强公告不可取消**：`setCancelable(false)`、`setCanceledOnTouchOutside(false)`，`pause()` 不再收起强公告；仅正按钮记为已读，被系统强制关闭后 15 秒重排提示。
- **普通公告去重**：点「关闭」或返回键收起时记为已读，避免下一轮轮询重复弹同一条。

### 4. DoH 加固与更新器/公告客户端接入

- `DohDns` 增加 AAAA 查询（A + AAAA 合并去重）；系统 DNS 与 DoH 均失败时使用内置固定 IP 种子兜底（覆盖 doh.pub、GitHub、objects/release-assets、gh-proxy 镜像）。DoH 客户端解析 `doh.pub` 自身优先使用固定种子（`1.12.12.12` / `120.53.53.53`），打破“DoH 依赖系统 DNS”死锁。
- `AppUpdateRepository`、`GitHubUpdateSource` 与 `NoticeController` 统一复用 `DohDns.DEFAULT`。

### 5. 构建与仓库卫生

- `app/build.gradle.kts` 的 `versionCode` / `versionName` 改为强制读取环境变量 `HONGGUOTV_VERSION_CODE` / `HONGGUOTV_VERSION_NAME`，缺失或格式错误时配置阶段直接失败，不再静默回退旧版本号；`build.bat` 默认注入 72 / 0.24.26。
- 新增 `.gitattributes`（`* text=auto eol=lf`）并统一 LF，避免跨平台整文件换行重写。
- `Probe` 新增 `--feed-login <HAR|cap.jsonl>` 登录态推荐流对照入口。

## 验证

- `:core:test` 484 / 484、`:app:testDebugUnitTest` 388 / 388 通过（含 `NoticeControllerTest` 8 条、`DohDnsTest` 7 条、`TvFeedRankerTest` 5 条）。
- `:app:assembleRelease` 构建成功：`com.hongguotv.huawei.screen`，versionCode 72，versionName `0.24.26-huawei-screen`，v1+v2 签名，证书 SHA-256 与上一版一致。
- 登录态推荐流联网对照通过（探针实测，非电视端画面核对）。
- **未执行**：电视真机（`192.168.3.83:5555`）本轮离线（adb 无设备、ping 超时），实机安装与推荐页画面核对待设备恢复后补做。

## 升级

- v0.24.20 / v0.24.22 / v0.24.25 在电视端「设置 → 版本与更新 → 检查更新」可直接升级到本版（72），覆盖安装保留收藏与观看记录。
- 公告服务端可在本 Release 资产提供 `notice.json`（`schema=1`，字段：`id/title/body/minVersionCode/maxVersionCode/force/updatedAt/expiresAt`）。
