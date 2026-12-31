# 红果短剧 TV 版 v0.24.35（versionCode 81）

## 本版变更

修复搜索页「搜索失败，请检查网络后重试」误报：App 搜索主接口持续返回 200 + 0 字节期间，官网联想兜底只有在标题连续包含完整查询词时才返回结果；一旦没有精确标题命中（如搜索「诸天葬帝」），兜底结果为空并把正常的"无精确匹配"报成网络故障。现改为：

- 联想兜底按相邻二字（bigram）命中数排序，精确匹配为空时返回相关剧集，并在搜索标题注明「未找到精确匹配，相关推荐 N 部」。
- 联想接口可达但没有相关剧集时，返回正常空结果，界面显示「未找到相关剧集，请换个剧名试试」，不再报「搜索失败，请检查网络后重试」。
- 只有主接口与联想接口同时不可用时才保留服务不可用错误。

### 代码改动

- `core/src/main/kotlin/com/hongguotv/core/SearchPayload.kt`：新增 `related(items, keyword)`，只对中文查询生效，按查询词相邻二字片段在候选标题中的命中数降序排列，至少命中一个片段才纳入。
- `core/src/main/kotlin/com/hongguotv/core/ContentRepository.kt`：
  - `CatalogPage` 新增 `related: Boolean = false`，标记该结果为相关推荐而非精确命中。
  - `suggestionCells(query)` 改为返回 `JSONArray?`：返回 null 表示联想接口请求/解析失败；返回空数组表示接口正常但无带 `video_data` 的条目。
  - `websiteSearchFallback(keyword, type, page)`：精确匹配为空时用 `SearchPayload.related` 生成相关结果并带 `related = true`；联想可达但无相关剧集时返回空 `CatalogPage` 而非 null；仅联想接口不可达时返回 null，触发原有的「搜索服务返回空内容」错误。
  - `appSearch` 透传兜底结果的 `related` 标记。
- `app/src/main/kotlin/com/hongguotv/nativeapp/MainActivity.kt`：搜索标题按状态区分「未找到相关剧集，请换个剧名试试」/「未找到精确匹配，相关推荐 N 部」/「找到 N 部」。
- `core/src/test/kotlin/com/hongguotv/core/ContentRepositoryTest.kt`：新增 `blankSearchWithReachableSuggestionsReturnsRelatedTitlesInsteadOfFailure`、`reachableSuggestionsWithoutRelatedTitlesReturnEmptyPageNotError`。
- `core/src/test/kotlin/com/hongguotv/core/SearchPayloadTest.kt`：新增 `relatedFallbackRanksByAdjacentBigramHits`。
- `build.bat`：版本升至 81 / 0.24.35。

## 故障诊断

- 电视端搜索「诸天葬帝」显示「搜索失败，请检查网络后重试。」与「搜索服务返回空内容，请稍后重试；这不一定是电视网络故障」。
- 本机复现（`SearchDiag`）：「诸天葬帝」「山海藏墟」「灵葫仙缘」均走主接口空响应路径；`searchWire` 三种签名形态（`profile` / `profilev5` / `profilev5only`）在 `api5-normal-sinfonlinea`、`api5-normal-sinfonlineb`、`api5-normal-lq`、`api5-normal-lf` 上全部为 `HTTP 200 + 0 字节`；`/reading/bookapi/search/tab`、`/v` 为 404，`/search/page/v` 为 200 + 0 字节；官网 `/api/search/result` 返回 `HTTP 444 Access Denied`。
- 唯一可用的是官网联想接口 `https://hongguoduanju.com/incent_resource/suggestion?app_id=8662`：对「诸天葬帝」返回 20 条联想词，其中 13 条带完整 `video_data`，但标题都不连续包含「诸天葬帝」（相关剧为《葬帝归来，无敌诸天》《暮年大帝，再战诸天》等）；首条 `name=诸天葬帝` 的 `video_data` 为空对象。原兜底只保留标题包含完整查询词的条目，因此返回空并被当成服务故障。
- 「山海藏墟」「灵葫仙缘」等有精确标题命中的查询，原本就能通过联想兜底返回结果，说明搜索并非网络故障。

## 真网验证

- `SearchDiag 诸天葬帝`：`SHORT items=9 related=true`，前两条为《葬帝归来，无敌诸天》《暮年大帝，再战诸天》。
- `SearchDiag 山海藏墟`：`SHORT items=17 related=false`，精确结果保持原顺序。
- `SearchDiag 不存在的剧名xyz`：返回相关命中（标题含「不存在」的剧集），不再抛错。

## 真机验证

- 设备：ARIS-770D（Android 12，3840x2160，`192.168.3.83:5555`），`com.hongguotv.huawei.screen` versionCode 81 / `0.24.35-huawei-screen`，`lastUpdateTime 2027-01-01 02:09:06`；`pm install -r` 自动确认安装成功。
- 搜索页点最近搜索「诸天葬帝」：标题 `搜索 · 诸天葬帝`，状态 `未找到精确匹配，相关推荐 8 部`，列表首项《葬帝归来，无敌诸天》全 145 集，另有《暮年大帝，再战诸天》《暮年大帝，再临诸天第二季/第三季》等，底部 `共 8 部 · 已加载完毕`；日志 `HGSEARCH related=诸天葬帝 count=8`。
- 搜索页点最近搜索「山海藏墟，无眼窥天第十一季」：标题 `找到 15 部`，底部 `共 15 部 · 已加载完毕`，精确搜索路径未受影响。

## 质量闸门

- 单元测试：core 497/497、app 394/394 通过。
- `:app:assembleRelease` 通过；APK 版本 `81 / 0.24.35-huawei-screen`。
- APK：`D:\WorkBuddy产出\outputs\hongguo-screen-v0.24.35.apk`，4,471,989 B，SHA-256 `d463701fd17f117ccfb56b8e402b8f63e2e9fd5c9567a5cf63466a7d497f8800`。
- APK 签名校验通过，证书 SHA-256 `6A:20:5E:75:09:E7:0D:8E:E5:34:C3:9A:82:D9:5B:7C:67:5A:1C:2E:92:D0:42:06:29:B7:34:1C:E2:E4:D6:BC`，与前版一致。
