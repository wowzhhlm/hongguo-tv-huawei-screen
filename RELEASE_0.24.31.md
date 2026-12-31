# 红果短剧 TV 版 v0.24.31（versionCode 77）

## 本版变更

首页推荐流新增「家庭、家族、都市、青春、综艺」题材软抑制，减少此类内容出现频次；无其他内容时仍作为补充，不出现空页。服务端原有热度优先顺序保持不变，首页「热度」「上新」模式内容与排序完全不变。

- `core/src/main/kotlin/com/hongguotv/core/ThemePreference.kt`（新增）：官方筛选面板 `category_dim_theme` 的五个主题名作为抑制集合，单页软过滤谓词每页最多保留 1 条抑制题材作兜底。
- `app/src/main/kotlin/com/hongguotv/nativeapp/FeedPlayback.kt`：默认推荐流接入软抑制；启动首屏缓存校验题材偏好，避免旧缓存展示旧分布；热度/上新模式不改排序、不过滤题材。
- `app/src/main/kotlin/com/hongguotv/nativeapp/ViewingPreferences.kt`、`Library.kt`、`FeedStartupCache.kt`、`MainActivity.kt`：新增 `suppressEverydayThemes` 持久化（默认开启）与设置开关「首页推荐少推家庭/家族/都市/青春/综艺（无其他内容时补充）」；切换时失效首屏缓存与游标。
- `core/src/test/kotlin/com/hongguotv/core/ThemePreferenceTest.kt`（新增）：4 项回归测试。
- `app/src/test/kotlin/com/hongguotv/nativeapp/TvUsabilityTest.kt`：更新设置开关数量断言。
- `build.bat`：版本升至 77 / 0.24.31。

## 依据

- 官方找剧筛选里 `genre=comic_series` 与 `category_dim_theme=cate_5008` 互斥（组合返回 0 条），服务端无法直接筛出「横屏玄幻漫剧」；严格只留玄幻的硬过滤在 6 页后触发 `NoNewRecommendationsException`，因此采用单页软抑制。
- 真网 6 页对照：基线 22 条中抑制题材 5 条（都市 4 / 家庭 1），软抑制后 21 条中仅 2 条（均为都市），玄幻/仙侠 8→9 条，耗时与基线持平。
- v0.24.31 真网 4 页验证：17 条，`vertical=0`，抑制题材 2 条（11.8%），玄幻/仙侠 7 条（41.2%），首屏 3 条均为非抑制题材且保持服务端热度原序；热度模式 24 条原样输出。

## 质量闸门

- 代码审查：无阻断问题；1 条注释口径建议当场修正。
- 单元测试：core 498/498、app 390/390 通过。
- `:app:assembleRelease` 通过；APK 签名 v1/v2 校验通过，证书 SHA-256 `6A:20:5E:75…D6:BC`，与前版一致。

## 交付信息

- APK：`D:\WorkBuddy产出\outputs\hongguo-screen-v0.24.31.apk`
- 大小：4,469,224 B
- SHA-256：`fb16725b807a0e881c99e15564f5d15c89efd83abaeff50bb778205fdf830438`
- 签名证书 SHA-256：`6A:20:5E:75:09:E7:0D:8E:E5:34:C3:9A:82:D9:5B:7C:67:5A:1C:2E:92:D0:42:06:29:B7:34:1C:E2:E4:D6:BC`
