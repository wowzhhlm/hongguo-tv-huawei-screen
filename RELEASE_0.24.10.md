# v0.24.10 · 修复智慧屏播放「播放源暂无数据」（旧导入身份已失效）

## 一、问题现象

智慧屏（ARIS-770D / HarmonyOS 4.3）安装 v0.24.9 后仍显示「播放源暂无数据」，约 14 秒一轮重试。ADB 抓取 `HongguoTV` 日志得到完整诊断行：

```
Home playback recovery exhausted: stage=mobile-model · video-tab-empty G:b=200/0B/h2 · stage=v6-empty · mobile-model=200/0B · stage=default-model · default-model=200/0B
```

即：同一时刻，`video_model`、`default/v1`、`video_tab` 三个取址入口全部返回 `HTTP 200 + 0 字节`，且单次取址仅 400ms 左右（快速空响应，不是超时）。

## 二、根因

`MainActivity.onCreate` 在 v0.23.0 起无条件执行 `DesktopDeviceIdentity.install()`，把一份 2026-11-26 注册的桌面端固定身份（`deviceId=4491981386945068`、`installId=4491981386949164`、旧 `deviceToken`、旧 `klink_egdi`）写入 `PlaybackDeviceSession.shared`。

- 这份身份当时可用（新匿名注册设备被回 0B），但 2026-12-15 已全线失效：用它请求任何播放取址入口都回 `HTTP 200/0B`。
- 更糟的是 `installImportedIdentity` 把 `imported = true` 锁死，`rotate()` 直接返回 `false`，`streamLadderWithBackup` 的「换备用设备重新注册」和 V6 兜底全部被跳过，只剩失败。

对照验证（`--play-fetch 7705118430214507544`）：

```
--imported-identity（共享会话装旧导入身份） → fetch FAIL EmptyPlaybackResponseException
默认路径（匿名注册新设备）                  → 1080P bytevc1, HTTP 206, bytes=65536, keyed=true
```

另外，用 `--profile-tag` 对画像池 5 套画像（xiaomi14-73932 / pgt-74332 / samsung-73932 / honor-73932 / redmi-71332）分别实测，匿名注册后全部可正常取址。

## 三、改法

1. `app/.../MainActivity.kt`：移除启动时的 `DesktopDeviceIdentity.install()`，恢复匿名注册；`streamLadderWithBackup` 的换设备轮换、V6 兜底重新生效。
2. `core/.../Probe.kt`：新增两个诊断开关便于回归对照——`--imported-identity`（复现旧导入身份）与 `--profile-tag <tag>`（固定画像）。

## 四、验证

- 单元测试：`:core:test` 433/433、`:app:testDebugUnitTest` 377/377 全通过。
- 实机（智慧屏 192.168.3.83:5555，覆盖安装 v0.24.10 后启动）logcat：
  - `Home first-frame elapsedMs=118`（首帧）
  - `Playback ready episode=1 preloaded=false reused=false elapsedMs=790`
  - `Playback first frame episode=1 ... elapsedMs=774`
  - `Video frame offset 44ms`（渲染推进）
  - 全程无 `Home playback recovery exhausted` 与「播放源暂无数据」。
- PC 侧对照：`--play-fetch 7705118430214507544` 匿名注册身份可取 1080P bytevc1、HTTP 206。

## 五、安装包

- 文件：`hongguo-screen-v0.24.10.apk`，4,441,620 字节。
- `versionCode 53` / `versionName 0.24.10-huawei-screen`，应用名「短剧播放器」。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`ad0b88cff2a138a2a907655a69786a676e8412ac56dda13e1f228a9017f62151`。
