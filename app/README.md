# 青律 · Android 应用模块

本目录为青律（Qinly，`com.qinly.music`）的 Gradle Android 工程源码，采用 Kotlin、Jetpack Compose、Material 3 与 Media3 构建。

## 构建与运行

本目录已内置 Gradle `8.11.1` Wrapper（`gradlew` / `gradlew.bat`）。Windows 若源码路径包含中文，请从仓库根目录运行一键脚本（自动 `robocopy` 到纯 ASCII 临时目录）：

```powershell
# 单元测试 / Lint / Debug / 未签名 Release 全量校验
..\scripts\build.ps1 -Task all

# 构建 Debug 并保留数据覆盖安装到真机
..\scripts\build.ps1 -Task install -Serial <device_serial>
```

在全英文路径下可直接执行 Wrapper：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

## 已实现模块

| 模块 | 状态 |
| --- | --- |
| 底栏与导航 | 本地 / 搜索 / 我的（平板自适应左侧 NavigationRail 与双栏面板） |
| 本地曲库 | MediaStore 扫描（500ms 防抖单飞 + 双 URI 监听 + 切页静默刷新）、短音频过滤（关/30s/60s）、SAF 外部文件夹只读关联、本地搜索、我喜欢、自建歌单、最近播放/最近添加、批量多选与分流删除 |
| 开放数据源框架 | 公开仓不内置商业音乐平台接口或预置脚本；支持用户通过链接或本机文件导入合规的 [青律 v1 JSON 配置](../docs/specs/qinly-source-v1.md) 或兼容脚本（两种格式合计最多 10 个，支持单层管理、搜索框旁限宽选源、长列表筛选、原位更新与测试连接） |
| 下载中心 | 任务持久化重启恢复、重试严格沿用首次选择、前台保活通知、强 ETag 断点续传、单文件大小/时限/私网/逐跳重定向边界防护、多容器校验与 MP3（ID3v2.3）/ FLAC（Vorbis Comment + Picture）元数据写回 |
| 歌词与封面 | 本地 `.lrc`、内嵌歌词、全屏左右滑动候选歌词匹配、开放社区 LRCLIB 联网补全、官方 iTunes Search 封面补全、OpenCC 繁简转换、歌词拖动 1.2s 回正与点句跳播、逐曲偏移持久化、永久匹配库保护与本地 MP3 可选写回 |
| 播放与系统联动 | Media3 单一会话、无缝播放（Gapless）、ReplayGain 回放增益、进度流拆分与 20s 恢复检查点、120Hz 高刷适配、悬浮定位准星与细滚动条同步显隐、原生均衡器、睡眠定时、锁屏/蓝牙单行歌词、纯净无底 5 色桌面歌词 |
| 备份、统计与多语言 | 纯本机听歌回顾（本月 / 近 90 天 / 累计）与一键清除、SAF JSON 备份与恢复（SHA-256 校验与事务回滚）、护眼双主题、6 语种界面与全语种历史版本记录 |

## 技术栈

- Kotlin `2.0.21` · Compose BOM `2024.10.01` · Material 3 · Media3 `1.4.1` · AGP `8.10.1` · Gradle `8.11.1` · JUnit `4.13.2`
- `minSdk = 24` / `compileSdk = 36` / `targetSdk = 36`（16 KB 页对齐）

## Release 签名

正式构建通过环境变量提供：`QINLY_KEYSTORE`（密钥库绝对路径）、`QINLY_STORE_PASSWORD`、`QINLY_KEY_ALIAS`、`QINLY_KEY_PASSWORD`。全部留空时生成未签名 Release APK（保留 R8 混淆与资源压缩）。凭据严禁写入仓库。

## 源码目录结构

```text
app/src/main/java/com/qinly/music/
  QinlyApplication.kt       应用生命周期与手工依赖容器宿主
  MainActivity.kt           应用入口、协议门禁、主题与生命周期协调
  AppShell.kt               状态机路由、底栏/侧栏、全局下载与轻提示宿主
  di/                       轻量手工依赖容器与 ViewModel 工厂
  data/                     数据模型、偏好持久化、歌单、备份、听歌统计与自定义音源配置
  playback/                 Media3 播放、统一安全 HTTP、多容器校验、标签写入与持久化下载中心
  i18n/                     六语种文案表与 CompositionLocal
  ui/components/            通用控件、下载确认弹窗、迷你播放器、歌词与均衡器弹层
  ui/icons/                 Lucide 矢量图标集
  ui/screens/               本地、搜索、我的、听歌回顾、备份、下载管理、播放、设置与音源管理
  ui/theme/                 双色护眼色板、语义渐变主题与字号
```
