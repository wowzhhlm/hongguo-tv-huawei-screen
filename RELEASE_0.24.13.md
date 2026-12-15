# v0.24.13 · 换集继续优化：备用渲染器预暖解码器，消除切换点重建解码器停顿

## 一、问题现象

v0.24.12 开启队列预加载后换集已有好转，但自动换集时仍有轻微卡顿。预加载只解决了下一集的媒体数据缓冲，未解决切换点的视频解码器初始化/重建。

## 二、根因

1. 相邻剧集的清晰度、编码档次或分辨率可能不同；换集时 `MediaCodecVideoRenderer` 需要为新格式重新创建 `MediaCodec` 并完成 `configure/start`，TV 芯片上这通常带来数百毫秒的停顿。
2. Media3 1.8 提供视频渲染器预暖机制（`experimentalSetEnableMediaCodecVideoRendererPrewarming`），默认关闭。开启后 ExoPlayer 为视频轨道创建备用渲染器；队列中下一集完成预加载与选轨后，提前用备用渲染器初始化下一集格式的解码器，切集时直接切换到已预暖的渲染器。此前未开启该开关，预加载只缓冲了样本，解码器仍要等到切集瞬间才创建。

## 三、改法

`app/src/main/kotlin/com/hongguotv/nativeapp/PlaybackRenderers.kt`：

- `playbackRenderers()` 增加 `.experimentalSetEnableMediaCodecVideoRendererPrewarming(true)`。
- 与 v0.24.12 的 `ExoPlayer.PreloadConfiguration(12s)` 配合：下一集加入播放队列 → 后台预加载 `MediaPeriod` 与样本 → 备用渲染器提前初始化下一集解码器 → 自动换集复用预暖结果。
- 若设备解码器资源不足导致预暖失败，ExoPlayer 会在本次切换内自动停用预暖并回退到原有切换路径，不影响播放。

`app/src/test/kotlin/com/hongguotv/nativeapp/PlaybackRenderersTest.kt`：

- 新增 `videoRendererEnablesCodecPrewarming`，校验渲染器工厂已开启解码器预暖开关。

## 四、验证

- 单元测试：`:core:test` 434/434、`:app:testDebugUnitTest` 379/379 全部通过（新增 1 条预暖开关用例）。
- 构建：`:app:assembleRelease` 成功，`versionCode 56` / `versionName 0.24.13-huawei-screen`。
- 按要求未通过 ADB 安装到电视，留待在线更新安装后实机验证换集效果。

## 五、安装包

- 文件：`hongguo-screen-v0.24.13.apk`，4,442,475 字节。
- `versionCode 56` / `versionName 0.24.13-huawei-screen`，应用名「短剧播放器」。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`44c69b817ba6037b9638c6a22c4e11734961eb779e93c80919f895d8ca1a0610`。
