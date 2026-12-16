# v0.24.15 · TV 推荐页横屏优先 + 本地观看偏好排序

## 一、改动内容

1. **推荐封面改用横版画面**
   - `core/.../RecommendationFeed.kt`：`cover` 取值优先级改为 `video_list[0].horiz_cover` → `video_list[0].cover`（首集横版视频帧）→ `series_cover`（竖版海报兜底）。
   - 推荐页静态封面与播放占位 `poster` 统一使用该字段，横屏剧不再默认呈现竖长海报。
2. **解析竖屏标记与类型标签**
   - `Series` 新增 `vertical` 字段，取自首集 `video_list[0].vertical`；JSON 序列化/备份同步支持，旧数据默认按横屏处理。
   - 推荐项从 `category_schema` 解析类型标签写入 `Series.tags`（最多 5 个，`·` 分隔）。
3. **新增 TV 推荐排序器 `core/.../TvFeedRanker.kt`**
   - 排序顺序：隐藏作品置后 → 横屏优先于竖屏 → 本地偏好得分降序 → 保持上游原始顺序。
   - 本地偏好权重：收藏 3.0、稍后再看 1.5、未看完历史按 30 天时效衰减（1.0～0.25）、已看完历史 0.35；已看/已看完作品本身降权 1.25。
   - 始终返回完整候选列表，仅重排不丢弃。
4. **首页接入本地偏好与跨页候选池**
   - `Library.feedPreference()` 汇总本机观看历史、收藏、稍后再看、已看与隐藏记录，不区分是否登录账号。
   - `HomeFeedScreen` 新增 `rankRecommendations`（默认恒等，兼容既有测试）；首屏加载整页重排，翻页时与尚未展示的尾部合并重排（`DramaFeedState.reorderUpcoming`），已浏览项与当前播放保持不变。
   - 偏好来源仅本机已有数据，不改变推荐接口、分页游标与可播性判断。

## 二、验证

- 新增 `TvFeedRankerTest`（5 条）与 `RecommendationFeedTest.recommendationRowsUseLandscapeCoverAndExposeVerticalFlagAndTags`。
- `:core:test` 439/439、`:app:testDebugUnitTest` 378/378 全部通过。
- `:app:assembleRelease` 成功，未通过 ADB 安装到电视，由在线更新安装后实机验证。

## 三、安装包

- 文件：`hongguo-screen-v0.24.15.apk`，4,443,658 字节。
- `versionCode 58` / `versionName 0.24.15-huawei-screen`，应用名「短剧播放器」。
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`，可直接覆盖安装，数据不丢。
- SHA-256：`c2bb7b64421894a1033d2239a48e09d6a3581e70a013ca0dcbb686ca8969e8b9`。
