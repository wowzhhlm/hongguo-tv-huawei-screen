# 红果短剧 TV 版 v0.24.47（versionCode 93）

## 本版变更

本版是自 v0.24.35 之后累计迭代（含本地构建 v0.24.36–v0.24.46）的正式发布版本，核心为：**登录链路重做（手机号 + 上行短信二次验证）**、**撤掉本地推荐策略对齐手机端**、**排行榜对齐官方 App**。

### 一、登录链路重做（PassportLogin）

- 新增 `core/src/main/kotlin/com/hongguotv/core/PassportLogin.kt`，替代并删除旧 `PhoneLogin.kt`：
  - 发码 `POST /passport/mobile/send_code/v1/`、验码 `POST /passport/mobile/sms_login/`，`mobile/code` XOR 编码、`mix_mode=1`；成功要求 `data.user_id > 0` 且 `sessionid` Cookie 存在；
  - 发码前经 `CloudAccountClient.registerDevice()` 匿名注册设备身份（替换静态 `device_id`），规避风控 2046；
  - `sms_login` 返回 2046 时解析为 MFA 二次验证（`verify_ways: mobile_up_sms_verify`）：弹窗展示通道号码与短信内容（如用本机号发送「YZ」到 9515211003），弹窗即自动每 2 秒轮询 `POST /passport/upsms/verify/`，取 ticket 后带 `mobile_ticket` / `sms_code_key` / `passport_mfa_retry_tag` 等字段重试 `sms_login`；
  - 1066「长时间未操作，验证已过期」：标记会话作废并提示重新获取验证码；
  - 二次验证弹窗指令（手机号 / 短信内容 / 通道号码）常驻并放大加粗，状态独立成行（「已等待 N 秒」），验证通过后停留 2 秒再关闭；
  - 登录保持：`PassportSession` 60 秒 `beat` 心跳与 `logout` 清理。
- 扫码登录：TV 出码 / 轮询链路保持。已定位鸿蒙版红果 App 扫 TV 二维码会落官方降级页「请打开红果短剧 App 扫一扫」（ArkWeb UA 不含 `novelread_lynx`），TV 侧无法修复；手机号登录为可用主路径。

### 二、撤掉 TV 本地推荐策略（对齐手机端官方流）

- `FeedPlayback.kt`：移除竖屏过滤与本地重排，服务端顺序原样播放；热度 / 上新走官方找剧筛选通道；
- `MainActivity.kt`：`rankRecommendations` 直通；设置页移除「推荐 / 漫剧屏蔽竖屏短剧」开关；
- `Library.kt` / `ViewingPreferences.kt`：删除 `hideVerticalFeed` 持久化字段与 `feedPreference`；
- `FeedStartupSnapshot.POLICY = "official-feed-v7-server-order"`；
- 热度首显修复：`RecommendationFeed` 解析 `hot_score_data.score` / `hot_score`；`HomeFeedScreen` 以 `detailFetched` 集合去重，避免详情统计缓存阻挡热度回填。

### 三、排行榜对齐官方 App（AppRank）

- 新增 `core/src/main/kotlin/com/hongguotv/core/AppRank.kt`：`RankFeed` 直连官方 App 接口 `bookmall/cell/change`（`tab_type=26`），按频道 `selected_items` 与子榜 `sub_selected_items` 拉取并分页（`offset` 每页 10 条）；官方 `recommend_info.rank` 为页内序号，界面名次改为按累计收录顺序全局编号；
- 请求身份与参数对齐手机端抓包：鸿蒙真机画像 `hongguo-74932`（LEM-AL50 / openHarmony / huawei_store_8662，独立 prefs `native-rank-identity`），补齐 `unlimited_selector_change_type=2`、`screen_width_px`、`background/panel_selected_items` 等字段，复用登录凭据；
- `RankBrowser.kt`：`RankBoard` 换为 App 榜 4 频道 30 子榜（全部 / 漫剧 / 真人剧 / AI剧，含推荐榜与预约榜），新增 `RankChannel` 与 `selectChannel`（跨频道优先沿用同名子榜）；官网榜单枚举改名 `SiteRankBoard`，仅供目录页预热；
- `RankingScreen.kt`：两级标签（频道行 + 子榜横向滚动条）；预约榜条目点击走预约流程；推荐榜状态行展示接口下发的官方文案（如「1月1日已更新·基于红果观看/互动以及个人兴趣排序」）并标注「个性化排序，登录后与手机端账号一致」。

### 四、测试

- `core/src/test/kotlin/com/hongguotv/core/PassportLoginTest.kt`：新增 XOR 编码、发码 / 验码字段与请求头、设备注册、2046 解析与上行短信轮询取票重试、1066 过期等用例；
- `RankBrowserTest` / `HeatAndReservationTest` / `ContentRepositoryTest` 改用 `SiteRankBoard`；`RankBrowserStateTest` / `RankingScreenTest` / `PosterCoverFillTest` 映射到 App 榜枚举，并新增 `selectChannel` 跨频道沿用、推荐榜个性化标记用例；
- 登录相关旧测试随 `PhoneLogin` 删除，由 `PassportLoginTest` 与 `CloudAccountTest` 覆盖。

## 质量闸门

- 单元测试：core 511/511、app 394/394 全部通过（0 失败 0 错误 0 跳过）。
- 构建：`:app:assembleRelease` 成功，版本 93 / 0.24.47（`build.bat` 默认版本同步）。
- 真机（ARIS-770D，Android 12，`192.168.3.83:5555`）：
  - 手机号登录全链路通过（发码 → 验证码 → 2046 上行短信 → 自动检测 → 登录成功）；
  - 排行榜默认「全部 / 推荐榜」，频道与子榜切换、翻页名次连续、预约榜分流正常；
  - 首页推荐流、详情与搜索功能正常，冷启动稳定。

## 已知限制

- 红果扫码：鸿蒙版红果 App 的 webview UA 缺少 `novelread_lynx`，扫描 TV 二维码只会显示官方降级引导页，TV 侧无法绕过（可换非鸿蒙安卓手机扫码，或走手机号登录）。
- 推荐榜为服务端个性化排序：TV 端按设备 + 账号观看行为计算，与手机端不逐条一致；热播榜等全局榜与手机端一致。
- 上行短信二次验证有效期约 1 分钟，需按弹窗提示尽快发送短信。
- Gradle 需经 `subst S: D:\hgp` 从纯 ASCII 路径运行（JDK 17 测试 worker 对中文路径 @argfile 解码失败，环境问题，与代码无关）。
