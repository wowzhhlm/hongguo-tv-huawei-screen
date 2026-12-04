# v0.24.5 修复「放到一半提示没有可播放的视频资源」

## 一、问题现象

个别短剧前几集正常，放到某一集时失败，提示「暂时无法加载，没有可播放的视频资源」。诊断信息形如：

```
信息接口返回空响应 · 恢复3/8 · stage=mobile-model
mobile-model=200/0B · video-tab-no-compatible-source
G:b=200/14660B/h2 alternate-model=b · stage=default-model
default-model=200/0B
```

## 二、根因

`video_tab` 对该集返回的是 `HTTP 200 + 约 14.6 KB` 的**完整本集模型**，但五档片源全部是 `bytevc2`（H.266/VVC），一档 `bytevc1` 都没有。电视端解码器不支持 VVC，于是 `renditions()` 过滤后为空，整条链路判为「没有可播放的源」。

复现样本：`灵葫仙缘：凡夫问道`（series `7703596559572667454`）第 4、5、8、9 集，响应 14609–14847 字节，全部 `bytevc2`；同剧其余集正常给出 `bytevc1` 五档。即上游对这几集只完成了 VVC 转码，HEVC 母版尚未生成。

排除项（均为实测，不是推断）：

| 假设 | 实测结果 |
|---|---|
| 换接入点能拿到别的编码 | `b` / `hl` / `lf` 三台都只回 `bytevc2` |
| `device_level` 协商 | `0/1/2/3` 四档 × `use_os_player` × `need_mp4_align` 共 16 组，全部只回 `bytevc2` |
| POST `player/v1` 能补 | `200/0B` |
| POST `default/v1` 能补 | `200/0B` |
| 桌面 V6 链路能补 | `200/0B` |
| 响应里 id 不匹配（串集） | 否，`video_model_data` 的键就是请求 id |

## 三、解决办法

模型里一直带着 `fallback_api` 字段，指向官方的 fplay 分发服务：

```
https://vas-lf-x.snssdk.com/video/fplay/1/<hash>/<vid>?aid=8662&...&codec_type=4
```

`codec_type` 是编码协商位，实测取值：

| codec_type | 下发编码 |
|---|---|
| 0 / 2 / 4 / 5 / 6 / 7 | bytevc2（VVC） |
| 1 | **h265（HEVC）** |
| 3 | bytevc1 |

改成 `1` 后同一集拿回 **h265 五档（360/480/540/720/1080）**，且这些档 `encrypt=false`、只需 `key_seed` 解 URL，不带 DRM 派生密钥，比 VVC 档更好解。

新增 `FplayLink`：`video_tab` 解析出本集模型但一档都不可解时，按 `codec_type = 1 → 0 → 3` 顺序重问 fplay，取第一组非空档位。fplay 任何失败都静默回落，不影响原有链路。

### 顺带修掉的两个真缺陷

1. **换接入点从未发生。** `alternateHost = PlayRetryPlan.host(0)` 取到的 `api5-normal-sinfonlineb` 与 `VideoTabLink.HOST` 是同一个域名，判断 `alternateHost != VideoTabLink.HOST` 恒为 false，「换一台再取」这段从未执行，报文里只剩一步注定 `200/0B` 的 POST。改为取第一台**与主接入点不同**的域名（`hl`）。
2. **诊断丢失细节。** `video-tab-no-model` 只打了 trace，没带上游 stage；现在输出 `stage=video-tab-no-episode` / `other-episode` / 新增的 `video-tab-bytevc2-only`，远端看一行就能分清是「本集条目缺失」还是「只有 VVC」。

## 四、验证

| 项目 | 结果 |
|---|---|
| 复现剧集前 60 集 `--verify-series` | 60/60 成功；原失败的 ep4/5/8/9 现为 h265 五档 |
| 推荐页多剧多集 `--feed-series-scan 12 --limit 10` | 30/30 成功（修复前 26/30） |
| 地址可播性 `--play-fetch` | 1080P h265 档 `HTTP 206`、`bytes 0-65535/11635357`、`keyed=false` |
| `:core:test` | 429/429 通过（新增 `bytevc2OnlyTabModelRecoversHevcThroughFallbackApi`） |
| `:app:testDebugUnitTest` | 375/375 通过 |

`MobilePlaybackTest` 三处断言随行为更新：备用 POST 的预期域名由 `b` 改为 `hl`、请求序列由 `POST/GET/POST` 改为 `POST/GET/GET/POST`、诊断后缀 `alternate-model=b` 改 `hl`。

## 五、新增诊断工具

```
--play-dump <videoId> [--raw] [--matrix]   # 打印三台接入点的 code/message/键结构/档位，--matrix 扫 16 组参数
--play-fetch <videoId>                     # 取档位并对最高档发 Range 请求，确认地址真能出字节
--feed-series-scan N [--limit M]           # 推荐页前 N 部各扫前 M 集，失败项打印整条诊断链
--verify-series <seriesId> [--limit N]     # 由「只抽前 3 集」改为默认全剧扫描
```

## 六、改动文件

- `core/.../VideoTabLink.kt`：新增 `FplayLink`；`parse` 增加 `onCodecRejected` 回调；stage 细分
- `core/.../ContentRepository.kt`：三处 `parse` 调用接 fplay；备用接入点选取修正；`video-tab-bytevc2-only` 诊断
- `core/.../PlaybackModels.kt`：画质标称优先取条目层 `definition`（fplay 档位不带 `video_meta`，否则 540p 会显示成 576P）
- `core/.../Probe.kt`：新增 `--play-dump` / `--play-fetch` / `--feed-series-scan`，`--verify-series` 支持全剧
- `core/src/test/.../MobilePlaybackTest.kt`：新增 fplay 恢复用例，三处断言随行为更新
- `app/build.gradle.kts`：versionCode 48 / versionName 0.24.5

## 七、仍需知道的限制

- h265 五档虽然能取到并能下载，但**是否流畅取决于电视的 HEVC 硬解能力**。华为智慧屏普遍支持 HEVC Main/Main10 硬解，这与原来能正常播放的 `bytevc1` 档同源，预期无回归。若某台设备连 HEVC 也不支持，这一集仍会失败——那已不是取址问题。
- 该集在上游完成 HEVC 转码后会自然恢复正常档位，fplay 只是不等转码的临时通路。
