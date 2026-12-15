# v0.24.12 · 优化换集轻微卡顿：开启 ExoPlayer 队列下一集样本预加载

## 一、问题现象

连续播放自动换集时，每集切换瞬间会有轻微停顿/卡顿一下，随后恢复播放；手动选集重进没有该停顿。

## 二、根因

切集链路已做「下一集取址预取 + 提前加入播放队列」，但 Media3 1.8 的 `ExoPlayer.PreloadConfiguration.DEFAULT` 默认值为 `C.TIME_UNSET`，即**关闭播放列表下一项的媒体预加载**：

1. `maybePrefetch()` 在片尾 30 秒内只取到下一集播放地址与 32KB 头部，随即 `queuePreparedEpisode()` 把下一集 `MediaSource` 追加进播放队列。
2. ExoPlayer 只缓冲当前这一集；下一集的 `MediaPeriod` 创建、轨道选择与样本读取都要等到切集那一刻才开始。
3. 于是每次换集都要现场建 `MediaPeriod`、读取分片、准备解码器，表现为切换瞬间轻微停顿。

## 三、改法

1. `core/.../PrefetchPolicy.kt`
   - 新增 `NEXT_EPISODE_PRELOAD_MS = 12_000L`：下一集预加载 12 秒媒体，覆盖换集后的解码器初始化与起播缓冲，且小于片尾 30 秒预取窗口，保证切集前预加载完成。
2. `app/.../MainActivity.kt` `ensurePlayer()`
   - 播放器创建时调用 `setPreloadConfiguration(ExoPlayer.PreloadConfiguration(...))`，开启队列下一项预加载；下一集在片尾加入队列后，ExoPlayer 即在后台完成该集 `MediaPeriod` 预加载并放入 preload pool，自动切换时直接复用，不再从零加载。
3. 回归测试：`LowEndPlaybackTest.queuedNextEpisodePreloadFitsInsideWarmupWindow` 校验预加载时长常量落在 10~30 秒窗口内。

## 四、验证

- 单元测试：`:core:test` 434/434、`:app:testDebugUnitTest` 378/378 全部通过（新增 1 条预加载窗口用例）。
- 构建：`:app:assembleRelease` 成功，`versionCode 55` / `versionName 0.24.12-huawei-screen`。
- 按要求未通过 ADB 覆盖安装到电视，留待在线更新安装后实机验证换集效果。

## 五、安装包

- 文件：`hongguo-screen-v0.24.12.apk`，4,442,434 字节。
- `versionCode 55` / `versionName 0.24.12-huawei-screen`，应用名「短剧播放器」。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`80b857e479b1b9e98180beb24122eeb8f3be9708b10295c1b3a3ed74a5ef923b`。
