# 短剧播放器 · 华为智慧屏大屏版

面向 **华为智慧屏 HarmonyOS 4.3.0.252** 的短剧 TV 大屏客户端。安装后用遥控器即可刷剧，无需安卓模拟器，也无需 root。

---

## 更新：v0.24.15（2026-12-16）TV 推荐页横屏优先 + 本地观看偏好排序

- APK：`hongguo-screen-v0.24.15.apk`，4,443,658 字节，versionCode `58`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`c2bb7b64421894a1033d2239a48e09d6a3581e70a013ca0dcbb686ca8969e8b9`。

改动：

1. 推荐封面优先使用横版画面：`horiz_cover` → 首集视频帧 `cover` → `series_cover` 兜底。
2. 解析首集 `vertical` 竖屏标记与 `category_schema` 类型标签。
3. 新增 `TvFeedRanker`：横屏优先，其次按本机观看历史/收藏/追剧偏好加权，已看降权、隐藏置后，同分保持上游顺序。
4. 首页推荐翻页时与待播尾部合并重排形成跨页候选池，不改变推荐接口与分页游标。
5. 新增 `TvFeedRankerTest` 与推荐解析回归测试；`:core:test` 439/439、`:app:testDebugUnitTest` 378/378 全通过。

详见 [`RELEASE_0.24.15.md`](RELEASE_0.24.15.md)。

---

## 更新：v0.24.14（2026-12-16）回退预加载与解码器预暖，修复换集黑屏/闪屏与 VVC 误报

- APK：`hongguo-screen-v0.24.14.apk`，4,441,933 字节，versionCode `57`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`805aa05beeb8fdcf9d1abe080003ba123741bcf31fae6d28ece79d66408d2cba`。

改动：

1. 移除 v0.24.12 的 `ExoPlayer.PreloadConfiguration` 队列样本预加载与 `PrefetchPolicy.NEXT_EPISODE_PRELOAD_MS`。
2. 移除 v0.24.13 的 `experimentalSetEnableMediaCodecVideoRendererPrewarming(true)` 解码器预暖。
3. 播放行为回到 v0.24.11：保留切后台恢复续播修复，不再在切集前额外占用解码器实例、不再提前初始化下一集解码器。
4. 删除对应 2 条单元测试；`:core:test` 433/433、`:app:testDebugUnitTest` 378/378 全通过。

详见 [`RELEASE_0.24.14.md`](RELEASE_0.24.14.md)。

---

## 更新：v0.24.13（2026-12-16）换集优化：备用渲染器预暖下一集解码器

- APK：`hongguo-screen-v0.24.13.apk`，4,442,475 字节，versionCode `56`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`44c69b817ba6037b9638c6a22c4e11734961eb779e93c80919f895d8ca1a0610`。

改动：

1. 开启 Media3 视频渲染器预暖（`experimentalSetEnableMediaCodecVideoRendererPrewarming`）：下一集预加载并选轨完成后，由备用渲染器提前初始化对应格式的解码器，换集时直接切换，避免切换点重建解码器造成停顿。
2. 预暖失败时 ExoPlayer 自动回退原切换路径，不影响正常播放。
3. 新增 `PlaybackRenderersTest.videoRendererEnablesCodecPrewarming`；`:core:test` 434/434、`:app:testDebugUnitTest` 379/379 全通过。
4. 按要求未通过 ADB 安装到电视，由在线更新安装后实机验证。

详见 [`RELEASE_0.24.13.md`](RELEASE_0.24.13.md)。

---

## 更新：v0.24.12（2026-12-15）优化换集轻微卡顿：开启下一集样本预加载

- APK：`hongguo-screen-v0.24.12.apk`，4,442,434 字节，versionCode `55`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`80b857e479b1b9e98180beb24122eeb8f3be9708b10295c1b3a3ed74a5ef923b`。

改动：

