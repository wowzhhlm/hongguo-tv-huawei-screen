# v0.24.9 · 修复「播放源暂无数据 / 播放信息接口返回空响应」

## 一、问题现象

官方播放源在 2026-12-15 抓包中已切换到新的请求形态：官方 App 注册响应会同时下发 `klink_egdi` 与 `device_token`，随后的播放请求在 query 中回传 `klink_egdi`，并在请求头携带 `x-tt-token`。旧版客户端这两个设备身份要素均未回传：

- 注册响应的 `klink_egdi` 未解析、未写入会话画像；
- `PlaybackDeviceSession.toProfile` 丢弃了注册下发的 `deviceToken`；
- 取址请求把令牌放在未定义的 `device_token` 头，而非官方抓包使用的 `x-tt-token`；
- `video_tab` 备用取址请求完全不带设备令牌。

服务端将缺少完整设备身份的请求判为异常客户端，返回 `HTTP 200 + 0 字节` 或空模型，界面最终显示「播放源暂无数据」「播放信息接口返回空响应」。

## 二、改法

1. **注册响应解析**：`DeviceRegister.Registered` 新增 `klinkEgdi`，`parse()` 读取响应中的 `klink_egdi`。
2. **会话画像补全**：`PlaybackDeviceSession.toProfile` 将注册下发的 `klink_egdi` 写入画像，并保留 `device_token`，供后续请求复用。
3. **取址 query 回传**：`MobilePlayback.query` 在所有播放模型请求中带上 `klink_egdi`。
4. **令牌头对齐抓包**：`MobilePlayback` 与 `VideoTabLink` 统一发送 `x-tt-token`；`ContentRepository` 在主链路、备用接入点与 `streamLadderVideoTab` 中传入 `deviceToken`。
5. **V6 签名形态对齐**：`DesktopLinkV6` 的 openHarmony 请求按抓包顺序与字段集合签名，不再向 query 追加 `_rticket`（`Signer.signPlayback` 增加 `includeTicket` 开关，旧 Android 链路保持不变）。

## 三、验证

- 单元测试：`:core:test` 433/433、`:app:testDebugUnitTest` 377/377 全通过。
- 抓包对应剧集实网回归：
  - `--verify-series 7714600481951059006`：154/154 集成功（5 档 bytevc1）；
  - `--verify-series 7716780478744759358 --limit 60`：60/60 成功；
  - `--verify-series 7711767960511056920 --limit 60`：60/60 成功；
  - 最终代码复测 `--verify-series 7714600481951059006 --limit 8`：8/8 成功；
  - `--play-fetch 7717760893915778072`：5 档，最高档 `HTTP 206`、`bytes=65536`、`keyed=true`。
- 新增/沿用探针：`--model-probe <videoId>`、`--verify-series`、`--feed-series-scan`、`--play-fetch`。

## 四、安装包

- 文件：`hongguo-screen-v0.24.9.apk`，4,441,925 字节。
- `versionCode 52` / `versionName 0.24.9-huawei-screen`，应用名「短剧播放器」。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`5bc38b2a6d1b525ecedcf5a52cea87dac4b961860ace0ac1623c1d56df2d596e`。
