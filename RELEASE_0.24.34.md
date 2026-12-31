# 红果短剧 TV 版 v0.24.34（versionCode 80）

## 本版变更

默认推荐回到与手机端未登录首页一致的官方推荐算法：签名 `tab_type=16` 推荐流 + 服务端下发的推荐单元 `cell/change` 续刷。移除客户端强制玄幻置顶与题材分档，不再把找剧池里热度低的玄幻短剧推到首页。

- `app/src/main/kotlin/com/hongguotv/nativeapp/FeedPlayback.kt`：
  - 默认推荐不再走 `genre=comic_series` 找剧筛选池与 `ThemePreference.arrange` 重排；游客与登录账号统一使用签名 `RecommendationFeed`（`tab_type=16`），首屏取官方推荐，后续由服务端 `cell_id/plan_id/version_tag` 续刷，客户端只按「屏蔽竖屏」开关剔除竖屏，保留服务端热度与互动排序。
  - 冷启动恢复游标时增加策略校验：旧版玄幻优先策略遗留的找剧游标（`discovery` 非空）或旧策略标记直接丢弃，改为从官方推荐首页重新开始。
  - 首页推荐日志改为 `HGFEED source=official-tab16 in=… vertical=… withHeat=…`。
- `app/src/main/kotlin/com/hongguotv/nativeapp/ViewingPreferences.kt`、`Library.kt`、`MainActivity.kt`：移除「首页推荐玄幻优先」开关及其持久化字段，设置页只保留「随心看自动播放」「推荐/漫剧屏蔽竖屏短剧」。
- `core/src/main/kotlin/com/hongguotv/core/FeedStartupSnapshot.kt`：新增 `POLICY = "official-feed-v6-mobile"` 写入首屏快照并校验，旧版玄幻找剧池首屏缓存自动失效。
- 删除 `core/src/main/kotlin/com/hongguotv/core/ThemePreference.kt` 与 `ThemePreferenceTest.kt`。
- 测试：重写 `FeedGuestSourceTest`（官方 tab16 原序、竖屏剔除、`cell/change` 跨页与换一批、旧玄幻游标重置）；更新 `FeedStartupCacheTest`、`TvUsabilityTest` 设置开关数量；core 494 / app 394 全量通过。
- `build.bat`：版本升至 80 / 0.24.34。

## 原因与依据

- 手机端未登录抓包（2026-12-31，HUAWEI LEM-AL50 / 红果 7.4.9.32）的首页推荐入口为 `GET /reading/bookapi/bookmall/cell/change/`，`cell_id=7294257141911650341`、`tab_type=16`、`offset` 步长 6；内容由多路召回（强推、停留时长、one-rec、冷启动试投等）叠加 12 维 `series_pred_score` 排序，官方本身已含热度、完播、停留与负反馈信号。
- 旧版 TV 默认流走 `POST /reading/distribution/category/landpage/`（`genre=comic_series`）再按标签把玄幻置顶。该池按题材筛选而非按热度/互动排序，热点短剧被挤出前列，且客户端强制的玄幻层里混入大量收藏几百、播放几十万的冷门剧，观感与手机端明显不一致。
- 实网复测官方 `tab_type=16`（`feedSession=xiaomi14-73932`，未登录）：6 页 28 条，横屏 21 条，题材分布为古装 6 / 都市 6 / 奇幻 5 / 家庭 3 / 反转 3 / 玄幻 2 / 年代 1 / 志怪 1 / 灾难 1，头部作品如《穷了半辈子，富在分家后》追剧 76.7 万、播放 3267 万；《开局傀儡皇帝，反手整顿朝堂》追剧 222.5 万、播放 1496 万；《贴地武夫，谁教他练剑起飞的！第一季》追剧 544 万、播放 3358 万。首屏服务端下发的推荐单元与手机端抓包一致：`cell_id=7294257141911650341`、`plan_id=7294257258253254693`。

## 真机验证

- 设备：ARIS-770D（Android 12，3840x2160，`192.168.3.83:5555`），`com.hongguotv.huawei.screen` versionCode 80 / `0.24.34-huawei-screen`，`lastUpdateTime 2027-01-01 01:28:01`。
- 安装：`pm install -r` 风险提示页自动点「继续安装」，`Success`。
- 冷启动推荐日志：
  - `HGFEED page=1 signed=true tab=16 route=tab ... items=1 vertical=0 profile=xiaomi14-73932 flow=null offset=0`
  - `HGFEED page=1 signed=true tab=16 route=cell ... items=5 vertical=0 profile=xiaomi14-73932 flow=7294257141911650341/7294257258253254693 offset=0`
  - `HGFEED page=1 signed=true tab=16 route=cell ... items=5 vertical=0 ... offset=6`
  - `HGFEED source=official-tab16 in=6 vertical=1 withHeat=6`、`Home recommendations elapsedMs=2110`
- 首屏卡片：《灵葫仙缘：凡夫问道》 `推荐 · 随心看`，`❤ 402.9万  ★ 3122万`，`第 1 集 · 共 1000 集 · 玄幻 · 玄幻仙侠`。
- 连续右切 6 部（题材与热度均非低热玄幻堆叠）：玄幻·玄幻仙侠 `❤ 26.6万 ★ 887.8万` → 反转·玄幻仙侠 `❤ 212.2万 ★ 1394万` → 古装·人生转折 `❤ 222.5万 ★ 1495万` → 灾难·末世灾难 `❤ 390.4万 ★ 1888万` → 奇幻·奇幻脑洞 `❤ 58.5万 ★ 1469万` → 玄幻·玄幻仙侠 `❤ 157.2万 ★ 1319万`。
- 设置页开关数由 3 降为 2（随心看自动播放、屏蔽竖屏短剧），无「首页推荐玄幻优先」。

## 质量闸门

- 单元测试：core 494/494、app 394/394 通过。
- `:app:assembleRelease` 通过；APK 版本 `80 / 0.24.34-huawei-screen`。
- APK 签名校验通过，证书 SHA-256 `6A:20:5E:75:09:E7:0D:8E:E5:34:C3:9A:82:D9:5B:7C:67:5A:1C:2E:92:D0:42:06:29:B7:34:1C:E2:E4:D6:BC`，与前版一致。

## 交付信息

- APK：`D:\WorkBuddy产出\outputs\hongguo-screen-v0.24.34.apk`
- 大小：4,471,121 B
- SHA-256：`1a44667e1bf4c23d5987959c8d74e43f1e4b5316f9f9c1834ebd998126854320`
- 签名证书 SHA-256：`6A:20:5E:75:09:E7:0D:8E:E5:34:C3:9A:82:D9:5B:7C:67:5A:1C:2E:92:D0:42:06:29:B7:34:1C:E2:E4:D6:BC`
