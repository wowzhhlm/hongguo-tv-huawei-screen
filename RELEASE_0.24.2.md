# v0.24.2（2026-12-04）推荐页画面清理与热度显示

实机（电视端）复测：播放、切集、搜索、排行榜均正常。本版只做两处界面调整，不触碰取址与详情链路。

## 一、移除画面右侧「评 / 藏」竖栏

原推荐页在画面右侧挂了一条竖向互动栏（「评」+ 评论数、「藏」+ 收藏状态），用来观察互动数据。

实机反馈该栏压住画面、影响观感，本版整体移除：

- 删除 `HomeFeedScreen.buildSocialRail()` 与整条 rail 的挂载点；
- 随之移除只为它服务的评论数探测（`probeSocial` / `socialWorker` / 构造参数 `socialStats` 及 `MainActivity` 里的 `PublicComments` 注入），不再每换一部剧额外发两次公开网页请求；
- 右侧仅保留原有的「当前集/总集」角标，画面不再有遮挡。

## 二、简介区显示真实热度

在左下信息面板的集数行右侧新增热度行：

```
第 12 集 · 共 105 集        ❤ 161.2万   ★ 1055万
```

- **❤（红心）= 追剧 / 收藏人数**，取推荐流 `video_detail.followed_cnt`；
- **★（五角星）= 播放量**，取推荐流 `video_detail.series_play_cnt`；
- 数字格式：万级一位小数（`3.9万`）、千万级取整（`1055万`）、亿级一位小数（`1.2亿`）。

数据来源是红果官方推荐流自带字段，不是估算值。实测抽样：

```
feed-heat total=3; withFollowers=3; withPlays=3
万妖图录传第十五季        followers=1612312   plays=10552087
灵葫仙缘：凡夫问道        followers=1656818   plays=26226709
废土黑作坊：从造一级弹开始  followers=1272936   plays=8591460
```

**取不到就不显示。** `Series.followers` / `Series.plays` 为 0 时对应项隐藏，两项都为 0 时整行隐藏——沿用仓库既有原则：不编造热度数字。

### 为什么用播放量而不是「点赞数」

红果接口里剧集级没有点赞字段：`digg_cnt` / `digg_count` 只出现在 UGC 帖子与单条评论上，剧集维度返回的是 `followed_cnt`（追剧人数）与 `series_play_cnt`（播放量）。用追剧人数 + 播放量这两个真实指标，判断热门程度比伪造一个点赞数更可靠。

## 三、验证

| 项目 | 结果 |
|---|---|
| `:core:test` | 428/428 通过 |
| `:app:testDebugUnitTest` | 373 条，5 条失败 |
| 失败项对照 | 与 v0.24.1 HEAD 完全相同的 5 条（图标 alpha、排行榜滚动复位、找剧标签、启动缓存请求计数），均为既有环境相关失败，本次未触碰相关代码 |
| 热度字段实测 | `--feed-heat`：3/3 部剧均取到非 0 追剧数与播放量 |
| 布局断言 | 热度行不越出信息面板右边界，简介两行仍完整位于其下方 |

产物：`hongguotv-huawei-screen-v0.24.2-debug.apk`（13,207,362 字节）
SHA-256：`672a2fce535c0ff5a29045c84bf88a9ca43c981707d1b4cc69089d6f33c98e78`

## 四、改动文件

- `app/src/main/kotlin/com/hongguotv/nativeapp/HomeFeedScreen.kt`：删社交竖栏与其探测；新增 `heatRow` / `paintHeat()` / `heatText()`
- `app/src/main/kotlin/com/hongguotv/nativeapp/MainActivity.kt`：移除 `socialStats` 注入与 `PublicComments` 实例
- `core/src/main/kotlin/com/hongguotv/core/ContentRepository.kt`：`Series` 增加 `followers` / `plays`（含 JSON 往返）
- `core/src/main/kotlin/com/hongguotv/core/RecommendationFeed.kt`：解析 `followed_cnt` / `series_play_cnt`
- `core/src/main/kotlin/com/hongguotv/core/Probe.kt`：新增 `--feed-heat` 探针
- `app/src/test/kotlin/com/hongguotv/nativeapp/HomeFeedScreenTest.kt`：三条 rail 测试替换为热度行与几何断言
- `app/build.gradle.kts`：`versionCode 45`、`versionName 0.24.2`
