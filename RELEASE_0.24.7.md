# v0.24.7 · 搜索改走 App 内容通道，修复「内容请求失败（HTTP 444）」

## 一、故障现象

电视端搜索任意关键词，界面报：

```
内容请求失败（HTTP 444）
```

`444` 不是应用自定义错误码，而是服务端返回的真实 HTTP 状态（nginx 非标准码，表示直接断开、不回正文）。

## 二、根因（实测）

### 1. 电视搜索一直走的是官网接口，而它已被站点风控接管

`MainActivity` 的搜索页与翻页、手机遥控搜索都直接调用 `ContentRepository.searchAll`：

```
GET https://hongguoduanju.com/api/search/result?query=<关键词>&page=1
```

2026-12-14 实测：该接口对任何客户端（含完整 Chrome UA、带 `Referer`）一律返回：

```
HTTP 444
<!DOCTYPE html><html><body><h1>Access Denied</h1>
<p>X-TT-System-Error: 3</p><p>Oncall ID: 783</p></body></html>
```

同一时间官网首页与榜单页仍为 `200`，说明不是整站封禁。查看站点 HTML 可见原因——搜索接口被接入了字节 `sdk-glue` 风控（bdms 精确匹配这两条路径）：

```html
<script data-sdk-glue-default="init">window._SdkGlueInit({
  self:{aid:8662,pageId:48688},
  bdms:{paths:{include:["^/api/search/result/?$","^/api/search/suggestion/?$"]},ddrt:3,track:{mode:0}}
})</script>
```

也就是说：这两个搜索接口必须由浏览器侧 SDK 生成签名后才放行，原生客户端拿不到这套签名，**任何时刻调用都只会拿到 `444`**，把它当兜底等于把确定性失败当成最终错误。

### 2. App 内容通道的搜索请求本身也不完整

`reading/bookapi/search/tab/v` 按设备放行。用仓库原来的固定 vendor 设备身份（未注册）请求：

```
variant=legacy; status=200; bytes=0
```

`200 + 0 字节` → `appSearch` 解析失败 → 旧逻辑回落到官网 → 用户看到 444。用与播放同一份**注册身份**（`device_register` 下发的 `device_id` / `install_id` + Cookie）请求，同一接口立即正常：

```
variant=profile-gorgon-cookie-ua;   status=200; bytes=67168; code=0
variant=profile-v5-cookie-ua;       status=200; bytes=67198; code=0
variant=profile-v5only-cookie-ua;   status=200; bytes=67198; code=0
```

手机端抓包（`HttpShark12-14_12_02_14.har`，192 条，aid 8662 / `openHarmony` / `7.4.7.32`）中，同域搜索相关请求只带 `x-helios` + `x-medusa`（无 `x-gorgon` / `x-khronos` / `x-argus` / `x-ladon`），并回传注册下发的 Cookie，与上表 `v5only` 形态一致。

### 3. `tab_type` 选错，首屏条目过少

同一关键词按不同 tab 实测：

| `tab_type` | 含义 | 返回 |
| --- | --- | --- |
| 11 | 综合 | 6 行混排（5 条剧集） |
| **29** | **剧集** | **20 行，19 条剧集（完整封面/集数/热度）** |
| 30 | 视频 | 20 条切片视频（非剧集） |
| 31 | 讨论 | 讨论帖 |

原实现用 `11`（综合）当短剧搜索，即使接口通了首屏也只有 5 条。

## 三、改法

1. **搜索统一走 App 内容通道**：`search()` 直接调用 `appSearch`，删除官网 `/api/search/result` 兜底（`searchAll` 仅保留给探针对照）。
2. **搜索复用播放的注册身份**：`appSearch` 通过 `playbackSession.profile(http)` 取注册身份（`device_id`、`iid`、Cookie），query、UA、签名三者同源，不再使用固定 vendor 设备号。
3. **签名切到 v5 形态**：新增 `Profile.v5Signer`（进程内缓存，保证 medusa 的 nonce 与启动时间稳定），只发 `x-helios` + `x-medusa`，并带 `Cookie` 与画像 `User-Agent`。
4. **`tab_type` 改为 29（剧集）**：`ContentType.SHORT.searchTab = 29`，一页 19–20 条。
5. **关键词过滤**：沿用 `SearchPayload.prioritize`，服务端对无匹配词返回的推荐列表不再被当作搜索结果；纯字母查询仍保留拼音召回。
6. **错误文案**：`444` 等风控断连转换为「搜索服务暂时不可用，请稍后重试」，不再把状态码原样抛到遥控界面。
7. **界面接入点**：`MainActivity` 搜索首屏/翻页、`PhoneConsole` 手机遥控搜索均改为 `repository.search(...)`。

## 四、验证

- 五种取址形态对照：`legacy` = `200/0B`；注册身份四种形态均 `200 / 63–67KB / code 0`。
- 多关键词两页回归：

  ```
  重生：20 + 20    修仙：20 + 20    都市：20 + 20
  总裁： 5 +  6    灵葫仙缘：8 + 1
  ```

- 联想词（官网 `incent_resource/suggestion`，未被风控）：`总裁`、`修仙` 各返回 8 条。
- 单元测试：`:core:test` 432/432、`:app:testDebugUnitTest` 375/375 全通过。
- 新增探针：`--search-app <关键词> [--pages N] [--comic]`、`--search-wire <关键词> [--tab N] [--profile <tag>]`、`--suggest <关键词>`。

## 五、安装包

- 文件：`hongguo-screen-v0.24.7.apk`，4,440,602 字节。
- `versionCode 50` / `versionName 0.24.7-huawei-screen`，应用名「短剧播放器」。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`73b004954f5e4257f672eb1cf2e1432353cab28723da33132fae593515863db2`。

## 六、已知限制

- 官网搜索接口受 `sdk-glue` 保护，原生客户端不再具备该通道；官网首页、榜单、联想不受影响。
- 漫剧（`tab_type 19`）在当前搜索响应中不再下发，电视端搜索以短剧为主，漫剧搜索会提示「漫剧搜索暂不可用」。