1. 开启 `ExoPlayer.PreloadConfiguration`（12 秒）：下一集在片尾加入播放队列后即后台预加载 `MediaPeriod` 与样本，自动换集时复用预加载池，不再到切换点才从零缓冲与选轨。
2. 新增 `PrefetchPolicy.NEXT_EPISODE_PRELOAD_MS`，预加载时长位于片尾 30 秒预取窗口内，保证切集前完成。
3. 新增回归用例 `queuedNextEpisodePreloadFitsInsideWarmupWindow`；`:core:test` 434/434、`:app:testDebugUnitTest` 378/378 全通过。
4. 按要求未通过 ADB 安装到电视，由在线更新安装后实机验证。

详见 [`RELEASE_0.24.12.md`](RELEASE_0.24.12.md)。

---

## 更新：v0.24.11（2026-12-15）修复快速切后台再切回前台黑屏无法播放

- APK：`hongguo-screen-v0.24.11.apk`，4,441,934 字节，versionCode `54`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`4dd012f9cf8ca89b6a5f11a33913e4ce10362405add839c56785f43050e78269`。

改动：

1. `onPause` 清空 `requestedAutoplay` 前记录切走前的播放意图（`resumePlaybackOnReturn`），避免与用户手动暂停混淆。
2. `onResume` 按意图恢复：`onStop` 已触发时以原播放意图调用 `playEpisode`；未触发 `onStop` 的快速切回场景调用 `restorePlayerAfterBackground()` 清除 `pausedForLifecycle` 并续播，不再停在黑屏暂停态。
3. 新增回归测试 `returningFromBackgroundRestoresPlaybackIntentAfterPause`；`:core:test` 433/433、`:app:testDebugUnitTest` 378/378 全通过。
4. 切集轻微卡顿不是设备轮换导致：轮换只在全部播放模型空响应时触发，正常切集和后台预取都不轮换。

详见 [`RELEASE_0.24.11.md`](RELEASE_0.24.11.md)。

---

## 更新：v0.24.10（2026-12-15）修复智慧屏「播放源暂无数据」：旧导入设备身份已失效

- APK：`hongguo-screen-v0.24.10.apk`，4,441,620 字节，versionCode `53`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`ad0b88cff2a138a2a907655a69786a676e8412ac56dda13e1f228a9017f62151`。

改动：

1. 移除启动时写入的桌面端固定导入身份（v0.23.0 起启用，2026-11-26 注册）。该身份的 `video_model` / `video_tab` / `default/v1` 现已全部返回 `HTTP 200/0B`，且 `imported=true` 让备用设备轮换与重新注册失效。
2. 恢复匿名注册新设备；实测新身份 `video_tab` 可取 1080P bytevc1、`HTTP 206`、keyed 可播。
3. 探针新增 `--imported-identity`、`--profile-tag <tag>` 供回归对照。
4. 验证：`:core:test` 433/433、`:app:testDebugUnitTest` 377/377 全通过；智慧屏覆盖安装后 logcat 出现 `Playback ready episode=1`、`Playback first frame`、`Video frame offset`，不再出现「播放源暂无数据」。

详见 [`RELEASE_0.24.10.md`](RELEASE_0.24.10.md)。

---

## 更新：v0.24.9（2026-12-15）修复「播放源暂无数据 / 播放信息接口返回空响应」

- APK：`hongguo-screen-v0.24.9.apk`，4,441,925 字节，versionCode `52`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`5bc38b2a6d1b525ecedcf5a52cea87dac4b961860ace0ac1623c1d56df2d596e`。

改动：

1. 注册响应解析 `klink_egdi`，会话画像写入 `klink_egdi` 并保留注册下发的 `device_token`。
2. 播放取址 query 统一回传 `klink_egdi`，请求头改用抓包一致的 `x-tt-token`。
3. 主链路、备用接入点与 `streamLadderVideoTab` 均传入设备令牌。
4. openHarmony V6 签名按新抓包顺序与字段集合对齐，不再追加 `_rticket`。
5. 验证：`:core:test` 433、`:app:testDebugUnitTest` 377 全通过；抓包对应剧集 154/154、60/60、60/60 集取址成功，`--play-fetch` 最高档 HTTP 206 可播。

