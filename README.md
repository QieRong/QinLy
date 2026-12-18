# 青律 · Qinly

[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

一款基于 Kotlin、Jetpack Compose 与 Material 3 构建的轻量级本地优先 Android 音乐播放器，聚焦本地曲库管理、多语种三轨歌词、可扩展自定义音源与可靠离线下载体验。

## 核心特性

- **本地曲库与歌单**：基于 `MediaStore` 扫描与监听本地音频，支持 SAF 关联外部音乐文件夹、短音频过滤（关 / `< 30s` / `< 60s`）、独立排序切换（按歌名 / 添加时间）、「我喜欢」、自建歌单、批量删除与列表右下角悬浮快速定位当前播放曲目。
- **单一播放会话与系统联动**：基于 Media3（`ExoPlayer` + `MediaSessionService`），支持本地与已下载曲目无缝播放（Gapless）、独立 `AudioProcessor` ReplayGain 回放增益、迷你播放器与全屏页共享状态、可见随机队列、锁屏卡片、蓝牙 AVRCP、拔出耳机/断开蓝牙自动暂停、原生多段均衡器与睡眠定时。
- **沉浸式播放与多语种三轨歌词**：
  - 支持本地 `.lrc`、MP3 内嵌 `USLT`、歌词工作台（逐曲 `±0.5s` 偏移）、编辑音乐信息时的全屏左右滑动歌词匹配（实时进度高亮与立即保存）、永久匹配库保护与多语种联网补全，呈现「原文 + 音译（日语罗马音 / 粤语粤拼 / 韩语罗马音）+ 简体中文译文」三轨；
  - 桌面歌词采用纯净无底描边单行呈现（5 色可选），切出应用后自动展示，切回青律前台自动隐身不遮挡顶栏。
- **可扩展自定义音源与持久化下载中心**：
  - 本项目不内置任何第三方解析脚本；内置匿名默认音源（`音源 A～D`）初始全部关闭且可删可恢复；用户可在「我的 → 设置 → 音源」通过链接或本机文件导入 [青律 v1 音源配置](docs/specs/qinly-source-v1.md) 或自备兼容脚本，导入源直接按原名在音源页、搜索页与下载弹窗实时同步显示；
  - 下载中心支持任务持久化重启恢复、前台保活通知、强 ETag 断点续传、单文件大小/时限/重定向边界防护、真实容器与码率探测，以及 MP3（ID3v2.3）与 FLAC（Vorbis Comment + Picture）原生内嵌元数据、封面与歌词写入。
- **双色护眼主题与全端响应式**：温润暖纸浅色与低反差深色，全站统一高对比边框浮层菜单，支持 6 语种（简中 / 繁中 / 英 / 日 / 韩 / 西）、SAF JSON 备份与恢复（SHA-256 校验与事务回滚），纯原生 Compose 适配手机竖横屏、分屏与平板。

## 在线功能、隐私与版权说明

- **本地优先与隐私可控**：青律可开启「仅离线模式」作为纯本地音乐播放器使用。联网歌词与封面补全仅发送曲目标题、艺人、专辑与时长等元数据，可在应用设置中随时关闭或清理缓存。
- **自定义音源免责**：本开源仓库不包含、不提供也不推荐任何第三方版权音源或解析脚本；内置匿名通道默认关闭，所有在线服务与外部脚本均由用户自行配置并承担服务条款与版权合规责任。请仅将在线试听与下载功能用于合法授权或个人学习研究用途。

## 技术栈与环境

- **语言与界面**：Kotlin 2.0.21 · Jetpack Compose BOM 2024.10.01 · Material 3 · Lucide 矢量图标
- **媒体与构建**：AndroidX Media3 1.4.1 · AGP 8.10.1 · Gradle 8.11.1（内置 Wrapper）· `minSdk 24` / `compileSdk 36` / `targetSdk 36`
- **应用包名**：`com.qinly.music` · Release 目标体积 **≤ 8 MB**（开启 R8 与 16 KB 页对齐，详见 [app/README.md](app/README.md)）

## 构建与运行

Linux / macOS 或全英文路径下直接使用 Gradle Wrapper：

```bash
cd app
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

Windows 下若仓库路径含中文，可使用一键脚本自动同步到纯 ASCII 临时目录构建：

```powershell
# 运行单元测试
.\scripts\build.ps1 -Task test

# 全量校验（单测 + Debug Lint + Debug + 未签名 Release + 16 KB 对齐）
.\scripts\build.ps1 -Task all

# 构建 Debug 并保留数据覆盖安装至已连接设备
.\scripts\build.ps1 -Task install -Serial <device_serial>
```

## 目录结构

- `app/`：Android 应用源码、单元测试、Gradle 工程与 Gradle Wrapper
- `scripts/build.ps1`：Windows 纯 ASCII 同步构建与辅助脚本
- `docs/specs/`：自定义音源协议文档（含 [v1 规范](docs/specs/qinly-source-v1.md)、[JSON Schema](docs/specs/qinly-source-v1.schema.json) 与 [示例配置](docs/specs/qinly-source-v1.example.json)）

## 许可与致谢

- 本项目源码采用 [MIT License](LICENSE) 开源。
- 完整第三方开源组件及资产许可（Lucide ISC、OpenCC 1.1.9 Apache-2.0、AndroidX/Media3 Apache-2.0 等）见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
