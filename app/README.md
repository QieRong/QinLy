# 青律 · Android 应用模块

本目录为青律（Qinly，`com.qinly.music`）的 Gradle Android 工程源码，采用 Kotlin、Jetpack Compose、Material 3 与 Media3 构建。

## 构建与运行

本目录已内置 Gradle `8.11.1` Wrapper（`gradlew` / `gradlew.bat`）。Windows 若源码路径包含中文，请从仓库根目录运行一键脚本（自动 `robocopy` 到纯 ASCII 临时目录）：

```powershell
# 单元测试 / Lint / Debug / 未签名 Release 全量校验
..\scripts\build.ps1 -Task all

# 构建 Debug 并保留数据覆盖安装到已连接设备
..\scripts\build.ps1 -Task install -Serial <device_serial>
```

在全英文路径下可直接执行 Wrapper：

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

## 模块概览

| 模块 | 说明 |
| --- | --- |
| 底栏与导航 | 本地 / 搜索 / 我的（平板自适应左侧 NavigationRail 与双栏面板） |
| 本地曲库 | MediaStore 扫描与防抖刷新、短音频过滤（关 / `< 30s` / `< 60s`）、SAF 外部文件夹关联、顶栏独立排序菜单与瘦身更多菜单、我喜欢、自建歌单、批量多选与安全分流删除 |
| 在线搜索与音源管理 | 圆角分组卡片排版（「外部音源 / 默认音源」）；默认匿名通道固定 `音源 A～D`（初始关闭、可删可恢复），不内置任何第三方脚本，支持链接/本机导入 [青律 v1 配置](../docs/specs/qinly-source-v1.md) 或自备兼容脚本并按源名全站同步显示；编号与缩进分隔线搜索列表、一键「仅离线模式」 |
| 下载中心 | 全站在线曲目单曲/批量下载、选源与真实容器/码率探测、任务持久化与重启恢复、前台保活通知、强 ETag 续传、单文件大小/时限/重定向边界防护、MP3（ID3v2.3）与 FLAC（Vorbis Comment + Picture）内嵌元数据写入 |
| 歌词与封面 | 本地 `.lrc`、内嵌歌词、编辑页全屏左右滑动候选歌词匹配、三轨歌词（原文 + 音译 + 简体中文译文）、OpenCC 繁简转换、歌词工作台（`±0.5s` 偏移）、永久匹配库保护与编辑页本地 MP3 可选写回 |
| 播放与系统联动 | Media3 单一会话、无缝播放（Gapless）、ReplayGain 回放增益、120Hz 高刷适配、悬浮定位准星与细滚动条同步显隐、原生均衡器、睡眠定时、锁屏/蓝牙歌词、无底描边 5 色桌面歌词 |
| 备份、协议与多语言 | SAF JSON 备份与恢复（SHA-256 校验、跨机指纹匹配、事务回滚）、用户协议 v5、护眼双主题与 6 语种界面 |

## 技术栈

- Kotlin `2.0.21` · Compose BOM `2024.10.01` · Material 3 · Media3 `1.4.1` · AGP `8.10.1` · Gradle `8.11.1` · JUnit `4.13.2`
- `minSdk = 24` / `compileSdk = 36` / `targetSdk = 36`（16 KB 页对齐）

## Release 签名

正式构建通过环境变量提供：`QINLY_KEYSTORE`（密钥库绝对路径）、`QINLY_STORE_PASSWORD`、`QINLY_KEY_ALIAS`、`QINLY_KEY_PASSWORD`。全部留空时生成未签名 Release APK（保留 R8 混淆与资源压缩）。凭据严禁写入仓库。

## Release 包体积基线

- **版本**：`v0.6.1`（`versionCode = 11`）
- **未签名 Release APK**（开启 R8 混淆与资源压缩）：`app-release-unsigned.apk`，**约 `3.12 MB`（≤ 8 MB 目标）**
- **16 KB 页对齐校验**：`zipalign -c -P 16 -v 4` 通过

## 源码目录结构

```text
app/src/main/java/com/qinly/music/
  MainActivity.kt           应用入口、协议门禁、主题与生命周期协调
  AppShell.kt               状态机路由、底栏/侧栏、全局下载与轻提示宿主
  data/                     数据模型、SharedPreferences 持久化、歌单与音源配置
  playback/                 Media3 播放、统一 HTTP、多容器校验、标签写入与持久化下载中心
  i18n/                     六语种文案表与 CompositionLocal
  ui/components/            通用控件、统一双主题下拉菜单、下载确认弹窗、迷你播放器与歌词弹层
  ui/icons/                 Lucide 矢量图标集
  ui/screens/               本地、搜索、榜单/歌单、我的、下载管理、播放、设置与音源管理
  ui/theme/                 双色护眼色板、语义渐变主题与字号
```
