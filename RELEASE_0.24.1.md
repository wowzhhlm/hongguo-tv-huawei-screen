# v0.24.1-huawei-screen

修复 v0.24.0 实机反馈的两个阻断问题：**全集打不开（获取分集数据失败）** 与 **搜索/排行榜入口不能播放**。

## 结论：两个症状是两个独立的接口问题

| 症状 | 根因 | 修复 |
|---|---|---|
| 播放全集 → 获取分集数据失败 | 详情接口走桌面 7.4.7.32 画像 + `video_detail/v1/`，该组合现网只回空包或 3 条网页编号 | 详情改走 **7.3.9.32 版本族 + `POST /novel/player/multi_video_detail/v1/`** 的 preload 形态，实测取回全量 859 集数字 `vid` |
| 搜索/排行榜 → 不能播放 | 两个 `video_model` POST 入口对本仓库匿名身份一律 `HTTP 200 + 0 字节` | 取址改走 **`GET /reading/bookapi/video_tab/multi_video_model/v1/`**（签名 GET、无正文），实测 `code=0`、5 档 `bytevc1` 片源 |

主页推荐页之所以一直正常：推荐流响应里**内嵌**了 `video_model`，不经过取址接口。

## 关键发现：video_tab 空响应是「签名输入用了空正文」

仓库原本就有 `video_tab` 回退分支，但一直取不到数据。原因是它把「空字节」当正文送进签名：
`hashF13` 的正文摘要是 `MD5(空)`，而官方客户端对无正文 GET 用的是**零摘要**。
分支判定（`branch`）与 `x-medusa` 的正文摘要字段都因此不同，服务端按异常客户端静默回空包。

修复后同一套 v5 签名（`khronos + helios + medusa`）即可通过，`license` 仍用旧值 `646637794`——
**不需要**桌面抓包里的 `279266862`，也不需要 `x-argus` / `x-ladon`。

## 播放取址对照实验（全部实测，非推测）

| 组合 | 结果 |
|---|---|
| 抓包原始请求原样重放（Python，复用原 URL/头/正文） | **成功**，17374 字节、`code=0` |
| 本仓库身份 + 抓包 token/Cookie + 抓包 URI 与正文，签名本机生成 | 0 字节 |
| Android `video_model` POST（73932 / 74332 / 74732；旧新 license；精简头集合） | 全部 0 字节 |
| 桌面 `video_model` POST（74732 + 279266862 + 仅 helios/medusa） | 0 字节 |
| **`video_tab` 签名 GET（无正文）** | **成功**，17389 字节、`code=0` |

由此可判定：空包不是身份、不是 license、不是域名，而是 `x-medusa` 明文结构与官方桌面客户端仍有差异。
桌面客户端的 `x-medusa` 为 856 字符，本仓库 v5 实现为 676 字符，明文相差约 135 字节（设备信息 proto 字段数量不同）。
`video_tab` 不签正文，因此绕开了这一支。

## 代码改动

| 文件 | 改动 |
|---|---|
| `VideoTabLink.kt`（新增） | `video_tab` 请求构造（完整注册画像 query + 无正文签名 GET）与响应解析（严格只认本集 `data.video_model_data[vid].video_model`） |
| `ContentRepository.kt` | 分集详情改 73932 + `multi_video_detail/v1/`；`video_tab` 回退改用 `VideoTabLink`；新增 `streamLadderVideoTab()`；会话内 `tabPreferred` 标记，确认可用后后续分集直接走 GET |
| `PlaybackDeviceSession.kt` | `Profile.tabPreferred` + `recordTabPlayable()`：首次播放仍走「主模型 → default → video_tab」保持既有契约，成功一次后跳过两次注定空响应的 POST |
| `DesktopLinkV6.kt` | 详情路径改 `multi_video_detail/v1/`、正文改 preload 形态；`singleRequest` 支持 `androidV5` |
| `Signer.kt` | 新增 `licenseOverride`（对照实验用，生产不启用） |
| `Probe.kt` | 新增 `--play-matrix` / `--play-android` / `--play-license` / `--play-consist` / `--play-tab` / `--verify-fix` / `--verify-series` 七个探针 |
| `DesktopLinkV6Test.kt` / `MobilePlaybackTest.kt` | 断言随实现更新：详情体与路径、无正文签名的分支判定 |

## 验证

| 项目 | 结果 |
|---|---|
| `:core:test` | **428/428 通过** |
| 分集详情（三部剧） | 859 / 600 / 76 集，标题与集数正确 |
| 首集取址（三部剧） | 1080P、`bytevc1`（H.265，电视可硬解）、带 CENC `spade_a` |
| 连续三集取址 | 首集 520ms（全链路），第 2、3 集 205ms、214ms（快速路径） |
| 跨剧集随机分集取址 | 成功（344ms） |
| 搜索 / 排行榜 | 列表正常（4+2 条 / 5 页共 100 条） |
| Debug APK | `hongguotv-huawei-screen-v0.24.1-debug.apk`，13,206,896 字节，SHA-256 `30b680a027afab86552d75ff15116ebe1833ef7caed51a81a052bfe0ca6d5794` |

## 已知限制

- `video_tab` 返回值只有 `bytevc1`（H.265）档；不支持 HEVC 的盒子仍会落到「本集低档为 VVC/不可解码」提示，这是上游片源决定的，不是本次改动引入。
- 桌面 `x-medusa`（856 字符明文结构）尚未复现，若 `video_tab` 后续也收紧，需要按 `hg-go/pkg/crypto.BuildMedusaV5` 的字段表补齐。
