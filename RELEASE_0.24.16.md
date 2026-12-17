# 红果短剧 TV 版 v0.24.16

## 本次修复：设备注册失败 + 主源失败自动切番茄备份

依据 2026-12-17 两份 HttpShark 真机抓包（`HttpShark12-17_12_32_11.har` 含红果+番茄双端，`HttpShark12-17_12_44_32.har` 为红果 8662 单端全量），定位并修复部分短剧报「播放设备注册失败」的问题。

### 根因

1. **注册接口形态过时**：旧实现走 `log5-applog-lf.fqnovel.com` + 简化 query + 无签名头。真机现网实际走 `log-klink.zijieapi.com/service/2/device_register/` + 29 项全量设备参数 query + `x-helios`/`x-medusa` 两个签名头，query 必须字母序。服务端按新形态校验，旧请求被判异常客户端，间歇返回空响应或 `device_id=0`，上层即报「播放设备注册失败」。
2. **设备画像与现网不一致**：画像池内全是 Android 假机型（Xiaomi 14 / PGT-AN10 等），版本 7.1/7.3/7.4.3 混用；真机实抓为 openHarmony 7 / 7.4.9.32 / LEM-AL50。注册身份与后续播放 query 的版本、aid、package 拼接矛盾，进一步触发风控。
3. **播放请求版本硬编码**：`playbackRequest` 固定 73932、`singleVideoModel` 固定 73532，未取注册画像版本，造成同一会话内身份自相矛盾。

### 改动

- 新增 `DeviceRegister.klinkUrl` / `klinkHeaders`：按抓包重建 klink 注册形态，全量参数字母序 query，`x-ss-stub` 小写，签名参数从实际请求 URL 反解（消除签名与请求 URL 顺序漂移）。klink 失败自动回退老接口，双通道。
- 新增 `hongguo74932`（红果 aid=8662 / com.phoenix.read.next）与 `fanqie74932`（番茄 aid=1967 / com.dragon.read.next）两套真机画像，置于画像池队首；注册 UA（完整 app 串）与取址 UA（纯 Cronet 串）按抓包分离。
- `DeviceRegister.payload` 的 `aid` / `package` / `os` / `device_platform` / `display_name` / `app_name` 改为取自当前画像，不再写死红果 Android 值。
- `playbackRequest` / `singleVideoModel` 版本改为取注册身份画像，移除 73932 / 73532 硬编码。
- **备份源切换**：红果主源全套链路失败后，自动切到番茄身份重新注册并取址（`rotateTo` + V6 链路），同一短剧 id 在番茄侧重新取播放模型，确保可播；切源失败不影响原有错误上报。
- `DesktopLinkV6` 接受 74932 画像；`v6For` 按身份来源选红果/番茄画像，避免跨 aid 拼接。

### 验证

- `:core:test`、`:app:testDebugUnitTest` 全绿（新增 `DeviceRegisterKlinkTest` 4 条契约测试 + `BackupDevicePlaybackTest` 3 条备份源测试）。
- 发布前经 `delivery-no-pseudoblock` 闸门与 `ai-code-review` 六阶段审查，发现并修复 1 处阻断级缺陷（注册签名参数顺序与请求 URL 不一致），修复后重跑测试与构建。
- `:app:assembleRelease` 构建成功，未通过 ADB 安装，供在线更新测试。

### 文件

- APK：`hongguo-screen-v0.24.16.apk`
- size：4444921
- SHA-256：`7036b002f7b2714cfe5e91dc329f809a74c888288e7500ac3f1eb2b004b1e32f`
