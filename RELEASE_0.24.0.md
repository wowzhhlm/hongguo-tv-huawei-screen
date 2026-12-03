# v0.24.0-huawei-screen（2026-12-03）

## 修复内容

上游播放签名换代后，旧链路（Android 画像 + license `646637794` + `x-khronos`）返回空模型，导致首页与详情页无法取址。本版本新增桌面版 v1.2.24 实抓协议 V6，作为旧链路全部失败后的最终降级：

- 签名 license 切换为 `279266862`（314/314 抓包样本反解一致）。
- 签名头精简为 `x-helios + x-medusa`，不再发送 `x-khronos`。
- 设备画像切换为 `openHarmony / LEM-AL50 / 7.4.7.32`，UA 使用抓包中的 Cronet 串。
- 请求体对齐抓包：单集 `content_type=1004`、`video_platform=0`；批量 `video_platform=1024`。
- `x-ss-stub` 改为 MD5(body) 的小写十六进制，与抓包一致（旧链路仍保持大写）。
- V6 画像独立存放，不参与 Android 备用设备轮换与择优，避免跨协议拼接。
- 沿用本仓库匿名注册的 `device_id` / `iid`，不复用抓包中的设备身份与 token。

附带修复：安装包更新时 `File.renameTo` 在 Windows 上无法覆盖旧文件，改为 NIO 原子替换（不支持原子移动时回退到普通替换）。

## 文件变更

- `core/src/main/kotlin/com/hongguotv/core/V5Constants.kt`：新增桌面协议 license 与 SDK 常量。
- `core/src/main/kotlin/com/hongguotv/core/Signer.kt`：新增 `desktopV6` 签名模式。
- `core/src/main/kotlin/com/hongguotv/core/VendorConstants.kt`：新增桌面版 UA。
- `core/src/main/kotlin/com/hongguotv/core/PlaybackDeviceProfiles.kt`：新增独立 V6 画像。
- `core/src/main/kotlin/com/hongguotv/core/DesktopLinkV6.kt`（新增）：V6 请求构造与响应解析。
- `core/src/main/kotlin/com/hongguotv/core/ContentRepository.kt`：V6 接入前台取址最终降级。
- `core/src/test/kotlin/com/hongguotv/core/DesktopLinkV6Test.kt`（新增）：协议回归测试。
- `core/src/main/kotlin/com/hongguotv/core/AppUpdates.kt`：安装包原子替换跨平台修复。
- `app/build.gradle.kts`：版本升至 `0.24.0-huawei-screen`（versionCode 43）。

## 验证结果

- 抓包与二进制静态证据闭合：license 反解 314/314 一致，头集合、请求体、UA 逐字对齐；REA 解析覆盖 609/609 记录。
- `core` 单元测试 425/425 通过。
- `app` 调试单测 373 项中 4 项失败，同一组失败在原始 HEAD 上可复现，属于既有 UI/资源测试问题，与本次协议改动无关。
- Debug APK 构建成功（13 MB）；release 包需要本机签名环境变量，未构建。
- 未在华为智慧屏真机完成端到端播放验证；升级后需确认首页与详情页取址恢复正常。
