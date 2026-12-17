# 红果短剧 TV 版 v0.24.17

## 本次改动：横屏推荐修复 + 更新下载修复 + 抖音扫码登录

依据 2026-12-17 三份 HttpShark 真机抓包完成三项优化，发布前经代码审查与交付闸门检查。

### 一、推荐页横屏优先失效修复

- **根因**：推荐接口真正的横竖屏标记在 `video_data[].vertical`（抓包同批 15 false / 2 true），而旧实现只读 `video_list[0].vertical`（几乎全为 null），并用 `optBoolean(false)` 把缺失值默认成"横屏"。结果整页被判为横屏，`TvFeedRanker` 的横屏优先排序从未生效——这是用户看到"推荐页仍主要是竖屏"的直接原因。
- **修复**：`RecommendationFeed.parse` 保留原始 `video_data` 卡片，`recommendationVertical` 优先读外层 `vertical`，再回退 `video_detail.video_list`。真实竖屏卡片（series_id 7656640362638740505）验证：外层 `vertical=true`、`video_detail` 缺失、`video_list[0].vertical=null`，新逻辑正确识别为竖屏。
- **效果边界**：横屏优先排序现已真实生效；但推荐源本次抓到的横屏内容占比很低（2/17），排序只能把有限横屏项前置，不会把竖屏短剧变成横屏——这是内容源Distribution，本地无法生成横屏画面。

### 二、更新失败 "unable to resolve host ghfast.top" 修复

- **根因**：更新源硬编码了 `https://ghfast.top/` 镜像，该域名 2026-12 已停止 DNS 解析（实测 HTTP 000），电视端解析失败即报错。
- **修复**：core 与 app 两处更新源统一改为"直连 GitHub 优先 + 可用镜像兜底"，移除失效的 ghfast.top；镜像改用 2026-12-17 实测对本项目公开 Release 返回 HTTP 200 的 `gh-proxy.net`、`gh-proxy.com`；host 白名单同步更新。任一源失败快速降级，全部失败给统一提示，不再暴露失效域名。

### 三、登录页新增"抖音扫码登录（推荐）"

- **依据**：抖音与红果共用字节 passport 账号体系；官网扫码二维码内容是字节通用 passport 扫码页，其前端 JS 明确识别 `aweme`/`trill`/`musical_ly` 抖音系 UA，可用抖音 App 扫码确认，确认后下发同一红果登录态，同步手机端观看历史与收藏。
- **改动**：登录页新增"抖音扫码登录"选项（置于首位）；`WebLogin.QrApp` 支持红果/抖音两种扫码引导 scheme（只换 deeplink，不改签名与域名白名单）；扫码流程复用已验证的 passport 扫码/轮询/凭据校验，扫码确认后先用账号接口校验 user_id 才保存。保留红果 App 扫码与手机号登录作为回退。
- **说明**：手机端抓包显示抖音授权走 App 内加密 SDK（MSSDK 二进制协议），无法在 TV 端复刻；本实现走同体系 passport 扫码页，是 TV 端可行的等价路径。抖音 App 能否识别该二维码受客户端版本影响，已提供回退入口。

### 验证

- `:core:test`、`:app:testDebugUnitTest` 全绿（新增竖屏字段识别 3 条、更新源顺序/去失效域名 3 条、抖音 scheme 契约 1 条）。
- 发布前经 `delivery-no-pseudoblock` 闸门与 `ai-code-review` 六阶段审查，未发现阻断级缺陷。
- `:app:assembleRelease` 构建成功；未 ADB 安装，供在线更新测试。

### 文件

- APK：`hongguo-screen-v0.24.17.apk`
- size：4445801
- SHA-256：`30e46cb2ab92306bd682eaf08c5f6b614f9e3b731c77a75a455cd0e821968a19`