详见 [`RELEASE_0.24.9.md`](RELEASE_0.24.9.md)。

---

## 更新：v0.24.8（2026-12-14）搜索终态可见，修复「不显示结果也不显示成功/失败」

- APK：`hongguo-screen-v0.24.8.apk`，4,441,743 字节，versionCode `51`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`702498fb7cff2a473496633fd3ead1f79a39be8d53d8ea5dc60e101dc144eed0`。

改动：

1. 结果标题回写终态：找到 N 部 / 未找到相关剧集 / 已加载 N 部 / 搜索失败，请重试；失败正文改为「搜索失败，请检查网络后重试。」
2. 0 条结果明确提示「未找到与当前关键词匹配的剧集」，不再显示「已加载 0 部 · 向下浏览继续加载」，也不再自动续页。
3. 加载看门狗：60 秒未收到回调即转为失败态并提供「重试加载」，覆盖回调被页面代次丢弃的情形。
4. 搜索结果与错误必须属于当前关键词和页码，迟到的旧词不再覆盖新词。
5. `appSearch` 统一走 `SearchPayload.parse`，高亮标签先清洗再匹配。
6. 测试：`:core:test` 433、`:app:testDebugUnitTest` 377 全通过。

详见 [`RELEASE_0.24.8.md`](RELEASE_0.24.8.md)。

---

## 更新：v0.24.7（2026-12-14）搜索改走 App 内容通道，修复「内容请求失败（HTTP 444）」

- APK：`hongguo-screen-v0.24.7.apk`，4,440,602 字节，versionCode `50`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`73b004954f5e4257f672eb1cf2e1432353cab28723da33132fae593515863db2`。

改动：

1. **搜索通道**：不再调用官网 `https://hongguoduanju.com/api/search/result`——该接口已被站点 `sdk-glue` 风控接管，任何原生请求一律 `HTTP 444`；搜索统一走 App 的 `reading/bookapi/search/tab/v`。
2. **身份与签名**：`search/tab` 改用与播放同一份注册身份（`device_register` 下发的 `device_id` / `install_id` + Cookie）和 v5 签名（只发 `x-helios` / `x-medusa`）。仓库原来的固定 vendor 设备号只回 `200 + 0 字节`。
3. **搜索 tab**：`tab_type` 由 `11`（综合，6 行混排）改为 `29`（剧集，一页 19–20 条，含封面/集数/热度）。
4. **结果与文案**：服务端对无匹配词返回的推荐列表不再当作搜索结果；`444` 等风控断连转为「搜索服务暂时不可用，请稍后重试」。
5. **验证**：`重生` / `修仙` / `都市` 各两页 20+20，`总裁` 5+6，`灵葫仙缘` 8+1；联想词 8 条；`:core:test` 432、`:app:testDebugUnitTest` 375 全通过。

详见 [`RELEASE_0.24.7.md`](RELEASE_0.24.7.md)。

---

## 更新：v0.24.6（2026-12-05）制作方资料改走主体资料接口，播放页选集改文字

- APK：`hongguo-screen-v0.24.6.apk`，4,438,700 字节，versionCode `49`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`dd07a8d6e29fc6481c87237cd4227f76350b8c5b22ebedbef5999d53d10257cb`。

改动：

1. **制作方资料**：详情页不再读书稿接口 `bookapi/multi-detail`（对短剧返回 `200` + 空正文，界面报「制作方资料读取失败 · 重试」），改读官方主体资料 `book_pack_fields/inner_feed_detail` 的 `main_creator_users_group`，按制作方 → 出品方 → 其他分组取名；旧接口降级为兜底。
2. **播放页选集**：九宫格图标改为「选集」文字，遥控器一眼可见。
3. **集数进度**：HUD 标题改为「剧名 · 第 N 集 / 共 M 集」。
4. **验证**：报障剧 `斩神官：神灾之体` 取到「麒麟创作」；`:core:test` 432、`:app:testDebugUnitTest` 375 全通过。

