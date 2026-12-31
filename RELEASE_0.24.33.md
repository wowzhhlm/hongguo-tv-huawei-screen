# 红果短剧 TV 版 v0.24.33（versionCode 79）

## 本版变更

按手机端未登录首页推荐抓包（2026-12-31）暴露的三条口径迭代默认推荐与卡片数据：题材判定从 5 个词扩展为「核心玄幻 / 古装史诗 / 爽文设定」三层；找剧池增加最近已展示滑窗去重；首页卡片与剧情简介补全收藏、播放、热度三项真实数据。

- `core/src/main/kotlin/com/hongguotv/core/ThemePreference.kt`：`POLICY` 升为 `xuanhuan-v5-mobile-mix`；`XUANHUAN_THEMES` 扩到 6 词（玄幻/仙侠/修仙/修真/洪荒/修仙问道），新增 `EPIC_THEMES`（古装/古代/古风/架空/异界/朝堂谋略/江湖武侠/征战等，纯古风爱情不升层）与 `COOL_THEMES`（系统/升级流/隐藏实力/时空穿梭/穿书/奇幻脑洞/大男主/御兽/副本等 22 词）；`tier` 改为 0 玄幻仙侠 / 1 古装史诗 / 2 爽文设定 / 3 其他 / 4 五类抑制，`arrange` 稳定分档、抑制题材最多 1 条垫底，`isPreferredStarter` 按前三层计数。
- `core/src/main/kotlin/com/hongguotv/core/RecommendationFeed.kt`：`RecommendationCursor` 新增公开 `seenSnapshot()`，供找剧池按最近已展示滑窗过滤重复作品。
- `app/src/main/kotlin/com/hongguotv/nativeapp/FeedPlayback.kt`：找剧池每批 6 条改为「过滤已展示 → 拉页（最多 3 页）→ 三档排序」；核心玄幻不足 3 条时自动续读下一页；输出批次记入游标去重。`trial()` 缓存校验详情返回的完整 `Series`（含收藏/热度），试看返回时带上统计字段。
- `app/src/main/kotlin/com/hongguotv/nativeapp/HomeFeedScreen.kt`：新增 `fillDetailStats()` 异步拉详情回填收藏（追剧人数）与热度分；顶部热度行与「剧情简介」弹窗共用同一合并口径，显示 `❤ 收藏  ★ 播放  🔥 热度`，缺失项隐藏；弹窗打开期间详情回来时原地刷新正文。
- `app/src/main/kotlin/com/hongguotv/nativeapp/TvTools.kt`：新增 `updateMessage()`，供简介弹窗刷新正文。
- `build.bat`：版本升至 79 / 0.24.33。
- 测试：`ThemePreferenceTest` 新增「手机端爽剧题材归层」用例（11 项）；core 505 / app 394 全量通过。

## 依据

- 手机端抓包（HUAWEI LEM-AL50，红果 7.4.9.32，未登录）6.5 分钟 13 批 56 条：主分类玄幻 21 / 古装 15 / 反转 4 / 奇幻 3；标签前八为古代 34、大男主 27、玄幻 21、玄幻仙侠 20、大女主 18、异界 16、时空穿梭 14、系统 13、升级流 13。原 5 词玄幻口径仅覆盖 45%，古装/架空/系统/升级流被归为「其他」层。
- 找剧池 `genre=comic_series` 4 页 91 条实测：扩词后 86 条进入玄幻/爽剧优先层，仅 5 条落入其他层；前 6 批（36 条）全为核心玄幻，第 7 批起按古装史诗、爽文设定顺延，不再被奇幻/都市挤占。
- 手机端分页去重使用最近已展示滑窗；TV 端把 `seenSnapshot()` 接入找剧池，翻页与「换一批」不再重复已展示作品。
- 热度值来源核对：手机端抓包 `rec_tags` 中「7055万热度」与 TV 详情接口 `video_data.hot_score = 70,553,957` 完全一致；追剧人数 `followed_cnt` 与手机端「共X万人在追」同源；TV 端 🔥 显示即为该字段的 `万/亿` 缩写，未做换算或放大。

## 真机验证

- 设备：ARIS-770D（Android 12，3840x2160，`192.168.3.83:5555`），`com.hongguotv.huawei.screen` versionCode 79 / `0.24.33-huawei-screen`，`lastUpdateTime 2026-12-31 19:27:52`。
- 安装完成页：`pm install -r` 两页确认后成功；在「安装成功」页点击「打开」应用正常启动，进程存活、无 FATAL、崩溃缓冲区为空（上一版闪退本次未复现，`CrashRecorder` 埋点保留）。
- 冷启动首页：日志 `HGFEED theme=suppressEverydayThemes=true source=discovery-comic pulls=2 candidates=44 in=6 core=6 xuanhuan=6 suppressed=0`；首部《游戏入侵全蓝星助我独断万古第二季》（玄幻 · 玄幻仙侠 · 系统 · 升级流）。
- 首页卡片热度行：`推荐 · 随心看` 同行右侧显示 `❤ 1.2万  ★ 7.0万  🔥 4189万`（找剧池只带播放量，详情返回后回填收藏与热度）；集数行只保留前 2 个标签：`第 1 集 · 共 114 集 · 玄幻 · 玄幻仙侠`。
- 「剧情简介」弹窗（向下键 → 右键「剧情简介」→ 确认）：正文显示 `共 114 集 · 玄幻 · 玄幻仙侠 · 系统 · 升级流 …`，热度行 `❤ 追剧 1.2万    ★ 播放 7.0万    🔥 热度 4189万`，简介全文完整。
- 详情加载：`HGDETAIL v38-ok` 连续命中，`Home detail elapsedMs=331~588`；播放地址加载正常。

## 质量闸门

- 单元测试：core 505/505、app 394/394 通过。
- `:app:assembleRelease` 通过；APK 版本 `79 / 0.24.33-huawei-screen`。
- APK 签名校验通过，证书 SHA-256 `6A:20:5E:75:09:E7:0D:8E:E5:34:C3:9A:82:D9:5B:7C:67:5A:1C:2E:92:D0:42:06:29:B7:34:1C:E2:E4:D6:BC`，与 v0.24.20~v0.24.32 一致。

## 交付信息

- APK：`D:\WorkBuddy产出\outputs\hongguo-screen-v0.24.33.apk`
- 大小：4,473,177 B
- SHA-256：`39eadd611638a2ad8c03893d87ec6b8d257efe13506ca700e389afbdc3d51cfa`
- 签名证书 SHA-256：`6A:20:5E:75:09:E7:0D:8E:E5:34:C3:9A:82:D9:5B:7C:67:5A:1C:2E:92:D0:42:06:29:B7:34:1C:E2:E4:D6:BC`
