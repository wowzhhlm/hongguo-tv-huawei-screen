# 红果短剧 TV 版 v0.24.36（versionCode 82）

## 本版变更

复刻方案 v2 的 P1（登录重做）+ P2（撤掉 TV 本地推荐策略，行为对齐手机端）落地，另含搜索相关结果排序与详情热度补全。

### P1 登录重做（对齐手机端 passport 链路）

- 新增 `core/src/main/kotlin/com/hongguotv/core/PassportLogin.kt`，替代旧 `PhoneLogin`（已删除）：
  - 发码 `POST /passport/mobile/send_code/v1/`：`mobile/type=34/unbind_exist=0` XOR 编码（UTF-8 ^0x05 → 两位小写 hex）+ `mix_mode=1`、`auto_read=false`、`is6Digits=1`、`account_sdk_source=app`；
  - 验码 `POST /passport/mobile/sms_login/`：`mobile/code` XOR；成功要求 `data.user_id > 0`（缺失按 SDK 口径 1013 拒收）+ `sessionid` Cookie 必需；记录 `sec_user_id/session_key`；
  - 请求头 `passport-sdk-version: 5051455`，回发 Cookie 与 `x-tt-passport-csrf-token`；不再硬编码 73932/固定设备号，公共参数沿用 TV 现有 `VendorConstants.device` + `Signer`；
  - `PassportSession`：`beat`（`/passport/token/beat/v2/`，60s 心跳，`first_beat` 持久化）、`accountInfo`、`logout`（`/passport/user/logout/`）。
- `AccountCredentials` 新增 `xTtToken/userId/secUserId/sessionKey/multiSids/sessionSign/firstBeat`，JSON 兼容旧数据；捕获响应头 `x-tt-token/x-tt-multi-sids/x-tt-session-sign`。
- `AccountController`：三入口保留（手机号+验证码 / 红果扫码 / 抖音扫码），一键登录与 App 内抖音授权不做；发码遇 1105 滑块 → 弹窗「改用扫码登录 / 重新获取验证码 / 返回账号页」，无死路；登录成功后 60s 心跳，退出时调用平台 logout 再清本地。
- `WebLogin.kt`：异常改 `PassportFailure`、捕获 `x-tt-token`、修复 XOR 每字节两位 hex；`PhoneConsole.kt` 仅类型引用。

### P2 撤掉本地推荐策略（对齐手机端推荐流）

- `FeedPlayback.kt`：删除「推荐/漫剧屏蔽竖屏」请求层过滤与热度/上新模式客户端过滤，服务端返回什么顺序就播什么顺序（与手机端首页一致）；热度/上新走官方找剧筛选通道（`sort=hot_score/online_time`）原样返回。
- `MainActivity.kt`：`rankRecommendations` 改为直通（仅保留日志），不再调用 `TvFeedRanker` 本地重排；设置页移除「推荐/漫剧屏蔽竖屏短剧」开关（只剩「随心看自动播放」）。
- `Library.kt` / `ViewingPreferences.kt`：删除 `hideVerticalFeed` 持久化字段与 `feedPreference`。
- `FeedStartupSnapshot.POLICY = "official-feed-v7-server-order"`：策略变化使旧首屏快照自动失效。
- 竖屏封面由卡片 centerCrop 适配，不再剔除。

### 搜索与详情体验

- `SearchPayload.related`：无精确匹配时的相关结果按二字片段（bigram）命中数排序，只用于中文查询。
- `HomeFeedScreen.kt`：简介区热度行新增 🔥 热度分；详情返回的收藏/播放/热度按剧集 id 缓存回填（推荐流只有播放量时详情补全）；首页元信息行只放前 2 个题材标签。
- `RecommendationFeed.kt`：游标快照增加 `policy/discovery` 字段，策略切换时丢弃旧会话重新冷启动。

## 真机验证（ARIS-770D，Android 12，192.168.3.83:5555）

- `adb install -r` Success；`com.hongguotv.huawei.screen` versionCode 82 / `0.24.36-huawei-screen`。
- 冷启动无崩溃（无 FATAL/ANR），进程稳定；设置页/账户面板、未登录提示正常。
- 推荐流：服务端原样渲染（竖屏条目不再被过滤，卡片 centerCrop 正常）；热度行 `❤ 551.8万 ★ 3292万 🔥 5877万` 正确显示。
- 顶部 tab 切换（推荐/热度/上新/漫剧/真人剧）正常；漫剧 tab 服务端顺序加载正常。
- 遥控器连按切换下一部、自动连播正常；返回键退出确认弹窗正常。

## 质量闸门

- 单元测试：core 501/501（含 `PassportLoginTest` 16 例：XOR 向量、发码/验码字段与请求头、1105→needsVerify、无 user_id 1013 拒收、1203 会话作废、7 冷却、beat boot→polling、logout、Cookie 合并、凭据 JSON 兼容）、app 394/394 通过。
- `:app:assembleRelease` 通过；APK 签名校验证书 SHA-256 `6A:20:5E:75:09:E7:0D:8E:E5:34:C3:9A:82:D9:5B:7C:67:5A:1C:2E:92:D0:42:06:29:B7:34:1C:E2:E4:D6:BC`，与前版一致。
- `build.bat` 默认版本升至 82 / 0.24.36。

## 已知限制

- 手机号验证码在真网发码即返回 1105（滑块），TV 按用户决定引导改用扫码登录；`sms_login` 成功响应字段来自 SDK 反编译，待真机真实成功样本比对。
- 红果扫码 / 抖音扫码端到端待人工在 TV 上完成一次真实扫码确认。
- Gradle 需经 `subst S: D:\hgp` 从纯 ASCII 路径运行（中文路径导致 JDK17 测试 worker @argfile 解码失败，环境问题、与代码无关）。