详见 [`RELEASE_0.24.6.md`](RELEASE_0.24.6.md)。

---

## 更新：v0.24.5（2026-12-04）修复「放到一半没有可播放的视频资源」

- APK：`hongguo-screen-v0.24.5.apk`，4,438,278 字节，versionCode `48`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`9a8da61152781eb3166cac1de9681dc1816821f3230e7696b8de38d957168d31`。

改动：

1. **根因**：部分分集的 `video_tab` 返回完整模型，但五档片源全是 `bytevc2`（H.266/VVC），电视解码器不支持，等于无源。换接入点、换 16 组协商参数、POST 两条链路、桌面 V6 全部只给 VVC。
2. **解法**：用模型里的 `fallback_api`（官方 fplay 分发）把 `codec_type` 改为 `1`，同一集换回 **h265 五档**，且为明流不带 DRM 密钥。
3. **修掉的真缺陷**：备用接入点 `PlayRetryPlan.host(0)` 与 video_tab 主域同域名，「换一台再取」从未执行；诊断新增 `video-tab-bytevc2-only` 与 stage 细分。
4. **验证**：复现剧集 60/60 集成功、推荐页多剧 30/30 集成功（修复前 26/30）、1080P 档 `HTTP 206` 实取 64 KB。

详见 [`RELEASE_0.24.5.md`](RELEASE_0.24.5.md)。

---

## 更新：v0.24.4（2026-12-04）改名、官方榜单、简介全文与取址兜底

- APK：`hongguo-screen-v0.24.4.apk`，4,437,829 字节，versionCode `47`。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`8fcf4e1b0b8078e1510475552677916e532ec384b40c54a264a50eeef6d66466`。

改动：

1. **应用更名**：`红果短剧TV版` → **短剧播放器**，桌面图标、侧栏标题、安装器、退出确认四处同步；包名不变。
2. **三项出厂默认**：启动页面随心看、播放时钟始终显示、常驻播放进度开。已手动改过的设置不会被覆盖。
3. **官方榜单**：热播 / 臻果 / 预约 / 新剧 / 热搜 / 必看 / 收藏七榜（顺序同官网），另保留真人剧 / 漫剧 / AI 剧三个类型榜；路由与 `rankKey` 取自榜单页 SSR，榜单条横向滚动，返回键先回顶。
4. **简介全文**：推荐页简介区可点开全文，遥控器另加「剧情简介」按钮。
5. **取址兜底**：`tabPreferred` 短路不再直接判死，`video_tab` 无源换接入点重取，`NO_PLAYABLE_SOURCE` 继续走桌面 V6 链路，减少「暂时无法加载，没有可播放的视频资源」。
6. **说明口径**：关于、开源许可、更新源统一指本仓库。

详见 [`RELEASE_0.24.4.md`](RELEASE_0.24.4.md)。

---

## 更新：v0.24.3（2026-12-04）首个正式签名发行版

实机验证通过的 v0.24.2 转为正式签名包，功能零差异，只换构建类型（debug → release）。

