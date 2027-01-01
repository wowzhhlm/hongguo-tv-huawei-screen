# 红果短剧 TV 版 v0.24.48（versionCode 94）

## 本版变更

### 修复：剧集详情「本集评论」加载失败

- 根因：本集评论接口（`/novel/commentapi/comment/list/{episode}/v1/`）首屏第 0 行通常是官方置顶评论（如「[提示制作] 制作：…」），其 `comment.common.group_id` 填的是**剧级 book_id** 而非分集 id。`AppCommentPages.parse` 原先对每一行都严格 `require(group_id == episode && book_id == series)`，首行即抛「评论剧集或分集不匹配」，整页失败，界面只剩「加载失败，按确认重试」。
- 修复（`core/src/main/kotlin/com/hongguotv/core/AppCommentPages.kt`）：
  - `expand.book_id` 必须等于本剧 `series`（跨剧数据仍然整体拒绝，安全边界不放松）；
  - `common.group_id` 允许本集 `episode` 或剧级 `series`（官方置顶评论），其它 group 的行跳过；
  - 分页游标校验与去重逻辑不变。
- 诊断增强（`app/src/main/kotlin/com/hongguotv/nativeapp/TvSocial.kt`）：评论加载异常写入 logcat（标签 `HongguoTV`，`COMMENT read failed mode=...`），后续同类问题可直接定位，不再只有界面文案。

### 测试

- `core/src/test/kotlin/com/hongguotv/core/AppCommentPagesTest.kt`：
  - `keepsSeriesLevelPinnedCommentAndSkipsOtherGroups`：剧级置顶评论保留、其它 group 跳过、正常分集评论保留；
  - `rejectsWrongBookAndNonAdvancingCursors`：跨剧 `book_id` 仍抛错。

## 质量闸门

- 实网探针（JVM）：旧链路请求该接口首屏 21 行，修复后 `AppCommentPages.parse` 通过（total 933，nextCursor 正常推进）。
- 单元测试：core 与 app 全量通过（见构建日志）。
- 构建：`:app:assembleRelease` 成功，版本 94 / 0.24.48（`build.bat` 默认版本同步）。
- 真机（ARIS-770D，Android 12，`192.168.3.83:5555`）：
  - 播放页菜单 → 本集评论：显示「已加载 21 条 / 共 1004 条」，评论正文、作者、赞数、日期正常；
  - 点击「加载更多评论」：追加至「已加载 60 条 / 共 1004 条」，分页游标正常。

## 已知限制

- 「整剧剧评」仍为官网 SSR 节选（`PublicComments`），最多 50 条（官网页面限制），已明确标注。
- 发送 / 回复评论未接入（只读）。
