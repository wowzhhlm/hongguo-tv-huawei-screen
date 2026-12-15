# v0.24.11 · 修复切后台立刻切回前台后视频黑屏无法播放

## 一、问题现象

播放中按 HOME 切到后台，随后立刻切回 APP（或从最近任务返回），视频画面停留在黑屏/暂停帧，不自动继续播放；返回上一级再重新点开该集才恢复正常。

## 二、根因

`MainActivity.onPause()` 为了保证退到后台不继续耗电，会直接清掉播放意图并暂停：

```kotlin
requestedAutoplay = false
pausedForLifecycle = true
player?.pause()
```

而回到前台时只有两处恢复逻辑，都没有恢复原来的播放意图：

1. **快速切回、`onStop()` 未触发**：播放器实例仍在，`onResume()` 只置 `foreground = true` 并刷新媒体会话，`requestedAutoplay=false`、`pausedForLifecycle=true` 保持原样，播放器永久停在暂停态；窗口 surface 重建后没有新帧，表现为黑屏。
2. **`onStop()` 已触发**（正常切后台较久）：`onStop()` 释放播放器并保存进度，回到前台时 `onResume()` 调用 `playEpisode(episodeIndex, startPosition, autoplay = false)`，固定以「暂停」状态重新准备，同样要求用户手动按确定或退回重进。

即播放器生命周期暂停时把「用户主动暂停」与「系统切后台」混成了同一个状态，回前台后没有人把系统暂停再恢复。

## 三、改法

`app/src/main/kotlin/com/hongguotv/nativeapp/MainActivity.kt`：

1. 新增 `resumePlaybackOnReturn`，`onPause()` 在清状态前记录：当前在播放页且未出错/未定时停止/未手动暂停、且处于播放意图时置 `true`。
2. `onResume()` 取走并清空该标记：
   - **onStop 路径**：`playEpisode(..., autoplay = resumeAfterReturn)`，按切走前是否在播决定自动续播还是保持暂停。
   - **未 onStop 路径**：调用新增的 `restorePlayerAfterBackground()`，恢复 `requestedAutoplay`、清除 `pausedForLifecycle`，仍在播放意图时 `player.play()` 续播；用户本来手动暂停则保持暂停，只清生命周期标记。
3. 回归测试 `TvUsabilityTest.returningFromBackgroundRestoresPlaybackIntentAfterPause` 验证：`onPause` 记录意图并暂停，`onResume` 恢复播放意图与生命周期标记。

## 四、验证

- 单元测试：`:core:test` 433/433、`:app:testDebugUnitTest` 378/378 全部通过（新增 1 条生命周期回归用例）。
- 构建：`:app:assembleRelease` 成功，`versionCode 54` / `versionName 0.24.11-huawei-screen`。

## 五、安装包

- 文件：`hongguo-screen-v0.24.11.apk`，4,441,934 字节。
- `versionCode 54` / `versionName 0.24.11-huawei-screen`，应用名「短剧播放器」。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`4dd012f9cf8ca89b6a5f11a33913e4ce10362405add839c56785f43050e78269`。

## 附：切集轻微卡顿与设备轮换的关系

不是设备轮换造成的。`PlaybackDeviceSession.rotate()` 只在 `streamLadderWithBackup` 收到「全部播放模型 200/0B 空响应」时才触发，正常切集成功取址不会轮换；后台预取路径 `speculative=true` 明确禁止注册和轮换设备，只复用现有身份。切集卡顿来自下一集 `MediaSource` 在切换点才开始实际缓冲/初始化解码器：当前预取只拿到播放地址和 32KB 探针，并未把下一集样本预热进播放器。
