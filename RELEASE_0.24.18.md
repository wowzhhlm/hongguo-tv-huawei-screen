# 红果短剧 TV 版 v0.24.18

## 本次改动：首页推荐对齐手机端 + 搜索空内容自动恢复 + 鸿蒙 6 扫码登录修复

依据 2026-12-17 真机抓包（红果 7.4.9.32 / openHarmony，推荐 #702、续刷 #569）与线上探测完成三项修复，发布前经单测、线上探测、代码审查与交付闸门检查。

### 一、首页推荐内容与推荐逻辑对齐手机端

- **根因**：签名推荐请求写死了 Android Redmi 74332 参数（缺真机 tab 字段、带 `_rticket`、`client_req_type=1`、UA 为 Android 版），服务端只返回 3 条裁剪内容且与手机端推荐流不一致。
- **修复**：
  - 新增 `signedFeedParams`：只保留真机 #702 query 出现的设备字段白名单（`FEED_QUERY_FIELDS`），叠加真机 tab 字段（`tab_index/last_tab_type=16/req_rank_algo=0/last_session_video_tab_type=16` 等），首屏带 `is_video_feed_tab_first_request_cold_start=true` 与 `client_req_type=3`；
  - 续刷改走真机同款 `cell/change` 接口：带 `cell_id/cell_sub_id/plan_id/version_tag/client_template=7/tab_version=double_col/unlimited_selector_change_type=1`；`cellFlow` 不再要求真机响应中不存在的 `client_template` 字段；
  - 请求头 UA 改用注册画像携带的 `identity.appUa`（`com.phoenix.read/74932 … openHarmony …`），签名由 `recommendationSigner`（v5）生成；`device_platform` 固定为 `android` 规避匿名身份缺长 `x-tt-token` 时被 `openHarmony` 标记拒绝（回 200+0 字节）。
- **线上实测**：`--feed-probe` 连续三页返回 3 / 5 / 5 条，正确发现续刷单元 `cell_id=7294257141911650341 / plan_id=7294257258253254693`，`nextOffset 0→6→12`，内容含横屏 `[H]` 与竖屏 `[V]` 项，与手机端同源推荐链路一致。
- **边界（如实说明）**：手机端一小部分依赖真实 `x-tt-token` 个性化权重的内容无法在匿名注册身份下完全复现，其余推荐流与续刷机制已与手机端对齐。

### 二、搜索「搜索服务返回空内容」修复

- **根因**：搜索接口 `search/tab/v` 对部分注册身份返回 `HTTP 200 + 0 字节`（服务端按设备放行的间歇性风控），旧实现直接把空正文交给解析器抛错。
- **修复**：
  - `appSearch` 改为最多重试 1 次：首次遇到空正文即调用 `renewSearchProfile` 重新注册红果身份（优先切回 `hongguo-74932` 画像，失败再轮换），换新身份后重放；
  - 新增 `searchProfile()`：停留在番茄备份源（`aid≠8662`）时先自动切回红果画像，保证搜索始终走红果身份；
  - 两次均为空时抛出可操作提示「搜索服务返回空内容，请稍后重试；这不一定是电视网络故障」，不再暴露解析异常。
- **验证**：新增单测两条（首次空→换身份重试成功；两次空→给出明确报错），线上 `--search-app 修仙` 多画像均可返回 7~9 条结果。

### 三、鸿蒙 6 扫码登录「打开红果扫码」死循环修复

- **根因**：服务端下发的二维码内容是 https 通用扫码页，页面 JS 仅当 `navigator.userAgent` 含 `novelread_lynx`（红果 App WebView 专属标识）才渲染登录确认页；手机相机/系统浏览器扫码永远落入「请打开红果短剧 App 扫一扫」。
- **修复**：
  - `WebLogin.qr(app)` 按所选 App 生成对应深链（红果 `dragon8662://webview?url=…`、抖音 `snssdk1128://webview?url=…`）；
  - TV 端改用 ZXing 将深链直接编码为二维码（`qrBitmap`），编码失败回退服务端图片；手机扫码后由对应 App 自己的 WebView 打开扫码页，自带 App UA，可完成确认；
  - 如所选 App 仍提示「请打开红果短剧 App 扫一扫」（受抖音/红果客户端版本控制），文案明确引导返回改用红果扫码或手机号 + 验证码登录。
- **边界（如实说明）**：手机端抓包显示抖音授权走 App 内加密 SDK（MSSDK），TV 端无法复刻抖音 App 直接识别红果授权码，已保留红果扫码与手机号登录两种回退。

### 验证

- `:core:test`（452 条）、`:app:testDebugUnitTest` 全绿（新增搜索空响应换身份重试用例 2 条，更新推荐签名契约断言）。
- 发布前经 `ai-code-review` 六阶段审查与 `delivery-no-pseudoblock` 闸门检查，未发现阻断级缺陷。
- `:app:assembleRelease` 构建成功，APK 签名与 `com.hongguotv.huawei.screen` 一致；未 ADB 安装，供应用内在线更新。

### 文件

- APK：`hongguo-screen-v0.24.18.apk`
- size：4446709
- SHA-256：`05cbd7cdf92d34e2cf333ba53c5b08d0bf741ca6af4ea11963c1c53c4b96c0fd`
