# 青律 · Qinly

[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

一款基于 Kotlin、Jetpack Compose 与 Material 3 构建的本地优先 Android 音乐播放器，聚焦本地曲库管理、多语种三轨歌词、无损换机备份与听歌回顾，以及面向合规自建与开放社区服务的自定义音源协议框架。

## 核心特性

- **本地曲库与歌单**：基于 `MediaStore` 扫描与监听本地音频，支持 SAF 外部文件夹只读关联、短音频过滤、「我喜欢」、自建歌单、批量删除、多选管理与列表双向快速定位当前播放曲目。
- **单一播放会话与系统媒体控制**：基于 Media3 1.10.2（`ExoPlayer` + `MediaSessionService`），支持无缝播放（Gapless）、ReplayGain 回放增益、动态唤醒模式与坏歌安全跳过、迷你播放器、全屏播放页、可见随机队列、锁屏/通知栏/蓝牙 AVRCP 一致性同步（暂停冻结、快进/快退/停止/重复播放幂等）、拔出耳机/断开蓝牙自动暂停、原生多段均衡器与睡眠定时。
- **沉浸式播放与多语种三轨歌词**：
  - 手机竖屏轻点封面、歌名或双行预览歌词均可进入全屏歌词页；平板宽屏与手机横屏自适应双栏，平板支持双击分隔线居中；
  - 支持本地 `.lrc`、MP3 内嵌 `USLT`、歌词工作台（逐曲偏移）、编辑歌曲信息时的全屏左右滑动候选歌词匹配、永久匹配库与开放社区服务（LRCLIB）联网补全，支持「原文 + 音译 + 译文」三轨切换与 OpenCC 繁简转换；
  - 桌面歌词采用纯净无底描边单行呈现（5 色可选），切出应用后显示，切回前台自动隐藏。
- **本地听歌回顾与换机备份 v2**：纯本机听歌统计（单次有效实听 ≥ 30 秒记录，会话去重取最大累计值，支持本月 / 近 90 天 / 累计查看与一键清除）；独立 SAF JSON 备份恢复 v2（兼容 v1 导入、SHA-256 校验、跨机原曲指纹唯一重绑与跳过原因预览、默认保留本机设备设置与无损事务回滚）。
- **开放自定义音源协议与可靠下载中心**：
  - 公开仓库**不内置任何商业音乐平台接口、抓包逻辑或第三方预置解析脚本**；
  - 支持在「我的 → 设置 → 音源」通过链接或本机文件导入用户自有合规的 [青律 v1 JSON 音源配置](docs/specs/qinly-source-v1.md)、兼容脚本及合集清单，并提供默认关闭的开放/CC 扩展音源分组；导入数量不限，全部独立音源共用最多 10 个同时启用名额（合集容器不占名额），支持三态筛选与分层连通性检测；
  - 支持持久化下载任务、前台保活服务（兼容 Android 15+ `dataSync` 超时收口）、离线/仅 Wi-Fi 策略自动暂停保留分片与强 ETag 断点续传、统一入队与缓存修订号验权、多容器真实校验（MP3 / FLAC / M4A / OGG）、单文件大小/时限/私网/重定向安全防护，以及 MP3（ID3v2.3）与 FLAC（Vorbis Comment + Picture）元数据写回。
- **双色护眼主题与全端响应式**：温润暖纸浅色与低反差深色，支持跟随系统、六语种界面（简中 / 繁中 / 英 / 日 / 韩 / 西），纯原生 Compose 适配手机竖横屏、分屏与平板。

## 隐私、离线与合规边界

- **本地优先与一键离线**：青律可完全离线作为本地音乐播放器使用，并提供一键「仅离线模式」阻断一切网络访问。
- **零内置商业音源**：本开源仓库仅提供本地播放能力、开放社区服务（LRCLIB 歌词 / 官方 iTunes Search 封面元数据 / 默认关闭的公开开放 API 扩展源，均可随时关闭）以及自定义数据源协议框架。任何外部数据源与扩展脚本均需用户自行按协议导入，并自行确保合法授权与合规使用。

## 技术栈与环境

- **语言与界面**：Kotlin 2.0.21 · Jetpack Compose BOM 2026.03.01（Compose 1.10.6 / Material 3 1.4.0）· Lucide 矢量图标
- **媒体与构建**：AndroidX Media3 1.10.2 · AGP 8.10.1 · Gradle 8.11.1（内置 Wrapper）· `minSdk 24` / `compileSdk 36` / `targetSdk 36`
- **应用包名**：`com.qinly.music` · Release 目标体积 **≤ 8 MiB**（16 KB 页对齐，详见 [app/README.md](app/README.md)）

## 构建与运行

Windows 下若仓库路径含中文，可使用一键脚本自动同步到纯 ASCII 目录构建：

```powershell
# 运行单元测试
.\scripts\build.ps1 -Task test

# 全量校验（单测 + Debug Lint + Debug + 未签名 Release + 16 KB 对齐）
.\scripts\build.ps1 -Task all

# 构建 Debug 并保留数据覆盖安装至已连接设备
.\scripts\build.ps1 -Task install -Serial <device_serial>
```

Linux / macOS 或全英文路径下可直接用 Gradle Wrapper：

```bash
cd app
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

## 目录结构

- `app/`：Android 应用源码、Gradle 工程与 Gradle Wrapper
- `scripts/`：Windows 纯 ASCII 同步构建脚本
- `docs/specs/`：自定义音源协议（含 [JSON Schema](docs/specs/qinly-source-v1.schema.json) 与 [示例配置](docs/specs/qinly-source-v1.example.json)）等公开规格文档

## 许可与致谢

- 本项目源码采用 [MIT License](LICENSE) 开源。
- 完整第三方开源组件及资产许可（Lucide ISC、OpenCC 1.1.9 Apache-2.0、AndroidX/Media3 Apache-2.0 等）见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
