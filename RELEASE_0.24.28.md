# v0.24.28-huawei-screen 发布说明

发布日期：2026-12-27
versionCode：74
APK：`hongguo-screen-v0.24.28.apk`，4,461,706 字节
SHA-256：`1fb299d6ac4ad206280dc60a9beb6231fda9f97695ebc08bb54dd1f60cb11962`
签名证书 SHA-256：`6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`（与 v0.24.20~v0.24.27 相同，可覆盖安装）

## 本版变更：修复「搜索进入剧集提示分集数据异常」

### 1. 根因定位（手机 HAR + 桌面端自抓包交叉验证）

- 「搜索 → 进剧集」路径与首页推荐/选集预热不同：搜索结果没有本地详情预热缓存，会直接暴露详情请求失败。
- 桌面版 v1.2.38 通过 MITM 抓包证实，当前仍有效的详情协议为 `POST /novel/player/multi_video_detail/v1/`（28 项 query、`_rticket`、gzip body、旧版 medusa/helios、license `1588093228`），响应 226 KB~937 KB 全量数字 vid；同一形态在 `api5-normal-lq.fqnovel.com`、`api5-normal-hl.fqnovel.com`、`api5-normal-sinfonlinea.fqnovel.com` 三域均可通过。
- 该接口在服务端偶发返回 `HTTP 200 + 0 字节`（匿名与登录态均可能命中）。旧代码只请求单一 `lq` 域一次，空响应后直接退 V6（同样可能为空）与网页 SSR；网页 `detail` 的 `vid_list` 仅给 3 个 `v1_` 前缀网页播放器编号且集数残缺，数字校验失败后抛出「分集数据异常」。
- 手机端鸿蒙 7 红果 HAR 中的 `POST /novel/player/video_detail/v1/`（`os=openHarmony`、`version_code=74932`、license `279266862`）经协议复刻 replay 仍返回 `200 + 0B`，其 `x-medusa` magic 与 TV 现有 V5 不一致，故不引入手机端协议。

### 2. 修复策略

- `DesktopDetailV38.request` 新增 `host` 参数，保持签名形态完全不变，仅切换目标域。
- `ContentRepository.fetchDetail` 改为 **V38 三域 failover**：`lq → hl → sinfonlinea` 依次独立重试（换 host + 新 `_rticket`），仍空才退 V6 与网页 SSR。
- 新增 `HGDETAIL` 诊断日志（经 `FeedTrace` 输出到 `logcat -s HongguoTV:V`）：
  - `HGDETAIL v38-ok host=… id=… episodes=…`
  - `HGDETAIL v38-empty host=… id=…`
  - `HGDETAIL v6-empty id=…`、`HGDETAIL web-invalid id=… count=… first=…`
- 网页 SSR 最终兜底失败文案由「分集数据异常」改为「分集数据暂不可用，请稍后重试」。
- 新增回归测试 `DetailHostFailoverTest`：模拟前两域返回空正文、第三域返回合法 JSON，验证三域请求顺序与分集解析；同步更新 `FeedStartupCacheTest` 的请求次数断言。

## 验证（真机，192.168.3.83:5555，ARIS-770D 3840×2160，未登录）

- 安装 final release（versionCode 74 / `0.24.28-huawei-screen`），`dumpsys package` 核对版本成功。
- 首页冷启动：`HGFEED` 连续 3 页 `signed=true tab=36 … vertical=0`，`rank … inV=0 outV=0`，推荐页横屏策略未回退。
- **搜索 → 进剧集批量验收**（搜索「凡人修仙：我靠小树苗逆仙途」的 23 条无缓存结果，逐一进入详情）：共 15 次详情加载全部命中 `HGDETAIL v38-ok host=api5-normal-lq.fqnovel.com`，UI 均正确显示「选集分组 · 共 N 集」（20 / 234 / 115 / 78 / 116 / 118 / 108 / 537 / 1000 / 70 / 120 / 85 / 130 等），**0 次「分集数据异常」、0 次「分集数据暂不可用」**。
- 单元测试：`:core:test` 与 `:app:testDebugUnitTest` 全量通过；`:app:assembleRelease` 构建成功。

## 升级

- v0.24.27 及更早版本可在电视端「设置 → 检查更新」升级到本版（74），覆盖安装保留收藏与观看记录。
- 抓包调试环境已恢复：系统代理关闭、桌面播放器 `net:settings` 恢复 `proxy=off`、临时 `HGMITM` 根证书已移除。
