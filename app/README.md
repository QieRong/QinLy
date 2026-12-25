# 青律 · Android 应用模块

本目录为青律（Qinly，`com.qinly.music`）的 Gradle Android 工程源码，采用 Kotlin、Jetpack Compose、Material 3 与 Media3 构建。自定义音源协议见 [青律音源配置 v1](../docs/specs/qinly-source-v1.md)。

## 构建与运行

本目录已内置 Gradle `8.11.1` Wrapper（`gradlew` / `gradlew.bat`）。Windows 若源码路径包含中文，请从仓库根目录运行一键脚本（自动 `robocopy` 到纯 ASCII 临时目录）：

```powershell
# 单元测试 / Lint / Debug / 未签名 Release 全量校验
..\scripts\build.ps1 -Task all

# 构建 Debug 并保留数据覆盖安装到真机
..\scripts\build.ps1 -Task install -Serial <serial>
```

在全英文路径下可直接执行 Wrapper：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

## 已实现模块

| 模块 | 状态 |
| --- | --- |
| 底栏与导航 | 本地 / 搜索 / 我的（平板自适应左侧 NavigationRail 与双栏面板） |
| 本地曲库 | MediaStore 扫描（`CatalogScanDebouncer` 500ms 防抖单飞 + 双 URI 监听 + 切页静默刷新）、科学音乐过滤（默认 `< 30s`，可选关/30s/60s）、SAF 外部文件夹关联（只关联不复制 + 元信息增量缓存 + 跨源去重）、本地搜索、我喜欢、自建歌单、最近播放/最近添加、批量多选与分流删除 |
| 在线搜索与发现 | 默认匿名音源与用户导入外部音源、编号与缩进分隔线搜索曲目列表、榜单/在线歌单浏览、一键存为歌单与全部收藏、一键「仅离线模式」 |
| 音源管理 | 默认匿名音源、独立分组的开放扩展音源、扩展插件与预置入口均默认关闭、可删可恢复；支持链接或本机导入 [青律 v1 JSON 配置](../docs/specs/qinly-source-v1.md)、兼容 JS 脚本及合集清单；导入数量不限，全类型共用最多 10 个独立启用名额（合集容器不占名额），支持更新、三态筛选与分层连通性测试 |
| 下载中心 | 全站在线曲目一键下载（首次未手动切源即支持同录音跨源补齐）、选源与真实容器/码率探测、离线/仅 Wi-Fi 策略自动暂停保留分片与强 ETag 一键续传、统一入队/缓存修订号验权、任务持久化重启恢复、前台服务保活通知、单文件大小/时限/重定向边界防护、MP3（ID3v2.3）与 FLAC（Vorbis Comment + Picture）内嵌元数据/封面/歌词 |
| 歌词与封面 | 本地 `.lrc`、内嵌歌词、编辑页全屏左右滑动候选歌词匹配（同曲进度联动高亮、即时保存不中断播放、横竖屏双栏/单栏自适应）与联网三轨歌词（原文 + 音译 + 简体中文译文）、OpenCC 繁简转换、全屏/平板歌词拖动松手 1.2s 平滑回正与点句精准跳播、歌词工作台（来源展示 + 逐曲 `±0.5s` 偏移持久化）、永久匹配库保护（常规清缓存不删已匹配歌词/封面）与 100 MiB 临时缓存软上限、编辑页本地 MP3 可选写回 |
| 播放与系统联动 | Media3 单一会话、本地与已下载曲目无缝播放（Gapless）、独立 `AudioProcessor` ReplayGain 回放增益（ID3/FLAC/M4A/Ogg）、进度流粒度拆分与 20s 低频恢复检查点、120Hz 高刷窗口适配、滚动条与悬浮定位准星 1.2s 同帧同步显隐、原生均衡器、睡眠定时、锁屏/蓝牙单行歌词、纯净无底 5 色桌面歌词（应用内自动隐身） |
| 备份、协议与多语言 | 独立「数据备份与恢复」页（SAF JSON v2 导出/兼容 v1 导入、SHA-256 校验、跨机原曲指纹精准重绑与跳过原因预览、默认保留本机设备设置、合并/覆盖事务回滚）；首启直挂安全区与设置页同源协议 v5（双按钮防孤字自适应）、设置页主题三选项自适应排版与「历史版本记录」；护眼双主题与 6 语种界面 |

