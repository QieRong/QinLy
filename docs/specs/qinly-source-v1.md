# 青律音源配置 v1

在「我的 → 设置 → 音源 → 导入音源」选择「从链接导入」或「本机文件 · JSON / JS」。青律 v1 JSON 配置文件最大 32 KiB，必须使用 HTTPS；兼容解析脚本（JS）支持 HTTP/HTTPS 链接与本机文件导入，最大 512 KiB。导入前与列表中均可核对来源域名，并点击「测试连接」验证接口连通性与响应耗时。

内置匿名默认音源（音源 A～D）默认关闭，可独立启停、删除与恢复；青律不内置也不分发任何第三方外部音源脚本，所有外部音源均交由用户自行导入。导入源直接按配置中的 `name` 显示（空名时兜底来源域名），不再编排序号代号。相同 ID 和 HTTPS 根地址的配置再次导入时原位更新，相同 ID 换服务器时拒绝覆盖。配置、启停与选择状态在下次启动时恢复，并与搜索页实时同步。

当存在可用或已启用通道/解析源时，搜索页同步展示音源切换菜单与快捷管理入口，只查选中的通道并在切回时恢复本次关键词结果与滚动位置。更换关键词、更新配置、删除或停用对应源时会清除旧结果。单曲下载默认支持跨已启用源匹配探测与音质选择，批量下载沿用曲目原音源；曲目标为不可下载时保留限制。

### 导入与验证兼容解析脚本（JS）

支持从链接或本机文件导入 512 KiB 以内的兼容外部音源（LX Music 协议）。导入后青律会进行静态头信息解析与本地运行时初始化，按脚本声明的支持通道协同启用默认音源 A～D 中受支持的匿名通道（不再自动新增额外内置通道），用户可按需启停、点击「测试连接」探测连通性，或点顶栏刷新按钮一键刷新全部远程外部音源。

### 配置校验与 Schema

除本文档外，仓库已提供标准校验文件与模板：
- JSON Schema：[qinly-source-v1.schema.json](qinly-source-v1.schema.json)
- 示例配置：[qinly-source-v1.example.json](qinly-source-v1.example.json)

## 配置模板

复制 [JSON 模板](qinly-source-v1.example.json)，把示例域名和路径换成自己有权使用的曲库服务。示例域名只用于占位。

```json
{
  "version": 1,
  "id": "my-catalog",
  "name": "示例曲库服务",
  "baseUrl": "https://music.example.com",
  "searchPath": "/v1/search",
  "playPath": "/v1/play",
  "downloadPath": "/v1/download",
  "recordingPath": "/v1/recording"
}
```

- `id` 用小写英文字母、数字、下划线和连字符，首位用字母或数字，最多 40 个字符。服务持续使用同一个 ID 与 HTTPS 根地址，队列和收藏即可继续解析原曲目。`name` 用于在音源管理页、搜索页和下载选源弹窗中直接显示该音源名称（空名时兜底来源域名）。
- `baseUrl` 是 HTTPS 根地址，可带端口。路径从 `/` 开始，查询参数由青律追加。接口用 UTF-8 JSON，配置文件最大 32 KiB。
- `downloadPath` 可省略，只播放该服务的曲目。搜索页尝试从仅播放结果下载时会显示提示。`recordingPath` 可省略，下载仍可用，其他音源找同一录音时不查询该服务。

## 服务端接口

### 搜索

`GET /v1/search?q=<关键词>&page=0&limit=30`

```json
{
  "items": [{
    "id": "recording-a",
    "title": "歌曲名",
    "artist": "艺人",
    "album": "正式发行专辑",
    "artworkUrl": "https://music.example.com/covers/release-a.jpg",
    "durationMs": 235000,
    "isrc": "CNABC1600123",
    "original": true,
    "downloadable": true
  }],
  "nextPage": null
}
```

- `id` 和 `title` 必填。曲目 ID 在源内稳定，URL 编码后最多 150 个字符。时长用毫秒，未知可省略。原版标记由服务核验后填写，用于普通歌名排序。
- `artworkUrl` 可省略。服务应提供这条曲目所属发行的 HTTPS 封面，缺少发行依据时省略。青律在曲目行、播放页和下载标签复用该字段，有效封面缺失时显示占位图。下载改用同一录音的其他来源时，封面沿用原曲目的发行。
- `nextPage` 是大于当前页的整数，最后一页用 `null`。确实没有结果时返回 `{"items":[],"nextPage":null}`。
- `downloadable` 缺省表示跟随该源下载能力。单条录音只获准播放时显式返回 `false`。错误用 HTTP 状态码表达。

### 播放和下载

- `GET /v1/play?id=<曲目ID>` 返回 `{"url":"https://…"}`，链接须是青律可交给媒体播放器的 HTTPS 地址。
- `GET /v1/download?id=<曲目ID>` 返回同样的对象，链接指向有权下载的音频文件（支持 MP3、FLAC、M4A、OGG）。青律通过 `MediaExtractor` 检测真实容器格式与时长后再决定扩展名、MIME 与标签写入方式（MP3 写入 ID3v2.3，FLAC 写入 Vorbis Comment 与 Picture）。服务器可提供强 ETag 和 Range 实现断点续传。

### 查同一录音

`GET /v1/recording?isrc=<录音编号>` 返回 `{"item":{…}}`，`item` 的字段与搜索结果一致。无结果时返回 `{"item":null}`。用户在单曲下载框主动查找时才触发此接口。返回曲目的 ISRC 必须等于请求编号，时长差最多 2 秒，并且该曲目支持下载。

切换单曲下载来源不更改搜索选择。批量下载使用每首曲目自己的原音源。正式原版能否出现并完整播放，取决于导入服务实际收录和授权的曲目。
