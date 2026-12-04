# v0.24.4（2026-12-04）改名、官方榜单、简介全文与取址兜底

六项改动：默认设置、应用更名、说明书口径、官方榜单、简介弹窗、播放取址兜底。取址部分基于当日 `HttpShark12-4_03_09_11.har`（1340 条请求，含 31 次 `video_model` 成功样本）重新核对。

## 一、三项出厂默认

| 设置项 | 旧默认 | 新默认 |
|---|---|---|
| 启动页面 | 推荐（tab 0） | **随心看**（tab 8） |
| 播放时钟 | 操作时显示 | **始终显示** |
| 常驻播放进度 | 关 | **开** |

改动位置：`ViewingPreferences`（构造默认 + 磁盘解码回退）、`LibraryDisk.decode`、`BackupSettings`。已有安装的显式设置优先，不会被覆盖；只有从未改过这几项的用户会落到新默认。

## 二、应用更名

- 桌面图标与安装器名称：`红果短剧TV版` → **短剧播放器**（调试包为「短剧播放器(调试)」）。
- 侧栏左上角标题同步改为「短剧播放器」。
- `applicationId` 保持 `com.hongguotv.huawei.screen` 不变，覆盖安装不丢数据。

## 三、说明口径统一到本仓库

关于框、开源许可、README 里的项目来源说明改为本仓库口径，不再引用其他项目作为「内核」或「上游」：

- 关于：`短剧播放器 · 华为智慧屏大屏版`，项目地址指向 `wowzhhlm/hongguo-tv-huawei-screen`。
- 许可：GPL-3.0，源码与许可证均指本仓库。
- `AppUpdate.REPOSITORY` 同步改为本仓库，避免默认更新源指错地方。
- `NOTICE.md` 保留第三方代码来源与版权声明——那是 GPL 合规要求，不属于产品说明，删除会构成许可违约。

## 四、排行榜接官方榜单

榜单来源从「综合 / 真人剧 / 漫剧 / AI 剧」四个热度榜，改为官方站点 `/rank/` 导航栏在架的七个榜单（顺序与官网一致），路由与 `rankKey` 均取自榜单页 SSR 数据：

| 榜单 | 路由 | rankKey |
|---|---|---|
| 热播榜 | `hot-drama` | `hongguo` |
| 臻果榜 | `prestige-drama` | `hongguo-prestige` |
| 预约榜 | `subscribe-drama` | `hongguo-subscribe` |
| 新剧榜 | `new-drama` | `hongguo-new` |
| 热搜榜 | `hot-search-drama` | `hongguo-hot_search` |
| 必看榜 | `must-watch-drama` | `hongguo-must_watch` |
| 收藏榜 | `followed-drama` | `hongguo-followed` |

真人剧 / 漫剧 / AI 剧三个内容类型子榜保留在导航栏末尾（热播榜的分类维度），共十个榜。

- 解析沿用既有 `ComicRank`（`loaderData[rank_<route>/page]` → `rankList` + `pagination`）；解析器会校验 SSR 里的 `rankKey` 与目标榜一致，错榜直接报错而不是串数据。
- 页面标题随榜单切换（「臻果榜」「热搜榜」…）。
- 十个榜一行放不下，榜单条改为横向滚动：方向键移到屏外按钮时自动滚动，右侧「筛选题材 / 刷新」始终可见（此前 7 个榜时这两个按钮已被挤出屏幕）。
- 缓存仍按榜独立、TTL 10 分钟。

## 五、简介可展开全文

推荐页左下信息面板原来把简介截成两行，长文案读不全。本版两条入口：

- **触摸/鼠标**：点简介区域直接弹出全文。
- **遥控器**：画面下键唤出操作栏，新增「剧情简介」按钮，与「播放全集 / 账户收藏 / 相关剧集」并列。

弹窗内容为剧名、题材标签、真实追剧数与播放量、完整简介；打开前会暂停并落盘进度。

## 六、取址兜底：修复「没有可播放的视频资源」

### 抓包结论

当日抓包 1340 条请求，`video_model` 31 次全部成功（含 `need_all_video_definition` + `video_platform=0` + `content_type=1004`），`x-medusa` 为 856 字符桌面形态。逐条比对片源后确认：

