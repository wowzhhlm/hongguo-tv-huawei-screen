# 红果播放链路逆向与修复报告

日期：2026-12-03
对象：`短剧播放器.exe`（红果短剧桌面版 v1.2.24，Windows amd64，32,738,304 字节）
抓包：`HttpShark12-3_18_49_42.har`（44,814,700 字节，609 条记录，SHA-256 `f6768988759ced6b1fcced531535863df9595a524f572573da96f47b24e6809f`）
目标仓库：`wowzhhlm/hongguo-tv-huawei-screen`（华为智慧屏大屏版红果短剧客户端）
交付版本：`v0.24.0-huawei-screen`（versionCode 43）

---

## 一、结论

仓库播放链路失效的直接原因是**签名协议换代**：

| 项目 | 仓库 v0.23.0（旧） | 抓包实证 v1.2.24（新） |
|---|---|---|
| 签名 license | `646637794` | **`279266862`** |
| 签名头集合 | `x-khronos + x-helios + x-medusa` | **`x-helios + x-medusa`** |
| 设备画像 | Android / 73932、74332、71332 | **openHarmony / LEM-AL50 / 74732** |
| UA | `com.phoenix.read/...` | `Cronet/TTNetVersion:4efc5883 2025-10-09 ...` |
| 单集请求体 | `content_type:1, video_platform:3` | **`content_type:1004, video_platform:0`** |

`x-helios` 明文格式为 `<ts>-<license>-8662`，采用 34 轮 ARX 分组加密。对抓包中 314 条携带签名的请求逐条反向解密，**314/314 条的 license 均为 `279266862`**，时间戳落在 `1796294791–1796294965`，与抓包时间吻合。这是实测值，不是推测。

REA 对 HAR 的独立解析结果为 `609/609` 记录完整覆盖，文件哈希与本地一致，作为交叉佐证。

---

## 二、播放器逆向结果

文件为 **Go + Wails v2 + WebView2** 程序（不是 Electron）。主程序符号虽经剥离，但 Go 的 `pclntab` 保留完整函数名，可恢复私有包结构：

| 包 | 关键符号 | 作用 |
|---|---|---|
| `hg-go/pkg/crypto` | `XGorgonV5`, `HeliosFor`, `BuildMedusaV5`, `aesV3V5`, `SM3` | 签名算法 |
| `hg-go/pkg/crypto` | `MetasecImage`, `EncodeSDI`, `TTEncryptV5` | 会话令牌与加密 |
| `hg-go/pkg/sign` | `Signer.Sign`, `buildMedusa`, `QueryOf`, `Values.Headers` | 请求签名入口 |
| `hg-go/pkg/hgapi` | `VideoModel`, `MultiVideoModel`, `PlaySourcesFrom` | 播放取址 |
| `hg-go/pkg/media/cenc` | `DecryptSpadeURL`, `DeriveContentKey` | CENC 内容密钥派生 |

二进制内同时保留旧常量 `646637794` 与 `v04.10.03-ml-android`，说明播放器仍有旧协议兼容分支；实际抓包生效的是新 license。

---

## 三、抓包链路还原

### 3.1 取址接口

```
POST https://api5-normal-sinfonlineb.fqnovel.com/novel/player/video_model/v1/?<query>
Body: {"video_id":"7685643752794229784","biz_param":{"need_all_video_definition":true,"video_platform":0},"content_type":1004}

POST https://api5-normal-sinfonlineb.fqnovel.com/novel/player/multi_video_model/v1/?<query>
Body: {"video_id":"7713120409150835736,7712759328511364120","biz_param":{"video_platform":1024}}
```

关键请求头：`x-helios`、`x-medusa`、`x-ss-stub`（= MD5(body) 的**小写**十六进制，与旧链路大写不同）、`sdk-version: 2`、`x-xs-from-web: 0`、`x-vc-bdturing-sdk-version: 1.0.6`、`x-tt-token`。V6 实现不携带 `x-khronos`。

### 3.2 设备画像

`os=device_platform=openHarmony`、`device_type=device_model=LEM-AL50`、`device_brand=HUAWEI`、`version_code=update_version_code=74732`、`version_name=7.4.7.32`、`channel=huawei_store_8662`、`package=com.phoenix.read.next`。

### 3.3 响应与解密

`video_model` 是 JSON 字符串字段，内含 `video_list`。档位带 `encrypt_info`：

```json
"encrypt_info": {
  "encrypt": true,
  "kid": "6aa8e445...",
  "spade_a": "oLwu+2G3...",
  "encryption_method": "cenc-aes-ctr"
}
```

单集接口返回 `bytevc2` 档（电视硬解不支持），批量接口返回 `bytevc1` 档（可解码）。仓库已有的 `MediaCrypto.deriveKey(spade_a)` + AES-CTR 解密链无需重写。抓包中 `qznovelvod.com` 视频请求返回 200/206，证明解密后地址可直连。

---

## 四、代码修复

分支：`fix/protocol-2026-12`

