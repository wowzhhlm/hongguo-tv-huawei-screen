# v0.24.6 · 制作方资料改走主体资料接口，播放页选集改文字与集数进度

## 一、详情页「制作方资料读取失败 · 重试」

### 根因（实测）

旧链路取的是书稿接口 `reading/bookapi/multi-detail/v1/`（`book_id` + `book_type=2`）里的 `author` 字段。该接口对短剧作品**返回 HTTP 200，但正文为 0 字节**，`JSONObject("")` 直接抛解析异常，界面落到「制作方资料读取失败 · 重试」：

```
== legacy multi-detail http=200 bytes=0
```

抓包里官方客户端详情页根本没有请求这个接口，制作方来自内容分发域的主体资料：

```
POST https://api5-normal-sinfonlinea.fqnovel.com/reading/distribution/book_pack_fields/inner_feed_detail/v1/
{"req_ids":[7713863879352142873],"req_fields":["main_creator_users_group","video_origin_book"]}
→ data[<seriesId>].base_info.main_creator_user_groups[].ugc_user_infos[].base_info
   { user_id, user_name }   group_type: 出品方 / 制作方 / 演员 …
```

### 改法

- `Producers.parseCreators`：解析 `main_creator_user_groups`，按「制作方 → 出品方 → 其他分组」的顺序取主体；名称为空或 id 非法的条目跳过。
- `ContentRepository.fetchCreatorCredits`：批量（≤20）调 `inner_feed_detail`，`req_ids` **必须编码成数字**。传字符串会被网关拒绝：

  ```
  http=400  {"code":"InvalidRequest","message":".(1)request.(2)ReqIDs[0]: invalid request value, expected int, actual value: … (string)"}
  ```

- 旧 `multi-detail` 保留为兜底：新接口整批失败时才尝试；两条都失败仍抛异常，按钮保持「重试」而不是误报「暂无资料」。
- `ProducerCredit` 收敛为 `Map<String, Producer>`：主体资料里没有剧目元数据，原来放在 credit 里的 `Series` 只是占位，一并去掉。

### 实测

| 作品 | series id | 结果 |
|---|---|---|
| 斩神官：神灾之体（报障截图，204 集） | `7673166023452789785` | `Producer(id=2570038798460599, name=麒麟创作)` |
| 抓包第 113 条对应作品 | `7713863879352142873` | `Producer(id=3968563413781892, name=创象影视)` |

## 二、播放页

- **选集按钮改文字**：传输栏第一个图标原本是九宫格 glyph，改为直接画「选集」两字（22sp），与「倍速」同一条文字绘制路径；遥控器上不再需要猜图标。
- **集数进度**：HUD 标题行由「剧名 · 第 N 集」改为「剧名 · 第 N 集 / 共 M 集」，`playEpisode` 与自动续播两处同步。

## 三、验证

| 项目 | 结果 |
|---|---|
| `--producer-probe` 两条链路对照 | 旧接口 `200/0B`；新接口 `200/1988B`，主体「创象影视」 |
| `repository.producer()` 生产链路 | 两部作品均返回主体，缓存命中后不再请求 |
| `:core:test` | 432/432 通过（新增主体资料解析、优先级、新链路回退与缓存 4 项） |
| `:app:testDebugUnitTest` | 375/375 通过 |

## 四、改动文件

- `core/.../Producers.kt`：新增 `parseCreators`，旧 `parse` 降级为回退
- `core/.../ContentRepository.kt`：`producerMetadata` 改走主体资料接口 + 旧接口兜底
- `core/.../Probe.kt`：新增 `--producer-probe <seriesId>`
- `app/.../PlaybackIconButton.kt`：选集按钮改为文字绘制
- `app/.../MainActivity.kt`：HUD 标题补充总集数
- `core/src/test/.../ProducersTest.kt`：主体资料解析、优先级、缓存与新链路回退用例

## 五、发布

- APK `hongguo-screen-v0.24.6.apk`，4,438,700 字节，`versionCode 49` / `0.24.6-huawei-screen`
- SHA-256 `dd07a8d6e29fc6481c87237cd4227f76350b8c5b22ebedbef5999d53d10257cb`
- 签名沿用 v1 + v2，证书 SHA-256 `6a205e75…d6bc`，可直接覆盖安装
