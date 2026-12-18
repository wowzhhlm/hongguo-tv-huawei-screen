# P0 / P1 修改记录（对齐桌面版 v1.2.38）

基线：v0.24.20-huawei-screen（`com.hongguotv.huawei.screen`）
验证：`:core:test` 476/476、`:app:testDebugUnitTest` 380/380（离线，JDK 17 + Gradle 8.14.3）

## P0

### P0-1 对齐桌面版 v1.2.38 取流 / 接入点
- `MobilePlayback.kt`：新增 `PATH_MODEL_PLAYER / PATH_MODEL_DEFAULT / PATH_MODEL_PRELOAD` 常量与
  `preloadModelLadder()`（`/novel/player/multi_video_model/preload/v1`，与 default/v1 同 query/body/v5 签名）；
  `modelLadder` 增加 `stage` 参数，诊断按路径区分 `default-model` / `preload-model`。
- `ContentRepository.kt`：主链路 `player/v1` → `default/v1` 空响应后，继续尝试 `preload/v1`；
  只吞空响应与临时故障，确定性业务错误仍直接上抛；全部失败后保留原有 video_tab / 备用 host / V6 链路。
- `DesktopLinkV6.kt`：`request()/singleRequest()/multiRequest()` 支持指定 `host`；
  新增 `DETAIL_PRELOAD_PATH = /novel/player/multi_video_detail/preload/v1` 与 `detailPreloadRequest()`。
- `ContentRepository.fetchDetailV6()`：主详情接口失败后回落 `multi_video_detail/preload/v1`（同请求体）。
- `PlayRetry.kt`：新增 `extendedHosts`（api5-normal-lq / api3-normal-lq / api3-normal-lf / api3-normal-hl）
  与诊断短代号；既有 `hosts` 轮换顺序与预算不变。
- `ContentRepository.streamLadderDesktopV6()`：V6 兜底取址按 `HOST + extendedHosts` 依次尝试。

### P0-2 跨端协议契约测试
- 新增 `core/src/test/resources/protocol/hongguo-v1.2.38-contract.json`：路径、域名、V6 签名头集合、
  query 顺序、UA、请求体模板、desktop license。
- 新增 `DesktopV138ContractTest`：校验实现常量与契约一致；校验 V6 请求头/UA/query 顺序/body；
  校验 `detailPreloadRequest` 同 body 且带 Android v5 头（x-khronos/x-helios）。
- 后续桌面版更新时，先更新契约 JSON，两端跑同一套断言即可提前发现协议漂移。

### P0-3 设备身份完整性
- `PersistedPlaybackIdentity.kt`：
  - 落盘 JSON 增加 `checksum`（SHA-256，覆盖 device_id/install_id/cdid/device_token/klink_egdi/
    openudid/ttreq/store_region/profile_tag/saved_at）。
  - 读取时校验：有 checksum 但长度/格式/值不匹配 → 返回 null（`PlaybackDeviceSession` 自动回退重新注册，
    不再固化损坏/被改的身份）；旧版无 checksum 的记录做一次平滑升级；字段长度/控制字符/时间做上限校验。
- 新增 `PersistedPlaybackIdentityTest`（round-trip、旧版升级、篡改拒绝、非法字段拒绝）。
- 说明：登录态与设备身份原本分属两个 SharedPreferences，退出登录不会清 `native-playback-identity`，
  保留桌面版“退出登录不清设备身份”的行为。

### P0-4 公告通道（独立于更新、可离线）
- 新增 `core/.../Notices.kt`：`AppNotice` + `AppNotices.parse/active/pick/fetch`，
  支持版本范围、强公告、过期时间、已读去重、大小/字段/条数上限。
- 新增 `app/.../NoticeController.kt`：从 Release 资产 `latest/download/notice.json` 读取（复用更新镜像白名单），
  本地缓存最近一份；下载/解析失败时使用缓存；仅空闲时弹窗、不打断播放；已读 id 持久化；强公告不可取消。
- `MainActivity.kt`：onCreate 创建、onResume/onPause/onDestroy 接入生命周期。
- 新增 `NoticesTest`。
- 服务端只需在 Release 上传 `notice.json`：
  `{"schema":1,"notices":[{"id":"...","title":"...","body":"...","minVersionCode":0,"maxVersionCode":0,"force":false,"updatedAt":0,"expiresAt":0}]}`。

## P1

### P1-3 不感兴趣（本机负反馈）
- `PhoneControlCatalog.act` 新增 `dislike` 动作：调用 `Library.hide(id)` 写入隐藏集合；
  首页货架过滤与 `TvFeedRanker` 已使用该集合（隐藏剧降权到末尾/不展示）。
- `PhoneControlPage` 每张卡新增「不感兴趣」按钮（手机控制台操作，避开遥控器复杂菜单）。
- 新增 `PhoneControlCatalogTest.dislikeHidesSeriesLocallyWithoutLogin`。
- 说明：服务端 Dislike/Taste 接口字段需新抓包确认，本轮只做本机侧、无协议风险的部分。

### P1-4 DoH / DNS 兜底
- 新增 `core/.../DohDns.kt`（OkHttp `Dns` 实现）：系统 DNS 优先，失败/空结果时走
  `https://doh.pub/dns-query?name=...&type=A` JSON API；系统结果缓存 60s、DoH 结果 5 分钟，失败不缓存；
  IP 字面量与 localhost 直接走系统；只接受 A/AAAA 且地址长度校验。
- 已接入默认 `ContentRepository` / `CommentTransport` / `TimedComments` 的 OkHttpClient，
  以及 `AccountController` 的 `http` / `phoneHttp`。
- 新增 `DohDnsTest`（系统优先、失败兜底、缓存、双失败、IP 字面量、JSON 解析）。

### P1-5 更新策略补强
- `AppUpdate` 增加可选字段 `disabled`、`minSupportedVersionCode`（默认 false / 0，旧解析兼容）。
- `GitHubUpdateSource.parseUpdate` 解析并校验 `minSupportedVersionCode`。
- `AppUpdater.check`：`disabled=true` 时不推送并提示“更新源已暂停推送新版”；
  当前版本低于 `minSupportedVersionCode` 时在发现新版时提示“当前版本已停止支持，请尽快升级”。
- 更新 `GitHubUpdateSourceTest` 覆盖新字段。

## 暂未实现（需新抓包 / 服务端接口确认）
- **P1-1 点赞 / 我的点赞**：`SetLike/Likes/FollowUpdates` 对应的服务端动作接口（action_type/object_type）
  需抓包确认，未贸然实现。
- **P1-2 评论/弹幕发送、点赞、回复**：`comment/add`、`comment/do_action`、`reply/add` 的签名与参数
  需抓包确认；手机控制台输入通道已存在，可在此基础上接。
- **P1-6 跨端备份互通**：桌面版导出格式尚未确认；TV 的 `LibraryBackup` v1 格式已做严格校验，
  建议确认桌面导出 JSON 后再加兼容解析。
- **P0-1 的 preload/v1 端点**：路径与请求体形态来自桌面版 v1.2.38 二进制字符串 + 现有
  default/v1 同构实现，尚未在真机实网验证；已放在 default 之后作为候选，失败会自动回退到既有链路。
