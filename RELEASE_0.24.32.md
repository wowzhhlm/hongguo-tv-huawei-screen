# 红果短剧 TV 版 v0.24.32（versionCode 78）

## 本版变更

首页默认推荐改为「玄幻/仙侠优先」：候选池换成官方找剧筛选 `genre=comic_series`（漫剧池），每批 6 条按题材稳定分档 —— 玄幻/仙侠置顶，同档内保持服务端原有顺序，家庭/家族/都市/青春/综艺每批最多 1 条垫底兜底；「热度」「上新」模式与登录态通道保持原排序、原内容。翻页、「换一批」与冷启动续刷沿同一找剧游标前进，策略升级自动丢弃旧游标与旧题材首屏缓存。另为安装完成页「打开」启动路径新增崩溃落盘与启动日志埋点。

- `core/src/main/kotlin/com/hongguotv/core/ThemePreference.kt`：新增 `POLICY`（`xuanhuan-v4-discovery-comic`）、`XUANHUAN_THEMES`（玄幻/仙侠/修仙/修真/洪荒）、`tier/arrange/isPreferredStarter`；先判抑制题材再判玄幻，「都市玄幻」归入抑制。
- `core/src/main/kotlin/com/hongguotv/core/RecommendationFeed.kt`：`RecommendationCursor` 新增 `policy` 与 `discovery` 游标字段（快照保存/恢复、`nextBatch` 复制、`restartForPolicy` 清空）；移除未使用的 `batch()`。
- `app/src/main/kotlin/com/hongguotv/nativeapp/FeedPlayback.kt`：默认推荐（游客 + 开关开启）走找剧筛选池 `genre=comic_series`，每页 24 条候选按题材分档取 6 条；玄幻不足 4 条时自动续读下一页；找剧游标挂在 `RecommendationCursor.discovery`。
- `app/src/main/kotlin/com/hongguotv/nativeapp/CrashRecorder.kt`（新增）、`MainActivity.kt`：安装默认未捕获异常处理，崩溃堆栈写入 `filesDir/last-crash.txt` 并打印 `HongguoTV FATAL` 日志；`MainActivity.onCreate` 首行记录启动 Intent 信息（action/categories/flags/callingPackage/taskId）。
- `app/src/main/kotlin/com/hongguotv/nativeapp/MainActivity.kt`、`ViewingPreferences.kt`：设置开关文案改为「首页推荐玄幻优先（少推家庭/家族/都市/青春/综艺）」。
- `build.bat`：版本升至 78 / 0.24.32。
- 测试：`ThemePreferenceTest` 10 项、`FeedGuestSourceTest` 4 项（新增找剧游标跨页/换一批/升级续刷用例）、`FeedStartupCacheTest` / `TvUsabilityTest` 同步适配。

## 依据

- v0.24.31 首页推荐看不出变化的原因：tab36 推荐流每页仅 3 条且题材混杂（实测 21 条中玄幻 8 条），软抑制不重排无法形成玄幻为主的观感；冷启动又优先恢复旧游标与旧首屏缓存，升级后沿用旧题材分布。
- 官方找剧筛选 `genre=comic_series` 真网实测 3 页 72 条：玄幻 30 条、竖屏 2 条、五类抑制题材 2 条、分页不重复；对比 `comic+hot`（奇幻 31 / 玄幻 13）、`comic+new`（竖屏 24/72）、纯 `hot`（竖屏 24/72、抑制 22/72）均更优。
- 分档排序仅在候选合并后按「玄幻/仙侠 → 其他 → 抑制兜底」稳定分档，同档不重排；`热度`/`上新` 仍走 `sort=hot_score` / `sort=online_time` 原样输出。

## 真机验证

- 设备：ARIS-770D（Android 12，3840x2160，`192.168.3.83:5555`），`com.hongguotv.huawei.screen` versionCode 78 / `0.24.32-huawei-screen`，`lastUpdateTime 2026-12-31 18:31:53`。
- 冷启动首页：日志 `HGFEED theme=suppressEverydayThemes=true source=discovery-comic pulls=1 candidates=24 in=6 xuanhuan=6 suppressed=0`、`HGFEED rank ... in=11 inV=0 out=11 outV=0`；首部《游戏入侵：刷爆新手村》（玄幻 · 时空穿梭 · 系统 · 升级流）；详情与播放地址加载正常，无 FATAL。
- 「换一批」：点击后切到新批次《副本大佬都是我前女友》（玄幻 · 玄幻仙侠），不再停留在原批次。
- 「热度」模式：标题「热度推荐 · 随心看」，首部《诡异求生：从一座破亭开始》（反转 · 奇幻脑洞），按服务端热度顺序输出，未做题材重排。
- 切回「推荐」模式：恢复玄幻优先，《山海藏墟，无眼窥天第十一季》（玄幻 · 玄幻仙侠）。
- 设置页「外观与操作」：显示版本 `0.24.32-huawei-screen`，开关「首页推荐玄幻优先（少推家庭/家族/都市/青春/综艺）」「推荐/漫剧屏蔽竖屏短剧（对齐桌面版）」存在。
- 安装：`adb push` 到 `/data/local/tmp` 后 `pm install -r`，电视端安装器两页确认（风险提示 → 继续安装）后成功；直接 `adb install` 在确认页无人操作时返回 `INSTALL_FAILED_ABORTED: User rejected permissions`。

## 质量闸门

- 单元测试：core 504/504、app 392/392 通过（`ThemePreferenceTest` 10、`FeedGuestSourceTest` 4、`FeedStartupCacheTest` 7、`TvUsabilityTest` 通过）。
- `:app:assembleRelease` 通过；APK 版本 `78 / 0.24.32-huawei-screen`。
- APK 签名 v1/v2 校验通过，证书 SHA-256 `6A:20:5E:75:09:E7:0D:8E:E5:34:C3:9A:82:D9:5B:7C:67:5A:1C:2E:92:D0:42:06:29:B7:34:1C:E2:E4:D6:BC`，与 v0.24.20~v0.24.31 一致。

## 已知问题 / 待补

- 安装完成页点「打开」闪退：本机复测（模拟 `MAIN/LAUNCHER` 冷启动、`monkey` 启动）未复现，崩溃缓冲区无记录；已加 `CrashRecorder`（`MainActivity.onCreate` 首行安装）与启动日志埋点。下次通过应用内更新复现时，抓取 `adb -s 192.168.3.83:5555 logcat -d -s HongguoTV:V` 中 `Main onCreate` / `FATAL` 行定位根因。

## 交付信息

- APK：`D:\WorkBuddy产出\outputs\hongguo-screen-v0.24.32.apk`
- 大小：4,471,289 B
- SHA-256：`626b70d3d88bec660c3672faaf001c99c7e94d908ddc919471ba629dc9b9c043`
- 签名证书 SHA-256：`6A:20:5E:75:09:E7:0D:8E:E5:34:C3:9A:82:D9:5B:7C:67:5A:1C:2E:92:D0:42:06:29:B7:34:1C:E2:E4:D6:BC`
