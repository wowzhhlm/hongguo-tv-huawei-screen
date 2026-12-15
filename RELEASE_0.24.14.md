# v0.24.14 · 回退预加载与解码器预暖，修复换集黑屏/闪屏与 VVC 误报

## 一、问题现象

v0.24.13 相比此前版本出现负优化：

- 换集时出现黑屏、闪屏，卡顿未解决；
- 部分集数播放时提示「本集低档为 VVC（bytevc2）编码，电视无法解码」。

## 二、根因

1. v0.24.13 开启 `experimentalSetEnableMediaCodecVideoRendererPrewarming(true)` 后，ExoPlayer 会为下一集用备用视频渲染器额外初始化一个 `MediaCodec` 实例。电视端硬件解码器实例数有限，预暖解码器与当前播放解码器争抢资源，且预暖失败/切换窗口内切到备用渲染器会短暂黑屏或闪屏。
2. 预暖占用解码器导致正常播放路径解码失败时，回退阶梯会继续降档；部分集数低档位为 VVC（bytevc2），最终命中确定性失败并提示电视无法解码。该提示本身是既有兜底逻辑，但被预暖触发的解码失败链路误触发了。
3. v0.24.12 的队列样本预加载与 v0.24.13 的渲染器预暖叠加，进一步扩大了并发解码器占用与切换时序问题。

## 三、改法

全部回退 v0.24.12 / v0.24.13 的播放优化，回到 v0.24.11 的稳定播放行为：

- `app/.../MainActivity.kt`：移除 `ExoPlayer.PreloadConfiguration` 设置，恢复默认队列行为；保留 `ensurePlayer()` 其余配置与 v0.24.11 的切后台恢复续播逻辑。
- `core/.../PrefetchPolicy.kt`：移除 `NEXT_EPISODE_PRELOAD_MS` 常量。
- `app/.../PlaybackRenderers.kt`：移除 `experimentalSetEnableMediaCodecVideoRendererPrewarming(true)`。
- 删除 v0.24.12 的 `queuedNextEpisodePreloadFitsInsideWarmupWindow` 与 v0.24.13 的 `videoRendererEnablesCodecPrewarming` 两条测试。

## 四、验证

- 单元测试：`:core:test` 433/433、`:app:testDebugUnitTest` 378/378 全部通过。
- 构建：`:app:assembleRelease` 成功，`versionCode 57` / `versionName 0.24.14-huawei-screen`。
- 未通过 ADB 安装到电视，由在线更新安装后实机验证。

## 五、安装包

- 文件：`hongguo-screen-v0.24.14.apk`，4,441,933 字节。
- `versionCode 57` / `versionName 0.24.14-huawei-screen`，应用名「短剧播放器」。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`805aa05beeb8fdcf9d1abe080003ba123741bcf31fae6d28ece79d66408d2cba`。