## 技术栈

- Kotlin `2.0.21` · Compose BOM `2026.03.01`（Compose `1.10.6` / Material 3 `1.4.0`）· Media3 `1.10.2` · AGP `8.10.1` · Gradle `8.11.1` · JUnit `4.13.2`
- `minSdk = 24` / `compileSdk = 36` / `targetSdk = 36`（16 KB 页对齐）

## Release 签名

正式构建通过环境变量提供：`QINLY_KEYSTORE`（密钥库绝对路径）、`QINLY_STORE_PASSWORD`、`QINLY_KEY_ALIAS`、`QINLY_KEY_PASSWORD`。全部留空时生成未签名 Release APK（保留 R8 混淆与资源压缩）。凭据严禁写入仓库。

## Release 包体积核查

- 2026-12-25 第四批终版验收 `0.7.0.3`（`versionCode = 13`，含下载/音源/备份 v2 及系统媒体控制一致性收尾），R8 混淆与资源压缩已开启。
- 未签名 `app-release-unsigned.apk` 为 **3,451,876 B（3.29 MiB）**，符合 ≤ 8 MiB 目标。
- SHA-256 为 `7CD836F54C479B3D224B0B14E1BD208414E1954AB9722596CC63A845F6CB6E46`。
- `zipalign -c -P 16 -v 4` 退出码 0，16 KB 对齐通过。
- 按 APK 中的压缩大小列出前 20 项，可用 Python zipfile 读取 ZipInfo.compress_size 复查。

```text
   2813152 B (raw    5635520 B)  classes.dex
    304224 B (raw     304224 B)  resources.arsc
     25482 B (raw      25482 B)  res/as.png
     20898 B (raw      34627 B)  assets/opencc/TSCharacters.txt
     18492 B (raw      18492 B)  res/o-.png
     15868 B (raw      15868 B)  res/Lf.png
     11408 B (raw      11408 B)  res/RJ.png
     10760 B (raw      10760 B)  lib/x86_64/libandroidx.graphics.path.so
     10096 B (raw      10096 B)  lib/arm64-v8a/libandroidx.graphics.path.so
      9284 B (raw       9284 B)  lib/x86/libandroidx.graphics.path.so
      8669 B (raw       8669 B)  res/Em.png
      7252 B (raw       7252 B)  lib/armeabi-v7a/libandroidx.graphics.path.so
      5799 B (raw       5799 B)  res/FS.png
      5774 B (raw       5774 B)  res/zr.png
      5638 B (raw       5638 B)  assets/dexopt/baseline.prof
      5257 B (raw      18661 B)  kotlin/kotlin.kotlin_builtins
      3782 B (raw       3782 B)  res/yn.png
      3563 B (raw      10175 B)  META-INF/androidx/annotation/annotation/LICENSE.txt
      3563 B (raw      10175 B)  META-INF/androidx/collection/collection-ktx/LICENSE.txt
      3563 B (raw      10175 B)  META-INF/androidx/collection/collection/LICENSE.txt
```

## 源码目录结构

```text
app/src/main/java/com/qinly/music/
  MainActivity.kt           应用入口、协议门禁、主题与生命周期协调
  AppShell.kt               状态机路由、底栏/侧栏、全局下载与轻提示宿主
  data/                     数据模型、SharedPreferences 持久化、歌单与音源配置
  playback/                 Media3 播放、统一 HTTP、多容器校验、标签写入与持久化下载中心
  i18n/                     六语种文案表与 CompositionLocal
  ui/components/            通用控件、下载确认弹窗、迷你播放器、歌词与均衡器弹层
  ui/icons/                 Lucide 矢量图标集
  ui/screens/               本地、搜索、榜单/歌单、我的、下载管理、播放、设置与音源管理
  ui/theme/                 双色护眼色板、语义渐变主题与字号
```