- 官方下发的 `video_list` 与本仓库 `video_tab` 拿到的**完全同构**：同样是 `bytevc2` 低档 + `bytevc1` 1080P，或全 `bytevc1` 五档。也就是说，**即使 `video_model` 打通，也不会多出 H.264 档位**，失败不是「换接口就能拿到 H.264」的问题。
- `video_platform` 改成 `0` 打 `video_tab` 会返回 `code=100103 PARAM_INVALID`，1024 才是该接口的合法值（`--play-scan` 实测）。

### 真实失败原因

本地对 12 个官方样本跑 `--play-scan`：12/12 都能取到档位，其中 4 个只有 `[bytevc2 ×4, bytevc1 1080P]`。说明失败发生在两处：

1. **本集模型缺失/只有不可解档位** → `renditions` 为空 → 抛 `NO_PLAYABLE_SOURCE`。
2. **进程内已标记 `tabPreferred` 后短路**：一旦确认过 `video_tab` 可用，后续分集只走 `video_tab`，它一失败就直接上抛，`video_model`、`default/v1`、换主机、桌面 V6 全部没机会。

### 本版修复

- `tabPreferred` 分支不再把 `PlaybackSourceException` 直接上抛，回落到完整链路继续试。
- `video_tab` 无本集模型或无可解档位时，**换接入点再取一次**（`b` → `hl`，同一身份、同一签名）。
- `NO_PLAYABLE_SOURCE` 视为「值得换协议再试」：继续走桌面 V6 链路（`openHarmony / 74732` 画像 + license `279266862`），而不是立即判死。
- 新增两个探针：`--play-scan <ids> [--platform N]` 批量看档位，`--feed-scan <N>` 走生产链路看整页成功率。

> 仍未解决：`x-medusa` 明文结构（本仓库 676 字符 vs 桌面 856 字符）差异未复现，`video_model` 对本仓库匿名身份依旧回空包。本版靠多入口兜底规避，不是协议层修复。

## 七、配套清理

- 榜单页滚出首屏后，返回键先回到页面顶部（含重新选中第 1 名），再按一次才进退出确认；此前榜单没有回顶入口，退出再进要从头翻。
- 返回主页面时把焦点显式交回左侧导航；详情页被回收后原焦点视图已不存在，不交回会让焦点落在空容器上，遥控器下一次方向键没有落点。
- 三处退出确认标题 `退出hongguoTV` → `退出短剧播放器`，与更名保持一致。

## 八、验证

| 项目 | 结果 |
|---|---|
| `:core:test` | 428/428 通过（4 条断言随默认值/兜底行为更新） |
| `:app:testDebugUnitTest` | 375/375 通过 |
| `--play-scan` 12 个官方样本 | 12/12 取到档位；4 个仅 `bytevc1 1080P` 可解 |
| `--play-scan --platform 0` | 全部 `PARAM_INVALID`，确认 1024 为合法值 |
| `--feed-scan` | 推荐页 3/3 成功 |

测试口径：单测必须在纯 ASCII 路径下跑（`C:\hgtest`），中文路径会让 Robolectric 报 `ClassNotFoundException`。

## 九、改动文件

- `app/build.gradle.kts`：`appLabel=短剧播放器`、`versionCode 47`、`versionName 0.24.4`
- `app/.../ViewingPreferences.kt`：启动页/时钟默认值
- `app/.../CatalogShell.kt`：左上角标题
- `app/.../MainActivity.kt`：关于与许可文案、退出确认标题、返回焦点与榜单回顶
- `app/.../RankingScreen.kt`：榜名标题、按钮宽度自适应、`backToTopIfScrolled()`
- `app/.../HomeFeedScreen.kt`：`showSynopsis()`、简介点击、操作栏按钮
- `core/.../RankBoard`（RankBrowser.kt）：官方七榜
- `core/.../LibraryIndex.kt`、`LibraryBackup.kt`：常驻进度默认开
- `core/.../AppUpdates.kt`：更新源仓库
- `core/.../ContentRepository.kt`：取址兜底三处
- `core/.../VideoTabLink.kt`：`host` 参数
- `core/.../Probe.kt`：`--play-scan`、`--feed-scan`
- 测试：`ViewingPreferencesTest`、`ViewingToolsTest`、`LibraryBackupTest`、`MobilePlaybackTest`、`AppUpdatesTest`