- APK：`hongguo-screen-v0.24.3.apk`，4,436,672 字节，versionCode `46`。
- 签名：v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`。**后续版本覆盖安装必须沿用同一证书。**
- 正式包包名 `com.hongguotv.huawei.screen`，与调试包（`.debug` 后缀）可共存。
- SHA-256：`4e560e8b30b8d506f293bf860ad549f38dfa2dc50ecee11c92f0da01a08a6846`。

详见 [`RELEASE_0.24.3.md`](RELEASE_0.24.3.md)。

---

## 更新：v0.24.2（2026-12-04）推荐页画面清理与热度显示

实机电视端复测播放正常。本版只改界面：

- **移除画面右侧「评 / 藏」竖栏**，同时删掉只为它服务的评论数探测（每换一部剧少两次公开请求）。
- **集数行右侧新增热度**：`❤ 161.2万  ★ 1055万` —— ❤ 是追剧/收藏人数（`followed_cnt`），★ 是播放量（`series_play_cnt`），均来自推荐流真实字段；取不到就隐藏，不编造数字。
- 剧集级没有点赞字段（`digg_cnt` 只存在于 UGC 帖子与单条评论），因此用追剧人数 + 播放量判断热门程度。

详见 [`RELEASE_0.24.2.md`](RELEASE_0.24.2.md)。

---

## 更新：v0.24.1（2026-12-03）分集与取址改道

v0.24.0 实机反馈「全集打不开、搜索与排行榜不能播放」，本版本改道两个接口：

- **分集详情**：改走 7.3.9.32 版本族 + `POST /novel/player/multi_video_detail/v1/`（preload 正文），实测取回全量 859 集数字 `vid`。
- **播放取址**：改走 `GET /reading/bookapi/video_tab/multi_video_model/v1/`（签名 GET、无正文），实测 `code=0`、5 档 `bytevc1` 片源。`video_model` 的两个 POST 入口对本仓库匿名身份一律回空包。
- 仓库原有 `video_tab` 回退一直失败的原因：把空字节当正文送进签名（`MD5(空)` ≠ 官方无正文的零摘要）。
- 会话内一旦确认 `video_tab` 可用，后续分集直接走它，单集取址从 ~520ms 降到 ~205ms。

详见 [`RELEASE_0.24.1.md`](RELEASE_0.24.1.md)。

---

## 更新：v0.24.0（2026-12-03）播放协议换代修复

上游播放签名换代后，旧链路返回空模型，导致首页与详情页无法取址。本版本根据桌面版 v1.2.24 的实抓链路新增 V6 协议，并在旧链路全部失败后自动降级：

- 签名 license 更新为 `279266862`，签名头精简为 `x-helios + x-medusa`（不再发送 `x-khronos`）。
- 使用 `openHarmony / LEM-AL50 / 7.4.7.32` 自洽画像与抓包实测 UA，不参与 Android 备用设备轮换。
- 请求体对齐抓包：单集 `content_type=1004`，批量 `video_platform=1024`。
- 设备身份仍来自本仓库匿名注册，不复用抓包身份或 token。

详见 [`RELEASE_0.24.0.md`](RELEASE_0.24.0.md) 与 [`REVERSE_ENGINEERING_2026-12-03.md`](REVERSE_ENGINEERING_2026-12-03.md)。

---

## 一、这是什么

面向华为智慧屏（HarmonyOS 4.3）的原生短剧客户端：Kotlin + Media3，遥控器直接操作，装到电视上即用，不需要安卓模拟器，也不需要 root。

播放取址、内容协议、设备注册与媒体解密由本仓库自行实现并持续维护（协议细节见 [`REVERSE_ENGINEERING_2026-12-03.md`](REVERSE_ENGINEERING_2026-12-03.md)）。能力范围：推荐随心看、搜索、官方排行榜、收藏与观看记录、断点续播、弹幕、遥控器焦点导航、CENC（`spade_a`）流解密。

---

## 二、针对智慧屏做了哪些改造

改动集中在 `app/build.gradle.kts` 与少量入口代码，目的只有一个：**让 APK 能在 HarmonyOS 4.3 智慧屏上装得上、跑得稳**。

| 改造项 | 原始值 | 定制值 | 解决的问题 |
| --- | --- | --- | --- |
| ABI 分包 | `splits{abi}` 生成 arm64/arm32/universal 三个包 | **移除分包，单一 universal APK** | 下错架构包导致"解析失败/应用未安装" |
| targetSdk | 36 | **30** | 兼容层对新系统行为支持不全导致安装/运行异常 |
| 应用签名 | v2/v3 | **v1 + v2 同时开启** | 老安装器不认 v3，判为无证书而解析失败 |
| applicationId | `com.hongguotv.nativeapp` | `com.hongguotv.huawei.screen` | 与已装官方版签名冲突导致"应用未安装" |
| 应用名称 | hongguoTV | **短剧播放器** | 大屏品牌化 |
| 应用内自动更新 | 拉官方签名包 | **指向本仓库 GitHub Release**（v0.17.0 起） | 换签名后拉官方包必然失败；改为只认本仓库同签名包 |

> 未改动：播放内核、解密算法、遥控器按键、TV banner/图标、界面布局。原项目已有 `LEANBACK_LAUNCHER` 启动器与 `android.software.leanback` 声明，天然适配大屏。

---

## 二·二、v0.16.14 首页播放优化（版本迭代）

在智慧屏实测稳定后，参照桌面版红果播放器的"沉浸式首页"模式，为随心看首页补齐了**播放控制**能力。核心刷剧手感（左右换剧、确定暂停/继续、自动连播、进度记忆）保持不变，新增能力通过**菜单键**呼出，做到不打扰原有操作。

| 新增能力 | 遥控器操作 | 说明 |
| --- | --- | --- |
| 进度条 + 时间 | 菜单键呼出控制条 | 显示 `当前 / 总时长`（如 `00:05 / 01:54`）与进度条，播放中实时刷新 |
| 倍速切换 | 控制条内选中"倍速"按确定 | 在 0.75× / 1× / 1.25× / 1.5× / 1.75× / 2× / 3× 间循环，即时生效并写入偏好 |
| 清晰度切换 | 控制条内选中"清晰度"按确定 | 在 480P / 720P / 1080P 间循环，保留当前集与播放位置重新取流，写入偏好 |
| 直接选集 | 控制条内选中"选集"按确定 | 进入当前剧集详情页并把焦点落到选集区，无需先"播放全集"再找选集 |

**遥控器路径**：首页画面按 **菜单键** → 控制条出现、焦点落在"倍速" → 左右键在「倍速/清晰度/选集」间移动 → 确定键执行 → 再按菜单键或返回键回到画面。

**实现要点**（改动均为增量，向后兼容）：
- `FeedPlayback.kt`：`TrialPlayback` 新增带默认实现的 `seekTo()` / `setSpeed()`，既有测试替身不受影响；`Media3TrialPlayback` 实现即时倍速。
- `HomeFeedScreen.kt`：新增自包含控制条（时间、进度、3 个按钮），菜单键切换显隐；清晰度切换保留播放位置重载当前集。
- `MainActivity.kt`：偏好读写接到 `library`（与设置页/全屏播放器共享），选集走 `openDetail(focusEpisodes=true)`。
- 版本号：`0.16.13-huawei-screen` → **`0.16.14-huawei-screen`**（versionCode 34 → 35）。

---

## 二·三、v0.17.0 大版本迭代

| 改动 | 说明 |
| --- | --- |
| **首页即随心看** | 打开应用直接进入沉浸式推荐刷剧流（推荐/分类切换、左右换剧、自动连播、进度记忆），与电脑端红果一致；原货架式首页不再作为默认入口 |
| **观看历史升级为一级入口** | 左侧导航直接可见"观看历史"；沉浸式首页每 5 秒记录一次进度，切剧/暂停/退出时强制保存，看过的剧按更新时间倒序出现在历史中，支持继续观看与本机记录管理 |
| **弹幕贴近屏幕顶端** | 顶部留白由 65dp 缩至 8dp，弹幕从画面最上方区域开始滚动；右上角播放时钟保留在弹幕区下方 |
| **检查更新（自有源）** | 设置 › 关于与更新 › 检查更新，读取本仓库 Release 的 `update.json`；下载后沿用 SHA256、包名、版本、v1+v2 签名四重校验，防止被替换成官方签名包 |
| **鸿蒙 6 扫码登录兜底** | 二维码请求对齐桌面版指纹参数；若鸿蒙 6 红果客户端提示"暂不支持该二维码"，弹窗直接提供"手机号登录"入口（手机号+验证码流程完整可用） |

版本号：`0.16.14-huawei-screen` → **`0.17.0-huawei-screen`**（versionCode 35 → 36）。

> 更新发布约定：Release 需上传 `update.json`（`schema=1`、`packageName=com.hongguotv.huawei.screen`、tag 形如 `v0.17.1-huawei-screen`）与同名 ASCII 文件名 APK，且 APK 必须为本仓库同一签名证书签发。

---

## 二·四、v0.18.0 推荐页重做与黑屏修复

| 改动 | 说明 |
| --- | --- |
| **推荐页对齐桌面版** | 沉浸式首页菜单由"首页"改为"推荐"，打开应用即随机播放；去掉侧栏左上角品牌图标、保留"红果短剧TV版"文字；相关"去首页/返回首页"等可见文案同步为"推荐" |
| **切后台黑屏修复** | 切后台不再销毁首页播放器（保留 surface 绑定），回前台幂等恢复而非无谓重建，解决"切后台再呼出黑屏、必须清理后台重启"的问题 |
| **右侧互动栏** | 推荐页画面最右侧竖排展示真实可得数据：公开接口的评论数、本机/账户收藏状态；点赞总数与收藏总数因 TV 端匿名接口不提供，不显示占位假数 |

版本号：`0.17.0-huawei-screen` → **`0.18.0-huawei-screen`**（versionCode 36 → 37）。

---

## 三、编译（生成可安装的 APK）

### 3.1 环境要求

- **JDK 17**（必须，Gradle 8.14.3 + AGP 8.11 要求）
- **Android SDK**：`platforms;android-36` + `build-tools;36.0.0`
- 可访问 Maven/Google 仓库（首次编译需下载 Gradle 与依赖；国内建议配置代理）

> 快速装环境：安装 Android Studio，它会自动装 JDK 17 和 SDK；再用 SDK Manager 勾选 Android 16 (API 36) 平台与对应 Build Tools。

### 3.2 一键构建

直接用 Windows 命令行（cmd）运行：

```
build.bat
```

脚本会自动完成：检查环境 → 生成签名证书（仅一次）→ 写签名配置 → 编译 → 把 APK 输出到 `outputs/智慧屏短剧-huawei-screen.apk`。

### 3.3 手动构建

```bat
rem 1) 生成签名证书（仅一次）
keytool -genkeypair -v -keystore signing\huawei-screen.jks -alias huawei-screen -keyalg RSA -keysize 2048 -validity 10000 -storepass changeit -keypass changeit -dname "CN=Huawei Screen DIY, O=Personal, C=CN"

