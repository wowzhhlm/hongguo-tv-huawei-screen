# v0.24.27-huawei-screen 发布说明

发布日期：2026-12-18
versionCode：73
APK：`hongguo-screen-v0.24.27.apk`，4,461,259 字节
SHA-256：`265f6b9a07229cf096dfc55edd481e6bdf6eb1d7bc5cb36394f3a8946d70c03e`
签名证书 SHA-256：`6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`（与 v0.24.20~v0.24.26 相同，可覆盖安装）

## 本版变更

### 1. 推荐页大量竖屏：请求层过滤 + 匿名改走 signed 漫剧流

真机（ARIS-770D，未登录）实测根因有两处：

- 未登录时「推荐」请求 `tab_type=16` 返回的是匿名混合池，首屏 3 条里 2 条竖屏；
- `TvFeedRanker.rank` 在整批都是竖屏时回退为保留原列表，把竖屏剧重新放回推荐流，日志表现为 `in=1 inV=1 out=1 outV=1`。

修复：

- `RecommendationFeed` 新增 `accept: (Series) -> Boolean` 请求层过滤：整页被过滤空时自动续读下一批，续读预算从 3 次放宽到最多 9 次（`MAX_FEED_ATTEMPTS`），只在「整页都是竖屏」时加预算，避免空页空转。
- `TvFeedRanker.rank`：`hideVertical=true` 时直接剔除竖屏，整批全竖屏也返回空列表，不再全竖屏回退；空结果由 `RecommendationFeed` 的 `accept` 继续读取下一批补齐。
- `PublicFeedBackend` 新增 `horizontalOnly(category)`：开关开启且 `TvFeedRanker.appliesHideVertical(category)` 为真（推荐 / 漫剧）时启用过滤；真人剧保留完整内容。
- **未登录推荐改走 `tab_type=36`（signed 漫剧流）**；登录态仍走 `tab_type=16`（此前联网矩阵已验证登录态 tab16 全横屏）。实测对照（未登录）：`tab16` 3 页竖屏 2/0/1，`tab36` 3 页竖屏 0/0/0。
- 漫剧 tab 改走 signed feed `tab_type=36`（不再走 `comic-landpage`，该路径未登录时竖屏 5/24 与 3/5）。

### 2. 「换一批」与冷启动去重集合被判空

- 真机 v0.24.26 出现「推荐接口未返回新作品 · 最近已去重 159 部」，点「换一批」无效：`DramaFeedState.refresh(restartCurrentSource=true)` 走 `nextBatch(restartSession=true)` 只重置 session 与 offset，保留了 `seen`，匿名冷启动池被去重集合直接判空。
- 修复：`DramaFeed.refresh` 在 `restartCurrentSource=true` 时改用全新的 `RecommendationCursor()`；`continueBatch()` 同样重置；`RecommendationCursor.snapshot()` / `restore()` 的 `seen` 截断为最近 24 个（`SNAPSHOT_SEEN_LIMIT`），避免旧快照把冷启动池持续耗尽。

### 3. 诊断日志

- 新增 `com.hongguotv.core.FeedTrace`（可注入 sink），`MainActivity.onCreate` 接入 `Log.i("HongguoTV", ...)`。
  - `HGFEED page=… signed=… tab=… route=tab|cell|landpage fallback=… code=… items=… vertical=… profile=… flow=… offset=…`
  - `HGFEED rank cat=… hideVerticalFeed=… hide=… in=… inV=… out=… outV=…`
- 查看方式：`adb logcat -d -s HongguoTV:V`。
- `Probe` 新增 `--feed-matrix <cap.jsonl>`：匿名 / 登录 × 画像 × tab 与分类路径的竖屏比例对照入口。

### 4. 设置项

- 「推荐 / 漫剧屏蔽竖屏短剧（对齐桌面版）」文案更新，默认开启（`ViewingPreferences.hideVerticalFeed = true`）；覆盖安装保留旧设置。

## 验证（真机，192.168.3.83:5555，ARIS-770D 3840×2160，未登录）

- 安装 final release（versionCode 73 / `0.24.27-huawei-screen`，覆盖安装成功）。
- 冷启动推荐 tab：`HGFEED page=2 signed=true tab=36 route=tab fallback=false code=0 items=6 vertical=0 profile=xiaomi14-73932 offset=3`；`HGFEED rank cat=null … in=4 inV=0 out=4 outV=0`。首屏及后续页均为横屏（截图：横屏剧《带归渔·惊澜》）。
- 「换一批」：`offset` 递增，`vertical=0`，`in=11 inV=0 out=11 outV=0`。
- 漫剧 tab：`page=2 signed=true tab=36 route=tab … items=6 vertical=0`；`rank cat=COMIC … in=8 inV=0 out=8 outV=0`；画面为横屏漫剧《魔神人生：弃子问天 第一季》。
- 真人剧 tab：`tab=39 route=tab vertical=3`，按设计保留竖屏内容（竖屏剧居中显示）。
- 电视上的 debug 包（`com.hongguotv.huawei.screen.debug`）已卸载，仅保留 release 包。
- 单元测试：`:core:test` 486 / 486、`:app:testDebugUnitTest` 390 / 390 通过（新增 `acceptFilterSkipsVerticalOnlyPagesWithinExtendedBudget`、`snapshotKeepsOnlyRecentSeenIdsForColdStart`、`FeedGuestSourceTest`；更新 `hideVerticalDropsVerticalCandidatesAndReturnsEmptyWhenAllVertical`、`restartingAnExhaustedSourceResetsItsSessionAndDeduplication` 等）。
- `:app:assembleRelease` 构建成功：`com.hongguotv.huawei.screen`，versionCode 73，versionName `0.24.27-huawei-screen`。
- **未执行**：登录态实机（电视当前未登录）画面核对；登录态 tab16 全横屏沿用 `Probe --feed-matrix` 联网结论。

## 升级

- v0.24.20 / v0.24.22 / v0.24.25 / v0.24.26 在电视端「设置 → 版本与更新 → 检查更新」可直接升级到本版（73），覆盖安装保留收藏与观看记录。
- 公告服务端可在本 Release 资产提供 `notice.json`（`schema=1`，字段：`id/title/body/minVersionCode/maxVersionCode/force/updatedAt/expiresAt`）。
