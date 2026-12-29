# v0.24.29-huawei-screen 发布说明

发布日期：2026-12-29
versionCode：75
APK：`hongguo-screen-v0.24.29.apk`，4,466,387 字节
SHA-256：`5bb51f57a170184997408b7d50b9107aa6ba624c24c90e688bd637a4c97fb09a`
签名证书 SHA-256：`6a205e7509e70d8ee534c39a82d95b7c675a1c2e92d0420629b7341ce2e4d6bc`（与 v0.24.20~v0.24.28 相同，可覆盖安装）

## 本版变更：修复拼音首字母搜索匹配不全

### 1. 问题与根因

用户输入首字母缩写（如 `YXJ` 搜「阴仙劫」）搜不到目标短剧。真网对照确认：

- 服务端 `search/tab` 与 `incent_resource/suggestion` 的首字母索引只覆盖热门剧，`YXJ` 返回「野心家 / 一席家宴…」等，未收录「阴仙劫」；
- 同一服务端对全拼与音节前缀支持正常：`yinxianjie`、`yinxj` 均能把「阴仙劫」排在首位并返回完整 `video_data`；
- 客户端此前仅在 `SearchPayload.prioritize` 中对拉丁查询跳过过滤，完全依赖服务端缩写索引，因此冷门剧一旦漏入索引即无法召回。

### 2. 修复策略

- 新增 `PinyinInitials`：以 `zh_CN` 排序规则 + 同音边界字推断汉字拼音首字母（如「阴仙劫」→ `YXJ`），并内置普通话音节表，把 2~6 位首字母展开为「首音节 + 剩余缩写」候选查询（如 `YXJ` → `yinxj`、`yixj`…）。
- `ContentRepository` 在首字母查询的两条路径上均做音节扩展并发补查：
  - `search/tab` 正常返回时：扩展查询复用同一注册身份与签名，不改动分页游标；
  - `search/tab` 返回空正文并落官网联想兜底时：改用匿名联想接口扩展补查，保证节点风控下仍可用。
- 扩展结果按标题真实拼音首字母严格筛选（完全相等 > 前缀命中），排在服务端结果之前并去重，最多合并 40 条；中文词与全拼查询不受影响。
- `searchSuggestions` 对 3~4 位首字母同步补联想词，使输入 `YXJ` 时「阴仙劫」直接出现在候选词中。
- 新增 `HGSUGGEST` / `HGSEARCH` 诊断日志（经 `FeedTrace` 输出到 `logcat -s HongguoTV:V`），`Probe` 默认打印 `FeedTrace`。
- 新增回归测试 `PinyinInitialsSearchTest`：覆盖首字母计算、音节扩展、`search/tab` 正常与空正文两条召回路径及联想词扩展。

### 3. 验证

- 单元测试：`:core:test` **490 / 490**、`:app:testDebugUnitTest` **390 / 390** 通过；`:app:assembleRelease` 构建成功。
- 真网探测（与 TV 相同的 core 代码）：
  - `--search-app YXJ` → `HGSEARCH initials=YXJ expanded=15 matched=9 total=15`，首位「阴仙劫」，其后保留「野心家 / 一席家宴明分寸」等服务端原有结果；
  - `--suggest YXJ` → `HGSUGGEST initials=YXJ expanded=10 matched=12`，候选词含「阴仙劫」；
  - 回归：`阴仙劫`、`yinxianjie`、`总裁`、`ZX`、`CS` 均正常。
- 真机说明：发布时电视 `192.168.3.83:5555` 可 ping 通但 ADB 5555 端口拒绝连接（重启后调试开关复位），故本版未完成电视端安装验收；可通过电视「设置 → 检查更新」升级到 75，或重新开启 ADB 后补做实机核验。

## 升级

- v0.24.28 及更早版本可在电视端「设置 → 检查更新」升级到本版（75），覆盖安装保留收藏与观看记录。