rem 2) 写 local.properties（指向你的 SDK，注意反斜杠转义）
echo sdk.dir=C\:\\Users\\你的用户名\\AppData\\Local\\Android\\Sdk > local.properties

rem 3) 编译
gradlew.bat :app:assembleRelease --no-daemon
```

产物：`app/build/platform/outputs/apk/release/app-release.apk`

### 3.4 关于签名（重要）

- 签名证书 `signing/huawei-screen.jks` 请**妥善备份**。以后覆盖安装新版必须用同一证书，否则会报"应用未安装（签名不一致）"。
- `.gitignore` 已排除所有签名材料，**不要**把 jks 和 keystore.properties 传到公开仓库。

---

## 四、安装到华为智慧屏

见同目录 [安装说明.md](安装说明.md)。三种官方推荐方式：**U 盘安装**、**华为分享**、**智慧生活 App**。

---

## 五、遥控器操作

- 方向键移动焦点，确定键打开/播放
- 播放中：确定键 暂停/继续并呼出菜单；菜单键 呼出菜单
- 上下键 切上/下一集，左右键 快退/快进
- 返回键逐层返回

---

## 六、免责声明

本工程为个人开发的非官方客户端，以 GPL-3.0 发布，仅供学习研究与个人使用，与红果短剧官方无任何隶属或授权关系。所有音视频内容来自公开网络服务，本工程不提供、不存储、不分发任何媒体文件。第三方接口可能随时变更导致播放失败。使用者应遵守当地法律法规与平台服务条款，支持正版内容。

许可证：[LICENSE](LICENSE) · 第三方代码来源与致谢：[NOTICE.md](NOTICE.md)
