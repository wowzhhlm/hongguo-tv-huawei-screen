# v0.24.22-huawei-screen 发布说明

发布日期：2026-12-18
versionCode：68
APK：`hongguo-screen-v0.24.22.apk`，4,457,618 字节
SHA-256：`1c91bbeaf1e24aa4826046057da0bc09683233b5335ffb24a0122ca273b94a44`
签名证书 SHA-256：`6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`（与 v0.24.20/0.24.21 相同，可覆盖安装）

## 1. 分集接口修复：对齐桌面版 v1.2.38 的详情请求（剧集详情/播放全集恢复）

- 根因（2026-12-18 抓包）：现网 `POST /novel/player/multi_video_detail/v1/` 对旧 V6 形态（v5 签名、
  `api5-normal-sinfonlineb` 域、29 项 query、未 gzip 的单剧 body）一律回 `HTTP 200 + 0 字节`；
  只能退回网页 SSR，而网页 `vid_list` 只剩 5 个 `v1_` 前缀编号、不是数字 vid → “分集数据异常”。
- 桌面版 v1.2.38 的真实详情请求（本机 MITM 实抓，同请求回放 200 / 610 KB）与 TV 旧形态完全不同：
  - 域 `api5-normal-lq.fqnovel.com`，query 28 项（`ac/aid/app_name/cdid/channel/... version_name`，
    `_rticket` 另加，字母序）；
  - **gzip 压缩**的批量 body：`{"biz_param":{...disable_video_relate_book...},"dr_scene":"preload","series_id":"id1,id2"}`；
  - 签名回退到 **旧版（非 v5）medusa/helios**：license `1588093228`，头只有 `x-khronos + x-helios + x-medusa`，
    **不带 x-ss-stub**；画像为 `7.3.9.32 / xiaomi 14`（`xiaomi14-73932`）。
  - 关键结论：旧版 medusa 的 v5 变体选号（variant 12）与桌面抓包的 variant 15 不同不是问题；真正决定
    放行的是「旧版签名形态 + 28 项 query + gzip body」。只替换 `x-helios`（我方 helios + 桌面 medusa）
    与完整旧版签名（`--detail-legacy`）都实测 200 / 610 KB。
- 实现：新增 `core/.../DesktopDetailV38.kt`（抓包形态的 query/body/签名构造），
  `ContentRepository.fetchDetail` 改为 **V38 详情 → 旧 V6 → 网页 SSR** 的顺序。
  匿名注册身份（无需 Cookie）实测可取回全量分集：`7717682679008742424` 191 集、`7668649610050554904` 24 集。
- 验证：`--detail-check <seriesId>`（`repository.detail` 端到端）191 集 / 0.9 s；
  实机（ARIS-770D）首页「播放全集」→ 剧集详情页正常显示 99 集、选集分组 1–20/21–40…；
  搜索/首页不再出现「分集数据异常」。

## 2. 首页漫剧/真人剧：改用桌面版同款 feed tab（tab_type）

- 抓包桌面版 `bookmall/tab/v` 的 tab 列表：`45 关注 / 36 漫剧 / 39 真人剧 / 16 推荐`（同一推荐流接口的
  不同 tab_type；TV 之前对「漫剧」「真人剧」走的是 `category/landpage` 分类接口，内容与桌面端不一致）。
- 实测（TV 真机同款 74932 身份）：`tab_type=36` 返回漫剧流（3/6/5 页，多数横屏 `[H]`，与桌面端
  `猜你喜欢` 单元内容同批：如「让我做亡国君：朕偏要做千古一帝」「贴地武夫，谁教他练剑起飞的！第一季」等）；
  `tab_type=39` 返回真人剧流（竖屏）；`tab_type=16` 保持「推荐」。
- 实现：`RecommendationFeed` 新增 `tabType` 参数（默认 16），`parse/rawVideoCount/cellFlow` 按 tabType
  匹配 `tab_item`；`PublicFeedBackend.categoryRecommendations` 改用 `tabType=36(漫剧)/39(真人剧)` 的
  同一 feed 管线（不再走 landpage）。
- 验证：实机切「漫剧」→ 显示「漫剧推荐 · 随心看」并播放（让我做亡国君，1/369 集）；切回「推荐」正常。

## 3. 测试

- `:core:test` 480 / 480（新增 `DesktopDetailV38Test` 3 条、`RecommendationFeedTest.tabType…` 1 条）。
- `:app:testDebugUnitTest` 380 / 380（更新 `FeedStartupCacheTest` 的详情请求计数）。
- `:app:assembleRelease` 成功（离线，JDK 17 + Gradle 8.14.3，versionCode 68）。
- ADB 安装到 192.168.3.83:5555（华为智慧屏 ARIS-770D，Android 12）：`install -r` Success，versionCode 67 → 68。

## 4. GitHub 发布与老版本在线升级实测

- 已同步 main（commit `32dd07eb`）并发布 Release `v0.24.22-huawei-screen`：
  `hongguo-screen-v0.24.22.apk` + `update.json`，`releases/latest/download/update.json` 已指向 68。
- 电视实机（ARIS-770D）：卸载 68 → 安装线上 v0.24.20（versionCode 66）→ 设置 → 版本与更新 →
  「检查更新」→ 显示「正在下载 0.24.22-huawei-screen · x%」→ 系统安装完成 →
  `dumpsys package` 变为 versionCode 68 / 0.24.22-huawei-screen。
- 说明：v0.24.21（67）与 v0.24.20（66）走同一份 update.json（68 > 安装版）→ 都会被提示升级；
  升级不做卸载，数据保留。