| 文件 | 改动 |
|---|---|
| `V5Constants.kt` | 新增 `licenseDesktop=279266862`、桌面版 SDK 版本与 ENV 常量 |
| `Signer.kt` | 新增 `desktopV6` 模式：license、SDK 版本、品牌取自画像；头集合精简为 helios+medusa |
| `VendorConstants.kt` | 新增抓包实证 `DESKTOP_V6_UA` |
| `PlaybackDeviceProfiles.kt` | 新增独立 `desktopV6` 画像，不参与 Android 轮换池 |
| `DesktopLinkV6.kt`（新增） | V6 请求构造、抓包请求体、响应解析 |
| `ContentRepository.kt` | `streamLadderWithBackup()` 末尾接入 V6 最终降级；`streamLadderDesktopV6()` 实现 |
| `DesktopLinkV6Test.kt`（新增） | 回归测试：license、头集合、请求体、UA、CENC 模型解析 |
| `AppUpdates.kt` | Windows 安装包原子替换修复（独立发现） |
| `app/build.gradle.kts` | 版本升至 `0.24.0-huawei-screen`，versionCode 43 |
| `README.md` / `RELEASE_0.24.0.md` | 版本说明与修复清单 |

设计约束：V6 使用本仓库匿名注册得到的 `device_id` / `iid`，不复用抓包身份与 token；旧 v3/v5 路径完整保留，V6 只在旧链路失败后触发，避免回归。V6 画像独立于 `[all]` 轮换池，防止 openHarmony query 与 Android UA 拼接。

---

## 五、验证结果

| 项目 | 结果 |
|---|---|
| 抓包 license 反解 | 314/314 命中 `279266862` |
| REA HAR 解析 | 609/609 记录覆盖，SHA-256 一致 |
| `core` 单元测试 | **425/425 通过** |
| `app` 调试单测 | 373 项，4 项失败；在原始 HEAD 复跑同样 4 项失败，确认为既有问题（图标透明度、发现页筛选、排行榜布局），与本次改动无关 |
| Debug APK 构建 | 成功，产物 `hongguotv-huawei-screen-v0.24.0-debug.apk`（13 MB） |
| 真机端到端播放 | 未验证；当前环境无华为智慧屏设备 |

`core` 测试因中文路径导致 Gradle worker 类路径加载失败，验证在纯 ASCII 临时路径的同一份工作树副本上完成；生产代码未因此改动。

---

## 六、交付物

- 仓库：`D:\WorkBuddy产出\projects\hongguo-tv-huawei-screen`（分支 `fix/protocol-2026-12`）
- 报告：`D:\WorkBuddy产出\outputs\红果播放链路逆向与修复报告.md`
- APK：`D:\WorkBuddy产出\outputs\hongguotv-huawei-screen-v0.24.0-debug.apk`
- REA 证据：`D:\WorkBuddy产出\logs\har-evidence.json`

---

## 七、第二阶段（v0.24.1）：实机反馈后的复测与改道

v0.24.0 真机安装后出现两个症状：推荐页可播、全集报「获取分集数据失败」、搜索与排行榜不能播放。
复测结论如下（全部为实测，不是推断）。

### 7.1 推荐页为什么能播

推荐流响应内嵌 `video_model`，不经过取址接口。因此「推荐页正常」不能作为签名链路可用的证据。

### 7.2 分集详情：桌面画像不适用于详情接口

| 组合 | 结果 |
|---|---|
| 74732 桌面画像 + `multi_video_detail/v1/` | HTTP 200 + 0 字节 |
| 73932 版本族（Android v5 签名）+ `multi_video_detail/v1/` + preload 正文 | **`code=0`，859 集数字 vid** |

详情接口与取址接口的可用组合**不同**：详情吃 Android 7.3.9.32 一族，取址吃桌面协议。
v0.24.0 把两者都按桌面协议实现，直接导致「全集打不开」。

### 7.3 取址：`video_model` 全线空包，`video_tab` 可用

抓包原请求原样重放仍成功（17374 字节、`code=0`），说明服务端未封路径；改用本仓库签名后
所有 `video_model` 组合（73932 / 74332 / 74732 × 旧新 license × 完整/精简头集合 × 两个域名 ×
有/无抓包 token 与 Cookie）一律 0 字节。

`GET /reading/bookapi/video_tab/multi_video_model/v1/` 用同一套 v5 签名稳定返回 17389 字节、
`code=0`、5 档 `bytevc1` 片源。仓库原有的 `video_tab` 回退之所以一直失败，是因为它把空字节
当作正文送进签名（摘要按 `MD5(空)` 计），而官方对无正文 GET 使用零摘要；分支判定与
`x-medusa` 的正文摘要字段都因此不一致。

### 7.4 桌面 `x-medusa` 的差值

抓包 `x-medusa` 为 856 字符，本仓库 v5 实现为 676 字符，明文相差约 135 字节，对应
`hg-go/pkg/crypto.BuildMedusaV5` 里设备信息 proto 的字段数量差异（桌面 openHarmony 画像
比 Android 画像多出 rom / dpi / resolution / klink 等字段）。这批字段尚未逐条复现，
因此 v0.24.1 改用不签正文的 `video_tab` 绕开，而不是补 medusa。
