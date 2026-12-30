# v0.24.30 发布说明（2026-12-31）

## 本版内容

### 1. 详情页增加热度指标
- 真网对照确认桌面版 V38 详情响应 `video_data` 自带 `followed_cnt`、`series_play_cnt`、`hot_score`（如「公路求生榜一第四季」分别为 2396409 / 13893494 / 54813759）。
- `DesktopLinkV6.parseDetail` 解析三项真实指标并透传至 `Series`；`Series.heatSummary()` 统一格式化（万级一位小数、千万级取整），在「剧集详情」页标题下方显示 `❤ 239.7万 追剧 · ★ 1389万 播放 · 热度 5481万`。
- 指标全部缺失时回退榜单真实热度文案（`heatText` / `metricsText`），不编造数值；旧版随心看播放页的热度行保持不变。

### 2. 首页推荐支持按热度 / 上新
- 根因：默认首页推荐走未登录 `tab_type=36` 固定窄池，真网 3 批采样去重后仅 18 部、三批交集 7 部，与榜单池几乎隔离。
- 首页顶部新增「热度」「上新」胶囊，与「推荐 / 漫剧 / 真人剧 / 换一批」共用焦点链；模式持久化到 `ViewingPreferences.homeFeedMode`。
- 热度/上新走官方找剧筛选通道 `sort=hot_score` / `sort=online_time`，与默认推荐池隔离；`FilteredDiscoveryParser` 补解析 `vertical` 与 `play_cnt`，沿用横屏过滤，整页被过滤空时自动续读最多 3 页。
- 真网验证：`hot_score` 24 条（3 竖屏）、`online_time` 24 条（14 竖屏），两两交集为 0，均非默认窄池。

### 3. 预约榜进详情 HTTP 404 分流
- 根因：预约榜 5 页 93 条全部 `reservationOnly=true`、`episodeCount=0`，未上线剧没有详情与分集；旧链路最终回退官网 `/detail?series_id=` 返回 HTTP 404。
- `ComicRank.parse` 保留 `reservationOnly` / `expectedPublishText` / `subscribeText` / `heatText` / `metricsText`；进入预约剧直接展示「预约剧 · 尚未上线」页（含热度、预约人数、预计上线时间与简介），不发详情请求；兼容旧缓存下预约榜 404 兜底分流。

## 发布前质量闸门
- 代码审查：10 个变更文件、无密钥命中、无阻断问题；2 条建议（整页竖屏空页续读、预约页返回文案）已当场修复。
- 单元测试：core 494/494、app 390/390 全部通过，含新增 `HeatAndReservationTest` 4 项回归。
- 构建：`:app:assembleRelease` 成功；APK 4,468,718 B，签名证书与 v0.24.20~v0.24.29 一致，可直接覆盖安装。
- 真网协议验证：详情热度、热度/上新筛选、预约榜字段三项全部命中真实服务端数据。
- 真机验收说明：电视 ADB 已授权，但系统 PackageInstaller 安装会话僵死（`adb install -r` 与 `pm install` 均停在 `Performing Streamed Install` 超时，旧版应用仍可正常启动），故未能通过 ADB 覆盖安装。可用电视「设置 → 检查更新」升级到 76 后按下列清单验收；如仍提示安装失败，重启电视后重试即可恢复系统安装服务。

## 真机验收清单（升级后）
1. 首页随心看顶部出现「热度」「上新」，点击后标签变为「热度推荐 · 随心看」/「上新推荐 · 随心看」，推荐内容换批且全横屏。
2. 任意剧集「剧集详情」页标题下显示热度行（追剧 / 播放 / 热度，或榜单热度文案）。
3. 排行榜 → 预约榜 → 点击榜首，显示「预约剧 · 尚未上线」及预计上线时间，不再出现「内容请求失败（HTTP 404）」。
