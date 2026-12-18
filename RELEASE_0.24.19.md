# 红果短剧 TV 版 v0.24.19

## 本次改动：搜索恢复可用 + 扫码登录二维码格式可切换

以桌面版 `hongguo-desktop` v1.2.24 的实现路径为参照，修复搜索在电视与本机均返回空内容的问题；扫码登录改为优先使用官网原始二维码并提供 App 深链格式切换；推荐页去重提示改为可执行指引。

### 一、搜索恢复（最高优先级）

- **定位**：电视已在线，通过 ADB 进入搜索页复现，抓到应用日志：App 搜索接口 `search/tab/v` 连续两次返回 `HTTP 200 + 0 字节`，换身份重试后 `device_id` 不变，因此 0.24.18 的"换身份重试"不能解决。本机探针用全部画像/签名形态复测同样为 200 + 0 字节，说明是服务端对该匿名身份的风控，而非电视网络故障。
- **桌面版参照**：`hongguo-desktop` 的搜索在网络层要求 `committed_identity_loader()`（长期使用、已落盘的 `desktop-device.json` 身份），并有 `web_search.py` 的官网候选兜底（`/api/search/result` 不可用时改 `/api/search/suggestion`），`search.py` 再用主标题补齐同一剧集家族的季。
- **修复**：
  - `appSearch` 请求参数对齐桌面版实抓协议（`tab_name=feed`、`search_source=1`、`count=0`、`use_correct=false`）；
  - 新增 `websiteSearchFallback`：App 接口仍为空时，调用官网同源联想接口 `/incent_resource/suggestion`（`app_id=8662`，count=20），把 `suggest_list[].video_data` 组装成与 `search/tab` 同形的响应，复用 `SearchPayload.parse` 的清洗、去重与关键词排序；
  - 参照桌面版 `fallback_query`，对含冒号的完整剧名（如"凡人修仙：我有一尊造化仙鼎"）自动用冒号前主标题再查一次，保留同一剧集家族的其他季。
- **真机验证**：电视安装本版后搜索"凡人修仙：我有一尊造化仙鼎"返回 22 部（含多季），搜索面板正常翻页显示；`--search-app 修仙` 本机同时返回 13 部。官网 `/api/search/result` 在本机出口仍为 444，与桌面版结论一致。
- **边界**：官网联想接口只提供第一页，因此兜底路径下 `hasMore=false`；若 App 搜索接口恢复放行，仍走原分页协议。

### 二、扫码登录二维码格式（尽力修复）

- **桌面版参照**：`service/qr_login.py` 直接使用官网 `get_qrcode` 返回的 `qrcode` PNG 图片，不作深链改写；前端提示"使用红果短剧 App 扫码登录"。
- **修复**：
  - TV 扫码二维码默认显示官网原始 PNG（不再默认编码自定义深链），避免鸿蒙 7 红果 App 提示"不支持当前二维码"；
  - 弹窗新增"切换为 App 深链二维码"按钮，可在官网二维码与深链二维码之间切换作为备用路径；
  - 深链 scheme 更新：红果 `dragon8662://webview/?url=`、抖音 `aweme://webview/?url=`（鸿蒙原生抖音沿用 iOS 侧 scheme，Android 侧 `snssdk1128://` 会被识别为红果授权码）；
  - 文案明确要求用 App 内"扫一扫"，不要用系统相机，并给出两种二维码均失败时的手机号登录回退。
- **边界**：抖音能否识别红果授权码仍受客户端版本控制，TV 端无法复刻 App 内 MSSDK 授权；桌面版同样只使用官网二维码，未宣称抖音直扫一定可用。

### 三、推荐页去重提示

- 提示文案由"可稍后换一批"改为"请点上方『换一批』重置去重"；`换一批` 按钮已在代码中清除游标与缓存，文案与实际操作对齐。

### 验证

- `:core:test` 454 条全绿，`:app:testDebugUnitTest` 通过（新增搜索兜底、主标题补季两条用例）。
- 电视 ADB 在线真机验证：搜索"凡人修仙：我有一尊造化仙鼎"得到 22 部结果；扫码弹窗默认显示官网二维码且格式切换按钮可用。
- 发布前经 `ai-code-review` 六阶段审查与 `delivery-no-pseudoblock` 闸门检查。
- `:app:assembleRelease` 构建成功；交付形态为应用内在线更新，验证阶段曾通过 ADB 临时安装。

### 文件

- APK：`hongguo-screen-v0.24.19.apk`
- size：4447472
- SHA-256：`4ae56dd387defc50f2a9cb0109b0ad489df8cd52c53f25541e2306da7e08e9f9`
